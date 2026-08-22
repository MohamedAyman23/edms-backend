package com.almanara.edms.document.engine.service;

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
import org.springframework.stereotype.Service;

import java.util.*;

@Slf4j
@Service
public class DataFetcherService {

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * Fetch selected fields for given rows from a specific entity.
     * Only returns rows where the entity is active (active = true).
     *
     * Deliberately single-table: fieldNames are validated to be plain
     * columns (not associations/collections) so this can never silently
     * join into a related table — see validateBasicFields().
     *
     * @param entityClass the JPA entity class
     * @param rowIds      list of UUIDs of the rows
     * @param fieldNames  list of field names to select
     * @return List of maps, each map is a row with field → value
     */
    public List<Map<String, Object>> fetchData(Class<?> entityClass, List<UUID> rowIds, List<String> fieldNames) {
        if (rowIds == null || rowIds.isEmpty() || fieldNames == null || fieldNames.isEmpty()) {
            return List.of();
        }

        validateBasicFields(entityClass, fieldNames);

        // Performance note: for very large selections this becomes a single
        // large `IN (...)` clause. Postgres itself has no low parameter
        // limit, but this is still O(n) bind parameters — if selections
        // regularly exceed a few thousand rows, consider chunking this into
        // batches or switching to `= ANY(:rowIds)` with an array bind.
        if (rowIds.size() > 1000) {
            log.warn("Fetching {} rows from {} - consider limiting selection", rowIds.size(), entityClass.getSimpleName());
        }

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
                cb.isTrue(root.get("active"))
            )
        );

        List<Object[]> results = entityManager.createQuery(query).getResultList();

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object[] row : results) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (int i = 0; i < fieldNames.size(); i++) {
                map.put(fieldNames.get(i), row[i]);
            }
            rows.add(map);
        }
        return rows;
    }

    /**
     * Validates a table + field-name combination is safe to select from:
     * the table must be registered, and every field must be a plain
     * (non-association, non-collection) column on that entity.
     *
     * Intended to be called at DocumentSelection save-time (fail fast, good
     * UX) as well as inside fetchData() (defense in depth for selections
     * that predate this check, or were written directly).
     */
    public void validateFieldNames(String tableName, List<String> fieldNames) {
        Class<?> entityClass = resolveEntityClass(tableName);
        if (entityClass == null) {
            throw new IllegalArgumentException("Table not registered: " + tableName);
        }
        validateBasicFields(entityClass, fieldNames);
    }

    /**
     * Rejects any fieldName that isn't a plain column: no associations
     * (@ManyToOne, @OneToOne, @OneToMany, @ManyToMany) and no collections.
     * This is what enforces "generate from a single table, never a related
     * one" at the data-access layer, regardless of what a client sends.
     */
    private void validateBasicFields(Class<?> entityClass, List<String> fieldNames) {
        ManagedType<?> managedType;
        try {
            managedType = entityManager.getMetamodel().managedType(entityClass);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Not a managed JPA entity: " + entityClass.getSimpleName());
        }

        for (String field : fieldNames) {
            Attribute<?, ?> attribute;
            try {
                attribute = managedType.getAttribute(field);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "Unknown field '" + field + "' on " + entityClass.getSimpleName());
            }
            if (attribute.isAssociation() || attribute.isCollection()) {
                throw new IllegalArgumentException(
                        "Field '" + field + "' on " + entityClass.getSimpleName()
                                + " is a relation/collection, not a plain column — "
                                + "selecting related tables is not allowed.");
            }
        }
    }

    /**
     * Resolve table name to entity class. TABLE_ENTITY_MAP is the sole,
     * deliberately curated allowlist of tables that may be used as a
     * document data source — no dynamic/metamodel fallback. See class-level
     * note above resolveEntityClass usages: tableName is client-controlled
     * (DocumentSelection.tableName), so widening resolution beyond this
     * fixed map would let a selection reach entities never intended to be
     * exposed this way.
     */
    public Class<?> resolveEntityClass(String tableName) {
        if (tableName == null || tableName.isBlank()) {
            return null;
        }
        return TABLE_ENTITY_MAP.get(tableName.toLowerCase());
    }

    /**
     * Check if the table exists in the registry.
     */
    public boolean isTableRegistered(String tableName) {
        return resolveEntityClass(tableName) != null;
    }

    /**
     * Get all registered table names.
     */
    public Set<String> getRegisteredTables() {
        return Collections.unmodifiableSet(TABLE_ENTITY_MAP.keySet());
    }

    /**
     * Checks whether a specific entity (by ID) is still active.
     * Used during document generation/regeneration to validate that all
     * referenced entities are still available.
     *
     * @param entityClass the JPA entity class
     * @param id          the entity UUID
     * @return true if the entity exists and is active
     */
    public boolean isEntityActive(Class<?> entityClass, UUID id) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Long> query = cb.createQuery(Long.class);
        Root<?> root = query.from(entityClass);
        query.select(cb.count(root));
        query.where(cb.and(
            cb.equal(root.get("id"), id),
            cb.isTrue(root.get("active"))
        ));
        return entityManager.createQuery(query).getSingleResult() > 0;
    }

    // Complete mapping of table names to entity classes
    private static final Map<String, Class<?>> TABLE_ENTITY_MAP = new HashMap<>();

    static {
        // Business Partners
        TABLE_ENTITY_MAP.put("customers", com.almanara.edms.customer.entity.Customer.class);
        TABLE_ENTITY_MAP.put("suppliers", com.almanara.edms.supplier.entity.Supplier.class);
        TABLE_ENTITY_MAP.put("consignees", com.almanara.edms.consignee.entity.Consignee.class);
        TABLE_ENTITY_MAP.put("notify_parties", com.almanara.edms.notifyparty.entity.NotifyParty.class);

        // Products
        TABLE_ENTITY_MAP.put("products", com.almanara.edms.product.entity.Product.class);
        TABLE_ENTITY_MAP.put("product_specifications", com.almanara.edms.productspec.entity.ProductSpecification.class);
        TABLE_ENTITY_MAP.put("packing_types", com.almanara.edms.packingtype.entity.PackingType.class);
        TABLE_ENTITY_MAP.put("units_of_measure", com.almanara.edms.unitofmeasure.entity.UnitOfMeasure.class);

        // Shipping
        TABLE_ENTITY_MAP.put("countries", com.almanara.edms.country.entity.Country.class);
        TABLE_ENTITY_MAP.put("ports", com.almanara.edms.port.entity.Port.class);
        TABLE_ENTITY_MAP.put("incoterms", com.almanara.edms.incoterm.entity.Incoterm.class);
        TABLE_ENTITY_MAP.put("shipping_terms", com.almanara.edms.shippingterm.entity.ShippingTerm.class);
        TABLE_ENTITY_MAP.put("container_types", com.almanara.edms.containertype.entity.ContainerType.class);
        TABLE_ENTITY_MAP.put("shipping_lines", com.almanara.edms.shippingline.entity.ShippingLine.class);
        TABLE_ENTITY_MAP.put("freight_forwarders", com.almanara.edms.freightforwarder.entity.FreightForwarder.class);
        TABLE_ENTITY_MAP.put("customs_brokers", com.almanara.edms.customsbroker.entity.CustomsBroker.class);

        // Finance
        TABLE_ENTITY_MAP.put("currencies", com.almanara.edms.currency.entity.Currency.class);
        TABLE_ENTITY_MAP.put("payment_terms", com.almanara.edms.paymentterm.entity.PaymentTerm.class);
        TABLE_ENTITY_MAP.put("banks", com.almanara.edms.bank.entity.Bank.class);

        // Company / Administration
        TABLE_ENTITY_MAP.put("companies", com.almanara.edms.company.entity.Company.class);

        // Documents
        TABLE_ENTITY_MAP.put("inspection_companies",
                com.almanara.edms.inspectioncompany.entity.InspectionCompany.class);
        TABLE_ENTITY_MAP.put("certificate_types", com.almanara.edms.certificatetype.entity.CertificateType.class);
        TABLE_ENTITY_MAP.put("shipping_marks", com.almanara.edms.shippingmark.entity.ShippingMarkTemplate.class);
        TABLE_ENTITY_MAP.put("standard_clauses", com.almanara.edms.standardclause.entity.StandardClause.class);

        // Shipment
        TABLE_ENTITY_MAP.put("shipments", com.almanara.edms.shipment.entity.Shipment.class);
        TABLE_ENTITY_MAP.put("containers", com.almanara.edms.shipment.entity.Container.class);

        // System Settings
        TABLE_ENTITY_MAP.put("system_settings", com.almanara.edms.settings.entity.SystemSetting.class);
    }
}