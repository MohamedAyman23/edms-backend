package com.almanara.edms.document.engine.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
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
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.web.config.EnableSpringDataWebSupport;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import com.almanara.edms.document.engine.service.BulkRequestLimiter;
import com.almanara.edms.common.config.SecurityConfig;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.web.GlobalExceptionHandler;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.engine.service.ShipmentBulkGenerationService;
import com.almanara.edms.document.selection.ShipmentGenerationAccess;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.AuthenticationUnavailableEntryPoint;
import com.almanara.edms.security.jwt.JwtAuthenticationFilter;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.service.CustomUserDetailsService;
import com.almanara.edms.security.service.TokenBlacklistService;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.BulkOrigin;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;
import com.almanara.edms.shipment.dto.ShipmentBulkRetryFailedRequest;

import jakarta.servlet.Filter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 RA-01/RA-02: {@code POST /api/v1/shipments/{id}/bulk-document-generation/retry-failed} with the real
 * SecurityConfig, JWT filter, method security, {@link GlobalExceptionHandler} and the real
 * {@link ShipmentGenerationAccess}; the data lookups and the orchestrator are mocks. The authorization is that of the
 * bulk request (DEC-05): {@code DOCUMENT_GENERATE} and {@code SHIPMENT_READ} before the shipment is looked up, then the
 * strict table check. The authority sets are plain sets taken from the verified seed; no grant is created or changed.
 */
class ShipmentBulkRetryFailedControllerTest {

    private static final Map<String, String> TABLE_AUTHORITY = Map.of(
            "shipments", "SHIPMENT_READ",
            "containers", "SHIPMENT_READ",
            "customers", "CUSTOMER_READ",
            "consignees", "CONSIGNEE_READ",
            "notify_parties", "NOTIFY_PARTY_READ",
            "loading_ports", "PORT_READ",
            "discharge_ports", "PORT_READ",
            "incoterms", "INCOTERM_READ",
            "shipping_terms", "SHIPPING_TERM_READ");
    private static final DocumentDataResolver RESOLVER = mock(DocumentDataResolver.class);
    private static final DataFetcherService FETCHER = mock(DataFetcherService.class);
    private static final List<String> TABLES = List.copyOf(TABLE_AUTHORITY.keySet());

    private static final Set<String> STRICT_READS = Set.of("SHIPMENT_READ", "CUSTOMER_READ", "CONSIGNEE_READ",
            "NOTIFY_PARTY_READ", "PORT_READ", "INCOTERM_READ", "SHIPPING_TERM_READ");
    private static final Set<String> SALES = Set.of("CUSTOMER_READ", "DOCUMENT_GENERATE");
    private static final Set<String> DOCUMENTATION = Set.of("DOCUMENT_GENERATE", "SHIPMENT_READ");
    private static final Set<String> LOGISTICS = Set.of("CUSTOMER_READ", "SHIPMENT_READ", "SHIPMENT_CREATE",
            "SHIPMENT_UPDATE");
    private static final Set<String> MANAGEMENT = withAll(STRICT_READS, "DOCUMENT_TYPE_READ", "SETTINGS_READ");
    private static final Set<String> ADMINISTRATOR = withAll(STRICT_READS, "DOCUMENT_GENERATE", "DOCUMENT_TYPE_READ",
            "SHIPMENT_CREATE", "SHIPMENT_UPDATE");

    @Configuration
    @EnableWebMvc
    @EnableSpringDataWebSupport
    @EnableWebSecurity
    @Import({ SecurityConfig.class, AuthenticationUnavailableEntryPoint.class, GlobalExceptionHandler.class,
            ShipmentBulkRetryFailedController.class,
            com.almanara.edms.document.engine.service.BulkRequestLimiter.class })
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
        ShipmentGenerationAccess shipmentGenerationAccess() {
            return new ShipmentGenerationAccess(RESOLVER, FETCHER);
        }

        @Bean
        ShipmentBulkGenerationService shipmentBulkGenerationService() {
            return mock(ShipmentBulkGenerationService.class);
        }
    }

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mvc;

    private CustomUserDetailsService users;
    private ShipmentBulkGenerationService service;

    private final UUID shipmentId = UUID.randomUUID();
    private final String path = "/api/v1/shipments/" + shipmentId + "/bulk-document-generation/retry-failed";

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
        service = context.getBean(ShipmentBulkGenerationService.class);
        reset(users, RESOLVER, FETCHER, service);
        when(context.getBean(TokenBlacklistService.class).isBlacklisted(anyString())).thenReturn(false);
        when(RESOLVER.shipmentTableNames(shipmentId)).thenReturn(TABLES);
        when(FETCHER.requiredReadAuthority(anyString()))
                .thenAnswer(inv -> TABLE_AUTHORITY.get(inv.<String>getArgument(0)));
        when(service.retryFailed(any(), any())).thenReturn(response(BulkItemOutcome.REQUEUED));
    }

    // ---- structure ----

    @Test
    void theControllerIsNotTransactional() {
        assertThat(AnnotatedElementUtils.findMergedAnnotation(ShipmentBulkRetryFailedController.class,
                Transactional.class)).isNull();
        for (Method m : ShipmentBulkRetryFailedController.class.getDeclaredMethods()) {
            assertThat(AnnotatedElementUtils.findMergedAnnotation(m, Transactional.class)).as(m.getName()).isNull();
        }
    }


    @Test
    void missingDocumentGenerateGivesTheGeneric403WithoutLookup() throws Exception {
        perform(path, bearer(STRICT_READS), "")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details").isEmpty());

        verify(RESOLVER, never()).shipmentTableNames(any(UUID.class));
        verify(service, never()).retryFailed(any(), any());
    }

    @Test
    void missingShipmentReadGivesTheSame403ForAnExistingAndAnUnknownShipment() throws Exception {
        String token = bearer("DOCUMENT_GENERATE", "CUSTOMER_READ", "PORT_READ");

        String existing = perform(path, token, "").andExpect(status().isForbidden())
                .andReturn().getResponse().getContentAsString();
        UUID unknown = UUID.randomUUID();
        when(RESOLVER.shipmentTableNames(unknown)).thenThrow(new ResourceNotFoundException("unknown"));
        String missing = perform("/api/v1/shipments/" + unknown + "/bulk-document-generation/retry-failed", token, "")
                .andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();

        assertThat(strip(missing)).isEqualTo(strip(existing));
        verify(service, never()).retryFailed(any(), any());
    }

    @Test
    void anAuthorizedCallerGets404ForAnUnknownOrInactiveShipment() throws Exception {
        UUID unknown = UUID.randomUUID();
        when(RESOLVER.shipmentTableNames(unknown)).thenThrow(new ResourceNotFoundException("Shipment not found"));

        perform("/api/v1/shipments/" + unknown + "/bulk-document-generation/retry-failed", bearer(ADMINISTRATOR), "")
                .andExpect(status().isNotFound());

        verify(service, never()).retryFailed(any(), any());
    }

    @Test
    void aMissingTableAuthorityGives403ListingAuthorityNamesOnly() throws Exception {
        String body = perform(path, bearer(DOCUMENTATION), "")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details.length()").value(6))
                .andExpect(jsonPath("$.details[0]").value("CONSIGNEE_READ"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("customers", "consignees", "loading_ports", "notify_parties");
        verify(service, never()).retryFailed(any(), any());
    }

    @Test
    void aContributedTableWithNoRegisteredReadAuthorityGivesTheGeneric403() throws Exception {
        when(RESOLVER.shipmentTableNames(shipmentId)).thenReturn(List.of("shipments", "mystery_table"));
        when(FETCHER.requiredReadAuthority("mystery_table")).thenReturn(null);

        perform(path, bearer(ADMINISTRATOR), "")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details").isEmpty());

        verify(service, never()).retryFailed(any(), any());
    }

    @Test
    void theSeedRoleSetsExceptAdministratorAreRefusedAndAdministratorIsAccepted() throws Exception {
        Map<String, Set<String>> refused = Map.of("SALES", SALES, "DOCUMENTATION", DOCUMENTATION,
                "LOGISTICS", LOGISTICS, "MANAGEMENT", MANAGEMENT);
        for (Map.Entry<String, Set<String>> role : refused.entrySet()) {
            perform(path, bearer(role.getValue()), "").andExpect(status().isForbidden());
        }
        verify(service, never()).retryFailed(any(), any());

        perform(path, bearer(ADMINISTRATOR), "").andExpect(status().isAccepted());
        verify(service, times(1)).retryFailed(shipmentId, null);
    }

    @Test
    void anUnauthenticatedCallerIsRefused() throws Exception {
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("")).andExpect(status().is4xxClientError());

        verify(service, never()).retryFailed(any(), any());
    }

    // ---- body (DEC-15) and status (DEC-02) ----

    @Test
    void theBodyIsOptionalAndAnEmptyObjectCarriesNoOptions() throws Exception {
        perform(path, bearer(ADMINISTRATOR), "").andExpect(status().isAccepted());
        verify(service).retryFailed(shipmentId, null);

        perform(path, bearer(ADMINISTRATOR), "{}").andExpect(status().isAccepted());
        verify(service).retryFailed(shipmentId, new ShipmentBulkRetryFailedRequest(null, null));
    }

    @Test
    void theOptionsInTheBodyReachTheService() throws Exception {
        UUID signature = UUID.randomUUID();

        perform(path, bearer(ADMINISTRATOR), "{\"wantsPdf\":true,\"signatureId\":\"" + signature + "\"}")
                .andExpect(status().isAccepted());

        verify(service).retryFailed(shipmentId, new ShipmentBulkRetryFailedRequest(true, signature));
    }

    @Test
    void aMalformedSignatureIdIs400AndNothingRuns() throws Exception {
        perform(path, bearer(ADMINISTRATOR), "{\"signatureId\":\"not-a-uuid\"}").andExpect(status().isBadRequest());

        verify(service, never()).retryFailed(any(), any());
    }

    @Test
    void aRequeuedItemGives202AndEveryOtherCombinationGives200() throws Exception {
        when(service.retryFailed(any(), any()))
                .thenReturn(response(BulkItemOutcome.REJECTED, BulkItemOutcome.REQUEUED));
        perform(path, bearer(ADMINISTRATOR), "").andExpect(status().isAccepted())
                .andExpect(jsonPath("$.items.length()").value(2));

        for (BulkItemOutcome other : List.of(BulkItemOutcome.IN_PROGRESS, BulkItemOutcome.ALREADY_EXISTS,
                BulkItemOutcome.REJECTED, BulkItemOutcome.FAILED_TO_QUEUE)) {
            when(service.retryFailed(any(), any())).thenReturn(response(other));
            perform(path, bearer(ADMINISTRATOR), "").andExpect(status().isOk());
        }
    }

    @Test
    void aQueuedOutcomeAloneIsNotACauseFor202BecauseThisEndpointNeverCreates() throws Exception {
        when(service.retryFailed(any(), any())).thenReturn(response(BulkItemOutcome.QUEUED));

        perform(path, bearer(ADMINISTRATOR), "").andExpect(status().isOk());
    }

    @Test
    void nothingEligibleIs200WithAnEmptyItemList() throws Exception {
        when(service.retryFailed(any(), any())).thenReturn(response());

        perform(path, bearer(ADMINISTRATOR), "").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    // ---- helpers ----

    private ResultActions perform(String url, String token, String body) throws Exception {
        var request = post(url).header("Authorization", token);
        if (!body.isEmpty()) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request);
    }

    private static String strip(String json) {
        return json.replaceAll("\"timestamp\":\"[^\"]*\",?", "").replaceAll("/bulk-document-generation/retry-failed", "")
                .replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "ID");
    }

    private ShipmentBulkGenerationResponse response(BulkItemOutcome... outcomes) {
        List<ShipmentBulkItemResult> items = new ArrayList<>();
        for (BulkItemOutcome outcome : outcomes) {
            boolean created = outcome == BulkItemOutcome.QUEUED || outcome == BulkItemOutcome.REQUEUED;
            items.add(new ShipmentBulkItemResult(UUID.randomUUID(), "INV", outcome, false,
                    created ? UUID.randomUUID() : null, null, null, null, Instant.now(), null,
                    created ? BulkOrigin.BULK : null, false, List.of(),
                    outcome == BulkItemOutcome.REJECTED ? "DATA_NOT_READABLE" : null));
        }
        return new ShipmentBulkGenerationResponse(shipmentId, items);
    }

    private static Set<String> withAll(Set<String> base, String... more) {
        Set<String> all = new LinkedHashSet<>(base);
        all.addAll(Arrays.asList(more));
        return all;
    }

    private String bearer(String... permissions) {
        return bearer(Set.of(permissions));
    }

    private String bearer(Set<String> permissions) {
        Role role = new Role();
        role.setName("TEST");
        role.setPermissions(permissions.stream().map(name -> {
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

    // ---- bulk request limit (DEC-08b): 503 with Retry-After, after method security and the strict check ----

    /** Takes every permit of the context's limiter, runs the check, then returns them. */
    private void withAllPermitsTaken(ThrowingRunnable check) throws Exception {
        BulkRequestLimiter limiter = context.getBean(BulkRequestLimiter.class);
        List<BulkRequestLimiter.Permit> taken = new java.util.ArrayList<>();
        try {
            for (java.util.Optional<BulkRequestLimiter.Permit> p = limiter.tryAcquire(); p.isPresent();
                    p = limiter.tryAcquire()) {
                taken.add(p.get());
            }
            assertThat(taken).as("default permits").hasSize(4);
            check.run();
        } finally {
            taken.forEach(BulkRequestLimiter.Permit::close);
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    @Test
    void whenEveryBulkPermitIsTakenAnAuthorizedRequestGets503WithRetryAfterAndReachesNoService() throws Exception {
        withAllPermitsTaken(() -> perform(path, bearer(ADMINISTRATOR), "")
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "5"))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.details").isEmpty()));
        verify(service, never()).retryFailed(any(), any());

        perform(path, bearer(ADMINISTRATOR), "").andExpect(status().isAccepted()); // permits returned
    }

    @Test
    void theStrictCheckAndTheShipmentLookupAnswerBeforeTheLimit() throws Exception {
        withAllPermitsTaken(() -> {
            perform(path, bearer(DOCUMENTATION), "").andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.details").isNotEmpty());
            perform(path, bearer(STRICT_READS), "").andExpect(status().isForbidden());
            UUID unknown = UUID.randomUUID();
            when(RESOLVER.shipmentTableNames(unknown)).thenThrow(new ResourceNotFoundException("Shipment not found"));
            perform(path.replace(shipmentId.toString(), unknown.toString()), bearer(ADMINISTRATOR), "")
                    .andExpect(status().isNotFound());
        });
        verify(service, never()).retryFailed(any(), any());
    }

    @Test
    void aPermitIsReturnedWhenTheServiceThrows() throws Exception {
        when(service.retryFailed(any(), any())).thenThrow(new RuntimeException("boom"));
        for (int i = 0; i < 6; i++) { // more requests than permits: each failed one returned its permit
            perform(path, bearer(ADMINISTRATOR), "").andExpect(status().isInternalServerError());
        }
        withAllPermitsTaken(() -> { }); // all four are free again
    }
}
