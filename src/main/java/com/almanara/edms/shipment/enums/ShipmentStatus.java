package com.almanara.edms.shipment.enums;

/**
 * Enum representing the possible statuses of a shipment.
 * Only PLANNED, CONFIRMED, IN_TRANSIT, ARRIVED, DELIVERED and CANCELLED are part of the v1 lifecycle (see
 * {@code ShipmentStatusPolicy}); the other values are kept because stored rows may hold them, and such a shipment
 * can only be cancelled.
 */
public enum ShipmentStatus {
    /** Planned but not yet confirmed. */
    PLANNED,
    /** Confirmed by customer/shipper. */
    CONFIRMED,
    /** In transit (on the water/air). */
    IN_TRANSIT,
    /** Arrived at destination. */
    ARRIVED,
    /** Delivered to final consignee. */
    DELIVERED,
    /** Cancelled. */
    CANCELLED,
    /** Returned to shipper. */
    RETURNED,
    /** Shipment is on hold. */
    ON_HOLD,
    /** Shipment is delayed. */
    DELAYED,
    /** Shipment is lost. */
    LOST,
    /** Shipment is damaged. */
    DAMAGED,
    /** Shipment is under inspection. */
    UNDER_INSPECTION,
    /** Shipment is awaiting customs clearance. */
    AWAITING_CUSTOMS_CLEARANCE,
    /** Shipment is cleared by customs. */
    CLEARED_BY_CUSTOMS,
    /** Shipment is rejected by customs. */
    REJECTED_BY_CUSTOMS,
    /** Shipment is partially delivered. */
    PARTIALLY_DELIVERED,
    /** Shipment is partially returned. */
    PARTIALLY_RETURNED,
    /** Shipment is partially damaged. */
    PARTIALLY_DAMAGED,
    /** Shipment is partially lost. */
    PARTIALLY_LOST,
    /** Shipment is partially on hold. */
    PARTIALLY_ON_HOLD,
    /** Shipment is partially delayed. */
    PARTIALLY_DELAYED,
    /** Shipment is partially under inspection. */
    PARTIALLY_UNDER_INSPECTION,
    /** Shipment is partially awaiting customs clearance. */
    PARTIALLY_AWAITING_CUSTOMS_CLEARANCE,
    /** Shipment is partially cleared by customs. */
    PARTIALLY_CLEARED_BY_CUSTOMS,
    /** Shipment is partially rejected by customs. */
    PARTIALLY_REJECTED_BY_CUSTOMS
}