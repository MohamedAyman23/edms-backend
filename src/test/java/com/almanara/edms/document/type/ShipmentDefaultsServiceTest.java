package com.almanara.edms.document.type;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.template.repository.PublishedFormat;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.dto.DocumentTypeRequest;
import com.almanara.edms.document.type.dto.ShipmentDefaultDetail;
import com.almanara.edms.document.type.dto.ShipmentDefaultSummary;
import com.almanara.edms.document.type.dto.ShipmentDefaultView;
import com.almanara.edms.document.type.entity.DocumentType;

/**
 * Spec 011 DEF (T004): the shipment default document types. {@code PUT} replaces the whole set with 1-50 distinct
 * active types, audited with before/after ids, and touches no other flag; the permission-split view; and the
 * document-type request/mapper path can neither set nor clear the flag.
 */
class ShipmentDefaultsServiceTest {

    private final DocumentTypeRepository types = mock(DocumentTypeRepository.class);
    private final TemplateVersionRepository templateVersions = mock(TemplateVersionRepository.class);
    private final NumberingService numbering = mock(NumberingService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final ShipmentDefaultsService service = new ShipmentDefaultsService(types,
            new DocumentTypeReadiness(templateVersions, numbering), audit);

    private DocumentType invoice;
    private DocumentType packing;

    @BeforeEach
    void readyTypes() {
        invoice = type("INV", "Invoice", true, false);
        packing = type("PL", "Packing list", true, false);
        when(templateVersions.findPublishedFormatsByDocumentTypeIds(anyCollection())).thenReturn(List.of());
        when(numbering.findActiveByDocumentTypeIds(anyCollection())).thenReturn(Map.of());
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of());
    }

    // ---- replace ----

    @Test
    void replaceSetsTheRequestedTypesAndClearsTheOthers() {
        DocumentType old = type("OLD", "Old default", true, true);
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of(old));
        when(types.findAllById(any())).thenReturn(List.of(invoice, packing));

        service.replace(List.of(invoice.getId(), packing.getId()), true);

        assertThat(invoice.isShipmentDefault()).isTrue();
        assertThat(packing.isShipmentDefault()).isTrue();
        assertThat(old.isShipmentDefault()).isFalse();
    }

    @Test
    void replaceTouchesNothingButTheFlag() {
        DocumentType old = type("OLD", "Old default", true, true);
        old.setDescription("keep me");
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of(old));
        when(types.findAllById(any())).thenReturn(List.of(invoice));

        service.replace(List.of(invoice.getId()), true);

        assertThat(old.getName()).isEqualTo("Old default");
        assertThat(old.getDescription()).isEqualTo("keep me");
        assertThat(old.isActive()).isTrue();
        assertThat(invoice.getName()).isEqualTo("Invoice");
        assertThat(invoice.isActive()).isTrue();
    }

    @Test
    void replaceAuditsTheBeforeAndAfterIds() {
        DocumentType old = type("OLD", "Old default", true, true);
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of(old));
        when(types.findAllById(any())).thenReturn(List.of(invoice, packing));

        service.replace(List.of(packing.getId(), invoice.getId()), true);

        ArgumentCaptor<Object> before = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> after = ArgumentCaptor.forClass(Object.class);
        verify(audit).logAction(eq("DocumentType"), eq("shipment-defaults"), eq("SHIPMENT_DEFAULTS_UPDATE"),
                before.capture(), after.capture());
        assertThat(before.getValue()).isEqualTo(Map.of("documentTypeIds", List.of(old.getId())));
        assertThat(after.getValue()).isEqualTo(Map.of("documentTypeIds", List.of(packing.getId(), invoice.getId())));
    }

    @Test
    void replaceReturnsTheNewSetInCodeOrder() {
        when(types.findAllById(any())).thenReturn(List.of(packing, invoice));

        List<ShipmentDefaultView> result = service.replace(List.of(packing.getId(), invoice.getId()), false);

        assertThat(result).extracting(ShipmentDefaultView::code).containsExactly("INV", "PL");
    }

    @Test
    void replaceRejectsAnEmptyOrMissingList() {
        assertBadRequest(List.of());
        assertThatThrownBy(() -> service.replace(null, true)).isInstanceOf(BadRequestException.class);
        verify(types, never()).lockShipmentDefaults(anyLong());
    }

    @Test
    void replaceRejectsMoreThanFiftyTypes() {
        List<UUID> fiftyOne = IntStream.range(0, 51).mapToObj(i -> UUID.randomUUID()).toList();

        assertBadRequest(fiftyOne);
        verify(types, never()).lockShipmentDefaults(anyLong());
    }

    @Test
    void replaceTakesTheLockBeforeEveryRead() {
        when(types.findAllById(any())).thenReturn(List.of(invoice));

        service.replace(List.of(invoice.getId()), true);

        InOrder order = inOrder(types);
        order.verify(types).lockShipmentDefaults(ShipmentDefaultsService.LOCK_KEY);
        order.verify(types).findAllById(any());
        order.verify(types).findByShipmentDefaultTrueOrderByCodeAsc();
    }

    @Test
    void replaceAcceptsExactlyFiftyTypes() {
        List<DocumentType> fifty = IntStream.range(0, 50)
                .mapToObj(i -> type("T" + i, "Type " + i, true, false)).toList();
        when(types.findAllById(any())).thenReturn(fifty);

        assertThat(service.replace(fifty.stream().map(DocumentType::getId).toList(), true)).hasSize(50);
    }

    @Test
    void replaceRejectsDuplicateIds() {
        assertBadRequest(List.of(invoice.getId(), invoice.getId()));
        verify(types, never()).lockShipmentDefaults(anyLong());
    }

    @Test
    void replaceRejectsAnUnknownId() {
        when(types.findAllById(any())).thenReturn(List.of(invoice));

        assertBadRequest(List.of(invoice.getId(), UUID.randomUUID()));

        InOrder order = inOrder(types);
        order.verify(types).lockShipmentDefaults(ShipmentDefaultsService.LOCK_KEY);
        order.verify(types).findAllById(any());
    }

    @Test
    void replaceRejectsAnInactiveType() {
        packing.setActive(false);
        when(types.findAllById(any())).thenReturn(List.of(invoice, packing));

        assertBadRequest(List.of(invoice.getId(), packing.getId()));

        InOrder order = inOrder(types);
        order.verify(types).lockShipmentDefaults(ShipmentDefaultsService.LOCK_KEY);
        order.verify(types).findAllById(any());
    }

    private void assertBadRequest(List<UUID> ids) {
        assertThatThrownBy(() -> service.replace(ids, true)).isInstanceOf(BadRequestException.class);
        verify(types, never()).saveAll(any());
        verify(audit, never()).logAction(anyString(), anyString(), anyString(), any(), any());
    }

    // ---- list / permission split ----

    @Test
    void listReturnsOnlyIdCodeNameAndReadyWithoutDocumentTypeRead() {
        invoice.setShipmentDefault(true);
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of(invoice));
        when(templateVersions.findPublishedFormatsByDocumentTypeIds(anyCollection()))
                .thenReturn(List.of(new PublishedFormat(invoice.getId(), "PDF")));
        when(numbering.findActiveByDocumentTypeIds(anyCollection()))
                .thenReturn(Map.of(invoice.getId(), new NumberingConfiguration()));

        List<ShipmentDefaultView> result = service.list(false);

        assertThat(result).singleElement().isInstanceOf(ShipmentDefaultSummary.class);
        assertThat(Arrays.stream(ShipmentDefaultSummary.class.getRecordComponents()).map(c -> c.getName()))
                .containsExactly("id", "code", "name", "ready");
        assertThat(result.get(0).ready()).isTrue();
    }

    @Test
    void listReturnsFullReadinessWithDocumentTypeRead() {
        invoice.setShipmentDefault(true);
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of(invoice));
        when(templateVersions.findPublishedFormatsByDocumentTypeIds(anyCollection())).thenReturn(
                List.of(new PublishedFormat(invoice.getId(), "PDF"), new PublishedFormat(invoice.getId(), "EXCEL")));
        when(numbering.findActiveByDocumentTypeIds(anyCollection()))
                .thenReturn(Map.of(invoice.getId(), new NumberingConfiguration()));

        ShipmentDefaultDetail detail = (ShipmentDefaultDetail) service.list(true).get(0);

        assertThat(detail.ready()).isTrue();
        assertThat(detail.reason()).isNull();
        assertThat(detail.publishedFormats()).containsExactlyInAnyOrder("PDF", "EXCEL");
    }

    @Test
    void listExplainsWhyATypeIsNotReady() {
        DocumentType inactive = type("INA", "Inactive", false, true);
        DocumentType noTemplate = type("NOT", "No template", true, true);
        DocumentType noNumbering = type("NON", "No numbering", true, true);
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of(inactive, noNumbering, noTemplate));
        when(templateVersions.findPublishedFormatsByDocumentTypeIds(anyCollection()))
                .thenReturn(List.of(new PublishedFormat(inactive.getId(), "PDF"),
                        new PublishedFormat(noNumbering.getId(), "PDF")));
        when(numbering.findActiveByDocumentTypeIds(anyCollection())).thenReturn(Map.of());

        List<ShipmentDefaultView> result = service.list(true);

        assertThat(result).extracting(v -> ((ShipmentDefaultDetail) v).reason())
                .containsExactly("TYPE_INACTIVE", "NUMBERING_INACTIVE", "NO_TEMPLATE");
        assertThat(result).extracting(ShipmentDefaultView::ready).containsOnly(false);
    }

    @Test
    void listReadsTemplatesAndNumberingOncePerCallNotPerType() {
        List<DocumentType> many = new ArrayList<>();
        IntStream.range(0, 10).forEach(i -> many.add(type("T" + i, "Type " + i, true, true)));
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(many);

        service.list(true);

        verify(templateVersions).findPublishedFormatsByDocumentTypeIds(anyCollection());
        verify(numbering).findActiveByDocumentTypeIds(anyCollection());
    }

    // ---- the flag is not reachable through the document-type request path ----

    @Test
    void aDocumentTypeUpdateCannotClearTheFlag() {
        DocumentTypeMapper mapper = Mappers.getMapper(DocumentTypeMapper.class);
        DocumentType stored = type("INV", "Invoice", true, true);

        mapper.updateEntityFromRequest(request("Invoice renamed"), stored);

        assertThat(stored.getName()).isEqualTo("Invoice renamed");
        assertThat(stored.isShipmentDefault()).isTrue();
    }

    @Test
    void aDocumentTypeUpdateCannotSetTheFlag() {
        DocumentTypeMapper mapper = Mappers.getMapper(DocumentTypeMapper.class);
        DocumentType stored = type("INV", "Invoice", true, false);

        mapper.updateEntityFromRequest(request("Invoice renamed"), stored);

        assertThat(stored.isShipmentDefault()).isFalse();
    }

    @Test
    void aNewDocumentTypeIsNeverADefault() {
        DocumentTypeMapper mapper = Mappers.getMapper(DocumentTypeMapper.class);

        assertThat(mapper.toEntity(request("New type")).isShipmentDefault()).isFalse();
    }

    @Test
    void theDocumentTypeRequestAndResponseCarryNoFlag() {
        assertThat(Arrays.stream(DocumentTypeRequest.class.getRecordComponents()).map(c -> c.getName()))
                .noneMatch(n -> n.toLowerCase().contains("shipmentdefault"));
        assertThat(Arrays.stream(com.almanara.edms.document.type.dto.DocumentTypeResponse.class.getRecordComponents())
                .map(c -> c.getName())).noneMatch(n -> n.toLowerCase().contains("shipmentdefault"));
    }

    private static DocumentTypeRequest request(String name) {
        return new DocumentTypeRequest(null, name, null, null, null, null, null, null, null);
    }

    private static DocumentType type(String code, String name, boolean active, boolean shipmentDefault) {
        DocumentType t = new DocumentType();
        t.setId(UUID.randomUUID());
        t.setCode(code);
        t.setName(name);
        t.setActive(active);
        t.setShipmentDefault(shipmentDefault);
        return t;
    }
}
