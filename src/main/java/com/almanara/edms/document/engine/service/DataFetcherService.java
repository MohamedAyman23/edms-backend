package com.almanara.edms.document.engine.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.DocumentGenerationException;
import com.almanara.edms.document.selection.entity.DocumentSelection;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Selection;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.ManagedType;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@Transactional(readOnly = true)
public class DataFetcherService {

        @PersistenceContext
        private EntityManager entityManager;

        /**
         * Fetches data from the specified entity class based on row IDs and field
         * names.
         */
        public List<Map<String, Object>> fetchData(
                        Class<?> entityClass,
                        List<UUID> rowIds,
                        List<String> fieldNames) {

                if (entityClass == null) {
                        throw new IllegalArgumentException("Entity class cannot be null.");
                }
                if (rowIds == null || rowIds.isEmpty()) {
                        return List.of();
                }
                if (fieldNames == null || fieldNames.isEmpty()) {
                        return List.of();
                }

                log.info("fetchData: entityClass={}, rowIds={}, fieldNames={}",
                                entityClass.getSimpleName(), rowIds, fieldNames);

                validateBasicFields(entityClass, fieldNames);

                CriteriaBuilder cb = entityManager.getCriteriaBuilder();
                CriteriaQuery<Object[]> query = cb.createQuery(Object[].class);
                Root<?> root = query.from(entityClass);

                List<Path<?>> paths = new ArrayList<>();
                for (String field : fieldNames) {
                        paths.add(root.get(field));
                }

                query.select(cb.array(paths.toArray(Selection[]::new)));
                query.where(
                                cb.and(
                                                root.get("id").in(rowIds),
                                                cb.isTrue(root.get("active"))));

                List<Object[]> result = entityManager.createQuery(query).getResultList();

                List<Map<String, Object>> rows = new ArrayList<>(result.size());
                for (Object[] values : result) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (int i = 0; i < fieldNames.size(); i++) {
                                row.put(fieldNames.get(i), values[i]);
                        }
                        rows.add(row);
                }

                log.info(" fetchData: returned {} rows: {}", rows.size(), rows);
                return rows;
        }

        /**
         * Resolves a document's selections against the current database state.
         */
        public List<TableData> fetchTables(List<DocumentSelection> selections) {
                List<TableData> tables = new ArrayList<>();
                for (DocumentSelection selection : selections) {
                        Class<?> entityClass = resolveEntityClass(selection.getTableName());
                        if (entityClass == null) {
                                throw new DocumentGenerationException(
                                                "Unknown data table: " + selection.getTableName());
                        }
                        tables.add(new TableData(selection.getTableName(),
                                        fetchData(entityClass, selection.getRowIds(), selection.getFieldNames())));
                }
                return tables;
        }

        /**
         * Validates the field names for a given table.
         */
        public void validateFieldNames(
                        String tableName,
                        List<String> fieldNames) {

                Class<?> entityClass = resolveEntityClass(tableName);

                if (entityClass == null) {
                        throw new IllegalArgumentException(
                                        "Table not registered: "
                                                        + tableName);
                }

                validateBasicFields(
                                entityClass,
                                fieldNames);
        }

        /**
         * Validates the basic fields for a given entity class.
         */
        private void validateBasicFields(
                        Class<?> entityClass,
                        List<String> fieldNames) {

                ManagedType<?> managedType;

                try {
                        managedType = entityManager
                                        .getMetamodel()
                                        .managedType(entityClass);

                } catch (IllegalArgumentException e) {

                        throw new IllegalArgumentException(
                                        "Not a managed JPA entity: "
                                                        + entityClass.getSimpleName(),
                                        e);
                }

                for (String field : fieldNames) {

                        if (field == null ||
                                        field.isBlank()) {

                                throw new IllegalArgumentException(
                                                "Field name cannot be blank.");
                        }

                        Attribute<?, ?> attribute;

                        try {
                                attribute = managedType.getAttribute(field);

                        } catch (IllegalArgumentException e) {

                                throw new IllegalArgumentException(
                                                "Unknown field '"
                                                                + field
                                                                + "' on "
                                                                + entityClass.getSimpleName());
                        }

                        if (attribute.isAssociation() ||
                                        attribute.isCollection()) {

                                throw new IllegalArgumentException(
                                                "Field '"
                                                                + field
                                                                + "' on "
                                                                + entityClass.getSimpleName()
                                                                + " is a relation/collection.");
                        }
                }
        }

        /**
         * Resolves the entity class for a given table name.
         */
        public Class<?> resolveEntityClass(
                        String tableName) {

                if (tableName == null ||
                                tableName.isBlank()) {
                        return null;
                }

                return TABLE_ENTITY_MAP.get(
                                tableName
                                                .trim()
                                                .toLowerCase(Locale.ROOT));
        }

        /**
         * Checks if a table is registered.
         */
        public boolean isTableRegistered(
                        String tableName) {

                return resolveEntityClass(tableName) != null;
        }

        /**
         * Returns the set of registered table names.
         */
        public Set<String> getRegisteredTables() {

                return Collections.unmodifiableSet(
                                TABLE_ENTITY_MAP.keySet());
        }

        /**
         * Returns the list of basic fields for a given entity class.
         */
        public List<String> getBasicFields(
                        Class<?> entityClass) {

                ManagedType<?> managedType = entityManager
                                .getMetamodel()
                                .managedType(entityClass);

                return managedType.getAttributes()
                                .stream()
                                .filter(attribute -> !attribute.isAssociation()
                                                && !attribute.isCollection())
                                .map(attribute -> attribute.getName())
                                .sorted()
                                .toList();
        }

        /**
         * Creates the table entity map.
         */
        private static final Map<String, Class<?>> TABLE_ENTITY_MAP = createTableEntityMap();

        /**
         * Creates a mapping of table names to their corresponding entity classes.
         */
        private static Map<String, Class<?>> createTableEntityMap() {

                Map<String, Class<?>> map = new HashMap<>();

                map.put(
                                "customers",
                                com.almanara.edms.customer.entity.Customer.class);

                map.put(
                                "suppliers",
                                com.almanara.edms.supplier.entity.Supplier.class);

                map.put(
                                "consignees",
                                com.almanara.edms.consignee.entity.Consignee.class);

                map.put(
                                "notify_parties",
                                com.almanara.edms.notifyparty.entity.NotifyParty.class);

                map.put(
                                "products",
                                com.almanara.edms.product.entity.Product.class);

                map.put(
                                "product_specifications",
                                com.almanara.edms.productspec.entity.ProductSpecification.class);

                map.put(
                                "packing_types",
                                com.almanara.edms.packingtype.entity.PackingType.class);

                map.put(
                                "units_of_measure",
                                com.almanara.edms.unitofmeasure.entity.UnitOfMeasure.class);

                map.put(
                                "countries",
                                com.almanara.edms.country.entity.Country.class);

                map.put(
                                "ports",
                                com.almanara.edms.port.entity.Port.class);

                // ----- ALIASES FOR PORT -----
                map.put(
                                "loading_ports",
                                com.almanara.edms.port.entity.Port.class);

                map.put(
                                "discharge_ports",
                                com.almanara.edms.port.entity.Port.class);

                // --------------------------------

                map.put(
                                "incoterms",
                                com.almanara.edms.incoterm.entity.Incoterm.class);

                map.put(
                                "shipping_terms",
                                com.almanara.edms.shippingterm.entity.ShippingTerm.class);

                map.put(
                                "container_types",
                                com.almanara.edms.containertype.entity.ContainerType.class);

                map.put(
                                "shipping_lines",
                                com.almanara.edms.shippingline.entity.ShippingLine.class);

                map.put(
                                "freight_forwarders",
                                com.almanara.edms.freightforwarder.entity.FreightForwarder.class);

                map.put(
                                "customs_brokers",
                                com.almanara.edms.customsbroker.entity.CustomsBroker.class);

                map.put(
                                "currencies",
                                com.almanara.edms.currency.entity.Currency.class);

                map.put(
                                "payment_terms",
                                com.almanara.edms.paymentterm.entity.PaymentTerm.class);

                map.put(
                                "banks",
                                com.almanara.edms.bank.entity.Bank.class);

                map.put(
                                "companies",
                                com.almanara.edms.company.entity.Company.class);

                map.put(
                                "inspection_companies",
                                com.almanara.edms.inspectioncompany.entity.InspectionCompany.class);

                map.put(
                                "certificate_types",
                                com.almanara.edms.certificatetype.entity.CertificateType.class);

                map.put(
                                "shipping_marks",
                                com.almanara.edms.shippingmark.entity.ShippingMarkTemplate.class);

                map.put(
                                "standard_clauses",
                                com.almanara.edms.standardclause.entity.StandardClause.class);

                map.put(
                                "shipments",
                                com.almanara.edms.shipment.entity.Shipment.class);

                map.put(
                                "containers",
                                com.almanara.edms.shipment.entity.Container.class);

                map.put(
                                "system_settings",
                                com.almanara.edms.settings.entity.SystemSetting.class);

                // ----- HR module data sources -----
                map.put(
                                "employees",
                                com.almanara.edms.hr.employee.entity.Employee.class);

                map.put(
                                "departments",
                                com.almanara.edms.hr.department.entity.Department.class);

                map.put(
                                "positions",
                                com.almanara.edms.hr.position.entity.Position.class);

                return Map.copyOf(map);
        }
}