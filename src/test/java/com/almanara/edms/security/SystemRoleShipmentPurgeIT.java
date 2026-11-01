package com.almanara.edms.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.support.EdmsApiIntegrationTest;

/**
 * Owner decisions 2026-10-31 over real HTTP and the real security chain: the ADMINISTRATOR system role is identified
 * by its immutable system key, not its display name, and SHIPMENT_PURGE (the authority of the Shipment, Government
 * File and Container purge endpoints) can be held by that role only.
 */
class SystemRoleShipmentPurgeIT extends EdmsApiIntegrationTest {

    private String adminToken() throws Exception {
        return login(ADMIN_USER, ADMIN_PASSWORD);
    }

    private UUID permissionId(String name) {
        return jdbc.queryForObject("select id from edms.permissions where name = ?", UUID.class, name);
    }

    private UUID systemRoleId() {
        return jdbc.queryForObject("select id from edms.roles where system_key = 'ADMINISTRATOR'", UUID.class);
    }

    private UUID createRole(String name, String... permissions) throws Exception {
        Response r = post("/roles", Map.of("name", name, "permissionIds",
                java.util.Arrays.stream(permissions).map(this::permissionId).toList()));
        r.expect(201);
        assertThat(r.body().get("systemKey").isNull()).as("a custom role has no system key").isTrue();
        return UUID.fromString(r.body().get("id").asString());
    }

    private List<String> permissionsOf(UUID role) {
        return jdbc.queryForList("select p.name from edms.role_permissions rp join edms.permissions p "
                + "on p.id = rp.permission_id where rp.role_id = ? order by p.name", String.class, role);
    }

    private String userWithRole(UUID role) throws Exception {
        String username = "it_sr_" + UUID.randomUUID().toString().substring(0, 8);
        String password = "It-SystemRole-Passw0rd!";
        UUID user = UUID.randomUUID();
        jdbc.update("insert into edms.users(id, username, email, password_hash, full_name) values (?,?,?,?,?)",
                user, username, username + "@example.invalid", passwordEncoder.encode(password), "Custom role user");
        jdbc.update("insert into edms.user_roles(user_id, role_id) values (?, ?)", user, role);
        return login(username, password);
    }

    /** A soft-deleted shipment with one soft-deleted government file: everything a purge needs. */
    private UUID[] purgeableShipmentWithFile() throws Exception {
        Response customer = post("/customers", Map.of("companyName", "IT SR Customer " + UUID.randomUUID()));
        customer.expect(201);
        HashMap<String, Object> body = new HashMap<>();
        body.put("customerId", customer.body().get("id").asString());
        body.put("vessel", "IT SR VESSEL");
        body.put("blNumber", "BL-" + UUID.randomUUID().toString().substring(0, 8));
        body.put("status", "PLANNED");
        UUID shipment = UUID.fromString(post("/shipments", body).expect(201).body().get("id").asString());
        String files = "/shipments/" + shipment + "/government-files";
        UUID file = UUID.fromString(postMultipart(files, Map.of(), "f.pdf",
                "%PDF-1.4".getBytes(StandardCharsets.UTF_8)).expect(200).body().get("id").asString());
        delete(files + "/" + file).expect(204);
        delete("/shipments/" + shipment).expect(204);
        return new UUID[] { shipment, file };
    }

    private int count(String table, UUID id) {
        return jdbc.queryForObject("select count(*) from edms." + table + " where id = ?", Integer.class, id);
    }

    @Test
    void noRoleApiGivesShipmentPurgeToACustomRole() throws Exception {
        UUID purge = permissionId("SHIPMENT_PURGE");
        String token = adminToken();

        assertThat(post("/roles", Map.of("name", "IT PURGERS " + UUID.randomUUID(), "permissionIds", List.of(purge)))
                .status()).as("create").isEqualTo(400);

        UUID role = createRole("IT CUSTOM " + UUID.randomUUID(), "SHIPMENT_READ");
        assertThat(put("/roles/" + role, Map.of("name", "IT CUSTOM " + UUID.randomUUID(), "permissionIds",
                List.of(permissionId("SHIPMENT_READ"), purge))).status()).as("update").isEqualTo(400);
        assertThat(send("POST", "/roles/" + role + "/permissions", token, List.of(purge)).status()).as("add")
                .isEqualTo(400);
        assertThat(send("PATCH", "/roles/" + role + "/permissions", token, Map.of("add", List.of(purge))).status())
                .as("patch").isEqualTo(400);

        assertThat(permissionsOf(role)).containsExactly("SHIPMENT_READ");
        assertThat(jdbc.queryForList("""
                select coalesce(r.system_key, 'custom') from edms.role_permissions rp
                join edms.roles r on r.id = rp.role_id join edms.permissions p on p.id = rp.permission_id
                where p.name = 'SHIPMENT_PURGE'""", String.class)).containsExactly("ADMINISTRATOR");

        // ordinary delegation still works on the same role
        send("POST", "/roles/" + role + "/permissions", token, List.of(permissionId("SHIPMENT_UPDATE"))).expect(200);
        assertThat(permissionsOf(role)).containsExactly("SHIPMENT_READ", "SHIPMENT_UPDATE");
    }

    @Test
    void theSystemKeyIsNeverTakenFromARequest() throws Exception {
        Response r = post("/roles", Map.of("name", "IT KEYED " + UUID.randomUUID(), "systemKey", "ADMINISTRATOR"));

        if (r.status() == 201) {
            assertThat(r.body().get("systemKey").isNull()).isTrue();
        } else {
            assertThat(r.status()).isEqualTo(400);
        }
        assertThat(jdbc.queryForList("select system_key from edms.roles where system_key is not null", String.class))
                .containsExactly("ADMINISTRATOR");
        assertThat(get("/roles/" + systemRoleId()).expect(200).body().get("systemKey").asString())
                .isEqualTo("ADMINISTRATOR");
    }

    @Test
    void aUserWithOnlyCustomRolesIsForbiddenOnEveryPurgeEndpoint() throws Exception {
        UUID role = createRole("IT CLERKS " + UUID.randomUUID(), "SHIPMENT_READ", "SHIPMENT_UPDATE",
                "SHIPMENT_DELETE", "SHIPMENT_VIEW_DELETED", "ROLE_READ", "ROLE_UPDATE");
        String clerk = userWithRole(role);
        UUID[] target = purgeableShipmentWithFile();
        UUID shipment = target[0];
        UUID file = target[1];

        assertThat(send("DELETE", "/shipments/" + shipment + "/government-files/" + file + "/purge", clerk, null)
                .status()).isEqualTo(403);
        assertThat(send("DELETE", "/shipments/" + shipment + "/purge", clerk, null).status()).isEqualTo(403);
        assertThat(send("DELETE", "/containers/" + UUID.randomUUID() + "/purge", clerk, null).status())
                .isEqualTo(403);
        // holding ROLE_UPDATE does not let the clerk give their own role the authority either
        assertThat(send("POST", "/roles/" + role + "/permissions", clerk, List.of(permissionId("SHIPMENT_PURGE")))
                .status()).isIn(400, 403);

        assertThat(count("shipments", shipment)).isEqualTo(1);
        assertThat(count("government_files", file)).isEqualTo(1);
        assertThat(permissionsOf(role)).doesNotContain("SHIPMENT_PURGE");
    }

    /**
     * The display name is not the identity: renaming the system role keeps its key, its SHIPMENT_PURGE and the
     * purge authorization of its users, and a custom role that takes the freed name gets none of that.
     */
    @Test
    void renamingTheSystemRoleChangesNeitherItsIdentityNorTheAuthorization() throws Exception {
        UUID admin = systemRoleId();
        UUID impostor = null;
        try {
            Response renamed = put("/roles/" + admin, Map.of("name", "IT Company Administrators",
                    "description", "Full system access"));
            renamed.expect(200);
            assertThat(renamed.body().get("systemKey").asString()).isEqualTo("ADMINISTRATOR");
            assertThat(jdbc.queryForObject("select name || '=' || system_key from edms.roles where id = ?",
                    String.class, admin)).isEqualTo("IT Company Administrators=ADMINISTRATOR");
            assertThat(permissionsOf(admin)).contains("SHIPMENT_PURGE");

            // the system role's permissions still cannot be changed, whatever it is called
            assertThat(put("/roles/" + admin, Map.of("name", "IT Company Administrators", "permissionIds",
                    List.of(permissionId("SHIPMENT_READ")))).status()).isEqualTo(409);
            assertThat(delete("/roles/" + admin).status()).isEqualTo(409);

            UUID[] target = purgeableShipmentWithFile();
            delete("/shipments/" + target[0] + "/purge").expect(204);
            assertThat(count("shipments", target[0])).isZero();
            assertThat(count("government_files", target[1])).isZero();

            impostor = createRole("ADMINISTRATOR");
            assertThat(send("POST", "/roles/" + impostor + "/permissions", adminToken(),
                    List.of(permissionId("SHIPMENT_PURGE"))).status()).isEqualTo(400);
            String impostorUser = userWithRole(impostor);
            assertThat(send("DELETE", "/shipments/" + UUID.randomUUID() + "/purge", impostorUser, null).status())
                    .isEqualTo(403);
        } finally {
            if (impostor != null) {
                jdbc.update("delete from edms.user_roles where role_id = ?", impostor);
                jdbc.update("delete from edms.roles where id = ?", impostor);
            }
            jdbc.update("update edms.roles set name = 'ADMINISTRATOR' where id = ?", admin);
        }
    }
}
