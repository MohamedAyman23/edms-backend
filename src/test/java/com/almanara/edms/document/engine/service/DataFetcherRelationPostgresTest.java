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
import com.almanara.edms.order.entity.Order;

import jakarta.persistence.EntityManagerFactory;

/**
 * M1a against a real PostgreSQL: the batched child query for {@code orders.items}: grouping, order, active filter,
 * duplicate parents, the number of statements, validation, limits, and that a flat selection is untouched. Skipped
 * (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class DataFetcherRelationPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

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
}
