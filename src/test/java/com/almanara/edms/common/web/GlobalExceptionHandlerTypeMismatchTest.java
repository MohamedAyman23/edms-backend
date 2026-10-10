package com.almanara.edms.common.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * BR-030: a request parameter or path variable that cannot be converted (for example a non-numeric
 * {@code expirySeconds} on the presigned-url endpoint) is a client error (400), not an unexpected 500.
 */
class GlobalExceptionHandlerTypeMismatchTest {

    @RestController
    static class Probe {
        @GetMapping("/probe/{id}")
        ResponseEntity<String> probe(@PathVariable UUID id, @RequestParam(defaultValue = "300") long expirySeconds) {
            return ResponseEntity.ok("ok");
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new Probe()).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void aNonNumericRequestParameterIsABadRequest() throws Exception {
        mvc.perform(get("/probe/" + UUID.randomUUID()).param("expirySeconds", "abc"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aMalformedPathVariableIsABadRequest() throws Exception {
        mvc.perform(get("/probe/not-a-uuid")).andExpect(status().isBadRequest());
    }

    @Test
    void theResponseDoesNotEchoTheRejectedValue() throws Exception {
        mvc.perform(get("/probe/" + UUID.randomUUID()).param("expirySeconds", "SECRET-VALUE-123"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("SECRET-VALUE-123"))));
    }

    @Test
    void validValuesStillWork() throws Exception {
        mvc.perform(get("/probe/" + UUID.randomUUID()).param("expirySeconds", "60")).andExpect(status().isOk());
    }
}
