package com.almanara.edms.security.config;

import java.time.Duration;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

/**
 * S1: the Redis that holds security state (the access-token blacklist), separate from the cache Redis
 * ({@code spring.data.redis.*}), whose {@code allkeys-lru} policy may evict any key under memory pressure. Deployments
 * run this instance with {@code maxmemory-policy noeviction}; {@link SecurityRedis} checks the policy at startup.
 */
@Component
@Validated
@ConfigurationProperties(prefix = "app.security.redis")
@Getter
@Setter
public class SecurityRedisProperties {

    @NotBlank
    private String host;

    @Min(1)
    @Max(65535)
    private int port = 6379;

    /** Null or empty: no authentication. */
    private String password;

    @Min(0)
    @Max(15)
    private int database = 0;

    /** Connect and command timeout; a slower answer is an outage, which authentication answers with 503. */
    @NotNull
    @DurationMin(millis = 1)
    private Duration timeout = Duration.ofMillis(1000);

    /**
     * Production sets this: startup then refuses a security Redis that is the cache Redis ({@link SecurityRedisEndpointCheck}).
     * The check compares configured host and port names only; it cannot see aliases or proxies that reach the same instance.
     */
    private boolean requireDedicated = false;
}
