package com.almanara.edms.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.entity.ShipmentDocumentSelection;
import com.almanara.edms.shipment.repository.ShipmentDocumentSelectionRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.support.EdmsApiIntegrationTest;

/**
 * Spec 011 SEL (T012): the {@link ShipmentDocumentSelection} entity against the real V30 table. The harness runs
 * with schema validation off, so this save-and-read round trip is what shows the mapping and the migration agree
 * (column names, types, nullability, defaults). Runs on the disposable PostgreSQL container of
 * {@link com.almanara.edms.support.EdmsApiIntegrationTest}.
 */
class ShipmentDocumentSelectionRepositoryIT extends EdmsApiIntegrationTest {

    @Autowired
    private ShipmentDocumentSelectionRepository selections;
    @Autowired
    private ShipmentRepository shipments;
    @Autowired
    private DocumentTypeRepository types;

    private final List<UUID> shipmentIds = new ArrayList<>();
    private final List<UUID> typeIds = new ArrayList<>();
    private final List<UUID> customerIds = new ArrayList<>();

    @AfterEach
    void removeFixtures() {
        // selections cascade from their shipment
        shipmentIds.forEach(id -> jdbc.update("delete from edms.shipments where id = ?", id));
        typeIds.forEach(id -> jdbc.update("delete from edms.document_types where id = ?", id));
        customerIds.forEach(id -> jdbc.update("delete from edms.customers where id = ?", id));
    }

    @Test
    void savedRowsRoundTripWithTheirTypesAndBaseColumns() {
        Shipment shipment = shipment();
        DocumentType invoice = type("INV");
        DocumentType packing = type("PL");

        selections.save(row(shipment, invoice));
        selections.save(row(shipment, packing));

        List<ShipmentDocumentSelection> found = selections.findByShipmentId(shipment.getId());
        assertThat(found).hasSize(2);
        // the type is fetched with the row: readable here, outside any session
        assertThat(found).extracting(r -> r.getDocumentType().getCode()).containsExactlyInAnyOrder(
                invoice.getCode(), packing.getCode());
        assertThat(found).allSatisfy(r -> {
            assertThat(r.getId()).isNotNull();
            assertThat(r.isActive()).isTrue();
            assertThat(r.getVersion()).isZero();
            assertThat(r.getCreatedAt()).isNotNull();
            assertThat(r.getUpdatedAt()).isNotNull();
        });
        assertThat(jdbc.queryForObject("select count(*) from edms.shipment_document_selections where shipment_id = ?",
                Integer.class, shipment.getId())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select user_status from edms.shipment_document_selections where id = ?",
                String.class, found.get(0).getId())).isEqualTo("ACTIVE");
    }

    @Test
    void aSecondRowForTheSameShipmentAndTypeViolatesTheUniqueConstraint() {
        Shipment shipment = shipment();
        DocumentType invoice = type("INV");
        selections.saveAndFlush(row(shipment, invoice));

        assertThatThrownBy(() -> selections.saveAndFlush(row(shipment, invoice)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(selections.findByShipmentId(shipment.getId())).hasSize(1);
    }

    @Test
    void theSameTypeForAnotherShipmentIsAllowedAndRowsStayWithTheirShipment() {
        Shipment first = shipment();
        Shipment second = shipment();
        DocumentType invoice = type("INV");
        DocumentType packing = type("PL");
        selections.save(row(first, invoice));
        selections.save(row(second, invoice));
        selections.save(row(second, packing));

        assertThat(selections.findByShipmentId(first.getId())).hasSize(1);
        assertThat(selections.findByShipmentId(second.getId())).hasSize(2);
        assertThat(selections.findByShipmentId(UUID.randomUUID())).isEmpty();
    }

    @Test
    void deletingRowsRemovesThemAndPurgingTheShipmentTakesTheRestWithIt() {
        Shipment shipment = shipment();
        DocumentType invoice = type("INV");
        DocumentType packing = type("PL");
        ShipmentDocumentSelection removed = selections.save(row(shipment, invoice));
        selections.save(row(shipment, packing));

        selections.deleteAll(List.of(removed));
        assertThat(selections.findByShipmentId(shipment.getId())).extracting(r -> r.getDocumentType().getCode())
                .containsExactly(packing.getCode());

        jdbc.update("delete from edms.shipments where id = ?", shipment.getId());
        assertThat(selections.findByShipmentId(shipment.getId())).isEmpty();
    }

    @Test
    void aTypeAnyRowReferencesCannotBePurgedAtTheDatabase() {
        Shipment shipment = shipment();
        DocumentType invoice = type("INV");
        selections.save(row(shipment, invoice));

        assertThatThrownBy(() -> jdbc.update("delete from edms.document_types where id = ?", invoice.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(types.findById(invoice.getId())).isPresent();
    }

    /**
     * T008: the HTTP status of purging a document type that only a saved selection references. The type's reference
     * guard does not know selections, so the purge reaches the FK (RESTRICT); {@code AbstractCrudService.purge}
     * turns the violation into a {@code ConflictException}, which {@code GlobalExceptionHandler.handleConflict}
     * answers with 409. Nothing is removed.
     */
    @Test
    void purgingAnInactiveTypeThatASelectionReferencesAnswers409AndRemovesNothing() throws Exception {
        Shipment shipment = shipment();
        DocumentType invoice = type("INV");
        selections.save(row(shipment, invoice));
        delete("/document-types/" + invoice.getId()).expect(204); // soft delete: purge needs an inactive type

        Response purge = delete("/document-types/" + invoice.getId() + "/purge").expect(409);

        assertThat(purge.body().get("message").asString()).contains("still referenced by other records");
        assertThat(jdbc.queryForObject("select count(*) from edms.document_types where id = ?", Integer.class,
                invoice.getId())).isEqualTo(1);
        assertThat(selections.findByShipmentId(shipment.getId())).extracting(r -> r.getDocumentType().getId())
                .containsExactly(invoice.getId());
    }

    @Test
    void findPlainByIdReturnsTheShipmentAloneAndNothingForAnUnknownId() {
        Shipment shipment = shipment();

        assertThat(shipments.findPlainById(shipment.getId())).get().extracting(Shipment::getId)
                .isEqualTo(shipment.getId());
        assertThat(shipments.findPlainById(UUID.randomUUID())).isEmpty();
    }

    // ---- fixtures ----

    private static ShipmentDocumentSelection row(Shipment shipment, DocumentType type) {
        ShipmentDocumentSelection row = new ShipmentDocumentSelection();
        row.setShipment(shipment);
        row.setDocumentType(type);
        return row;
    }

    private Shipment shipment() {
        UUID customer = UUID.randomUUID();
        jdbc.update("insert into edms.customers(id, customer_code, company_name) values (?,?,?)",
                customer, "SC" + tag(), "Selection IT customer");
        customerIds.add(customer);
        UUID id = UUID.randomUUID();
        jdbc.update("insert into edms.shipments(id, shipment_number, customer_id) values (?,?,?)",
                id, "SIT-" + tag(), customer);
        shipmentIds.add(id);
        return shipments.findById(id).orElseThrow();
    }

    private DocumentType type(String codePrefix) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into edms.document_types(id, code, name) values (?,?,?)", id, codePrefix + tag(),
                "Selection IT type");
        typeIds.add(id);
        return types.findById(id).orElseThrow();
    }

    private static String tag() {
        return UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }
}
