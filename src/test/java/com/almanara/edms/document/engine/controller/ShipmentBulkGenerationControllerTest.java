package com.almanara.edms.document.engine.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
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
import java.util.stream.IntStream;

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
import com.almanara.edms.common.exception.BadRequestException;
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
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkItemRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;

import jakarta.servlet.Filter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 US4 / T031: {@code POST /api/v1/shipments/{id}/bulk-document-generation}, with the real SecurityConfig, JWT
 * filter, method security, {@link GlobalExceptionHandler} and the real {@link ShipmentGenerationAccess}; only the
 * data layer behind it ({@link DocumentDataResolver}, {@link DataFetcherService}) and the orchestrator are mocks.
 * <p>
 * Order pinned here: {@code DOCUMENT_GENERATE} and {@code SHIPMENT_READ} (method security, before the shipment is
 * looked up) -&gt; shipment lookup (404) -&gt; strict table check (403) -&gt; orchestrator. Spring binds and validates the
 * request body before method security runs, so a malformed body gets a 400 whatever the caller holds; that is accepted
 * and not part of the no-existence-oracle guarantee, which is tested with well-formed bodies.
 * <p>
 * No role, permission or grant is created or changed: the authority lists below are plain sets taken from the
 * verified seed (spec "Permissions: seed state").
 */
class ShipmentBulkGenerationControllerTest {

    /** The tables a fully populated shipment contributes, with the read authority each one needs. */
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

    // Verified seed role sets (spec "effective seed grants"), restricted to what this endpoint can see.
    private static final Set<String> SALES = Set.of("CUSTOMER_READ", "DOCUMENT_GENERATE");
    private static final Set<String> DOCUMENTATION = Set.of("DOCUMENT_GENERATE", "SHIPMENT_READ");
    private static final Set<String> LOGISTICS = Set.of("CUSTOMER_READ", "SHIPMENT_READ", "SHIPMENT_CREATE",
            "SHIPMENT_UPDATE");
    private static final Set<String> MANAGEMENT = withAll(STRICT_READS, "DOCUMENT_TYPE_READ", "SETTINGS_READ");
    /** ADMINISTRATOR-equivalent: every authority the endpoint needs (V3:224-231 grants it every permission). */
    private static final Set<String> ADMINISTRATOR = withAll(STRICT_READS, "DOCUMENT_GENERATE", "DOCUMENT_TYPE_READ",
            "SHIPMENT_CREATE", "SHIPMENT_UPDATE");

    @Configuration
    @EnableWebMvc
    @EnableSpringDataWebSupport
    @EnableWebSecurity
    @Import({ SecurityConfig.class, AuthenticationUnavailableEntryPoint.class, GlobalExceptionHandler.class,
            ShipmentBulkGenerationController.class,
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

        /** The real check over mocked data lookups (not registered as beans: they carry persistence injection). */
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
    private static final Class<?> controllerClass = ShipmentBulkGenerationController.class;

    private CustomUserDetailsService users;
    private DocumentDataResolver resolver;
    private DataFetcherService fetcher;
    private ShipmentBulkGenerationService service;

    private final UUID shipmentId = UUID.randomUUID();
    private final UUID typeA = UUID.randomUUID();
    private final UUID typeB = UUID.randomUUID();
    private final String path = "/api/v1/shipments/" + shipmentId + "/bulk-document-generation";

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
        resolver = RESOLVER;
        fetcher = FETCHER;
        service = context.getBean(ShipmentBulkGenerationService.class);
        reset(users, resolver, fetcher, service);
        when(context.getBean(TokenBlacklistService.class).isBlacklisted(anyString())).thenReturn(false);
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(TABLES);
        when(fetcher.requiredReadAuthority(anyString()))
                .thenAnswer(inv -> TABLE_AUTHORITY.get(inv.<String>getArgument(0)));
        when(service.generate(any(), any())).thenReturn(response(BulkItemOutcome.QUEUED));
    }

    // ---- structure ----

    @Test
    void theControllerIsNotTransactional() {
        assertThat(AnnotatedElementUtils.findMergedAnnotation(controllerClass, Transactional.class)).isNull();
        for (Method m : controllerClass.getDeclaredMethods()) {
            assertThat(AnnotatedElementUtils.findMergedAnnotation(m, Transactional.class))
                    .as(m.getName()).isNull();
        }
    }

    // ---- authorization order: DOCUMENT_GENERATE, SHIPMENT_READ, lookup, strict check ----

    @Test
    void missingDocumentGenerateGivesTheGeneric403WithoutDetailsOrLookup() throws Exception {
        perform(path, bearer(STRICT_READS), "{}") // every strict read, but not DOCUMENT_GENERATE
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details").isEmpty());

        verifyNothingReachedTheDataLayer();
    }

    @Test
    void missingShipmentReadGivesTheSame403ForAnExistingAndAnUnknownShipment() throws Exception {
        String token = bearer("DOCUMENT_GENERATE", "CUSTOMER_READ", "PORT_READ");

        String existing = perform(path, token, "{}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details").isEmpty()).andReturn().getResponse().getContentAsString();

        UUID unknown = UUID.randomUUID();
        when(resolver.shipmentTableNames(unknown)).thenThrow(new ResourceNotFoundException("unknown"));
        String missing = perform("/api/v1/shipments/" + unknown + "/bulk-document-generation", token, "{}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.details").isEmpty())
                .andReturn().getResponse().getContentAsString();

        assertThat(strip(missing)).isEqualTo(strip(existing));
        verifyNothingReachedTheDataLayer();
    }

    @Test
    void anAuthorizedCallerGets404ForAnUnknownOrInactiveShipment() throws Exception {
        UUID unknown = UUID.randomUUID();
        when(resolver.shipmentTableNames(unknown)).thenThrow(new ResourceNotFoundException("Shipment not found"));

        perform("/api/v1/shipments/" + unknown + "/bulk-document-generation", bearer(ADMINISTRATOR), "{}")
                .andExpect(status().isNotFound());

        verify(service, never()).generate(any(), any());
    }

    @Test
    void aMissingTableAuthorityGives403ListingAuthorityNamesOnly() throws Exception {
        // DOCUMENTATION: DOCUMENT_GENERATE + SHIPMENT_READ, none of the party/port/term reads.
        String body = perform(path, bearer(DOCUMENTATION), "{}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details.length()").value(6))
                .andExpect(jsonPath("$.details[0]").value("CONSIGNEE_READ"))
                .andExpect(jsonPath("$.details[1]").value("CUSTOMER_READ"))
                .andExpect(jsonPath("$.details[2]").value("INCOTERM_READ"))
                .andExpect(jsonPath("$.details[3]").value("NOTIFY_PARTY_READ"))
                .andExpect(jsonPath("$.details[4]").value("PORT_READ"))
                .andExpect(jsonPath("$.details[5]").value("SHIPPING_TERM_READ"))
                .andReturn().getResponse().getContentAsString();

        // names only: no table or data text in the body (the request path is echoed, as for every ApiError)
        assertThat(body).doesNotContain("customers", "consignees", "loading_ports", "notify_parties");
        verify(service, never()).generate(any(), any());
    }

    @Test
    void aContributedTableWithNoRegisteredReadAuthorityGivesTheGeneric403() throws Exception {
        when(resolver.shipmentTableNames(shipmentId)).thenReturn(List.of("shipments", "mystery_table"));
        when(fetcher.requiredReadAuthority("mystery_table")).thenReturn(null);

        perform(path, bearer(ADMINISTRATOR), "{}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details").isEmpty());

        verify(service, never()).generate(any(), any());
    }

    @Test
    void theStrictCheckRunsOncePerRequestBeforeTheOrchestrator() throws Exception {
        perform(path, bearer(ADMINISTRATOR), "{}").andExpect(status().isAccepted());

        verify(resolver, org.mockito.Mockito.times(1)).shipmentTableNames(shipmentId);
        verify(service).generate(shipmentId, new ShipmentBulkGenerationRequest(null));
    }

    // ---- U1 gate: authority matrix from the verified seed role sets ----

    @Test
    void theSeedRoleSetsExceptAdministratorAreRefused() throws Exception {
        Map<String, Set<String>> refused = Map.of("SALES", SALES, "DOCUMENTATION", DOCUMENTATION,
                "LOGISTICS", LOGISTICS, "MANAGEMENT", MANAGEMENT);
        for (Map.Entry<String, Set<String>> role : refused.entrySet()) {
            perform(path, bearer(role.getValue()), "{}")
                    .andExpect(status().isForbidden());
        }
        verify(service, never()).generate(any(), any());
    }

    @Test
    void anAdministratorEquivalentSetIsAccepted() throws Exception {
        perform(path, bearer(ADMINISTRATOR), "{}").andExpect(status().isAccepted());

        verify(service).generate(shipmentId, new ShipmentBulkGenerationRequest(null));
    }

    @Test
    void theMatrixRefusalReasonsAreTheDocumentedOnes() throws Exception {
        // SALES lacks SHIPMENT_READ and MANAGEMENT lacks DOCUMENT_GENERATE: the generic 403, no details.
        perform(path, bearer(SALES), "{}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details").isEmpty());
        perform(path, bearer(MANAGEMENT), "{}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details").isEmpty());
        // LOGISTICS lacks DOCUMENT_GENERATE: generic as well, even though it holds SHIPMENT_READ.
        perform(path, bearer(LOGISTICS), "{}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details").isEmpty());
        // DOCUMENTATION passes method security and fails the strict check, naming authorities.
        perform(path, bearer(DOCUMENTATION), "{}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.details").isArray());
    }

    @Test
    void anonymousIsRejected() throws Exception {
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        verifyNothingReachedTheDataLayer();
    }

    // ---- request validation (Spring validates the body before method security: accepted) ----

    @Test
    void anEmptyItemListIsABadRequest() throws Exception {
        perform(path, bearer(ADMINISTRATOR), "{\"items\":[]}").andExpect(status().isBadRequest());
        verify(service, never()).generate(any(), any());
    }

    @Test
    void moreThanFiftyItemsIsABadRequest() throws Exception {
        String items = IntStream.range(0, 51).mapToObj(i -> item(UUID.randomUUID()))
                .collect(Collectors.joining(","));

        perform(path, bearer(ADMINISTRATOR), "{\"items\":[" + items + "]}").andExpect(status().isBadRequest());
        verify(service, never()).generate(any(), any());
    }

    @Test
    void exactlyFiftyItemsIsAccepted() throws Exception {
        String items = IntStream.range(0, 50).mapToObj(i -> item(UUID.randomUUID()))
                .collect(Collectors.joining(","));

        perform(path, bearer(ADMINISTRATOR), "{\"items\":[" + items + "]}").andExpect(status().isAccepted());
    }

    @Test
    void duplicateDocumentTypeIdsAreABadRequest() throws Exception {
        perform(path, bearer(ADMINISTRATOR), "{\"items\":[" + item(typeA) + "," + item(typeA) + "]}")
                .andExpect(status().isBadRequest());
        verify(service, never()).generate(any(), any());
    }

    @Test
    void aNullItemOrAMissingTypeIdIsABadRequest() throws Exception {
        perform(path, bearer(ADMINISTRATOR), "{\"items\":[null]}").andExpect(status().isBadRequest());
        perform(path, bearer(ADMINISTRATOR), "{\"items\":[{\"format\":\"EXCEL\"}]}")
                .andExpect(status().isBadRequest());
        verify(service, never()).generate(any(), any());
    }

    @Test
    void anEmptyEffectiveSelectionIsABadRequestWithNoItemsInTheBody() throws Exception {
        when(service.generate(any(), any())).thenThrow(new BadRequestException("Select at least one document type."));

        perform(path, bearer(ADMINISTRATOR), "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.items").doesNotExist());
    }

    @Test
    void anAbsentBodyIsABadRequest() throws Exception {
        mvc.perform(post(path).header("Authorization", bearer(ADMINISTRATOR)))
                .andExpect(status().isBadRequest());

        verify(service, never()).generate(any(), any());
    }

    @Test
    void theRequestItemsReachTheOrchestratorUnchanged() throws Exception {
        perform(path, bearer(ADMINISTRATOR), "{\"items\":[" + item(typeA) + "," + item(typeB) + "]}")
                .andExpect(status().isAccepted());

        verify(service).generate(shipmentId, new ShipmentBulkGenerationRequest(List.of(
                new ShipmentBulkItemRequest(typeA, null, null, null, null, null),
                new ShipmentBulkItemRequest(typeB, null, null, null, null, null))));
    }

    // ---- 202 versus 200 ----

    @Test
    void accepted202WhenAnyItemIsQueuedOrRequeued() throws Exception {
        for (BulkItemOutcome queued : List.of(BulkItemOutcome.QUEUED, BulkItemOutcome.REQUEUED)) {
            when(service.generate(any(), any())).thenReturn(response(BulkItemOutcome.REJECTED, queued));

            perform(path, bearer(ADMINISTRATOR), "{}")
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.shipmentId").value(shipmentId.toString()))
                    .andExpect(jsonPath("$.items.length()").value(2))
                    .andExpect(jsonPath("$.items[1].outcome").value(queued.name()));
        }
    }

    @Test
    void ok200WhenNoItemIsQueuedOrRequeued() throws Exception {
        List<List<BulkItemOutcome>> cases = List.of(
                List.of(BulkItemOutcome.ALREADY_EXISTS),
                List.of(BulkItemOutcome.IN_PROGRESS, BulkItemOutcome.ALREADY_EXISTS),
                List.of(BulkItemOutcome.FAILED_TO_QUEUE),
                List.of(BulkItemOutcome.REJECTED, BulkItemOutcome.IN_PROGRESS, BulkItemOutcome.FAILED_TO_QUEUE));
        for (List<BulkItemOutcome> outcomes : cases) {
            when(service.generate(any(), any()))
                    .thenReturn(response(outcomes.toArray(BulkItemOutcome[]::new)));

            perform(path, bearer(ADMINISTRATOR), "{}").andExpect(status().isOk());
        }
    }

    @Test
    void aPerItemRejectionIsReportedInTheBodyNotAs403() throws Exception {
        when(service.generate(any(), any())).thenReturn(response(BulkItemOutcome.REJECTED));

        perform(path, bearer(ADMINISTRATOR), "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].outcome").value("REJECTED"))
                .andExpect(jsonPath("$.items[0].reason").value("DATA_NOT_READABLE"));
    }

    // ---- helpers ----

    private ResultActions perform(String url, String token, String body) throws Exception {
        return mvc.perform(post(url).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void verifyNothingReachedTheDataLayer() {
        verify(resolver, never()).shipmentTableNames(any(UUID.class));
        verify(service, never()).generate(any(), any());
    }

    private static String strip(String json) {
        return json.replaceAll("\"timestamp\":\"[^\"]*\",?", "").replaceAll("/bulk-document-generation", "")
                .replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "ID");
    }

    private static String item(UUID typeId) {
        return "{\"documentTypeId\":\"" + typeId + "\"}";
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
        withAllPermitsTaken(() -> perform(path, bearer(ADMINISTRATOR), "{}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "5"))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.details").isEmpty()));
        verify(service, never()).generate(any(), any());

        perform(path, bearer(ADMINISTRATOR), "{}").andExpect(status().isAccepted()); // permits returned
    }

    @Test
    void theStrictCheckAndTheShipmentLookupAnswerBeforeTheLimit() throws Exception {
        withAllPermitsTaken(() -> {
            perform(path, bearer(DOCUMENTATION), "{}").andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.details").isNotEmpty());
            perform(path, bearer(STRICT_READS), "{}").andExpect(status().isForbidden());
            UUID unknown = UUID.randomUUID();
            when(resolver.shipmentTableNames(unknown)).thenThrow(new ResourceNotFoundException("Shipment not found"));
            perform(path.replace(shipmentId.toString(), unknown.toString()), bearer(ADMINISTRATOR), "{}")
                    .andExpect(status().isNotFound());
        });
        verify(service, never()).generate(any(), any());
    }

    @Test
    void aPermitIsReturnedWhenTheServiceThrows() throws Exception {
        when(service.generate(any(), any())).thenThrow(new RuntimeException("boom"));
        for (int i = 0; i < 6; i++) { // more requests than permits: each failed one returned its permit
            perform(path, bearer(ADMINISTRATOR), "{}").andExpect(status().isInternalServerError());
        }
        withAllPermitsTaken(() -> { }); // all four are free again
    }
}
