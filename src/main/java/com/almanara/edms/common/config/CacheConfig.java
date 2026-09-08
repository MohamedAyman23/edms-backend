package com.almanara.edms.common.config;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import tools.jackson.databind.jsontype.PolymorphicTypeValidator;

@Configuration
@EnableCaching
public class CacheConfig {

        // ============================================================
        // CACHE NAMES
        // ============================================================

        // -------------------- Reports --------------------

        public static final String DASHBOARD_SUMMARY = "dashboardSummary";
        public static final String DOCUMENT_REPORT = "documentReport";
        public static final String SHIPMENT_REPORT = "shipmentReport";

        // -------------------- Master Data --------------------

        public static final String COUNTRIES_CACHE = "countries";
        public static final String CURRENCIES_CACHE = "currencies";
        public static final String INCOTERMS_CACHE = "incoterms";
        public static final String PAYMENT_TERMS_CACHE = "paymentTerms";
        public static final String SHIPPING_TERMS_CACHE = "shippingTerms";
        public static final String CONTAINER_TYPES_CACHE = "containerTypes";
        public static final String PORTS_CACHE = "ports";
        public static final String PACKING_TYPES_CACHE = "packingTypes";
        public static final String UNITS_CACHE = "units";
        public static final String BANKS_CACHE = "banks";
        public static final String CUSTOMERS_CACHE = "customers";
        public static final String PRODUCTS_CACHE = "products";
        public static final String SUPPLIERS_CACHE = "suppliers";
        public static final String SHIPPING_LINES_CACHE = "shippingLines";
        public static final String CERTIFICATE_TYPES_CACHE = "certificateTypes";
        public static final String SHIPPING_MARKS_CACHE = "shippingMarks";

        // -------------------- Document Configuration --------------------

        public static final String DOCUMENT_TYPES_CACHE = "documentTypes";
        public static final String DOCUMENT_TEMPLATES_CACHE = "documentTemplates";
        public static final String NUMBERING_CONFIG_CACHE = "numberingConfig";

        // -------------------- Generated Documents --------------------

        public static final String DOCUMENT_LIST_CACHE = "documentList";
        public static final String DOCUMENT_CACHE = "document";

        // -------------------- Shipments --------------------

        public static final String SHIPMENT_LIST_CACHE = "shipmentList";
        public static final String SHIPMENT_CACHE = "shipment";

        // -------------------- Settings --------------------

        public static final String SETTINGS_CACHE = "systemSettings";

        // -------------------- Standard Clauses --------------------

        public static final String STANDARD_CLAUSES_CACHE = "standardClauses";

        // ============================================================
        // REDIS CONFIGURATION
        // ============================================================

        private static final String REDIS_KEY_PREFIX = "edms:";
        private static final Duration DEFAULT_TTL = Duration.ofHours(1);

        // ============================================================
        // SECURE POLYMORPHIC TYPE VALIDATOR
        // ============================================================

        @Bean
        public PolymorphicTypeValidator redisPolymorphicTypeValidator() {
                return BasicPolymorphicTypeValidator.builder()
                                .allowIfSubType("com.almanara.edms.")
                                .allowIfSubType("java.util.")
                                .allowIfSubType("java.util.concurrent.")
                                .allowIfSubType("org.springframework.data.domain.")
                                .allowIfSubType("java.math.")
                                .allowIfSubTypeIsArray()
                                .build();
        }

        // ============================================================
        // JACKSON 3 REDIS SERIALIZER
        // ============================================================
        // Builds its OWN internal ObjectMapper — does NOT reuse the
        // JsonMapperBuilderCustomizer from JacksonConfig. REST and
        // Redis are two separate Jackson 3 pipelines; each is
        // configured explicitly.
        //
        // NOTE: DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS already
        // defaults to false in Jackson 3 (ISO-8601 strings out of the
        // box). The explicit .disable() below is kept for clarity and
        // as a guard against any future default-flipping config.

        @Bean
        public GenericJacksonJsonRedisSerializer redisJsonSerializer(
                        PolymorphicTypeValidator typeValidator) {
                return GenericJacksonJsonRedisSerializer.builder()
                                .enableDefaultTyping(typeValidator)
                                .customize(mapperBuilder -> mapperBuilder
                                                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS))
                                .build();
        }

        // ============================================================
        // DEFAULT REDIS CACHE CONFIGURATION
        // ============================================================

        @Bean
        public RedisCacheConfiguration redisCacheConfiguration(
                        GenericJacksonJsonRedisSerializer serializer) {
                return RedisCacheConfiguration.defaultCacheConfig()
                                .entryTtl(DEFAULT_TTL)
                                .serializeKeysWith(
                                                RedisSerializationContext.SerializationPair
                                                                .fromSerializer(new StringRedisSerializer()))
                                .serializeValuesWith(
                                                RedisSerializationContext.SerializationPair
                                                                .fromSerializer(serializer))
                                .disableCachingNullValues()
                                .prefixCacheNameWith(REDIS_KEY_PREFIX);
        }

        // ============================================================
        // CACHE MANAGER
        // ============================================================

        @Bean
        public RedisCacheManager cacheManager(
                        RedisConnectionFactory connectionFactory,
                        RedisCacheConfiguration redisCacheConfiguration) {

                Map<String, RedisCacheConfiguration> cacheConfigurations = new HashMap<>();

                // ========================================================
                // REPORTS
                // ========================================================

                cacheConfigurations.put(DASHBOARD_SUMMARY,
                                redisCacheConfiguration.entryTtl(Duration.ofMinutes(2)));
                cacheConfigurations.put(DOCUMENT_REPORT,
                                redisCacheConfiguration.entryTtl(Duration.ofMinutes(5)));
                cacheConfigurations.put(SHIPMENT_REPORT,
                                redisCacheConfiguration.entryTtl(Duration.ofMinutes(5)));

                // ========================================================
                // MASTER DATA
                // ========================================================

                cacheConfigurations.put(COUNTRIES_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(2)));
                cacheConfigurations.put(CURRENCIES_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(2)));
                cacheConfigurations.put(INCOTERMS_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(2)));
                cacheConfigurations.put(PAYMENT_TERMS_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(2)));
                cacheConfigurations.put(SHIPPING_TERMS_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(2)));
                cacheConfigurations.put(CONTAINER_TYPES_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(2)));
                cacheConfigurations.put(UNITS_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(2)));
                cacheConfigurations.put(PORTS_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(1)));
                cacheConfigurations.put(PACKING_TYPES_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(1)));
                cacheConfigurations.put(BANKS_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(1)));
                cacheConfigurations.put(CUSTOMERS_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(1)));
                cacheConfigurations.put(PRODUCTS_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(1)));
                cacheConfigurations.put(SUPPLIERS_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(1)));
                cacheConfigurations.put(SHIPPING_LINES_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(2)));
                cacheConfigurations.put(CERTIFICATE_TYPES_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(2)));
                cacheConfigurations.put(SHIPPING_MARKS_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(1)));
                cacheConfigurations.put(STANDARD_CLAUSES_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(2)));

                // ========================================================
                // DOCUMENT CONFIGURATION
                // ========================================================

                cacheConfigurations.put(DOCUMENT_TYPES_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(1)));
                cacheConfigurations.put(DOCUMENT_TEMPLATES_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(1)));
                cacheConfigurations.put(NUMBERING_CONFIG_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(1)));

                // ========================================================
                // GENERATED DOCUMENTS
                // ========================================================

                cacheConfigurations.put(DOCUMENT_LIST_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofMinutes(2)));
                cacheConfigurations.put(DOCUMENT_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofMinutes(2)));

                // ========================================================
                // SHIPMENTS
                // ========================================================

                cacheConfigurations.put(SHIPMENT_LIST_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofMinutes(5)));
                cacheConfigurations.put(SHIPMENT_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofMinutes(2)));

                // ========================================================
                // SETTINGS
                // ========================================================

                cacheConfigurations.put(SETTINGS_CACHE,
                                redisCacheConfiguration.entryTtl(Duration.ofHours(1)));

                // ========================================================
                // BUILD CACHE MANAGER
                // ========================================================

                return RedisCacheManager.builder(connectionFactory)
                                .cacheDefaults(redisCacheConfiguration)
                                .withInitialCacheConfigurations(cacheConfigurations)
                                .transactionAware()
                                .build();
        }

        // ============================================================
        // REDIS TEMPLATE
        // ============================================================

        @Bean
        public RedisTemplate<String, Object> redisTemplate(
                        RedisConnectionFactory connectionFactory,
                        GenericJacksonJsonRedisSerializer serializer) {

                RedisTemplate<String, Object> template = new RedisTemplate<>();
                template.setConnectionFactory(connectionFactory);

                template.setKeySerializer(new StringRedisSerializer());
                template.setHashKeySerializer(new StringRedisSerializer());

                template.setValueSerializer(serializer);
                template.setHashValueSerializer(serializer);

                template.afterPropertiesSet();
                return template;
        }
}