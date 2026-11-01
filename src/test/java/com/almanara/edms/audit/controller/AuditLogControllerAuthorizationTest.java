package com.almanara.edms.audit.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.audit.mapper.AuditLogMapper;
import com.almanara.edms.audit.service.AuditLogService;

/** Real method security (the {@code @PreAuthorize} SpEL) over the real controller: every handler needs AUDIT_READ. */
class AuditLogControllerAuthorizationTest {

    @Configuration
    @EnableMethodSecurity
    static class TestConfig {

        @Bean
        AuditLogService auditLogService() {
            AuditLogService service = mock(AuditLogService.class);
            when(service.findAll(any())).thenReturn(Page.empty());
            return service;
        }

        @Bean
        AuditLogMapper auditLogMapper() {
            return mock(AuditLogMapper.class);
        }

        @Bean
        AuditLogController auditLogController(AuditLogService service, AuditLogMapper mapper) {
            return new AuditLogController(service, mapper);
        }
    }

    private static AnnotationConfigApplicationContext context;
    private static AuditLogController controller;
    private final UUID id = UUID.randomUUID();

    @BeforeAll
    static void start() {
        context = new AnnotationConfigApplicationContext(TestConfig.class);
        controller = context.getBean(AuditLogController.class);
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
    void everyHandlerIsDeniedWithoutAuditRead() {
        for (String[] authorities : List.of(new String[0], new String[] { "AUDIT_WRITE" },
                new String[] { "SHIPMENT_READ", "USER_READ" })) {
            loginWith(authorities);
            for (ThrowingCallable call : calls()) {
                assertThatThrownBy(call).isInstanceOf(AccessDeniedException.class);
            }
        }
    }

    @Test
    void everyHandlerIsAllowedWithAuditRead() {
        loginWith("AUDIT_READ");
        for (ThrowingCallable call : calls()) {
            assertNotDenied(call);
        }
    }

    private List<ThrowingCallable> calls() {
        return List.of(
                () -> controller.list(PageRequest.of(0, 20)),
                () -> controller.getById(id),
                () -> controller.getByEntity("Shipment", id.toString()));
    }

    private static void assertNotDenied(ThrowingCallable call) {
        try {
            call.call();
        } catch (AccessDeniedException e) {
            throw new AssertionError("access was denied although the authority is held", e);
        } catch (Throwable other) {
            // anything else comes from the mocked collaborators, after the authorization check passed
        }
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }
}
