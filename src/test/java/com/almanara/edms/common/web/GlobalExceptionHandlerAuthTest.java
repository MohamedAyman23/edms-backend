package com.almanara.edms.common.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** AUTH-05: expected authentication failures must not come back as HTTP 500. */
class GlobalExceptionHandlerAuthTest {

    @RestController
    static class ThrowingController {

        @GetMapping("/throw/{kind}")
        String thrown(@PathVariable String kind) {
            switch (kind) {
                case "bad-credentials":
                    throw new BadCredentialsException("Bad credentials for user jane");
                case "disabled":
                    throw new DisabledException("User is disabled");
                case "locked":
                    throw new LockedException("User account is locked");
                case "unauthorized":
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid refresh token");
                case "forbidden":
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Registration is disabled after initial setup");
                case "conflict":
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists");
                case "no-reason":
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                default:
                    throw new RuntimeException("boom");
            }
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ThrowingController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @ParameterizedTest
    @CsvSource({ "bad-credentials", "disabled", "locked" })
    void authenticationFailuresAreUnauthorizedWithOneGenericMessage(String kind) throws Exception {
        mvc.perform(get("/throw/" + kind))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid username or password"))
                .andExpect(jsonPath("$.status").value(401));
    }

    @ParameterizedTest
    @CsvSource({
            "unauthorized, 401, Invalid refresh token",
            "forbidden, 403, Registration is disabled after initial setup",
            "conflict, 409, Username already exists" })
    void responseStatusExceptionKeepsItsStatusAndReason(String kind, int expectedStatus, String reason)
            throws Exception {
        mvc.perform(get("/throw/" + kind))
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.status").value(expectedStatus))
                .andExpect(jsonPath("$.message").value(reason));
    }

    @Test
    void responseStatusExceptionWithoutReasonFallsBackToTheReasonPhrase() throws Exception {
        mvc.perform(get("/throw/no-reason"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Not Found"));
    }

    @Test
    void unexpectedExceptionsAreStillInternalServerErrors() throws Exception {
        mvc.perform(get("/throw/anything-else"))
                .andExpect(status().isInternalServerError());
    }
}
