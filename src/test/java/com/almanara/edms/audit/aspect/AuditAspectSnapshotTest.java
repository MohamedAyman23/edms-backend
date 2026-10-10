package com.almanara.edms.audit.aspect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.Serializable;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.shipment.entity.Container;
import com.almanara.edms.shipment.entity.Shipment;

/**
 * BR-041: UPDATE / DELETE / PURGE audit rows get a flat snapshot as the old value, so a cyclic entity cannot fail the
 * audited mutation; failures of the audited call still propagate (no swallowing).
 */
class AuditAspectSnapshotTest {

    /** Stands in for an AbstractCrudService subclass: the aspect finds its repository() reflectively. */
    static class ShipmentService {
        final BaseRepository<BaseEntity, Serializable> repository;

        ShipmentService(BaseRepository<BaseEntity, Serializable> repository) {
            this.repository = repository;
        }

        @SuppressWarnings("unused") // called by the aspect through reflection
        private BaseRepository<BaseEntity, Serializable> repository() {
            return repository;
        }
    }

    private final AuditLogService audit = mock(AuditLogService.class);
    private final AuditAspect aspect = new AuditAspect(audit, mock(PlatformTransactionManager.class));
    @SuppressWarnings("unchecked")
    private final BaseRepository<BaseEntity, Serializable> repository = mock(BaseRepository.class);
    private final ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
    private final UUID id = UUID.randomUUID();
    private Shipment shipment;

    @BeforeEach
    void setUp() {
        shipment = new Shipment();
        shipment.setId(id);
        shipment.setShipmentNumber("SHP-1");
        Container container = new Container();
        container.setShipment(shipment); // a cycle: Shipment -> containers -> Container -> shipment
        shipment.getContainers().add(container);
        when(repository.findById(id)).thenReturn(Optional.of(shipment));
        when(joinPoint.getTarget()).thenReturn(new ShipmentService(repository));
    }

    @Test
    void updateRecordsAFlatSnapshotAsTheOldValueAndTheRequestAsTheNewOne() throws Throwable {
        Object request = new Object();
        when(joinPoint.getArgs()).thenReturn(new Object[] { id, request });

        aspect.auditUpdate(joinPoint);

        Object old = capturedOldValue("UPDATE", request);
        assertFlat(old);
    }

    @Test
    void deleteRecordsAFlatSnapshot() throws Throwable {
        when(joinPoint.getArgs()).thenReturn(new Object[] { id });

        aspect.auditDelete(joinPoint);

        assertFlat(capturedOldValue("DELETE", null));
    }

    @Test
    void purgeRecordsAFlatSnapshotCapturedBeforeTheCall() throws Throwable {
        when(joinPoint.getArgs()).thenReturn(new Object[] { id });
        when(joinPoint.proceed()).thenAnswer(inv -> {
            when(repository.findById(id)).thenReturn(Optional.empty()); // gone after purge
            return null;
        });

        aspect.auditPurge(joinPoint);

        assertFlat(capturedOldValue("PURGE", null));
    }

    @Test
    void anEntityThatIsGoneHasNoOldValue() throws Throwable {
        when(repository.findById(id)).thenReturn(Optional.empty());
        when(joinPoint.getArgs()).thenReturn(new Object[] { id });

        aspect.auditDelete(joinPoint);

        verify(audit).logAction(eq("Shipment"), eq(id.toString()), eq("DELETE"), eq(null), eq(null));
    }

    @Test
    void aFailureOfTheAuditedCallPropagatesAndWritesNoAuditRow() throws Throwable {
        when(joinPoint.getArgs()).thenReturn(new Object[] { id, new Object() });
        when(joinPoint.proceed()).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> aspect.auditUpdate(joinPoint)).isInstanceOf(IllegalStateException.class)
                .hasMessage("boom");

        verify(audit, never()).logAction(any(String.class), any(String.class), any(String.class), any(), any());
    }

    private Object capturedOldValue(String action, Object newValue) {
        ArgumentCaptor<Object> old = ArgumentCaptor.forClass(Object.class);
        verify(audit).logAction(eq("Shipment"), eq(id.toString()), eq(action), old.capture(), eq(newValue));
        return old.getValue();
    }

    private static void assertFlat(Object old) {
        assertThat(old).isInstanceOf(Map.class).isNotInstanceOf(BaseEntity.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> snapshot = (Map<String, Object>) old;
        assertThat(snapshot).containsEntry("shipmentNumber", "SHP-1").doesNotContainKey("containers");
    }
}
