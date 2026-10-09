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
 * F5: the real SecurityConfig and JWT filter chain in front of stub handlers mapped at the exact actuator paths.
 * Prometheus and info need SYSTEM_METRICS_READ; health stays public.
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
    void anonymousCallerCannotReadMetricsOrInfo() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized())
                .andExpect(content().string(""));
        mvc.perform(get("/actuator/info")).andExpect(status().isUnauthorized());
    }

    @Test
    void authenticatedCallerWithoutTheMetricsPermissionIsForbidden() throws Exception {
        String token = tokenFor("CUSTOMER_READ");

        mvc.perform(get("/actuator/prometheus").header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/info").header("Authorization", token)).andExpect(status().isForbidden());
    }

    @Test
    void authenticatedCallerWithNoPermissionsAtAllIsForbidden() throws Exception {
        String token = tokenFor();

        mvc.perform(get("/actuator/prometheus").header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/info").header("Authorization", token)).andExpect(status().isForbidden());
    }

    @Test
    void callerHoldingTheMetricsPermissionCanReadMetricsAndInfo() throws Exception {
        String token = tokenFor("SYSTEM_METRICS_READ");

        mvc.perform(get("/actuator/prometheus").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(content().string("jvm_memory_used_bytes 1"));
        mvc.perform(get("/actuator/info").header("Authorization", token)).andExpect(status().isOk());
    }

    @Test
    void healthStaysPublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
