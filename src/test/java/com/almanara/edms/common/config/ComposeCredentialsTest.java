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
 * The dev compose overlay (base + dev, the shared environment) requires every datastore credential with no fallback,
 * starts Redis with a password from a mounted config file instead of the command line, and the base file publishes
 * datastore and debug ports on loopback only (BR-010). The base file's own credential defaults and the prod overlay
 * are left for the pending production review, so they are not asserted here.
 */
class ComposeCredentialsTest {

    private static final String REDIS_CONF = "/usr/local/etc/redis/redis-auth.conf";

    @SuppressWarnings("unchecked")
    private static Map<String, Object> service(String file, String name) throws IOException {
        try (Reader in = Files.newBufferedReader(Path.of(file))) {
            Map<String, Object> compose = new Yaml().load(in);
            return (Map<String, Object>) ((Map<String, Object>) compose.get("services")).get(name);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> environment(String file, String name) throws IOException {
        return (Map<String, Object>) service(file, name).get("environment");
    }

    private static void assertRequired(Map<String, Object> environment, String key, String variable) {
        assertThat(environment).as(key).containsKey(key);
        assertThat(String.valueOf(environment.get(key))).as(key).startsWith("${" + variable + ":?");
    }

    @Test
    void devAppRequiresEveryDatastoreCredential() throws IOException {
        Map<String, Object> app = environment("docker-compose.dev.yml", "app");
        assertRequired(app, "DB_PASSWORD", "DB_PASSWORD");
        assertRequired(app, "REDIS_PASSWORD", "REDIS_PASSWORD");
        assertRequired(app, "RABBITMQ_USER", "RABBITMQ_USER");
        assertRequired(app, "RABBITMQ_PASSWORD", "RABBITMQ_PASSWORD");
    }

    @Test
    void devServersUseTheSameRequiredVariablesAsTheApp() throws IOException {
        assertRequired(environment("docker-compose.dev.yml", "postgres"), "POSTGRES_PASSWORD", "DB_PASSWORD");
        Map<String, Object> rabbit = environment("docker-compose.dev.yml", "rabbitmq");
        assertRequired(rabbit, "RABBITMQ_DEFAULT_USER", "RABBITMQ_USER");
        assertRequired(rabbit, "RABBITMQ_DEFAULT_PASS", "RABBITMQ_PASSWORD");
        assertRequired(environment("docker-compose.dev.yml", "redis"), "REDIS_PASSWORD", "REDIS_PASSWORD");
    }

    @Test
    @SuppressWarnings("unchecked")
    void devRedisReadsItsPasswordFromAMountedFileAndTheHealthcheckAuthenticates() throws IOException {
        Map<String, Object> redis = service("docker-compose.dev.yml", "redis");

        List<String> command = (List<String>) redis.get("command");
        // redis-server first keeps the image's switch to the unprivileged redis user
        assertThat(command).startsWith("redis-server", REDIS_CONF);
        assertThat(command).noneMatch(arg -> arg.contains("requirepass") || arg.contains("PASSWORD"));

        assertThat((List<Object>) redis.get("volumes")).anySatisfy(volume -> {
            assertThat(volume).isInstanceOf(Map.class);
            Map<String, Object> bind = (Map<String, Object>) volume;
            assertThat(bind).containsEntry("type", "bind").containsEntry("source", "./secrets/redis-auth.conf")
                    .containsEntry("target", REDIS_CONF).containsEntry("read_only", true);
            // a missing file must fail the start, not be replaced by an empty directory
            assertThat((Map<String, Object>) bind.get("bind")).containsEntry("create_host_path", false);
        });

        List<String> test = (List<String>) ((Map<String, Object>) redis.get("healthcheck")).get("test");
        assertThat(test.get(0)).isEqualTo("CMD-SHELL");
        assertThat(test.get(1)).contains("REDISCLI_AUTH=\"$$REDIS_PASSWORD\"").contains("redis-cli ping")
                .contains("grep -q PONG");
    }

    @ParameterizedTest
    @ValueSource(strings = { "docker-compose.yml", "docker-compose.dev.yml" })
    void apiDocsAreNeverEnabledByCompose(String file) throws IOException {
        assertThat(Files.readString(Path.of(file))).doesNotContain("API_DOCS_ENABLED").doesNotContainIgnoringCase(
                "springdoc");
    }

    @Test
    @SuppressWarnings("unchecked")
    void datastoreAndDebugPortsArePublishedOnLoopbackOnly() throws IOException {
        for (String name : List.of("postgres", "redis", "rabbitmq")) {
            assertThat((List<String>) service("docker-compose.yml", name).get("ports")).as(name)
                    .isNotEmpty().allMatch(port -> port.startsWith("127.0.0.1:"));
        }
        assertThat((List<String>) service("docker-compose.dev.yml", "app").get("ports"))
                .contains("8080:8080", "127.0.0.1:5005:5005");
        assertThat((List<String>) service("docker-compose.yml", "app").get("ports")).containsExactly("8080:8080");
    }
}
