package com.almanara.edms.document.selection;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;

/**
 * BR-002: {@code requireDocumentDataReadable} (used by data, snapshot, unsync, download, presigned-url, regenerate,
 * requeue and the email attachment checks) also requires the tables the document's shipment link adds, and
 * {@code requireShipmentLinkAllowed} guards assigning a shipment.
 */
class DocumentDataAccessShipmentTablesTest {

    private final DocumentSelectionRepository selections = mock(DocumentSelectionRepository.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final DocumentDataResolver resolver = mock(DocumentDataResolver.class);
    private final DocumentDataAccess access = new DocumentDataAccess(new DataFetcherService(), selections, documents,
            resolver);
    private final UUID docId = UUID.randomUUID();
    private final GeneratedDocument document = new GeneratedDocument();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shipmentDerivedTablesMustAllBeReadable() {
        when(documents.findById(docId)).thenReturn(Optional.of(document));
        when(resolver.shipmentTableNames(document)).thenReturn(List.of("shipments", "containers", "consignees"));

        loginWith("SHIPMENT_READ"); // consignees need CONSIGNEE_READ
        assertThatThrownBy(() -> access.requireDocumentDataReadable(docId)).isInstanceOf(AccessDeniedException.class);

        loginWith("SHIPMENT_READ", "CONSIGNEE_READ");
        assertThatCode(() -> access.requireDocumentDataReadable(docId)).doesNotThrowAnyException();
    }

    @Test
    void noShipmentLinkAddsNoRequirement() {
        when(documents.findById(docId)).thenReturn(Optional.of(document));
        when(resolver.shipmentTableNames(document)).thenReturn(List.of());
        loginWith();

        assertThatCode(() -> access.requireDocumentDataReadable(docId)).doesNotThrowAnyException();
    }

    @Test
    void anUnknownDocumentAddsNoRequirementHere() {
        when(documents.findById(docId)).thenReturn(Optional.empty());
        loginWith();

        assertThatCode(() -> access.requireDocumentDataReadable(docId)).doesNotThrowAnyException();
    }

    @Test
    void linkingAShipmentNeedsShipmentRead() {
        loginWith("DOCUMENT_UPDATE");
        assertThatThrownBy(() -> access.requireShipmentLinkAllowed(UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class);

        loginWith("SHIPMENT_READ");
        assertThatCode(() -> access.requireShipmentLinkAllowed(UUID.randomUUID())).doesNotThrowAnyException();
    }

    @Test
    void noLinkRequestedNeedsNothing() {
        loginWith();

        assertThatCode(() -> access.requireShipmentLinkAllowed(null)).doesNotThrowAnyException();
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }
}
