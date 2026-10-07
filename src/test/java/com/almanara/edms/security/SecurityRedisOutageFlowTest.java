package com.almanara.edms.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.SecurityConfig;
import com.almanara.edms.common.web.GlobalExceptionHandler;
import com.almanara.edms.security.controller.AuthController;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.AuthenticationUnavailableEntryPoint;
import com.almanara.edms.security.jwt.JwtAuthenticationFilter;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.security.service.AuthService;
import com.almanara.edms.security.service.CustomUserDetailsService;
import com.almanara.edms.security.service.LoginThrottleService;
import com.almanara.edms.security.service.PasswordResetService;
import com.almanara.edms.security.service.RefreshTokenService;
import com.almanara.edms.security.service.SessionRevocationService;
import com.almanara.edms.security.service.TokenBlacklistService;

import jakarta.servlet.Filter;
import tools.jackson.databind.json.JsonMapper;

/**
 * The real SecurityConfig, JwtAuthenticationFilter, AuthController and AuthService with Redis (the token blacklist)
 * unavailable: protected endpoints answer 503, logout still ends the refresh session, login/refresh keep working.
 */
class SecurityRedisOutageFlowTest {

    private static final String PASSWORD = "correct-horse-battery";

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({ SecurityConfig.class, AuthenticationUnavailableEntryPoint.class, GlobalExceptionHandler.class,
            AuthController.class, AuthService.class, PingController.class })
    static class TestConfig {

        @Bean
        JsonMapper jsonMapper() {
            return JsonMapper.builder().build();
        }

        @Bean
        JwtService jwtService() {
            return new JwtService("0123456789abcdef0123456789abcdef-test-secret", "almanara-edms", 15, 30);
        }

        @Bean
        TokenBlacklistService tokenBlacklistService() {
            return mock(TokenBlacklistService.class);
        }

        @Bean
        CustomUserDetailsService customUserDetailsService() {
            return mock(CustomUserDetailsService.class);
        }

        @Bean
        RefreshTokenService refreshTokenService() {
            return mock(RefreshTokenService.class);
        }

        @Bean
        JwtAuthenticationFilter jwtAuthenticationFilter(JwtService jwt, CustomUserDetailsService users,
                TokenBlacklistService blacklist) {
            return new JwtAuthenticationFilter(jwt, users, blacklist);
        }

        @Bean
        UserRepository userRepository() {
            return mock(UserRepository.class);
        }

        @Bean
        RoleRepository roleRepository() {
            return mock(RoleRepository.class);
        }

        @Bean
        SessionRevocationService sessionRevocationService() {
            return mock(SessionRevocationService.class);
        }

        @Bean
        PasswordResetService passwordResetService() {
            return mock(PasswordResetService.class);
        }

        @Bean
        AuditLogService auditLogService() {
            return mock(AuditLogService.class);
        }

        /** The real login throttle on a Redis that is always down: it must fail open. */
        @Bean
        LoginThrottleService loginThrottleService(AuditLogService audit) {
            StringRedisTemplate downRedis = mock(StringRedisTemplate.class, invocation -> {
                throw new RedisConnectionFailureException("Unable to connect to Redis");
            });
            return new LoginThrottleService(downRedis, audit, new LoginThrottleService.Limits(
                    new LoginThrottleService.Limit(5, Duration.ofMinutes(15)),
                    new LoginThrottleService.Limit(20, Duration.ofMinutes(15)),
                    new LoginThrottleService.Limit(100, Duration.ofMinutes(15)),
                    new LoginThrottleService.Limit(3, Duration.ofHours(1)),
                    new LoginThrottleService.Limit(30, Duration.ofMinutes(15))));
        }
    }

    @RestController
    static class PingController {
        @GetMapping("/api/v1/test/ping")
        String ping() {
            return "pong";
        }
    }

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mvc;

    private TokenBlacklistService blacklist;
    private CustomUserDetailsService users;
    private RefreshTokenService refreshTokens;
    private AppUserPrincipal principal;
    private String accessToken;

    @BeforeAll
    static void startContext() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("test", Map.of("app.cors.allowed-origins", "http://localhost")));
        context.register(TestConfig.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @AfterAll
    static void closeContext() {
        context.close();
    }

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        blacklist = context.getBean(TokenBlacklistService.class);
        users = context.getBean(CustomUserDetailsService.class);
        refreshTokens = context.getBean(RefreshTokenService.class);
        reset(blacklist, users, refreshTokens);

        User user = new User();
        user.setId(UUID.randomUUID());
        user.setUsername("jane");
        user.setPasswordHash(new BCryptPasswordEncoder().encode(PASSWORD));
        principal = AppUserPrincipal.from(user);
        accessToken = context.getBean(JwtService.class).generateAccessToken(principal);
        when(users.loadUserById(user.getId())).thenReturn(principal);
        when(users.loadUserByUsername("jane")).thenReturn(principal);
    }

    private void redisDown() {
        RedisConnectionFailureException down = new RedisConnectionFailureException("Unable to connect to Redis");
        when(blacklist.isBlacklisted(anyString())).thenThrow(down);
        doThrow(down).when(blacklist).blacklistJti(anyString(), anyLong());
    }

    @Test
    void protectedEndpointWithValidTokenIsServiceUnavailableWhenRedisIsDown() throws Exception {
        redisDown();

        mvc.perform(get("/api/v1/test/ping").header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.path").value("/api/v1/test/ping"));
    }

    @Test
    void logoutWithValidTokenStillRevokesTheRefreshFamilyAndReportsServiceUnavailable() throws Exception {
        redisDown();

        mvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"refreshToken\":\"refresh-raw\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503));

        verify(refreshTokens).revokeFamilyOf("refresh-raw");
    }

    @Test
    void loginAndRefreshDoNotDependOnRedis() throws Exception {
        redisDown();
        when(refreshTokens.issueNewFamily(eq(principal.getId()), any())).thenReturn("new-refresh");
        when(refreshTokens.rotate(eq("old-refresh"), any()))
                .thenReturn(new RefreshTokenService.Rotated("rotated-refresh", principal.getId()));

        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"jane\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refreshToken").value("new-refresh"));

        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"old-refresh\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refreshToken").value("rotated-refresh"));
    }

    @Test
    void protectedEndpointWithoutTokenKeepsTheExistingForbidden() throws Exception {
        mvc.perform(get("/api/v1/test/ping")).andExpect(status().isForbidden());
    }

    @Test
    void healthyRedisAuthenticatesNormally() throws Exception {
        when(blacklist.isBlacklisted(anyString())).thenReturn(false);

        mvc.perform(get("/api/v1/test/ping").header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(content().string("pong"));
    }
}
