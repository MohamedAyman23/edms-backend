package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.security.service.LoginThrottleService.Limit;
import com.almanara.edms.security.service.LoginThrottleService.Limits;

/** F3: with Redis down the throttle fails open (WARN, no local counting), so logins and resets keep working. */
@ExtendWith(OutputCaptureExtension.class)
class LoginThrottleServiceOutageTest {

    private final StringRedisTemplate downRedis = mock(StringRedisTemplate.class, invocation -> {
        throw new RedisConnectionFailureException("Unable to connect to Redis");
    });
    private final AuditLogService audit = mock(AuditLogService.class);
    private final LoginThrottleService throttle = new LoginThrottleService(downRedis, audit, new Limits(
            new Limit(5, Duration.ofMinutes(15)),
            new Limit(20, Duration.ofMinutes(15)),
            new Limit(100, Duration.ofMinutes(15)),
            new Limit(3, Duration.ofHours(1)),
            new Limit(30, Duration.ofMinutes(15))));

    @Test
    void everyCheckIsAllowedAndWarnsWhenRedisIsDown(CapturedOutput output) {
        // Far beyond every limit: an in-memory fallback would start rejecting.
        for (int i = 0; i < 30; i++) {
            assertThatCode(() -> throttle.checkLogin("jane", "203.0.113.7")).doesNotThrowAnyException();
            assertThatCode(() -> throttle.checkResetPassword("203.0.113.7")).doesNotThrowAnyException();
            assertThat(throttle.tryForgotPassword("jane@example.com")).isTrue();
        }
        assertThatCode(() -> throttle.onLoginSuccess("jane", "203.0.113.7")).doesNotThrowAnyException();

        assertThat(output).contains("WARN").contains("Auth throttle skipped, Redis unavailable")
                .contains("Login throttle reset skipped, Redis unavailable");
        verifyNoInteractions(audit);
    }
}
