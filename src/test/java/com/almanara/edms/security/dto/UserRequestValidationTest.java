package com.almanara.edms.security.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

/** AUTH-06: password is optional at DTO level (required on create is enforced by UserService), min 8 when present. */
class UserRequestValidationTest {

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
    void nullPasswordIsValid() {
        assertThat(validate("jane", "jane@example.test", null, "Jane")).isEmpty();
    }

    @Test
    void shortPasswordIsInvalid() {
        assertThat(validate("jane", "jane@example.test", "1234567", "Jane"))
                .extracting(v -> v.getPropertyPath().toString()).containsExactly("password");
    }

    @Test
    void eightCharacterPasswordIsValid() {
        assertThat(validate("jane", "jane@example.test", "12345678", "Jane")).isEmpty();
    }

    @Test
    void otherFieldsAreStillRequired() {
        assertThat(validate("", "", null, ""))
                .extracting(v -> v.getPropertyPath().toString())
                .contains("username", "email", "fullName")
                .doesNotContain("password");
    }

    private static Set<ConstraintViolation<UserRequest>> validate(String username, String email, String password,
            String fullName) {
        return validator.validate(new UserRequest(username, email, password, fullName, null, null));
    }
}
