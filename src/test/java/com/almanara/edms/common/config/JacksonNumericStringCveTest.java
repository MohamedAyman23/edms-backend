package com.almanara.edms.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import com.almanara.edms.order.dto.OrderItemRequest;

import tools.jackson.core.Version;
import tools.jackson.core.json.PackageVersion;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.json.JsonMapper;

/**
 * CVE-2026-89407 (GHSA-p6pp-m3f8-5c89): jackson-core before 3.1.7 validated a stringified number with a
 * backtracking regex, so a long digit string ending in a non-digit made deserialization into a decimal field
 * quadratic. Runs without a Spring context, through the mapper configured the way the application configures it.
 */
class JacksonNumericStringCveTest {

    private final JsonMapper mapper = configuredMapper();

    private static JsonMapper configuredMapper() {
        JsonMapper.Builder builder = JsonMapper.builder();
        new JacksonConfig().jsonMapperBuilderCustomizer().customize(builder);
        return builder.build();
    }

    @Test
    void resolvedJacksonCoreIsTheFixedVersionOrLater() {
        Version version = PackageVersion.VERSION;
        assertThat(version.getMajorVersion()).isEqualTo(3);
        assertThat(version.getMinorVersion() > 1 || (version.getMinorVersion() == 1 && version.getPatchLevel() >= 7))
                .as("jackson-core %s must be 3.1.7 or later", version)
                .isTrue();
    }

    @Test
    void validDecimalStringsDeserializeIntoBigDecimalFields() throws Exception {
        OrderItemRequest request = mapper.readValue(
                "{\"quantity\":\"2\",\"unitPrice\":\"123.45\",\"discountAmount\":\"1e1\",\"taxAmount\":\"+0.5\"}",
                OrderItemRequest.class);

        assertThat(request.quantity()).isEqualByComparingTo(new BigDecimal("2"));
        assertThat(request.unitPrice()).isEqualByComparingTo(new BigDecimal("123.45"));
        assertThat(request.discountAmount()).isEqualByComparingTo(new BigDecimal("10"));
        assertThat(request.taxAmount()).isEqualByComparingTo(new BigDecimal("0.5"));
    }

    @Test
    void aLongInvalidNumericStringIsRejected() {
        String body = "{\"quantity\":\"1\",\"unitPrice\":\"" + "1".repeat(20_000) + "x\"}";

        assertThatThrownBy(() -> mapper.readValue(body, OrderItemRequest.class))
                .isInstanceOf(DatabindException.class);
    }
}
