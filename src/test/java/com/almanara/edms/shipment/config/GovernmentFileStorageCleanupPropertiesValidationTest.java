package com.almanara.edms.shipment.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

/**
 * F5: every storage-cleanup duration is positive (the two initial delays and the signal log interval, which only
 * rate-limits a log line, may be zero), and the retry cap is not below
 * the first retry. A zero or negative value would, for example, put the retention cutoff in the future (deleting
 * every COMPLETED row), retry without delay, or skip the shutdown wait. The defaults are valid and unchanged.
 */
class GovernmentFileStorageCleanupPropertiesValidationTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    @AfterAll
    static void close() {
        FACTORY.close();
    }

    private static Set<String> violations(GovernmentFileStorageCleanupProperties properties) {
        return VALIDATOR.validate(properties).stream().map(ConstraintViolation::getPropertyPath)
                .map(Object::toString).collect(Collectors.toSet());
    }

    private static BiConsumer<GovernmentFileStorageCleanupProperties, Duration> setter(String name) {
        return switch (name) {
            case "pollInterval" -> GovernmentFileStorageCleanupProperties::setPollInterval;
            case "uploadLease" -> GovernmentFileStorageCleanupProperties::setUploadLease;
            case "claimLease" -> GovernmentFileStorageCleanupProperties::setClaimLease;
            case "verifyDelay" -> GovernmentFileStorageCleanupProperties::setVerifyDelay;
            case "firstRetry" -> GovernmentFileStorageCleanupProperties::setFirstRetry;
            case "maxRetry" -> GovernmentFileStorageCleanupProperties::setMaxRetry;
            case "shutdownTimeout" -> GovernmentFileStorageCleanupProperties::setShutdownTimeout;
            case "interruptGrace" -> GovernmentFileStorageCleanupProperties::setInterruptGrace;
            case "retention" -> GovernmentFileStorageCleanupProperties::setRetention;
            case "retentionInterval" -> GovernmentFileStorageCleanupProperties::setRetentionInterval;
            case "backlogAlertAge" -> GovernmentFileStorageCleanupProperties::setBacklogAlertAge;
            case "signalLogInterval" -> GovernmentFileStorageCleanupProperties::setSignalLogInterval;
            case "pollInitialDelay" -> GovernmentFileStorageCleanupProperties::setPollInitialDelay;
            case "retentionInitialDelay" -> GovernmentFileStorageCleanupProperties::setRetentionInitialDelay;
            default -> throw new IllegalArgumentException(name);
        };
    }

    @Test
    void theDefaultsAreValidAndTheRetentionStaysAt180Days() {
        GovernmentFileStorageCleanupProperties defaults = new GovernmentFileStorageCleanupProperties();
        assertThat(violations(defaults)).isEmpty();
        assertThat(defaults.getRetention()).isEqualTo(Duration.ofDays(180));
        assertThat(defaults.getShutdownTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(defaults.getInterruptGrace()).isEqualTo(Duration.ofSeconds(5));
    }

    @ParameterizedTest
    @ValueSource(strings = { "pollInterval", "uploadLease", "claimLease", "verifyDelay", "firstRetry", "maxRetry",
            "shutdownTimeout", "interruptGrace", "retention", "retentionInterval", "backlogAlertAge" })
    void zeroAndNegativeDurationsAreRefused(String name) {
        for (Duration value : new Duration[] { Duration.ZERO, Duration.ofSeconds(-1) }) {
            GovernmentFileStorageCleanupProperties properties = new GovernmentFileStorageCleanupProperties();
            setter(name).accept(properties, value);
            assertThat(violations(properties)).as(name + "=" + value).contains(name);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "pollInitialDelay", "retentionInitialDelay", "signalLogInterval" })
    void initialDelaysAndTheSignalLogIntervalMayBeZeroButNotNegative(String name) {
        GovernmentFileStorageCleanupProperties zero = new GovernmentFileStorageCleanupProperties();
        setter(name).accept(zero, Duration.ZERO);
        assertThat(violations(zero)).isEmpty();

        GovernmentFileStorageCleanupProperties negative = new GovernmentFileStorageCleanupProperties();
        setter(name).accept(negative, Duration.ofMillis(-1));
        assertThat(violations(negative)).contains(name);
    }

    @Test
    void theRetryCapMayNotBeBelowTheFirstRetry() {
        GovernmentFileStorageCleanupProperties properties = new GovernmentFileStorageCleanupProperties();
        properties.setFirstRetry(Duration.ofMinutes(10));
        properties.setMaxRetry(Duration.ofMinutes(5));
        assertThat(violations(properties)).contains("maxRetryAtLeastFirstRetry");
    }
}
