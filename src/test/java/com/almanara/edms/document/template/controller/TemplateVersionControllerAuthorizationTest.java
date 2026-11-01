package com.almanara.edms.document.template.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.UUID;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.document.template.dto.TemplateVersionRequest;
import com.almanara.edms.document.template.service.TemplateMappingService;
import com.almanara.edms.document.template.service.TemplateVersionService;

/**
 * Real method security over the real controller: the reads need TEMPLATE_READ, createDraft TEMPLATE_CREATE, publish
 * TEMPLATE_PUBLISH and deleteDraft TEMPLATE_DELETE; no authority stands in for another.
 */
class TemplateVersionControllerAuthorizationTest {

    @Configuration
    @EnableMethodSecurity
    static class TestConfig {

        @Bean
        TemplateVersionService templateVersionService() {
            return mock(TemplateVersionService.class);
        }

        @Bean
        TemplateMappingService templateMappingService() {
            return mock(TemplateMappingService.class);
        }

        @Bean
        TemplateVersionController templateVersionController(TemplateVersionService service,
                TemplateMappingService mappingService) {
            return new TemplateVersionController(service, mappingService);
        }
    }

    private static final List<String> ALL = List.of("TEMPLATE_READ", "TEMPLATE_CREATE", "TEMPLATE_PUBLISH",
            "TEMPLATE_DELETE");

    private static AnnotationConfigApplicationContext context;
    private static TemplateVersionController controller;
    private final UUID id = UUID.randomUUID();

    @BeforeAll
    static void start() {
        context = new AnnotationConfigApplicationContext(TestConfig.class);
        controller = context.getBean(TemplateVersionController.class);
    }

    @AfterAll
    static void stop() {
        context.close();
    }

    @AfterEach
    void clearLogin() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readsNeedTemplateRead() {
        loginWithout("TEMPLATE_READ");
        for (ThrowingCallable call : reads()) {
            assertThatThrownBy(call).isInstanceOf(AccessDeniedException.class);
        }
        loginWith("TEMPLATE_READ");
        for (ThrowingCallable call : reads()) {
            assertNotDenied(call);
        }
    }

    @Test
    void createDraftNeedsTemplateCreate() {
        loginWithout("TEMPLATE_CREATE");
        assertThatThrownBy(() -> controller.createDraft(id, (TemplateVersionRequest) null))
                .isInstanceOf(AccessDeniedException.class);
        loginWith("TEMPLATE_CREATE");
        assertNotDenied(() -> controller.createDraft(id, (TemplateVersionRequest) null));
    }

    @Test
    void publishNeedsTemplatePublish() {
        loginWithout("TEMPLATE_PUBLISH");
        assertThatThrownBy(() -> controller.publish(id)).isInstanceOf(AccessDeniedException.class);
        loginWith("TEMPLATE_PUBLISH");
        assertNotDenied(() -> controller.publish(id));
    }

    @Test
    void deleteDraftNeedsTemplateDelete() {
        loginWithout("TEMPLATE_DELETE");
        assertThatThrownBy(() -> controller.deleteDraft(id)).isInstanceOf(AccessDeniedException.class);
        loginWith("TEMPLATE_DELETE");
        assertNotDenied(() -> controller.deleteDraft(id));
    }

    private List<ThrowingCallable> reads() {
        return List.of(
                () -> controller.analysis(id),
                () -> controller.file(id),
                () -> controller.preview(id),
                () -> controller.getVersions(id),
                () -> controller.getVersion(id),
                () -> controller.getLatestPublished(id, "XLSX"));
    }

    /** Runs the handler; only a denial fails, anything else comes from the mocked collaborators after the check. */
    private static void assertNotDenied(ThrowingCallable call) {
        try {
            call.call();
        } catch (AccessDeniedException e) {
            throw new AssertionError("access was denied although the authority is held", e);
        } catch (Throwable other) {
            // after the authorization check passed
        }
    }

    private static void loginWithout(String missing) {
        loginWith(ALL.stream().filter(a -> !a.equals(missing)).toArray(String[]::new));
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }
}
