# Feature: Shipment document auto-generation (PLANNED — not started)

**Status**: planned 2026-10-10. No design, code or tasks yet. Registry item BR-042 (Feature Request).
**Depends on**: spec 010 T029 (shipment–document link, committed) and T038 (audit fix); spec 009 FR-013.

## Intent (user request, 2026-10-10)

Users keep working the way they do today and gain one more way to get documents:

1. Create shipments and documents **independently** (unchanged).
2. **Link** an existing document to a shipment by hand (unchanged; `generated_documents.shipment_id`, rules in
   spec 009 FR-013 / contracts "Shipment–document link").
3. NEW: while **creating a shipment**, select the **document types** wanted; the system generates those documents
   from the shipment's master data using the templates configured for each type, and links them to the shipment.

## Constraints already decided elsewhere (do not re-decide here)

- The link is `generated_documents.shipment_id` only; a document linked to a different shipment is a 409.
- Numbering comes from the document type's `NumberingConfiguration`; templates are the published template version
  per document type and format (spec 010 D3/D4).
- Generation is asynchronous through the existing outbox/RabbitMQ path (`/documents/generate` flow); source-data
  authorization (`DocumentDataAccess`) and `SHIPMENT_READ` for linking apply to the requester.

## Open questions for the spec (to settle with `/speckit-specify` + `/speckit-clarify` when this starts)

- Is generation part of the shipment-create transaction (all-or-nothing) or queued afterwards (shipment always created,
  per-document status)? What does the response return for documents that cannot be generated (no published template)?
- Which document types are offered (all active types with a published template, or a configured subset)?
- Which formats (Excel/Word/PDF) and how the per-type format and signature are chosen.
- Permissions: shipment create plus document generate plus read of every table the template uses.
- Idempotency and retries (a shipment create that is retried must not generate twice); regenerate after a shipment edit.
- Frontend contract changes (request field for document types, response shape).

## Not in scope of the hardening cycle

Nothing here is implemented by specs 009/010. Its prerequisites, the link rules (BR-006, `64f2ce1`) and the audit fix
(BR-041, `02a3f23`), are committed; do not start the feature before the user approves a plan.
