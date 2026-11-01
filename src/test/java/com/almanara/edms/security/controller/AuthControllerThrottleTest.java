package com.almanara.edms.security.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.web.GlobalExceptionHandler;
import com.almanara.edms.security.dto.LoginRequest;
import com.almanara.edms.security.service.AuthService;
import com.almanara.edms.security.service.LoginThrottleService;
import com.almanara.edms.security.service.LoginThrottleService.Limit;
import com.almanara.edms.security.service.LoginThrottleService.Limits;
import com.almanara.edms.security.service.PasswordResetService;
import com.almanara.edms.security.util.TokenHasher;
import com.almanara.edms.support.LoopbackContainers;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * F3 over HTTP: the real AuthController, GlobalExceptionHandler, validation and LoginThrottleService on a real
 * Redis, with AuthService / PasswordResetService mocked. Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class AuthControllerThrottleTest {

    @Container
    private static final GenericContainer<?> REDIS = LoopbackContainers.bind(new GenericContainer<>("redis:7-alpine")).withExposedPorts(6379);

    private static final String IP = "203.0.113.7";

    private final AuthService authService = mock(AuthService.class);
    private final PasswordResetService passwordResetService = mock(PasswordResetService.class);
    private LettuceConnectionFactory factory;
    private StringRedisTemplate redis;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        factory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factory.afterPropertiesSet();
        factory.start();
        redis = new StringRedisTemplate(factory);
        try (RedisConnection connection = factory.getConnection()) {
            connection.serverCommands().flushAll();
        }
        LoginThrottleService throttle = new LoginThrottleService(redis, mock(AuditLogService.class), new Limits(
                new Limit(5, Duration.ofMinutes(15)),
                new Limit(20, Duration.ofMinutes(15)),
                new Limit(100, Duration.ofMinutes(15)),
                new Limit(3, Duration.ofHours(1)),
                new Limit(30, Duration.ofMinutes(15)),
                new Limit(10, Duration.ofHours(1))));
        mvc = MockMvcBuilders
                .standaloneSetup(new AuthController(authService, passwordResetService, throttle))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        factory.destroy();
    }

    private static MockHttpServletRequestBuilder login(String username, String ip) {
        return post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"wrong-password\"}")
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                });
    }

    @Test
    void sixthLoginIsTooManyRequestsWithRetryAfterAndNeverReachesAuthentication() throws Exception {
        when(authService.authenticate(any(), any())).thenThrow(new BadCredentialsException("bad"));
        for (int i = 0; i < 5; i++) {
            mvc.perform(login("jane", IP)).andExpect(status().isUnauthorized());
        }

        MvcResult throttled = mvc.perform(login("jane", IP))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.message").value("Too many attempts. Try again later."))
                .andReturn();

        assertThat(Long.parseLong(throttled.getResponse().getHeader("Retry-After"))).isBetween(1L, 900L);
        // Attempts 1..5 only: the throttled one never reached AuthenticationManager / BCrypt.
        verify(authService, times(5)).authenticate(any(), any());
    }

    @Test
    void forwardedHeadersCannotRotateTheClientIp() throws Exception {
        when(authService.authenticate(any(), any())).thenThrow(new BadCredentialsException("bad"));
        for (int i = 0; i < 5; i++) {
            mvc.perform(login("jane", IP).header("X-Forwarded-For", "10.9.9." + i))
                    .andExpect(status().isUnauthorized());
        }

        mvc.perform(login("jane", IP).header("X-Forwarded-For", "10.9.9.99")).andExpect(status().isTooManyRequests());
    }

    @Test
    void throttledResponseIsTheSameForExistingAndUnknownUsernames() throws Exception {
        // "jane" exists (wrong password), "ghost" does not; Spring reports both as bad credentials.
        when(authService.authenticate(any(), any())).thenThrow(new BadCredentialsException("bad"));
        for (int i = 0; i < 5; i++) {
            mvc.perform(login("jane", "198.51.100.1"));
            mvc.perform(login("ghost", "198.51.100.2"));
        }

        MvcResult existing = mvc.perform(login("jane", "198.51.100.1")).andExpect(status().isTooManyRequests())
                .andReturn();
        MvcResult unknown = mvc.perform(login("ghost", "198.51.100.2")).andExpect(status().isTooManyRequests())
                .andReturn();

        assertThat(withoutTimestamp(existing)).isEqualTo(withoutTimestamp(unknown));
        assertThat(existing.getResponse().getHeaderNames()).isEqualTo(unknown.getResponse().getHeaderNames());
        assertThat(existing.getResponse().getContentType()).isEqualTo(unknown.getResponse().getContentType());
    }

    private static JsonNode withoutTimestamp(MvcResult result) throws Exception {
        ObjectNode body = (ObjectNode) JsonMapper.builder().build().readTree(result.getResponse().getContentAsString());
        body.remove("timestamp");
        return body;
    }

    @Test
    void successfulLoginResetsTheUsernameCountersButNotTheIpCounter() throws Exception {
        when(authService.authenticate(any(), any()))
                .thenThrow(new BadCredentialsException("1"), new BadCredentialsException("2"),
                        new BadCredentialsException("3"), new BadCredentialsException("4"))
                .thenReturn(null)
                .thenThrow(new BadCredentialsException("after"));
        for (int i = 0; i < 4; i++) {
            mvc.perform(login("jane", IP)).andExpect(status().isUnauthorized());
        }
        mvc.perform(login("jane", IP)).andExpect(status().isOk());

        // A fresh username+IP window: five more attempts before the next 429.
        for (int i = 0; i < 5; i++) {
            mvc.perform(login("jane", IP)).andExpect(status().isUnauthorized());
        }
        mvc.perform(login("jane", IP)).andExpect(status().isTooManyRequests());
        assertThat(redis.opsForValue().get("auth:throttle:login:ip:" + TokenHasher.sha256Hex(IP))).isEqualTo("11");
    }

    @Test
    void overLongUsernameIsRejectedBeforeThrottlingOrAuthentication() throws Exception {
        mvc.perform(login("a".repeat(51), IP))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));

        verifyNoInteractions(authService);
        assertThat(redis.keys("*")).isEmpty();
    }

    @Test
    void fiftyCharacterUsernamePassesValidation() throws Exception {
        when(authService.authenticate(any(), any())).thenThrow(new BadCredentialsException("bad"));

        mvc.perform(login("a".repeat(50), IP)).andExpect(status().isUnauthorized());

        verify(authService).authenticate(eq(new LoginRequest("a".repeat(50), "wrong-password")), any());
    }

    @Test
    void forgotPasswordStaysGenericAndStopsSendingAfterTheLimit() throws Exception {
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/v1/auth/forgot-password").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"email\":\"jane@example.com\"}"))
                    .andExpect(status().isAccepted())
                    .andExpect(content().string(""));
        }

        verify(passwordResetService, times(3)).createResetToken("jane@example.com");
    }

    @Test
    void resetPasswordIsLimitedPerIp() throws Exception {
        MockHttpServletRequestBuilder reset = post("/api/v1/auth/reset-password")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"t\",\"newPassword\":\"new-password-1\"}")
                .with(request -> {
                    request.setRemoteAddr(IP);
                    return request;
                });
        for (int i = 0; i < 30; i++) {
            mvc.perform(reset).andExpect(status().isOk());
        }

        mvc.perform(reset)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        verify(passwordResetService, times(30)).resetPassword("t", "new-password-1");
    }
}
