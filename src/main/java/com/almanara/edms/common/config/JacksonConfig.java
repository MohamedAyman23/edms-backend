package com.almanara.edms.common.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import tools.jackson.databind.cfg.DateTimeFeature;

@Configuration
public class JacksonConfig {

    // ============================================================
    // REST-FACING JsonMapper CUSTOMIZATION (Jackson 3)
    // ============================================================
    // Boot 4 auto-configures a JsonMapper bean for Spring MVC.
    // This customizer tunes that bean instead of creating a
    // separate, disconnected Jackson 2 ObjectMapper.
    //
    // NOTE: as of Jackson 3, DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS
    // already defaults to false (dates serialize as ISO-8601 strings
    // out of the box) — the explicit .disable() below is not strictly
    // necessary, but is kept for clarity/self-documentation and as a
    // guard if Spring's use-jackson2-defaults compatibility flag is
    // ever turned on elsewhere, which would flip this default back.
    //
    // java.time support (LocalDate, Instant, etc.) is built into
    // Jackson 3's jackson-databind — no JavaTimeModule registration
    // needed or possible anymore.

    @Bean
    public JsonMapperBuilderCustomizer jsonMapperBuilderCustomizer() {
        return builder -> builder
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS);
    }
}