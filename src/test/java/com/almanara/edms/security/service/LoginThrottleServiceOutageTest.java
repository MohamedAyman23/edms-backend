package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.TooManyRequestsException;
import com.almanara.edms.security.service.LoginThrottleService.Limit;
import com.almanara.edms.security.service.LoginThrottleService.Limits;

/** The throttle fails closed: with Redis down or answering oddly, login/reset/register are refused with 503. */
@ExtendWith(OutputCaptureExtension.class)
class LoginThrottleServiceOutageTest {

    private static final Limits LIMITS = new Limits(
            new Limit(5, Duration.ofMinutes(15)),
            new Limit(20, Duration.ofMinutes(15)),
            new Limit(100, Duration.ofMinutes(15)),
            new Limit(3, Duration.ofHours(1)),
            new Limit(30, Duration.ofMinutes(15)),
            new Limit(10, Duration.ofHours(1)));

    private final StringRedisTemplate downRedis = mock(StringRedisTemplate.class, invocation -> {
        throw new RedisConnectionFailureException("Unable to connect to Redis");
    });
    private final AuditLogService audit = mock(AuditLogService.class);
    private final LoginThrottleService throttle = new LoginThrottleService(downRedis, audit, LIMITS);

    @Test
    void everyCheckIsRefusedWithServiceUnavailableAndWarnsWhenRedisIsDown(CapturedOutput output) {
        assertUnavailable(() -> throttle.checkLogin("jane", "203.0.113.7"));
        assertUnavailable(() -> throttle.checkResetPassword("203.0.113.7"));
        assertUnavailable(() -> throttle.checkRegister("203.0.113.7"));

        assertThat(output).contains("WARN").contains("Auth throttle unavailable, Redis failed");
        verifyNoInteractions(audit);
    }

    @Test
    void forgotPasswordSendsNothingWhenRedisIsDown() {
        assertThat(throttle.tryForgotPassword("jane@example.com")).isFalse();
    }

    @Test
    void resettingTheCountersAfterALoginStaysBestEffort(CapturedOutput output) {
        assertThatCode(() -> throttle.onLoginSuccess("jane", "203.0.113.7")).doesNotThrowAnyException();

        assertThat(output).contains("WARN").contains("Login throttle reset skipped, Redis unavailable");
    }

    @Test
    void anUnexpectedScriptResultIsRefusedToo() {
        StringRedisTemplate odd = mock(StringRedisTemplate.class,
                invocation -> "execute".equals(invocation.getMethod().getName()) ? List.of(1L) : null);
        LoginThrottleService oddThrottle = new LoginThrottleService(odd, audit, LIMITS);

        assertUnavailable(() -> oddThrottle.checkLogin("jane", "203.0.113.7"));
        assertUnavailable(() -> oddThrottle.checkRegister("203.0.113.7"));
        assertThat(oddThrottle.tryForgotPassword("jane@example.com")).isFalse();
    }

    @Test
    void registerIsLimitedPerIp() {
        // {count, pttl}: the 11th attempt in the window, against a limit of 10
        StringRedisTemplate redis = mock(StringRedisTemplate.class,
                invocation -> "execute".equals(invocation.getMethod().getName()) ? List.of(11L, 120_000L) : null);
        LoginThrottleService limited = new LoginThrottleService(redis, audit, LIMITS);

        assertThatThrownBy(() -> limited.checkRegister("203.0.113.7"))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(120L));
    }

    @Test
    void registerWithinTheLimitPasses() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class,
                invocation -> "execute".equals(invocation.getMethod().getName()) ? List.of(10L, 120_000L) : null);

        assertThatCode(() -> new LoginThrottleService(redis, audit, LIMITS).checkRegister("203.0.113.7"))
                .doesNotThrowAnyException();
    }

    private static void assertUnavailable(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}
