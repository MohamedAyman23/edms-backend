package com.almanara.edms.shipment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.consignee.ConsigneeRepository;
import com.almanara.edms.containertype.ContainerTypeRepository;
import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.freightforwarder.FreightForwarderRepository;
import com.almanara.edms.incoterm.IncotermRepository;
import com.almanara.edms.notifyparty.NotifyPartyRepository;
import com.almanara.edms.port.PortRepository;
import com.almanara.edms.shipment.dto.ShipmentRequest;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.enums.ShipmentStatus;
import com.almanara.edms.shipment.mapper.ContainerMapper;
import com.almanara.edms.shipment.mapper.ShipmentMapper;
import com.almanara.edms.shipment.mapper.ShipmentMapperImpl;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shippingline.ShippingLineRepository;
import com.almanara.edms.shippingterm.ShippingTermRepository;

/**
 * Spec 011 CV (T016), data-loss guard (plan risk "Shipment update or CRUD clears custom_values"): the custom values are
 * written only by the custom-values endpoint. An ordinary shipment {@code PUT}, a status change and the shipment
 * mapper must leave a shipment's existing custom values exactly as they were, and a shipment created from a request
 * starts with none.
 */
class ShipmentCustomValuesDataLossGuardTest {

    private static final Map<String, String> VALUES = Map.of("consigneeRef", "ABC-1", "notes", "line1\nline2");

    private final ShipmentMapper realMapper = new ShipmentMapperImpl(mock(ContainerMapper.class));
    private final ShipmentRepository repository = mock(ShipmentRepository.class);
    private ShipmentService service;
    private UUID id;
    private Shipment existing;

    @BeforeEach
    void aShipmentWithCustomValues() {
        ShipmentMapper mapper = spy(new ShipmentMapperImpl(mock(ContainerMapper.class)));
        doReturn(null).when(mapper).toResponse(any()); // the response mapping needs the injected sub-mappers
        service = new ShipmentService(repository, mapper, mock(CustomerRepository.class),
                mock(ConsigneeRepository.class), mock(NotifyPartyRepository.class), mock(PortRepository.class),
                mock(IncotermRepository.class), mock(ShippingTermRepository.class),
                mock(ShippingLineRepository.class), mock(FreightForwarderRepository.class),
                mock(GeneratedDocumentRepository.class), mock(ContainerService.class), mock(ContainerMapper.class),
                mock(SequenceNumberService.class), mock(ContainerTypeRepository.class), mock(GovernmentFileService.class));
        id = UUID.randomUUID();
        existing = new Shipment();
        existing.setId(id);
        existing.setActive(true);
        existing.setShipmentNumber("SHP-26-10-001");
        existing.setStatus(ShipmentStatus.PLANNED);
        existing.setVessel("MV Old");
        existing.setCustomValues(VALUES);
        when(repository.findById(id)).thenReturn(Optional.of(existing));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    // ---- the mapper ----

    @Test
    void theMapperUpdateLeavesTheCustomValuesAlone() {
        realMapper.updateEntityFromRequest(request(null), existing);

        assertThat(existing.getVessel()).isEqualTo("MV New"); // the update really ran
        assertThat(existing.getCustomValues()).isEqualTo(VALUES);
    }

    @Test
    void theMapperUpdateDoesNotInventCustomValuesForAShipmentThatHasNone() {
        existing.setCustomValues(null);

        realMapper.updateEntityFromRequest(request(null), existing);

        assertThat(existing.getCustomValues()).isNullOrEmpty();
    }

    @Test
    void aShipmentBuiltFromARequestStartsWithoutCustomValues() {
        Shipment created = realMapper.toEntity(request(null));

        assertThat(created.getCustomValues()).isNullOrEmpty();
    }

    // ---- the service ----

    @Test
    void anOrdinaryShipmentUpdateKeepsTheCustomValues() {
        service.update(id, request(null));

        assertThat(existing.getVessel()).isEqualTo("MV New");
        assertThat(existing.getCustomValues()).isEqualTo(VALUES);
        verify(repository).save(existing);
    }

    @Test
    void anUpdateThatTriesToSetAStatusStillKeepsTheCustomValues() {
        service.update(id, request("DELIVERED"));

        assertThat(existing.getStatus()).isEqualTo(ShipmentStatus.PLANNED);
        assertThat(existing.getCustomValues()).isEqualTo(VALUES);
    }

    @Test
    void aStatusChangeKeepsTheCustomValues() {
        service.changeStatus(id, "CONFIRMED");

        assertThat(existing.getStatus()).isEqualTo(ShipmentStatus.CONFIRMED);
        assertThat(existing.getCustomValues()).isEqualTo(VALUES);
        verify(repository).save(existing);
    }

    private static ShipmentRequest request(String status) {
        return new ShipmentRequest(null, UUID.randomUUID(), null, null, null, null, null, null, null, null, null,
                "MV New", null, null, null, Instant.parse("2026-11-01T00:00:00Z"), null, status, null, null, null,
                null);
    }
}
