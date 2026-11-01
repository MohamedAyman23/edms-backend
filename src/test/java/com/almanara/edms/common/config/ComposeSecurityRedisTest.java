package com.almanara.edms.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * S1: the access-token blacklist's Redis is its own compose service with {@code noeviction}, persisted, unpublished,
 * and the app depends on and points to it (base file; the dev overlay keeps the password file). F7: the app container
 * gets a stop grace period that covers the application's shutdown phases instead of Docker's 10 s default.
 */
class ComposeSecurityRedisTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> service(String file, String name) throws IOException {
        try (Reader in = Files.newBufferedReader(Path.of(file))) {
            Map<String, Object> compose = new Yaml().load(in);
            return (Map<String, Object>) ((Map<String, Object>) compose.get("services")).get(name);
        }
    }

    @Test
    void theSecurityRedisNeverEvictsAndIsNotPublished() throws IOException {
        Map<String, Object> redis = service("docker-compose.yml", "redis-security");
        assertThat(redis).as("redis-security service").isNotNull();
        assertThat(String.valueOf(redis.get("command")))
                .contains("--maxmemory-policy noeviction")
                .contains("--appendonly yes");
        assertThat(redis).doesNotContainKey("ports");
        assertThat(String.valueOf(redis.get("volumes"))).contains("redis_security_data:/data");
    }

    @Test
    void theCacheRedisIsNotTheSecurityRedis() throws IOException {
        assertThat(String.valueOf(service("docker-compose.yml", "redis").get("command"))).contains("allkeys-lru");
    }

    @SuppressWarnings("unchecked")
    @Test
    void theAppDependsOnAndPointsToTheSecurityRedis() throws IOException {
        Map<String, Object> app = service("docker-compose.yml", "app");
        assertThat((Map<String, Object>) app.get("depends_on")).containsKey("redis-security");
        Map<String, Object> environment = (Map<String, Object>) app.get("environment");
        assertThat(String.valueOf(environment.get("SECURITY_REDIS_HOST"))).isEqualTo("${SECURITY_REDIS_HOST:-redis-security}");
        assertThat(String.valueOf(environment.get("SECURITY_REDIS_PORT"))).isEqualTo("${SECURITY_REDIS_PORT:-6379}");
    }

    @SuppressWarnings("unchecked")
    @Test
    void theDevSecurityRedisUsesThePasswordFileAndNoeviction() throws IOException {
        Map<String, Object> redis = service("docker-compose.dev.yml", "redis-security");
        List<String> command = (List<String>) redis.get("command");
        assertThat(command.get(0)).isEqualTo("redis-server");
        assertThat(command).contains("/usr/local/etc/redis/redis-auth.conf")
                .containsSubsequence("--maxmemory-policy", "noeviction");
        assertThat(String.valueOf(((Map<String, Object>) redis.get("environment")).get("REDIS_PASSWORD")))
                .startsWith("${REDIS_PASSWORD:?");
    }

    @Test
    void theProdOverlayGivesTheSecurityRedisItsOwnVolume() throws IOException {
        assertThat(String.valueOf(service("docker-compose.prod.yml", "redis-security").get("volumes")))
                .contains("redis_security_data_prod:/data");
    }

    @Test
    void theAppStopGracePeriodCoversTheShutdownPhases() throws IOException {
        // storage-cleanup worker 30 s + 5 s, listener containers 5 s, web drain 30 s, then the pools
        assertThat(service("docker-compose.yml", "app").get("stop_grace_period")).isEqualTo("90s");
    }
}
