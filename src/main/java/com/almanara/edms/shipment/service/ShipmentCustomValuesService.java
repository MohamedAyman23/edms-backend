package com.almanara.edms.shipment.service;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.generated.DocumentDataAuditSummary;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;

import lombok.RequiredArgsConstructor;

/**
 * A shipment's custom values (spec 011 CV): the key/value strings that seed the runtime values of the documents
 * generated for it. {@code PUT} replaces the whole map under the shipment row lock and audits keys and a digest only,
 * never the values. Keys and values are stored exactly as given; master data is never touched.
 */
@Service
@RequiredArgsConstructor
public class ShipmentCustomValuesService {

    static final int MAX_ENTRIES = 100;
    static final int MAX_KEY_LENGTH = 100;
    static final int MAX_VALUE_LENGTH = 1_000;

    private static final String AUDIT_ENTITY_TYPE = "Shipment";
    private static final String AUDIT_UPDATE = "CUSTOM_VALUES_UPDATE";

    private final ShipmentRepository shipments;
    private final AuditLogService auditLogService;

    /** A copy of the stored values; empty when none are stored. */
    @Transactional(readOnly = true)
    public Map<String, String> get(UUID shipmentId) {
        Shipment shipment = shipments.findPlainById(shipmentId).filter(Shipment::isActive)
                .orElseThrow(() -> shipmentNotFound(shipmentId));
        return copyOf(shipment.getCustomValues());
    }

    /**
     * Replaces the whole map (an empty map clears it) and returns what was stored. The cached shipments are evicted
     * as by every other shipment write (AUD-20).
     */
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public Map<String, String> replace(UUID shipmentId, Map<String, String> values) {
        validate(values);
        Shipment shipment = shipments.findByIdForUpdate(shipmentId).filter(Shipment::isActive)
                .orElseThrow(() -> shipmentNotFound(shipmentId));
        Map<String, String> before = copyOf(shipment.getCustomValues());
        Map<String, String> after = new HashMap<>(values);
        shipment.setCustomValues(after);
        shipments.save(shipment);
        auditLogService.logAction(AUDIT_ENTITY_TYPE, shipmentId.toString(), AUDIT_UPDATE,
                DocumentDataAuditSummary.ofRuntimeValues(before), DocumentDataAuditSummary.ofRuntimeValues(after));
        return copyOf(after);
    }

    private static void validate(Map<String, String> values) {
        if (values == null) {
            throw new BadRequestException("Custom values are required");
        }
        if (values.size() > MAX_ENTRIES) {
            throw new BadRequestException("At most " + MAX_ENTRIES + " custom values are allowed");
        }
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key == null || key.isBlank()) {
                throw new BadRequestException("Custom value keys must not be blank");
            }
            if (key.length() > MAX_KEY_LENGTH) {
                throw new BadRequestException("Custom value keys are limited to " + MAX_KEY_LENGTH + " characters");
            }
            if (value == null) {
                throw new BadRequestException("Custom values must not be null");
            }
            if (value.length() > MAX_VALUE_LENGTH) {
                throw new BadRequestException(
                        "Custom values are limited to " + MAX_VALUE_LENGTH + " characters");
            }
        }
    }

    private static Map<String, String> copyOf(Map<String, String> values) {
        return values == null ? new HashMap<>() : new HashMap<>(values);
    }

    private static ResourceNotFoundException shipmentNotFound(UUID shipmentId) {
        return new ResourceNotFoundException("Shipment not found: " + shipmentId);
    }
}
