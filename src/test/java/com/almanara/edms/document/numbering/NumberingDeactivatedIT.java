package com.almanara.edms.document.numbering;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.support.EdmsApiIntegrationTest;

import tools.jackson.databind.JsonNode;

/**
 * BR-012: a soft-deleted numbering configuration must not allocate numbers. Both callers answer 409 with a message
 * that carries no internal detail, never fall back to another configuration, and leave the counter untouched.
 */
class NumberingDeactivatedIT extends EdmsApiIntegrationTest {

    private static String unique(String base) {
        return base + UUID.randomUUID().toString().substring(0, 3).toUpperCase();
    }

    private String createTypeWithNumbering(String code) throws Exception {
        return post("/document-types", Map.of("code", code, "name", code + " type", "numberingPrefix", code,
                "numberingPadding", 4)).expect(201).body().get("id").asString();
    }

    private void publishTemplate(String typeId) {
        UUID templateId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        jdbc.update("insert into edms.templates(id, document_type_id, name, format) values (?,?,?,'EXCEL')",
                templateId, UUID.fromString(typeId), "t-" + templateId);
        jdbc.update("""
                insert into edms.template_versions(id, template_id, version_number, status, source_type, storage_key, published_at)
                values (?,?,?,'PUBLISHED','UPLOADED_EXCEL','templates/it.xlsx', now())""", versionId, templateId, 1);
        jdbc.update("update edms.templates set published_version_id = ? where id = ?", versionId, templateId);
    }

    private String deactivateConfiguration(String code) throws Exception {
        String configId = get("/numbering/configurations/by-document-type/" + code).expect(200).body().get("id").asString();
        delete("/numbering/configurations/" + configId).expect(204);
        return configId;
    }

    private long counter(String configId) {
        return jdbc.queryForObject("select current_sequence from edms.numbering_configurations where id = ?",
                Long.class, UUID.fromString(configId));
    }

    @Test
    void generateOnADeactivatedConfigurationIsAConflictAndDoesNotAdvanceTheCounter() throws Exception {
        String code = unique("DEA");
        createTypeWithNumbering(code);
        post("/numbering/generate/" + code, Map.of()).expect(200); // active: allocates
        String configId = deactivateConfiguration(code);
        long before = counter(configId);

        JsonNode body = post("/numbering/generate/" + code, Map.of()).expect(409).body();

        assertThat(body.get("message").asString()).contains(code).doesNotContain("numbering_configurations")
                .doesNotContain("com.almanara").doesNotContain("SELECT");
        assertThat(counter(configId)).isEqualTo(before);
    }

    @Test
    void creatingADocumentWithoutANumberOnADeactivatedConfigurationIsAConflictAndCreatesNothing() throws Exception {
        String code = unique("DEB");
        String typeId = createTypeWithNumbering(code);
        publishTemplate(typeId);
        String configId = deactivateConfiguration(code);
        long before = counter(configId);
        int documentsBefore = jdbc.queryForObject("select count(*) from edms.generated_documents", Integer.class);

        JsonNode body = post("/documents", Map.of("documentTypeId", typeId, "format", "EXCEL")).expect(409).body();

        assertThat(body.get("message").asString()).doesNotContain("numbering_configurations")
                .doesNotContain("com.almanara").doesNotContain("SELECT");
        assertThat(counter(configId)).isEqualTo(before);
        assertThat(jdbc.queryForObject("select count(*) from edms.generated_documents", Integer.class))
                .isEqualTo(documentsBefore);
    }

    @Test
    void anExplicitNumberIsValidatedAgainstTheDeactivatedConfiguration() throws Exception {
        String code = unique("DEC");
        String typeId = createTypeWithNumbering(code);
        publishTemplate(typeId);
        deactivateConfiguration(code);

        // spec 015 FR-N11: a deactivated configuration still decides which numbers are valid for its type
        assertThat(post("/documents", Map.of("documentTypeId", typeId, "format", "EXCEL", "documentNumber",
                "MANUAL-" + code)).expect(400).body().get("message").asString())
                .contains("does not match the numbering format");
        assertThat(post("/documents", Map.of("documentTypeId", typeId, "format", "EXCEL", "documentNumber",
                code + "0001")).expect(201).body().get("documentNumber").asString()).isEqualTo(code + "0001");
    }

    @Test
    void anActiveConfigurationStillAllocates() throws Exception {
        String code = unique("DED");
        createTypeWithNumbering(code);

        String number = post("/numbering/generate/" + code, Map.of()).expect(200).body().get("documentNumber").asString();

        assertThat(number).startsWith(code);
    }
}
