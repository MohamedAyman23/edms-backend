# API Behavior Contract

## Shipment–document link and document sync

Authoritative and unchanged: [spec 009 contracts](../../009-remote-main-integration/contracts/api-behavior.md)
("Generated documents (Phase 4)" and "Shipment–document link", including the locking protocol). This spec
implements them; it does not restate or change them.

## Document types and numbering (D3 = B, D4 = B, Q4 — decided 2026-10-09)

| Endpoint | Current behavior on `main` (VERIFIED, remote code) | Target |
|---|---|---|
| `POST/PUT /api/v1/document-types` | Accepts `numberingPrefix`, `numberingSuffix`, `numberingPadding`, `numberingSequenceStart`, `resetPolicy`, `defaultTemplateId`; writes them to `document_types` and the configuration; a PUT without them clears the scheme | Fields accepted and returned as pass-throughs, stored only in `NumberingConfiguration`; `defaultTemplateId` stored on the type (D4). Omitted/`null` numbering field → configuration value unchanged; an update never clears a configuration or deactivates a counter; omitted/`null` `defaultTemplateId` → cleared (Q4) |
| `GET /api/v1/document-types/{id}` | Returns the type's numbering fields and `defaultTemplateId` | Numbering fields read from `NumberingConfiguration`; `defaultTemplateId`/`defaultTemplateName` from the type |
| `/api/v1/numbering/configurations` CRUD | Sole numbering API before the merge; now also mirrors to the type (`publishSchemeTo`) | Sole place to configure numbering; no mirroring; scheme change refused once numbers are issued (409); scheme longer than 50 characters refused (400) |
| Document create without `format` | Falls back to the type's default template format, else `PDF` | Unchanged: request format, else the type's default template format, else `PDF` (D4) |

Document-type numbering details (approved 2026-10-09 after the T018 review):

- **Response without an active configuration** (none, or soft-deleted): `numberingPrefix` and `numberingSuffix`
  `null`, `numberingPadding` 6, `numberingSequenceStart` 1, `resetPolicy` `NEVER`.
- **No active configuration, request echoes that shape** (prefix and suffix omitted, `null` or blank; padding,
  start and policy omitted, `null` or equal to 6 / 1 / `NEVER`): no-op, so a read-then-PUT round trip succeeds.
- **No configuration, other numbering values**: a non-blank `numberingPrefix` creates the configuration (padding
  6, start 1, `NEVER` unless given); without one → 400 (a blank prefix counts as omitted).
- **Soft-deleted configuration, other numbering values**: 409 ("deactivated"); the row is never edited or
  reactivated by a document-type create/update; manage it through `/api/v1/numbering/configurations`.
- **Active configuration**: a blank `numberingPrefix` → 400; a blank `numberingSuffix` removes the suffix. A blank
  and an absent suffix compare equal, so sending either for a series without a suffix is a no-op; other changes to
  an issued series → 409 (FR-005).
