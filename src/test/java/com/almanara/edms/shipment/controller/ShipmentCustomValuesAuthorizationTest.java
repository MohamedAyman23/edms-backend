package com.almanara.edms.shipment.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.web.config.EnableSpringDataWebSupport;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import com.almanara.edms.common.config.SecurityConfig;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.web.GlobalExceptionHandler;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.AuthenticationUnavailableEntryPoint;
import com.almanara.edms.security.jwt.JwtAuthenticationFilter;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.service.CustomUserDetailsService;
import com.almanara.edms.security.service.TokenBlacklistService;
import com.almanara.edms.shipment.service.ShipmentCustomValuesService;
import com.almanara.edms.shipment.service.ShipmentService;

import jakarta.servlet.Filter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 CV (T016), with the real SecurityConfig, JWT filter and method security: {@code GET
 * /shipments/{id}/custom-values} needs {@code SHIPMENT_READ}; {@code PUT} needs {@code SHIPMENT_UPDATE}. The body and
 * the response are a plain JSON object of strings, as for the existing runtime-values endpoint ({@code PUT
 * /documents/{id}/runtime-values}). The controller passes the map to the service untouched: the bounds themselves
 * (100 entries, 100-character keys, 1,000-character values, blank keys, null values) are enforced by the service and
 * tested in {@code ShipmentCustomValuesServiceTest}; here a violation surfaces as the service's 400. No role or
 * permission is granted: the sets below are plain authority lists.
 */
class ShipmentCustomValuesAuthorizationTest {

    @Configuration
    @EnableWebMvc
    @EnableSpringDataWebSupport
    @EnableWebSecurity
    @Import({ SecurityConfig.class, AuthenticationUnavailableEntryPoint.class, GlobalExceptionHandler.class,
            ShipmentController.class, ShipmentCustomValuesController.class })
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
        ShipmentService shipmentService() {
            return mock(ShipmentService.class);
        }

        @Bean
        ShipmentCustomValuesService shipmentCustomValuesService() {
            return mock(ShipmentCustomValuesService.class);
        }
    }

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mvc;

    private CustomUserDetailsService users;
    private ShipmentService shipmentService;
    private ShipmentCustomValuesService customValues;

    private final UUID shipmentId = UUID.randomUUID();
    private final String path = "/api/v1/shipments/" + shipmentId + "/custom-values";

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
        shipmentService = context.getBean(ShipmentService.class);
        customValues = context.getBean(ShipmentCustomValuesService.class);
        reset(users, shipmentService, customValues);
        when(context.getBean(TokenBlacklistService.class).isBlacklisted(anyString())).thenReturn(false);
        when(customValues.get(any())).thenReturn(Map.of("consigneeRef", "ABC-1"));
        when(customValues.replace(any(), any())).thenAnswer(call -> call.getArgument(1));
    }

    // ---- GET ----

    @Test
    void getNeedsShipmentRead() throws Exception {
        mvc.perform(get(path).header("Authorization", bearer("SHIPMENT_UPDATE", "DOCUMENT_GENERATE",
                "DOCUMENT_TYPE_READ"))).andExpect(status().isForbidden());
        verify(customValues, never()).get(any());

        mvc.perform(get(path).header("Authorization", bearer("SHIPMENT_READ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consigneeRef").value("ABC-1"));
        verify(customValues).get(shipmentId);
    }

    @Test
    void getOfAMissingShipmentIsNotFoundForAnAuthorizedCaller() throws Exception {
        when(customValues.get(any())).thenThrow(ResourceNotFoundException.of("Shipment", shipmentId));

        mvc.perform(get(path).header("Authorization", bearer("SHIPMENT_READ"))).andExpect(status().isNotFound());
    }

    // ---- PUT ----

    @Test
    void putNeedsShipmentUpdate() throws Exception {
        mvc.perform(put(path).header("Authorization", bearer("SHIPMENT_READ", "DOCUMENT_UPDATE",
                "DOCUMENT_GENERATE")).contentType(MediaType.APPLICATION_JSON).content("{\"a\":\"1\"}"))
                .andExpect(status().isForbidden());
        verify(customValues, never()).replace(any(), any());

        mvc.perform(put(path).header("Authorization", bearer("SHIPMENT_UPDATE"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"a\":\"1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.a").value("1"));
        verify(customValues).replace(shipmentId, Map.of("a", "1"));
    }

    @Test
    void anonymousCallersAreRejected() throws Exception {
        mvc.perform(get(path)).andExpect(status().is4xxClientError());
        mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content("{\"a\":\"1\"}"))
                .andExpect(status().is4xxClientError());

        verify(customValues, never()).get(any());
        verify(customValues, never()).replace(any(), any());
    }

    @Test
    void anEmptyObjectIsPassedToTheServiceAsAnIntentionalClear() throws Exception {
        mvc.perform(put(path).header("Authorization", bearer("SHIPMENT_UPDATE"))
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk());

        verify(customValues).replace(shipmentId, Map.of());
    }

    @Test
    void theMapReachesTheServiceExactlyAsSentWithoutTrimmingOrDroppingEntries() throws Exception {
        Map<String, String> sent = new LinkedHashMap<>();
        IntStream.range(0, 101).forEach(i -> sent.put("key-" + i, "value-" + i));
        sent.put(" padded key ", "  padded value  ");
        sent.put("k".repeat(101), "v".repeat(1001));
        String json = new tools.jackson.databind.ObjectMapper().writeValueAsString(sent);

        mvc.perform(put(path).header("Authorization", bearer("SHIPMENT_UPDATE"))
                .contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isOk());

        ArgumentCaptor<Map<String, String>> received = ArgumentCaptor.captor();
        verify(customValues).replace(org.mockito.ArgumentMatchers.eq(shipmentId), received.capture());
        org.assertj.core.api.Assertions.assertThat(received.getValue()).isEqualTo(sent);
    }

    @Test
    void aBoundsViolationRejectedByTheServiceIsA400() throws Exception {
        when(customValues.replace(any(), any())).thenThrow(new BadRequestException("Too many custom values."));

        mvc.perform(put(path).header("Authorization", bearer("SHIPMENT_UPDATE"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"a\":\"1\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void putOfAMissingShipmentIsNotFoundForAnAuthorizedCaller() throws Exception {
        when(customValues.replace(any(), any())).thenThrow(ResourceNotFoundException.of("Shipment", shipmentId));

        mvc.perform(put(path).header("Authorization", bearer("SHIPMENT_UPDATE"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"a\":\"1\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void aBodyThatIsNotAJsonObjectOfStringsIsA400AndNeverReachesTheService() throws Exception {
        for (String body : new String[] { "{not json", "[\"a\",\"b\"]", "\"just a string\"", "" }) {
            mvc.perform(put(path).header("Authorization", bearer("SHIPMENT_UPDATE"))
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        verify(customValues, never()).replace(any(), any());
    }

    // ---- routing beside /shipments/{id} ----

    @Test
    void theCustomValuesRoutesAreNotCapturedByTheShipmentRoutesAndDoNotCaptureThem() throws Exception {
        mvc.perform(get(path).header("Authorization", bearer("SHIPMENT_READ"))).andExpect(status().isOk());
        verify(customValues).get(shipmentId);
        verify(shipmentService, never()).findById(any());

        mvc.perform(get("/api/v1/shipments/{id}", shipmentId).header("Authorization", bearer("SHIPMENT_READ")))
                .andExpect(status().isOk());
        verify(shipmentService).findById(shipmentId);
        verify(customValues, org.mockito.Mockito.times(1)).get(any());
    }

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
