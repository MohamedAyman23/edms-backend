package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.exception.MissingSelectedRowsException;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.relation.RelationDefinition;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.order.entity.Order;
import com.almanara.edms.support.LoopbackContainers;

import jakarta.persistence.EntityManagerFactory;

/**
 * M1a against a real PostgreSQL: the batched child query for {@code orders.items}: grouping, order, active filter,
 * duplicate parents, the number of statements, validation, limits, and that a flat selection is untouched. Skipped
 * (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class DataFetcherRelationPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import(JpaAuditingConfig.class)
    static class TestConfig {
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.schemas=edms",
                        "spring.flyway.create-schemas=true",
                        "spring.flyway.locations=classpath:db/migration",
                        "spring.jpa.hibernate.ddl-auto=none",
                        "spring.jpa.properties.hibernate.default_schema=edms",
                        "spring.jpa.properties.hibernate.generate_statistics=true");
    }

    // ------------------------------------------------------------ fixtures (plain SQL: no entity wiring needed)

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    private Connection connect() throws SQLException {
        Connection connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword());
        try (Statement st = connection.createStatement()) {
            st.execute("SET session_replication_role = replica"); // the fixtures need not build customers and products
            st.execute("DELETE FROM edms.order_items");
            st.execute("DELETE FROM edms.orders");
        }
        return connection;
    }

    /** Inserts a row, filling every other NOT NULL column without a default with a harmless value. */
    private UUID insert(Connection connection, String table, Map<String, Object> given) throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>(given);
        values.putIfAbsent("id", UUID.randomUUID());
        Map<String, String> types = new LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("select column_name, data_type, is_nullable, "
                + "column_default from information_schema.columns where table_schema='edms' and table_name=?")) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String column = rs.getString(1);
                    types.put(column, rs.getString(2));
                    if ("NO".equals(rs.getString(3)) && rs.getString(4) == null && !values.containsKey(column)) {
                        values.put(column, filler(rs.getString(2), column));
                    }
                }
            }
        }
        StringBuilder columns = new StringBuilder();
        StringBuilder marks = new StringBuilder();
        for (String column : values.keySet()) {
            columns.append(columns.length() == 0 ? "" : ",").append(column);
            marks.append(marks.length() == 0 ? "" : ",").append("jsonb".equals(types.get(column)) ? "?::jsonb" : "?");
        }
        try (PreparedStatement ps = connection.prepareStatement(
                "insert into edms." + table + " (" + columns + ") values (" + marks + ")")) {
            int i = 1;
            for (Object value : values.values()) {
                ps.setObject(i++, value);
            }
            ps.executeUpdate();
        }
        return (UUID) values.get("id");
    }

    private Object filler(String type, String column) {
        return switch (type) {
            case "uuid" -> UUID.randomUUID();
            case "character varying", "text", "character" -> "X";
            case "numeric", "double precision", "real" -> BigDecimal.ONE;
            case "boolean" -> true;
            case "timestamp with time zone" -> OffsetDateTime.now(ZoneOffset.UTC);
            case "date" -> LocalDate.now();
            case "bigint", "integer", "smallint" -> 0L;
            case "jsonb" -> "{}";
            default -> throw new IllegalStateException("No filler for " + type + " (" + column + ")");
        };
    }

    private UUID order(Connection c, String number, boolean active) throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("order_number", number);
        values.put("is_active", active);
        return insert(c, "orders", values);
    }

    private UUID item(Connection c, UUID order, String name, int quantity, long createdSeconds, boolean active)
            throws SQLException {
        return item(c, UUID.randomUUID(), order, name, quantity, createdSeconds, active);
    }

    private UUID item(Connection c, UUID id, UUID order, String name, int quantity, long createdSeconds,
            boolean active) throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("order_id", order);
        values.put("product_name", name);
        values.put("quantity", BigDecimal.valueOf(quantity));
        values.put("is_active", active);
        values.put("created_at", OffsetDateTime.ofInstant(T0.plusSeconds(createdSeconds), ZoneOffset.UTC));
        return insert(c, "order_items", values);
    }

    private DataFetcherService fetcher(EntityManagerFactory emf) {
        DataFetcherService fetcher = new DataFetcherService();
        ReflectionTestUtils.setField(fetcher, "entityManager", SharedEntityManagerCreator.createSharedEntityManager(emf));
        return fetcher;
    }

    private long statements(EntityManagerFactory emf) {
        return emf.unwrap(SessionFactory.class).getStatistics().getPrepareStatementCount();
    }

    private static List<String> names(Map<String, Object> parent) {
        return ChildRows.of(parent, "items").rows().stream().map(r -> (String) r.get("productName")).toList();
    }

    private static final List<String> FIELDS = List.of("orderNumber", "items.productName", "items.quantity");

    // ------------------------------------------------------------ grouping, ordering, active filter

    @Test
    void childrenAreGroupedPerParentInCreatedAtThenIdOrderAndAParentWithoutChildrenHasNone() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID a = order(c, "A", true);
                UUID b = order(c, "B", true);
                UUID emptyOrder = order(c, "C", true);
                // inserted out of order; two children share a created_at, so the id decides between them
                item(c, UUID.fromString("00000000-0000-0000-0000-0000000000a2"), a, "A-second-tie", 2, 10, true);
                item(c, UUID.fromString("00000000-0000-0000-0000-0000000000a1"), a, "A-first-tie", 1, 10, true);
                item(c, UUID.fromString("00000000-0000-0000-0000-0000000000a3"), a, "A-earliest", 3, 5, true);
                item(c, b, "B-only", 9, 1, true);

                List<Map<String, Object>> rows = fetcher(context.getBean(EntityManagerFactory.class))
                        .fetchWithRelations("orders", Order.class, List.of(a, b, emptyOrder), FIELDS);

                assertThat(rows).hasSize(3);
                assertThat(rows.get(0)).containsOnlyKeys("orderNumber", "@items").containsEntry("orderNumber", "A");
                assertThat(names(rows.get(0))).containsExactly("A-earliest", "A-first-tie", "A-second-tie");
                assertThat(names(rows.get(1))).containsExactly("B-only");
                assertThat(ChildRows.of(rows.get(2), "items").isEmpty()).isTrue();
                assertThat(rows.get(2)).containsKey("@items"); // present, and empty, for a parent without children
                // child rows carry exactly the requested columns: no id, no relation keys
                assertThat(ChildRows.of(rows.get(0), "items").rows()).allSatisfy(
                        child -> assertThat(child).containsOnlyKeys("productName", "quantity"));
                assertThat(ChildRows.of(rows.get(0), "items").rows().get(0).get("quantity"))
                        .isEqualTo(new BigDecimal("3.0000"));
            }
        });
    }

    @Test
    void inactiveChildrenAreExcludedAndAnInactiveParentFailsLikeAnyMissingRow() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID a = order(c, "A", true);
                UUID gone = order(c, "GONE", false);
                item(c, a, "kept", 1, 1, true);
                item(c, a, "inactive", 2, 2, false);
                DataFetcherService fetcher = fetcher(context.getBean(EntityManagerFactory.class));

                assertThat(names(fetcher.fetchWithRelations("orders", Order.class, List.of(a), FIELDS).get(0)))
                        .containsExactly("kept");
                assertThatThrownBy(() -> fetcher.fetchWithRelations("orders", Order.class, List.of(a, gone), FIELDS))
                        .isInstanceOf(MissingSelectedRowsException.class);
                assertThatThrownBy(() -> fetcher.fetchWithRelations("orders", Order.class,
                        List.of(a, UUID.randomUUID()), FIELDS)).isInstanceOf(MissingSelectedRowsException.class);
            }
        });
    }

    @Test
    void aParentSelectedTwiceRepeatsItsRowWithItsOwnChildren() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID a = order(c, "A", true);
                UUID b = order(c, "B", true);
                item(c, a, "A1", 1, 1, true);
                item(c, a, "A2", 2, 2, true);
                item(c, b, "B1", 3, 3, true);

                List<Map<String, Object>> rows = fetcher(context.getBean(EntityManagerFactory.class))
                        .fetchWithRelations("orders", Order.class, List.of(a, b, a), FIELDS);

                assertThat(rows).extracting(r -> r.get("orderNumber")).containsExactly("A", "B", "A");
                assertThat(names(rows.get(0))).containsExactly("A1", "A2");
                assertThat(names(rows.get(1))).containsExactly("B1");
                assertThat(names(rows.get(2))).containsExactly("A1", "A2");
            }
        });
    }

    @Test
    void aSelectionOfOnlyRelationFieldsStillReturnsOneRowPerParent() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID a = order(c, "A", true);
                UUID b = order(c, "B", true);
                item(c, a, "A1", 1, 1, true);

                List<Map<String, Object>> rows = fetcher(context.getBean(EntityManagerFactory.class))
                        .fetchWithRelations("orders", Order.class, List.of(b, a), List.of("items.productName"));

                assertThat(rows).hasSize(2);
                assertThat(rows).allSatisfy(row -> assertThat(row).containsOnlyKeys("@items")); // no id leaks in
                assertThat(names(rows.get(0))).isEmpty();
                assertThat(names(rows.get(1))).containsExactly("A1");
            }
        });
    }

    // ------------------------------------------------------------ no N+1, flat selections untouched

    @Test
    void allChildrenOfAllParentsAreLoadedByOneQuery() {
        runner().run(context -> {
            try (Connection c = connect()) {
                List<UUID> parents = new ArrayList<>();
                for (int i = 0; i < 5; i++) {
                    UUID id = order(c, "O" + i, true);
                    parents.add(id);
                    item(c, id, "I" + i, i, i, true);
                }
                EntityManagerFactory emf = context.getBean(EntityManagerFactory.class);
                DataFetcherService fetcher = fetcher(emf);
                emf.unwrap(SessionFactory.class).getStatistics().clear();

                fetcher.fetchWithRelations("orders", Order.class, parents, FIELDS);

                assertThat(statements(emf)).isEqualTo(2); // the parents, and every child in one
            }
        });
    }

    @Test
    void aFlatSelectionIsTheSameRowsAsBeforeAndRunsNoChildQuery() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID a = order(c, "A", true);
                UUID b = order(c, "B", true);
                item(c, a, "A1", 1, 1, true);
                EntityManagerFactory emf = context.getBean(EntityManagerFactory.class);
                DataFetcherService fetcher = fetcher(emf);
                List<String> flat = List.of("orderNumber", "status");

                emf.unwrap(SessionFactory.class).getStatistics().clear();
                List<Map<String, Object>> viaRelations = fetcher.fetchWithRelations("orders", Order.class,
                        List.of(b, a, b), flat);
                long statementCount = statements(emf);
                List<Map<String, Object>> plain = fetcher.fetchData(Order.class, List.of(b, a, b), flat);

                assertThat(viaRelations).isEqualTo(plain);
                assertThat(viaRelations).allSatisfy(row -> assertThat(row).containsOnlyKeys("orderNumber", "status"));
                assertThat(statementCount).isEqualTo(1);
            }
        });
    }

    // ------------------------------------------------------------ validation

    @Test
    void validRelationFieldsPassAndInvalidOnesAreRejectedWithAClearMessage() {
        runner().run(context -> {
            DataFetcherService fetcher = fetcher(context.getBean(EntityManagerFactory.class));

            fetcher.validateFieldNames("orders", List.of("orderNumber", "items.productName", "items.quantity"));

            assertThatThrownBy(() -> fetcher.validateFieldNames("orders", List.of("items.nope")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown field 'nope'");
            assertThatThrownBy(() -> fetcher.validateFieldNames("orders", List.of("lines.productName")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown relation 'lines'");
            assertThatThrownBy(() -> fetcher.validateFieldNames("customers", List.of("items.productName")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown relation");
            assertThatThrownBy(() -> fetcher.validateFieldNames("orders", List.of("items.lines.sku")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown relation 'items.lines'");
            assertThatThrownBy(() -> fetcher.validateFieldNames("orders", List.of("items.a.b.c.sku")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("too deep");
            assertThatThrownBy(() -> fetcher.validateFieldNames("orders", List.of("items.order")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("relation/collection");
            assertThatThrownBy(() -> fetcher.validateFieldNames("orders", List.of("items.")))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> fetcher.validateFieldNames("orders", List.of("orderNumber", "nope")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown field 'nope'");
        });
    }

    @Test
    void aFlatNameStillValidatesExactlyAsBefore() {
        runner().run(context -> {
            DataFetcherService fetcher = fetcher(context.getBean(EntityManagerFactory.class));

            fetcher.validateFieldNames("orders", List.of("orderNumber", "status"));

            assertThatThrownBy(() -> fetcher.validateFieldNames("orders", List.of("items")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("relation/collection");
            assertThatThrownBy(() -> fetcher.validateFieldNames("orders", List.of(" ")))
                    .isInstanceOf(IllegalArgumentException.class);
        });
    }

    @Test
    void theRelatedTablesOfASelectionAreReportedForAuthorization() {
        runner().run(context -> {
            DataFetcherService fetcher = fetcher(context.getBean(EntityManagerFactory.class));

            assertThat(fetcher.relationTables("orders", List.of("orderNumber", "items.productName", "items.quantity")))
                    .containsExactly("order_items");
            assertThat(fetcher.relationTables("orders", List.of("orderNumber"))).isEmpty();
            assertThat(fetcher.relationTables("orders", null)).isEmpty();
            assertThatThrownBy(() -> fetcher.relationTables("orders", List.of("nope.x")))
                    .isInstanceOf(IllegalArgumentException.class);
        });
    }

    // ------------------------------------------------------------ limits

    @Test
    void tooManyChildrenFailPermanentlyBeforeAnythingIsRendered() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID a = order(c, "A", true);
                for (int i = 0; i < 3; i++) {
                    item(c, a, "I" + i, i, i, true);
                }
                DataFetcherService fetcher = fetcher(context.getBean(EntityManagerFactory.class));
                ReflectionTestUtils.setField(fetcher, "maxChildRows", 2);

                assertThatThrownBy(() -> fetcher.fetchWithRelations("orders", Order.class, List.of(a), FIELDS))
                        .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("maximum 2");

                ReflectionTestUtils.setField(fetcher, "maxChildRows", 3);
                assertThat(fetcher.fetchWithRelations("orders", Order.class, List.of(a), FIELDS)).hasSize(1);
            }
        });
    }

    @Test
    void childrenOfADuplicatedParentCountEveryTimeTheyAreRepeated() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID a = order(c, "A", true);
                item(c, a, "I1", 1, 1, true);
                item(c, a, "I2", 2, 2, true);
                DataFetcherService fetcher = fetcher(context.getBean(EntityManagerFactory.class));
                ReflectionTestUtils.setField(fetcher, "maxChildRows", 3);

                assertThatThrownBy(() -> fetcher.fetchWithRelations("orders", Order.class, List.of(a, a), FIELDS))
                        .isInstanceOf(TemplateResourceLimitException.class);
            }
        });
    }

    @Test
    void parentsPlusChildrenAreBoundedByTheExpansionLimit() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID a = order(c, "A", true);
                UUID b = order(c, "B", true);
                item(c, a, "I1", 1, 1, true);
                item(c, a, "I2", 2, 2, true);
                DataFetcherService fetcher = fetcher(context.getBean(EntityManagerFactory.class));
                ReflectionTestUtils.setField(fetcher, "maxExpandedRows", 3); // 2 parents + 2 children = 4

                assertThatThrownBy(() -> fetcher.fetchWithRelations("orders", Order.class, List.of(a, b), FIELDS))
                        .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("expands to too many rows");

                ReflectionTestUtils.setField(fetcher, "maxExpandedRows", 4);
                assertThat(fetcher.fetchWithRelations("orders", Order.class, List.of(a, b), FIELDS)).hasSize(2);
            }
        });
    }

    @Test
    void theParentRowLimitStillAppliesToARelationSelection() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID a = order(c, "A", true);
                DataFetcherService fetcher = fetcher(context.getBean(EntityManagerFactory.class));
                ReflectionTestUtils.setField(fetcher, "maxSelectedRows", 2);

                assertThatThrownBy(() -> fetcher.fetchWithRelations("orders", Order.class, List.of(a, a, a), FIELDS))
                        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Too many rows selected");
            }
        });
    }

    // ------------------------------------------------------------ M1d: customers -> orders -> items

    /** The real depth-2 chain: customers.orders over orders.customer, then orders.items over order_items.order. */
    private static final RelationRegistry CHAIN = new RelationRegistry(List.of(
            new RelationDefinition("customers", "orders", "orders", "customer",
                    List.of(new RelationDefinition.OrderBy("createdAt", true))),
            new RelationDefinition("orders", "items", "order_items", "order",
                    List.of(new RelationDefinition.OrderBy("createdAt", true)))));

    private static final List<String> DEEP_FIELDS = List.of("companyName", "orders.orderNumber",
            "orders.items.productName");

    private DataFetcherService chainFetcher(EntityManagerFactory emf) {
        DataFetcherService fetcher = fetcher(emf);
        ReflectionTestUtils.setField(fetcher, "relationRegistry", CHAIN);
        return fetcher;
    }

    private UUID customer(Connection c, String name) throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("customer_code", "K-" + UUID.randomUUID());
        values.put("company_name", name);
        values.put("is_active", true);
        return insert(c, "customers", values);
    }

    private UUID order(Connection c, UUID customer, String number, long createdSeconds, boolean active)
            throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("customer_id", customer);
        values.put("order_number", number);
        values.put("is_active", active);
        values.put("created_at", OffsetDateTime.ofInstant(T0.plusSeconds(createdSeconds), ZoneOffset.UTC));
        return insert(c, "orders", values);
    }

    private static List<Map<String, Object>> orders(Map<String, Object> customer) {
        return ChildRows.of(customer, "orders").rows();
    }

    private static List<String> orderNumbers(Map<String, Object> customer) {
        return orders(customer).stream().map(r -> (String) r.get("orderNumber")).toList();
    }

    @Test
    void eachLevelIsLoadedByOneQueryInOrderWithActiveRowsOnly() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID k1 = customer(c, "K1");
                UUID k2 = customer(c, "K2");
                UUID k3 = customer(c, "K3");
                UUID o1 = order(c, k1, "O1", 10, true);
                UUID o2 = order(c, k1, "O2", 5, true); // earlier, so first
                UUID o3 = order(c, k1, "O3-inactive", 1, false);
                UUID o4 = order(c, k2, "O4", 1, true);
                item(c, o1, "I-late", 1, 20, true);
                item(c, o1, "I-early", 2, 10, true);
                item(c, o1, "I-inactive", 3, 1, false);
                item(c, o3, "under-an-inactive-order", 4, 1, true);
                item(c, o4, "J1", 5, 1, true);
                EntityManagerFactory emf = context.getBean(EntityManagerFactory.class);
                DataFetcherService fetcher = chainFetcher(emf);
                emf.unwrap(SessionFactory.class).getStatistics().clear();

                List<Map<String, Object>> rows = fetcher.fetchWithRelations("customers",
                        com.almanara.edms.customer.entity.Customer.class, List.of(k1, k2, k3), DEEP_FIELDS);

                assertThat(statements(emf)).isEqualTo(3); // customers, every order, every item
                assertThat(rows).extracting(r -> r.get("companyName")).containsExactly("K1", "K2", "K3");
                assertThat(orderNumbers(rows.get(0))).containsExactly("O2", "O1");
                assertThat(orderNumbers(rows.get(1))).containsExactly("O4");
                assertThat(orders(rows.get(2))).isEmpty();
                assertThat(names(orders(rows.get(0)).get(0))).isEmpty(); // O2 has no items
                assertThat(names(orders(rows.get(0)).get(1))).containsExactly("I-early", "I-late");
                assertThat(names(orders(rows.get(1)).get(0))).containsExactly("J1");
                // the order id fetched to load the items is not part of the result
                assertThat(orders(rows.get(0))).allSatisfy(
                        order -> assertThat(order).containsOnlyKeys("orderNumber", "@items"));
                assertThat(ChildRows.of(orders(rows.get(0)).get(1), "items").rows()).allSatisfy(
                        item -> assertThat(item).containsOnlyKeys("productName"));
            }
        });
    }

    @Test
    void aSelectedIdAtAMiddleLevelIsKeptAndOnlyDeepFieldsStillGiveOneRowPerParent() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID k1 = customer(c, "K1");
                UUID o1 = order(c, k1, "O1", 1, true);
                item(c, o1, "I1", 1, 1, true);
                DataFetcherService fetcher = chainFetcher(context.getBean(EntityManagerFactory.class));

                Map<String, Object> withId = fetcher.fetchWithRelations("customers",
                        com.almanara.edms.customer.entity.Customer.class, List.of(k1),
                        List.of("orders.id", "orders.items.productName")).get(0);
                assertThat(orders(withId).get(0)).containsOnlyKeys("id", "@items").containsEntry("id", o1);

                Map<String, Object> deepOnly = fetcher.fetchWithRelations("customers",
                        com.almanara.edms.customer.entity.Customer.class, List.of(k1),
                        List.of("orders.items.productName")).get(0);
                assertThat(deepOnly).containsOnlyKeys("@orders");
                assertThat(orders(deepOnly).get(0)).containsOnlyKeys("@items");
                assertThat(names(orders(deepOnly).get(0))).containsExactly("I1");
            }
        });
    }

    @Test
    void aDuplicatedParentRepeatsItsWholeTreeAndCountsItEveryTime() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID k1 = customer(c, "K1");
                UUID o1 = order(c, k1, "O1", 1, true);
                item(c, o1, "I1", 1, 1, true);
                item(c, o1, "I2", 2, 2, true);
                DataFetcherService fetcher = chainFetcher(context.getBean(EntityManagerFactory.class));

                List<Map<String, Object>> rows = fetcher.fetchWithRelations("customers",
                        com.almanara.edms.customer.entity.Customer.class, List.of(k1, k1), DEEP_FIELDS);
                assertThat(rows).hasSize(2);
                assertThat(names(orders(rows.get(0)).get(0))).containsExactly("I1", "I2");
                assertThat(names(orders(rows.get(1)).get(0))).containsExactly("I1", "I2");

                // 2 items x 2 occurrences = 4 item rows; 2 customers + 2 orders + 4 items = 8 rows in all
                ReflectionTestUtils.setField(fetcher, "maxChildRows", 3);
                assertThatThrownBy(() -> fetcher.fetchWithRelations("customers",
                        com.almanara.edms.customer.entity.Customer.class, List.of(k1, k1), DEEP_FIELDS))
                        .isInstanceOf(TemplateResourceLimitException.class)
                        .hasMessageContaining("Too many items rows for customers: 4 (maximum 3)");
                ReflectionTestUtils.setField(fetcher, "maxChildRows", 4);
                ReflectionTestUtils.setField(fetcher, "maxExpandedRows", 7);
                assertThatThrownBy(() -> fetcher.fetchWithRelations("customers",
                        com.almanara.edms.customer.entity.Customer.class, List.of(k1, k1), DEEP_FIELDS))
                        .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("8 (maximum 7)");
                ReflectionTestUtils.setField(fetcher, "maxExpandedRows", 8);
                assertThat(fetcher.fetchWithRelations("customers", com.almanara.edms.customer.entity.Customer.class,
                        List.of(k1, k1), DEEP_FIELDS)).hasSize(2);
            }
        });
    }

    @Test
    void theExpansionLimitStopsBeforeADeeperLevelIsFetched() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID k1 = customer(c, "K1");
                UUID o1 = order(c, k1, "O1", 1, true);
                order(c, k1, "O2", 2, true);
                item(c, o1, "I1", 1, 1, true);
                EntityManagerFactory emf = context.getBean(EntityManagerFactory.class);
                DataFetcherService fetcher = chainFetcher(emf);
                ReflectionTestUtils.setField(fetcher, "maxExpandedRows", 2); // 1 customer + 2 orders = 3
                emf.unwrap(SessionFactory.class).getStatistics().clear();

                assertThatThrownBy(() -> fetcher.fetchWithRelations("customers",
                        com.almanara.edms.customer.entity.Customer.class, List.of(k1), DEEP_FIELDS))
                        .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("3 (maximum 2)");
                assertThat(statements(emf)).isEqualTo(2); // the items were never queried
            }
        });
    }

    @Test
    void deepFieldsAreValidatedAlongTheWholeChainAndReportEveryTable() {
        runner().run(context -> {
            DataFetcherService fetcher = chainFetcher(context.getBean(EntityManagerFactory.class));

            fetcher.validateFieldNames("customers", List.of("companyName", "orders.orderNumber",
                    "orders.items.productName"));

            assertThatThrownBy(() -> fetcher.validateFieldNames("customers", List.of("orders.items.nope")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown field 'nope'");
            assertThatThrownBy(() -> fetcher.validateFieldNames("customers", List.of("orders.nope.x")))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Unknown relation 'orders.nope'");
            assertThatThrownBy(() -> fetcher.validateFieldNames("customers", List.of("items.productName")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown relation 'items'");
            assertThatThrownBy(() -> fetcher.validateFieldNames("customers", List.of("orders.items.order")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("relation/collection");
            assertThat(fetcher.relationTables("customers", List.of("companyName", "orders.items.productName",
                    "orders.orderNumber"))).containsExactly("orders", "order_items");
        });
    }

    @Test
    void aLevelWithoutRowsSkipsTheQueriesBelowIt() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID k1 = customer(c, "K1");
                EntityManagerFactory emf = context.getBean(EntityManagerFactory.class);
                DataFetcherService fetcher = chainFetcher(emf);
                emf.unwrap(SessionFactory.class).getStatistics().clear();

                List<Map<String, Object>> rows = fetcher.fetchWithRelations("customers",
                        com.almanara.edms.customer.entity.Customer.class, List.of(k1), DEEP_FIELDS);

                assertThat(statements(emf)).isEqualTo(2); // customers, orders; no items query for no orders
                assertThat(orders(rows.get(0))).isEmpty();
            }
        });
    }

    @Test
    void aDeeperRelationNamedLikeAColumnOfItsParentTableIsAmbiguous() {
        runner().run(context -> {
            DataFetcherService fetcher = fetcher(context.getBean(EntityManagerFactory.class));
            // orders.status is also a column of orders
            ReflectionTestUtils.setField(fetcher, "relationRegistry", new RelationRegistry(List.of(
                    new RelationDefinition("customers", "orders", "orders", "customer", List.of()),
                    new RelationDefinition("orders", "status", "order_items", "order", List.of()))));

            assertThatThrownBy(() -> fetcher.validateFieldNames("customers", List.of("orders.status.productName")))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Relation 'status' on orders is ambiguous");
        });
    }

    // ------------------------------------------------------------ DE-16B: customers.orders in the standard registry

    private UUID order(Connection c, UUID id, UUID customer, String number, long createdSeconds) throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("customer_id", customer);
        values.put("order_number", number);
        values.put("is_active", true);
        values.put("created_at", OffsetDateTime.ofInstant(T0.plusSeconds(createdSeconds), ZoneOffset.UTC));
        return insert(c, "orders", values);
    }

    @Test
    void theStandardRegistryLoadsCustomersOrdersItemsNewestOrderFirstInOneQueryPerLevelWithinTheLimits() {
        runner().run(context -> {
            try (Connection c = connect()) {
                UUID k1 = customer(c, "K1");
                UUID k2 = customer(c, "K2");
                UUID older = order(c, k1, "O-old", 5, true);
                UUID newer = order(c, k1, "O-new", 10, true);
                order(c, k1, "O-inactive", 20, false);
                order(c, UUID.fromString("00000000-0000-0000-0000-00000000000b"), k2, "T-b", 7);
                UUID tieA = order(c, UUID.fromString("00000000-0000-0000-0000-00000000000a"), k2, "T-a", 7);
                item(c, newer, "N-late", 1, 20, true);
                item(c, newer, "N-early", 1, 10, true);
                item(c, older, "D1", 1, 1, true);
                item(c, tieA, "A1", 1, 1, true);
                EntityManagerFactory emf = context.getBean(EntityManagerFactory.class);
                DataFetcherService fetcher = fetcher(emf); // the production registry, not the test chain
                emf.unwrap(SessionFactory.class).getStatistics().clear();

                List<Map<String, Object>> rows = fetcher.fetchWithRelations("customers",
                        com.almanara.edms.customer.entity.Customer.class, List.of(k1, k2), DEEP_FIELDS);

                assertThat(statements(emf)).isEqualTo(3); // customers, every order, every item
                assertThat(orderNumbers(rows.get(0))).containsExactly("O-new", "O-old"); // newest first, active only
                assertThat(orderNumbers(rows.get(1))).containsExactly("T-a", "T-b"); // equal createdAt: id order
                assertThat(names(orders(rows.get(0)).get(0))).containsExactly("N-early", "N-late"); // items oldest first
                assertThat(names(orders(rows.get(0)).get(1))).containsExactly("D1");
                assertThat(names(orders(rows.get(1)).get(1))).isEmpty();
                assertThat(fetcher.relationTables("customers", DEEP_FIELDS)).containsExactly("orders", "order_items");

                // 4 orders under the two customers; 2 customers + 4 orders + 4 items = 10 rows in all
                ReflectionTestUtils.setField(fetcher, "maxChildRows", 3);
                assertThatThrownBy(() -> fetcher.fetchWithRelations("customers",
                        com.almanara.edms.customer.entity.Customer.class, List.of(k1, k2), DEEP_FIELDS))
                        .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("Too many orders rows");
                ReflectionTestUtils.setField(fetcher, "maxChildRows", 4);
                ReflectionTestUtils.setField(fetcher, "maxExpandedRows", 9);
                assertThatThrownBy(() -> fetcher.fetchWithRelations("customers",
                        com.almanara.edms.customer.entity.Customer.class, List.of(k1, k2), DEEP_FIELDS))
                        .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("10 (maximum 9)");
                ReflectionTestUtils.setField(fetcher, "maxExpandedRows", 10);
                assertThat(fetcher.fetchWithRelations("customers", com.almanara.edms.customer.entity.Customer.class,
                        List.of(k1, k2), DEEP_FIELDS)).hasSize(2);
            }
        });
    }
}
