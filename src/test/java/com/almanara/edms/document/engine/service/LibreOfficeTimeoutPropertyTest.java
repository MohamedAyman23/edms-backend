package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * DOC-GAP-09: the compose files set {@code LIBREOFFICE_TIMEOUT_SECONDS}, which nothing read; every profile now binds it
 * to {@code app.libreoffice.timeout-seconds} (read by {@link DocumentConversionService}) with the old fixed value 120
 * as the default. Both compose files set 120, so deployed behaviour is unchanged.
 */
class LibreOfficeTimeoutPropertyTest {

    private static final String KEY = "app.libreoffice.timeout-seconds";

    private static ApplicationContextRunner runner(String profile) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer());
        return "default".equals(profile) ? runner : runner.withPropertyValues("spring.profiles.active=" + profile);
    }

    @ParameterizedTest
    @ValueSource(longs = { 0, -5 })
    void aTimeoutBelowOneSecondIsRefusedAtStartup(long seconds) {
        DocumentConversionService service = new DocumentConversionService();
        ReflectionTestUtils.setField(service, "timeoutSeconds", seconds);

        assertThatThrownBy(service::validateTimeout).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("LIBREOFFICE_TIMEOUT_SECONDS");
    }

    @Test
    void aPositiveTimeoutIsAccepted() {
        DocumentConversionService service = new DocumentConversionService();
        ReflectionTestUtils.setField(service, "timeoutSeconds", 1L);

        service.validateTimeout();
    }

    /** Fails if the developer's own shell exports LIBREOFFICE_TIMEOUT_SECONDS with another value. */
    @ParameterizedTest
    @ValueSource(strings = { "default", "dev", "prod" })
    void withoutTheVariableTheTimeoutStays120(String profile) {
        runner(profile).run(ctx -> assertThat(ctx.getEnvironment().getProperty(KEY, Long.class)).isEqualTo(120L));
    }

    @ParameterizedTest
    @ValueSource(strings = { "default", "dev", "prod" })
    void theVariableSetsTheTimeout(String profile) {
        runner(profile).withPropertyValues("LIBREOFFICE_TIMEOUT_SECONDS=45")
                .run(ctx -> assertThat(ctx.getEnvironment().getProperty(KEY, Long.class)).isEqualTo(45L));
    }

    @ParameterizedTest
    @ValueSource(strings = { "docker-compose.dev.yml", "docker-compose.prod.yml" })
    void composeFilesSetTheDefaultValue(String file) throws IOException {
        assertThat(Files.readString(Path.of(file), StandardCharsets.UTF_8))
                .contains("LIBREOFFICE_TIMEOUT_SECONDS: 120");
    }
}
