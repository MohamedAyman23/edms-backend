package com.almanara.edms.shipment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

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
import com.almanara.edms.shipment.mapper.ContainerMapper;
import com.almanara.edms.shipment.mapper.ShipmentMapper;
import com.almanara.edms.shipment.mapper.ShipmentMapperImpl;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shippingline.ShippingLineRepository;
import com.almanara.edms.shippingterm.ShippingTermRepository;

/** PUT /shipments/{id} without a shipment number must keep the stored (NOT NULL) number. */
class ShipmentServiceUpdateNumberTest {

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
    @NullSource
    @ValueSource(strings = { "", "   " })
    void putWithoutANumberKeepsTheStoredNumberAndStillUpdatesTheOtherFields(String number) {
        service.update(id, request(number));

        assertThat(existing.getShipmentNumber()).isEqualTo("SHP-26-10-001");
        assertThat(existing.getVessel()).isEqualTo("MV New");
    }

    @Test
    void putWithANewNumberStillChangesIt() {
        when(repository.findByShipmentNumber("SHP-26-10-099")).thenReturn(Optional.empty());

        service.update(id, request("SHP-26-10-099"));

        assertThat(existing.getShipmentNumber()).isEqualTo("SHP-26-10-099");
    }

    private static ShipmentRequest request(String shipmentNumber) {
        return new ShipmentRequest(shipmentNumber, UUID.randomUUID(), null, null, null, null, null, null, null, null,
                null, "MV New", null, null, null, null, null, null, null, null, null, null);
    }
}
