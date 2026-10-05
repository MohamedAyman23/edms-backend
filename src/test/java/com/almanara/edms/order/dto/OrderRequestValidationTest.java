package com.almanara.edms.order.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.almanara.edms.order.entity.OrderType;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.groups.Default;

/** B8: customerId is only required in the CustomerRequired group (create-for-existing-customer and update). */
class OrderRequestValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    @Test
    void nullCustomerIdIsValidInTheDefaultGroup() {
        assertThat(validator.validate(request(null, OrderType.PURCHASE, "notes"))).isEmpty();
    }

    @Test
    void nullCustomerIdViolatesTheCustomerRequiredGroup() {
        Set<ConstraintViolation<OrderRequest>> violations = validator
                .validate(request(null, OrderType.PURCHASE, "notes"), OrderRequest.CustomerRequired.class);

        assertThat(violations).extracting(v -> v.getPropertyPath().toString()).containsExactly("customerId");
    }

    @Test
    void nullCustomerIdViolatesWhenBothGroupsAreUsedAsCreateAndUpdateDo() {
        Set<ConstraintViolation<OrderRequest>> violations = validator.validate(
                request(null, OrderType.PURCHASE, "notes"), Default.class, OrderRequest.CustomerRequired.class);

        assertThat(violations).extracting(v -> v.getPropertyPath().toString()).containsExactly("customerId");
    }

    @Test
    void aPresentCustomerIdPassesBothGroups() {
        assertThat(validator.validate(request(UUID.randomUUID(), OrderType.PURCHASE, "notes"), Default.class,
                OrderRequest.CustomerRequired.class)).isEmpty();
    }

    @Test
    void otherConstraintsStillApplyInTheDefaultGroup() {
        assertThat(validator.validate(request(null, null, "notes")))
                .extracting(v -> v.getPropertyPath().toString()).containsExactly("orderType");
        assertThat(validator.validate(request(null, OrderType.PURCHASE, "x".repeat(2001))))
                .extracting(v -> v.getPropertyPath().toString()).containsExactly("notes");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", "   " })
    void aMissingCurrencyIsRejected(String currency) {
        OrderRequest request = new OrderRequest(null, UUID.randomUUID(), OrderType.PURCHASE, currency, null, null);

        assertThat(validator.validate(request, Default.class, OrderRequest.CustomerRequired.class))
                .extracting(v -> v.getPropertyPath().toString()).containsExactly("currency");
    }

    private static OrderRequest request(UUID customerId, OrderType orderType, String notes) {
        return new OrderRequest(null, customerId, orderType, "USD", notes, null);
    }
}
