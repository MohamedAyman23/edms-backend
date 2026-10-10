package com.almanara.edms.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

/**
 * BR-045: environment variables outrank the properties files, so a Compose file must not switch off Flyway
 * validation or change the ignored-migration patterns that application.properties configures. Parses the real
 * Compose files; no Docker needed.
 */
class ComposeFlywayOverridesTest {

    private static final String VALIDATE = "SPRING_FLYWAY_VALIDATE_ON_MIGRATE";
    private static final String PATTERNS = "SPRING_FLYWAY_IGNORE_MIGRATION_PATTERNS";
    private static final String OUT_OF_ORDER = "SPRING_FLYWAY_OUT_OF_ORDER";

    @SuppressWarnings("unchecked")
    private static Map<String, Object> appEnvironment(String file) throws IOException {
        try (Reader in = Files.newBufferedReader(Path.of(file))) {
            Map<String, Object> compose = new Yaml().load(in);
            Map<String, Object> services = (Map<String, Object>) compose.get("services");
            Map<String, Object> app = (Map<String, Object>) services.get("app");
            Object env = app.get("environment");
            assertThat(env).as(file + " app.environment").isInstanceOf(Map.class);
            return (Map<String, Object>) env;
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"docker-compose.yml", "docker-compose.dev.yml", "docker-compose.prod.yml"})
    void composeDoesNotOverrideFlywayValidation(String file) throws IOException {
        Map<String, Object> env = appEnvironment(file);

        assertThat(env).as(file + " parsed environment").containsKey("SPRING_PROFILES_ACTIVE");
        assertThat(env).as(file).doesNotContainKeys(VALIDATE, PATTERNS, OUT_OF_ORDER);
    }

    @Test
    void propertiesStillEnableValidation() throws IOException {
        String base = Files.readString(Path.of("src/main/resources/application.properties"));

        assertThat(base).contains("spring.flyway.validate-on-migrate=true");
    }
}
