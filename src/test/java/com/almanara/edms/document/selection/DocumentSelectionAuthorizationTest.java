package com.almanara.edms.document.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.dto.DocumentSelectionRequest;
import com.almanara.edms.document.selection.entity.DocumentSelection;

/** H2: selecting a table needs that entity's READ authority; rejected requests persist nothing. */
class DocumentSelectionAuthorizationTest {

    private final DocumentSelectionRepository repository = mock(DocumentSelectionRepository.class);
    private final DocumentSelectionMapper mapper = mock(DocumentSelectionMapper.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final DataFetcherService fetcher = spy(new DataFetcherService());
    private final DocumentSelectionService service = new DocumentSelectionService(repository, mapper, documents,
            fetcher, new DocumentDataAccess(fetcher, repository, org.mockito.Mockito.mock(com.almanara.edms.document.generated.GeneratedDocumentRepository.class), org.mockito.Mockito.mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class)));
    private final UUID docId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        doNothing().when(fetcher).validateFieldNames(any(), any());
        when(documents.findById(docId)).thenReturn(Optional.of(new GeneratedDocument()));
        when(documents.existsById(docId)).thenReturn(true);
        when(mapper.toEntity(any())).thenReturn(new DocumentSelection());
        when(repository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }

    private DocumentSelectionRequest request(String table) {
        return new DocumentSelectionRequest(docId, table, List.of(UUID.randomUUID()), List.of("firstName"));
    }

    private List<SelectionRequest> requests(String table) {
        return List.of(new SelectionRequest(table, List.of(UUID.randomUUID()), List.of("firstName")));
    }

    // ------------------------------------------------------------ authorized

    @Test
    void userWithEmployeeReadCanSelectEmployees() {
        loginWith("DOCUMENT_CREATE", "EMPLOYEE_READ");

        service.create(request("employees"));
        service.saveSelectionsFromRequests(docId, requests("employees"));
        service.saveSelections(docId, List.of(request("employees")));

        verify(repository).save(any());
        verify(repository, org.mockito.Mockito.times(2)).saveAll(any());
    }

    // ------------------------------------------------------------ missing EMPLOYEE_READ

    @Test
    void createWithoutEmployeeReadIsRejectedAndNothingIsSaved() {
        loginWith("DOCUMENT_CREATE", "CUSTOMER_READ");

        assertThatThrownBy(() -> service.create(request("employees"))).isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).save(any());
    }

    @Test
    void updateWithoutEmployeeReadIsRejectedAndNothingIsSaved() {
        loginWith("DOCUMENT_UPDATE");

        assertThatThrownBy(() -> service.update(UUID.randomUUID(), request("employees")))
                .isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).save(any());
    }

    @Test
    void saveSelectionsFromRequestsWithoutEmployeeReadDeletesAndSavesNothing() {
        loginWith("DOCUMENT_GENERATE");

        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId, requests("employees")))
                .isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).deleteByGeneratedDocumentId(any());
        verify(repository, never()).saveAll(any());
    }

    @Test
    void batchSaveWithoutEmployeeReadIsRejectedAndNothingIsSaved() {
        loginWith("DOCUMENT_CREATE");

        assertThatThrownBy(() -> service.saveSelections(docId, List.of(request("employees"))))
                .isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).deleteByGeneratedDocumentId(any());
        verify(repository, never()).saveAll(any());
    }

    @Test
    void oneUnauthorizedTableRejectsTheWholeRequestBeforeAnyDelete() {
        loginWith("CUSTOMER_READ");

        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId, List.of(
                requests("customers").get(0), requests("employees").get(0))))
                .isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).deleteByGeneratedDocumentId(any());
        verify(repository, never()).saveAll(any());
    }

    // ------------------------------------------------------------ settings and port aliases

    @Test
    void systemSettingsNeedSettingsRead() {
        loginWith("DOCUMENT_CREATE", "EMPLOYEE_READ");
        assertThatThrownBy(() -> service.create(request("system_settings")))
                .isInstanceOf(AccessDeniedException.class);

        loginWith("DOCUMENT_CREATE", "SETTINGS_READ");
        service.create(request("system_settings"));
    }

    @Test
    void portAliasesNeedPortRead() {
        loginWith("DOCUMENT_CREATE", "COUNTRY_READ");
        for (String table : List.of("loading_ports", "discharge_ports", "ports")) {
            assertThatThrownBy(() -> service.create(request(table))).as(table)
                    .isInstanceOf(AccessDeniedException.class);
        }

        loginWith("DOCUMENT_CREATE", "PORT_READ");
        for (String table : List.of("loading_ports", "discharge_ports", "ports")) {
            service.create(request(table));
        }
    }

    @Test
    void unauthenticatedCallerIsRejected() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> service.create(request("customers"))).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(repository);
    }

    // ------------------------------------------------------------ DE-01: reading selections (their row ids)

    private DocumentSelection storedEmployeeSelection() {
        DocumentSelection selection = new DocumentSelection();
        selection.setTableName("employees");
        selection.setFieldNames(List.of("firstName"));
        UUID id = UUID.randomUUID();
        selection.setId(id);
        when(repository.findById(id)).thenReturn(Optional.of(selection));
        when(repository.findByGeneratedDocumentId(docId)).thenReturn(List.of(selection));
        when(repository.findByGeneratedDocumentIdAndActiveTrue(docId)).thenReturn(List.of(selection));
        return selection;
    }

    @Test
    void readingASelectionOfATableTheCallerCannotReadIs403() {
        DocumentSelection selection = storedEmployeeSelection();
        loginWith("DOCUMENT_READ");

        assertThatThrownBy(() -> service.findById(selection.getId())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.getSelectionsByDocumentId(docId)).isInstanceOf(AccessDeniedException.class);
        verify(mapper, never()).toResponse(any());
    }

    @Test
    void readingASelectionOfATableTheCallerCanReadWorks() {
        DocumentSelection selection = storedEmployeeSelection();
        loginWith("DOCUMENT_READ", "EMPLOYEE_READ");

        service.findById(selection.getId());
        assertThat(service.getSelectionsByDocumentId(docId).documentId()).isEqualTo(docId);
        verify(mapper, org.mockito.Mockito.times(2)).toResponse(selection);
    }

    @Test
    void listingsAreRestrictedToTheTablesTheCallerCanRead() {
        loginWith("DOCUMENT_READ", "CUSTOMER_READ");
        @SuppressWarnings("unchecked")
        jakarta.persistence.criteria.Root<DocumentSelection> root = mock(jakarta.persistence.criteria.Root.class);
        @SuppressWarnings("unchecked")
        jakarta.persistence.criteria.Path<Object> tableName = mock(jakarta.persistence.criteria.Path.class);
        when(root.get("tableName")).thenReturn(tableName);

        service.listRestriction().toPredicate(root, null, mock(jakarta.persistence.criteria.CriteriaBuilder.class));

        @SuppressWarnings({ "unchecked", "rawtypes" })
        org.mockito.ArgumentCaptor<java.util.Collection<?>> tables = (org.mockito.ArgumentCaptor) org.mockito.ArgumentCaptor
                .forClass(java.util.Collection.class);
        verify(tableName).in(tables.capture());
        assertThat(new java.util.ArrayList<Object>(tables.getValue())).contains("customers")
                .doesNotContain("employees");
    }

    @Test
    @SuppressWarnings("unchecked")
    void aCallerWhoCanReadNoTableListsNothing() {
        loginWith("DOCUMENT_READ");
        jakarta.persistence.criteria.CriteriaBuilder cb = mock(jakarta.persistence.criteria.CriteriaBuilder.class);

        service.listRestriction().toPredicate(mock(jakarta.persistence.criteria.Root.class), null, cb);

        verify(cb).disjunction();
    }

    @Test
    @SuppressWarnings("unchecked")
    void bothListingsApplyTheRestriction() {
        loginWith("DOCUMENT_READ", "CUSTOMER_READ");
        DocumentSelectionService spied = org.mockito.Mockito.spy(service);
        when(repository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(org.springframework.data.domain.Page.empty());

        spied.findAll(List.of(), null, org.springframework.data.domain.PageRequest.of(0, 20));
        spied.findAllDeleted(List.of(), null, org.springframework.data.domain.PageRequest.of(0, 20));

        verify(spied, org.mockito.Mockito.times(2)).listRestriction();
    }

    // ------------------------------------------------------------ NEW-1: soft-deleted selections

    @Test
    void readingADocumentsSelectionsReturnsOnlyItsCurrentOnes() {
        DocumentSelection current = new DocumentSelection();
        current.setTableName("customers");
        current.setFieldNames(List.of("companyName"));
        DocumentSelection deleted = new DocumentSelection();
        deleted.setTableName("employees");
        deleted.setFieldNames(List.of("firstName"));
        deleted.setActive(false);
        when(repository.findByGeneratedDocumentId(docId)).thenReturn(List.of(current, deleted));
        when(repository.findByGeneratedDocumentIdAndActiveTrue(docId)).thenReturn(List.of(current));
        loginWith("DOCUMENT_READ", "CUSTOMER_READ"); // the deleted selection's table is not readable

        assertThat(service.getSelectionsByDocumentId(docId).selections()).hasSize(1);
        verify(mapper).toResponse(current);
        verify(mapper, never()).toResponse(deleted);
    }

    @Test
    void theInheritedDeletedListingAndPurgeNeedTheSeededSelectionAuthorities() throws Exception {
        java.lang.reflect.Method listDeleted = DocumentSelectionController.class.getMethod("listDeleted", List.class,
                String.class, org.springframework.data.domain.Pageable.class);
        java.lang.reflect.Method purge = DocumentSelectionController.class.getMethod("purge", UUID.class);

        // declared on the selection controller itself, not inherited unprotected from AbstractCrudController
        assertThat(listDeleted.getDeclaringClass()).isEqualTo(DocumentSelectionController.class);
        assertThat(purge.getDeclaringClass()).isEqualTo(DocumentSelectionController.class);
        assertThat(listDeleted.getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class).value())
                .isEqualTo("hasAuthority('DOCUMENT_SELECTION_VIEW_DELETED')");
        assertThat(purge.getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class).value())
                .isEqualTo("hasAuthority('DOCUMENT_SELECTION_PURGE')");
    }
}
