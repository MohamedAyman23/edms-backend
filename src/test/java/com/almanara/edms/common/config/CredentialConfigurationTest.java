package com.almanara.edms.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.amqp.autoconfigure.RabbitProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.util.PlaceholderResolutionException;

/**
 * Credentials without fallbacks: the dev profile requires DB_PASSWORD, REDIS_PASSWORD, RABBITMQ_USER and
 * RABBITMQ_PASSWORD, a missing one stops startup naming the variable (DevCredentialsGuard), and RabbitMQ never falls
 * back to guest. The values below are unit-test placeholders, not credentials.
 */
class CredentialConfigurationTest {

    private static final Map<String, String> DEV_VARIABLES = Map.of("DB_PASSWORD", "unit-test-db",
            "REDIS_PASSWORD", "unit-test-redis", "RABBITMQ_USER", "unit-test-user", "RABBITMQ_PASSWORD",
            "unit-test-rabbit");

    @Configuration
    @EnableConfigurationProperties({ DataSourceProperties.class, DataRedisProperties.class, RabbitProperties.class })
    static class Clients {
    }

    private static Properties load(String resource) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = CredentialConfigurationTest.class.getResourceAsStream(resource)) {
            assertThat(in).as(resource).isNotNull();
            properties.load(in);
        }
        return properties;
    }

    /** Base plus dev property files and the given variables only: no system environment, so no machine leaks in. */
    private static MockEnvironment devEnvironment(Map<String, String> variables) throws IOException {
        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addLast(new PropertiesPropertySource("dev", load("/application-dev.properties")));
        environment.getPropertySources().addLast(new PropertiesPropertySource("base", load("/application.properties")));
        variables.forEach(environment::setProperty);
        return environment;
    }

    @Test
    void credentialsAreBarePlaceholdersWithNoFallback() throws IOException {
        Properties base = load("/application.properties");
        Properties dev = load("/application-dev.properties");

        assertThat(dev.getProperty("spring.datasource.password")).isEqualTo("${DB_PASSWORD}");
        assertThat(dev.getProperty("spring.data.redis.password")).isEqualTo("${REDIS_PASSWORD}");
        assertThat(base.getProperty("spring.rabbitmq.username")).isEqualTo("${RABBITMQ_USER}");
        assertThat(base.getProperty("spring.rabbitmq.password")).isEqualTo("${RABBITMQ_PASSWORD}");
        // the keys must stay present: Spring's own RabbitMQ default when they are absent is guest
        assertThat(dev.getProperty("spring.rabbitmq.username")).isNull();
        assertThat(dev.getProperty("spring.rabbitmq.password")).isNull();
        for (Properties file : new Properties[] { base, dev }) {
            assertThat(file.stringPropertyNames()).filteredOn(name -> name.endsWith(".password")
                    || name.endsWith(".username") && name.startsWith("spring.rabbitmq"))
                    .allSatisfy(name -> assertThat(file.getProperty(name)).as(name).matches("\\$\\{[A-Z_]+\\}"));
        }
    }

    @Test
    void devStartsWithAllCredentialsAndTheClientsReceiveThem() {
        devRunner(DEV_VARIABLES).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(DevCredentialsGuard.class);
            assertThat(context.getBean(DataSourceProperties.class).getPassword()).isEqualTo("unit-test-db");
            assertThat(context.getBean(DataRedisProperties.class).getPassword()).isEqualTo("unit-test-redis");
            RabbitProperties rabbit = context.getBean(RabbitProperties.class);
            assertThat(rabbit.getUsername()).isEqualTo("unit-test-user");
            assertThat(rabbit.getPassword()).isEqualTo("unit-test-rabbit");
        });
    }

    @Test
    void aDevContextWithABlankCredentialFailsBeforeAnyClientIsCreated() {
        Map<String, String> variables = new LinkedHashMap<>(DEV_VARIABLES);
        variables.put("REDIS_PASSWORD", "");
        // the guard's exception is the context failure itself: thrown before any bean exists, nothing wraps it
        devRunner(variables).run(context -> assertThat(context).hasFailed().getFailure()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.data.redis.password"));
    }

    @Test
    void aDevContextWithAnUnresolvableCredentialFailsNamingTheVariable() {
        devRunner(DEV_VARIABLES)
                .withPropertyValues("spring.rabbitmq.password=${EDMS_DEV_GUARD_TEST_UNSET_VARIABLE}")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .isInstanceOf(PlaceholderResolutionException.class)
                        .hasMessageContaining("EDMS_DEV_GUARD_TEST_UNSET_VARIABLE"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "DB_PASSWORD", "REDIS_PASSWORD", "RABBITMQ_USER", "RABBITMQ_PASSWORD" })
    void aMissingDevCredentialStopsStartupNamingTheVariable(String missing) throws IOException {
        Map<String, String> variables = new LinkedHashMap<>(DEV_VARIABLES);
        variables.remove(missing);
        MockEnvironment environment = devEnvironment(variables);

        assertThatThrownBy(() -> DevCredentialsGuard.check(environment))
                .isInstanceOf(PlaceholderResolutionException.class)
                .hasMessageContaining(missing)
                .hasMessageNotContaining("unit-test");
    }

    @ParameterizedTest
    @ValueSource(strings = { "DB_PASSWORD", "REDIS_PASSWORD", "RABBITMQ_USER", "RABBITMQ_PASSWORD" })
    void aBlankDevCredentialStopsStartup(String blank) throws IOException {
        Map<String, String> variables = new LinkedHashMap<>(DEV_VARIABLES);
        variables.put(blank, " ");
        MockEnvironment environment = devEnvironment(variables);

        assertThatThrownBy(() -> DevCredentialsGuard.check(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must be set for the dev profile");
    }

    @Test
    void theGuardRunsOnlyInTheDevProfile() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Clients.class, DevCredentialsGuard.class)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(DevCredentialsGuard.class));
    }

    private static ApplicationContextRunner devRunner(Map<String, String> variables) {
        String[] values = variables.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                .toArray(String[]::new);
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Clients.class, DevCredentialsGuard.class)
                .withPropertyValues("spring.profiles.active=dev")
                .withPropertyValues(values);
    }
}
