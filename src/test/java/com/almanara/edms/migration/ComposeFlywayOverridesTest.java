package com.almanara.edms.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

/**
 * BR-045: environment variables outrank the properties files, so a Compose file must not switch off Flyway
 * validation or set a Flyway option (such as the target pinned in application.properties, spec 011 D-A) or a
 * configuration or JVM-option channel that could carry one. Parses the real Compose files and Dockerfiles; no
 * Docker needed.
 */
class ComposeFlywayOverridesTest {

    private static final String VALIDATE = "SPRING_FLYWAY_VALIDATE_ON_MIGRATE";
    private static final String PATTERNS = "SPRING_FLYWAY_IGNORE_MIGRATION_PATTERNS";
    private static final String OUT_OF_ORDER = "SPRING_FLYWAY_OUT_OF_ORDER";

    /** The only Flyway settings a Compose file may carry, with their required values. */
    private static final Map<String, String> ALLOWED_FLYWAY = Map.of(
            "SPRING_FLYWAY_ENABLED", "true",
            "SPRING_FLYWAY_LOCATIONS", "classpath:db/migration",
            "SPRING_FLYWAY_BASELINE_ON_MIGRATE", "false");
    private static final List<String> FORBIDDEN_CHANNELS = List.of("SPRING_APPLICATION_JSON", "JAVA_TOOL_OPTIONS",
            "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS");
    private static final List<String> FORBIDDEN_DOCKERFILE_TOKENS = List.of("spring.flyway", "spring_flyway",
            "flyway.", "flyway_", "spring.config.", "spring_application_json", "java_tool_options",
            "jdk_java_options", "spring-boot.run.arguments");
    /** Substrings that must not appear in the value of any other environment entry (lower-cased comparison). */
    private static final List<String> FORBIDDEN_VALUE_TOKENS = List.of("flyway", "spring.config.", "spring_config_",
            "spring-boot.run.arguments", "spring-boot.run.jvmarguments");

    @SuppressWarnings("unchecked")
    private static Map<String, Object> app(String file) throws IOException {
        try (Reader in = Files.newBufferedReader(Path.of(file))) {
            Map<String, Object> compose = new Yaml().load(in);
            Map<String, Object> services = (Map<String, Object>) compose.get("services");
            return (Map<String, Object>) services.get("app");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> appEnvironment(String file) throws IOException {
        Object env = app(file).get("environment");
        assertThat(env).as(file + " app.environment").isInstanceOf(Map.class);
        return (Map<String, Object>) env;
    }

    private static String normalise(String key) {
        return key.toUpperCase(Locale.ROOT).replace('.', '_').replace('-', '_');
    }

    /** Environment entries that carry or could carry a Flyway setting other than the allowed ones. */
    private static List<String> flywayViolations(Map<String, Object> env) {
        List<String> violations = new ArrayList<>();
        env.forEach((rawKey, rawValue) -> {
            String key = normalise(rawKey);
            String value = String.valueOf(rawValue).trim();
            if (key.contains("FLYWAY")) {
                String required = ALLOWED_FLYWAY.get(key);
                if (required == null || !required.equals(value)) {
                    violations.add(rawKey + "=" + value);
                }
            } else if (key.startsWith("SPRING_CONFIG_") || FORBIDDEN_CHANNELS.stream().anyMatch(key::equals)) {
                violations.add(rawKey + "=" + value);
            } else {
                String lowered = value.toLowerCase(Locale.ROOT);
                if (FORBIDDEN_VALUE_TOKENS.stream().anyMatch(lowered::contains)) {
                    violations.add(rawKey + "=" + value);
                }
            }
        });
        return violations;
    }

    /** Volume entries (short or long syntax) that mount a configuration directory, an application file or /app. */
    private static List<String> mountViolations(Object volume) {
        List<String> violations = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        String target = null;

        if (volume instanceof String text) {
            texts.add(text);
            // SOURCE:TARGET[:MODE] or a lone anonymous TARGET; the target is the last absolute part, which also
            // skips a Windows drive source such as C:/x
            String[] parts = text.split(":");
            for (int i = parts.length - 1; i >= 0; i--) {
                if (parts[i].startsWith("/")) {
                    target = parts[i];
                    break;
                }
            }
        } else if (volume instanceof Map<?, ?> map) {
            map.values().forEach(v -> texts.add(String.valueOf(v)));
            target = String.valueOf(map.get("target"));
        } else {
            violations.add("unsupported volume entry type: " + volume);
            return violations;
        }
        for (String text : texts) {
            for (String segment : text.toLowerCase(Locale.ROOT).split("[/\\\\:]")) {
                if (segment.equals("config") || segment.startsWith("application")) {
                    violations.add(volume + " (segment " + segment + ")");
                    break;
                }
            }
        }
        if (target != null && target.replaceAll("/+$", "").equals("/app")) {
            violations.add(volume + " (mounted over /app)");
        }
        return violations;
    }

    @ParameterizedTest
    @ValueSource(strings = {"docker-compose.yml", "docker-compose.dev.yml", "docker-compose.prod.yml"})
    void composeDoesNotOverrideFlywayValidation(String file) throws IOException {
        Map<String, Object> env = appEnvironment(file);

        assertThat(env).as(file + " parsed environment").containsKey("SPRING_PROFILES_ACTIVE");
        assertThat(env).as(file).doesNotContainKeys(VALIDATE, PATTERNS, OUT_OF_ORDER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"docker-compose.yml", "docker-compose.dev.yml", "docker-compose.prod.yml"})
    void composeCarriesOnlyTheAllowedFlywaySettings(String file) throws IOException {
        assertThat(flywayViolations(appEnvironment(file))).as(file).isEmpty();
    }

    @Test
    void theViolationCheckCatchesRelaxedNamesAndChannels() {
        Map<String, Object> env = Map.of(
                "spring.flyway.target", "33",
                "SPRING-FLYWAY-LOCATIONS", "classpath:other",
                "FLYWAY_TARGET", "latest",
                "SPRING_FLYWAY_ENABLED", false,
                "SPRING_APPLICATION_JSON", "{}",
                "SPRING_CONFIG_ADDITIONAL_LOCATION", "file:/x",
                "JAVA_TOOL_OPTIONS", "-Dx=y",
                "SPRING_FLYWAY_BASELINE_ON_MIGRATE", false);

        assertThat(flywayViolations(env)).hasSize(7);
    }

    @Test
    void theViolationCheckCatchesFlywaySettingsInOtherValues() {
        for (Map.Entry<String, String> bad : Map.of(
                "MAVEN_OPTS", "-Dspring-boot.run.arguments=--spring.flyway.target=33",
                "JAVA_OPTS", "-Dspring.flyway.target=33",
                "SPRING_MAIN_X", "--spring.config.location=file:/x").entrySet()) {
            assertThat(flywayViolations(Map.of(bad.getKey(), bad.getValue()))).as(bad.getKey()).hasSize(1);
        }
        assertThat(flywayViolations(Map.of("DB_HOST", "postgres"))).isEmpty();
        assertThat(flywayViolations(Map.of("SPRING_FLYWAY_LOCATIONS", "classpath:db/migration"))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"docker-compose.yml", "docker-compose.dev.yml", "docker-compose.prod.yml"})
    void appHasNoCommandOrEntrypoint(String file) throws IOException {
        assertThat(app(file)).as(file + " app").doesNotContainKeys("command", "entrypoint");
    }

    @ParameterizedTest
    @ValueSource(strings = {"docker-compose.yml", "docker-compose.dev.yml", "docker-compose.prod.yml"})
    void envFileIsOnlyTheProdOne(String file) throws IOException {
        Map<String, Object> app = app(file);

        if (file.equals("docker-compose.prod.yml")) {
            assertThat(app.get("env_file")).as(file + " env_file").isEqualTo(List.of(".env.prod"));
        } else {
            assertThat(app).as(file + " app").doesNotContainKey("env_file");
        }
    }

    @Test
    void rootComposeFilesAndDockerfilesArePinned() throws IOException {
        try (java.util.stream.Stream<Path> files = Files.list(Path.of("."))) {
            List<String> names = files.filter(Files::isRegularFile).map(p -> p.getFileName().toString()).toList();

            assertThat(names.stream().filter(n -> n.toLowerCase(Locale.ROOT).matches(".*compose.*\\.ya?ml")).sorted())
                    .as("compose files in the project root")
                    .containsExactly("docker-compose.dev.yml", "docker-compose.prod.yml", "docker-compose.yml");
            assertThat(names.stream().filter(n -> n.startsWith("Dockerfile")).sorted())
                    .as("Dockerfiles in the project root").containsExactly("Dockerfile.dev", "Dockerfile.prod");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"docker-compose.yml", "docker-compose.dev.yml", "docker-compose.prod.yml"})
    void appMountsNoConfigurationDirectoryOrApplicationFile(String file) throws IOException {
        Object volumes = app(file).get("volumes");

        if (volumes == null) {
            return;
        }
        assertThat(volumes).as(file + " app.volumes").isInstanceOf(List.class);
        for (Object volume : (List<?>) volumes) {
            assertThat(mountViolations(volume)).as(file + " mount " + volume).isEmpty();
        }
    }

    @Test
    void theMountCheckCatchesConfigurationMountsAndTheWorkingDirectory() {
        for (Object bad : List.of("./x:/app", "./x:/app/", "./x:/app:ro", "C:/x:/app", "C:\\x:/app", "/app",
                Map.of("type", "bind", "source", "./cfg", "target", "/app/config"),
                Map.of("type", "bind", "source", "./application-prod.properties",
                        "target", "/app/application-prod.properties"))) {
            assertThat(mountViolations(bad)).as(String.valueOf(bad)).isNotEmpty();
        }
        for (Object good : List.of("./logs:/app/logs", "./src:/app/src", "maven_repo_dev:/root/.m2",
                Map.of("type", "volume", "source", "data", "target", "/app/logs"))) {
            assertThat(mountViolations(good)).as(String.valueOf(good)).isEmpty();
        }
        assertThat(mountViolations(42)).as("unsupported entry type").isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Dockerfile.dev", "Dockerfile.prod"})
    void dockerfilesCarryNoFlywayOrConfigOverride(String file) throws IOException {
        String text = Files.readString(Path.of(file)).toLowerCase(Locale.ROOT);

        for (String token : FORBIDDEN_DOCKERFILE_TOKENS) {
            assertThat(text).as(file + " must not contain " + token).doesNotContain(token);
        }
        text.lines().filter(line -> line.contains("jvmarguments"))
                .forEach(line -> assertThat(line).as(file + " jvmArguments").doesNotContain("flyway"));
    }

    @Test
    void propertiesStillEnableValidation() throws IOException {
        String base = Files.readString(Path.of("src/main/resources/application.properties"));

        assertThat(base).contains("spring.flyway.validate-on-migrate=true");
    }
}
