package com.almanara.edms.document.selection;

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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.relation.RelationDefinition;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.dto.DocumentSelectionRequest;
import com.almanara.edms.document.selection.entity.DocumentSelection;

/**
 * M1a: a selection that reads related rows needs the read authority of the related table as well as the parent's,
 * and an invalid relation is rejected before anything is deleted or saved.
 */
class DocumentSelectionRelationAuthorizationTest {

    private final DocumentSelectionRepository repository = mock(DocumentSelectionRepository.class);
    private final DocumentSelectionMapper mapper = mock(DocumentSelectionMapper.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final DataFetcherService fetcher = spy(new DataFetcherService());
    private final DocumentSelectionService service = new DocumentSelectionService(repository, mapper, documents,
            fetcher, new DocumentDataAccess(fetcher, repository, org.mockito.Mockito.mock(com.almanara.edms.document.generated.GeneratedDocumentRepository.class), org.mockito.Mockito.mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class)));
    private final UUID docId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        // the entity-level field checks need a database: authorization is what is under test here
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

    /** A registry whose child table has a different authority than the parent, so the two checks can be told apart. */
    private void relateOrdersToEmployees() {
        ReflectionTestUtils.setField(fetcher, "relationRegistry", new RelationRegistry(List.of(
                new RelationDefinition("orders", "items", "employees", "order", List.of()))));
    }

    private List<SelectionRequest> requests(String table, String... fields) {
        return List.of(new SelectionRequest(table, List.of(UUID.randomUUID()), List.of(fields)));
    }

    private DocumentSelectionRequest request(String table, String... fields) {
        return new DocumentSelectionRequest(docId, table, List.of(UUID.randomUUID()), List.of(fields));
    }

    // ------------------------------------------------------------ parent and child authority

    @Test
    void aUserWithTheParentAndTheChildAuthorityMaySelectRelationFields() {
        relateOrdersToEmployees();
        loginWith("DOCUMENT_CREATE", "ORDER_READ", "EMPLOYEE_READ");

        service.saveSelectionsFromRequests(docId, requests("orders", "orderNumber", "items.firstName"));
        service.create(request("orders", "orderNumber", "items.firstName"));

        verify(repository).saveAll(any());
        verify(repository).save(any());
    }

    @Test
    void theParentAuthorityAloneIsNotEnoughToReadRelatedRows() {
        relateOrdersToEmployees();
        loginWith("DOCUMENT_CREATE", "ORDER_READ");

        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId,
                requests("orders", "orderNumber", "items.firstName")))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("EMPLOYEE_READ");
        assertThatThrownBy(() -> service.create(request("orders", "items.firstName")))
                .isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).deleteByGeneratedDocumentId(any());
        verify(repository, never()).saveAll(any());
        verify(repository, never()).save(any());
    }

    @Test
    void theChildAuthorityAloneIsNotEnoughEither() {
        relateOrdersToEmployees();
        loginWith("DOCUMENT_CREATE", "EMPLOYEE_READ");

        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId, requests("orders", "items.firstName")))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("ORDER_READ");
        verify(repository, never()).saveAll(any());
    }

    @Test
    void aFlatSelectionNeedsOnlyTheParentAuthorityAsBefore() {
        relateOrdersToEmployees();
        loginWith("DOCUMENT_CREATE", "ORDER_READ");

        service.saveSelectionsFromRequests(docId, requests("orders", "orderNumber"));

        verify(repository).saveAll(any());
    }

    @Test
    void theStandardOrdersItemsRelationNeedsOrderReadForBothTables() {
        loginWith("DOCUMENT_CREATE", "ORDER_READ");

        service.saveSelectionsFromRequests(docId, requests("orders", "orderNumber", "items.productName"));

        verify(repository).saveAll(any());
    }

    // ------------------------------------------------------------ invalid relations

    @Test
    void anUnknownRelationIsRejectedBeforeAnythingIsDeletedOrSaved() {
        loginWith("DOCUMENT_CREATE", "ORDER_READ");

        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId, requests("orders", "lines.productName")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown relation");
        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId, requests("orders", "items.lines.sku")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown relation 'items.lines'");
        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId,
                requests("orders", "items.a.b.c.sku")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("too deep");

        verify(repository, never()).deleteByGeneratedDocumentId(any());
        verify(repository, never()).saveAll(any());
    }

    // ------------------------------------------------------------ M1d: every table of a relation chain

    /** customers.orders (ORDER_READ) then orders.items, here over employees (EMPLOYEE_READ). */
    private void relateCustomersOrdersEmployees() {
        ReflectionTestUtils.setField(fetcher, "relationRegistry", new RelationRegistry(List.of(
                new RelationDefinition("customers", "orders", "orders", "customer", List.of()),
                new RelationDefinition("orders", "items", "employees", "order", List.of()))));
    }

    @Test
    void aDeepSelectionNeedsTheAuthorityOfEveryTableOfTheChain() {
        relateCustomersOrdersEmployees();
        loginWith("DOCUMENT_CREATE", "CUSTOMER_READ", "ORDER_READ", "EMPLOYEE_READ");

        service.saveSelectionsFromRequests(docId, requests("customers", "name", "orders.items.firstName"));

        verify(repository).saveAll(any());
    }

    @Test
    void aDeepSelectionWithoutTheMiddleOrTheLastAuthorityIsRejected() {
        relateCustomersOrdersEmployees();

        loginWith("DOCUMENT_CREATE", "CUSTOMER_READ", "EMPLOYEE_READ");
        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId,
                requests("customers", "orders.items.firstName")))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("ORDER_READ");

        loginWith("DOCUMENT_CREATE", "CUSTOMER_READ", "ORDER_READ");
        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId,
                requests("customers", "orders.items.firstName")))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("EMPLOYEE_READ");

        loginWith("DOCUMENT_CREATE", "ORDER_READ", "EMPLOYEE_READ");
        assertThatThrownBy(() -> service.create(request("customers", "orders.items.firstName")))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("CUSTOMER_READ");

        verify(repository, never()).deleteByGeneratedDocumentId(any());
        verify(repository, never()).saveAll(any());
        verify(repository, never()).save(any());
    }

    // ------------------------------------------------------------ DE-16B: the standard customers.orders.items chain

    @Test
    void theStandardCustomersOrdersItemsChainNeedsCustomerReadAndOrderRead() {
        loginWith("DOCUMENT_CREATE", "CUSTOMER_READ", "ORDER_READ");

        service.saveSelectionsFromRequests(docId, requests("customers", "companyName", "orders.items.productName"));

        verify(repository).saveAll(any());
    }

    @Test
    void theStandardChainIsDeniedWithoutOrderReadOrWithoutCustomerRead() {
        loginWith("DOCUMENT_CREATE", "CUSTOMER_READ");
        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId,
                requests("customers", "companyName", "orders.orderNumber")))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("ORDER_READ");
        assertThatThrownBy(() -> service.create(request("customers", "orders.items.productName")))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("ORDER_READ");

        loginWith("DOCUMENT_CREATE", "ORDER_READ");
        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId,
                requests("customers", "orders.items.productName")))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("CUSTOMER_READ");

        verify(repository, never()).deleteByGeneratedDocumentId(any());
        verify(repository, never()).saveAll(any());
        verify(repository, never()).save(any());
    }

    @Test
    void aBrokenChainIsRejectedAsUnknown() {
        relateCustomersOrdersEmployees();
        loginWith("DOCUMENT_CREATE", "CUSTOMER_READ", "ORDER_READ", "EMPLOYEE_READ");

        assertThatThrownBy(() -> service.saveSelectionsFromRequests(docId, requests("customers", "items.firstName")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown relation 'items'");
        verify(repository, never()).saveAll(any());
    }
}
