package com.almanara.edms.security.config;

import java.util.Properties;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.connection.RedisPassword;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import lombok.extern.slf4j.Slf4j;

/**
 * S1: the connection to the security Redis ({@link SecurityRedisProperties}). Deliberately not a
 * {@code RedisConnectionFactory} or {@code StringRedisTemplate} bean: one would replace Spring Boot's auto-configured
 * cache connection and be injected wherever a template is asked for, so the cache and the security state would share
 * an instance again. The connection opens on first use, so startup does not wait for this Redis; an outage surfaces
 * as an exception on the call, which authentication answers with 503 (fail closed).
 */
@Slf4j
@Component
public class SecurityRedis implements DisposableBean {

    static final String MARKER_EVICTION_POLICY = "SECURITY_REDIS_EVICTION_POLICY";
    static final String REQUIRED_POLICY = "noeviction";

    private final LettuceConnectionFactory connectionFactory;
    private final StringRedisTemplate template;

    public SecurityRedis(SecurityRedisProperties properties) {
        RedisStandaloneConfiguration server = new RedisStandaloneConfiguration(properties.getHost(),
                properties.getPort());
        server.setDatabase(properties.getDatabase());
        if (properties.getPassword() != null && !properties.getPassword().isEmpty()) {
            server.setPassword(RedisPassword.of(properties.getPassword()));
        }
        LettuceClientConfiguration client = LettuceClientConfiguration.builder()
                .commandTimeout(properties.getTimeout())
                .clientOptions(ClientOptions.builder()
                        .socketOptions(SocketOptions.builder().connectTimeout(properties.getTimeout()).build())
                        .build())
                .build();
        connectionFactory = new LettuceConnectionFactory(server, client);
        connectionFactory.afterPropertiesSet();
        connectionFactory.start();
        template = new StringRedisTemplate(connectionFactory);
    }

    public StringRedisTemplate template() {
        return template;
    }

    /** The instance's {@code maxmemory-policy}, or null when it cannot be read (CONFIG disabled or renamed). */
    public String evictionPolicy() {
        Properties config = template.execute(
                (RedisCallback<Properties>) connection -> connection.serverCommands().getConfig("maxmemory-policy"));
        return config == null ? null : config.getProperty("maxmemory-policy");
    }

    /**
     * Best effort, never blocks or fails startup: an evicting policy is logged as an error with a stable marker, an
     * unreadable one as a warning. Blacklisted tokens on an evicting instance could become valid again.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void checkEvictionPolicy() {
        String policy;
        try {
            policy = evictionPolicy();
        } catch (RuntimeException e) {
            log.warn("{} policy=UNKNOWN errorType={}: the security Redis could not be asked for its eviction policy",
                    MARKER_EVICTION_POLICY, e.getClass().getSimpleName());
            return;
        }
        if (REQUIRED_POLICY.equals(policy)) {
            log.info("Security Redis eviction policy: {}", policy);
        } else if (policy == null) {
            log.warn("{} policy=UNKNOWN: the security Redis did not report its eviction policy; it must be {}",
                    MARKER_EVICTION_POLICY, REQUIRED_POLICY);
        } else {
            log.error("{} policy={}: the security Redis may evict blacklisted access tokens; run it with "
                    + "maxmemory-policy {}", MARKER_EVICTION_POLICY, policy, REQUIRED_POLICY);
        }
    }

    @Override
    public void destroy() {
        connectionFactory.destroy();
    }
}
