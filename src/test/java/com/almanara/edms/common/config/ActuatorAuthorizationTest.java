package com.almanara.edms.common.config;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.AuthenticationUnavailableEntryPoint;
import com.almanara.edms.security.jwt.JwtAuthenticationFilter;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.service.CustomUserDetailsService;
import com.almanara.edms.security.service.TokenBlacklistService;

import jakarta.servlet.Filter;
import tools.jackson.databind.json.JsonMapper;

/**
 * SEC-01 (replaces F5): the real SecurityConfig and JWT filter chain in front of stub handlers mapped at the actuator
 * paths. Only the status-only health is reachable, anonymously and from loopback only; every other actuator path is
 * denied to every company user, including the holders of SYSTEM_METRICS_READ and of every other permission, because
 * monitoring is Platform Admin only and no platform identity exists yet.
 */
class ActuatorAuthorizationTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({ SecurityConfig.class, AuthenticationUnavailableEntryPoint.class, ActuatorStubController.class })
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
        JwtAuthenticationFilter jwtAuthenticationFilter(JwtService jwt, CustomUserDetailsService users,
                TokenBlacklistService blacklist) {
            return new JwtAuthenticationFilter(jwt, users, blacklist);
        }
    }

    @RestController
    static class ActuatorStubController {
        @GetMapping("/actuator/prometheus")
        String prometheus() {
            return "jvm_memory_used_bytes 1";
        }

        @GetMapping("/actuator/info")
        String info() {
            return "{}";
        }

        @GetMapping("/actuator/health")
        String health() {
            return "{\"status\":\"UP\"}";
        }

        @GetMapping({ "/actuator", "/actuator/health/db", "/actuator/health/liveness", "/actuator/env",
                "/actuator/metrics", "/actuator/health/" })
        String other() {
            return "secret";
        }
    }

    /** Every alternate actuator path: the discovery root, health components, endpoints never exposed, trailing slash. */
    private static final String[] CLOSED_PATHS = { "/actuator/prometheus", "/actuator/info", "/actuator",
            "/actuator/health/db", "/actuator/health/liveness", "/actuator/env", "/actuator/metrics",
            "/actuator/health/" };

    private static final String REMOTE = "203.0.113.7";

    private static RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mvc;

    private CustomUserDetailsService users;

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
        TokenBlacklistService blacklist = context.getBean(TokenBlacklistService.class);
        users = context.getBean(CustomUserDetailsService.class);
        reset(blacklist, users);
        when(blacklist.isBlacklisted(anyString())).thenReturn(false);
    }

    private String tokenFor(String... permissions) {
        Role role = new Role();
        role.setName("TEST_ROLE");
        for (String name : permissions) {
            Permission permission = new Permission();
            permission.setName(name);
            role.getPermissions().add(permission);
        }
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setUsername("user-" + user.getId());
        user.setRoles(Set.of(role));
        AppUserPrincipal principal = AppUserPrincipal.from(user);
        when(users.loadUserById(user.getId())).thenReturn(principal);
        return "Bearer " + context.getBean(JwtService.class).generateAccessToken(principal);
    }

    @Test
    void anonymousCallerCannotReachAnyClosedPathEvenFromLoopback() throws Exception {
        for (String path : CLOSED_PATHS) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized()).andExpect(content().string(""));
            mvc.perform(get(path).with(from(REMOTE))).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void ordinaryUserIsForbiddenOnEveryClosedPath() throws Exception {
        String token = tokenFor("CUSTOMER_READ");
        for (String path : CLOSED_PATHS) {
            mvc.perform(get(path).header("Authorization", token)).andExpect(status().isForbidden());
        }
    }

    @Test
    void userWithNoPermissionsAtAllIsForbidden() throws Exception {
        String token = tokenFor();
        for (String path : CLOSED_PATHS) {
            mvc.perform(get(path).header("Authorization", token)).andExpect(status().isForbidden());
        }
    }

    /** The company-level permission no longer opens monitoring: it is not a Platform Admin gate. */
    @Test
    void holderOfSystemMetricsReadIsForbidden() throws Exception {
        String token = tokenFor("SYSTEM_METRICS_READ");
        for (String path : CLOSED_PATHS) {
            mvc.perform(get(path).header("Authorization", token)).andExpect(status().isForbidden())
                    .andExpect(content().string(org.hamcrest.Matchers.not(
                            org.hamcrest.Matchers.containsString("jvm_"))));
            mvc.perform(get(path).header("Authorization", token).with(from("127.0.0.1")))
                    .andExpect(status().isForbidden());
        }
    }

    /** A Company/Tenant Admin-like role holding every administrative permission is still denied. */
    @Test
    void companyAdministratorHoldingEveryAdminPermissionIsForbidden() throws Exception {
        String token = tokenFor("SYSTEM_METRICS_READ", "ROLE_CREATE", "ROLE_UPDATE", "PERMISSION_UPDATE",
                "SETTINGS_UPDATE", "USER_CREATE", "USER_UPDATE", "SHIPMENT_PURGE");
        for (String path : CLOSED_PATHS) {
            mvc.perform(get(path).header("Authorization", token)).andExpect(status().isForbidden());
        }
    }

    @Test
    void anonymousHealthIsServedFromLoopbackOnly() throws Exception {
        mvc.perform(get("/actuator/health").with(from("127.0.0.1"))).andExpect(status().isOk())
                .andExpect(content().string("{\"status\":\"UP\"}"));
        mvc.perform(get("/actuator/health").with(from("::1"))).andExpect(status().isOk());
        mvc.perform(get("/actuator/health").with(from("0:0:0:0:0:0:0:1"))).andExpect(status().isOk());
    }

    @Test
    void healthFromAnyOtherAddressIsDenied() throws Exception {
        for (String address : new String[] { REMOTE, "10.0.0.5", "172.17.0.1", "192.168.1.10", "fe80::1" }) {
            mvc.perform(get("/actuator/health").with(from(address))).andExpect(status().isUnauthorized());
        }
        String token = tokenFor("SYSTEM_METRICS_READ");
        mvc.perform(get("/actuator/health").header("Authorization", token).with(from(REMOTE)))
                .andExpect(status().isForbidden());
    }

    /** Forwarded headers are never trusted: claiming loopback in them does not open health to a remote peer. */
    @Test
    void forwardedHeadersCannotSpoofLoopback() throws Exception {
        mvc.perform(get("/actuator/health").with(from(REMOTE)).header("X-Forwarded-For", "127.0.0.1")
                .header("X-Real-IP", "127.0.0.1").header("Forwarded", "for=127.0.0.1"))
                .andExpect(status().isUnauthorized());
    }
}
