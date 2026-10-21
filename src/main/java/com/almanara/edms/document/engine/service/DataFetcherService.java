package com.almanara.edms.document.engine.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.exception.MissingSelectedRowsException;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.relation.RelationDefinition;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.token.TokenReference;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Order;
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

        /** Default for {@code app.document.max-selected-rows}. */
        public static final int DEFAULT_MAX_SELECTED_ROWS = 5000;

        /**
         * Maximum number of selected rows (duplicates included) per table selection. Bounds the rows a single
         * document can expand into, so one request cannot exhaust the worker's memory or CPU.
         */
        @Value("${app.document.max-selected-rows:5000}")
        private int maxSelectedRows = DEFAULT_MAX_SELECTED_ROWS;

        /** Default for {@code app.document.max-child-rows}. */
        public static final int DEFAULT_MAX_CHILD_ROWS = 5000;

        /** Default for {@code app.document.max-expanded-rows}. */
        public static final int DEFAULT_MAX_EXPANDED_ROWS = 10000;

        /** Most child rows one relation may load for a selection (duplicated parents count each time). */
        @Value("${app.document.max-child-rows:5000}")
        private int maxChildRows = DEFAULT_MAX_CHILD_ROWS;

        /** Most rows (parents plus children) one selection may expand a document into. */
        @Value("${app.document.max-expanded-rows:10000}")
        private int maxExpandedRows = DEFAULT_MAX_EXPANDED_ROWS;

        /** The relations templates may use (allowlist); tests may replace it. */
        private RelationRegistry relationRegistry = RelationRegistry.standard();

        /**
         * Rejects a selection with more rows than the configured maximum. Duplicated ids count, because each
         * repeats its row in the output.
         *
         * @throws IllegalArgumentException (a client error) when over the limit
         */
        public void requireWithinRowLimit(int requestedRows, String tableName) {
                if (requestedRows > maxSelectedRows) {
                        throw new IllegalArgumentException("Too many rows selected for " + tableName + ": "
                                        + requestedRows + " (maximum " + maxSelectedRows + ").");
                }
        }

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

                // Backstop for persisted selections: bounded before any query or rendering work.
                requireWithinRowLimit(rowIds.size(), entityClass.getSimpleName());

                // Ids and field names are detail: not logged at INFO (row values are never logged).
                log.debug("fetchData: entityClass={}, rowIds={}, fieldNames={}",
                                entityClass.getSimpleName(), rowIds, fieldNames);

                validateBasicFields(entityClass, fieldNames);

                CriteriaBuilder cb = entityManager.getCriteriaBuilder();
                CriteriaQuery<Object[]> query = cb.createQuery(Object[].class);
                Root<?> root = query.from(entityClass);

                // "id" is selected internally (first column) so rows can be matched back to the requested
                // ids; it is not part of the returned row maps.
                List<Path<?>> paths = new ArrayList<>();
                paths.add(root.get("id"));
                for (String field : fieldNames) {
                        paths.add(root.get(field));
                }

                query.select(cb.array(paths.toArray(Selection[]::new)));
                query.where(
                                cb.and(
                                                root.get("id").in(new LinkedHashSet<>(rowIds)),
                                                cb.isTrue(root.get("active"))));

                List<Object[]> result = entityManager.createQuery(query).getResultList();

                Map<Object, Object[]> byId = new HashMap<>();
                for (Object[] values : result) {
                        byId.put(values[0], values);
                }

                // Rows follow the requested id order; a repeated id repeats its row; a missing or inactive
                // id is an error, never silently dropped.
                List<Map<String, Object>> rows = new ArrayList<>(rowIds.size());
                int missing = 0;
                for (UUID rowId : rowIds) {
                        Object[] values = rowId == null ? null : byId.get(rowId);
                        if (values == null) {
                                missing++;
                                continue;
                        }
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (int i = 0; i < fieldNames.size(); i++) {
                                row.put(fieldNames.get(i), values[i + 1]);
                        }
                        rows.add(row);
                }
                if (missing > 0) {
                        throw new MissingSelectedRowsException("Selected rows are missing or inactive for "
                                        + entityClass.getSimpleName() + ": " + missing);
                }

                log.info("fetchData: {} returned {} rows", entityClass.getSimpleName(), rows.size());
                return rows;
        }

        /**
         * Fetches the rows of a selection together with the child rows of every relation path it names
         * ({@code items.productName}, {@code orders.items.productName} in {@code fieldNames}).
         * <p>
         * The parent rows are exactly those of {@link #fetchData}; each also carries a {@link ChildRows} under its
         * relation key, holding the active children of that parent in the relation's order, and each child row carries
         * its own children for a deeper path the same way. The relations are loaded level by level with one query per
         * relation for every row of the level above (no per-row queries). A row whose children a deeper level loads
         * fetches its id for that, and drops it again unless it was selected. A selection without relation fields is
         * simply {@code fetchData}.
         * <p>
         * Rows count once per occurrence: a parent selected twice counts its children (and theirs) twice. Each
         * relation's rows are limited by {@code app.document.max-child-rows}, and the rows of all levels by
         * {@code app.document.max-expanded-rows}, checked after each level before the next one is fetched.
         *
         * @throws TemplateResourceLimitException when the children (or parents plus children) exceed the configured
         *                                        limits: a permanent failure, never worth retrying
         */
        public List<Map<String, Object>> fetchWithRelations(
                        String tableName,
                        Class<?> entityClass,
                        List<UUID> rowIds,
                        List<String> fieldNames) {

                if (!RelationRegistry.hasRelationFields(fieldNames)) {
                        return fetchData(entityClass, rowIds, fieldNames);
                }
                if (rowIds == null || rowIds.isEmpty()) {
                        return List.of();
                }

                List<String> basicNames = new ArrayList<>();
                RelationNode tree = new RelationNode(null);
                for (String name : fieldNames) {
                        if (name != null && name.contains(".")) {
                                RelationField relationField = parseRelationField(tableName, name);
                                RelationNode node = tree;
                                for (RelationDefinition relation : relationField.chain()) {
                                        node = node.children.computeIfAbsent(relation.name(),
                                                        k -> new RelationNode(relation));
                                }
                                node.fields.add(relationField.childField());
                        } else {
                                basicNames.add(name);
                        }
                }

                // Parent rows. Without a basic column, "id" is fetched only to keep the existence, order and
                // duplicate semantics of fetchData, and removed again.
                boolean idOnly = basicNames.isEmpty();
                List<Map<String, Object>> parents = fetchData(entityClass, rowIds, idOnly ? List.of("id") : basicNames);
                if (idOnly) {
                        parents.forEach(row -> row.remove("id"));
                }

                // The rows (by id) that receive the children of a relation, and how often each of them occurs.
                Map<UUID, List<Map<String, Object>>> parentTargets = new LinkedHashMap<>();
                Map<UUID, Long> parentOccurrences = new LinkedHashMap<>();
                for (int i = 0; i < parents.size(); i++) {
                        parentTargets.computeIfAbsent(rowIds.get(i), k -> new ArrayList<>()).add(parents.get(i));
                        parentOccurrences.merge(rowIds.get(i), 1L, Long::sum);
                }
                List<Edge> level = new ArrayList<>();
                for (RelationNode node : tree.children.values()) {
                        level.add(new Edge(node, parentTargets, parentOccurrences));
                }

                List<Map<String, Object>> internalIds = new ArrayList<>();
                long expanded = parents.size();
                while (!level.isEmpty()) {
                        List<Edge> next = new ArrayList<>();
                        for (Edge edge : level) {
                                RelationDefinition relation = edge.node().relation;
                                boolean needsId = !edge.node().children.isEmpty();
                                boolean internalId = needsId && !edge.node().fields.contains("id");
                                List<String> childFields = new ArrayList<>(edge.node().fields);
                                if (internalId) {
                                        childFields.add("id");
                                }
                                Map<UUID, List<Map<String, Object>>> byParent = fetchChildren(relation,
                                                edge.occurrences().keySet(), childFields);

                                long children = 0;
                                Map<UUID, List<Map<String, Object>>> childTargets = new LinkedHashMap<>();
                                Map<UUID, Long> childOccurrences = new LinkedHashMap<>();
                                for (Map.Entry<UUID, List<Map<String, Object>>> target : edge.targets().entrySet()) {
                                        List<Map<String, Object>> rows = byParent.getOrDefault(target.getKey(),
                                                        List.of());
                                        for (Map<String, Object> parentRow : target.getValue()) {
                                                parentRow.put(ChildRows.keyFor(relation.name()), new ChildRows(rows));
                                        }
                                        long occurrences = edge.occurrences().get(target.getKey());
                                        children += occurrences * rows.size();
                                        if (needsId) {
                                                for (Map<String, Object> row : rows) {
                                                        UUID id = (UUID) row.get("id");
                                                        childTargets.computeIfAbsent(id, k -> new ArrayList<>()).add(row);
                                                        childOccurrences.merge(id, occurrences, Long::sum);
                                                        if (internalId) {
                                                                internalIds.add(row);
                                                        }
                                                }
                                        }
                                }
                                if (children > maxChildRows) {
                                        throw new TemplateResourceLimitException("Too many " + relation.name()
                                                        + " rows for " + tableName + ": " + children + " (maximum "
                                                        + maxChildRows + ").");
                                }
                                expanded += children;
                                for (RelationNode child : edge.node().children.values()) {
                                        next.add(new Edge(child, childTargets, childOccurrences));
                                }
                        }
                        if (expanded > maxExpandedRows) {
                                throw new TemplateResourceLimitException("The selection for " + tableName
                                                + " expands to too many rows: " + expanded + " (maximum "
                                                + maxExpandedRows + ").");
                        }
                        level = next;
                }
                internalIds.forEach(row -> row.remove("id"));
                log.info("fetchWithRelations: {} returned {} rows with {} relation(s)", tableName, parents.size(),
                                tree.children.size());
                return parents;
        }

        /** The relations a selection names, as a tree keyed by relation name, with the fields read at each node. */
        private static final class RelationNode {
                private final RelationDefinition relation;
                private final Map<String, RelationNode> children = new LinkedHashMap<>();
                private final Set<String> fields = new LinkedHashSet<>();

                private RelationNode(RelationDefinition relation) {
                        this.relation = relation;
                }
        }

        /**
         * A relation to load for the rows of the level above: those rows by id (a duplicated parent has one map per
         * occurrence) and how many times each id occurs in the document.
         */
        private record Edge(RelationNode node, Map<UUID, List<Map<String, Object>>> targets,
                        Map<UUID, Long> occurrences) {
        }

        /** One query for the active children of all {@code parentIds}, grouped by parent id, in the relation's order. */
        private Map<UUID, List<Map<String, Object>>> fetchChildren(
                        RelationDefinition relation,
                        Set<UUID> parentIds,
                        List<String> childFieldNames) {

                Class<?> childClass = resolveEntityClass(relation.childTable());
                if (childClass == null) {
                        throw new IllegalArgumentException("Table not registered: " + relation.childTable());
                }
                validateBasicFields(childClass, childFieldNames);
                if (parentIds.isEmpty()) {
                        return Map.of(); // a level above without rows: nothing to load
                }

                CriteriaBuilder cb = entityManager.getCriteriaBuilder();
                CriteriaQuery<Object[]> query = cb.createQuery(Object[].class);
                Root<?> child = query.from(childClass);

                Path<Object> parentId = child.get(relation.childToParentAttribute()).get("id");
                List<Path<?>> paths = new ArrayList<>();
                paths.add(parentId);
                for (String field : childFieldNames) {
                        paths.add(child.get(field));
                }
                query.select(cb.array(paths.toArray(Selection[]::new)));
                query.where(cb.and(parentId.in(parentIds), cb.isTrue(child.get("active"))));

                List<Order> order = new ArrayList<>();
                for (RelationDefinition.OrderBy by : relation.orderBy()) {
                        order.add(by.ascending() ? cb.asc(child.get(by.attribute())) : cb.desc(child.get(by.attribute())));
                }
                order.add(cb.asc(child.get("id")));
                query.orderBy(order);

                // One row more than the limit is enough to know it is exceeded, without loading the rest.
                List<Object[]> result = entityManager.createQuery(query).setMaxResults(maxChildRows + 1)
                                .getResultList();
                if (result.size() > maxChildRows) {
                        throw new TemplateResourceLimitException("Too many " + relation.name() + " rows (maximum "
                                        + maxChildRows + ").");
                }

                Map<UUID, List<Map<String, Object>>> byParent = new HashMap<>();
                for (Object[] values : result) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (int i = 0; i < childFieldNames.size(); i++) {
                                row.put(childFieldNames.get(i), values[i + 1]);
                        }
                        byParent.computeIfAbsent((UUID) values[0], k -> new ArrayList<>()).add(row);
                }
                return byParent;
        }

        /**
         * Counts the distinct requested ids that have no active row (used by generation-time validation).
         */
        public int countMissingRows(Class<?> entityClass, List<UUID> rowIds) {
                if (entityClass == null || rowIds == null || rowIds.isEmpty()) {
                        return 0;
                }
                Set<UUID> distinct = new LinkedHashSet<>(rowIds);
                distinct.remove(null);

                Set<Object> found = new java.util.HashSet<>();
                if (!distinct.isEmpty()) {
                        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
                        CriteriaQuery<Object> query = cb.createQuery(Object.class);
                        Root<?> root = query.from(entityClass);
                        query.select(root.get("id"));
                        query.where(cb.and(root.get("id").in(distinct), cb.isTrue(root.get("active"))));
                        found.addAll(entityManager.createQuery(query).getResultList());
                }
                int missing = rowIds.stream().anyMatch(java.util.Objects::isNull) ? 1 : 0;
                for (UUID id : distinct) {
                        if (!found.contains(id)) {
                                missing++;
                        }
                }
                return missing;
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

                // "items.productName" is a field of a related table; every other name is a column of this one.
                List<String> basicNames = new ArrayList<>();
                for (String name : fieldNames) {
                        if (name != null && name.contains(".")) {
                                validateRelationField(tableName, entityClass, name);
                        } else {
                                basicNames.add(name);
                        }
                }

                validateBasicFields(
                                entityClass,
                                basicNames);
        }

        /**
         * A relation field of a selection, resolved against the allowlist: the relations of its path, in order, and the
         * field of the last one's child table.
         */
        public record RelationField(List<RelationDefinition> chain, String childField) {

                public RelationField {
                        chain = List.copyOf(chain);
                }

                /** The last relation of the path: the one whose child table holds {@link #childField()}. */
                public RelationDefinition relation() {
                        return chain.get(chain.size() - 1);
                }
        }

        /**
         * Resolves a dotted selection field name ({@code items.productName}, {@code orders.items.productName}) on
         * {@code tableName}.
         *
         * @throws IllegalArgumentException when it is malformed, deeper than supported, or not an allowlisted chain of
         *                                  relations
         */
        public RelationField parseRelationField(String tableName, String fieldName) {
                TokenReference reference = TokenReference.ofSelectionField(tableName, fieldName)
                                .orElseThrow(() -> new IllegalArgumentException(
                                                "Invalid field name '" + fieldName + "' for " + tableName));
                if (reference.isFlat()) {
                        throw new IllegalArgumentException("Invalid field name '" + fieldName + "' for " + tableName);
                }
                if (reference.relationPath().size() > RelationRegistry.MAX_DEPTH) {
                        throw new IllegalArgumentException("Relation path too deep in '" + fieldName + "' for "
                                        + tableName + " (maximum " + RelationRegistry.MAX_DEPTH + ").");
                }
                List<RelationDefinition> chain = relationRegistry.resolveChain(reference)
                                .orElseThrow(() -> new IllegalArgumentException("Unknown relation '"
                                                + String.join(".", reference.relationPath()) + "' on " + tableName));
                return new RelationField(chain, reference.field());
        }

        private void validateRelationField(String tableName, Class<?> parentClass, String fieldName) {
                RelationField relationField = parseRelationField(tableName, fieldName);
                Class<?> levelClass = parentClass;
                String levelTable = tableName;
                for (RelationDefinition relation : relationField.chain()) {
                        if (getBasicFields(levelClass).contains(relation.name())) {
                                throw new IllegalArgumentException("Relation '" + relation.name() + "' on "
                                                + levelTable + " is ambiguous: a column has the same name.");
                        }
                        levelClass = resolveEntityClass(relation.childTable());
                        levelTable = relation.childTable();
                        if (levelClass == null) {
                                throw new IllegalArgumentException("Table not registered: " + relation.childTable());
                        }
                }
                validateBasicFields(levelClass, List.of(relationField.childField()));
        }

        /**
         * The related tables a selection reads through its relation fields (empty for a flat selection): every table
         * along each relation path. A selection needs the read authority of each of them as well as the parent's.
         *
         * @throws IllegalArgumentException when a relation field is invalid
         */
        public Set<String> relationTables(String tableName, List<String> fieldNames) {
                Set<String> tables = new LinkedHashSet<>();
                if (fieldNames != null) {
                        for (String name : fieldNames) {
                                if (name != null && name.contains(".")) {
                                        for (RelationDefinition relation : parseRelationField(tableName, name).chain()) {
                                                tables.add(relation.childTable());
                                        }
                                }
                        }
                }
                return tables;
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
                                if (isExcludedField(entityClass, field)) {
                                        throw new IllegalArgumentException(field);
                                }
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
         * Returns the existing entity-level READ authority required to select data from a registered
         * table (or alias), or {@code null} if the table is not registered.
         */
        public String requiredReadAuthority(
                        String tableName) {

                if (tableName == null ||
                                tableName.isBlank()) {
                        return null;
                }

                return TABLE_READ_AUTHORITY.get(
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
                                .filter(name -> !isExcludedField(entityClass, name))
                                .sorted()
                                .toList();
        }

        /**
         * Columns that are never document data. Shipment custom values reach documents only as runtime values
         * (spec 011 CV, decision D-B), so they are neither snapshotted, resolved nor mappable as a field.
         */
        private static final Map<Class<?>, Set<String>> EXCLUDED_FIELDS = Map.of(
                        com.almanara.edms.shipment.entity.Shipment.class, Set.of("customValues"));

        private static boolean isExcludedField(Class<?> entityClass, String field) {
                return EXCLUDED_FIELDS.getOrDefault(entityClass, Set.of()).contains(field);
        }

        /**
         * Every registered table/alias -> the entity's existing {@code <ENTITY>_READ} authority (the same
         * one its REST controller enforces). Must stay in step with {@link #TABLE_ENTITY_MAP}.
         */
        private static final Map<String, String> TABLE_READ_AUTHORITY = Map.ofEntries(
                        Map.entry("customers", "CUSTOMER_READ"),
                        Map.entry("suppliers", "SUPPLIER_READ"),
                        Map.entry("consignees", "CONSIGNEE_READ"),
                        Map.entry("notify_parties", "NOTIFY_PARTY_READ"),
                        Map.entry("products", "PRODUCT_READ"),
                        Map.entry("product_specifications", "PRODUCT_SPECIFICATION_READ"),
                        Map.entry("packing_types", "PACKING_TYPE_READ"),
                        Map.entry("units_of_measure", "UNIT_OF_MEASURE_READ"),
                        Map.entry("countries", "COUNTRY_READ"),
                        Map.entry("ports", "PORT_READ"),
                        Map.entry("loading_ports", "PORT_READ"),
                        Map.entry("discharge_ports", "PORT_READ"),
                        Map.entry("incoterms", "INCOTERM_READ"),
                        Map.entry("shipping_terms", "SHIPPING_TERM_READ"),
                        Map.entry("container_types", "CONTAINER_TYPE_READ"),
                        Map.entry("shipping_lines", "SHIPPING_LINE_READ"),
                        Map.entry("freight_forwarders", "FREIGHT_FORWARDER_READ"),
                        Map.entry("customs_brokers", "CUSTOMS_BROKER_READ"),
                        Map.entry("currencies", "CURRENCY_READ"),
                        Map.entry("payment_terms", "PAYMENT_TERM_READ"),
                        Map.entry("banks", "BANK_READ"),
                        Map.entry("companies", "COMPANY_READ"),
                        Map.entry("inspection_companies", "INSPECTION_COMPANY_READ"),
                        Map.entry("certificate_types", "CERTIFICATE_TYPE_READ"),
                        Map.entry("shipping_marks", "SHIPPING_MARK_READ"),
                        Map.entry("standard_clauses", "STANDARD_CLAUSE_READ"),
                        Map.entry("shipments", "SHIPMENT_READ"),
                        Map.entry("containers", "SHIPMENT_READ"),
                        Map.entry("system_settings", "SETTINGS_READ"),
                        Map.entry("employees", "EMPLOYEE_READ"),
                        Map.entry("departments", "DEPARTMENT_READ"),
                        Map.entry("positions", "POSITION_READ"),
                        Map.entry("orders", "ORDER_READ"),
                        Map.entry("order_items", "ORDER_READ"));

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

                // ----- Orders (added alongside the Finance module) -----
                map.put(
                                "orders",
                                com.almanara.edms.order.entity.Order.class);

                // Add only if you'll map line items in templates
                map.put(
                                "order_items",
                                com.almanara.edms.order.entity.OrderItem.class);

                return Map.copyOf(map);
        }
}