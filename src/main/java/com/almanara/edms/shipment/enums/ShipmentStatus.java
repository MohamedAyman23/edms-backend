package com.almanara.edms.shipment.enums;

/**
 * Enum representing the possible statuses of a shipment.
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
    CANCELLED
}