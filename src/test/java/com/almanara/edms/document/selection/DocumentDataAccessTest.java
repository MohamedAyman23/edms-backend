package com.almanara.edms.document.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.document.engine.relation.RelationDefinition;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.selection.entity.DocumentSelection;

/**
 * DE-01: reading a document's data, or anything generated from it, needs the read authority of every table its
 * selections read (the selected table and each related table), failing closed; a document without selections needs
 * none.
 */
class DocumentDataAccessTest {

    private final DataFetcherService fetcher = new DataFetcherService();
    private final DocumentSelectionRepository selections = mock(DocumentSelectionRepository.class);
    private final DocumentDataAccess access = new DocumentDataAccess(fetcher, selections, org.mockito.Mockito.mock(com.almanara.edms.document.generated.GeneratedDocumentRepository.class), org.mockito.Mockito.mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class));
    private final UUID docId = UUID.randomUUID();

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aDocumentNeedsTheReadAuthorityOfItsSelectedTable() {
        givenSelections(selection("employees", "firstName"));

        loginWith("DOCUMENT_DOWNLOAD");
        assertThatThrownBy(() -> access.requireDocumentDataReadable(docId)).isInstanceOf(AccessDeniedException.class);

        loginWith("DOCUMENT_DOWNLOAD", "EMPLOYEE_READ");
        assertThatCode(() -> access.requireDocumentDataReadable(docId)).doesNotThrowAnyException();
    }

    @Test
    void aDocumentNeedsEveryOneOfItsSelections() {
        givenSelections(selection("customers", "companyName"), selection("employees", "firstName"));
        loginWith("CUSTOMER_READ");

        assertThatThrownBy(() -> access.requireDocumentDataReadable(docId)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aRelationSelectionNeedsTheRootAndEveryRelatedTable() {
        // orders.items read employees here, so the two authorities can be told apart
        ReflectionTestUtils.setField(fetcher, "relationRegistry", new RelationRegistry(List.of(
                new RelationDefinition("orders", "items", "employees", "order", List.of()))));
        givenSelections(selection("orders", "orderNumber", "items.firstName"));

        loginWith("ORDER_READ");
        assertThatThrownBy(() -> access.requireDocumentDataReadable(docId)).isInstanceOf(AccessDeniedException.class);
        loginWith("EMPLOYEE_READ");
        assertThatThrownBy(() -> access.requireDocumentDataReadable(docId)).isInstanceOf(AccessDeniedException.class);
        loginWith("ORDER_READ", "EMPLOYEE_READ");
        assertThatCode(() -> access.requireDocumentDataReadable(docId)).doesNotThrowAnyException();
    }

    @Test
    void anUnknownTableOrAnInvalidRelationFailsClosed() {
        loginWith("CUSTOMER_READ", "EMPLOYEE_READ", "ORDER_READ");

        givenSelections(selection("secret_table", "x"));
        assertThatThrownBy(() -> access.requireDocumentDataReadable(docId)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> access.requireTableReadable("secret_table"))
                .isInstanceOf(AccessDeniedException.class);

        givenSelections(selection("customers", "nope.companyName"));
        assertThatThrownBy(() -> access.requireDocumentDataReadable(docId)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aDocumentWithoutSelectionsNeedsNoDataAuthority() {
        givenSelections();
        loginWith("DOCUMENT_DOWNLOAD");

        assertThatCode(() -> access.requireDocumentDataReadable(docId)).doesNotThrowAnyException();
    }

    @Test
    void anUnauthenticatedCallerCannotReadAnySelectedData() {
        givenSelections(selection("customers", "companyName"));

        assertThatThrownBy(() -> access.requireDocumentDataReadable(docId)).isInstanceOf(AccessDeniedException.class);
        assertThat(access.readableTables()).isEmpty();
    }

    @Test
    void readableTablesAreTheRegisteredTablesWhoseAuthorityTheCallerHolds() {
        loginWith("CUSTOMER_READ", "DOCUMENT_READ");

        assertThat(access.readableTables()).contains("customers").doesNotContain("employees", "orders");
    }

    /** NEW-1: a file generated before a selection was deleted may still hold its data, so the check still covers it. */
    @Test
    void aDeletedSelectionStillCountsForReadingTheDocument() {
        DocumentSelection deleted = selection("employees", "firstName");
        deleted.setActive(false);
        givenSelections(deleted);
        when(selections.findByGeneratedDocumentIdAndActiveTrue(docId)).thenReturn(List.of());
        loginWith("DOCUMENT_DOWNLOAD");

        assertThatThrownBy(() -> access.requireDocumentDataReadable(docId)).isInstanceOf(AccessDeniedException.class);
    }

    private DocumentSelection selection(String table, String... fields) {
        DocumentSelection selection = new DocumentSelection();
        selection.setTableName(table);
        selection.setFieldNames(List.of(fields));
        return selection;
    }

    private void givenSelections(DocumentSelection... rows) {
        when(selections.findByGeneratedDocumentId(docId)).thenReturn(List.of(rows));
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }
}
