package com.almanara.edms.security.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.TooManyRequestsException;
import com.almanara.edms.security.config.SecurityRedis;
import com.almanara.edms.security.util.TokenHasher;

import lombok.extern.slf4j.Slf4j;

/**
 * Fixed-window attempt counters in Redis for the unauthenticated auth endpoints (login, forgot-password,
 * reset-password). Checked before any password work, so throttled logins never reach BCrypt.
 * <p>
 * Keys hold only SHA-256 hashes of the material exactly as submitted (lookups are case-sensitive, so no
 * normalization). The client IP is {@code getRemoteAddr()} only.
 * <p>
 * Counters live on the dedicated security Redis and fail closed: if it fails, the check throws
 * {@link ThrottleUnavailableException} (503) and forgot-password sends nothing. Resetting counters after a successful
 * login stays best-effort.
 */
@Slf4j
@Service
public class LoginThrottleService {

    static final String PREFIX = "auth:throttle:";
    static final String LOGIN_THROTTLED = "LOGIN_THROTTLED";
    private static final String GENERIC_MESSAGE = "Too many attempts. Try again later.";
    /** IPs never contain a newline, so "ip\nusername" cannot be produced by two different pairs. */
    private static final String SEPARATOR = "\n";

    /** Increments every key; a key's expiry is set only when the window starts. Returns {count, pttl} per key. */
    private static final RedisScript<List> INCREMENT = new DefaultRedisScript<>("""
            local result = {}
            for i, key in ipairs(KEYS) do
              local count = redis.call('INCR', key)
              if count == 1 then
                redis.call('PEXPIRE', key, ARGV[i])
              end
              local ttl = redis.call('PTTL', key)
              if ttl < 0 then
                redis.call('PEXPIRE', key, ARGV[i])
                ttl = tonumber(ARGV[i])
              end
              result[#result + 1] = count
              result[#result + 1] = ttl
            end
            return result
            """, List.class);

    public record Limit(int maxAttempts, Duration window) {}

    public record Limits(Limit loginUsernameIp, Limit loginUsername, Limit loginIp, Limit forgotPasswordEmail,
            Limit resetPasswordIp, Limit registerIp) {}

    private enum Scope { USERNAME_IP, USERNAME, IP }

    private final StringRedisTemplate redis;
    private final AuditLogService auditLogService;
    private final Limits limits;

    @Autowired
    public LoginThrottleService(SecurityRedis securityRedis, AuditLogService auditLogService,
            @Value("${app.auth.throttle.login.username-ip.max-attempts:5}") int usernameIpMax,
            @Value("${app.auth.throttle.login.username-ip.window-seconds:900}") long usernameIpWindow,
            @Value("${app.auth.throttle.login.username.max-attempts:20}") int usernameMax,
            @Value("${app.auth.throttle.login.username.window-seconds:900}") long usernameWindow,
            @Value("${app.auth.throttle.login.ip.max-attempts:100}") int ipMax,
            @Value("${app.auth.throttle.login.ip.window-seconds:900}") long ipWindow,
            @Value("${app.auth.throttle.forgot-password.email.max-attempts:3}") int forgotMax,
            @Value("${app.auth.throttle.forgot-password.email.window-seconds:3600}") long forgotWindow,
            @Value("${app.auth.throttle.reset-password.ip.max-attempts:30}") int resetMax,
            @Value("${app.auth.throttle.reset-password.ip.window-seconds:900}") long resetWindow,
            @Value("${app.auth.throttle.register.ip.max-attempts:10}") int registerMax,
            @Value("${app.auth.throttle.register.ip.window-seconds:3600}") long registerWindow) {
        this(securityRedis.template(), auditLogService, new Limits(
                new Limit(usernameIpMax, Duration.ofSeconds(usernameIpWindow)),
                new Limit(usernameMax, Duration.ofSeconds(usernameWindow)),
                new Limit(ipMax, Duration.ofSeconds(ipWindow)),
                new Limit(forgotMax, Duration.ofSeconds(forgotWindow)),
                new Limit(resetMax, Duration.ofSeconds(resetWindow)),
                new Limit(registerMax, Duration.ofSeconds(registerWindow))));
    }

    public LoginThrottleService(StringRedisTemplate redis, AuditLogService auditLogService, Limits limits) {
        this.redis = redis;
        this.auditLogService = auditLogService;
        this.limits = limits;
    }

    /**
     * Counts a login attempt against the username+IP, username and IP windows.
     *
     * @throws TooManyRequestsException if any window is exhausted (same response whether the account exists)
     */
    public void checkLogin(String username, String ip) {
        String user = Objects.toString(username, "");
        String addr = Objects.toString(ip, "");
        List<Long> result = increment(
                List.of(loginUsernameIpKey(user, addr), loginUsernameKey(user), loginIpKey(addr)),
                List.of(limits.loginUsernameIp(), limits.loginUsername(), limits.loginIp()));
        Scope[] scopes = Scope.values();
        Limit[] scopeLimits = { limits.loginUsernameIp(), limits.loginUsername(), limits.loginIp() };
        long retryAfterMillis = 0;
        for (int i = 0; i < scopes.length; i++) {
            long count = result.get(2 * i);
            long ttl = result.get(2 * i + 1);
            int max = scopeLimits[i].maxAttempts();
            if (count > max) {
                retryAfterMillis = Math.max(retryAfterMillis, ttl);
                if (count == max + 1L) {
                    auditThrottled(scopes[i], user);
                }
            }
        }
        if (retryAfterMillis > 0) {
            throw new TooManyRequestsException(GENERIC_MESSAGE, toSeconds(retryAfterMillis));
        }
    }

    /** After a successful login: forget the username-scoped failures; the IP-wide window keeps counting. */
    public void onLoginSuccess(String username, String ip) {
        String user = Objects.toString(username, "");
        try {
            redis.delete(List.of(loginUsernameIpKey(user, Objects.toString(ip, "")), loginUsernameKey(user)));
        } catch (DataAccessException e) {
            log.warn("Login throttle reset skipped, Redis unavailable: {}", e.getMessage());
        }
    }

    /**
     * @return false once the per-email window is exhausted, or when Redis fails (fail closed): the caller must then
     *         send nothing.
     */
    public boolean tryForgotPassword(String email) {
        Limit limit = limits.forgotPasswordEmail();
        try {
            List<Long> result = increment(
                    List.of(PREFIX + "forgot:email:" + TokenHasher.sha256Hex(Objects.toString(email, ""))),
                    List.of(limit));
            return result.get(0) <= limit.maxAttempts();
        } catch (ThrottleUnavailableException e) {
            return false;
        }
    }

    /** @throws TooManyRequestsException once the per-IP reset window is exhausted */
    public void checkResetPassword(String ip) {
        checkIpWindow("reset:ip:", ip, limits.resetPasswordIp());
    }

    /** @throws TooManyRequestsException once the per-IP register window is exhausted */
    public void checkRegister(String ip) {
        checkIpWindow("register:ip:", ip, limits.registerIp());
    }

    private void checkIpWindow(String keyPrefix, String ip, Limit limit) {
        List<Long> result = increment(
                List.of(PREFIX + keyPrefix + TokenHasher.sha256Hex(Objects.toString(ip, ""))), List.of(limit));
        if (result.get(0) > limit.maxAttempts()) {
            throw new TooManyRequestsException(GENERIC_MESSAGE, toSeconds(result.get(1)));
        }
    }

    static String loginUsernameIpKey(String username, String ip) {
        return PREFIX + "login:uip:" + TokenHasher.sha256Hex(ip + SEPARATOR + username);
    }

    static String loginUsernameKey(String username) {
        return PREFIX + "login:u:" + TokenHasher.sha256Hex(username);
    }

    static String loginIpKey(String ip) {
        return PREFIX + "login:ip:" + TokenHasher.sha256Hex(ip);
    }

    /**
     * @return {count, pttl} per key
     * @throws ThrottleUnavailableException when Redis fails or answers unexpectedly (fail closed)
     */
    @SuppressWarnings("unchecked")
    private List<Long> increment(List<String> keys, List<Limit> keyLimits) {
        Object[] windows = keyLimits.stream().map(l -> String.valueOf(l.window().toMillis())).toArray();
        try {
            List<Object> raw = redis.execute(INCREMENT, keys, windows);
            if (raw == null || raw.size() != keys.size() * 2) {
                log.warn("Auth throttle unavailable, unexpected Redis script result");
                throw new ThrottleUnavailableException(null);
            }
            List<Long> result = new ArrayList<>(raw.size());
            for (Object value : raw) {
                result.add(((Number) value).longValue());
            }
            return result;
        } catch (DataAccessException | ClassCastException e) {
            log.warn("Auth throttle unavailable, Redis failed: {}", e.getMessage());
            throw new ThrottleUnavailableException(e);
        }
    }

    private void auditThrottled(Scope scope, String username) {
        // Same entity id as LOGIN_FAILURE (attempted name, VARCHAR(50)); the IP is already on the audit row.
        String entityId = scope == Scope.IP ? "IP" : username.length() > 50 ? username.substring(0, 50) : username;
        try {
            auditLogService.logSecurityEventInNewTransaction("Authentication", entityId, LOGIN_THROTTLED, null, null,
                    scope.name());
        } catch (RuntimeException e) {
            log.warn("Could not audit {} ({}): {}", LOGIN_THROTTLED, scope, e.getMessage());
        }
    }

    private static long toSeconds(long millis) {
        return Math.max(1, (millis + 999) / 1000);
    }
}
