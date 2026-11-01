package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.TooManyRequestsException;
import com.almanara.edms.security.service.LoginThrottleService.Limit;
import com.almanara.edms.security.service.LoginThrottleService.Limits;
import com.almanara.edms.support.LoopbackContainers;

/**
 * F3: the login / forgot-password / reset-password counters against a real Redis (atomic Lua, shared across
 * instances, fixed windows). Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class LoginThrottleServiceRedisTest {

    @Container
    private static final GenericContainer<?> REDIS = LoopbackContainers.bind(new GenericContainer<>("redis:7-alpine")).withExposedPorts(6379);

    /** The approved F3 defaults. */
    static final Limits APPROVED = new Limits(
            new Limit(5, Duration.ofMinutes(15)),
            new Limit(20, Duration.ofMinutes(15)),
            new Limit(100, Duration.ofMinutes(15)),
            new Limit(3, Duration.ofHours(1)),
            new Limit(30, Duration.ofMinutes(15)),
            new Limit(10, Duration.ofHours(1)));

    private final List<LettuceConnectionFactory> factories = new ArrayList<>();
    private final AuditLogService audit = mock(AuditLogService.class);
    private StringRedisTemplate redis;
    private LoginThrottleService throttle;

    @BeforeEach
    void setUp() {
        redis = newTemplate();
        try (RedisConnection connection = redis.getRequiredConnectionFactory().getConnection()) {
            connection.serverCommands().flushAll();
        }
        throttle = new LoginThrottleService(redis, audit, APPROVED);
    }

    @AfterEach
    void tearDown() {
        factories.forEach(LettuceConnectionFactory::destroy);
    }

    private StringRedisTemplate newTemplate() {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factory.afterPropertiesSet();
        factory.start();
        factories.add(factory);
        return new StringRedisTemplate(factory);
    }

    @Test
    void usernameAndIpPairIsRejectedOnTheSixthAttempt() {
        for (int i = 0; i < 5; i++) {
            throttle.checkLogin("jane", "203.0.113.7");
        }

        assertThatThrownBy(() -> throttle.checkLogin("jane", "203.0.113.7"))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isBetween(1L, 900L));
        // Another IP for the same user is still below every limit.
        assertThatCode(() -> throttle.checkLogin("jane", "203.0.113.8")).doesNotThrowAnyException();
    }

    @Test
    void usernameLimitHoldsAcrossManyIps() {
        for (int i = 0; i < 20; i++) {
            throttle.checkLogin("jane", "10.0.0." + i);
        }

        assertThatThrownBy(() -> throttle.checkLogin("jane", "10.0.1.1")).isInstanceOf(TooManyRequestsException.class);
        assertThatCode(() -> throttle.checkLogin("john", "10.0.1.1")).doesNotThrowAnyException();
    }

    @Test
    void ipLimitHoldsAcrossManyUsernames() {
        for (int i = 0; i < 100; i++) {
            throttle.checkLogin("user" + i, "198.51.100.1");
        }

        assertThatThrownBy(() -> throttle.checkLogin("fresh", "198.51.100.1"))
                .isInstanceOf(TooManyRequestsException.class);
        assertThatCode(() -> throttle.checkLogin("fresh", "198.51.100.2")).doesNotThrowAnyException();
    }

    @Test
    void concurrentAttemptsNeverExceedTheLimit() throws Exception {
        int threads = 50;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            Callable<Boolean> attempt = () -> {
                start.await();
                try {
                    throttle.checkLogin("jane", "203.0.113.7");
                    return true;
                } catch (TooManyRequestsException e) {
                    return false;
                }
            };
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(attempt));
            }
            start.countDown();
            int allowed = 0;
            for (Future<Boolean> result : results) {
                allowed += result.get(30, TimeUnit.SECONDS) ? 1 : 0;
            }

            assertThat(allowed).isEqualTo(5);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void instancesSharingRedisEnforceOneCombinedCount() {
        LoginThrottleService other = new LoginThrottleService(newTemplate(), audit, APPROVED);

        for (int i = 0; i < 5; i++) {
            (i % 2 == 0 ? throttle : other).checkLogin("jane", "203.0.113.7");
        }

        assertThatThrownBy(() -> other.checkLogin("jane", "203.0.113.7")).isInstanceOf(TooManyRequestsException.class);
        assertThatThrownBy(() -> throttle.checkLogin("jane", "203.0.113.7"))
                .isInstanceOf(TooManyRequestsException.class);
    }

    @Test
    void windowExpiresAndRejectedAttemptsDoNotExtendIt() throws Exception {
        Limit oneSecond = new Limit(2, Duration.ofSeconds(1));
        LoginThrottleService shortWindow = new LoginThrottleService(redis, audit,
                new Limits(oneSecond, new Limit(100, Duration.ofSeconds(1)), new Limit(100, Duration.ofSeconds(1)),
                        oneSecond, oneSecond, oneSecond));
        String key = LoginThrottleService.loginUsernameIpKey("jane", "203.0.113.7");

        shortWindow.checkLogin("jane", "203.0.113.7");
        shortWindow.checkLogin("jane", "203.0.113.7");
        assertThatThrownBy(() -> shortWindow.checkLogin("jane", "203.0.113.7"))
                .isInstanceOf(TooManyRequestsException.class);
        long ttlAfterFirstRejection = redis.getExpire(key, TimeUnit.MILLISECONDS);
        Thread.sleep(300);
        assertThatThrownBy(() -> shortWindow.checkLogin("jane", "203.0.113.7"))
                .isInstanceOf(TooManyRequestsException.class);

        assertThat(ttlAfterFirstRejection).isBetween(1L, 1000L);
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isLessThan(ttlAfterFirstRejection);

        Thread.sleep(1200);
        assertThat(redis.hasKey(key)).isFalse();
        assertThatCode(() -> shortWindow.checkLogin("jane", "203.0.113.7")).doesNotThrowAnyException();
        assertThat(redis.opsForValue().get(key)).isEqualTo("1");
        // One audit row per crossing: first window, and again in the new window.
        shortWindow.checkLogin("jane", "203.0.113.7");
        assertThatThrownBy(() -> shortWindow.checkLogin("jane", "203.0.113.7"))
                .isInstanceOf(TooManyRequestsException.class);
        verify(audit, times(2)).logSecurityEventInNewTransaction("Authentication", "jane", "LOGIN_THROTTLED", null,
                null, "USERNAME_IP");
    }

    @Test
    void successClearsUsernameCountersButKeepsTheIpCounter() {
        for (int i = 0; i < 4; i++) {
            throttle.checkLogin("jane", "203.0.113.7");
        }

        throttle.onLoginSuccess("jane", "203.0.113.7");

        assertThat(redis.hasKey(LoginThrottleService.loginUsernameIpKey("jane", "203.0.113.7"))).isFalse();
        assertThat(redis.hasKey(LoginThrottleService.loginUsernameKey("jane"))).isFalse();
        assertThat(redis.opsForValue().get(LoginThrottleService.loginIpKey("203.0.113.7"))).isEqualTo("4");
        for (int i = 0; i < 5; i++) {
            throttle.checkLogin("jane", "203.0.113.7");
        }
        assertThatThrownBy(() -> throttle.checkLogin("jane", "203.0.113.7"))
                .isInstanceOf(TooManyRequestsException.class);
    }

    @Test
    void keysAreNamespacedHashesOfTheMaterialExactlyAsSubmitted() {
        throttle.checkLogin("Jane.Doe", "203.0.113.7");
        throttle.checkLogin("jane.doe", "203.0.113.7");
        throttle.tryForgotPassword("Jane@Example.com");
        throttle.checkResetPassword("198.51.100.9");

        Set<String> keys = redis.keys("*");
        // uip + u for each case variant (case-sensitive lookups => distinct counters), one shared ip, forgot, reset
        assertThat(keys).hasSize(7);
        assertThat(keys).allSatisfy(key -> {
            assertThat(key).matches("auth:throttle:(login:(uip|u|ip)|forgot:email|reset:ip):[0-9a-f]{64}");
            assertThat(key).doesNotContainIgnoringCase("jane").doesNotContain("203.0.113.7")
                    .doesNotContain("198.51.100.9").doesNotContainIgnoringCase("example");
        });
        assertThat(redis.opsForValue().get(LoginThrottleService.loginIpKey("203.0.113.7"))).isEqualTo("2");
    }

    @Test
    void throttlingIsAuditedOncePerCrossingNotPerRejectedRequest() {
        for (int i = 0; i < 15; i++) {
            try {
                throttle.checkLogin("jane", "203.0.113.7");
            } catch (TooManyRequestsException expected) {
                // attempts 6..15
            }
        }

        verify(audit, times(1)).logSecurityEventInNewTransaction(anyString(), anyString(), anyString(), any(), any(),
                any());
        verify(audit).logSecurityEventInNewTransaction("Authentication", "jane", "LOGIN_THROTTLED", null, null,
                "USERNAME_IP");
    }

    @Test
    void auditFailureDoesNotChangeTheRejection() {
        doThrow(new IllegalStateException("audit down")).when(audit)
                .logSecurityEventInNewTransaction(anyString(), anyString(), anyString(), any(), any(), any());
        for (int i = 0; i < 5; i++) {
            throttle.checkLogin("jane", "203.0.113.7");
        }

        assertThatThrownBy(() -> throttle.checkLogin("jane", "203.0.113.7"))
                .isInstanceOf(TooManyRequestsException.class);
    }

    @Test
    void forgotPasswordAllowsThreeRequestsPerSubmittedEmailPerWindow() {
        assertThat(throttle.tryForgotPassword("jane@example.com")).isTrue();
        assertThat(throttle.tryForgotPassword("jane@example.com")).isTrue();
        assertThat(throttle.tryForgotPassword("jane@example.com")).isTrue();

        assertThat(throttle.tryForgotPassword("jane@example.com")).isFalse();
        assertThat(throttle.tryForgotPassword("jane@example.com")).isFalse();
        assertThat(throttle.tryForgotPassword("john@example.com")).isTrue();
        verifyNoInteractions(audit);
    }

    @Test
    void resetPasswordAllowsThirtyRequestsPerIpPerWindow() {
        for (int i = 0; i < 30; i++) {
            throttle.checkResetPassword("198.51.100.9");
        }

        assertThatThrownBy(() -> throttle.checkResetPassword("198.51.100.9"))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isBetween(1L, 900L));
        assertThatCode(() -> throttle.checkResetPassword("198.51.100.10")).doesNotThrowAnyException();
    }
}
