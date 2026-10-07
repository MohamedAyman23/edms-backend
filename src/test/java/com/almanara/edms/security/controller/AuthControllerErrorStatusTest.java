package com.almanara.edms.security.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.common.web.GlobalExceptionHandler;
import com.almanara.edms.security.service.AuthService;
import com.almanara.edms.security.service.LoginThrottleService;
import com.almanara.edms.security.service.PasswordResetService;

/** AUTH-05: the real AuthController must answer 401 (not 500) for expected authentication failures. */
class AuthControllerErrorStatusTest {

    private final AuthService authService = mock(AuthService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        mvc = MockMvcBuilders
                .standaloneSetup(new AuthController(authService, mock(PasswordResetService.class),
                        mock(LoginThrottleService.class)))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void loginWithBadCredentialsIsUnauthorized() throws Exception {
        when(authService.authenticate(any(), any())).thenThrow(new BadCredentialsException("bad"));

        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"jane\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshWithInvalidTokenKeepsItsUnauthorizedStatus() throws Exception {
        when(authService.refresh(any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid refresh token"));

        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"nope\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void logoutWhenTheBlacklistIsUnavailableIsServiceUnavailable() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Logout could not be completed"))
                .when(authService).logout(any(), any());

        mvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer token")
                .contentType(MediaType.APPLICATION_JSON).content("{\"refreshToken\":\"r\"}"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void logoutAllWithoutAnAuthenticatedPrincipalIsUnauthorized() throws Exception {
        mvc.perform(post("/api/v1/auth/logout-all"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(authService);
    }
}
