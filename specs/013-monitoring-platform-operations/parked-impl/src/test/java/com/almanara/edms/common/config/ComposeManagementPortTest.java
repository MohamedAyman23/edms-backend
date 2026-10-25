package com.almanara.edms.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

/**
 * The anonymous management port 8081 is never published by any Compose file, and the container healthcheck is the
 * liveness group on that port (from inside the container). Network isolation itself depends on the deployment and is
 * not shown by this test.
 */
class ComposeManagementPortTest {

    private static final String LIVENESS = "http://localhost:8081/actuator/health/liveness";

    @SuppressWarnings("unchecked")
    private static Map<String, Object> services(String file) throws IOException {
        try (Reader in = Files.newBufferedReader(Path.of(file))) {
            Map<String, Object> compose = new Yaml().load(in);
            return (Map<String, Object>) compose.get("services");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> app(String file) throws IOException {
        return (Map<String, Object>) services(file).get("app");
    }

    @ParameterizedTest
    @ValueSource(strings = { "docker-compose.yml", "docker-compose.dev.yml", "docker-compose.prod.yml" })
    void noServicePublishesOrExposesTheManagementPort(String file) throws IOException {
        services(file).forEach((name, service) -> {
            Map<?, ?> definition = (Map<?, ?>) service;
            for (String key : new String[] { "ports", "expose" }) {
                Object entries = definition.get(key);
                if (entries != null) {
                    assertThat((List<?>) entries).as(file + " " + name + "." + key)
                            .noneMatch(entry -> String.valueOf(entry).contains("8081"));
                }
            }
        });
    }

    @ParameterizedTest
    @ValueSource(strings = { "docker-compose.yml", "docker-compose.prod.yml" })
    void theContainerHealthcheckIsLivenessOnTheManagementPort(String file) throws IOException {
        Map<?, ?> healthcheck = (Map<?, ?>) app(file).get("healthcheck");

        assertThat(healthcheck.get("test")).as(file).isEqualTo(List.of("CMD", "curl", "-f", LIVENESS));
    }

    @Test
    void theDevOverlayKeepsTheBaseHealthcheck() throws IOException {
        assertThat(app("docker-compose.dev.yml")).doesNotContainKey("healthcheck");
    }

    @Test
    void theBaseFileBindsTheManagementPortForTheInternalNetworkOnly() throws IOException {
        Map<?, ?> environment = (Map<?, ?>) app("docker-compose.yml").get("environment");

        assertThat(environment.get("MANAGEMENT_SERVER_ADDRESS")).isEqualTo("0.0.0.0");
        for (String file : new String[] { "docker-compose.dev.yml", "docker-compose.prod.yml" }) {
            Map<?, ?> overlay = (Map<?, ?>) app(file).get("environment");
            for (String key : new String[] { "MANAGEMENT_SERVER_ADDRESS", "MANAGEMENT_SERVER_PORT" }) {
                assertThat(overlay.containsKey(key)).as(file + " " + key).isFalse();
            }
        }
    }
}
