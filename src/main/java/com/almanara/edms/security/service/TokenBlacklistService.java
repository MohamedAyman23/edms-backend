package com.almanara.edms.security.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Service for managing invalidated JWT tokens using Redis blacklist.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenBlacklistService {

    private static final String BLACKLIST_PREFIX = "blacklist:";
    private final RedisTemplate<String, String> redisTemplate;

    /**
     * Adds a token to the blacklist with a TTL equal to its remaining validity.
     *
     * @param token      the JWT to blacklist
     * @param ttlSeconds the remaining time‑to‑live in seconds
     */
    public void blacklistToken(String token, long ttlSeconds) {
        if (ttlSeconds <= 0) {
            return;
        }
        String key = BLACKLIST_PREFIX + token;
        redisTemplate.opsForValue().set(key, "true", Duration.ofSeconds(ttlSeconds));
        log.debug("Token blacklisted with TTL {}s", ttlSeconds);
    }

    /**
     * Checks whether a token is currently blacklisted.
     *
     * @param token the JWT
     * @return {@code true} if the token is blacklisted, {@code false} otherwise
     */
    public boolean isBlacklisted(String token) {
        String key = BLACKLIST_PREFIX + token;
        Boolean exists = redisTemplate.hasKey(key);
        return Boolean.TRUE.equals(exists);
    }
}