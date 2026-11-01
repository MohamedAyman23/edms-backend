package com.almanara.edms.security.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * S1: with {@code app.security.redis.require-dedicated} the application refuses to start when the security Redis is the
 * cache Redis (same host and port, loopback names equal, database ignored) or when the cache endpoint cannot be
 * compared; no Redis connection is made. Production sets the flag; the base file does not.
 */
class SecurityRedisEndpointCheckTest {

    @Configuration
    @EnableConfigurationProperties(SecurityRedisProperties.class)
    @Import(SecurityRedisEndpointCheck.class)
    static class CheckConfig {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(CheckConfig.class);

    private static String rootMessage(Throwable failure) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            all.append(t.getMessage()).append('\n');
        }
        return all.toString();
    }

    @Test
    void missingSecurityHostFails() {
        runner.withPropertyValues("app.security.redis.require-dedicated=true", "spring.data.redis.host=cache")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void sameHostAndPortFails() {
        runner.withPropertyValues("app.security.redis.require-dedicated=true", "app.security.redis.host=redis",
                "app.security.redis.port=6379", "spring.data.redis.host=redis", "spring.data.redis.port=6379")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootMessage(context.getStartupFailure())).contains("SECURITY_REDIS_NOT_DEDICATED");
                });
    }

    @Test
    void sameInstanceOtherDatabaseFails() {
        runner.withPropertyValues("app.security.redis.require-dedicated=true", "app.security.redis.host=redis",
                "app.security.redis.port=6379", "app.security.redis.database=3", "spring.data.redis.host=redis",
                "spring.data.redis.port=6379", "spring.data.redis.database=0")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootMessage(context.getStartupFailure())).contains("SECURITY_REDIS_NOT_DEDICATED");
                });
    }

    @Test
    void loopbackNamesCountAsTheSameHost() {
        runner.withPropertyValues("app.security.redis.require-dedicated=true", "app.security.redis.host=localhost",
                "app.security.redis.port=6379", "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=6379")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootMessage(context.getStartupFailure())).contains("SECURITY_REDIS_NOT_DEDICATED");
                });
    }

    @Test
    void aCacheUrlCannotBeComparedAndFailsWithoutLeakingIt() {
        runner.withPropertyValues("app.security.redis.require-dedicated=true", "app.security.redis.host=redis-security",
                "spring.data.redis.url=redis://user:s3cretPW@cache-host:6379/0")
                .run(context -> {
                    assertThat(context).hasFailed();
                    String message = rootMessage(context.getStartupFailure());
                    assertThat(message).contains("SECURITY_REDIS_NOT_DEDICATED")
                            .doesNotContain("s3cretPW").doesNotContain("cache-host");
                });
    }

    @Test
    void clusterNodesCannotBeComparedAndFail() {
        runner.withPropertyValues("app.security.redis.require-dedicated=true", "app.security.redis.host=redis-security",
                "spring.data.redis.cluster.nodes=node1:6379,node2:6379")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootMessage(context.getStartupFailure())).contains("SECURITY_REDIS_NOT_DEDICATED");
                });
    }

    @Test
    void aDistinctHostStarts() {
        runner.withPropertyValues("app.security.redis.require-dedicated=true", "app.security.redis.host=redis-security",
                "app.security.redis.port=6379", "spring.data.redis.host=redis", "spring.data.redis.port=6379")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void theSameHostOnAnotherPortStarts() {
        runner.withPropertyValues("app.security.redis.require-dedicated=true", "app.security.redis.host=redis",
                "app.security.redis.port=6380", "spring.data.redis.host=redis", "spring.data.redis.port=6379")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void withoutTheFlagTheSameEndpointStarts() {
        runner.withPropertyValues("app.security.redis.require-dedicated=false", "app.security.redis.host=redis",
                "app.security.redis.port=6379", "spring.data.redis.host=redis", "spring.data.redis.port=6379")
                .run(context -> assertThat(context).hasNotFailed());
    }

    private static Properties load(String resource) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = SecurityRedisEndpointCheckTest.class.getResourceAsStream(resource)) {
            assertThat(in).as(resource).isNotNull();
            properties.load(in);
        }
        return properties;
    }

    @Test
    void productionRequiresADedicatedSecurityRedisWithoutDefaults() throws IOException {
        Properties prod = load("/application-prod.properties");
        assertThat(prod.getProperty("app.security.redis.require-dedicated")).isEqualTo("true");
        assertThat(prod.getProperty("app.security.redis.host")).isEqualTo("${SECURITY_REDIS_HOST}");
        assertThat(prod.getProperty("app.security.redis.port")).isEqualTo("${SECURITY_REDIS_PORT}");
        assertThat(load("/application.properties").getProperty("app.security.redis.require-dedicated")).isNull();
    }
}
