package com.almanara.edms.security.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.security.dto.AuthResponse;
import com.almanara.edms.security.dto.ClientInfo;
import com.almanara.edms.security.dto.ForgotPasswordRequest;
import com.almanara.edms.security.dto.LoginRequest;
import com.almanara.edms.security.dto.LogoutRequest;
import com.almanara.edms.security.dto.RefreshRequest;
import com.almanara.edms.security.dto.RegisterRequest;
import com.almanara.edms.security.dto.ResetPasswordRequest;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.service.AuthService;
import com.almanara.edms.security.service.LoginThrottleService;
import com.almanara.edms.security.service.PasswordResetService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final PasswordResetService passwordResetService;
    private final LoginThrottleService loginThrottleService;

    /** Throttled before any password check: a rejected attempt never reaches BCrypt (429 + Retry-After). */
    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request,
                                              HttpServletRequest http) {
        ClientInfo client = ClientInfo.from(http);
        loginThrottleService.checkLogin(request.username(), client.ipAddress());
        AuthResponse response = authService.authenticate(request, client);
        loginThrottleService.onLoginSuccess(request.username(), client.ipAddress());
        return ResponseEntity.ok(response);
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request,
                                                 HttpServletRequest http) {
        loginThrottleService.checkRegister(ClientInfo.from(http).ipAddress());
        return ResponseEntity.status(201).body(authService.register(request));
    }

    /** Same response whether or not the email exists (no user enumeration), and also once throttled (no email). */
    @PostMapping("/forgot-password")
    public ResponseEntity<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        if (loginThrottleService.tryForgotPassword(request.email())) {
            passwordResetService.createResetToken(request.email());
        }
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request,
                                              HttpServletRequest http) {
        loginThrottleService.checkResetPassword(ClientInfo.from(http).ipAddress());
        passwordResetService.resetPassword(request.token(), request.newPassword());
        return ResponseEntity.ok().build();
    }

    /**
     * The refresh token now travels in the request body, NOT in the Authorization header:
     * the Authorization header is reserved for access JWTs, so the two token types can never be confused.
     */
    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(@Valid @RequestBody RefreshRequest request,
                                                HttpServletRequest http) {
        return ResponseEntity.ok(authService.refresh(request.refreshToken(), ClientInfo.from(http)));
    }

    /** Must be permitAll in the filter chain: the access token may already be expired when the user logs out. */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody(required = false) LogoutRequest request) {
        authService.logout(authHeader, request == null ? null : request.refreshToken());
        return ResponseEntity.ok().build();
    }

    /** Requires a valid access token (authenticated route). */
    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll(@AuthenticationPrincipal AppUserPrincipal principal) {
        if (principal == null) {
            // /api/v1/auth/** is permitAll in the filter chain, so an unauthenticated call can get here
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        authService.logoutAll(principal.getId());
        return ResponseEntity.ok().build();
    }
}