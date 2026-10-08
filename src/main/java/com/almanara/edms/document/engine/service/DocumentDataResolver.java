package com.almanara.edms.document.engine.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
                List<TableData> tables = new ArrayList<>(selectionTables(selections));

                if (document.getShipment() != null) {
                        Set<String> covered = new HashSet<>();
                        for (DocumentSelection selection : selections) {
                                covered.add(selection.getTableName().trim().toLowerCase(Locale.ROOT));
                        }
                        for (TableData table : shipmentTables(document.getShipment().getId())) {
                                if (!covered.contains(table.tableName())) {
                                        tables.add(table);
                                }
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
                add(tables, "shipments", List.of(shipment.getId()));
                add(tables, "containers", shipment.getContainers().stream().map(Container::getId).toList());
                add(tables, "customers", idOf(shipment.getCustomer()));
                add(tables, "consignees", idOf(shipment.getConsignee()));
                add(tables, "notify_parties", idOf(shipment.getNotifyParty()));
                add(tables, "loading_ports", idOf(shipment.getPortOfLoading()));
                add(tables, "discharge_ports", idOf(shipment.getPortOfDischarge()));
                add(tables, "incoterms", idOf(shipment.getIncoterm()));
                add(tables, "shipping_terms", idOf(shipment.getShippingTerm()));
                add(tables, "shipping_lines", idOf(shipment.getShippingLine()));
                add(tables, "freight_forwarders", idOf(shipment.getFreightForwarder()));
                // The exporter (single-tenant): the active company profile.
                companyRepository.findByActiveTrue().ifPresent(c -> add(tables, "companies", List.of(c.getId())));
                return tables;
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
