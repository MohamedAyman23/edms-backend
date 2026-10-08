package com.almanara.edms.file.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** AUTH-04: R2 credentials come only from the environment, and startup fails without them. */
class R2StorageConfigurationTest {

    @Configuration
    @EnableConfigurationProperties(R2StorageProperties.class)
    static class PropertiesOnly {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesOnly.class);

    private static final List<String> ALL = List.of(
            "app.r2.endpoint=https://acct.example.test",
            "app.r2.access-key=ak",
            "app.r2.secret-key=sk",
            "app.r2.bucket-name=bucket");

    @Test
    void startsWhenAllRequiredValuesAreProvided() {
        runner.withPropertyValues(ALL.toArray(String[]::new)).run(context -> {
            assertThat(context).hasNotFailed();
            R2StorageProperties properties = context.getBean(R2StorageProperties.class);
            assertThat(properties.getAccessKey()).isEqualTo("ak");
            assertThat(properties.getSecretKey()).isEqualTo("sk");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = { "app.r2.endpoint", "app.r2.access-key", "app.r2.secret-key", "app.r2.bucket-name" })
    void startupFailsWhenARequiredValueIsMissing(String missing) {
        String[] values = ALL.stream().filter(v -> !v.startsWith(missing + "=")).toArray(String[]::new);

        runner.withPropertyValues(values).run(context -> assertThat(context).hasFailed());
    }

    @Test
    void startupFailsWhenACredentialIsBlank() {
        runner.withPropertyValues("app.r2.endpoint=https://acct.example.test", "app.r2.access-key= ",
                "app.r2.secret-key=sk", "app.r2.bucket-name=bucket")
                .run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = { "application.properties", "application-dev.properties", "application-prod.properties" })
    void committedConfigurationHasNoDefaultForR2Credentials(String file) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(file)) {
            assertThat(in).as(file).isNotNull();
            properties.load(in);
        }

        for (String key : List.of("app.r2.endpoint", "app.r2.access-key", "app.r2.secret-key")) {
            String value = properties.getProperty(key);
            if (value != null) {
                // only a bare ${ENV_VAR} placeholder is allowed: no ":default" part, no literal value
                assertThat(value).as(file + " " + key).matches("\\$\\{[A-Z0-9_]+\\}");
            }
        }
    }
}
