package com.almanara.edms.shipment.dto;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/**
 * The bulk items name each document type at most once. A null list, a null item and a null type id are valid here:
 * {@code @NotNull} reports those, so they are never mistaken for duplicates of each other.
 */
@Documented
@Constraint(validatedBy = DistinctDocumentTypes.Validator.class)
@Target({ ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER })
@Retention(RetentionPolicy.RUNTIME)
public @interface DistinctDocumentTypes {

    String message() default "Document types must be distinct.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<DistinctDocumentTypes, List<ShipmentBulkItemRequest>> {

        @Override
        public boolean isValid(List<ShipmentBulkItemRequest> items, ConstraintValidatorContext context) {
            if (items == null) {
                return true;
            }
            Set<UUID> seen = new HashSet<>();
            for (ShipmentBulkItemRequest item : items) {
                if (item != null && item.documentTypeId() != null && !seen.add(item.documentTypeId())) {
                    return false;
                }
            }
            return true;
        }
    }
}
