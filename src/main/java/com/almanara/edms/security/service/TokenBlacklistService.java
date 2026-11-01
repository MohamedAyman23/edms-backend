package com.almanara.edms.security.service;

import com.almanara.edms.security.config.SecurityRedis;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Blacklists access tokens by jti (small, fixed-size keys) until they would have expired anyway. S1: the keys live in
 * the security Redis, never in the evictable cache instance, so a logged-out token cannot become valid again when the
 * cache fills up.
 */
@Service
@RequiredArgsConstructor
public class TokenBlacklistService {

    private static final String PREFIX = "jwt:blacklist:";

    private final SecurityRedis securityRedis;

    public void blacklistJti(String jti, long ttlSeconds) {
        if (jti != null && ttlSeconds > 0) {
            securityRedis.template().opsForValue().set(PREFIX + jti, "1", Duration.ofSeconds(ttlSeconds));
        }
    }

    public boolean isBlacklisted(String jti) {
        return jti != null && Boolean.TRUE.equals(securityRedis.template().hasKey(PREFIX + jti));
    }
}
