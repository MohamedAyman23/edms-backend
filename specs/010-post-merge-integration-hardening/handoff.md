# Handoff — Spec 010: Post-Merge Integration Hardening and Numbering Reconciliation

Updated 2026-10-10 (HEAD `64f2ce1`). **Start here.** Then read [tasks.md](tasks.md), [spec.md](spec.md),
[research.md](research.md); the tracking index is the untracked `BUG-REGISTRY.md` at the repo root. Do not repeat the
merge, security or numbering audits (evidence: [spec 009 handoff](../009-remote-main-integration/handoff.md)).
VERIFIED = checked with a command or test on 2026-10-10 unless labelled INFERENCE or OPEN.

## 1. Git state

- Branch `main`. The code state is `64f2ce171c5a29c90276a6687a98929dc4a9ea93` (`fix(shipment): unify document linking behavior`, BR-006)
  on `02a3f23cb1c541636caa55344ce27562750736a5` (`fix(audit): snapshot entity state safely`, BR-041); this handoff and
  `specs/011-shipment-document-auto-generation/spec.md` are committed after them as `docs(spec): prepare shipment auto-generation
  handoff` (the newest commit; documentation only). `main...origin/main` is ahead by 21, 0 behind (last fetched `origin/main` =
  `d80adc5`). **Nothing has been pushed.** No branches, tags or stashes.
- No tracked change is pending. The registry `BUG-REGISTRY.md` (mine) stays untracked until you say otherwise.
- Untracked, pre-existing, never stage unless asked: `EDMS-BUG-AUDIT.md`, `SECURITY-HANDOFF.md`,
  `specs/004-document-engine-hardening/`, `specs/006-email-delivery-hardening/`, `specs/009-remote-main-integration/`.
- `.specify/feature.json` (gitignored local pointer) points at this spec.

## 2. Local commits (none pushed)

| Commit | Subject |
|---|---|
| `7adcd66` | style: reformat DocumentGenerationController (formatting only) |
| `c7d8125` | fix(db): renumber local system metrics permission migration V19 to V23 |
| `cf34d55` | merge: integrate origin/main (keep F1–F8; 401/503 entry point; ID-based self-status check) |
| `e25399e`, `cb0731c` | numbering: isolate configuration state, prevent sequence races, protect issued history (T015–T020, T034, T036) |
| `0cada53` | fix(document-type): remove duplicate numbering columns — **V24** (T022–T024, T013/T014) |
| `ed092c6` | fix(document-security): enforce source-data access and document edit states (BR-002, BR-003; T025, T026) |
| `100061b` | fix(document-engine): validate snapshots and preserve unsynced generation (BR-004, BR-005; T027, T028) |
| `02a3f23` | fix(audit): snapshot entity state safely (BR-041; T038) |
| `64f2ce1` | fix(shipment): unify document linking behavior (BR-006; T029) |

## 3. BR-041 (T038) and BR-006 (T029): committed, details

**BR-041 (found while verifying BR-006).** `PUT /documents/{id}`, `DELETE /documents/{id}` and `PUT /shipments/{id}`
returned 500 and rolled back, on the unchanged code too. Cause: `AuditAspect.fetchExistingEntity` handed the raw JPA
entity to the audit log; serializing it recurses on bidirectional associations (shipment <-> containers/documents) and
overflows the stack (the real error is hidden behind a `NoClassDefFoundError: TokenStreamLocation`, so the cause is
INFERENCE from the stack shape; the fix removes it). Fix: UPDATE, DELETE and PURGE audit rows take `EntityAuditSnapshot`
— a flat allowlisted map (scalar columns; a single-valued association as `<field>Id`; collections/maps/other objects and
secret-named fields omitted). The new value (request DTO), request redaction and the audit failure policy are unchanged.

**BR-006.** `generated_documents.shipment_id` is the only shipment–document link read or written
(`Shipment.documents` is now `@OneToMany(mappedBy)`; `shipment_documents` is unmapped, not dropped). Rules live in
`ShipmentDocumentLink` and are used by document create/update, the shipment attach/detach endpoints and shipment
create/update `documentIds`: same shipment = no-op; different shipment = 409 (never moved); attach/detach need a synced
`DRAFT`; a `FAILED` document must be returned to `DRAFT` through the normal workflow first (never auto-transitioned);
detach of a non-linked document, and unknown/inactive documents = 404. Replace-all is atomic over the active linked
documents (omitted = unchanged, `[]` = detach all active, inactive linked documents stay linked) under a pessimistic
lock on the shipment row (`ShipmentRepository.findByIdForUpdate`); document-side changes evict the shipment caches;
attach/detach and `documentIds` need `DOCUMENT_UPDATE` + `SHIPMENT_READ` in addition to the shipment permission; an
optimistic-lock conflict on these link paths only becomes 409 (`conflictOnConcurrentChange`, deliberately not global).

## 4. Test results (2026-10-10, disposable PostgreSQL 16 + Redis 7 containers, removed afterwards)

- Integration (`EDMS_TEST_JDBC_URL` → throwaway DB on port 55432, never `almanara_edms_dev`):
  `mvn -q test -Dtest='ShipmentDocumentLinkIT,CrudAuditIT,ShipmentDocumentIT,DocumentTypeIT,TemplateUploadIT'` →
  ShipmentDocumentLinkIT 18/18 (15 failed on the unchanged code), CrudAuditIT 3/3, ShipmentDocumentIT 3/3,
  DocumentTypeIT 11/11, TemplateUploadIT 1/1; 0 failures/errors/skips.
- Units: `EntityAuditSnapshotTest` 4, `AuditAspectSnapshotTest` 5, `ShipmentServiceDocumentLinksTest` 12,
  `ShipmentDocumentLinkAuthorizationTest` 3, `ShipmentDocumentLinkConcurrencyTest` 6. Negative controls: with the raw
  entity restored 6 of the 8 BR-041 tests fail (including the original 500); without cache eviction the document-side
  list test fails.
- Focused regression set (45 classes: audit, shipment, generated-document, document-engine, selection, controller
  authorization, email controllers): 489 tests, 0 failures/errors/skips. `git diff --check` clean (LF/CRLF warnings only).
- The full suite was not run in this session (last full run: 1,473 tests, 0 failures, at the V24 working tree).

## 5. Decisions in force

- `NumberingConfiguration` is the only numbering source; V19–V22 are shared and never edited; V24 (committed
  locally) drops the V22 numbering duplicates (configuration wins) and **must not reach any shared, staging, demo or
  production database, nor be pushed toward one, until T003/T004 (database history) are answered and that database's
  numbering data is compared (T037 / BR-001).**
- FR-013 (spec 009): `shipment_id` authoritative; legacy `shipment_documents` untouched until T047 (needs database
  evidence and a compatibility review). Legacy-only rows are no longer visible through the API.
- Row field names in snapshots and runtime-value keys are not validated (contract: "registered tables only") — open.
- Unsync keeps its original status rule (refused only in ISSUED/ARCHIVED/CANCELLED); whether to limit it to
  DRAFT/FAILED is an open decision.

## 6. Outstanding

- Gates: T003/T004/T037 (BR-001), BR-009 (R2 key rotation), T008 (FR-015 wording), T035 (BR-012: may a soft-deleted
  numbering configuration allocate numbers?).
- Registry candidates not started: BR-008 (F9 exception messages), BR-039 (customer email lookup, UNVERIFIED), B9/D01–D09/
  D13 tracing, BR-010 (deploy ports), BR-014 (container/government-file cache eviction), BR-021, BR-030.
- T031–T033 closure (full suite, push only on instruction).

## 7. Next planned feature (not started)

[Shipment document auto-generation](../011-shipment-document-auto-generation/spec.md) (registry BR-042): users create
shipments and documents independently, link them manually, or select document types during shipment creation to have
documents generated from the shipment master data and the configured templates. Plan it only after you approve it; start with `/speckit-specify` and `/speckit-clarify` for that spec.

## 8. Not allowed without explicit authorization

Push, pull, fetch, reset, restore, amend, stash, rebase, branch creation, broad staging (`git add .`/`-A`), commits
without an approved message, database writes or inspection of non-authorized databases, editing shared migrations,
unrelated cleanup, and running `/speckit-plan` or `/speckit-tasks` on existing specs (they regenerate whole files).
