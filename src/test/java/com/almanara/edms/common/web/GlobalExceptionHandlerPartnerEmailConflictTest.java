package com.almanara.edms.common.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.SQLException;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * BR-039: the partial unique indexes on active customer, supplier and freight forwarder emails turn a lost race
 * (or a write path without a pre-check, such as order creation with a new customer) into a unique violation. That
 * violation must answer 409 "Email already exists", without echoing the e-mail. Any other data-integrity violation
 * keeps its existing answer: 400 "Data integrity constraint violated".
 */
class GlobalExceptionHandlerPartnerEmailConflictTest {

    private static final String SECRET_EMAIL = "secret-person@example.com";

    /** PostgreSQL's message for a violated unique index, including the DETAIL line that carries the value. */
    private static String pgMessage(String index) {
        return "ERROR: duplicate key value violates unique constraint \"" + index + "\"\n"
                + "  Detail: Key (email)=(" + SECRET_EMAIL + ") already exists.";
    }

    @RestController
    static class Probe {
        @PostMapping("/probe/message")
        ResponseEntity<String> byMessage(@RequestParam String index) {
            throw new DataIntegrityViolationException("could not execute statement",
                    new SQLException(pgMessage(index), "23505"));
        }

        @PostMapping("/probe/hibernate")
        ResponseEntity<String> byHibernate(@RequestParam String index) {
            SQLException sql = new SQLException(pgMessage(index), "23505");
            throw new DataIntegrityViolationException("could not execute statement",
                    new ConstraintViolationException("could not execute statement", sql, index));
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new Probe()).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void aViolatedCustomerEmailIndexIsAConflict() throws Exception {
        mvc.perform(post("/probe/message").param("index", "uk_customers_email_active"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Email already exists"));
    }

    @Test
    void aViolatedSupplierEmailIndexIsAConflict() throws Exception {
        mvc.perform(post("/probe/message").param("index", "uk_suppliers_email_active"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Email already exists"));
    }

    @Test
    void aViolatedFreightForwarderEmailIndexIsAConflict() throws Exception {
        mvc.perform(post("/probe/message").param("index", "uk_freight_forwarders_email_active"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Email already exists"));
    }

    @Test
    void theIndexNameIsAlsoRecognisedFromHibernatesConstraintViolation() throws Exception {
        mvc.perform(post("/probe/hibernate").param("index", "uk_customers_email_active"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Email already exists"));
    }

    @Test
    void theConflictDoesNotEchoTheEmailOrTheIndexName() throws Exception {
        mvc.perform(post("/probe/message").param("index", "uk_customers_email_active"))
                .andExpect(status().isConflict())
                .andExpect(content().string(not(containsString(SECRET_EMAIL))))
                .andExpect(content().string(not(containsString("uk_customers_email_active"))));
    }

    @Test
    void anotherUniqueViolationKeepsTheGenericBadRequest() throws Exception {
        mvc.perform(post("/probe/message").param("index", "customers_customer_code_key"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Data integrity constraint violated"))
                .andExpect(content().string(not(containsString(SECRET_EMAIL))));
    }

    @Test
    void aSimilarlyNamedIndexIsNotMistakenForOneOfTheThree() throws Exception {
        mvc.perform(post("/probe/message").param("index", "uk_customers_email_active_old"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/probe/hibernate").param("index", "uk_users_email_active"))
                .andExpect(status().isBadRequest());
    }
}
