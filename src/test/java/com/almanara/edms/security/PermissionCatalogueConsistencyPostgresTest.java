package com.almanara.edms.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.security.service.RoleService;
import com.almanara.edms.support.LoopbackContainers;
import com.github.dockerjava.api.model.ExposedPort;

/**
 * DOC-GAP-01 and DOC-GAP-11: the authorities the code checks and the HR onboarding deny-list are compared with the
 * permissions a fresh database seeds (V1-V32 on a disposable PostgreSQL bound to 127.0.0.1; never the dev database).
 */
@Testcontainers(disabledWithoutDocker = true)
class PermissionCatalogueConsistencyPostgresTest {

    /**
     * Fail-closed on purpose (DOC-GAP-01, remaining part): no permission for listing or purging deleted generated
     * documents is seeded, and seeding one needs a migration above the V32 target. Nobody can call these two endpoints.
     */
    private static final Map<String, String> UNSEEDED_FAIL_CLOSED = Map.of(
            "DOCUMENT_VIEW_DELETED", "GeneratedDocumentController#listDeleted",
            "DOCUMENT_PURGE", "GeneratedDocumentController#purge");

    /**
     * Authority-shaped string literals in main code that are audit action names, not authorities. Every other such
     * literal (for example the table-to-authority map of DataFetcherService or a programmatic authority check) must be
     * a seeded permission. The suffix list of AUTHORITY_LITERAL must grow with the catalogue: a permission with a new
     * suffix (for example *_APPROVE or *_EXPORT) checked in code is missed until its suffix is added there.
     */
    private static final Set<String> AUDIT_ACTION_NAMES = Set.of("CUSTOM_VALUES_UPDATE", "RUNTIME_VALUES_UPDATE",
            "SELECTION_UPDATE", "SHIPMENT_DEFAULTS_UPDATE", "SNAPSHOT_UPDATE");
    private static final Pattern AUTHORITY_LITERAL = Pattern.compile("\"([A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*_(?:READ|CREATE"
            + "|UPDATE|DELETE|PURGE|VIEW_DELETED|GENERATE|DOWNLOAD|PUBLISH|SEND|RETRY|UPLOAD|TERMINATE|READ_ALL"
            + "|READ_OWN|SENSITIVE_READ))\"");

    private static final Pattern AUTHORITY_CALL = Pattern.compile("has(?:Any)?Authority\\(([^)]*)\\)");
    private static final Pattern NAME = Pattern.compile("['\"]([A-Z][A-Z0-9_]*)['\"]");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final Set<String> SEEDED = new TreeSet<>();
    private static final Map<String, Set<String>> HR_ASSIGNABLE_GRANTS = new TreeMap<>();
    private static final Map<String, Set<String>> HOLDERS = new HashMap<>();
    /** authority-shaped double-quoted literal -> main source files containing it. */
    private static final Map<String, Set<String>> LITERALS = new TreeMap<>();
    /** authority name -> handlers ("Controller#method") or "SecurityConfig" that check it. */
    private static final Map<String, Set<String>> REFERENCED = new TreeMap<>();

    @BeforeAll
    static void migrateAndScan() throws Exception {
        var bindings = POSTGRES.getContainerInfo().getNetworkSettings().getPorts().getBindings()
                .get(new ExposedPort(5432));
        assertThat(bindings).as("published bindings of 5432").isNotEmpty()
                .allSatisfy(binding -> assertThat(binding.getHostIp()).isEqualTo("127.0.0.1"));
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("edms").createSchemas(true).locations("classpath:db/migration").target("32")
                .load().migrate();
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword()); Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery("select current_database()")) {
                rs.next();
                assertThat(rs.getString(1)).as("database").isNotEqualTo("almanara_edms_dev");
            }
            try (ResultSet rs = st.executeQuery("select max(version::int) from edms.flyway_schema_history"
                    + " where success and version is not null")) {
                rs.next();
                assertThat(rs.getInt(1)).as("max applied version").isEqualTo(32);
            }
            try (ResultSet rs = st.executeQuery("select name from edms.permissions where is_active")) {
                while (rs.next()) {
                    SEEDED.add(rs.getString(1));
                }
            }
            try (ResultSet rs = st.executeQuery("""
                    select r.name, p.name, r.hr_assignable from edms.role_permissions rp
                    join edms.roles r on r.id = rp.role_id join edms.permissions p on p.id = rp.permission_id
                    where r.is_active and p.is_active""")) {
                while (rs.next()) {
                    HOLDERS.computeIfAbsent(rs.getString(2), k -> new TreeSet<>()).add(rs.getString(1));
                    if (rs.getBoolean(3)) {
                        HR_ASSIGNABLE_GRANTS.computeIfAbsent(rs.getString(1), k -> new TreeSet<>())
                                .add(rs.getString(2));
                    }
                }
            }
        }
        scanControllers();
        scanSecurityConfig();
        scanMainSourceLiterals();
    }

    @Test
    void theSeedIsTheExpectedCatalogue() {
        assertThat(SEEDED).hasSize(268);
        assertThat(HR_ASSIGNABLE_GRANTS.keySet())
                .containsExactly("DOCUMENTATION", "FINANCE", "LOGISTICS", "MANAGEMENT", "SALES");
    }

    @Test
    void everyPreAuthorizeOrSecurityConfigAuthorityIsSeededExceptTheDocumentedFailClosedPair() {
        assertThat(REFERENCED).as("scan found the controllers")
                .containsKeys("COUNTRY_READ", "DOCUMENT_GENERATE");
        // SEC-01: no company permission opens a URL in SecurityConfig (actuator is closed to every company user)
        assertThat(REFERENCED.values()).as("authorities checked in SecurityConfig")
                .noneMatch(handlers -> handlers.contains("SecurityConfig"));
        Map<String, Set<String>> unseeded = new TreeMap<>(REFERENCED);
        unseeded.keySet().removeAll(SEEDED);

        assertThat(unseeded.keySet()).as("checked but not seeded").isEqualTo(UNSEEDED_FAIL_CLOSED.keySet());
        UNSEEDED_FAIL_CLOSED.forEach((name, handler) ->
                assertThat(unseeded.get(name)).as(name).containsExactly(handler));
    }

    @Test
    void everyAuthorityLiteralInMainCodeIsSeededOrAnAuditActionName() {
        assertThat(LITERALS).as("scan found the code-level checks")
                .containsKeys("EMPLOYEE_SENSITIVE_READ", "CUSTOMER_READ", "DOCUMENT_DOWNLOAD");
        Map<String, Set<String>> unknown = new TreeMap<>(LITERALS);
        unknown.keySet().removeAll(SEEDED);
        unknown.keySet().removeAll(UNSEEDED_FAIL_CLOSED.keySet());

        assertThat(unknown.keySet()).as("authority-shaped literals that are not seeded").isEqualTo(AUDIT_ACTION_NAMES);
    }

    @Test
    void theDeletedListingAndPurgeOfSelectionsAndSettingsAreAdministratorOnly() {
        for (String name : Set.of("DOCUMENT_SELECTION_VIEW_DELETED", "DOCUMENT_SELECTION_PURGE",
                "SYSTEM_SETTING_VIEW_DELETED", "SYSTEM_SETTING_PURGE")) {
            assertThat(REFERENCED).as(name).containsKey(name);
            assertThat(HOLDERS.get(name)).as(name).containsExactly("ADMINISTRATOR");
        }
        assertThat(REFERENCED.get("DOCUMENT_SELECTION_PURGE")).containsExactly("DocumentSelectionController#purge");
        assertThat(REFERENCED.get("SYSTEM_SETTING_PURGE")).containsExactly("SystemSettingController#purge");
    }

    /**
     * Owner decision 2026-10-31: SHIPMENT_PURGE is held by the ADMINISTRATOR role only (V35 identifies it by its
     * system key) and is the one authority of the Shipment, Government File and Container purge endpoints.
     */
    @Test
    void shipmentPurgeIsAdministratorOnlyAndGuardsTheThreePurgeEndpoints() {
        assertThat(HOLDERS.get("SHIPMENT_PURGE")).containsExactly("ADMINISTRATOR");
        assertThat(REFERENCED.get("SHIPMENT_PURGE")).containsExactlyInAnyOrder("ShipmentController#purge",
                "GovernmentFileController#purge", "ContainerController#purge");
        assertThat(RoleService.NEVER_ONBOARDABLE_PERMISSIONS).containsAll(RoleService.SYSTEM_ROLE_ONLY_PERMISSIONS);
    }

    @Test
    void everyNeverOnboardablePermissionIsSeeded() {
        assertThat(SEEDED).containsAll(RoleService.NEVER_ONBOARDABLE_PERMISSIONS);
    }

    @Test
    void everySeededUserRoleOrPermissionWriteIsNeverOnboardable() {
        Set<String> writes = new TreeSet<>(SEEDED);
        writes.removeIf(name -> !name.matches("(USER|ROLE|PERMISSION)_(CREATE|UPDATE|DELETE|PURGE)"));

        assertThat(writes).hasSize(12);
        assertThat(RoleService.NEVER_ONBOARDABLE_PERMISSIONS).containsAll(writes);
    }

    /**
     * The seeded hr_assignable roles carry no system-level permission, except MANAGEMENT's AUDIT_READ (DOC-GAP-12):
     * MANAGEMENT therefore cannot be granted through employee onboarding, which is the behaviour before and after
     * DOC-GAP-11. The newly listed names change nothing for any seeded role.
     */
    @Test
    void seededHrAssignableRolesHoldNoSystemLevelPermissionExceptManagementAuditRead() {
        Map<String, Set<String>> offenders = new TreeMap<>();
        HR_ASSIGNABLE_GRANTS.forEach((role, held) -> {
            Set<String> found = new TreeSet<>(held);
            found.retainAll(RoleService.NEVER_ONBOARDABLE_PERMISSIONS);
            if (!found.isEmpty()) {
                offenders.put(role, found);
            }
        });

        assertThat(offenders).isEqualTo(Map.of("MANAGEMENT", Set.of("AUDIT_READ")));
    }

    private static void scanControllers() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.almanara.edms")) {
            Class<?> type = ClassUtils.forName(candidate.getBeanClassName(), null);
            var source = type.getProtectionDomain().getCodeSource();
            if (Modifier.isAbstract(type.getModifiers())
                    || (source != null && source.getLocation().getPath().contains("test-classes"))) {
                continue;
            }
            PreAuthorize onClass = AnnotatedElementUtils.findMergedAnnotation(type, PreAuthorize.class);
            Map<Method, RequestMapping> handlers = MethodIntrospector.selectMethods(type,
                    (MethodIntrospector.MetadataLookup<RequestMapping>) m ->
                            AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class));
            for (Method method : handlers.keySet()) {
                PreAuthorize onMethod = AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class);
                String handler = type.getSimpleName() + "#" + method.getName();
                if (onMethod != null) {
                    record(onMethod.value(), handler);
                }
                if (onClass != null) {
                    record(onClass.value(), handler);
                }
            }
        }
    }

    private static void scanSecurityConfig() throws IOException {
        Path config = Path.of("src/main/java/com/almanara/edms/common/config/SecurityConfig.java");
        record(Files.readString(config, StandardCharsets.UTF_8), "SecurityConfig");
    }

    private static void scanMainSourceLiterals() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher literal = AUTHORITY_LITERAL.matcher(Files.readString(file, StandardCharsets.UTF_8));
                while (literal.find()) {
                    LITERALS.computeIfAbsent(literal.group(1), k -> new TreeSet<>()).add(file.getFileName().toString());
                }
            }
        }
    }

    private static void record(String expression, String where) {
        Matcher call = AUTHORITY_CALL.matcher(expression);
        while (call.find()) {
            Matcher name = NAME.matcher(call.group(1));
            while (name.find()) {
                REFERENCED.computeIfAbsent(name.group(1), k -> new TreeSet<>()).add(where);
            }
        }
    }
}
