package com.almanara.edms.shipment.service;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.InvalidStateTransitionException;
import com.almanara.edms.shipment.enums.ShipmentStatus;

/**
 * Single source of truth for the v1 shipment status lifecycle. A shipment is created as PLANNED and then moves only
 * through the table below. Only the six lifecycle statuses can be targeted; other enum values may still be stored on
 * legacy rows, and such a shipment can only be cancelled.
 */
public final class ShipmentStatusPolicy {

    private static final Map<ShipmentStatus, Set<ShipmentStatus>> TRANSITIONS = new EnumMap<>(ShipmentStatus.class);

    static {
        TRANSITIONS.put(ShipmentStatus.PLANNED, EnumSet.of(ShipmentStatus.CONFIRMED, ShipmentStatus.CANCELLED));
        TRANSITIONS.put(ShipmentStatus.CONFIRMED, EnumSet.of(ShipmentStatus.IN_TRANSIT, ShipmentStatus.CANCELLED));
        TRANSITIONS.put(ShipmentStatus.IN_TRANSIT, EnumSet.of(ShipmentStatus.ARRIVED, ShipmentStatus.CANCELLED));
        TRANSITIONS.put(ShipmentStatus.ARRIVED, EnumSet.of(ShipmentStatus.DELIVERED, ShipmentStatus.CANCELLED));
        TRANSITIONS.put(ShipmentStatus.DELIVERED, EnumSet.noneOf(ShipmentStatus.class));
        TRANSITIONS.put(ShipmentStatus.CANCELLED, EnumSet.noneOf(ShipmentStatus.class));
    }

    private ShipmentStatusPolicy() {
    }

    public static boolean isLifecycleStatus(ShipmentStatus status) {
        return TRANSITIONS.containsKey(status);
    }

    public static ShipmentStatus initialStatus() {
        return ShipmentStatus.PLANNED;
    }

    /** A new shipment always starts at PLANNED: a blank status or "PLANNED" (any case) is accepted, nothing else. */
    public static void assertCreatable(String requestedStatus) {
        if (requestedStatus == null || requestedStatus.isBlank()) {
            return;
        }
        if (!initialStatus().name().equalsIgnoreCase(requestedStatus.trim())) {
            throw new BadRequestException(
                    "A shipment is always created with status PLANNED; use PATCH /{id}/status to change it");
        }
    }

    /** Rejects a target outside the lifecycle (400) or a move the table does not allow (invalid transition). */
    public static void assertTransition(ShipmentStatus from, ShipmentStatus to) {
        if (!isLifecycleStatus(to)) {
            throw new BadRequestException("Status " + to + " is not part of the shipment lifecycle");
        }
        if (from == to) {
            return;
        }
        if (!isLifecycleStatus(from)) {
            // legacy row: cancelling is the only way out
            if (to != ShipmentStatus.CANCELLED) {
                throw new InvalidStateTransitionException("Invalid transition: " + from + " → " + to
                        + " (a legacy status can only be cancelled)");
            }
            return;
        }
        if (from == ShipmentStatus.DELIVERED) {
            throw new InvalidStateTransitionException("Delivered shipments cannot be changed.");
        }
        if (from == ShipmentStatus.CANCELLED) {
            throw new InvalidStateTransitionException("Cannot transition from CANCELLED state.");
        }
        if (!TRANSITIONS.get(from).contains(to)) {
            throw new InvalidStateTransitionException("Invalid transition: " + from + " → " + to);
        }
    }
}
