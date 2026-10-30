package com.almanara.edms.document.type;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.support.EdmsApiIntegrationTest;

import tools.jackson.databind.JsonNode;

/** Document types and their numbering scheme, against a real PostgreSQL with the clock under test control. */
class DocumentTypeIT extends EdmsApiIntegrationTest {

    private static String unique(String base) {
        return base + UUID.randomUUID().toString().substring(0, 3).toUpperCase();
    }

    private JsonNode createType(String code, Map<String, Object> scheme) throws Exception {
        Map<String, Object> body = new HashMap<>(scheme);
        body.put("code", code);
        body.put("name", code + " type");
        return post("/document-types", body).expect(201).body();
    }

    private UUID publishTemplate(String typeId, String name, int versionNumber) {
        UUID templateId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        jdbc.update("insert into edms.templates(id, document_type_id, name, format) values (?,?,?,'EXCEL')",
                templateId, UUID.fromString(typeId), name);
        jdbc.update("""
                insert into edms.template_versions(id, template_id, version_number, status, source_type, storage_key, published_at)
                values (?,?,?,'PUBLISHED','UPLOADED_EXCEL','templates/it.xlsx', now())""",
                versionId, templateId, versionNumber);
        jdbc.update("update edms.templates set published_version_id = ? where id = ?", versionId, templateId);
        return templateId;
    }

    private String newDocument(String typeId) throws Exception {
        return post("/documents", Map.of("documentTypeId", typeId, "format", "EXCEL")).expect(201)
                .body().get("documentNumber").asString();
    }

    @Test
    void crudRoundTripIncludingTheNumberingScheme() throws Exception {
        String code = unique("CRUD");
        JsonNode created = createType(code, Map.of("numberingPrefix", code, "numberingSuffix", "-X",
                "numberingPadding", 5, "numberingSequenceStart", 7, "resetPolicy", "MONTHLY"));
        String id = created.get("id").asString();
        assertThat(created.get("resetPolicy").asString()).isEqualTo("MONTHLY");
        assertThat(created.get("numberingPadding").asInt()).isEqualTo(5);
        assertThat(created.get("active").asBoolean()).isTrue();
        // spec 010 D3/V24: numbering lives only in the configuration; document_types has no numbering columns
        assertThat(jdbc.queryForObject("select count(*) from information_schema.columns where table_schema = 'edms' "
                + "and table_name = 'document_types' and column_name = 'numbering_prefix'", Integer.class)).isZero();

        // the counter row appears for the legacy numbering API, mirroring the scheme
        JsonNode counter = get("/numbering/configurations/by-document-type/" + code).expect(200).body();
        assertThat(counter.get("prefix").asString()).isEqualTo(code);
        assertThat(counter.get("sequenceStart").asInt()).isEqualTo(7);
        assertThat(counter.get("currentSequence").asInt()).isZero();

        // not yet issued: the scheme can still be changed
        Map<String, Object> update = new HashMap<>();
        update.put("name", "Renamed");
        update.put("numberingPrefix", "NEW");
        update.put("resetPolicy", "YEARLY");
        JsonNode updated = put("/document-types/" + id, update).expect(200).body();
        assertThat(updated.get("numberingPrefix").asString()).isEqualTo("NEW");
        assertThat(updated.get("numberingPadding").asInt()).isEqualTo(5); // omitted = unchanged
        assertThat(updated.get("numberingSuffix").asString()).isEqualTo("-X"); // omitted = unchanged (Q4)
        assertThat(get("/numbering/configurations/by-document-type/" + code).body().get("prefix").asString())
                .isEqualTo("NEW");

        assertThat(get("/document-types/" + id).expect(200).body().get("name").asString()).isEqualTo("Renamed");
        assertThat(get("/document-types?search=" + code).expect(200).body().get("totalElements").asInt()).isEqualTo(1);

        delete("/document-types/" + id).expect(204);
        get("/document-types/" + id).expect(404);
    }

    @Test
    void invalidSchemesAreRejected() throws Exception {
        post("/document-types", Map.of("name", "bad policy", "numberingPrefix", "ZZ", "resetPolicy", "WEEKLY")).expect(400);
        post("/document-types", Map.of("name", "bad padding", "numberingPrefix", "ZZ", "numberingPadding", 0)).expect(400);
        post("/document-types", Map.of("name", "too long", "numberingPrefix", "TOOLONGPREFIX")).expect(400);
        post("/document-types", Map.of("name", "")).expect(400);
    }

    @Test
    void yearlyNumberingStartsAtOneAndResetsOnTheFirstAllocationOfANewYear() throws Exception {
        String code = unique("YR");
        String typeId = createType(code, Map.of("numberingPrefix", code, "numberingPadding", 4,
                "resetPolicy", "YEARLY")).get("id").asString();
        publishTemplate(typeId, "t", 1);
        String yy26 = code + "26";

        CLOCK.set(Instant.parse("2026-12-31T23:59:59Z"));
        assertThat(newDocument(typeId)).isEqualTo(yy26 + "0001");      // off-by-one fixed: first number is 1
        assertThat(newDocument(typeId)).isEqualTo(yy26 + "0002");

        CLOCK.set(Instant.parse("2027-01-01T00:00:01Z"));
        assertThat(newDocument(typeId)).isEqualTo(code + "270001");    // reset at the year boundary
        assertThat(newDocument(typeId)).isEqualTo(code + "270002");

        CLOCK.set(Instant.parse("2027-12-31T23:59:59Z"));
        assertThat(newDocument(typeId)).isEqualTo(code + "270003");    // same year: keeps counting

        // time going backwards must not reuse numbers: the stored period never moves back, the sequence continues in it
        // (spec 015 FR-N14, D15-12)
        CLOCK.set(Instant.parse("2026-06-01T00:00:00Z"));
        assertThat(newDocument(typeId)).isEqualTo(code + "270004");
    }

    @Test
    void monthlyNumberingIncludesYearAndMonthAndResetsEachMonth() throws Exception {
        String code = unique("MO");
        String typeId = createType(code, Map.of("numberingPrefix", code, "numberingPadding", 3,
                "resetPolicy", "MONTHLY")).get("id").asString();
        publishTemplate(typeId, "t", 1);

        CLOCK.set(Instant.parse("2026-01-31T23:59:59Z"));
        assertThat(newDocument(typeId)).isEqualTo(code + "2601001");
        assertThat(newDocument(typeId)).isEqualTo(code + "2601002");

        CLOCK.set(Instant.parse("2026-02-01T00:00:00Z"));
        assertThat(newDocument(typeId)).isEqualTo(code + "2602001"); // month part present and counter reset
        assertThat(newDocument(typeId)).isEqualTo(code + "2602002");

        CLOCK.set(Instant.parse("2027-01-15T12:00:00Z"));              // same month number, next year
        assertThat(newDocument(typeId)).isEqualTo(code + "2701001");
    }

    @Test
    void neverPolicyKeepsCountingAcrossYearsAndHonoursACustomStart() throws Exception {
        String code = unique("NV");
        String typeId = createType(code, Map.of("numberingPrefix", code, "numberingSuffix", "-",
                "numberingPadding", 4, "numberingSequenceStart", 100)).get("id").asString();
        publishTemplate(typeId, "t", 1);

        assertThat(newDocument(typeId)).isEqualTo(code + "-0100");
        CLOCK.set(Instant.parse("2028-03-01T00:00:00Z"));
        assertThat(newDocument(typeId)).isEqualTo(code + "-0101");
    }

    @Test
    void anIssuedSchemeCannotBeChangedButOtherFieldsCan() throws Exception {
        String code = unique("LK");
        JsonNode type = createType(code, Map.of("numberingPrefix", code, "numberingPadding", 4));
        String typeId = type.get("id").asString();
        publishTemplate(typeId, "t", 1);
        newDocument(typeId);

        Map<String, Object> sameScheme = new HashMap<>();
        sameScheme.put("name", "Renamed after issue");
        sameScheme.put("description", "still fine");
        sameScheme.put("numberingPrefix", code);
        put("/document-types/" + typeId, sameScheme).expect(200);

        Map<String, Object> newPrefix = new HashMap<>(sameScheme);
        newPrefix.put("numberingPrefix", "OTHER");
        put("/document-types/" + typeId, newPrefix).expect(409);

        Map<String, Object> newPolicy = new HashMap<>(sameScheme);
        newPolicy.put("resetPolicy", "YEARLY");
        put("/document-types/" + typeId, newPolicy).expect(409);

        // Q4: omitted or explicit-null numbering fields leave the issued series unchanged and active
        Map<String, Object> noScheme = new HashMap<>();
        noScheme.put("name", "No numbering fields");
        put("/document-types/" + typeId, noScheme).expect(200);
        Map<String, Object> explicitNulls = new HashMap<>();
        explicitNulls.put("name", "Explicit nulls");
        explicitNulls.put("numberingPrefix", null);
        explicitNulls.put("numberingSuffix", null);
        explicitNulls.put("numberingPadding", null);
        explicitNulls.put("resetPolicy", null);
        JsonNode afterNulls = put("/document-types/" + typeId, explicitNulls).expect(200).body();
        assertThat(afterNulls.get("numberingPrefix").asString()).isEqualTo(code);
        assertThat(afterNulls.get("numberingPadding").asInt()).isEqualTo(4);
        JsonNode counterAfter = get("/numbering/configurations/by-document-type/" + code).expect(200).body();
        assertThat(counterAfter.get("prefix").asString()).isEqualTo(code);
        assertThat(counterAfter.get("active").asBoolean()).isTrue();

        // and the legacy numbering API can't sidestep the rule either
        String configId = get("/numbering/configurations/by-document-type/" + code).body().get("id").asString();
        put("/numbering/configurations/" + configId, Map.of("documentTypeId", typeId, "prefix", "HACK")).expect(409);

        // a type that has issued numbers can't be deleted
        delete("/document-types/" + typeId).expect(409);
    }

    @Test
    void numberingConfigurationApiChangesAreVisibleOnTheDocumentType() throws Exception {
        String code = unique("LG");
        String typeId = createType(code, Map.of()).get("id").asString();
        assertThat(get("/document-types/" + typeId).body().get("numberingPrefix").isNull()).isTrue();

        post("/numbering/configurations", Map.of("documentTypeId", typeId, "prefix", code, "padding", 3,
                "resetPolicy", "YEARLY")).expect(200);

        JsonNode afterCreate = get("/document-types/" + typeId).body();
        assertThat(afterCreate.get("numberingPrefix").asString()).isEqualTo(code);
        assertThat(afterCreate.get("resetPolicy").asString()).isEqualTo("YEARLY");

        publishTemplate(typeId, "t", 1);
        assertThat(newDocument(typeId)).isEqualTo(code + "26001");
    }

    @Test
    void aNumberingSchemeLongerThanFiftyCharactersIsRejectedByTheConfigurationApi() throws Exception {
        String typeId = createType(unique("LN"), Map.of()).get("id").asString();
        post("/numbering/configurations", Map.of("documentTypeId", typeId, "prefix", "PREFIX1234",
                "suffix", "SUFFIX1234", "padding", 40)).expect(400);
    }

    @Test
    void aTypeWithoutASchemeCannotAutoNumber() throws Exception {
        String typeId = createType(unique("NS"), Map.of()).get("id").asString();
        publishTemplate(typeId, "t", 1);
        post("/documents", Map.of("documentTypeId", typeId, "format", "EXCEL")).expect(404);
    }

    @Test
    void theDefaultTemplateDecidesTheFormatWhenTheRequestDoesNotAndMustBelongToTheType() throws Exception {
        String code = unique("DT");
        String typeId = createType(code, Map.of("numberingPrefix", code)).get("id").asString();
        UUID template = publishTemplate(typeId, "Excel layout", 1);

        // no format requested and no default template: falls back to PDF, which has no template
        post("/documents", Map.of("documentTypeId", typeId)).expect(409);

        Map<String, Object> body = new HashMap<>();
        body.put("name", "with default");
        body.put("numberingPrefix", code);
        body.put("defaultTemplateId", template.toString());
        JsonNode updated = put("/document-types/" + typeId, body).expect(200).body();
        assertThat(updated.get("defaultTemplateId").asString()).isEqualTo(template.toString());
        assertThat(updated.get("defaultTemplateName").asString()).isEqualTo("Excel layout");

        String version = post("/documents", Map.of("documentTypeId", typeId)).expect(201)
                .body().get("templateVersionId").asString();
        assertThat(templateOfVersion(version)).isEqualTo(template);

        // a template of some other document type is refused
        String otherType = createType(unique("OT"), Map.of()).get("id").asString();
        UUID foreign = publishTemplate(otherType, "foreign", 1);
        body.put("defaultTemplateId", foreign.toString());
        put("/document-types/" + typeId, body).expect(400);

        // and the default can be cleared again
        body.remove("defaultTemplateId");
        assertThat(put("/document-types/" + typeId, body).expect(200).body().get("defaultTemplateId").isNull()).isTrue();
    }

    private UUID templateOfVersion(String versionId) {
        return jdbc.queryForObject("select template_id from edms.template_versions where id = ?", UUID.class,
                UUID.fromString(versionId));
    }

    @Test
    void managementThroughTheApiIsRestrictedToAdministrators() throws Exception {
        String readerName = unique("it_mgmt_").toLowerCase();
        String salesName = unique("it_sales_").toLowerCase();
        for (String[] user : new String[][] { { readerName, "MANAGEMENT" }, { salesName, "SALES" } }) {
            UUID userId = UUID.randomUUID();
            jdbc.update("insert into edms.users(id, username, email, password_hash, full_name) values (?,?,?,?,?)",
                    userId, user[0], user[0] + "@example.invalid", passwordEncoder.encode(ADMIN_PASSWORD), user[0]);
            jdbc.update("insert into edms.user_roles(user_id, role_id) select ?, id from edms.roles where name = ?",
                    userId, user[1]);
        }
        String reader = login(readerName, ADMIN_PASSWORD);
        String sales = login(salesName, ADMIN_PASSWORD);
        String typeId = createType(unique("PM"), Map.of()).get("id").asString();

        // read-only role: can list, can't write
        send("GET", "/document-types", reader, null).expect(200);
        send("POST", "/document-types", reader, Map.of("name", "nope")).expect(403);
        send("PUT", "/document-types/" + typeId, reader, Map.of("name", "nope")).expect(403);
        send("DELETE", "/document-types/" + typeId, reader, null).expect(403);
        // a role without any document-type permission can't even read
        send("GET", "/document-types", sales, null).expect(403);
        send("POST", "/document-types", sales, Map.of("name", "nope")).expect(403);
        // and no token at all
        send("GET", "/document-types", null, null).expect(401);
    }
}
