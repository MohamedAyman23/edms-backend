package com.almanara.edms.file.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;

import org.junit.jupiter.api.Test;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * H1: every R2 call is bounded by explicit timeouts, and the SDK's retries happen inside the whole-call timeout. The
 * client is only built, never called (no network, no Cloudflare R2).
 */
class R2ConfigTimeoutTest {

    private static R2StorageProperties properties() {
        R2StorageProperties properties = new R2StorageProperties();
        properties.setEndpoint("https://r2.invalid");
        properties.setAccessKey("test-access-key");
        properties.setSecretKey("test-secret-key");
        properties.setBucketName("bucket");
        return properties;
    }

    @Test
    void theDefaultsBoundEveryCallAndItsRetries() {
        R2StorageProperties properties = properties();
        assertThat(properties.getConnectionTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(properties.getSocketTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.getApiCallAttemptTimeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(properties.getApiCallTimeout()).isEqualTo(Duration.ofSeconds(120));
        assertThat(properties.getMaxAttempts()).isEqualTo(3);

        ClientOverrideConfiguration override = R2Config.overrideConfiguration(properties);
        assertThat(override.apiCallAttemptTimeout()).contains(Duration.ofSeconds(60));
        assertThat(override.apiCallTimeout()).contains(Duration.ofSeconds(120));
        assertThat(override.retryStrategy()).hasValueSatisfying(strategy ->
                assertThat(strategy.maxAttempts()).isEqualTo(3));
    }

    @Test
    void theBuiltClientCarriesTheTimeouts() {
        R2StorageProperties properties = properties();
        properties.setApiCallTimeout(Duration.ofSeconds(90));
        properties.setMaxAttempts(2);
        try (S3Client client = new R2Config().r2Client(properties)) {
            ClientOverrideConfiguration override = client.serviceClientConfiguration().overrideConfiguration();
            assertThat(override.apiCallTimeout()).contains(Duration.ofSeconds(90));
            assertThat(override.apiCallAttemptTimeout()).contains(Duration.ofSeconds(60));
            assertThat(override.retryStrategy()).hasValueSatisfying(strategy ->
                    assertThat(strategy.maxAttempts()).isEqualTo(2));
        }
    }

    @Test
    void inconsistentTimeoutsAreRefusedAtStartup() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        assertThat(validator.validate(properties())).isEmpty();

        R2StorageProperties attemptLongerThanCall = properties();
        attemptLongerThanCall.setApiCallAttemptTimeout(Duration.ofSeconds(200));
        assertThat(messages(validator.validate(attemptLongerThanCall))).anyMatch(m -> m.contains("api-call-timeout"));

        R2StorageProperties zero = properties();
        zero.setConnectionTimeout(Duration.ZERO);
        assertThat(validator.validate(zero)).isNotEmpty();

        R2StorageProperties tooManyAttempts = properties();
        tooManyAttempts.setMaxAttempts(10);
        assertThat(validator.validate(tooManyAttempts)).isNotEmpty();
    }

    private static java.util.List<String> messages(Set<ConstraintViolation<R2StorageProperties>> violations) {
        return violations.stream().map(ConstraintViolation::getMessage).toList();
    }
}
