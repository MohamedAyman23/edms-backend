package com.almanara.edms.shipment.dto;

/** How a document came to exist: created by the bulk path, or by any other path (spec 011 MARK). */
public enum BulkOrigin {
    BULK,
    OTHER
}
