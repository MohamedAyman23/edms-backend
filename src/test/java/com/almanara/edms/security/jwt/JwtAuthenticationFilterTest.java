package com.almanara.edms.security.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.service.CustomUserDetailsService;
import com.almanara.edms.security.service.TokenBlacklistService;

/** The blacklist check fails closed: an unavailable Redis never authenticates, but the chain still runs. */
class JwtAuthenticationFilterTest {

    private final JwtService jwtService =
            new JwtService("0123456789abcdef0123456789abcdef-test-secret", "almanara-edms", 15, 30);
    private final CustomUserDetailsService userDetailsService = mock(CustomUserDetailsService.class);
    private final TokenBlacklistService blacklistService = mock(TokenBlacklistService.class);
    private final JwtAuthenticationFilter filter =
            new JwtAuthenticationFilter(jwtService, userDetailsService, blacklistService);

    private final User user = new User();
    private MockHttpServletRequest request;
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final MockFilterChain chain = new MockFilterChain();

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        user.setId(UUID.randomUUID());
        user.setUsername("jane");
        request = new MockHttpServletRequest("GET", "/api/v1/orders");
        request.addHeader("Authorization", "Bearer " + jwtService.generateAccessToken(AppUserPrincipal.from(user)));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void redisFailureContinuesTheChainUnauthenticatedAndMarksTheRequest() throws Exception {
        when(blacklistService.isBlacklisted(anyString())).thenThrow(new RedisConnectionFailureException("down"));

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(authentication()).isNull();
        assertThat(request.getAttribute(JwtAuthenticationFilter.AUTH_UNAVAILABLE_ATTRIBUTE)).isEqualTo(Boolean.TRUE);
        verifyNoInteractions(userDetailsService);
    }

    @Test
    void blacklistedTokenIsNotAuthenticatedAndNotMarkedUnavailable() throws Exception {
        when(blacklistService.isBlacklisted(anyString())).thenReturn(true);

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(authentication()).isNull();
        assertThat(request.getAttribute(JwtAuthenticationFilter.AUTH_UNAVAILABLE_ATTRIBUTE)).isNull();
        verifyNoInteractions(userDetailsService);
    }

    @Test
    void healthyRedisAuthenticatesTheUser() throws Exception {
        when(blacklistService.isBlacklisted(anyString())).thenReturn(false);
        when(userDetailsService.loadUserById(any())).thenReturn(AppUserPrincipal.from(user));

        filter.doFilter(request, response, chain);

        assertThat(authentication()).isNotNull();
        assertThat(((AppUserPrincipal) authentication().getPrincipal()).getId()).isEqualTo(user.getId());
        assertThat(request.getAttribute(JwtAuthenticationFilter.AUTH_UNAVAILABLE_ATTRIBUTE)).isNull();
    }

    @Test
    void nonDataAccessFailuresAreNotTreatedAsRedisOutages() {
        when(blacklistService.isBlacklisted(anyString())).thenThrow(new IllegalStateException("bug"));

        assertThatThrownBy(() -> filter.doFilter(request, response, chain)).isInstanceOf(IllegalStateException.class);
        assertThat(request.getAttribute(JwtAuthenticationFilter.AUTH_UNAVAILABLE_ATTRIBUTE)).isNull();
    }

    private static Authentication authentication() {
        return SecurityContextHolder.getContext().getAuthentication();
    }
}
