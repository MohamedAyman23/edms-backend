package com.almanara.edms.shipment.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.shipment.dto.GovernmentFileRequest;
import com.almanara.edms.shipment.service.GovernmentFileService;

/**
 * Real method security over the real controller. Each handler needs exactly the authority named here and no other one
 * stands in for it: SHIPMENT_CREATE (create), SHIPMENT_READ (list, filtered, download, get), SHIPMENT_UPDATE (upload,
 * update), SHIPMENT_DELETE (delete), SHIPMENT_VIEW_DELETED (deleted list), SHIPMENT_PURGE (purge).
 */
class GovernmentFileControllerAuthorizationTest {

    @Configuration
    @EnableMethodSecurity
    static class TestConfig {

        @Bean
        GovernmentFileService governmentFileService() {
            return mock(GovernmentFileService.class);
        }

        @Bean
        GovernmentFileController governmentFileController(GovernmentFileService service) {
            return new GovernmentFileController(service);
        }
    }

    private static final List<String> ALL = List.of("SHIPMENT_CREATE", "SHIPMENT_READ", "SHIPMENT_UPDATE",
            "SHIPMENT_DELETE", "SHIPMENT_VIEW_DELETED", "SHIPMENT_PURGE");

    private static AnnotationConfigApplicationContext context;
    private static GovernmentFileController controller;
    private final UUID shipmentId = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();

    @BeforeAll
    static void start() {
        context = new AnnotationConfigApplicationContext(TestConfig.class);
        controller = context.getBean(GovernmentFileController.class);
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
    void everyHandlerNeedsItsOwnAuthority() {
        for (Map.Entry<String, List<ThrowingCallable>> entry : handlersByAuthority().entrySet()) {
            String authority = entry.getKey();

            loginWithout(authority);
            for (ThrowingCallable call : entry.getValue()) {
                assertThatThrownBy(call).as("without %s", authority).isInstanceOf(AccessDeniedException.class);
            }

            loginWith(authority);
            for (ThrowingCallable call : entry.getValue()) {
                assertNotDenied(call);
            }
        }
    }

    @Test
    void anonymousStyleCallerWithNoAuthorityIsDeniedEverywhere() {
        loginWith();
        for (List<ThrowingCallable> calls : handlersByAuthority().values()) {
            for (ThrowingCallable call : calls) {
                assertThatThrownBy(call).isInstanceOf(AccessDeniedException.class);
            }
        }
    }

    private Map<String, List<ThrowingCallable>> handlersByAuthority() {
        GovernmentFileRequest request = null;
        MultipartFile file = mock(MultipartFile.class);
        return Map.of(
                "SHIPMENT_CREATE", calls(() -> controller.create(shipmentId, request)),
                "SHIPMENT_READ", calls(
                        () -> controller.list(shipmentId, null, null, PageRequest.of(0, 20)),
                        () -> controller.listFiltered(shipmentId, null, null, PageRequest.of(0, 20)),
                        () -> controller.downloadFile(shipmentId, id),
                        () -> controller.getById(shipmentId, id)),
                "SHIPMENT_UPDATE", calls(
                        () -> controller.uploadFile(shipmentId, file, null),
                        () -> controller.update(shipmentId, id, request)),
                "SHIPMENT_DELETE", calls(() -> controller.delete(shipmentId, id)),
                "SHIPMENT_VIEW_DELETED", calls(
                        () -> controller.listDeleted(shipmentId, null, null, PageRequest.of(0, 20))),
                "SHIPMENT_PURGE", calls(() -> controller.purge(shipmentId, id)));
    }

    private static List<ThrowingCallable> calls(ThrowingCallable... calls) {
        return List.of(calls);
    }

    /** Runs the handler; only a denial fails, anything else comes from the mocked service after the check. */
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
