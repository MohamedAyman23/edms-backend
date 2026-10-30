package com.almanara.edms.document.type;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.almanara.edms.document.template.repository.PublishedFormat;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.support.EdmsApiIntegrationTest;

/**
 * Spec 011 DEF (T003-T007 gap): the two repository queries added for the shipment defaults, run against a real
 * PostgreSQL with the real migrations. Asserts the rows returned, not only that the application starts. Runs on the
 * disposable PostgreSQL container of {@link com.almanara.edms.support.EdmsApiIntegrationTest}.
 */
class ShipmentDefaultsRepositoryIT extends EdmsApiIntegrationTest {

    @Autowired
    private DocumentTypeRepository types;
    @Autowired
    private TemplateVersionRepository templateVersions;

    private final List<UUID> createdTypes = new ArrayList<>();

    @AfterEach
    void removeFixtures() {
        // templates and template_versions cascade from their document type
        createdTypes.forEach(id -> jdbc.update("delete from edms.document_types where id = ?", id));
    }

    @Test
    void shipmentDefaultsAreReturnedInCodeOrderWhateverTheirActiveState() {
        String tag = tag();
        UUID zeta = type(tag + "Z", true, true);
        UUID alpha = type(tag + "A", true, true);
        UUID inactive = type(tag + "M", true, false);
        UUID notDefault = type(tag + "B", false, true);

        List<DocumentType> result = types.findByShipmentDefaultTrueOrderByCodeAsc();

        // only this test flags types, so the whole result is checked, not just a filtered view of it
        assertThat(result).extracting(DocumentType::getId).containsExactly(alpha, inactive, zeta);
        assertThat(result).extracting(DocumentType::getCode).containsExactly(tag + "A", tag + "M", tag + "Z");
        assertThat(result).extracting(DocumentType::isShipmentDefault).containsOnly(true);
        assertThat(result).extracting(DocumentType::isActive).containsExactly(true, false, true);
        assertThat(result).extracting(DocumentType::getId).doesNotContain(notDefault);
    }

    @Test
    void aFreshTypeIsNotADefault() {
        UUID id = type(tag() + "N", false, true);

        assertThat(types.findById(id)).get().extracting(DocumentType::isShipmentDefault).isEqualTo(false);
        assertThat(types.findByShipmentDefaultTrueOrderByCodeAsc()).extracting(DocumentType::getId)
                .doesNotContain(id);
    }

    @Test
    void publishedFormatsAreDistinctPublishedOnlyAndLimitedToTheRequestedTypes() {
        UUID both = type(tag() + "P", false, true);
        UUID draftOnly = type(tag() + "D", false, true);
        UUID notRequested = type(tag() + "X", false, true);
        UUID noTemplate = type(tag() + "T", false, true);

        // PDF: two published versions plus a draft of one template -> one row (a type has one template per format)
        UUID pdfOne = template(both, "PDF");
        version(pdfOne, 1, "PUBLISHED");
        version(pdfOne, 2, "PUBLISHED");
        version(pdfOne, 3, "DRAFT");
        // EXCEL: published -> one row. WORD: a draft only -> no row.
        version(template(both, "EXCEL"), 1, "PUBLISHED");
        version(template(both, "WORD"), 1, "DRAFT");
        // a type whose only version is a draft
        version(template(draftOnly, "PDF"), 1, "DRAFT");
        // a published type that is not asked for
        version(template(notRequested, "PDF"), 1, "PUBLISHED");

        List<PublishedFormat> result = templateVersions
                .findPublishedFormatsByDocumentTypeIds(List.of(both, draftOnly, noTemplate));

        assertThat(result).containsExactlyInAnyOrder(
                new PublishedFormat(both, "PDF"),
                new PublishedFormat(both, "EXCEL"));
    }

    @Test
    void aTypeThatWasNotRequestedYieldsNoRows() {
        UUID id = type(tag() + "E", false, true);
        version(template(id, "PDF"), 1, "PUBLISHED");

        assertThat(templateVersions.findPublishedFormatsByDocumentTypeIds(List.of(UUID.randomUUID()))).isEmpty();
    }

    // ---- fixtures ----

    private static String tag() {
        return "SD" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
    }

    private UUID type(String code, boolean shipmentDefault, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into edms.document_types(id, code, name, shipment_default, is_active) values (?,?,?,?,?)",
                id, code, code + " type", shipmentDefault, active);
        createdTypes.add(id);
        return id;
    }

    private UUID template(UUID typeId, String format) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into edms.templates(id, document_type_id, name, format) values (?,?,?,?)",
                id, typeId, "Template " + id, format);
        return id;
    }

    private void version(UUID templateId, int number, String status) {
        jdbc.update("""
                insert into edms.template_versions(id, template_id, version_number, status, source_type, storage_key)
                values (?,?,?,?,'UPLOADED_EXCEL','templates/it.xlsx')""",
                UUID.randomUUID(), templateId, number, status);
    }
}
