-- ============================================================
-- V12__add_shipment_bl_and_booking_reference.sql
--
-- Adds two carrier references to shipments, both standard on
-- export shipping paperwork:
--   - bl_number: Bill of Lading number, known once the carrier
--     issues the B/L (usually after departure).
--   - booking_reference: carrier booking reference, known at
--     booking time.
--
-- Both are nullable: a shipment is normally created (PLANNED)
-- before either value exists.
-- ============================================================

SET search_path TO edms;

ALTER TABLE shipments
    ADD COLUMN bl_number VARCHAR(100),
    ADD COLUMN booking_reference VARCHAR(100);
