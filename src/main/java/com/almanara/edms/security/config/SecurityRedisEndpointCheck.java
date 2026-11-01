package com.almanara.edms.security.config;

import java.util.Locale;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * S1: in production the security Redis (access-token blacklist, {@code noeviction}) must not be the cache Redis
 * ({@code allkeys-lru}). When {@code app.security.redis.require-dedicated} is set, startup fails if the two configured
 * endpoints have the same host and port, or if the cache endpoint is given in a form that cannot be compared (url,
 * sentinel, cluster): fail closed. Only configured names are compared; the database index is ignored (another database
 * on the same instance shares its memory policy). Messages never contain a password or url value.
 */
@Component
public class SecurityRedisEndpointCheck {

    private static final String PREFIX = "SECURITY_REDIS_NOT_DEDICATED: ";
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "::1");

    public SecurityRedisEndpointCheck(SecurityRedisProperties security,
            @Value("${spring.data.redis.host:localhost}") String cacheHost,
            @Value("${spring.data.redis.port:6379}") int cachePort,
            @Value("${spring.data.redis.url:}") String cacheUrl,
            @Value("${spring.data.redis.sentinel.master:}") String sentinelMaster,
            @Value("${spring.data.redis.sentinel.nodes:}") String sentinelNodes,
            @Value("${spring.data.redis.cluster.nodes:}") String clusterNodes) {
        if (!security.isRequireDedicated()) {
            return;
        }
        if (isSet(cacheUrl) || isSet(sentinelMaster) || isSet(sentinelNodes) || isSet(clusterNodes)) {
            throw new IllegalStateException(PREFIX + "the cache Redis is configured by url, sentinel or cluster "
                    + "settings, which cannot be compared with the security Redis endpoint");
        }
        if (!isSet(security.getHost())) {
            throw new IllegalStateException(PREFIX + "app.security.redis.host is not set");
        }
        if (normalise(security.getHost()).equals(normalise(cacheHost)) && security.getPort() == cachePort) {
            throw new IllegalStateException(PREFIX + "app.security.redis host and port equal the cache Redis "
                    + "(spring.data.redis); the security Redis must be a separate instance");
        }
    }

    private static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }

    private static String normalise(String host) {
        String name = host.trim().toLowerCase(Locale.ROOT).replace("[", "").replace("]", "");
        return LOOPBACK.contains(name) ? "localhost" : name;
    }
}
