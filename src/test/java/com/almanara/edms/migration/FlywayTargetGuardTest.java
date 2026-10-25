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
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
 * Flyway configuration guard. The V32 target pin (Spec 011 D-A) was removed when the parked V33 was retired (C-7
 * moved to specs/012-bulk-generation-ledger/parked-c7/): Flyway applies every migration in db/migration. This guard
 * keeps the configuration single-sourced and unpinned, and fails on any migration file name Flyway might read
 * differently. Reads the real properties and the migration folder; no database or Docker needed.
 */
class FlywayTargetGuardTest {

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
                    assertThat(ctx.getEnvironment().getProperty(TARGET_KEY)).as(TARGET_KEY).isNull();
                    assertThat(flyway.getLocations()).as("spring.flyway.locations")
                            .containsExactly("classpath:db/migration");
                    assertThat(flyway.isEnabled()).as("spring.flyway.enabled").isTrue();
                });
    }

    @Test
    void defaultProfileSetsNoTarget() {
        checkBoundProperties(null, "validate", null);
    }

    @Test
    void devProfileSetsNoTarget() {
        checkBoundProperties("dev", "validate", "true");
    }

    @Test
    void prodProfileSetsNoTarget() {
        checkBoundProperties("prod", "none", "false");
    }

    // ---------- no properties file sets a target ----------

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
    void noPropertiesFileDeclaresATarget() throws IOException {
        for (String file : List.of(BASE, DEV, PROD)) {
            assertThat(keys(file)).as(file).doesNotContain(TARGET_KEY);
        }
    }

    @Test
    void flywayKeysAreUnchanged() throws IOException {
        List<String> expected = Stream.of("enabled", "locations", "baselineonmigrate", "validateonmigrate",
                "outoforder", "createschemas", "schemas").map(k -> "spring.flyway." + k).sorted().toList();

        assertThat(flywayKeys(DEV)).as(DEV + " spring.flyway keys").isEqualTo(expected);
        assertThat(flywayKeys(PROD)).as(PROD + " spring.flyway keys").isEqualTo(expected);
        assertThat(flywayKeys(BASE)).as(BASE + " spring.flyway keys").isEqualTo(expected);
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

    /** Files (relative to db/migration) that fail the guard, each with the reason. Empty means the folder is valid. */
    static List<String> offenders(Collection<String> files) {
        List<String> offenders = new ArrayList<>();
        for (String file : new TreeSet<>(files)) {
            if (file.contains("/")) {
                offenders.add(file + " (subdirectory or directory entry)");
            } else if (!MIGRATION_NAME.matcher(file).matches()) {
                offenders.add(file + " (not a plain V<version>__<name>.sql file)");
            }
        }
        return offenders;
    }

    static String failureMessage(List<String> offenders) {
        return "Migration files Flyway might read differently: " + String.join("; ", offenders)
                + ". db/migration holds only plain versioned files V<version>__<name>.sql, with no subdirectories"
                + " (FlywayTargetGuardTest).";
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
    void everyMigrationFileIsAPlainVersionedMigration() throws IOException {
        Set<String> all = new TreeSet<>(classpathMigrationFiles());
        all.addAll(diskMigrationFiles());

        List<String> offenders = offenders(all);

        assertThat(offenders).as(offenders.isEmpty() ? "migrations" : failureMessage(offenders)).isEmpty();
    }

    // ---------- the guard itself fails closed ----------

    @Test
    void parserAcceptsPlainVersionedMigrations() {
        assertThat(offenders(List.of())).isEmpty();
        assertThat(offenders(List.of("V1__a.sql", "V32__b.sql", "V33__c.sql", "V100__d.sql", "V32.1__e.sql",
                "V32_1__f.sql"))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"R__x.sql", "v34__x.sql", "sub/V34__x.sql", "V34__x.java", "V34__x.class", "V34_x.sql"})
    void parserRejects(String file) {
        List<String> offenders = offenders(List.of(V32_FILE, file));

        assertThat(offenders).hasSize(1);
        assertThat(offenders.get(0)).startsWith(file);
    }

    @Test
    void v32IsPresentOnBothScans() throws IOException {
        assertThat(classpathMigrationFiles()).as("classpath scan").contains(V32_FILE);
        assertThat(diskMigrationFiles()).as("disk scan").contains(V32_FILE);
    }

    @Test
    void failureMessageNamesTheFilesAndTheRule() {
        String message = failureMessage(offenders(List.of("V34__x.java", "R__y.sql")));

        assertThat(message).contains("V34__x.java", "R__y.sql", "V<version>__<name>.sql", "FlywayTargetGuardTest");
    }
}
