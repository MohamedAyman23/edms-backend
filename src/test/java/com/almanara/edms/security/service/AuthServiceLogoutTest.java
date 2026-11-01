package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;

/** Logout must end the refresh session even when the Redis access-token blacklist is unavailable. */
class AuthServiceLogoutTest {

    private final JwtService jwtService =
            new JwtService("0123456789abcdef0123456789abcdef-test-secret", "almanara-edms", 15, 30);
    private final TokenBlacklistService blacklistService = mock(TokenBlacklistService.class);
    private final RefreshTokenService refreshTokenService = mock(RefreshTokenService.class);

    private final AuthService authService = new AuthService(mock(AuthenticationManager.class),
            mock(UserRepository.class), mock(RoleRepository.class), mock(PasswordEncoder.class), jwtService,
            blacklistService, refreshTokenService, mock(CustomUserDetailsService.class),
            mock(SessionRevocationService.class), mock(AuditLogService.class), false);

    @Test
    void normalLogoutBlacklistsTheAccessTokenAndRevokesTheRefreshFamily() {
        String accessToken = accessToken();
        String jti = jwtService.parseAccessToken(accessToken).getId();

        authService.logout("Bearer " + accessToken, "refresh-raw");

        InOrder order = inOrder(blacklistService, refreshTokenService);
        order.verify(blacklistService).blacklistJti(eq(jti), anyLong());
        order.verify(refreshTokenService).revokeFamilyOf("refresh-raw");
    }

    @Test
    void redisFailureStillRevokesTheRefreshFamilyAndReportsServiceUnavailable() {
        doThrow(new RedisConnectionFailureException("redis down"))
                .when(blacklistService).blacklistJti(anyString(), anyLong());

        assertThatThrownBy(() -> authService.logout("Bearer " + accessToken(), "refresh-raw"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        verify(refreshTokenService).revokeFamilyOf("refresh-raw");
    }

    @Test
    void invalidAccessTokenIsIgnoredAndTheRefreshFamilyIsStillRevoked() {
        authService.logout("Bearer not-a-jwt", "refresh-raw");

        verify(refreshTokenService).revokeFamilyOf("refresh-raw");
        verifyNoInteractions(blacklistService);
    }

    private String accessToken() {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setUsername("jane");
        return jwtService.generateAccessToken(AppUserPrincipal.from(user));
    }
}
