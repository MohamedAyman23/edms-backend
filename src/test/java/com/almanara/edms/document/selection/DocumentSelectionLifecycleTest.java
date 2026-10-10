package com.almanara.edms.document.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.selection.dto.DocumentSelectionRequest;
import com.almanara.edms.document.selection.entity.DocumentSelection;

/**
 * DE-02: a document's selections are what its generated file was built from. They change only while the document
 * is DRAFT or FAILED, and a change invalidates a file the document still has (fileSize cleared), so the file and its
 * selections never disagree. Selection authorization is unchanged.
 */
class DocumentSelectionLifecycleTest {

    private final DocumentSelectionRepository repository = mock(DocumentSelectionRepository.class);
    private final DocumentSelectionMapper mapper = mock(DocumentSelectionMapper.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final DataFetcherService fetcher = spy(new DataFetcherService());
    private final DocumentSelectionService service = new DocumentSelectionService(repository, mapper, documents,
            fetcher, new DocumentDataAccess(fetcher, repository, org.mockito.Mockito.mock(com.almanara.edms.document.generated.GeneratedDocumentRepository.class), org.mockito.Mockito.mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class)));

    private final UUID docId = UUID.randomUUID();
    private final UUID selectionId = UUID.randomUUID();
    private final GeneratedDocument document = new GeneratedDocument();

    @BeforeEach
    void setUp() {
        // the entity-level field checks need a database: the lifecycle rule is what is under test here
        doNothing().when(fetcher).validateFieldNames(any(), any());
        document.setId(docId);
        when(documents.findById(docId)).thenReturn(Optional.of(document));
        DocumentSelection existing = new DocumentSelection();
        existing.setGeneratedDocument(document);
        when(repository.findById(selectionId)).thenReturn(Optional.of(existing));
        when(mapper.toEntity(any())).thenReturn(new DocumentSelection());
        when(repository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        loginWith("CUSTOMER_READ");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** Every way selections change, as one call each. */
    static Stream<Arguments> mutations() {
        return Stream.of(
                Arguments.of("saveSelectionsFromRequests", (Consumer<DocumentSelectionLifecycleTest>) t -> t.service
                        .saveSelectionsFromRequests(t.docId, List.of(new SelectionRequest("customers",
                                List.of(UUID.randomUUID()), List.of("companyName"))))),
                Arguments.of("saveSelections", (Consumer<DocumentSelectionLifecycleTest>) t -> t.service
                        .saveSelections(t.docId, List.of(t.request()))),
                Arguments.of("create", (Consumer<DocumentSelectionLifecycleTest>) t -> t.service.create(t.request())),
                Arguments.of("update", (Consumer<DocumentSelectionLifecycleTest>) t -> t.service
                        .update(t.selectionId, t.request())),
                Arguments.of("delete", (Consumer<DocumentSelectionLifecycleTest>) t -> t.service.delete(t.selectionId)),
                Arguments.of("deleteSelectionsByDocumentId", (Consumer<DocumentSelectionLifecycleTest>) t -> t.service
                        .deleteSelectionsByDocumentId(t.docId)));
    }

    static Stream<Arguments> fixedStatesAndMutations() {
        return Stream.of(DocumentStatus.PROCESSING, DocumentStatus.COMPLETED, DocumentStatus.ISSUED,
                DocumentStatus.PENDING_APPROVAL, DocumentStatus.APPROVED, DocumentStatus.CANCELLED,
                DocumentStatus.ARCHIVED)
                .flatMap(status -> mutations().map(m -> Arguments.of(status, m.get()[0], m.get()[1])));
    }

    static Stream<Arguments> mutableStatesAndMutations() {
        return Stream.of(DocumentStatus.DRAFT, DocumentStatus.FAILED)
                .flatMap(status -> mutations().map(m -> Arguments.of(status, m.get()[0], m.get()[1])));
    }

    // ------------------------------------------------------------ fixed once generation started or finished

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("fixedStatesAndMutations")
    void selectionsCannotChangeOnceGenerationStartedOrFinished(DocumentStatus status, String name,
            Consumer<DocumentSelectionLifecycleTest> mutation) {
        document.setStatus(status);
        document.setFileSize(42L);

        assertThatThrownBy(() -> mutation.accept(this)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(status.name());

        assertThat(document.getFileSize()).isEqualTo(42L); // the generated file stays valid
        verify(repository, never()).deleteByGeneratedDocumentId(any());
        verify(repository, never()).saveAll(any());
        verify(repository, never()).save(any());
    }

    // ------------------------------------------------------------ mutable while DRAFT or FAILED

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("mutableStatesAndMutations")
    void selectionsChangeWhileDraftOrFailedAndInvalidateAGeneratedFile(DocumentStatus status, String name,
            Consumer<DocumentSelectionLifecycleTest> mutation) {
        document.setStatus(status);
        document.setFileSize(42L); // e.g. APPROVED -> DRAFT, or a FAILED requeue of a generated document

        mutation.accept(this);

        assertThat(document.getFileSize()).isNull(); // no longer counts as generated: download/email refuse it
        assertThat(document.getStatus()).isEqualTo(status); // the status itself is unchanged
    }

    @Test
    void aDraftWithoutAFileStaysWithoutOne() {
        service.saveSelections(docId, List.of(request()));

        assertThat(document.getFileSize()).isNull();
        verify(repository).saveAll(any());
    }

    // ------------------------------------------------------------ authorization still comes first

    @Test
    void anUnauthorizedChangeIsRejectedAndLeavesTheFileValid() {
        document.setFileSize(42L);
        loginWith("PRODUCT_READ"); // not CUSTOMER_READ

        assertThatThrownBy(() -> service.saveSelections(docId, List.of(request())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId, List.of(new SelectionRequest("customers",
                List.of(UUID.randomUUID()), List.of("companyName"))))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.create(request())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.update(selectionId, request())).isInstanceOf(AccessDeniedException.class);

        assertThat(document.getFileSize()).isEqualTo(42L);
        verify(repository, never()).saveAll(any());
        verify(repository, never()).save(any());
    }

    @Test
    void movingASelectionToAnotherDocumentNeedsBothToBeMutable() {
        UUID otherId = UUID.randomUUID();
        GeneratedDocument other = new GeneratedDocument();
        other.setId(otherId);
        other.setStatus(DocumentStatus.COMPLETED);
        when(documents.findById(otherId)).thenReturn(Optional.of(other));

        assertThatThrownBy(() -> service.update(selectionId, new DocumentSelectionRequest(otherId, "customers",
                List.of(UUID.randomUUID()), List.of("companyName")))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("COMPLETED");

        verify(repository, never()).save(any());
    }

    // ------------------------------------------------------------ NEW-1: purge is a selection change too

    private UUID softDeletedSelection() {
        UUID id = UUID.randomUUID();
        DocumentSelection deleted = new DocumentSelection();
        deleted.setId(id);
        deleted.setGeneratedDocument(document);
        deleted.setActive(false);
        when(repository.findById(id)).thenReturn(Optional.of(deleted));
        return id;
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = DocumentStatus.class, names = { "DRAFT", "FAILED" },
            mode = org.junit.jupiter.params.provider.EnumSource.Mode.EXCLUDE)
    void aSelectionCannotBePurgedOnceGenerationStartedOrFinished(DocumentStatus status) {
        UUID id = softDeletedSelection();
        document.setStatus(status);
        document.setFileSize(42L);

        assertThatThrownBy(() -> service.purge(id)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(status.name());

        assertThat(document.getFileSize()).isEqualTo(42L);
        verify(repository, never()).delete(any(DocumentSelection.class));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = DocumentStatus.class, names = { "DRAFT", "FAILED" })
    void aSelectionIsPurgedWhileDraftOrFailedAndInvalidatesAGeneratedFile(DocumentStatus status) {
        UUID id = softDeletedSelection();
        document.setStatus(status);
        document.setFileSize(42L);

        service.purge(id);

        verify(repository).delete(any(DocumentSelection.class));
        assertThat(document.getFileSize()).isNull();
        assertThat(document.getStatus()).isEqualTo(status);
    }

    @Test
    void anActiveSelectionStillCannotBePurged() {
        assertThatThrownBy(() -> service.purge(selectionId)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must be soft-deleted");

        verify(repository, never()).delete(any(DocumentSelection.class));
    }

    // ------------------------------------------------------------ fixtures

    private DocumentSelectionRequest request() {
        return new DocumentSelectionRequest(docId, "customers", List.of(UUID.randomUUID()), List.of("companyName"));
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }
}
