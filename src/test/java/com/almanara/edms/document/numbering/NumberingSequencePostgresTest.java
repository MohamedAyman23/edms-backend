package com.almanara.edms.document.numbering;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.support.LoopbackContainers;

/**
 * Runs NumberingService.NEXT_SEQUENCE_SQL and the V14 migration against a
 * real PostgreSQL. Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class NumberingSequencePostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    // :year and :month both get the requested period; the row's own reset policy picks the one it uses
    private static final Pattern NAMED_PARAM = Pattern.compile(":(year|month|id)\\b");

    private static UUID legacyYearly;
    private static UUID legacyNever;
    private static UUID legacyMonthly;

    // Migrate to the last version before V14, create counters the old code had
    // been using, then apply V14.
    @BeforeAll
    static void migrateThroughV14() throws SQLException {
        flyway(lastVersionBeforeV14()).migrate();
        try (Connection c = connect()) {
            legacyYearly = insertConfig(c, "YEARLY", 1, 5);
            legacyNever = insertConfig(c, "NEVER", 1, 0);
            legacyMonthly = insertConfig(c, "MONTHLY", 1, 3);
        }
        flyway(null).migrate();
    }

    // V14: counters move onto the last issued number; used period configs are stamped
    @Test
    void migrationKeepsExistingCountersFromRepeatingNumbers() throws SQLException {
        LocalDate cairoToday = LocalDate.now(ZoneId.of("Africa/Cairo"));
        String year = cairoToday.format(DateTimeFormatter.ofPattern("yyyy"));
        String month = cairoToday.format(DateTimeFormatter.ofPattern("yyyy-MM"));

        try (Connection c = connect()) {
            assertThat(counter(c, legacyYearly)).isEqualTo(6);
            assertThat(period(c, legacyYearly)).isEqualTo(year);
            assertThat(counter(c, legacyNever)).isZero();
            assertThat(period(c, legacyNever)).isNull();
            assertThat(counter(c, legacyMonthly)).isEqualTo(4);
            assertThat(period(c, legacyMonthly)).isEqualTo(month);

            // the old code had already issued ...6 this year; continue, don't reset
            assertThat(next(c, legacyYearly, year)).isEqualTo(7);
        }
    }

    @Test
    void neverPolicyIssuesConsecutiveNumbersFromStart() throws SQLException {
        try (Connection c = connect()) {
            UUID id = insertConfig(c, "NEVER", 1, 0);
            assertThat(List.of(next(c, id, null), next(c, id, null), next(c, id, null)))
                    .containsExactly(1L, 2L, 3L);
        }
    }

    @Test
    void sequenceStartIsTheFirstIssuedNumber() throws SQLException {
        try (Connection c = connect()) {
            UUID id = insertConfig(c, "NEVER", 1000, 0);
            assertThat(next(c, id, null)).isEqualTo(1000);
            assertThat(next(c, id, null)).isEqualTo(1001);
        }
    }

    @Test
    void sequenceStartAboveCounterWins() throws SQLException {
        try (Connection c = connect()) {
            UUID id = insertConfig(c, "NEVER", 1, 5);
            execute(c, "UPDATE numbering_configurations SET sequence_start = 50 WHERE id = '" + id + "'");
            assertThat(next(c, id, null)).isEqualTo(50);
            assertThat(next(c, id, null)).isEqualTo(51);
        }
    }

    @Test
    void yearlyPolicyRestartsAtSequenceStartInNewPeriod() throws SQLException {
        try (Connection c = connect()) {
            UUID id = insertConfig(c, "YEARLY", 1, 0);
            assertThat(next(c, id, "2026")).isEqualTo(1);
            assertThat(next(c, id, "2026")).isEqualTo(2);
            assertThat(next(c, id, "2027")).isEqualTo(1);
            assertThat(period(c, id)).isEqualTo("2027");
        }
    }

    @Test
    void monthlyPolicyContinuesWithinPeriod() throws SQLException {
        try (Connection c = connect()) {
            UUID id = insertConfig(c, "MONTHLY", 1, 0);
            assertThat(next(c, id, "2026-10")).isEqualTo(1);
            assertThat(next(c, id, "2026-10")).isEqualTo(2);
            assertThat(next(c, id, "2026-11")).isEqualTo(1);
        }
    }

    @Test
    void clearedPeriodStartsFreshPeriod() throws SQLException {
        try (Connection c = connect()) {
            UUID id = insertConfig(c, "YEARLY", 1, 0);
            next(c, id, "2026");
            next(c, id, "2026");
            execute(c, "UPDATE numbering_configurations SET current_period = NULL WHERE id = '" + id + "'");
            assertThat(next(c, id, "2026")).isEqualTo(1);
        }
    }

    // Row lock makes concurrent allocation gap-free and duplicate-free
    @Test
    void concurrentAllocationsAreDistinctAndGapFree() throws Exception {
        UUID id;
        try (Connection c = connect()) {
            id = insertConfig(c, "NEVER", 1, 0);
        }
        int callers = 20;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try {
            List<Callable<Long>> tasks = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                tasks.add(() -> {
                    try (Connection c = connect()) {
                        return next(c, id, null);
                    }
                });
            }
            Set<Long> issued = new TreeSet<>();
            for (Future<Long> f : pool.invokeAll(tasks)) {
                issued.add(f.get());
            }
            assertThat(issued).hasSize(callers).first().isEqualTo(1L);
            assertThat(issued).last().isEqualTo((long) callers);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------- Spec 015 ----------

    // FR-N14 (B3): a stored period later than the requested one is never moved back; the series continues in it
    @Test
    void anOlderRequestedPeriodNeverMovesTheStoredPeriodBack() throws SQLException {
        try (Connection c = connect()) {
            UUID id = insertConfig(c, "MONTHLY", 1, 0);
            assertThat(next(c, id, "2026-11")).isEqualTo(1);
            assertThat(next(c, id, "2026-10")).as("late October request").isEqualTo(2);
            assertThat(period(c, id)).isEqualTo("2026-11");
            assertThat(next(c, id, "2026-11")).isEqualTo(3);
        }
    }

    // B3 concurrency: an allocation that computed October waits behind one that commits November, then stays in it
    @Test
    void aWaitingOctoberAllocationDoesNotRegressAfterNovemberCommits() throws Exception {
        UUID id;
        try (Connection c = connect()) {
            id = insertConfig(c, "MONTHLY", 1, 0);
        }
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection november = connect()) {
            november.setAutoCommit(false);
            assertThat(next(november, id, "2026-11")).isEqualTo(1);
            Future<Long> october = pool.submit(() -> {
                try (Connection c = connect()) {
                    return next(c, id, "2026-10");
                }
            });
            Thread.sleep(500);
            assertThat(october.isDone()).as("waits for the row lock").isFalse();
            november.commit();
            assertThat(october.get(30, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
        try (Connection c = connect()) {
            assertThat(period(c, id)).isEqualTo("2026-11");
        }
    }

    // FR-N04 / V34: rows that existed before V34 are COMPACT; the CHECK and the DASHED code index exist
    @Test
    void v34MakesExistingConfigurationsCompactAndAddsItsConstraints() throws SQLException {
        try (Connection c = connect()) {
            for (UUID legacy : List.of(legacyYearly, legacyNever, legacyMonthly)) {
                assertThat(single(c, "SELECT number_format FROM numbering_configurations WHERE id = ?", legacy))
                        .isEqualTo("COMPACT");
            }
            assertThat(scalar(c, "SELECT count(*) FROM pg_constraint WHERE conname = 'chk_numbering_number_format' "
                    + "AND conrelid = 'numbering_configurations'::regclass")).isEqualTo("1");
            assertThat(scalar(c, "SELECT count(*) FROM pg_indexes WHERE indexname = 'uk_numbering_dashed_code'"))
                    .isEqualTo("1");
        }
    }

    @Test
    void v34RefusesAnUnknownFormatAndASecondDashedConfigurationWithTheSameCode() throws SQLException {
        try (Connection c = connect()) {
            UUID id = insertConfig(c, "MONTHLY", 1, 0);
            assertThatSql(c, "UPDATE numbering_configurations SET number_format = 'OTHER' WHERE id = '" + id + "'")
                    .contains("chk_numbering_number_format");
            execute(c, "UPDATE numbering_configurations SET number_format = 'DASHED', prefix = 'DUPC' WHERE id = '"
                    + id + "'");
            UUID other = insertConfig(c, "NEVER", 1, 0);
            assertThatSql(c, "UPDATE numbering_configurations SET number_format = 'DASHED', prefix = 'dupc' WHERE id = '"
                    + other + "'").contains("uk_numbering_dashed_code");
        }
    }

    // The names the exception handler maps to 409, and the isolation the lock-then-read paths rely on
    @Test
    void theDocumentNumberConstraintNameAndTheDefaultIsolationAreAsTheCodeAssumes() throws SQLException {
        try (Connection c = connect()) {
            assertThat(scalar(c, "SELECT count(*) FROM pg_constraint WHERE conname = "
                    + "'generated_documents_document_number_key' AND contype = 'u'")).isEqualTo("1");
            assertThat(scalar(c, "SELECT current_setting('transaction_isolation')")).isEqualTo("read committed");
        }
    }

    private static String scalar(Connection c, String sql) throws SQLException {
        try (var st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static org.assertj.core.api.AbstractStringAssert<?> assertThatSql(Connection c, String sql) {
        try {
            execute(c, sql);
        } catch (SQLException e) {
            return assertThat(e.getMessage());
        }
        throw new AssertionError("expected a constraint violation: " + sql);
    }

    // ---------- helpers ----------

    private static Flyway flyway(String target) {
        var config = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("edms")
                .createSchemas(true)
                .locations("classpath:db/migration");
        if (target != null) {
            config.target(target);
        }
        return config.load();
    }

    /** Newest migration below V14 present in this checkout (not hard-coded: V12/V13 may be absent). */
    private static String lastVersionBeforeV14() {
        MigrationVersion v14 = MigrationVersion.fromVersion("14");
        return Arrays.stream(flyway(null).info().all())
                .map(MigrationInfo::getVersion)
                .filter(version -> version != null && version.compareTo(v14) < 0)
                .max(Comparator.naturalOrder())
                .orElseThrow()
                .getVersion();
    }

    private static Connection connect() throws SQLException {
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms";
        return DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    /** Executes the production SQL, binding its named parameters in order. */
    private static long next(Connection c, UUID id, String period) throws SQLException {
        List<String> names = new ArrayList<>();
        Matcher m = NAMED_PARAM.matcher(NumberingService.NEXT_SEQUENCE_SQL);
        while (m.find()) {
            names.add(m.group(1));
        }
        String jdbcSql = NAMED_PARAM.matcher(NumberingService.NEXT_SEQUENCE_SQL).replaceAll("?");
        try (PreparedStatement ps = c.prepareStatement(jdbcSql)) {
            for (int i = 0; i < names.size(); i++) {
                if (names.get(i).equals("id")) {
                    ps.setObject(i + 1, id);
                } else if (period == null) {
                    ps.setNull(i + 1, Types.VARCHAR);
                } else {
                    ps.setString(i + 1, period);
                }
            }
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static UUID insertConfig(Connection c, String policy, long start, long current) throws SQLException {
        UUID typeId = UUID.randomUUID();
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO document_types (id, code, name) VALUES (?, ?, 'Test')")) {
            ps.setObject(1, typeId);
            ps.setString(2, "T" + typeId.toString().substring(0, 12));
            ps.executeUpdate();
        }
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO numbering_configurations
                    (id, document_type_id, prefix, sequence_start, current_sequence, reset_policy)
                VALUES (?, ?, 'T', ?, ?, ?)""")) {
            ps.setObject(1, id);
            ps.setObject(2, typeId);
            ps.setLong(3, start);
            ps.setLong(4, current);
            ps.setString(5, policy);
            ps.executeUpdate();
        }
        return id;
    }

    private static long counter(Connection c, UUID id) throws SQLException {
        return Long.parseLong(single(c, "SELECT current_sequence FROM numbering_configurations WHERE id = ?", id));
    }

    private static String period(Connection c, UUID id) throws SQLException {
        return single(c, "SELECT current_period FROM numbering_configurations WHERE id = ?", id);
    }

    private static String single(Connection c, String sql, UUID id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    private static void execute(Connection c, String sql) throws SQLException {
        try (var st = c.createStatement()) {
            st.executeUpdate(sql);
        }
    }
}
