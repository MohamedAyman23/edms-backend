package com.almanara.edms.file;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/**
 * BR-011: the servlet multipart limits (spring.servlet.multipart.*) are enforced before the application's own
 * app.file-storage.max-file-size, so they must not be stricter than it. Reads the real application properties.
 */
class UploadLimitTest {

    @Configuration
    @EnableConfigurationProperties(MultipartProperties.class)
    static class Config {
    }

    private void check(String... profile) {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Config.class)
                .withPropertyValues(profile)
                .run(ctx -> {
                    MultipartProperties multipart = ctx.getBean(MultipartProperties.class);
                    DataSize appLimit = DataSize.parse(ctx.getEnvironment().getProperty("app.file-storage.max-file-size"));

                    assertThat(multipart.getMaxFileSize()).as("servlet per-file limit").isGreaterThanOrEqualTo(appLimit);
                    // the request carries the file plus form fields, so it needs headroom over the file limit
                    assertThat(multipart.getMaxRequestSize()).as("servlet request limit").isGreaterThan(appLimit);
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
