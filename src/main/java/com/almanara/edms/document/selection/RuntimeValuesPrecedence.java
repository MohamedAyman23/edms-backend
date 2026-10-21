package com.almanara.edms.document.selection;

import java.util.HashMap;
import java.util.Map;

/**
 * The runtime values of a document created by bulk generation (spec 011 CV): the shipment's custom values overlaid key
 * by key by the item's runtime values. The item wins, including an explicit empty string; a null item value means "not
 * provided" and leaves the shipment value (or no key) in place. The result is a fresh map owned by the document,
 * independent of both inputs.
 */
public final class RuntimeValuesPrecedence {

    private RuntimeValuesPrecedence() {
    }

    /** A new, mutable map; a null input behaves as an empty map. Neither input is changed or aliased. */
    public static Map<String, String> merge(Map<String, String> shipmentValues, Map<String, String> itemValues) {
        Map<String, String> merged = shipmentValues == null ? new HashMap<>() : new HashMap<>(shipmentValues);
        if (itemValues != null) {
            itemValues.forEach((key, value) -> {
                if (value != null) {
                    merged.put(key, value);
                }
            });
        }
        return merged;
    }
}
