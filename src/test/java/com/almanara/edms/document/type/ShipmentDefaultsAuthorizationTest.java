package com.almanara.edms.document.type;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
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
import java.util.List;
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
import com.almanara.edms.document.type.dto.ShipmentDefaultDetail;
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

import jakarta.servlet.Filter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 DEF/AUTH (T005), with the real SecurityConfig, JWT filter and method security: {@code GET
 * /document-types/shipment-defaults} gives full readiness to {@code DOCUMENT_TYPE_READ}, only id/code/name/ready to
 * {@code DOCUMENT_GENERATE}, and 403 to anyone else; {@code PUT} needs {@code DOCUMENT_TYPE_UPDATE}; the literal path
 * is not taken by {@code /{id}}.
 */
class ShipmentDefaultsAuthorizationTest {

    private static final String PATH = "/api/v1/document-types/shipment-defaults";

    @Configuration
    @EnableWebMvc
    @EnableSpringDataWebSupport
    @EnableWebSecurity
    @Import({ SecurityConfig.class, AuthenticationUnavailableEntryPoint.class, GlobalExceptionHandler.class,
            DocumentTypeController.class })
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
        DocumentTypeService documentTypeService() {
            return mock(DocumentTypeService.class);
        }

        @Bean
        ShipmentDefaultsService shipmentDefaultsService() {
            return mock(ShipmentDefaultsService.class);
        }
    }

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mvc;

    private CustomUserDetailsService users;
    private DocumentTypeService documentTypes;
    private ShipmentDefaultsService defaults;

    private final UUID typeId = UUID.randomUUID();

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
        documentTypes = context.getBean(DocumentTypeService.class);
        defaults = context.getBean(ShipmentDefaultsService.class);
        reset(users, documentTypes, defaults);
        when(context.getBean(TokenBlacklistService.class).isBlacklisted(anyString())).thenReturn(false);
        when(defaults.list(true)).thenReturn(List.of(
                new ShipmentDefaultDetail(typeId, "INV", "Invoice", true, null, List.of("PDF"))));
        when(defaults.list(false)).thenReturn(List.of(new ShipmentDefaultSummary(typeId, "INV", "Invoice", true)));
        when(defaults.replace(any(), eq(true))).thenReturn(List.of(
                new ShipmentDefaultDetail(typeId, "INV", "Invoice", true, null, List.of("PDF"))));
        when(defaults.replace(any(), eq(false))).thenReturn(List.of(
                new ShipmentDefaultSummary(typeId, "INV", "Invoice", true)));
    }

    @Test
    void documentTypeReadGetsFullReadiness() throws Exception {
        mvc.perform(get(PATH).header("Authorization", bearer("DOCUMENT_TYPE_READ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(typeId.toString()))
                .andExpect(jsonPath("$[0].publishedFormats[0]").value("PDF"))
                .andExpect(jsonPath("$[0].reason").doesNotExist());
        verify(defaults).list(true);
    }

    @Test
    void documentGenerateAloneGetsExactlyIdCodeNameAndReady() throws Exception {
        mvc.perform(get(PATH).header("Authorization", bearer("DOCUMENT_GENERATE")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(typeId.toString()))
                .andExpect(jsonPath("$[0].code").value("INV"))
                .andExpect(jsonPath("$[0].name").value("Invoice"))
                .andExpect(jsonPath("$[0].ready").value(true))
                .andExpect(jsonPath("$[0].length()").value(4))
                .andExpect(jsonPath("$[0].publishedFormats").doesNotExist())
                .andExpect(jsonPath("$[0].reason").doesNotExist());
        verify(defaults).list(false);
        verify(defaults, never()).list(true);
    }

    @Test
    void holdingBothGetsFullReadiness() throws Exception {
        mvc.perform(get(PATH).header("Authorization", bearer("DOCUMENT_GENERATE", "DOCUMENT_TYPE_READ")))
                .andExpect(status().isOk());
        verify(defaults).list(true);
    }

    @Test
    void neitherAuthorityIsForbidden() throws Exception {
        mvc.perform(get(PATH).header("Authorization", bearer("SHIPMENT_READ", "DOCUMENT_TYPE_UPDATE")))
                .andExpect(status().isForbidden());
        verify(defaults, never()).list(anyBoolean());
    }

    @Test
    void anonymousIsRejected() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().is4xxClientError());
        verify(defaults, never()).list(anyBoolean());
    }

    @Test
    void putNeedsDocumentTypeUpdate() throws Exception {
        String body = "{\"documentTypeIds\":[\"" + typeId + "\"]}";

        mvc.perform(put(PATH).header("Authorization", bearer("DOCUMENT_TYPE_READ", "DOCUMENT_GENERATE"))
                .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        verify(defaults, never()).replace(any(), anyBoolean());

        mvc.perform(put(PATH).header("Authorization", bearer("DOCUMENT_TYPE_UPDATE"))
                .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        verify(defaults).replace(List.of(typeId), false);
    }

    @Test
    void putReturnsFullReadinessOnlyToACallerWhoAlsoReadsDocumentTypes() throws Exception {
        mvc.perform(put(PATH).header("Authorization", bearer("DOCUMENT_TYPE_UPDATE", "DOCUMENT_TYPE_READ"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"documentTypeIds\":[\"" + typeId + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].publishedFormats[0]").value("PDF"));
        verify(defaults).replace(List.of(typeId), true);
    }

    @Test
    void putRejectsEmptyAndOversizedListsAsBadRequest() throws Exception {
        mvc.perform(put(PATH).header("Authorization", bearer("DOCUMENT_TYPE_UPDATE"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"documentTypeIds\":[]}"))
                .andExpect(status().isBadRequest());
        String fiftyOne = java.util.stream.IntStream.range(0, 51).mapToObj(i -> "\"" + UUID.randomUUID() + "\"")
                .collect(Collectors.joining(","));
        mvc.perform(put(PATH).header("Authorization", bearer("DOCUMENT_TYPE_UPDATE"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"documentTypeIds\":[" + fiftyOne + "]}"))
                .andExpect(status().isBadRequest());
        verify(defaults, never()).replace(any(), anyBoolean());
    }

    @Test
    void theLiteralPathIsNotCapturedByTheIdRoute() throws Exception {
        mvc.perform(get(PATH).header("Authorization", bearer("DOCUMENT_TYPE_READ")))
                .andExpect(status().isOk());
        verify(documentTypes, never()).findById(any());
        verify(defaults).list(true);

        // and the id route still answers for a real id
        mvc.perform(get("/api/v1/document-types/{id}", typeId).header("Authorization", bearer("DOCUMENT_TYPE_READ")))
                .andExpect(status().isOk());
        verify(documentTypes).findById(typeId);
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
