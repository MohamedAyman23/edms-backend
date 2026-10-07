package com.almanara.edms.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * F1 guard: every HTTP handler of every production controller declares its authorization (method- or class-level
 * {@code @PreAuthorize}), except a small explicit allowlist of intentionally public auth endpoints. Also fails when a
 * CRUD controller leaves one of the {@link AbstractCrudController} handlers un-overridden: that endpoint would only
 * ever answer 403 (its base handler is {@code denyAll()}).
 */
class ControllerAuthorizationGuardTest {

    /** Intentionally public: /api/v1/auth/** is permitAll; logout-all checks its principal itself. */
    private static final Set<String> PUBLIC_HANDLERS = Set.of(
            "AuthController#login",
            "AuthController#register",
            "AuthController#forgotPassword",
            "AuthController#resetPassword",
            "AuthController#refresh",
            "AuthController#logout",
            "AuthController#logoutAll");

    private static final List<Handler> HANDLERS = new ArrayList<>();

    record Handler(Class<?> controller, Method method) {
        String name() {
            return controller.getSimpleName() + "#" + method.getName();
        }
    }

    @BeforeAll
    static void scanProductionControllers() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class)); // also matches @RestController
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.almanara.edms")) {
            Class<?> type = ClassUtils.forName(candidate.getBeanClassName(), null);
            if (Modifier.isAbstract(type.getModifiers()) || isTestClass(type)) {
                continue;
            }
            Map<Method, RequestMapping> mappings = MethodIntrospector.selectMethods(type,
                    (MethodIntrospector.MetadataLookup<RequestMapping>) m ->
                            AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class));
            mappings.keySet().forEach(m -> HANDLERS.add(new Handler(type, m)));
        }
    }

    @Test
    void scanFindsTheProductionControllers() {
        assertThat(HANDLERS).extracting(Handler::name)
                .contains("CountryController#purge", "BankController#list", "AuthController#login");
    }

    @Test
    void everyHandlerDeclaresAnAuthorizationCheck() {
        List<String> unprotected = HANDLERS.stream()
                .filter(h -> !PUBLIC_HANDLERS.contains(h.name()))
                .filter(h -> AnnotatedElementUtils.findMergedAnnotation(h.method(), PreAuthorize.class) == null
                        && AnnotatedElementUtils.findMergedAnnotation(h.controller(), PreAuthorize.class) == null)
                .map(Handler::name)
                .sorted()
                .toList();

        assertThat(unprotected).as("handlers without @PreAuthorize").isEmpty();
    }

    @Test
    void everyCrudControllerOverridesEveryBaseHandler() {
        List<String> inherited = HANDLERS.stream()
                .filter(h -> h.method().getDeclaringClass() == AbstractCrudController.class)
                .map(Handler::name)
                .sorted()
                .toList();

        assertThat(inherited).as("AbstractCrudController handlers not overridden (denied by default)").isEmpty();
    }

    @Test
    void publicAllowlistOnlyNamesExistingHandlers() {
        assertThat(HANDLERS).extracting(Handler::name).containsAll(PUBLIC_HANDLERS);
    }

    /** Controllers declared by tests (e.g. nested test controllers) are compiled to target/test-classes. */
    private static boolean isTestClass(Class<?> type) {
        var source = type.getProtectionDomain().getCodeSource();
        return source != null && source.getLocation().getPath().contains("test-classes");
    }
}
