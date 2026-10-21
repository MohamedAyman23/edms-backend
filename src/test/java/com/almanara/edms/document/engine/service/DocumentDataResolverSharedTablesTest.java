package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.almanara.edms.company.CompanyRepository;
import com.almanara.edms.company.entity.Company;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.shipment.entity.Container;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;

/**
 * Spec 011 T024: composing an item's selections with shipment tables resolved once for the batch gives exactly what
 * {@code resolve()} gives for the same document (the bulk snapshot must not diverge from the live resolution).
 *
 * <p>The two methods do not exist until T025, so they are looked up by reflection: the test compiles now and fails
 * with a message naming the missing method. The four equivalence cases are written against the approved signatures
 * and compare the composed result to {@code resolve()}; they only become meaningful once the methods exist.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DocumentDataResolverSharedTablesTest {

    @Mock DocumentSelectionRepository selectionRepository;
    @Mock ShipmentRepository shipmentRepository;
    @Mock DataFetcherService dataFetcherService;
    @Mock CompanyRepository companyRepository;
    @InjectMocks DocumentDataResolver resolver;

    private final UUID docId = UUID.randomUUID();
    private GeneratedDocument doc;
    private Shipment shipment;

    @BeforeEach
    void setUp() {
        doc = new GeneratedDocument();
        doc.setId(docId);
        shipment = new Shipment();
        shipment.setId(UUID.randomUUID());
        Container container = new Container();
        container.setId(UUID.randomUUID());
        shipment.getContainers().add(container);
        doc.setShipment(shipment);
        lenient().when(shipmentRepository.findById(shipment.getId())).thenReturn(Optional.of(shipment));
        lenient().when(companyRepository.findByActiveTrue()).thenReturn(Optional.empty());
        lenient().doReturn(Object.class).when(dataFetcherService).resolveEntityClass(any());
        lenient().when(dataFetcherService.getBasicFields(any())).thenReturn(List.of("id"));
        lenient().when(dataFetcherService.fetchData(any(), any(), any()))
                .thenAnswer(inv -> List.of(Map.of("id", "row")));
    }

    // ---------- the approved signatures ----------

    @Test
    void resolveShipmentTablesIsPublicWithTheApprovedSignature() {
        Method method = find("resolveShipmentTables", UUID.class);

        assertThat(Modifier.isPublic(method.getModifiers())).isTrue();
        assertThat(method.getGenericReturnType().getTypeName())
                .isEqualTo("java.util.List<com.almanara.edms.document.engine.dto.TableData>");
    }

    @Test
    void composeWithShipmentTablesIsPublicWithTheApprovedSignature() {
        Method method = find("composeWithShipmentTables", List.class, List.class);

        assertThat(Modifier.isPublic(method.getModifiers())).isTrue();
        assertThat(method.getGenericReturnType().getTypeName())
                .isEqualTo("java.util.List<com.almanara.edms.document.engine.dto.TableData>");
        assertThat(typeArgument(method.getGenericParameterTypes()[0]))
                .isEqualTo(DocumentSelection.class.getName());
        assertThat(typeArgument(method.getGenericParameterTypes()[1])).isEqualTo(TableData.class.getName());
    }

    // ---------- equivalence with resolve() ----------

    @Test
    void aSelectionOverridesTheShipmentsVersionOfTheSameTable() {
        // case-insensitive, like resolve(): "Shipments" covers the shipment's own "shipments" table
        assertEquivalent(List.of(selection("Shipments")));
    }

    @Test
    void shipmentTablesNotCoveredBySelectionsAreAdded() {
        assertEquivalent(List.of(selection("customers")));
    }

    @Test
    void emptySelectionsGiveTheShipmentTablesOnly() {
        assertEquivalent(List.of());
    }

    @Test
    void aMissingCompanyContributesNoCompanyTableAndAPresentOneDoes() {
        assertEquivalent(List.of(selection("customers")));

        Company company = new Company();
        company.setId(UUID.randomUUID());
        when(companyRepository.findByActiveTrue()).thenReturn(Optional.of(company));
        assertEquivalent(List.of(selection("customers")));
    }

    // ---------- selection order (AUD-22 owner decision) ----------

    @Test
    void selectionsAreOrderedByTrimmedLowerCaseTableNameWhateverTheInputOrder() {
        List<DocumentSelection> given = List.of(selection(" Shipments "), selection("countries"),
                selection("Customers"));

        for (List<DocumentSelection> input : List.of(given, given.reversed())) {
            when(selectionRepository.findByGeneratedDocumentIdAndActiveTrue(docId)).thenReturn(input);

            assertThat(resolver.resolve(doc)).extracting(TableData::tableName).startsWith("countries", "Customers",
                    " Shipments ");
            assertThat(resolver.composeWithShipmentTables(input, List.of())).extracting(TableData::tableName)
                    .containsExactly("countries", "Customers", " Shipments ");
        }
    }

    @Test
    void twoSelectionsOfTheSameTableAreOrderedByIdWithANullIdLast() {
        // Java's UUID order (UUID.compareTo) compares the two halves as signed longs, unlike PostgreSQL's byte order;
        // both ids here have a non-negative upper half, so the two orders agree on them
        UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID high = UUID.fromString("7fffffff-0000-0000-0000-000000000001");
        DocumentSelection first = selection("customers", low);
        DocumentSelection second = selection("CUSTOMERS", high);
        DocumentSelection unsaved = selection("customers", null);
        lenient().when(dataFetcherService.fetchData(any(), any(), any()))
                .thenAnswer(inv -> List.of(Map.of("row", ((List<?>) inv.getArgument(1)).get(0))));

        for (List<DocumentSelection> input : List.of(List.of(unsaved, second, first), List.of(first, unsaved, second))) {
            assertThat(resolver.composeWithShipmentTables(input, List.of()))
                    .extracting(table -> table.rows().get(0).get("row"))
                    .containsExactly(first.getRowIds().get(0), second.getRowIds().get(0), unsaved.getRowIds().get(0));
        }
    }

    // ---------- null input ----------

    @Test
    void nullSelectionsAreRejectedNotTreatedAsEmpty() {
        assertThatThrownBy(() -> resolver.composeWithShipmentTables(null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nullShipmentTablesAreRejectedNotTreatedAsEmpty() {
        assertThatThrownBy(() -> resolver.composeWithShipmentTables(List.of(), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void emptyShipmentTablesAreValidAndGiveOnlyTheSelections() {
        assertThat(resolver.composeWithShipmentTables(List.of(selection("customers")), List.of()))
                .extracting(TableData::tableName).containsExactly("customers");
    }

    // ---------- helpers ----------

    private void assertEquivalent(List<DocumentSelection> selections) {
        when(selectionRepository.findByGeneratedDocumentIdAndActiveTrue(docId)).thenReturn(selections);

        List<TableData> expected = resolver.resolve(doc);
        List<TableData> shared = invoke(find("resolveShipmentTables", UUID.class), shipment.getId());
        List<TableData> composed = invoke(find("composeWithShipmentTables", List.class, List.class), selections,
                shared);

        assertThat(composed).isEqualTo(expected);
    }

    private DocumentSelection selection(String table, UUID id) {
        DocumentSelection selection = selection(table);
        selection.setId(id);
        return selection;
    }

    private DocumentSelection selection(String table) {
        DocumentSelection selection = new DocumentSelection();
        selection.setTableName(table);
        selection.setRowIds(List.of(UUID.randomUUID()));
        selection.setFieldNames(List.of("name"));
        return selection;
    }

    private static Method find(String name, Class<?>... parameterTypes) {
        try {
            return DocumentDataResolver.class.getMethod(name, parameterTypes);
        } catch (NoSuchMethodException e) {
            throw new AssertionError("DocumentDataResolver." + name + " with the approved signature does not exist yet"
                    + " (T025)", e);
        }
    }

    @SuppressWarnings("unchecked")
    private List<TableData> invoke(Method method, Object... args) {
        try {
            return (List<TableData>) method.invoke(resolver, args);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        } catch (InvocationTargetException e) {
            throw new AssertionError(e.getCause());
        }
    }

    private static String typeArgument(Type parameterType) {
        return ((ParameterizedType) parameterType).getActualTypeArguments()[0].getTypeName();
    }
}
