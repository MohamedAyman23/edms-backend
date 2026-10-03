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
            fetcher);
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
}
