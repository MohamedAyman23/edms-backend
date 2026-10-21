package com.almanara.edms.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.flyway.autoconfigure.FlywayProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Spec 011 AUD-01 / D-A: the deployed chain is pinned to V32 with {@code spring.flyway.target=32} in
 * application.properties (V33 is parked, DEC-10). The pin silently skips every migration above 32, so this guard
 * fails closed: any migration above 32 other than the parked V33, and any name Flyway might read differently, fails
 * the build until the target and the migration plan are reviewed. Reads the real properties and the migration
 * folder; no database or Docker needed.
 */
class FlywayTargetGuardTest {

    private static final String TARGET = "32";
    private static final MigrationVersion TARGET_VERSION = MigrationVersion.fromVersion(TARGET);
    /** The one file above the target that was reviewed, by exact name: the parked V33 (DEC-10). */
    private static final String REVIEWED_ABOVE_TARGET = "V33__create_bulk_generation_ledger.sql";
    private static final String V32_FILE = "V32__add_bulk_generated_to_generated_documents.sql";
    private static final Pattern MIGRATION_NAME = Pattern.compile("^V(\\d+(?:[._]\\d+)*)__.+\\.sql$");

    private static final Path RESOURCES = Path.of("src/main/resources");
    private static final Path MIGRATION_DIR = RESOURCES.resolve("db/migration");
    private static final String BASE = "application.properties";
    private static final String DEV = "application-dev.properties";
    private static final String PROD = "application-prod.properties";
    private static final String TARGET_KEY = "spring.flyway.target";

    @Configuration
    @EnableConfigurationProperties(FlywayProperties.class)
    static class Config {
    }

    // ---------- bound configuration, per profile ----------

    /**
     * Also proves the profile file was really loaded: show-sql is unset in the base file and set by both profile
     * files, and prod also changes ddl-auto (validate to none).
     */
    private void checkBoundProperties(String profile, String ddlAuto, String showSql) {
        String[] args = profile == null ? new String[0] : new String[] {"spring.profiles.active=" + profile};
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Config.class)
                .withPropertyValues(args)
                .run(ctx -> {
                    FlywayProperties flyway = ctx.getBean(FlywayProperties.class);

                    if (profile == null) {
                        assertThat(ctx.getEnvironment().getActiveProfiles()).as("active profiles").isEmpty();
                    } else {
                        assertThat(ctx.getEnvironment().getActiveProfiles()).as("active profiles")
                                .contains(profile);
                    }
                    assertThat(ctx.getEnvironment().getProperty("spring.jpa.hibernate.ddl-auto"))
                            .as("ddl-auto of the loaded files").isEqualTo(ddlAuto);
                    assertThat(ctx.getEnvironment().getProperty("spring.jpa.show-sql"))
                            .as("show-sql of the loaded files").isEqualTo(showSql);
                    assertThat(String.valueOf(flyway.getTarget())).as("spring.flyway.target").isEqualTo(TARGET);
                    assertThat(flyway.getLocations()).as("spring.flyway.locations")
                            .containsExactly("classpath:db/migration");
                    assertThat(flyway.isEnabled()).as("spring.flyway.enabled").isTrue();
                });
    }

    @Test
    void defaultProfilePinsTheTarget() {
        checkBoundProperties(null, "validate", null);
    }

    @Test
    void devProfilePinsTheTarget() {
        checkBoundProperties("dev", "validate", "true");
    }

    @Test
    void prodProfilePinsTheTarget() {
        checkBoundProperties("prod", "none", "false");
    }

    // ---------- the target has a single source ----------

    private static String normalise(String key) {
        return key.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
    }

    /** Normalised keys of the active (non-comment) lines of a properties file, in file order, duplicates kept. */
    private static List<String> keys(String file) throws IOException {
        List<String> keys = new ArrayList<>();
        for (String line : Files.readAllLines(RESOURCES.resolve(file))) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) {
                continue;
            }
            keys.add(normalise(trimmed.split("[=:\\s]", 2)[0]));
        }
        return keys;
    }

    private static List<String> flywayKeys(String file) throws IOException {
        return keys(file).stream().filter(k -> k.startsWith("spring.flyway.")).sorted().toList();
    }

    @Test
    void theTargetIsDeclaredOnceInApplicationPropertiesAndNowhereElse() throws IOException {
        assertThat(keys(BASE)).as(BASE).filteredOn(TARGET_KEY::equals).hasSize(1);
        assertThat(keys(DEV)).as(DEV).doesNotContain(TARGET_KEY);
        assertThat(keys(PROD)).as(PROD).doesNotContain(TARGET_KEY);
    }

    @Test
    void devAndProdFlywayKeysAreUnchanged() throws IOException {
        List<String> expected = Stream.of("enabled", "locations", "baselineonmigrate", "validateonmigrate",
                "outoforder", "createschemas", "schemas").map(k -> "spring.flyway." + k).sorted().toList();

        assertThat(flywayKeys(DEV)).as(DEV + " spring.flyway keys").isEqualTo(expected);
        assertThat(flywayKeys(PROD)).as(PROD + " spring.flyway keys").isEqualTo(expected);
        assertThat(flywayKeys(BASE)).as(BASE + " spring.flyway keys")
                .isEqualTo(Stream.concat(expected.stream(), Stream.of(TARGET_KEY)).sorted().toList());
    }

    @Test
    void onlyTheThreePropertiesFilesConfigureTheApplication() throws IOException {
        try (Stream<Path> top = Files.list(RESOURCES); Stream<Path> all = Files.walk(RESOURCES)) {
            Set<String> topNames = top.map(p -> p.getFileName().toString()).collect(Collectors.toSet());

            assertThat(topNames.stream().filter(n -> n.startsWith("application")))
                    .as("application* entries").containsExactlyInAnyOrder(BASE, DEV, PROD);
            assertThat(topNames).as("config directory").doesNotContain("config");
            assertThat(all.map(p -> p.getFileName().toString().toLowerCase(Locale.ROOT))
                    .filter(n -> n.endsWith(".yml") || n.endsWith(".yaml")))
                    .as("yml/yaml files under src/main/resources").isEmpty();
        }
        for (String file : List.of(BASE, DEV, PROD)) {
            assertThat(keys(file)).as(file + " spring.config keys").noneMatch(k -> k.startsWith("spring.config."));
        }
    }

    @Test
    void noFlywayOverrideInTheTestProcess() {
        List<String> found = new ArrayList<>();
        Stream.concat(System.getenv().keySet().stream(), System.getProperties().stringPropertyNames().stream())
                .map(k -> k.toUpperCase(Locale.ROOT).replace('.', '_').replace('-', '_'))
                .filter(k -> k.startsWith("SPRING_FLYWAY_") || k.startsWith("FLYWAY_"))
                .forEach(found::add);

        assertThat(found).as("Flyway settings in environment variables or system properties").isEmpty();
    }

    // ---------- migration inventory ----------

    /** Files (relative to db/migration) that fail the guard, each with the reason. Empty means the folder is reviewed. */
    static List<String> offenders(Collection<String> files) {
        List<String> offenders = new ArrayList<>();
        for (String file : new TreeSet<>(files)) {
            if (file.contains("/")) {
                offenders.add(file + " (subdirectory or directory entry)");
                continue;
            }
            Matcher m = MIGRATION_NAME.matcher(file);
            if (!m.matches()) {
                offenders.add(file + " (not a plain V<version>__<name>.sql file)");
                continue;
            }
            MigrationVersion version = MigrationVersion.fromVersion(m.group(1).replace('_', '.'));
            if (version.compareTo(TARGET_VERSION) > 0 && !REVIEWED_ABOVE_TARGET.equals(file)) {
                offenders.add(file + " (version " + version + " is above the target " + TARGET
                        + " and is not the reviewed " + REVIEWED_ABOVE_TARGET + ")");
            }
        }
        return offenders;
    }

    static String failureMessage(List<String> offenders) {
        return "Migration files not covered by the Flyway target guard: " + String.join("; ", offenders)
                + ". application.properties pins spring.flyway.target=" + TARGET + ", which silently skips every"
                + " migration above " + TARGET + " (V33 is parked, DEC-10, specs/011). Procedure (P-01): decide"
                + " whether to adopt or retire V33 or to ship the new migration, then change or remove"
                + " spring.flyway.target in src/main/resources/application.properties and update"
                + " FlywayTargetGuardTest (target and reviewed versions) in the same change.";
    }

    private static Set<String> classpathMigrationFiles() throws IOException {
        Set<String> files = new TreeSet<>();
        for (Resource r : new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/**")) {
            URL url = r.getURL();
            String s = url.toString();
            int at = s.indexOf("db/migration/");
            String relative = at < 0 ? s : s.substring(at + "db/migration/".length());
            if (relative.isEmpty()) {
                continue;
            }
            if ("file".equals(url.getProtocol()) && r.getFile().isDirectory() && !relative.endsWith("/")) {
                relative += "/";
            }
            files.add(relative);
        }
        return files;
    }

    private static Set<String> diskMigrationFiles() throws IOException {
        try (Stream<Path> walk = Files.walk(MIGRATION_DIR)) {
            return walk.filter(p -> !p.equals(MIGRATION_DIR))
                    .map(p -> MIGRATION_DIR.relativize(p).toString().replace('\\', '/')
                            + (Files.isDirectory(p) ? "/" : ""))
                    .collect(Collectors.toCollection(TreeSet::new));
        }
    }

    @Test
    void classpathAndSourceMigrationFoldersAreTheSameSet() throws IOException {
        assertThat(classpathMigrationFiles())
                .as("classpath*:db/migration/** vs src/main/resources/db/migration (run mvn clean if stale)")
                .isEqualTo(diskMigrationFiles());
    }

    @Test
    void noUnreviewedMigrationAboveTheTarget() throws IOException {
        Set<String> all = new TreeSet<>(classpathMigrationFiles());
        all.addAll(diskMigrationFiles());

        List<String> offenders = offenders(all);

        assertThat(offenders).as(offenders.isEmpty() ? "migrations" : failureMessage(offenders)).isEmpty();
    }

    // ---------- the guard itself fails closed ----------

    @Test
    void parserAcceptsNothingOrOnlyTheParkedV33() {
        assertThat(offenders(List.of())).isEmpty();
        assertThat(offenders(List.of("V1__a.sql", "V32__b.sql"))).isEmpty();
        assertThat(offenders(List.of("V32__b.sql", REVIEWED_ABOVE_TARGET))).isEmpty();
        assertThat(offenders(List.of(REVIEWED_ABOVE_TARGET))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"V34__x.sql", "V33__other.sql", "V32.1__x.sql", "V32_1__x.sql", "R__x.sql",
            "v34__x.sql", "sub/V34__x.sql", "V34__x.java", "V34__x.class", "V100__x.sql"})
    void parserRejects(String file) {
        List<String> offenders = offenders(List.of(REVIEWED_ABOVE_TARGET, file));

        assertThat(offenders).hasSize(1);
        assertThat(offenders.get(0)).startsWith(file);
    }

    @Test
    void parserRejectsV34NextToV33() {
        assertThat(offenders(List.of(REVIEWED_ABOVE_TARGET, "V34__b.sql"))).hasSize(1);
    }

    @Test
    void parserRejectsAnotherV33NextToTheReviewedOne() {
        assertThat(offenders(List.of(REVIEWED_ABOVE_TARGET, "V33__other.sql"))).hasSize(1);
    }

    @Test
    void v32IsPresentOnBothScans() throws IOException {
        assertThat(classpathMigrationFiles()).as("classpath scan").contains(V32_FILE);
        assertThat(diskMigrationFiles()).as("disk scan").contains(V32_FILE);
    }

    @Test
    void failureMessageNamesTheFilesThePropertyAndTheProcedure() {
        String message = failureMessage(offenders(List.of("V34__x.sql", "R__y.sql")));

        assertThat(message).contains("V34__x.sql", "R__y.sql", "spring.flyway.target", "application.properties",
                "DEC-10", "P-01", "FlywayTargetGuardTest");
    }

    @Test
    void migrationNamesParseWithFlywayVersions() {
        Map<String, Boolean> aboveTarget = Map.of("32", false, "32.1", true, "33", true, "9", false);

        aboveTarget.forEach((v, above) -> assertThat(MigrationVersion.fromVersion(v).compareTo(TARGET_VERSION) > 0)
                .as(v).isEqualTo(above));
    }
}
