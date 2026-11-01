package com.almanara.edms.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.security.config.SecurityRedis;
import com.almanara.edms.security.config.SecurityRedisProperties;
import com.almanara.edms.security.service.TokenBlacklistService;
import com.almanara.edms.support.LoopbackContainers;

/**
 * S1 on real Redis servers (disposable containers, loopback only): the blacklist is written to the security instance
 * and never to the cache instance; a full noeviction security instance keeps every blacklisted token and, at its
 * limit, refuses further blacklist writes (logout then fails closed) instead of evicting; an unreachable instance
 * makes the blacklist check throw, which
 * authentication answers with 503; the startup check names an evicting policy.
 */
@Testcontainers(disabledWithoutDocker = true)
@ExtendWith(OutputCaptureExtension.class)
class SecurityRedisIsolationTest {

    @Container
    static final GenericContainer<?> CACHE = LoopbackContainers.bind(new GenericContainer<>("redis:7-alpine"))
            .withExposedPorts(6379)
            .withCommand("redis-server", "--maxmemory", "4mb", "--maxmemory-policy", "allkeys-lru");

    @Container
    static final GenericContainer<?> SECURITY = LoopbackContainers.bind(new GenericContainer<>("redis:7-alpine"))
            .withExposedPorts(6379)
            .withCommand("redis-server", "--maxmemory", "4mb", "--maxmemory-policy", "noeviction");

    private static LettuceConnectionFactory cacheFactory;
    private static StringRedisTemplate cache;

    @BeforeAll
    static void connectToTheCache() {
        cacheFactory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration("127.0.0.1", CACHE.getMappedPort(6379)));
        cacheFactory.afterPropertiesSet();
        cacheFactory.start();
        cache = new StringRedisTemplate(cacheFactory);
    }

    @AfterAll
    static void close() {
        cacheFactory.destroy();
    }

    private static SecurityRedis securityRedis(int port) {
        SecurityRedisProperties properties = new SecurityRedisProperties();
        properties.setHost("127.0.0.1");
        properties.setPort(port);
        properties.setTimeout(Duration.ofMillis(1000));
        return new SecurityRedis(properties);
    }

    @Test
    void theBlacklistIsWrittenToTheSecurityRedisOnly() {
        SecurityRedis security = securityRedis(SECURITY.getMappedPort(6379));
        try {
            TokenBlacklistService blacklist = new TokenBlacklistService(security);
            String jti = UUID.randomUUID().toString();

            blacklist.blacklistJti(jti, 600);

            assertThat(blacklist.isBlacklisted(jti)).isTrue();
            assertThat(security.template().hasKey("jwt:blacklist:" + jti)).isTrue();
            assertThat(cache.hasKey("jwt:blacklist:" + jti)).as("never in the cache instance").isFalse();
            assertThat(security.template().getExpire("jwt:blacklist:" + jti)).isBetween(1L, 600L);
        } finally {
            security.destroy();
        }
    }

    @Test
    void aFullSecurityRedisKeepsBlacklistedTokensAndRefusesNewWrites() {
        SecurityRedis security = securityRedis(SECURITY.getMappedPort(6379));
        try {
            TokenBlacklistService blacklist = new TokenBlacklistService(security);
            List<String> blacklisted = new ArrayList<>();
            String first = UUID.randomUUID().toString();
            blacklist.blacklistJti(first, 600);
            blacklisted.add(first);

            // fill the instance with other data until it refuses a write
            String filler = "x".repeat(1_000);
            boolean refused = false;
            for (int i = 0; i < 20_000 && !refused; i++) {
                try {
                    security.template().opsForValue().set("filler:" + i, filler);
                } catch (DataAccessException e) {
                    refused = true;
                }
            }
            assertThat(refused).as("noeviction refuses writes when full").isTrue();

            // logouts at the limit: each either succeeds or fails closed, until they are refused
            DataAccessException logoutRefused = null;
            for (int i = 0; i < 20_000 && logoutRefused == null; i++) {
                String jti = UUID.randomUUID().toString();
                try {
                    blacklist.blacklistJti(jti, 600);
                    blacklisted.add(jti);
                } catch (DataAccessException e) {
                    logoutRefused = e;
                }
            }
            assertThat(logoutRefused).as("a logout on a full instance fails closed").isNotNull();
            assertThat(blacklisted).as("nothing was evicted").allSatisfy(jti ->
                    assertThat(blacklist.isBlacklisted(jti)).as(jti).isTrue());
        } finally {
            security.template().execute((org.springframework.data.redis.core.RedisCallback<Void>) connection -> {
                connection.serverCommands().flushAll();
                return null;
            });
            security.destroy();
        }
    }

    @Test
    void anUnreachableSecurityRedisMakesTheCheckThrowInsteadOfAnsweringNotBlacklisted() {
        SecurityRedis security = securityRedis(1);
        try {
            TokenBlacklistService blacklist = new TokenBlacklistService(security);
            long started = System.nanoTime();
            assertThatThrownBy(() -> blacklist.isBlacklisted(UUID.randomUUID().toString()))
                    .isInstanceOf(DataAccessException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).as("bounded by the timeout")
                    .isLessThan(Duration.ofSeconds(5));
        } finally {
            security.destroy();
        }
    }

    @Test
    void theStartupCheckAcceptsNoevictionAndNamesAnEvictingPolicy(CapturedOutput output) {
        SecurityRedis security = securityRedis(SECURITY.getMappedPort(6379));
        SecurityRedis misconfigured = securityRedis(CACHE.getMappedPort(6379));
        try {
            assertThat(security.evictionPolicy()).isEqualTo("noeviction");
            security.checkEvictionPolicy();
            assertThat(output).doesNotContain("SECURITY_REDIS_EVICTION_POLICY");

            misconfigured.checkEvictionPolicy();
            assertThat(output).contains("SECURITY_REDIS_EVICTION_POLICY policy=allkeys-lru");
        } finally {
            security.destroy();
            misconfigured.destroy();
        }
    }
}
