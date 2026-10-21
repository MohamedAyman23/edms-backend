package com.almanara.edms.document.engine.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.company.CompanyRepository;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.exception.DocumentGenerationException;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.shipment.entity.Container;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;

import lombok.RequiredArgsConstructor;

/**
 * Resolves the data a synced document renders from.
 *
 * <p>Two sources, in this order of precedence:
 * <ol>
 *   <li>the document's {@code document_selections} (explicit table / rows / fields), and</li>
 *   <li>the parent shipment (via {@code generated_documents.shipment_id}): the shipment itself,
 *       its containers, and the parties, ports and terms it points at, each exposed under the
 *       table name templates already use for them ({@code shipments.vessel},
 *       {@code containers.sealNumber}, {@code consignees.name}, ...).</li>
 * </ol>
 * A table covered by an explicit selection is never overridden by the shipment's version of it,
 * so selections keep working exactly as before.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DocumentDataResolver {

        private final DocumentSelectionRepository selectionRepository;
        private final ShipmentRepository shipmentRepository;
        private final DataFetcherService dataFetcherService;
        private final CompanyRepository companyRepository;

        public List<TableData> resolve(GeneratedDocument document) {
                List<DocumentSelection> selections = selectionRepository.findByGeneratedDocumentIdAndActiveTrue(document.getId());
                return merge(selections, () -> document.getShipment() == null
                                ? List.of()
                                : shipmentTables(document.getShipment().getId()));
        }

        /**
         * The shipment's tables for a bulk batch, resolved once and shared by its items (spec 011). The same
         * resolution {@link #resolve} uses, including its active-shipment filter and its failure.
         */
        public List<TableData> resolveShipmentTables(UUID shipmentId) {
                return shipmentTables(shipmentId);
        }

        /**
         * What {@link #resolve} returns for a document with these selections and a shipment whose tables are already
         * resolved: the selections' tables first, then the shipment tables no selection covers. An empty
         * {@code shipmentTables} (a document without a shipment) is valid.
         *
         * @throws IllegalArgumentException when either argument is null
         */
        public List<TableData> composeWithShipmentTables(List<DocumentSelection> selections,
                        List<TableData> shipmentTables) {
                if (selections == null) {
                        throw new IllegalArgumentException("Selections are required.");
                }
                if (shipmentTables == null) {
                        throw new IllegalArgumentException("Shipment tables are required.");
                }
                return merge(selections, () -> shipmentTables);
        }

        /** Selection order for {@link #merge} (AUD-22 owner decision): normalized table name, then id, nulls last. */
        private static final Comparator<DocumentSelection> SELECTION_ORDER = Comparator
                        .comparing((DocumentSelection selection) -> selection.getTableName().trim().toLowerCase(Locale.ROOT))
                        .thenComparing(DocumentSelection::getId, Comparator.nullsLast(Comparator.naturalOrder()));

        /**
         * The one merge behind {@link #resolve} and {@link #composeWithShipmentTables}. The shipment tables are
         * supplied lazily so they are still resolved after the selections' rows, as before.
         */
        private List<TableData> merge(List<DocumentSelection> selections, Supplier<List<TableData>> shipmentTables) {
                // Selections are read without an order (AUD-22): sort them so resolve() and a bulk snapshot list the
                // same tables in the same order, also when two selections name the same table
                List<DocumentSelection> ordered = selections.stream().sorted(SELECTION_ORDER).toList();
                List<TableData> tables = new ArrayList<>(selectionTables(ordered));

                Set<String> covered = new HashSet<>();
                for (DocumentSelection selection : selections) {
                        covered.add(selection.getTableName().trim().toLowerCase(Locale.ROOT));
                }
                for (TableData table : shipmentTables.get()) {
                        if (!covered.contains(table.tableName())) {
                                tables.add(table);
                        }
                }
                return tables;
        }

        /**
         * The selections' rows. A selection with relation fields (items.productName) also loads its child rows;
         * a flat selection is exactly the plain fetch.
         */
        private List<TableData> selectionTables(List<DocumentSelection> selections) {
                List<TableData> tables = new ArrayList<>();
                for (DocumentSelection selection : selections) {
                        Class<?> entityClass = dataFetcherService.resolveEntityClass(selection.getTableName());
                        if (entityClass == null) {
                                throw new DocumentGenerationException("Unknown data table: " + selection.getTableName());
                        }
                        List<Map<String, Object>> rows = RelationRegistry.hasRelationFields(selection.getFieldNames())
                                        ? dataFetcherService.fetchWithRelations(selection.getTableName(), entityClass,
                                                        selection.getRowIds(), selection.getFieldNames())
                                        : dataFetcherService.fetchData(entityClass, selection.getRowIds(),
                                                        selection.getFieldNames());
                        tables.add(new TableData(selection.getTableName(), rows));
                }
                return tables;
        }

        /**
         * A replacement snapshot may only hold registered tables (spec 009 FR-012), each with a rows list.
         *
         * @throws IllegalArgumentException for a missing snapshot, an unnamed or unknown table, or a table without rows
         */
        public void requireRegisteredTables(List<TableData> snapshot) {
                if (snapshot == null) {
                        throw new IllegalArgumentException("A snapshot is required.");
                }
                for (TableData table : snapshot) {
                        if (table == null || table.tableName() == null || table.tableName().isBlank()) {
                                throw new IllegalArgumentException("Every snapshot table needs a table name.");
                        }
                        if (!dataFetcherService.isTableRegistered(table.tableName())) {
                                throw new IllegalArgumentException("Unknown data table: " + table.tableName());
                        }
                        if (table.rows() == null) {
                                throw new IllegalArgumentException(
                                                "Snapshot table " + table.tableName() + " needs a rows list.");
                        }
                }
        }

        /** True if the document has anything to render from: a shipment or at least one selection. */
        public boolean hasSource(GeneratedDocument document) {
                return document.getShipment() != null
                                || selectionRepository.existsByGeneratedDocumentId(document.getId());
        }

        List<TableData> shipmentTables(UUID shipmentId) {
                Shipment shipment = shipmentRepository.findById(shipmentId)
                                .filter(Shipment::isActive)
                                .orElseThrow(() -> new DocumentGenerationException(
                                                "Shipment not found for document: " + shipmentId));

                List<TableData> tables = new ArrayList<>();
                shipmentSources(shipment).forEach((tableName, ids) -> add(tables, tableName, ids));
                return tables;
        }

        /**
         * The tables the document's shipment link adds to its data: names only, nothing is fetched. Empty without a
         * shipment. Authorization input: reading the document's data reads these tables too.
         */
        public List<String> shipmentTableNames(GeneratedDocument document) {
                if (document.getShipment() == null) {
                        return List.of();
                }
                return contributedTableNames(document.getShipment());
        }

        /**
         * The same names for a shipment given by id (spec 011 strict check): names only, nothing is fetched beyond
         * the shipment, its container ids and its link ids. It reads the shipment without the documents graph that
         * {@code findById} loads, because only the contributed tables matter here.
         *
         * @throws ResourceNotFoundException when the shipment does not exist or is not active
         */
        public List<String> shipmentTableNames(UUID shipmentId) {
                Shipment shipment = shipmentRepository.findPlainById(shipmentId)
                                .filter(Shipment::isActive)
                                .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + shipmentId));
                return contributedTableNames(shipment);
        }

        private List<String> contributedTableNames(Shipment shipment) {
                return shipmentSources(shipment).entrySet().stream()
                                .filter(entry -> !entry.getValue().isEmpty())
                                .map(Map.Entry::getKey)
                                .toList();
        }

        /** Table name to the row ids the shipment contributes to it; the single list both reads above use. */
        private Map<String, List<UUID>> shipmentSources(Shipment shipment) {
                Map<String, List<UUID>> sources = new LinkedHashMap<>();
                sources.put("shipments", List.of(shipment.getId()));
                sources.put("containers", shipment.getContainers().stream().map(Container::getId).toList());
                sources.put("customers", idOf(shipment.getCustomer()));
                sources.put("consignees", idOf(shipment.getConsignee()));
                sources.put("notify_parties", idOf(shipment.getNotifyParty()));
                sources.put("loading_ports", idOf(shipment.getPortOfLoading()));
                sources.put("discharge_ports", idOf(shipment.getPortOfDischarge()));
                sources.put("incoterms", idOf(shipment.getIncoterm()));
                sources.put("shipping_terms", idOf(shipment.getShippingTerm()));
                sources.put("shipping_lines", idOf(shipment.getShippingLine()));
                sources.put("freight_forwarders", idOf(shipment.getFreightForwarder()));
                // The exporter (single-tenant): the active company profile.
                companyRepository.findByActiveTrue().ifPresent(c -> sources.put("companies", List.of(c.getId())));
                return sources;
        }

        private void add(List<TableData> tables, String tableName, List<UUID> ids) {
                if (ids.isEmpty()) {
                        return;
                }
                Class<?> entityClass = dataFetcherService.resolveEntityClass(tableName);
                tables.add(new TableData(tableName,
                                dataFetcherService.fetchData(entityClass, ids,
                                                dataFetcherService.getBasicFields(entityClass))));
        }

        private static List<UUID> idOf(com.almanara.edms.common.entity.BaseEntity entity) {
                return entity == null ? List.of() : List.of(entity.getId());
        }
}
