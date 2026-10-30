package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.file.service.FileStorageService;

/**
 * BR-002: DOCUMENT_* permissions alone must not expose the data behind a document, on any path that reads it
 * (data, snapshot, unsync, download, presigned-url, regenerate), and linking a shipment needs SHIPMENT_READ. Real
 * {@link DocumentDataAccess}; only its repository and resolver are stubbed.
 */
class GeneratedDocumentSyncAuthorizationTest {

    private final GeneratedDocumentService service = mock(GeneratedDocumentService.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final DocumentSelectionRepository selections = mock(DocumentSelectionRepository.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final DocumentDataResolver resolver = mock(DocumentDataResolver.class);
    private final GeneratedDocumentController controller = new GeneratedDocumentController(service, storage,
            new DocumentDataAccess(new DataFetcherService(), selections, documents, resolver));
    private final UUID id = UUID.randomUUID();
    private final GeneratedDocument document = new GeneratedDocument();

    @AfterEach
    void clearLogin() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------ selections (existing policy)

    @Test
    void selectedDataTheCallerCannotReadBlocksEverySourceDataPathAndTouchesNothing() {
        givenEmployeeSelection();
        loginWith("DOCUMENT_READ", "DOCUMENT_UPDATE", "DOCUMENT_DOWNLOAD", "DOCUMENT_GENERATE"); // no EMPLOYEE_READ
        givenGeneratedFile();

        assertAllSourceDataPathsDenied();
    }

    @Test
    void withTheSelectionAuthorityEveryPathStillWorks() throws Exception {
        givenEmployeeSelection();
        loginWith("DOCUMENT_READ", "EMPLOYEE_READ");
        givenGeneratedFile();

        assertAllSourceDataPathsAllowed();
    }

    // ------------------------------------------------------------ shipment-derived tables

    @Test
    void shipmentDerivedTablesNeedTheirOwnAuthorityOnEverySourceDataPath() throws Exception {
        givenShipmentTables("shipments", "customers");
        givenGeneratedFile();

        loginWith("DOCUMENT_READ", "SHIPMENT_READ"); // no CUSTOMER_READ
        assertAllSourceDataPathsDenied();

        loginWith("DOCUMENT_READ", "SHIPMENT_READ", "CUSTOMER_READ");
        assertAllSourceDataPathsAllowed();
    }

    @Test
    void anUnregisteredShipmentTableFailsClosed() {
        givenShipmentTables("no_such_table");
        loginWith("DOCUMENT_READ");

        assertThatThrownBy(() -> controller.getData(id)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aDocumentWithoutSelectionsOrShipmentNeedsOnlyTheDocumentPermission() {
        when(documents.findById(id)).thenReturn(Optional.of(document));
        when(resolver.shipmentTableNames(document)).thenReturn(List.of());
        loginWith("DOCUMENT_READ");

        controller.getData(id);

        verify(service).getData(id);
    }

    // ------------------------------------------------------------ linking a shipment

    @Test
    void createWithAShipmentNeedsShipmentReadAndDoesNotReachTheService() {
        UUID shipmentId = UUID.randomUUID();
        loginWith("DOCUMENT_CREATE"); // no SHIPMENT_READ

        assertThatThrownBy(() -> controller.create(request(shipmentId))).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(service);

        loginWith("DOCUMENT_CREATE", "SHIPMENT_READ");
        controller.create(request(shipmentId));
        verify(service).create(any());
    }

    @Test
    void createWithoutAShipmentNeedsNoShipmentAuthority() {
        loginWith("DOCUMENT_CREATE");

        assertThatCode(() -> controller.create(request(null))).doesNotThrowAnyException();
        verify(service).create(any());
    }

    @Test
    void updateThatAssignsOrChangesTheShipmentNeedsShipmentRead() {
        UUID current = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        givenLinkedTo(current);
        loginWith("DOCUMENT_UPDATE"); // no SHIPMENT_READ

        assertThatThrownBy(() -> controller.update(id, request(other))).isInstanceOf(AccessDeniedException.class);
        verify(service, never()).update(any(), any());

        loginWith("DOCUMENT_UPDATE", "SHIPMENT_READ");
        GeneratedDocumentRequest allowed = request(other);
        controller.update(id, allowed);
        verify(service).update(id, allowed);
    }

    @Test
    void updateAssigningAShipmentToAnUnlinkedDocumentNeedsShipmentRead() {
        givenLinkedTo(null);
        loginWith("DOCUMENT_UPDATE");

        assertThatThrownBy(() -> controller.update(id, request(UUID.randomUUID())))
                .isInstanceOf(AccessDeniedException.class);
        verify(service, never()).update(any(), any());
    }

    @Test
    void updateKeepingTheSameShipmentOrOmittingItNeedsNoShipmentAuthority() {
        UUID current = UUID.randomUUID();
        givenLinkedTo(current);
        loginWith("DOCUMENT_UPDATE");

        assertThatCode(() -> controller.update(id, request(current))).doesNotThrowAnyException();
        assertThatCode(() -> controller.update(id, request(null))).doesNotThrowAnyException();
    }

    // ------------------------------------------------------------ helpers

    private void assertAllSourceDataPathsDenied() {
        assertThatThrownBy(() -> controller.getData(id)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.getSnapshot(id)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.unsync(id, true)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.download(id)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.getPresignedUrl(id, 300)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.regenerate(id, pdf())).isInstanceOf(AccessDeniedException.class);

        verify(service, never()).getData(any());
        verify(service, never()).getSnapshot(any());
        verify(service, never()).unsync(any());
        verify(service, never()).regenerate(any(), any(), any(), any());
        verifyNoInteractions(storage);
    }

    private void assertAllSourceDataPathsAllowed() throws Exception {
        controller.getData(id);
        controller.getSnapshot(id);
        controller.unsync(id, true);
        controller.getPresignedUrl(id, 300);
        controller.regenerate(id, pdf());

        verify(service).getData(id);
        verify(service).getSnapshot(id);
        verify(service).unsync(id);
        verify(service).regenerate(any(), any(), any(), any());
        verify(storage).generatePresignedDownloadUrl(anyString(), any(Duration.class), anyString(), anyString());
    }

    private void givenGeneratedFile() {
        GeneratedDocumentResponse response = mock(GeneratedDocumentResponse.class);
        when(response.storageKey()).thenReturn("generated/pdf/Invoice_INV-1.pdf");
        when(response.fileSize()).thenReturn(10L);
        when(service.findById(id)).thenReturn(response);
        when(storage.generatePresignedDownloadUrl(anyString(), any(Duration.class), anyString(), anyString()))
                .thenReturn("https://signed");
    }

    private void givenLinkedTo(UUID shipmentId) {
        GeneratedDocumentResponse response = mock(GeneratedDocumentResponse.class);
        when(response.shipmentId()).thenReturn(shipmentId);
        when(service.findById(id)).thenReturn(response);
    }

    private void givenShipmentTables(String... tables) {
        when(documents.findById(id)).thenReturn(Optional.of(document));
        when(resolver.shipmentTableNames(document)).thenReturn(List.of(tables));
    }

    private void givenEmployeeSelection() {
        DocumentSelection selection = new DocumentSelection();
        selection.setTableName("employees");
        selection.setFieldNames(List.of("firstName"));
        when(selections.findByGeneratedDocumentId(id)).thenReturn(List.of(selection));
    }

    private static GeneratedDocumentRequest request(UUID shipmentId) {
        return new GeneratedDocumentRequest(null, UUID.randomUUID(), null, null, null, null, null, "PDF", null,
                shipmentId);
    }

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("file", "a.pdf", "application/pdf", "%PDF-1.4".getBytes());
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }
}
