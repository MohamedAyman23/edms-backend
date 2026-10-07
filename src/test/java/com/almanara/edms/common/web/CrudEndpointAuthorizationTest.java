package com.almanara.edms.common.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.web.config.EnableSpringDataWebSupport;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import com.almanara.edms.common.config.SecurityConfig;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.country.CountryController;
import com.almanara.edms.country.CountryService;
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
 * F1: CRUD endpoints are deny-by-default. With the real SecurityConfig, JWT filter and method security, a handler a
 * controller does not override with its own @PreAuthorize is denied, and the country deleted/purge endpoints require
 * their own permissions instead of being open to any authenticated user.
 */
class CrudEndpointAuthorizationTest {

    @Configuration
    @EnableWebMvc
    @EnableSpringDataWebSupport // Pageable arguments, as Boot configures them in the application
    @EnableWebSecurity
    @Import({ SecurityConfig.class, AuthenticationUnavailableEntryPoint.class, GlobalExceptionHandler.class,
            CountryController.class, UnguardedController.class })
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

        @Bean
        CountryService countryService() {
            return mock(CountryService.class);
        }
    }

    /** A CRUD controller that overrides nothing: every inherited endpoint must be denied. */
    @RestController
    @RequestMapping("/api/v1/test/unguarded")
    static class UnguardedController extends AbstractCrudController<UUID, String, String> {

        @SuppressWarnings("unchecked")
        private final AbstractCrudService<?, UUID, String, String> service = mock(AbstractCrudService.class);

        @Override
        protected AbstractCrudService<?, UUID, String, String> service() {
            return service;
        }
    }

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mvc;

    private CustomUserDetailsService users;
    private CountryService countries;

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
        users = context.getBean(CustomUserDetailsService.class);
        countries = context.getBean(CountryService.class);
        reset(users, countries);
        when(context.getBean(TokenBlacklistService.class).isBlacklisted(anyString())).thenReturn(false);
    }

    @Test
    void countryPurgeIsDeniedWithoutCountryPurge() throws Exception {
        UUID id = UUID.randomUUID();

        mvc.perform(delete("/api/v1/countries/{id}/purge", id).header("Authorization", bearer("COUNTRY_READ",
                "COUNTRY_DELETE")))
                .andExpect(status().isForbidden());

        verify(countries, never()).purge(any());
    }

    @Test
    void countryPurgeSucceedsWithCountryPurge() throws Exception {
        UUID id = UUID.randomUUID();

        mvc.perform(delete("/api/v1/countries/{id}/purge", id).header("Authorization", bearer("COUNTRY_PURGE")))
                .andExpect(status().isNoContent());

        verify(countries).purge(id);
    }

    @Test
    void deletedCountriesRequireCountryViewDeleted() throws Exception {
        mvc.perform(get("/api/v1/countries/deleted").header("Authorization", bearer("COUNTRY_READ")))
                .andExpect(status().isForbidden());
        verify(countries, never()).findAllDeleted(any(), any(), any());

        mvc.perform(get("/api/v1/countries/deleted").header("Authorization", bearer("COUNTRY_VIEW_DELETED")))
                .andExpect(status().isOk());
        verify(countries).findAllDeleted(any(), any(), any());
    }

    @Test
    void overriddenHandlersKeepTheirOwnPermission() throws Exception {
        mvc.perform(get("/api/v1/countries").header("Authorization", bearer("COUNTRY_READ")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/countries").header("Authorization", bearer("COUNTRY_CREATE")))
                .andExpect(status().isForbidden());
    }

    @Test
    void inheritedHandlersAreDeniedEvenWithEveryPermission() throws Exception {
        String everything = bearer("COUNTRY_READ", "COUNTRY_PURGE", "COUNTRY_VIEW_DELETED", "COUNTRY_DELETE");

        mvc.perform(get("/api/v1/test/unguarded").header("Authorization", everything))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/test/unguarded/deleted").header("Authorization", everything))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/test/unguarded/{id}/purge", UUID.randomUUID()).header("Authorization", everything))
                .andExpect(status().isForbidden());
    }

    /** A bearer token for a fresh active user holding exactly these permissions. */
    private String bearer(String... permissions) {
        Role role = new Role();
        role.setName("TEST");
        role.setPermissions(Arrays.stream(permissions).map(name -> {
            Permission p = new Permission();
            p.setName(name);
            return p;
        }).collect(Collectors.toSet()));

        User user = new User();
        user.setId(UUID.randomUUID());
        user.setUsername("user-" + user.getId());
        user.setRoles(Set.of(role));
        AppUserPrincipal principal = AppUserPrincipal.from(user);
        when(users.loadUserById(user.getId())).thenReturn(principal);
        return "Bearer " + context.getBean(JwtService.class).generateAccessToken(principal);
    }
}
