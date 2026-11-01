package com.almanara.edms.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.support.EdmsApiIntegrationTest;

/**
 * Over real HTTP with the default configuration ({@code app.security.registration.enabled} is not set, so false):
 * S3 self-registration is refused, and a shipment is only ever created PLANNED.
 *
 * <p>The shared base class seeds its own administrator before every test, so the users table is never empty here; the
 * registration switch is checked before the table is looked at, so the refusal is the same. The test asserts the
 * refusal and that no user was created.
 */
class RegistrationAndShipmentCreateIT extends EdmsApiIntegrationTest {

    @Test
    void s3RegistrationIsRefusedByDefaultAndCreatesNoUser() throws Exception {
        String username = "it_reg_" + UUID.randomUUID().toString().substring(0, 8);
        Integer before = jdbc.queryForObject("select count(*) from edms.users", Integer.class);

        send("POST", "/auth/register", null, Map.of("username", username, "email", username + "@example.invalid",
                "password", "It-Reg-Passw0rd!", "fullName", "Should not exist")).expect(403);

        assertThat(jdbc.queryForObject("select count(*) from edms.users where username = ?", Integer.class, username))
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from edms.users", Integer.class)).isEqualTo(before);
    }

    @Test
    void aShipmentCreatedWithAnotherStatusThanPlannedIsRefused() throws Exception {
        Map<String, Object> body = shipmentBody();
        body.put("status", "DELIVERED");

        post("/shipments", body).expect(400);
    }

    @Test
    void aShipmentCreatedWithoutAStatusIsPlanned() throws Exception {
        Response created = post("/shipments", shipmentBody()).expect(201);

        assertThat(created.body().get("status").asString()).isEqualTo("PLANNED");
    }

    @Test
    void aShipmentCreatedWithStatusPlannedIsPlanned() throws Exception {
        Map<String, Object> body = shipmentBody();
        body.put("status", "PLANNED");

        Response created = post("/shipments", body).expect(201);

        assertThat(created.body().get("status").asString()).isEqualTo("PLANNED");
    }

    private Map<String, Object> shipmentBody() throws Exception {
        Response customer = post("/customers", Map.of("companyName", "IT Customer " + UUID.randomUUID()));
        customer.expect(201);
        Map<String, Object> body = new HashMap<>();
        body.put("customerId", customer.body().get("id").asString());
        body.put("vessel", "IT VESSEL");
        body.put("blNumber", "BL-" + UUID.randomUUID().toString().substring(0, 8));
        return body;
    }
}
