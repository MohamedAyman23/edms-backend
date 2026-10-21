package com.almanara.edms.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;

import com.almanara.edms.audit.entity.AuditLog;
import com.almanara.edms.audit.repository.AuditLogRepository;
import com.almanara.edms.audit.service.AuditLogService;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 S1 evidence (E4): characterizes what the existing {@link AuditLogService} does when a value cannot be
 * serialized (AuditLogService.java:108-117 catches JacksonException and still saves the row). Pure unit test with the
 * real ObjectMapper and a controlled failing value; it documents today's behavior and changes nothing. It is the
 * baseline for the later pre-serialization guard (not implemented here).
 */
class AuditLogServiceSerializationFailureTest {

    /** Serializing this fails: the getter throws. */
    public static class Exploding {
        public String getBoom() {
            throw new IllegalStateException("controlled serialization failure");
        }
    }

    private final AuditLogRepository repository = mock(AuditLogRepository.class);
    private final ObjectMapper mapper = JsonMapper.builder().build();
    private final AuditLogService service = new AuditLogService(repository, mapper, mock(PlatformTransactionManager.class));

    private AuditLog saved() {
        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(repository, times(1)).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void controlAValidMapIsSerializedAndSaved() {
        service.logAction("Shipment", "s-1", "BULK_DOCUMENT_GENERATION", null,
                Map.of("items", 2, "outcomes", Map.of("QUEUED", List.of("INV"))));

        AuditLog row = saved();
        assertThat(row.getNewValue()).contains("\"items\":2").contains("QUEUED").contains("INV");
        assertThat(row.getOldValue()).isNull();
    }

    @Test
    void aFailingNewValueDoesNotThrowAndTheRowIsSavedWithoutIt() {
        Logger log = (Logger) LoggerFactory.getLogger(AuditLogService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        log.addAppender(appender);
        try {
            service.logAction("Shipment", "s-1", "BULK_DOCUMENT_GENERATION", null, new Exploding());
        } finally {
            log.detachAppender(appender);
        }

        AuditLog row = saved();
        System.out.println("[S1-EVIDENCE] E4 failing newValue: row saved, entityType=" + row.getEntityType()
                + " action=" + row.getAction() + " newValue=" + row.getNewValue() + " warnings="
                + appender.list.stream().filter(e -> e.getLevel().toString().equals("WARN"))
                        .map(ILoggingEvent::getFormattedMessage).toList());
        assertThat(row.getEntityType()).isEqualTo("Shipment");
        assertThat(row.getEntityId()).isEqualTo("s-1");
        assertThat(row.getAction()).isEqualTo("BULK_DOCUMENT_GENERATION");
        assertThat(row.getNewValue()).as("the payload is silently missing").isNull();
        assertThat(appender.list).anyMatch(e -> e.getLevel().toString().equals("WARN"));
    }

    @Test
    void aFailingNewValueKeepsAValidOldValue() {
        service.logAction("Shipment", "s-1", "X", Map.of("k", "v"), new Exploding());

        AuditLog row = saved();
        assertThat(row.getOldValue()).contains("\"k\":\"v\"");
        assertThat(row.getNewValue()).isNull();
    }

    @Test
    void theClosedWorldPayloadShapeTheFinalizerWouldUseSerializesWithTheSameMapper() {
        Map<String, Object> payload = Map.of("requestId", "00000000-0000-0000-0000-000000000001", "items", 3,
                "outcomes", new java.util.TreeMap<>(Map.of("QUEUED", List.of("INV"), "UNRESOLVED", List.of("PL"))));

        assertThat(mapper.writeValueAsString(mapper.valueToTree(payload))).contains("UNRESOLVED");
        service.logAction("Shipment", "s-1", "BULK_DOCUMENT_GENERATION", null, payload);
        verify(repository, times(1)).save(any(AuditLog.class));
        assertThat(saved().getNewValue()).isNotNull();
    }
}
