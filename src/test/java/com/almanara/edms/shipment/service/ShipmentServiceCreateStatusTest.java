package com.almanara.edms.shipment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.InvalidStateTransitionException;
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

/** Creation always starts at PLANNED; status changes go through the single transition policy. */
class ShipmentServiceCreateStatusTest {

    private final ShipmentRepository repository = mock(ShipmentRepository.class);
    private ShipmentService service;

    @BeforeEach
    void setUp() {
        ShipmentMapper mapper = spy(new ShipmentMapperImpl(mock(ContainerMapper.class)));
        doReturn(null).when(mapper).toResponse(any());
        service = new ShipmentService(repository, mapper, mock(CustomerRepository.class),
                mock(ConsigneeRepository.class), mock(NotifyPartyRepository.class), mock(PortRepository.class),
                mock(IncotermRepository.class), mock(ShippingTermRepository.class),
                mock(ShippingLineRepository.class), mock(FreightForwarderRepository.class),
                mock(GeneratedDocumentRepository.class), mock(ContainerService.class), mock(ContainerMapper.class),
                mock(SequenceNumberService.class), mock(ContainerTypeRepository.class), mock(GovernmentFileService.class));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "PLANNED", "planned" })
    void createStartsAtPlanned(String status) {
        service.create(request(status));

        ArgumentCaptor<Shipment> saved = ArgumentCaptor.forClass(Shipment.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(ShipmentStatus.PLANNED);
    }

    @ParameterizedTest
    @ValueSource(strings = { "DELIVERED", "RETURNED", "CONFIRMED", "garbage" })
    void createWithAnyOtherStatusIsRejectedAndNothingIsSaved(String status) {
        assertThatThrownBy(() -> service.create(request(status)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("A shipment is always created with status PLANNED; use PATCH /{id}/status to change it");

        verify(repository, never()).save(any());
    }

    @Test
    void legacyReturnedShipmentCanBeCancelledButNotReplanned() {
        UUID id = UUID.randomUUID();
        Shipment legacy = new Shipment();
        legacy.setId(id);
        legacy.setActive(true);
        legacy.setStatus(ShipmentStatus.RETURNED);
        when(repository.findById(id)).thenReturn(Optional.of(legacy));

        assertThatThrownBy(() -> service.changeStatus(id, "PLANNED"))
                .isInstanceOf(InvalidStateTransitionException.class);
        assertThat(legacy.getStatus()).isEqualTo(ShipmentStatus.RETURNED);

        service.changeStatus(id, "CANCELLED");
        assertThat(legacy.getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
    }

    @Test
    void changeStatusToANonLifecycleValueIsABadRequest() {
        UUID id = UUID.randomUUID();
        Shipment shipment = new Shipment();
        shipment.setId(id);
        shipment.setActive(true);
        shipment.setStatus(ShipmentStatus.PLANNED);
        when(repository.findById(id)).thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.changeStatus(id, "ON_HOLD")).isInstanceOf(BadRequestException.class);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.PLANNED);
    }

    private static ShipmentRequest request(String status) {
        return new ShipmentRequest("SHP-TEST-001", UUID.randomUUID(), null, null, null, null, null, null, null, null,
                null, "MV New", null, null, null, null, null, status, null, null, null, null);
    }
}
