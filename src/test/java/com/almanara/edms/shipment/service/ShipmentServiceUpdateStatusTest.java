package com.almanara.edms.shipment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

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

/** B4: PUT /shipments/{id} must not change (or reset) the status; only PATCH /{id}/status does. */
class ShipmentServiceUpdateStatusTest {

    private final ShipmentRepository repository = mock(ShipmentRepository.class);
    private ShipmentService service;
    private UUID id;
    private Shipment existing;

    @BeforeEach
    void setUp() {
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
        existing.setVessel("MV Old");
        when(repository.findById(id)).thenReturn(Optional.of(existing));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @ParameterizedTest
    @EnumSource(value = ShipmentStatus.class, names = { "PLANNED", "IN_TRANSIT", "DELIVERED", "CANCELLED" })
    void putWithoutStatusKeepsTheStatusAndStillUpdatesTheOtherFields(ShipmentStatus current) {
        existing.setStatus(current);

        service.update(id, request(null));

        assertThat(existing.getStatus()).isEqualTo(current);
        assertThat(existing.getVessel()).isEqualTo("MV New");
        verify(repository).save(existing);
    }

    @Test
    void putCannotJumpTheTransitionGraph() {
        existing.setStatus(ShipmentStatus.PLANNED);

        service.update(id, request("DELIVERED"));

        assertThat(existing.getStatus()).isEqualTo(ShipmentStatus.PLANNED);
        assertThat(existing.getVessel()).isEqualTo("MV New");
    }

    @Test
    void putCannotReopenACancelledShipment() {
        existing.setStatus(ShipmentStatus.CANCELLED);

        service.update(id, request("PLANNED"));

        assertThat(existing.getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
    }

    private static ShipmentRequest request(String status) {
        return new ShipmentRequest(null, UUID.randomUUID(), null, null, null, null, null, null, null, null, null,
                "MV New", null, null, null, null, null, status, null, null, null, null);
    }
}
