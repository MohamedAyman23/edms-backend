package com.almanara.edms.shipment.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import com.almanara.edms.common.web.GlobalExceptionHandler;
import com.almanara.edms.document.type.dto.ShipmentDefaultSummary;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.AuthenticationUnavailableEntryPoint;
import com.almanara.edms.security.jwt.JwtAuthenticationFilter;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.service.CustomUserDetailsService;
import com.almanara.edms.security.service.TokenBlacklistService;
import com.almanara.edms.shipment.dto.ShipmentDocumentSelectionResponse;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService.Caller;
import com.almanara.edms.shipment.service.ShipmentService;

import jakarta.servlet.Filter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 SEL/AUTH (T010), with the real SecurityConfig, JWT filter and method security: {@code GET
 * /shipments/{id}/document-selection} needs {@code SHIPMENT_READ}; {@code PUT} and {@code DELETE} need {@code
 * SHIPMENT_UPDATE}; the full reason view goes only to a caller who also holds {@code DOCUMENT_TYPE_READ}; the new
 * routes sit beside {@code /shipments/{id}} without capturing or being captured. No role or permission is granted
 * here: the sets below are plain authority lists, and {@code DOCUMENT_GENERATE} alone opens nothing.
 */
class ShipmentDocumentSelectionAuthorizationTest {

    @Configuration
    @EnableWebMvc
    @EnableSpringDataWebSupport
    @EnableWebSecurity
    @Import({ SecurityConfig.class, AuthenticationUnavailableEntryPoint.class, GlobalExceptionHandler.class,
            ShipmentController.class, ShipmentDocumentSelectionController.class })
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
        ShipmentDocumentSelectionService shipmentDocumentSelectionService() {
            return mock(ShipmentDocumentSelectionService.class);
        }
    }

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mvc;

    private CustomUserDetailsService users;
    private ShipmentService shipmentService;
    private ShipmentDocumentSelectionService selection;

    private final UUID shipmentId = UUID.randomUUID();
    private final UUID typeId = UUID.randomUUID();
    private final String path = "/api/v1/shipments/" + shipmentId + "/document-selection";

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
        selection = context.getBean(ShipmentDocumentSelectionService.class);
        reset(users, shipmentService, selection);
        when(context.getBean(TokenBlacklistService.class).isBlacklisted(anyString())).thenReturn(false);
        ShipmentDocumentSelectionResponse response = new ShipmentDocumentSelectionResponse("SAVED",
                List.of(new ShipmentDefaultSummary(typeId, "INV", "Invoice", true)), true, List.of());
        when(selection.get(any(), any())).thenReturn(response);
        when(selection.replace(any(), any(), any())).thenReturn(response);
    }

    // ---- GET ----

    @Test
    void getNeedsShipmentRead() throws Exception {
        mvc.perform(get(path).header("Authorization", bearer("SHIPMENT_UPDATE", "DOCUMENT_TYPE_READ",
                "DOCUMENT_GENERATE"))).andExpect(status().isForbidden());
        verify(selection, never()).get(any(), any());

        mvc.perform(get(path).header("Authorization", bearer("SHIPMENT_READ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("SAVED"))
                .andExpect(jsonPath("$.documentTypes[0].length()").value(4))
                .andExpect(jsonPath("$.documentTypes[0].reason").doesNotExist())
                .andExpect(jsonPath("$.generationAllowed").value(true));
        verify(selection).get(shipmentId, new Caller(false, false));
    }

    @Test
    void theFullReasonViewNeedsDocumentTypeReadAsWell() throws Exception {
        mvc.perform(get(path).header("Authorization", bearer("SHIPMENT_READ", "DOCUMENT_TYPE_READ")))
                .andExpect(status().isOk());

        verify(selection).get(shipmentId, new Caller(true, false));
    }

    @Test
    void anonymousIsRejected() throws Exception {
        mvc.perform(get(path)).andExpect(status().is4xxClientError());
        mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content(body(typeId)))
                .andExpect(status().is4xxClientError());
        mvc.perform(delete(path)).andExpect(status().is4xxClientError());
        verify(selection, never()).get(any(), any());
        verify(selection, never()).replace(any(), any(), any());
        verify(selection, never()).reset(any());
    }

    @Test
    void theCallersDocumentGenerateAndDocumentTypeReadHoldingsArePassedToTheService() throws Exception {
        mvc.perform(get(path).header("Authorization", bearer("SHIPMENT_READ", "DOCUMENT_GENERATE")))
                .andExpect(status().isOk());
        verify(selection).get(shipmentId, new Caller(false, true));

        mvc.perform(get(path).header("Authorization", bearer("SHIPMENT_READ", "DOCUMENT_GENERATE",
                "DOCUMENT_TYPE_READ"))).andExpect(status().isOk());
        verify(selection).get(shipmentId, new Caller(true, true));
    }

    @Test
    void theVerdictFieldsAreSerializedAsNamesOnly() throws Exception {
        when(selection.get(any(), any())).thenReturn(new ShipmentDocumentSelectionResponse("DEFAULTS",
                List.of(new ShipmentDefaultSummary(typeId, "INV", "Invoice", false)), false,
                List.of("CUSTOMER_READ", "DOCUMENT_GENERATE")));

        mvc.perform(get(path).header("Authorization", bearer("SHIPMENT_READ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("DEFAULTS"))
                .andExpect(jsonPath("$.generationAllowed").value(false))
                .andExpect(jsonPath("$.missingAuthorities[0]").value("CUSTOMER_READ"))
                .andExpect(jsonPath("$.missingAuthorities[1]").value("DOCUMENT_GENERATE"));
    }

    // ---- PUT ----

    @Test
    void putNeedsShipmentUpdate() throws Exception {
        mvc.perform(put(path).header("Authorization", bearer("SHIPMENT_READ", "DOCUMENT_TYPE_UPDATE",
                "DOCUMENT_GENERATE")).contentType(MediaType.APPLICATION_JSON).content(body(typeId)))
                .andExpect(status().isForbidden());
        verify(selection, never()).replace(any(), any(), any());

        mvc.perform(put(path).header("Authorization", bearer("SHIPMENT_UPDATE"))
                .contentType(MediaType.APPLICATION_JSON).content(body(typeId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("SAVED"));
        verify(selection).replace(shipmentId, List.of(typeId), new Caller(false, false));
    }

    @Test
    void putReturnsTheFullViewOnlyToACallerWhoAlsoReadsDocumentTypes() throws Exception {
        mvc.perform(put(path).header("Authorization", bearer("SHIPMENT_UPDATE", "DOCUMENT_TYPE_READ"))
                .contentType(MediaType.APPLICATION_JSON).content(body(typeId)))
                .andExpect(status().isOk());

        verify(selection).replace(shipmentId, List.of(typeId), new Caller(true, false));
    }

    @Test
    void putRejectsEmptyAndOversizedListsAsBadRequest() throws Exception {
        mvc.perform(put(path).header("Authorization", bearer("SHIPMENT_UPDATE"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"documentTypeIds\":[]}"))
                .andExpect(status().isBadRequest());
        String fiftyOne = IntStream.range(0, 51).mapToObj(i -> "\"" + UUID.randomUUID() + "\"")
                .collect(Collectors.joining(","));
        mvc.perform(put(path).header("Authorization", bearer("SHIPMENT_UPDATE"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"documentTypeIds\":[" + fiftyOne + "]}"))
                .andExpect(status().isBadRequest());
        verify(selection, never()).replace(any(), any(), any());
    }

    // ---- DELETE ----

    @Test
    void deleteNeedsShipmentUpdate() throws Exception {
        mvc.perform(delete(path).header("Authorization", bearer("SHIPMENT_READ", "SHIPMENT_DELETE",
                "DOCUMENT_GENERATE"))).andExpect(status().isForbidden());
        verify(selection, never()).reset(any());

        mvc.perform(delete(path).header("Authorization", bearer("SHIPMENT_UPDATE")))
                .andExpect(status().isNoContent());
        verify(selection).reset(shipmentId);
    }

    // ---- routing beside /shipments/{id} ----

    @Test
    void theSelectionRoutesAreNotCapturedByTheShipmentRoutesAndDoNotCaptureThem() throws Exception {
        mvc.perform(get(path).header("Authorization", bearer("SHIPMENT_READ"))).andExpect(status().isOk());
        verify(selection).get(shipmentId, new Caller(false, false));
        verify(shipmentService, never()).findById(any());

        mvc.perform(get("/api/v1/shipments/{id}", shipmentId).header("Authorization", bearer("SHIPMENT_READ")))
                .andExpect(status().isOk());
        verify(shipmentService).findById(shipmentId);
        verify(selection, org.mockito.Mockito.times(1)).get(any(), any()); // still only the selection call
    }

    private static String body(UUID... ids) {
        return "{\"documentTypeIds\":[" + Arrays.stream(ids).map(id -> "\"" + id + "\"")
                .collect(Collectors.joining(",")) + "]}";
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
