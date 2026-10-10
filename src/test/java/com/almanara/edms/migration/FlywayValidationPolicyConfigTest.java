package com.almanara.edms.migration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.flyway.autoconfigure.FlywayProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * BR-044: migration validation stays on and Flyway's default ignored-migration pattern (*:future) applies, so a
 * skipped lower-version migration or an applied version missing from the code fails startup. Reads the real
 * application properties; no database or Docker needed. Boot's own default for the bound list is [*:future].
 */
class FlywayValidationPolicyConfigTest {

    @Configuration
    @EnableConfigurationProperties(FlywayProperties.class)
    static class Config {
    }

    private void check(String... profile) {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Config.class)
                .withPropertyValues(profile)
                .run(ctx -> {
                    FlywayProperties flyway = ctx.getBean(FlywayProperties.class);

                    assertThat(ctx.getEnvironment().getProperty("spring.flyway.ignore-migration-patterns"))
                            .as("custom ignore pattern").isNull();
                    assertThat(flyway.getIgnoreMigrationPatterns()).as("bound ignore patterns").containsExactly("*:future");
                    assertThat(flyway.isValidateOnMigrate()).as("validate-on-migrate").isTrue();
                    assertThat(flyway.isOutOfOrder()).as("out-of-order").isFalse();
                });
    }

    @Test
    void defaultProfile() {
        check();
    }

    @Test
    void devProfile() {
        check("spring.profiles.active=dev");
    }

    @Test
    void prodProfile() {
        check("spring.profiles.active=prod");
    }
}
