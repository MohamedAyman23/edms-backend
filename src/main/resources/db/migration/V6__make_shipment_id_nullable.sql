-- V6__make_shipment_id_nullable.sql
-- Allow containers to exist without being linked to a shipment
-- This enables standalone container creation and later attachment to a shipment.

ALTER TABLE containers ALTER COLUMN shipment_id DROP NOT NULL;