package com.almanara.edms.document.engine.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.config.BeanDefinition;
import org.junit.jupiter.api.Assumptions;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Caching;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.type.filter.RegexPatternTypeFilter;
import org.springframework.data.web.config.EnableSpringDataWebSupport;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import com.almanara.edms.common.config.SecurityConfig;
import com.almanara.edms.common.web.GlobalExceptionHandler;
import com.almanara.edms.document.engine.service.ShipmentBulkGenerationService;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.generated.entity.GenerationStatus;
import com.almanara.edms.document.selection.ShipmentGenerationAccess;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.AuthenticationUnavailableEntryPoint;
import com.almanara.edms.security.jwt.JwtAuthenticationFilter;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.service.CustomUserDetailsService;
import com.almanara.edms.security.service.TokenBlacklistService;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.Filter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 REC / T033 (red phase): {@code GET /api/v1/shipments/{shipmentId}/bulk-document-generation}, the
 * read-only, uncached reconciliation view, with the real SecurityConfig, JWT filter, method security and
 * {@link GlobalExceptionHandler}.
 * <p>
 * <b>What this proves and what it does not.</b> The data layer is two plain Mockito repositories with exactly two
 * stubbed reads: {@code GeneratedDocumentRepository.findByShipmentIdAndActiveTrue(shipmentId)} and
 * {@code ShipmentRepository.findPlainById(id)}; every other repository method answers Mockito's default, so a
 * different read path fails loudly. Hence:
 * <ul>
 * <li>The type filter, the CANCELLED exclusion and the precedence are applied by the implementation on what the stub
 * returns (all active documents of the shipment). They are NOT proof of what a real SQL query returns; a dedicated
 * query (T034 may add one) needs its stub updated here and a real-database test.</li>
 * <li>"No write" is checked as <i>no write-named call on the two mocked repositories</i>, and by the context holding
 * no numbering, audit, outbox or cache beans (a read service that needs one fails to start). This is NOT proof of
 * database-level read-only behaviour (no transaction, flush or trigger is exercised).</li>
 * <li>"Current, not stale" is checked only as: two calls see two different repository states, and no reconciliation
 * component carries a cache annotation. It is NOT proof that a warm shipment cache cannot serve stale data; that
 * needs a real Spring cache and database (UNPROVEN here; see the follow-up task proposed in the review).</li>
 * </ul>
 * <p>
 * <b>Proposed API choices, not verified requirements.</b> The spec (REC) lists {@code shipmentId}, {@code generatedAt}
 * and "per document type" fields but does not name the array: {@code items} (as in the POST response) and the
 * per-element {@code documentTypeId} are this test's proposal. Likewise the fixed failure reason's text is not
 * pinned, only that it is non-blank, constant and free of the stored error.
 * <p>
 * Reconciliation components are discovered by name ({@code *Reconciliation*} under {@code document.engine.service}
 * and {@code document.engine.controller}) because they do not exist yet; the GET itself may live on the existing
 * {@link ShipmentBulkGenerationController}.
 */
class BulkGenerationReconciliationTest {

    private static final String FIXED_ERROR_TEXT = "NullPointerException at com.secret.Internal.render(Internal.java:42)";
    private static final String STORED_ERROR_B = "some other internal failure: java.sql.SQLException secret-table";

    // ---- simulated data layer ----

    /** Documents the document repository "contains"; the tests fill it. */
    private static final List<GeneratedDocument> STORE = new CopyOnWriteArrayList<>();
    private static final UUID KNOWN_SHIPMENT = UUID.randomUUID();
    private static final UUID INACTIVE_SHIPMENT = UUID.randomUUID();

    private static final Set<String> WRITE_PREFIXES = Set.of("save", "delete", "remove", "update", "mark", "archive",
            "flush", "persist", "insert", "merge");

    /**
     * Plain mocks: only the two intended reads are stubbed (see {@link #setUp()}); any other repository method
     * answers Mockito's default (empty list / empty Optional / false), so an implementation that reads through a
     * different method gets no data and fails loudly instead of being served by a catch-all answer.
     */
    private static final GeneratedDocumentRepository DOCUMENTS = mock(GeneratedDocumentRepository.class);
    private static final ShipmentRepository SHIPMENTS = mock(ShipmentRepository.class);

    private static Shipment shipment(UUID id, boolean active) {
        Shipment shipment = new Shipment();
        shipment.setId(id);
        shipment.setActive(active);
        return shipment;
    }

    private static List<String> callsOn(Object mock) {
        return Mockito.mockingDetails(mock).getInvocations().stream().map(i -> i.getMethod().getName()).toList();
    }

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

        /** Dependencies of the existing POST controller; the reconciliation GET must not use them. */
        @Bean
        ShipmentBulkGenerationService shipmentBulkGenerationService() {
            return mock(ShipmentBulkGenerationService.class);
        }

        @Bean
        ShipmentGenerationAccess shipmentGenerationAccess() {
            return mock(ShipmentGenerationAccess.class);
        }

        @Bean
        GeneratedDocumentRepository generatedDocumentRepository() {
            return DOCUMENTS;
        }

        @Bean
        ShipmentRepository shipmentRepository() {
            return SHIPMENTS;
        }
    }

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mvc;
    private static List<Class<?>> reconciliationComponents;

    private CustomUserDetailsService users;

    private final String path = "/api/v1/shipments/" + KNOWN_SHIPMENT + "/bulk-document-generation";
    private final DocumentType invoice = type("INV");
    private final DocumentType packing = type("PL");
    private final DocumentType origin = type("CO");

    @BeforeAll
    static void startContext() throws Exception {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("test", Map.of("app.cors.allowed-origins", "http://localhost")));
        context.register(TestConfig.class);
        reconciliationComponents = findReconciliationComponents();
        reconciliationComponents.forEach(context::register);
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
        STORE.clear();
        Mockito.reset(DOCUMENTS);
        Mockito.reset(SHIPMENTS);
        // The intended reads. The document read is the existing "active documents of the shipment" query (which the
        // real repository restricts to active rows in SQL); the type filter, the CANCELLED exclusion and the
        // precedence are the implementation's job here. If T034 adds a dedicated repository query (for example one
        // that fetches the document type), update this stub with it: that change is then visible in review.
        when(DOCUMENTS.findByShipmentIdAndActiveTrue(KNOWN_SHIPMENT))
                .thenAnswer(inv -> STORE.stream().filter(GeneratedDocument::isActive).toList());
        // The existing lightweight shipment read (no documents graph, no lock); the implementation checks isActive.
        when(SHIPMENTS.findPlainById(KNOWN_SHIPMENT)).thenReturn(Optional.of(shipment(KNOWN_SHIPMENT, true)));
        when(SHIPMENTS.findPlainById(INACTIVE_SHIPMENT)).thenReturn(Optional.of(shipment(INACTIVE_SHIPMENT, false)));
        users = context.getBean(CustomUserDetailsService.class);
        Mockito.reset(users);
        when(context.getBean(TokenBlacklistService.class).isBlacklisted(anyString())).thenReturn(false);
    }

    private static List<Class<?>> findReconciliationComponents() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new RegexPatternTypeFilter(java.util.regex.Pattern.compile(".*Reconciliation.*")));
        List<Class<?>> found = new ArrayList<>();
        for (String pkg : List.of("com.almanara.edms.document.engine.service",
                "com.almanara.edms.document.engine.controller")) {
            for (BeanDefinition bd : scanner.findCandidateComponents(pkg)) {
                if (bd.getBeanClassName().contains("Test")) {
                    continue; // test classes on the classpath (this one and its nested helpers)
                }
                found.add(Class.forName(bd.getBeanClassName()));
            }
        }
        return found;
    }

    // ---- structure: the red-phase anchor and the "uncached, read-only" annotations ----

    @Test
    void aReconciliationReadServiceExistsInTheEngineServicePackage() {
        assertThat(reconciliationComponents).extracting(Class::getName)
                .anyMatch(n -> n.startsWith("com.almanara.edms.document.engine.service."));
    }

    /** The detector itself must work, or the two tests below could pass for the wrong reason. */
    @Test
    void theCacheAnnotationDetectorFlagsCachedAndCacheEvictingMembers() {
        assertThat(cacheAnnotationsOn(Cached.class)).containsExactlyInAnyOrder("Cached#cachedRead:Cacheable",
                "Cached#evicting:CacheEvict", "Cached#putting:CachePut");
        assertThat(cacheAnnotationsOn(Plain.class)).isEmpty();
    }

    /** The existing controller hosts the POST and may host the GET: never cached either way. */
    @Test
    void theBulkControllerCarriesNoCacheAnnotation() {
        assertThat(cacheAnnotationsOn(ShipmentBulkGenerationController.class)).isEmpty();
    }

    /**
     * Red phase: while no reconciliation component exists this test is SKIPPED (not passed): "not implemented yet"
     * is not "compliant". {@link #aReconciliationReadServiceExistsInTheEngineServicePackage()} is the test that
     * fails until T034; once components exist, none may be cached or cache-evicting.
     */
    @Test
    void noReconciliationComponentIsCachedOrCacheEvicting() {
        Assumptions.assumeTrue(!reconciliationComponents.isEmpty(),
                "No *Reconciliation* component exists yet (T034 not implemented): nothing to check");
        for (Class<?> type : reconciliationComponents) {
            assertThat(cacheAnnotationsOn(type)).as(type.getName()).isEmpty();
        }
    }

    private static List<String> cacheAnnotationsOn(Class<?> type) {
        List<String> found = new ArrayList<>();
        String name = type.getSimpleName();
        for (Class<? extends java.lang.annotation.Annotation> annotation : List.of(Cacheable.class, CachePut.class,
                CacheEvict.class, Caching.class)) {
            if (AnnotatedElementUtils.findMergedAnnotation(type, annotation) != null) {
                found.add(name + ":" + annotation.getSimpleName());
            }
            for (var m : type.getDeclaredMethods()) {
                if (AnnotatedElementUtils.findMergedAnnotation(m, annotation) != null) {
                    found.add(name + "#" + m.getName() + ":" + annotation.getSimpleName());
                }
            }
        }
        return found;
    }

    static class Cached {
        @Cacheable("x")
        String cachedRead() {
            return "";
        }

        @CacheEvict(value = "x", allEntries = true)
        void evicting() {
        }

        @CachePut("x")
        String putting() {
            return "";
        }
    }

    static class Plain {
        String read() {
            return "";
        }
    }

    // ---- authorization: both authorities before any lookup ----

    @Test
    void shipmentReadAndDocumentReadAreBothRequiredBeforeAnyLookup() throws Exception {
        STORE.add(document(invoice, DocumentStatus.COMPLETED, GenerationStatus.COMPLETED, 1, false, 1));

        getWith(path, bearer("DOCUMENT_READ")).andExpect(status().isForbidden());
        getWith(path, bearer("SHIPMENT_READ")).andExpect(status().isForbidden());
        getWith(path, bearer("DOCUMENT_GENERATE", "SHIPMENT_UPDATE")).andExpect(status().isForbidden());

        assertThat(callsOn(SHIPMENTS)).isEmpty();
        assertThat(callsOn(DOCUMENTS)).isEmpty();
    }

    @Test
    void aCallerWithoutBothAuthoritiesGetsTheSame403ForAnExistingAndAnUnknownShipment() throws Exception {
        String token = bearer("SHIPMENT_READ");
        String existing = getWith(path, token).andExpect(status().isForbidden())
                .andReturn().getResponse().getContentAsString();
        String unknown = getWith("/api/v1/shipments/" + UUID.randomUUID() + "/bulk-document-generation", token)
                .andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();

        assertThat(normalize(unknown)).isEqualTo(normalize(existing));
        assertThat(callsOn(SHIPMENTS)).isEmpty();
    }

    @Test
    void anonymousIsRejectedWith401() throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        assertThat(callsOn(SHIPMENTS)).isEmpty();
        assertThat(callsOn(DOCUMENTS)).isEmpty();
    }

    @Test
    void anUnknownOrInactiveShipmentIs404ForAnAuthorizedCaller() throws Exception {
        String token = bearer("SHIPMENT_READ", "DOCUMENT_READ");

        getWith("/api/v1/shipments/" + UUID.randomUUID() + "/bulk-document-generation", token)
                .andExpect(status().isNotFound());
        getWith("/api/v1/shipments/" + INACTIVE_SHIPMENT + "/bulk-document-generation", token)
                .andExpect(status().isNotFound());
    }

    @Test
    void theShipmentIsCheckedWithALightweightLookupNotTheGraphOrTheLock() throws Exception {
        getWith(path, readerToken()).andExpect(status().isOk());

        // exactly the lightweight read: no graph load (findById), no lock (findByIdForUpdate), nothing else
        assertThat(callsOn(SHIPMENTS)).isNotEmpty().containsOnly("findPlainById");
    }

    // ---- content ----

    @Test
    void anAuthorizedCallerSeesTheShipmentIdAndAGeneratedAt() throws Exception {
        getWith(path, readerToken())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipmentId").value(KNOWN_SHIPMENT.toString()))
                .andExpect(jsonPath("$.generatedAt").isNotEmpty())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void documentsCreatedBeforeTheLatestRequestAppearWithOriginCreatedAtAndCreatedBy() throws Exception {
        GeneratedDocument manual = document(invoice, DocumentStatus.COMPLETED, GenerationStatus.COMPLETED, 1, false, 5);
        manual.setCreatedBy("alice");
        GeneratedDocument bulk = document(packing, DocumentStatus.PROCESSING, GenerationStatus.QUEUED, 1, true, 0);
        bulk.setCreatedBy("bob");
        STORE.addAll(List.of(manual, bulk));

        Map<String, Object> manualItem = item(readerBody(), invoice);
        assertThat(manualItem).containsEntry("origin", "OTHER").containsEntry("createdBy", "alice")
                .containsEntry("documentId", manual.getId().toString())
                .containsEntry("documentNumber", manual.getDocumentNumber())
                .containsEntry("documentStatus", "COMPLETED").containsEntry("generationStatus", "COMPLETED")
                .containsEntry("attempt", 1);
        assertThat(manualItem.get("createdAt")).isNotNull();

        Map<String, Object> bulkItem = item(readerBody(), packing);
        assertThat(bulkItem).containsEntry("origin", "BULK").containsEntry("createdBy", "bob")
                .containsEntry("documentStatus", "PROCESSING").containsEntry("generationStatus", "QUEUED");
    }

    @Test
    void oneEntryPerDocumentTypeFollowingTheDuplicatePrecedence() throws Exception {
        // PROCESSING beats everything, even a newer COMPLETED one.
        GeneratedDocument processing = document(invoice, DocumentStatus.PROCESSING, GenerationStatus.GENERATING, 1,
                true, 30);
        GeneratedDocument newerCompleted = document(invoice, DocumentStatus.COMPLETED, GenerationStatus.COMPLETED, 1,
                true, 10);
        // Otherwise the most recent non-FAILED one beats a newer FAILED one.
        GeneratedDocument olderDraft = document(packing, DocumentStatus.DRAFT, GenerationStatus.PENDING, 0, false, 40);
        GeneratedDocument newestDraft = document(packing, DocumentStatus.DRAFT, GenerationStatus.PENDING, 0, false, 20);
        GeneratedDocument newerFailed = document(packing, DocumentStatus.FAILED, GenerationStatus.FAILED, 3, true, 5);
        // Only FAILED ones: the most recent.
        GeneratedDocument olderFailed = document(origin, DocumentStatus.FAILED, GenerationStatus.FAILED, 2, true, 50);
        GeneratedDocument newestFailed = document(origin, DocumentStatus.FAILED, GenerationStatus.FAILED, 1, true, 15);
        STORE.addAll(List.of(processing, newerCompleted, olderDraft, newestDraft, newerFailed, olderFailed,
                newestFailed));

        String body = readerBody();

        assertThat((List<?>) JsonPath.read(body, "$.items")).hasSize(3);
        Map<String, Object> inv = item(body, invoice);
        assertThat(inv).containsEntry("documentId", processing.getId().toString()).containsEntry("documentsOfType", 2);
        Map<String, Object> pl = item(body, packing);
        assertThat(pl).containsEntry("documentId", newestDraft.getId().toString()).containsEntry("documentsOfType", 3);
        Map<String, Object> co = item(body, origin);
        assertThat(co).containsEntry("documentId", newestFailed.getId().toString())
                .containsEntry("documentsOfType", 2);
    }

    @Test
    void cancelledAndInactiveDocumentsAreIgnored() throws Exception {
        GeneratedDocument cancelled = document(invoice, DocumentStatus.CANCELLED, GenerationStatus.COMPLETED, 1, true, 5);
        GeneratedDocument inactive = document(packing, DocumentStatus.COMPLETED, GenerationStatus.COMPLETED, 1, true, 5);
        inactive.setActive(false);
        GeneratedDocument live = document(origin, DocumentStatus.COMPLETED, GenerationStatus.COMPLETED, 1, true, 5);
        STORE.addAll(List.of(cancelled, inactive, live));

        String body = readerBody();

        assertThat((List<?>) JsonPath.read(body, "$.items")).hasSize(1);
        assertThat(item(body, origin)).containsEntry("documentId", live.getId().toString())
                .containsEntry("documentsOfType", 1);
    }

    // ---- failure reason ----

    @Test
    void aFailedDocumentShowsOnlyAFixedGenericReasonNeverTheStoredError() throws Exception {
        GeneratedDocument failedA = document(invoice, DocumentStatus.FAILED, GenerationStatus.FAILED, 3, true, 5);
        failedA.setGenerationError(FIXED_ERROR_TEXT);
        GeneratedDocument failedB = document(packing, DocumentStatus.FAILED, GenerationStatus.FAILED, 1, true, 5);
        failedB.setGenerationError(STORED_ERROR_B);
        STORE.addAll(List.of(failedA, failedB));

        String raw = getWith(path, readerToken()).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();

        Map<String, Object> a = item(raw, invoice);
        Map<String, Object> b = item(raw, packing);
        assertThat(a).containsEntry("failed", true).containsEntry("generationStatus", "FAILED")
                .containsEntry("attempt", 3);
        String reasonA = failureReasonOf(a);
        String reasonB = failureReasonOf(b);
        assertThat(reasonA).isEqualTo(reasonB); // fixed, not per-document
        assertThat(reasonA).doesNotContain("NullPointerException", "com.secret", "SQLException", "secret-table");
        assertThat(raw).doesNotContain(FIXED_ERROR_TEXT, STORED_ERROR_B, "NullPointerException", "com.secret",
                "SQLException", "secret-table", "generationError");
    }

    @Test
    void failedMeansGenerationStatusFailedAndOnlyThenIsAReasonShown() throws Exception {
        // The document status is FAILED but generation is not, and vice versa.
        GeneratedDocument docFailedOnly = document(invoice, DocumentStatus.FAILED, GenerationStatus.QUEUED, 1, true, 5);
        GeneratedDocument genFailedOnly = document(packing, DocumentStatus.PROCESSING, GenerationStatus.FAILED, 2,
                true, 5);
        GeneratedDocument ok = document(origin, DocumentStatus.COMPLETED, GenerationStatus.COMPLETED, 1, true, 5);
        STORE.addAll(List.of(docFailedOnly, genFailedOnly, ok));

        String body = readerBody();

        assertThat(item(body, invoice)).containsEntry("failed", false);
        assertThat(item(body, invoice)).doesNotContainKey("failureReason");
        assertThat(item(body, packing)).containsEntry("failed", true);
        assertThat(failureReasonOf(item(body, packing))).doesNotContain("null");
        assertThat(item(body, origin)).containsEntry("failed", false);
        assertThat(item(body, origin)).doesNotContainKey("failureReason");
    }

    // ---- filter ----

    @Test
    void theDocumentTypeIdFilterNarrowsTheResultAndAcceptsRepeatedValues() throws Exception {
        STORE.addAll(List.of(
                document(invoice, DocumentStatus.COMPLETED, GenerationStatus.COMPLETED, 1, true, 5),
                document(packing, DocumentStatus.COMPLETED, GenerationStatus.COMPLETED, 1, true, 5),
                document(origin, DocumentStatus.COMPLETED, GenerationStatus.COMPLETED, 1, true, 5)));

        String one = getWith(path, readerToken(), invoice.getId().toString()).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat((List<?>) JsonPath.read(one, "$.items")).hasSize(1);
        assertThat(item(one, invoice)).isNotNull();

        String two = getWith(path, readerToken(), invoice.getId().toString(), origin.getId().toString())
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((List<?>) JsonPath.read(two, "$.items")).hasSize(2);
        assertThat(item(two, invoice)).isNotNull();
        assertThat(item(two, origin)).isNotNull();
    }

    @Test
    void repeatedFilterValuesAreDeduplicatedNotRejected() throws Exception {
        STORE.add(document(invoice, DocumentStatus.COMPLETED, GenerationStatus.COMPLETED, 1, true, 5));
        String id = invoice.getId().toString();

        String body = getWith(path, readerToken(), id, id, id).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();

        assertThat((List<?>) JsonPath.read(body, "$.items")).hasSize(1);
    }

    @Test
    void fiftySubmittedFilterValuesAreAcceptedAndFiftyOneIsABadRequest() throws Exception {
        String[] fifty = IntStream.range(0, 50).mapToObj(i -> UUID.randomUUID().toString()).toArray(String[]::new);
        getWith(path, readerToken(), fifty).andExpect(status().isOk());

        String[] fiftyOne = IntStream.range(0, 51).mapToObj(i -> UUID.randomUUID().toString())
                .toArray(String[]::new);
        getWith(path, readerToken(), fiftyOne).andExpect(status().isBadRequest());
    }

    @Test
    void theLimitCountsSubmittedValuesIncludingDuplicates() throws Exception {
        String same = UUID.randomUUID().toString();
        String[] fiftyOneEqual = Collections.nCopies(51, same).toArray(String[]::new);

        getWith(path, readerToken(), fiftyOneEqual).andExpect(status().isBadRequest());
    }

    @Test
    void aMalformedFilterValueIsABadRequest() throws Exception {
        getWith(path, readerToken(), "not-a-uuid").andExpect(status().isBadRequest());
    }

    /** A blank value is a malformed filter value: neither a 500 nor silently the same as no filter. */
    @Test
    void aBlankFilterValueAmongValidOnesIsABadRequest() throws Exception {
        STORE.add(document(invoice, DocumentStatus.COMPLETED, GenerationStatus.COMPLETED, 1, true, 5));

        getWith(path, readerToken(), "", invoice.getId().toString()).andExpect(status().isBadRequest());
        getWith(path, readerToken(), invoice.getId().toString(), "").andExpect(status().isBadRequest());
    }

    /** An explicitly submitted blank value must not silently become "no filter". */
    @Test
    void aSingleBlankFilterValueIsABadRequestNotTheUnfilteredView() throws Exception {
        STORE.add(document(invoice, DocumentStatus.COMPLETED, GenerationStatus.COMPLETED, 1, true, 5));

        getWith(path, readerToken(), "").andExpect(status().isBadRequest());
    }

    // ---- read-only / current / no-store ----

    @Test
    void theResponseIsNotCacheable() throws Exception {
        getWith(path, readerToken()).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void theReadCallsNoWriteMethodOnTheRepositories() throws Exception {
        STORE.add(document(invoice, DocumentStatus.FAILED, GenerationStatus.FAILED, 2, true, 5));

        getWith(path, readerToken()).andExpect(status().isOk());

        assertThat(callsOn(DOCUMENTS)).isNotEmpty();
        List<String> calls = new ArrayList<>(callsOn(DOCUMENTS));
        calls.addAll(callsOn(SHIPMENTS));
        assertThat(calls).noneMatch(name -> WRITE_PREFIXES.stream().anyMatch(name::startsWith));
        // Mock-level only: this does not prove database-level read-only behaviour (see the class comment).
    }

    @Test
    void statusNumberAndAttemptFollowTheRepositoryStateOnEveryCall() throws Exception {
        GeneratedDocument doc = document(invoice, DocumentStatus.FAILED, GenerationStatus.FAILED, 2, true, 5);
        STORE.add(doc);
        String token = readerToken();

        Map<String, Object> failed = item(getWith(path, token).andReturn().getResponse().getContentAsString(), invoice);
        assertThat(failed).containsEntry("generationStatus", "FAILED").containsEntry("attempt", 2)
                .containsEntry("failed", true);

        // requeued
        doc.setStatus(DocumentStatus.PROCESSING);
        doc.setGenerationStatus(GenerationStatus.QUEUED);
        doc.setGenerationAttempts(3);
        Map<String, Object> queued = item(getWith(path, token).andReturn().getResponse().getContentAsString(), invoice);
        assertThat(queued).containsEntry("documentStatus", "PROCESSING").containsEntry("generationStatus", "QUEUED")
                .containsEntry("attempt", 3).containsEntry("failed", false);

        // completed
        doc.setStatus(DocumentStatus.COMPLETED);
        doc.setGenerationStatus(GenerationStatus.COMPLETED);
        Map<String, Object> done = item(getWith(path, token).andReturn().getResponse().getContentAsString(), invoice);
        assertThat(done).containsEntry("documentStatus", "COMPLETED").containsEntry("generationStatus", "COMPLETED")
                .containsEntry("attempt", 3).containsEntry("documentNumber", doc.getDocumentNumber());
        // Mock-level only: a warm real shipment cache is NOT exercised here (UNPROVEN; see the class comment).
    }

    // ---- helpers ----

    private ResultActions getWith(String url, String token, String... typeIds) throws Exception {
        var request = get(url).header("Authorization", token);
        if (typeIds.length > 0) {
            request = request.queryParam("documentTypeId", typeIds);
        }
        return mvc.perform(request);
    }

    private String readerToken() {
        return bearer("SHIPMENT_READ", "DOCUMENT_READ");
    }

    private String readerBody() throws Exception {
        return getWith(path, readerToken()).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> item(String body, DocumentType type) {
        List<Map<String, Object>> found = JsonPath.read(body,
                "$.items[?(@.documentTypeId == '" + type.getId() + "')]");
        assertThat(found).as("item for " + type.getCode()).hasSize(1);
        return found.get(0);
    }

    /**
     * The item's {@code failureReason}: the key must be present and its value an actual JSON string that is not blank
     * (not missing, not null; never {@code String.valueOf}, which would turn null into the text "null").
     */
    private static String failureReasonOf(Map<String, Object> item) {
        assertThat(item).containsKey("failureReason");
        assertThat(item.get("failureReason")).isInstanceOf(String.class);
        String reason = (String) item.get("failureReason");
        assertThat(reason).isNotBlank();
        return reason;
    }

    private static String normalize(String json) {
        return json.replaceAll("\"timestamp\":\"[^\"]*\",?", "")
                .replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "ID");
    }

    private static DocumentType type(String code) {
        DocumentType type = new DocumentType();
        type.setId(UUID.randomUUID());
        type.setCode(code);
        type.setName(code);
        return type;
    }

    /** @param ageMinutes how long ago the document was created (smaller = more recent) */
    private GeneratedDocument document(DocumentType type, DocumentStatus status, GenerationStatus generation,
            int attempts, boolean bulk, int ageMinutes) {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setId(UUID.randomUUID());
        doc.setDocumentNumber(type.getCode() + "-" + doc.getId().toString().substring(0, 8));
        doc.setDocumentType(type);
        doc.setShipment(shipment(KNOWN_SHIPMENT, true));
        doc.setStatus(status);
        doc.setGenerationStatus(generation);
        doc.setGenerationAttempts(attempts);
        doc.setBulkGenerated(bulk);
        doc.setCreatedAt(Instant.now().minusSeconds(60L * ageMinutes));
        doc.setCreatedBy("user");
        return doc;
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
