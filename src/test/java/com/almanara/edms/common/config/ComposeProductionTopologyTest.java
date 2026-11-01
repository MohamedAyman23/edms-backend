package com.almanara.edms.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * OD-B2 / OI-10 / OI-11: the standalone production stack ({@code docker-compose.prod.yml}). Only the TLS proxy is
 * published, every credential is required (no shadowing default, no {@code env_file}), and both Redis servers require
 * a password. Read-only parse; no {@code .env} file is read.
 */
class ComposeProductionTopologyTest {

    private static final String FILE = "docker-compose.prod.yml";
    private static final Pattern VARIABLE = Pattern.compile("\\$\\{([A-Z0-9_]+)(:?[-?])?[^}]*}");
    /** Variables that may be empty or defaulted: optional first-start bootstrap and non-secret tunables. */
    private static final Set<String> OPTIONAL = Set.of("FILE_MAX_SIZE", "GIT_COMMIT", "BOOTSTRAP_ADMIN_USERNAME",
            "BOOTSTRAP_ADMIN_EMAIL", "BOOTSTRAP_ADMIN_PASSWORD");

    private static Map<String, Object> services;

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void load() throws IOException {
        try (Reader in = Files.newBufferedReader(Path.of(FILE))) {
            Map<String, Object> compose = new Yaml().load(in);
            services = (Map<String, Object>) compose.get("services");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> service(String name) {
        return (Map<String, Object>) services.get(name);
    }

    @Test
    void onlyTheProxyIsPublished() {
        services.forEach((name, definition) -> {
            if (!name.equals("proxy")) {
                assertThat(((Map<?, ?>) definition).containsKey("ports")).as(name + " ports").isFalse();
            }
        });
        assertThat(((List<?>) service("proxy").get("ports")).stream().map(String::valueOf).toList())
                .containsExactlyInAnyOrder("80:80", "443:443");
        assertThat(((List<?>) service("app").get("expose")).stream().map(String::valueOf).toList())
                .containsExactly("8080");
    }

    @Test
    void noServiceReadsAnEnvFile() {
        services.forEach((name, definition) ->
                assertThat(((Map<?, ?>) definition).containsKey("env_file")).as(name + " env_file").isFalse());
    }

    @Test
    void everyVariableIsRequiredUnlessOptional() throws IOException {
        Matcher m = VARIABLE.matcher(Files.readString(Path.of(FILE)));
        int seen = 0;
        while (m.find()) {
            String name = m.group(1);
            String operator = m.group(2);
            if (OPTIONAL.contains(name)) {
                continue;
            }
            seen++;
            // ${VAR:?msg} declares it required; a bare ${VAR} reuses one already required elsewhere in the file
            assertThat(operator).as(name).isIn(":?", null);
            if (operator == null) {
                assertThat(Files.readString(Path.of(FILE))).as(name + " required somewhere")
                        .contains("${" + name + ":?");
            }
        }
        assertThat(seen).isGreaterThan(20);
    }

    @Test
    void bothRedisServersUseThePasswordFile() {
        for (String name : List.of("redis", "redis-security")) {
            assertThat(String.valueOf(service(name).get("command"))).as(name)
                    .contains("/usr/local/etc/redis/redis-auth.conf");
            assertThat(String.valueOf(service(name).get("healthcheck"))).as(name).contains("REDISCLI_AUTH");
        }
        assertThat(String.valueOf(service("redis-security").get("command"))).contains("noeviction");
        assertThat(String.valueOf(service("redis-security").get("volumes")))
                .contains("redis_security_data_prod:/data");
    }

    @Test
    void theAppRunsTheProdProfileWithAGracefulStop() {
        Map<?, ?> environment = (Map<?, ?>) service("app").get("environment");
        assertThat(environment.get("SPRING_PROFILES_ACTIVE")).isEqualTo("prod");
        assertThat(environment.containsKey("REGISTRATION_ENABLED")).isFalse();
        assertThat(service("app").get("stop_grace_period")).isEqualTo("90s");
    }
}
