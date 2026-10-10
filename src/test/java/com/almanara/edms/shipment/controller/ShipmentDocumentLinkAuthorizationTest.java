package com.almanara.edms.shipment.controller;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.UUID;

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

import com.almanara.edms.shipment.dto.ShipmentRequest;
import com.almanara.edms.shipment.service.ShipmentService;

/**
 * BR-006 / spec 009 FR-013 authorization: the shipment endpoints that change document links also need
 * DOCUMENT_UPDATE and SHIPMENT_READ (create/update only when {@code documentIds} is sent). Real method security
 * (the SpEL in the {@code @PreAuthorize} expressions) over the real controller.
 */
class ShipmentDocumentLinkAuthorizationTest {

    @Configuration
    @EnableMethodSecurity
    static class TestConfig {

        @Bean
        ShipmentService shipmentService() {
            return mock(ShipmentService.class);
        }

        @Bean
        ShipmentController shipmentController(ShipmentService service) {
            return new ShipmentController(service);
        }
    }

    private static AnnotationConfigApplicationContext context;
    private static ShipmentController controller;
    private final UUID id = UUID.randomUUID();

    @BeforeAll
    static void start() {
        context = new AnnotationConfigApplicationContext(TestConfig.class);
        controller = context.getBean(ShipmentController.class);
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
    void attachAndDetachNeedShipmentUpdateDocumentUpdateAndShipmentRead() {
        for (String missing : List.of("SHIPMENT_UPDATE", "DOCUMENT_UPDATE", "SHIPMENT_READ")) {
            loginWithout(missing);
            assertThatThrownBy(() -> controller.addDocument(id, id)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.removeDocument(id, id)).isInstanceOf(AccessDeniedException.class);
        }

        loginWith("SHIPMENT_UPDATE", "DOCUMENT_UPDATE", "SHIPMENT_READ");
        assertThatCode(() -> controller.addDocument(id, id)).doesNotThrowAnyException();
        assertThatCode(() -> controller.removeDocument(id, id)).doesNotThrowAnyException();
    }

    @Test
    void createWithDocumentIdsNeedsDocumentUpdateAndShipmentReadButWithoutThemOnlyShipmentCreate() {
        loginWith("SHIPMENT_CREATE");
        assertThatCode(() -> controller.create(request(null))).doesNotThrowAnyException();
        assertThatCode(() -> controller.create(request(List.of()))).doesNotThrowAnyException();
        assertThatThrownBy(() -> controller.create(request(List.of(id)))).isInstanceOf(AccessDeniedException.class);

        loginWith("SHIPMENT_CREATE", "DOCUMENT_UPDATE"); // no SHIPMENT_READ
        assertThatThrownBy(() -> controller.create(request(List.of(id)))).isInstanceOf(AccessDeniedException.class);

        loginWith("SHIPMENT_CREATE", "DOCUMENT_UPDATE", "SHIPMENT_READ");
        assertThatCode(() -> controller.create(request(List.of(id)))).doesNotThrowAnyException();

        loginWith("DOCUMENT_UPDATE", "SHIPMENT_READ"); // the base permission is still required
        assertThatThrownBy(() -> controller.create(request(null))).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void updateWithDocumentIdsEvenAnEmptyListNeedsDocumentUpdateAndShipmentRead() {
        loginWith("SHIPMENT_UPDATE");
        assertThatCode(() -> controller.update(id, request(null))).doesNotThrowAnyException();
        assertThatThrownBy(() -> controller.update(id, request(List.of()))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.update(id, request(List.of(id)))).isInstanceOf(AccessDeniedException.class);

        loginWith("SHIPMENT_UPDATE", "DOCUMENT_UPDATE", "SHIPMENT_READ");
        assertThatCode(() -> controller.update(id, request(List.of()))).doesNotThrowAnyException();
        assertThatCode(() -> controller.update(id, request(List.of(id)))).doesNotThrowAnyException();
    }

    private static ShipmentRequest request(List<UUID> documentIds) {
        return new ShipmentRequest(null, UUID.randomUUID(), null, null, null, null, null, null, null, null, null,
                "MV Auth", null, null, null, null, null, null, null, null, null, documentIds);
    }

    private static void loginWithout(String missing) {
        loginWith(List.of("SHIPMENT_UPDATE", "DOCUMENT_UPDATE", "SHIPMENT_READ").stream()
                .filter(a -> !a.equals(missing)).toArray(String[]::new));
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }
}
