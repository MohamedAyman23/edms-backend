# Feature: Shipment document auto-generation — bulk generation from a shipment (IMPLEMENTED, UNCOMMITTED — not released)

**Status (2026-10-20, supersedes the 2026-10-15 line below and the title's earlier "PLANNED — not started")**:
implemented and verified in the uncommitted working tree; nothing is committed or released. Current completion,
evidence and gate state: [execution-plan.md](execution-plan.md) section 22 (traceability of the mandatory requirements
and AC1–AC14, gate matrix) and [evidence.md](evidence.md). Statements below such as "Nothing here is implemented" are
historical for the date they carry.

**Status (2026-10-15)**: planning closed; implementation in progress and uncommitted. The authoritative plan, contracts
and task graph are in [final-plan.md](final-plan.md) (section 13) and the owner decisions in [decisions.md](decisions.md);
[plan.md](plan.md) and [tasks.md](tasks.md) are kept for reference only. Registry item BR-042 (Feature Request).
**Normative decisions:** DEC-01..DEC-15 of 2026-10-15 are normative. The durable request ledger, V33, a `requestId` and the
states `PENDING`, `UNKNOWN` and `UNRESOLVED` are **not part of v1** and supersede nothing in this file; V33 stays parked.
Where this file still says "Superseded by plan", the plan meant is the parked ledger design, and the statement below it
(not the note) applies.
**Depends on**: spec 010 T029 (shipment–document link, committed; BR-006, `64f2ce1`) and T038 (audit fix; BR-041,
`02a3f23`); spec 009 FR-013.

Labels used below: **VERIFIED** = read in the code or seed files at HEAD `cc32464` on 2026-10-11, within the stated
limits. **RECOMMENDATION** = proposed default, not an approved requirement. **CLARIFICATION** = unresolved, owner
decision needed. Nothing in this file fixes an endpoint path, DTO, table schema, permission name or migration number.

## Intent (user request, 2026-10-10, refined 2026-10-11)

Users keep working the way they do today and gain one more way to get documents:

1. Create shipments and documents **independently** (unchanged).
2. **Link** an existing document to a shipment by hand (unchanged; `generated_documents.shipment_id`, rules in
   spec 009 FR-013 / contracts "Shipment–document link").
3. NEW: keep a reusable default list of document types; for a given shipment pick all or a subset of it and request
   generation in **one action**. The system generates those documents from the shipment's master data with the
   template configured for each type and links them to that shipment.

**Terminology.** The folder name and registry item BR-042 say "shipment document auto-generation"; this file keeps
that name. "Shipment Master File" appears in the 2026-10-11 proposal as a working name for the set of documents
generated from one shipment. It is not a new persistent object, entity or document type in this spec; whether any such
object is needed is not decided. The folder and registry names are not changed here.

**Superseded wording.** The original stub (2026-10-10) said the document types are selected "while **creating a
shipment**" and that generation happens as part of it. That is superseded by the agreed separate operations below.

## Agreed boundaries

- **Shipment creation and bulk generation are separate operations.** Creating a shipment does not trigger
  generation and never depends on bulk-generation success. Generation is requested afterwards, in its own request.
- **A new, dedicated API** performs bulk generation. The existing manual API (`POST /api/v1/documents/generate`,
  `/{id}/requeue`) keeps its contract and behavior unchanged; shipment association stays optional there.
- The feature reuses the existing generation engine, numbering, shipment linking, outbox, lifecycle and recovery
  mechanisms. It adds no second rendering, numbering or job-processing engine.
- Each document is processed independently; one item's failure does not roll back items that succeeded.
- **The former open question "is generation part of the shipment-create transaction (all-or-nothing) or queued
  afterwards" is superseded** by the separate operations and the per-item failure isolation above.
- **The former concern "a retried shipment create must not generate twice" is superseded** by the same decision: a
  shipment create no longer generates anything. It is NOT addressed by the new bulk endpoint; retry of the bulk
  request itself is a separate concern (see Recommendations and Clarification items).
- Bulk-only duplicate handling must not change manual generation or generic CRUD behavior (`create` is shared).
- The link stays `generated_documents.shipment_id` only; a document linked to a different shipment is a 409. The
  legacy `shipment_documents` table is neither changed nor removed (its removal is gated by spec 009 T047).
- The manual workflow (type → numbering → template → selection → generate) must keep working with and without a
  shipment.

## Requirements carried from the original proposal (stated intent; mechanisms are open)

These come from the 2026-10-11 proposal. They state what the feature must achieve; how is left to the clarification
items. None fixes an API, schema or permission.

- **Defaults and selections are independent.** The default document-type list is configured once and may be updated.
  A shipment's selection starts from the current defaults but is its own choice; a shipment-specific selection never
  modifies the defaults.
- **Changing the defaults must not mutate earlier work.** Updating the defaults must not alter any earlier shipment
  selection or any generated document.
- **In-flight requests (OPEN).** What a defaults change means for a bulk request already submitted or processing is
  not decided; it must be defined, and no behavior is assumed here.
- **Revalidation at submission.** Each prerequisite (type active, a published template resolvable, numbering
  configuration present and active, required source data readable by the requester, shipment accessible) is
  rechecked when a generation request is submitted, not trusted from when the defaults were configured.
- **Templates are reusable across shipments.** Users must not recreate a template per shipment; each item uses the
  type's published template.
- **Invalid selections.** When some selected types are invalid and others valid, each invalid one is reported per
  item with a reason, none is silently ignored, and valid ones are still processed (see R2). Whether the whole
  request may instead be rejected up front is not decided.
- **Three separate concerns (do not conflate).** Each is a different need and may be answered differently:
  1. **Per-document and job traceability** (next bullet): follow one item from the shipment to its document and its
     asynchronous job.
  2. **Batch status and outcome discovery** (clarification item 5a): how a client learns the outcome of a bulk
     request, including after a lost response.
  3. **Durable request identity and idempotency** (clarification item 5b): recognizing a repeated request. Nothing
     in this spec provides it (see the limit of R3 and R5).
- **Per-document and job traceability.** For every item, its outcome can be tied to the shipment, the generated
  document and its asynchronous job. Identifiers that exist in the code today: the document id and the generation
  `attempt` on the document, and the message id and outbox id in `DocumentGenerationMessage` (the outbox row also
  carries the document id as its aggregate id). **UNVERIFIED:** whether the message id and outbox id are persisted
  anywhere that can be queried later, and whether any client can access them. No client access to these ids is
  claimed.
- **Association with a bulk request (conditional).** Tying an item's outcome to the bulk request that produced it is
  required only to the extent the approach approved under clarification items 5a and 5b allows it. No mechanism for
  reconstructing a bulk request exists today and none is promised here; with no batch identity, the available link
  is the shipment and its documents.
- **Safe logging.** Logs and responses for bulk requests must not expose credentials, tokens or document contents.
- **Auditability (requirement).** The bulk request, each item's outcome (generated, queued, skipped, requeued, failed)
  and each rejected item are auditable: who asked, for which shipment and which document types, and what happened to
  each. The audit behavior that exists today is preserved unchanged, not replaced: per-number allocation audit
  (`NumberingService`, fail-closed), document status-change audit, and requeue audit. Which events and fields are
  recorded, and how they link shipment, request, documents and jobs, is open (clarification item 7).
- **Acceptance criteria and test expectations (to be refined in the plan).** Items marked "if approved" depend on a
  decision still open in the clarification items; they are expectations to test once the decision exists, not
  guarantees this spec makes.
  1. **Manual compatibility.** Manual generation, with and without a shipment, behaves exactly as before; the
     existing controller, consumer, retry-flow and completion-guard tests still pass.
  2. **Selection.** A subset of the defaults can be selected; the defaults are unchanged afterwards.
  3. **Defaults isolation.** Changing the defaults does not modify any earlier shipment selection and does not
     change any previously generated file. Behavior for requests already in flight stays open until decided.
  4. **Shipment linkage.** Each generated document uses the selected type's template and is linked to the
     originating shipment; a document already linked to a different shipment is still a 409.
  5. **Submission-time revalidation.** Prerequisites (type active, published template resolvable, numbering
     configuration present and active, source data readable by the requester, shipment accessible) are checked when
     the request is submitted, not assumed from when the defaults were configured. A prerequisite that stopped being
     met after the defaults were set is reported on that item.
  6. **Per-item outcomes.** Every selected type gets an accurate, separately reported outcome (generated or queued,
     skipped as already existing, requeued, rejected with a reason, failed with a reason). Invalid or unauthorized
     items are never silently dropped.
  7. **Partial failure.** One item's failure leaves the other items intact, and the failed item's outcome is
     reported accurately. A number already allocated by a committed creation transaction stays consumed when
     rendering or storage later fails (current behavior).
  8. **Rejected items and numbers (if approved).** If the approved design validates an item before the numbering
     allocation and the transaction boundaries support it, a rejected item consumes no document number. A failure
     inside the creation transaction rolls its allocation back (current behavior); nothing stronger is promised.
  9. **Duplicate documents versus duplicate numbers.** These are tested separately. Document numbers stay unique
     (database constraint, atomic allocation) under concurrent requests for the same type. Duplicate *documents* for
     the same shipment and type are tested under the approved duplicate policy (clarification item 3 and R3), with
     these cases, each with the outcome the approved policy specifies:
     (a) concurrent identical submissions for one shipment;
     (b) resubmission after partial failure;
     (c) requeue of a FAILED item, only where the requeue constraints permit and with its original template version;
     (d) timeout-after-commit, where the client can discover the outcome by whatever mechanism clarification 5a
         approves;
     (e) number consumption on retry (whether a retry allocates a new number or reuses the failed document's).
     No request-level idempotency is guaranteed unless a durable request identity is approved (clarification 5b).
  10. **Authorization.** Shipment access, `DOCUMENT_GENERATE`, and per-table source-data authorization are enforced
      per item; per-item results are readable only by authorized users; defaults read/update follows the approved
      authorization (clarification item 2).
  11. **Auditability.** The bulk request, each per-item outcome and each rejected item produce audit records, and
      the existing numbering, status-change and requeue audit records are still produced.
  12. **Safe logging and traceability.** Logs and responses contain no credentials, tokens or document contents; each
      item can be followed from shipment to document to job through the identifiers the approved design exposes.
  13. **Test environment.** Concurrency and numbering tests run against PostgreSQL, not only mocks.

## Constraints already decided elsewhere (do not re-decide here)

- Numbering comes from the document type's `NumberingConfiguration`; templates are the published template version
  per document type and format (spec 010 D3/D4).
- Generation is asynchronous through the existing outbox/RabbitMQ path; source-data authorization
  (`DocumentDataAccess`) and `SHIPMENT_READ` for linking apply to the requester.

## Verified findings (2026-10-11)

### Ownership and configuration scope
- No tenant model exists. No tenant or organization field, `@TenantId` or JWT tenant claim is in the Java code. The
  word "tenant" appears only in comments about a future SaaS layer (`FinanceSettings`, `ExpenseCategoryService`,
  `DocumentDataResolver`, which says "single-tenant"). Configuration is therefore **system-wide** unless future SaaS
  work changes this.
- Entities extend `BaseEntity` (id, audit columns, `@Version`, soft-delete flag). User ownership, where it exists,
  is a username string taken from the JWT principal (`Signature.ownerUsername`), not a foreign key to users.
- Existing settings patterns: `SystemSetting` (generic key/value, `SETTINGS_*` authorities; no reader found in the
  inspected code) and `FinanceSettings` (single-row, system-level, own service/controller). `DocumentType` has
  `code`, `name`, `description` and `defaultTemplate`, and no flag marking it shipment-eligible.

### Permissions: seed state (`V3__seed_data.sql`)
This is what the Flyway seed grants. It is **not** proof of the roles assigned in any running database, where roles
and grants may have been changed. The searches actually performed were: (a) a count of
permission-name occurrences with the prefixes `DOCUMENT_TYPE_`, `SETTINGS_`, `SHIPMENT_`, `TEMPLATE_` and
`NUMBERING_` across all migrations, in which each `DOCUMENT_TYPE_*` name occurred once; (b) a search of
`src/main` SQL and Java for `DOCUMENT_GENERATE`, which found the V3 seed lines and the `@PreAuthorize` uses only; and
(c) a line-filtered search of the other migrations for role or grant statements naming these permissions, which
found none. These do not exclude wildcard grants (for example `LIKE '%_READ'`) in later migrations, nor seeding
outside Flyway. They are not a full audit of role assignments.

| Permission | Seeded at | Granted by the seed to |
|---|---|---|
| `DOCUMENT_GENERATE` | V3:39 | ADMINISTRATOR, SALES, DOCUMENTATION |
| `SHIPMENT_READ` | V3:49 | ADMINISTRATOR (all), DOCUMENTATION (explicit list, V3:254), LOGISTICS (explicit list, V3:266), MANAGEMENT (the `%_READ` rule, V3:288, which is MANAGEMENT only). Corrected 2026-10-11; the earlier text credited the rule to DOCUMENTATION and LOGISTICS |
| `SHIPMENT_CREATE`, `SHIPMENT_UPDATE` | V3:50-51 | ADMINISTRATOR, LOGISTICS |
| `DOCUMENT_TYPE_READ` | V3:143 | ADMINISTRATOR, MANAGEMENT |
| `DOCUMENT_TYPE_CREATE/UPDATE/DELETE` | V3:144-146 | ADMINISTRATOR |
| `SETTINGS_READ` | V3:55 | ADMINISTRATOR, MANAGEMENT |
| `SETTINGS_UPDATE`, `SETTINGS_CREATE`, `SETTINGS_DELETE` | V3:56, 147, 57 | ADMINISTRATOR |

Resulting default-role gaps (seed state), for the two separate operations:
- **Shipment creation** (`SHIPMENT_CREATE`) is held by ADMINISTRATOR and LOGISTICS. DOCUMENTATION and SALES cannot
  create shipments.
- **Bulk generation** is expected to need `DOCUMENT_GENERATE` (the authority on the manual generate and requeue
  endpoints) and, to link a document to a shipment, the shipment's read authority
  (`DocumentDataAccess.requireShipmentLinkAllowed`, which calls `requireTableReadable("shipments")`; its javadoc names
  `SHIPMENT_READ`). By the seed, `DOCUMENT_GENERATE` and `SHIPMENT_READ` are held together by ADMINISTRATOR and
  DOCUMENTATION only. SALES has `DOCUMENT_GENERATE` but not `SHIPMENT_READ`; LOGISTICS has `SHIPMENT_READ` but not
  `DOCUMENT_GENERATE`.
- **These two authorities are not the whole requirement.** Reading the source data that each selected template uses
  is a separate authorization, checked per table by `DocumentDataAccess` (`requireTableReadable`,
  `requireTablesReadable`, `requireSelectionReadable`, `requireDocumentDataReadable`). This spec has NOT traced which
  permission each table check requires, or which tables the shipment-linked data and the templates use. The seed
  grants to DOCUMENTATION or any other role for those tables are therefore not analyzed, and no conclusion is drawn
  about whether DOCUMENTATION can generate any particular type's data. No missing mapping is inferred.
- No default role holds both `SHIPMENT_CREATE` and `DOCUMENT_GENERATE` except ADMINISTRATOR. Because the operations
  are separate, a LOGISTICS user can create a shipment and a user with `DOCUMENT_GENERATE` and `SHIPMENT_READ` (for
  example DOCUMENTATION) can then request its documents, subject to the source-table authorization above.
- Reading the defaults would need `DOCUMENT_TYPE_READ` or a settings read, which DOCUMENTATION and LOGISTICS do not
  hold by seed; updating them is ADMINISTRATOR-only by seed.
- This feature does not add a permission or change a grant. Whether to reuse these, grant them to more roles, or add a
  permission is an open decision (clarification item 2).
- Unrelated observation: `SystemSettingController` uses `SETTINGS_VIEW_DELETED` and `SETTINGS_PURGE`, while V3
  seeds `SYSTEM_SETTING_VIEW_DELETED` and `SYSTEM_SETTING_PURGE`. Not investigated further; outside this feature.

### Manual generation path (`DocumentGenerationController.generateUnified`)
- **Transaction boundary.** The controller method is `@Transactional` and one transaction holds the whole
  creation sequence: signature-ownership check; `DocumentDataAccess.requireShipmentLinkAllowed`;
  `GeneratedDocumentService.create` (resolves the published template version, allocates the number, links the
  shipment); `DocumentSelectionService.saveSelectionsFromRequests`; `updateStatus(PROCESSING)`;
  `markGenerationQueued` (attempt counter); `OutboxMessagePublisher.saveOutboxMessage`. The generation logic lives
  in the controller, not in a service.
- **Rendering and storage run later and separately**, in `DocumentGenerationConsumer.process`
  (`loadAndRender`, then `persistGeneratedFile`, each in its own transaction).
- **Numbering.** `NumberingService.generateNextNumber` runs one atomic `UPDATE … RETURNING` on the type's
  `numbering_configurations` row inside the caller's transaction. A rollback before commit releases the number; the
  row lock is held until commit, so allocations for one type are serialized. `document_number` is UNIQUE and
  `create` also prechecks it. Whether numbering is gap-free is not established; do not promise it.
- **A number stays consumed once the creation transaction commits.** If rendering or storage fails afterwards, the
  document ends FAILED and keeps its number; the number is not returned.
- **Outbox.** The PENDING outbox row is written in the creation transaction. An `afterCommit` hook publishes it in
  a new transaction under a row lock and marks it SENT only after the broker confirms. If that fails the row stays
  PENDING and a 5-second scheduled poller delivers it; a generation message that used up `MAX_OUTBOX_ATTEMPTS` (5)
  publishes leaves its document FAILED. **UNVERIFIED, not investigated:** what happens when such a FAILED document
  is later requeued while its old outbox row still exists (whether a stale or duplicate delivery could occur and how
  the attempt check would treat it).
- **Consumer idempotency.** The consumer ignores COMPLETED documents, documents not in PROCESSING, and messages
  whose `attempt` differs from the document's `generationAttempts`. Permanent failures call
  `markGenerationFailed(id, attempt, error)`; other errors are retried. Each attempt uploads under its own storage
  key (BR-029).
- **Recovery.** `GeneratedDocumentService.requeueForGeneration` (and `/{id}/requeue`) moves a DRAFT or FAILED
  document back to PROCESSING under a new attempt; its optimistic lock rejects a double requeue. Requeue checks the
  document's status (DRAFT or FAILED only) and that a template version exists; it does not call
  `ShipmentDocumentLink.attach` or `detach`. It leaves the document's template version, selections, runtime values and
  identity untouched, so a requeued document keeps the template version it was created with, even if a newer one has
  been published since. The manual `/{id}/requeue` endpoint additionally runs `requireDocumentDataReadable(id)` and
  the signature-ownership check before requeueing.
- **Event observation (limited).** `DocumentGenerationController` publishes `DocumentGenerationMessageEvent`. No
  listener for it was found in the inspected `src/main/java`. This is not a finding that it is unused elsewhere or
  safe to remove, and it is out of scope for this feature.

### Linking and locking
- `ShipmentDocumentLink.attach` is idempotent for the same shipment, 409 for a different one, and only allowed for a
  synced DRAFT. A fresh draft satisfies this.
- `GeneratedDocumentService.resolveShipment` locks the shipment row (`findByIdForUpdate`) during `create`, so
  creates and link changes through it run one at a time on one shipment. The shipment **update** path with
  `documentIds` was verified to take the lock (`ShipmentService`, `lockOrThrow`, line 327). Whether the shipment
  **create** path takes it was not checked.
- `GeneratedDocumentService.create` evicts the `shipmentList` and `shipment` caches with
  `@CacheEvict(allEntries = true)` whenever a shipment is given.

### Duplicates and idempotency
- No request-deduplication or idempotency-key mechanism exists for document creation (the only idempotency logic
  found is in email delivery and finance recording). A retried identical manual request creates a new document and
  consumes a new number.

### Shipment data is resolved at render time
`DocumentDataResolver.resolve` reads the document's selections and, through `document.getShipment()`, the shipment's
current data when the consumer renders, not when the request is queued. Implications for bulk generation:
- Edits to the shipment, or to master data it references, between queueing and rendering appear in the document.
- Items of one batch may be rendered at different times and so reflect different states of the shipment.
- For explicitly **selected** rows, deleting or deactivating a row before rendering raises
  `MissingSelectedRowsException` (`DataFetcherService`), which the consumer treats as a permanent failure (document
  FAILED, no retry). What happens when a row behind the **shipment-derived** tables (`shipmentTables`) is missing was
  NOT verified.
- The generated **file** of a COMPLETED document is not re-rendered when the shipment is edited later; regenerating
  is a separate act. How the document's **data view** behaves for a synced document (`GeneratedDocument.synced`
  defaults to true; `GeneratedDocumentService.getData`) after later shipment edits was NOT verified, so no claim is
  made that the document as a whole is immutable.
- The behavior is the same for the manual path; this feature does not change it.

## Recommendations (proposed defaults, NOT approved requirements)

**Superseded where "Refined v1 scope and decisions" differs** (for example R1: defaults are a column on
`document_types`, not a table; R3/R5: the duplicate and retry rules are DUP and RETRY there). Kept for traceability.

- **R1 — Defaults persistence:** a dedicated table for the system-wide default list, rather than a JSON value in
  `SystemSetting`, to keep referential integrity with `document_types`. Any new table needs its own migration and
  your approval.
- **R2 — Independent item transactions and per-item outcomes:** after one up-front validation pass, process each
  selected type in its own transaction so a failure cannot roll back, or hold numbering locks across, other items. A
  single batch transaction risks lock contention and deadlock between concurrent batches that request types in
  different orders. Invalid selections are reported per item, never silently dropped, and do not block valid ones.
- **R3 — Bulk-only duplicate prevention (best effort):** under a one-document-per-type-per-shipment bulk rule, check
  the shipment's linked documents of that type before creating. An existing document that is generating or has
  completed would be reported as already existing or in progress and skipped. A FAILED document would be requeued only
  where the requeue constraints permit: its status must be DRAFT or FAILED and it must have a template version
  (`requeueForGeneration`), plus the data-read and signature-ownership checks the manual requeue applies. Shipment
  attach or detach is not part of requeue. Requeue keeps the document's original template version (see Recovery).
  **Unresolved:** how an existing CANCELLED document, an existing DRAFT (for example one a user created and linked by
  hand, which `requeueForGeneration` would accept), and a soft-deleted or inactive document are treated by this check.
  They are not decided here. This applies only to the new API.
  **Proposed design constraint (needs validation when implemented):** the existence check must run after the shipment
  lock is acquired and inside the same item transaction as the decision to create or requeue. Today that lock is
  taken inside `GeneratedDocumentService.create`, after any check made before calling it.
- **R4 — No batch persistence by default:** derive status from the shipment's linked documents (status,
  `generationStatus`, `generationError`, `generationAttempts`) unless the status or retry requirements justify a
  persisted batch resource.
- **R5 — Retry (best effort):** resubmitting a batch skips items already generated and requeues failed ones.
- **Limit of R3 and R5.** They give, at most, best-effort duplicate prevention under a one-document-per-type bulk
  rule. They are NOT request idempotency: without a durable request identity, a retry cannot be told apart from a
  deliberate second request, and this is not solved here. If the business allows another document of the same type
  (clarification item 3), R3 and R5 do not hold as written.
- **R6 — Shipment creation:** remains an independent operation (see Agreed boundaries).

## Refined v1 scope and decisions (2026-10-11 — approved decisions A1–A6 applied; remaining items marked)

Evidence labels: **V** = read in code on 2026-10-11 (file and method named); **I** = inference; **D** = decision.
Decisions A1–A6 were approved by the user on 2026-10-11; every other **D** is derived from them and from the
evidence cited, and stays a recommendation until the plan is approved. Nothing here is implemented.

### Approved decisions (user, 2026-10-11)
- **A1** Per-shipment document-type selections are persisted in a dedicated `shipment_document_selections` table.
- **A2** Shipment-level custom values are shared across a shipment's generated documents; per-document
  `runtimeValues` override them.
- **A3** Automatic retries reuse the same snapshot. An explicit bulk retry of a FAILED unsynced bulk-generated
  document refreshes its snapshot from current shipment data and keeps its number, template version and runtime values.
- **A4** Strict read authorization for shipment-derived tables, with actionable missing-permission/readiness feedback;
  role grants are not broadened implicitly.
- **A5** An uncached GET endpoint for bulk-generation reconciliation.
- **A6** At most 50 items per bulk request.

### Mandatory requirements (from the 2026-10-11 brief)
1. System-wide default document types, configured centrally; a user selects a subset per shipment without changing
   the defaults.
2. Shipment creation and bulk generation stay separate operations.
3. Existing master-data references plus shipment-specific values, using the existing model.
4. The manual API (`POST /documents/generate`, `/{id}/requeue`) is unchanged in contract and behavior.
5. Per-item selections (product/order lines), format, PDF option, signature and runtime values, compatible with the
   existing request contract.
6. Generated documents stay linked to the shipment (`generated_documents.shipment_id`); government-file uploads stay
   independent and untouched.
7. (A1) A shipment's chosen document types are saved per shipment and survive changes to the defaults.
8. (A2) Shipment-specific values with no matching master record are entered once per shipment, never as new or
   changed master data.

### Verified facts the design depends on
- **V** A shipment holds master data by FK (customer, consignee, notify party, ports, incoterm, shipping term/line,
  freight forwarder) and its own values in columns and child `containers` (`Shipment.java`, `Container.java`). The
  free-text shipment fields are `placeOfDelivery`, `vessel`, `voyage`, `blNumber`, `bookingReference`, `notes`.
  `Consignee`, `NotifyParty` and `Port` are global master rows (no owner FK; `Port.unlocode` is unique). There is no
  existing place for a one-off consignee, customer or port value.
- **V** A shipment has no link to orders or products (`Order.java` has no shipment reference). Product lines reach a
  document only through explicit `document_selections` (`order_items`) (`DocumentDataResolver.selectionTables`).
- **V** A document carries `runtimeValues`, a `Map<String,String>` keyed by `RuntimeMapping` text ids, stored as TEXT
  JSON through `RuntimeValuesConverter` (`GeneratedDocument.java`, `V1__initial_schema.sql:596`).
- **V** Render data = the item's selections + the shipment tables (`DocumentDataResolver.resolve`, shipment tables
  only where no selection covers that table). A synced document resolves this at render time, in the consumer
  (`DocumentGenerationTransactionService` l.76-80), so each document repeats `shipmentRepository.findById` (an
  `@EntityGraph` that also loads the shipment's `documents`) and about a dozen table fetches.
- **V (unsync semantics, checked)** `GeneratedDocumentService.unsync` (l.630-644) refuses ISSUED, ARCHIVED and
  CANCELLED, calls `documentDataResolver.resolve(doc)` (it would re-resolve the shipment tables per document), stores
  the result in `data_snapshot`, sets `synced=false`, audits `UNSYNC`, and is one-way. After it: the consumer renders
  from the snapshot and skips the live selected-row check (`DocumentEngineService.validateBeforeGeneration`
  l.457-478); the shipment link cannot change (`update` l.273-280); snapshot and runtime-value edits are allowed only
  in DRAFT/FAILED (`requireEditable`, BR-003); `requeueForGeneration` keeps snapshot, template version and runtime
  values (l.511-546) and uses an optimistic lock, so a concurrent second requeue gets a `ConflictException`.
  `SelectedDataGuard` can fail a render with `MissingTemplateDataException` ("add it to the selection") — a cause a
  frozen snapshot cannot fix by itself.
- **V** `GeneratedDocumentService.create` allocates the number first (`NumberingService`, row lock held to commit)
  and takes the shipment-row lock later (`resolveShipment`, `findByIdForUpdate`). **Lock order is numbering row, then
  shipment row.** It has no duplicate check. `ShipmentService` link paths lock the shipment only.
- **V** The initial `generateUnified` checks only `requireShipmentLinkAllowed` (read authority of `shipments`), while
  the render reads every shipment-derived table; `requireDocumentDataReadable` (which adds those tables) is applied
  on requeue, data, download and similar paths. The table-to-authority map is `DataFetcherService.TABLE_READ_AUTHORITY`
  (e.g. `customers`→`CUSTOMER_READ`, `consignees`→`CONSIGNEE_READ`, `loading_ports`/`discharge_ports`→`PORT_READ`,
  `shipments`/`containers`→`SHIPMENT_READ`, `companies`→`COMPANY_READ`).
- **V (effective seed grants, checked 2026-10-11 across V3 and every later migration that touches `role_permissions`:
  V5–V11, V18, V19, V23; V12–V17, V20–V22 and V24–V28 contain no grant statement)**
  - ADMINISTRATOR receives every permission existing at V3 (V3:224-231) and the permissions later migrations name
    for it.
  - SALES: `CUSTOMER_READ`, `DOCUMENT_GENERATE` and others (V3:238-240); not `SHIPMENT_READ`.
  - DOCUMENTATION: `DOCUMENT_GENERATE` and `SHIPMENT_READ` (V3:250-254); none of the other table read authorities.
  - LOGISTICS: `CUSTOMER_READ`, `SHIPMENT_READ`, `SHIPMENT_CREATE`, `SHIPMENT_UPDATE` (V3:264-266); not
    `DOCUMENT_GENERATE`.
  - MANAGEMENT: every `*_READ` existing at V3 through the rule at V3:288 (so the table read authorities and
    `DOCUMENT_TYPE_READ`), not `DOCUMENT_GENERATE`.
  - `CONSIGNEE_READ`, `NOTIFY_PARTY_READ`, `PORT_READ`, `INCOTERM_READ`, `SHIPPING_TERM_READ`, `SHIPPING_LINE_READ`,
    `FREIGHT_FORWARDER_READ`, `COMPANY_READ`, `DOCUMENT_TYPE_UPDATE` are seeded in V3 and named in no role list and
    in no later grant migration. `SHIPMENT_UPDATE` is ADMINISTRATOR and LOGISTICS only.
  - **Result by the seed: only ADMINISTRATOR holds `DOCUMENT_GENERATE` together with every authority the strict
    check needs.** **I (not verified):** the roles and grants of any running database, which an administrator can
    change.
- **V** `GlobalExceptionHandler.handleAccessDenied` returns a fixed generic 403 message; `ApiError` has a
  `details` list. `GeneratedDocumentResponse` does not expose `generationError`, `generationStatus` or
  `generationAttempts` (only `synced`, `createdAt`, `createdBy` among the relevant fields). `ShipmentResponse` is
  cached (`shipment`, `shipmentList`) and embeds documents; `requeueForGeneration` and generation completion do not
  evict those caches (`create`/`update` and `ShipmentService` writes do).
- **V** `DocumentTypeController` uses `DOCUMENT_TYPE_READ` for listing and `DOCUMENT_TYPE_UPDATE` for update.
  `DocumentType` has no shipment-default flag. The highest tracked migration is V28.

### Decisions

**DEF — Default-type configuration (D).** Column `document_types.shipment_default BOOLEAN NOT NULL DEFAULT FALSE`
(migration V29, additive) and `GET`/`PUT /api/v1/document-types/shipment-defaults`. `PUT` replaces the set with the
given 1–50 distinct active type ids (so a request that falls back to the defaults can never exceed the 50-item cap) in
one transaction, audited with before/after id lists, and needs `DOCUMENT_TYPE_UPDATE`.
`GET` has a permission split (A4): a caller with `DOCUMENT_TYPE_READ` receives full readiness (type active, published
template formats, numbering configuration active, and the reason a type is not ready); a caller with only
`DOCUMENT_GENERATE` receives only `id`, `code`, `name` and `ready`. A caller with neither gets 403. The existing
document-type request/response DTOs and CRUD do not change, so a type PUT cannot clear the flag. Rejected: JSON in
`SystemSetting` (no reader found, no referential integrity). Defaults are read once per use, so a later change
affects neither a saved selection nor a request already submitted.

**SEL — Persisted per-shipment selection (A1, D).** Table `shipment_document_selections` (migration V30), entity
extending `BaseEntity`: `shipment_id` (FK to `shipments`, `ON DELETE CASCADE`: a selection means nothing without its
shipment), `document_type_id` (FK to `document_types`, default RESTRICT: referenced master data is never removed,
constitution II), unique on (`shipment_id`, `document_type_id`). Rows are a user's choice list, replaced as a whole,
so removed rows are physically deleted (audited with before/after ids) instead of soft-deleted; this avoids a partial
unique index and soft-deleted-row states. Behavior:
- *Initialization:* `GET /api/v1/shipments/{shipmentId}/document-selection` returns the saved rows (`source: SAVED`),
  or, when none are saved, the current defaults (`source: DEFAULTS`) **without persisting them**. A selection is
  created only by an explicit `PUT`, which stores the given type ids as a copy — never a reference to the defaults.
- *Independence:* after a `PUT`, changing the defaults changes nothing in the saved selection. Before any `PUT`, the
  shipment follows the current defaults by design. Saving can never write the defaults.
- *Reset:* `DELETE …/document-selection` removes the saved rows, returning the shipment to following the defaults.
  `PUT` with an empty list is a 400, which avoids the ambiguity of "saved but empty" versus "never saved"; at most 50
  distinct active type ids.
- *Deactivated type:* a saved row is kept; `GET` shows it with `ready=false`. The reason code (`TYPE_INACTIVE`,
  `NO_TEMPLATE`, `NUMBERING_INACTIVE`) is returned only to a caller who also holds `DOCUMENT_TYPE_READ`; a caller
  with only `SHIPMENT_READ` sees `id`, `code`, `name` and `ready`, so template and numbering configuration is not
  exposed to roles that cannot read it (the same split as DEF). The bulk request reports it as `REJECTED` with that reason, never silently
  dropped; reactivating the type makes it ready again. A `PUT` cannot add an inactive type. A hard purge of a type
  referenced by a selection fails on the FK (the plan tests the resulting status).
- *Use:* a bulk request with no `items` uses the saved selection if there is one, otherwise the current defaults,
  read once at request start. A bulk request never writes the selection.
- *Authorization:* `GET` needs `SHIPMENT_READ`; `PUT` and `DELETE` need `SHIPMENT_UPDATE`. **V (convention checked
  2026-10-11):** shipment sub-resources already use the shipment permissions — `ContainerController` (`SHIPMENT_READ`,
  `SHIPMENT_CREATE`, `SHIPMENT_UPDATE`, `SHIPMENT_DELETE`), `GovernmentFileController` under
  `/shipments/{shipmentId}/government-files` (`SHIPMENT_UPDATE` for writes) and `ShipmentController` status changes
  (`SHIPMENT_UPDATE`) — and document-type changes use `DOCUMENT_TYPE_UPDATE`; no conflicting convention was found, so
  `SHIPMENT_UPDATE` stays the write permission for selections and custom values. No grant changes. By the effective
  seed grants (see "Verified facts") `SHIPMENT_UPDATE` is ADMINISTRATOR and LOGISTICS, so a document-only role passes
  `items` in the bulk request instead of saving a selection (grants: unresolved decision U1).

**CV — Shipment-level custom values (A2, D).** One nullable column `shipments.custom_values TEXT` (migration V31)
holding a `Map<String,String>` as JSON through the existing `RuntimeValuesConverter` (same type and shape as
`generated_documents.runtime_values`, V1:596; TEXT rather than `jsonb`, consistent with it and with BR-043). Rationale
for the smallest change: the values are exactly the key/value strings that templates already read as runtime
values, so no new concept, table or template feature is needed; the cached `ShipmentResponse` and `ShipmentRequest`
are not changed; global master data is never created or changed. Endpoints `GET /api/v1/shipments/{shipmentId}/custom-values`
(`SHIPMENT_READ`) and `PUT` of the same path (`SHIPMENT_UPDATE`, replaces the whole map, audited with keys and a
digest only, as `DocumentDataAuditSummary.ofRuntimeValues` does for runtime values). Bounds (new; no existing bound was
found): at most 100 entries, key at most 100 characters, value at most 1,000 characters, non-blank keys, no null
values.
- *Precedence:* the shipment's custom values are read once per request together with the shipment; at item creation
  the document's `runtimeValues` = those values overlaid key by key by
  the item's `runtimeValues` (the item wins, including an explicit empty string; a null item value counts as "not
  provided"). The result is **copied into the document** (`runtime_values`), so a document is self-contained.
- *Consequences:* editing the shipment's custom values later does not change existing documents; an explicit retry
  keeps the document's runtime values (A3), so it does not pick up later edits; the existing runtime-value update
  endpoint (DRAFT/FAILED only) is the way to change a failed document's values. Keys are not checked against any
  template (consistent with runtime values today); a key that no template maps is ignored by the renderer.
- Test debt: no test references `RuntimeValuesConverter` (BR-046); the plan adds a round-trip test.

**API — Endpoints (D).**

| Endpoint | Purpose / authority |
|---|---|
| `GET`/`PUT /api/v1/document-types/shipment-defaults` | defaults (DEF) |
| `GET`/`PUT`/`DELETE /api/v1/shipments/{shipmentId}/document-selection` | saved selection (SEL) |
| `GET`/`PUT /api/v1/shipments/{shipmentId}/custom-values` | shipment custom values (CV) |
| `POST /api/v1/shipments/{shipmentId}/bulk-document-generation` | bulk generate or retry (mutating) |
| `GET /api/v1/shipments/{shipmentId}/bulk-document-generation` | reconciliation (read-only, uncached) |

Bulk body: optional `items` (each: `documentTypeId`, and optionally `format`, `wantsPdf`, `signatureId`,
`runtimeValues`, `selections` with the existing `SelectionRequest` shape). **At most 50 items (A6)**, distinct
`documentTypeId`s, otherwise 400. Without `items` the saved selection or the defaults are used with no per-item
options. The manual endpoints and DTOs are not modified.

**TX — One transaction per item (D).** After one request-level validation, each item runs in its own
`REQUIRES_NEW` transaction, so one item's failure never affects another and no numbering lock spans the batch.
Create items keep the existing lock order: they call `GeneratedDocumentService.create` unchanged (number, then
shipment lock), then **re-check for a duplicate while holding the shipment lock and roll the item back if one exists**,
which releases the allocated number (rollback before commit releases it; **UNVERIFIED for a rolled-back bulk item until T037 passes on PostgreSQL**). Requeue items lock only the shipment row
(`findByIdForUpdate`) and take no numbering lock, so they cannot invert the order. A shipment-first lock in the create
path would invert the manual order and could deadlock against a concurrent manual generation (I; the plan tests it).
The bulk controller and orchestrator are **not** `@Transactional` at request level (unlike the manual controller), so
no outer transaction spans items; a test asserts this. A retry item re-reads the document **after** taking the shipment
lock, so a stale status read cannot refresh or requeue a document another request already queued.

**PRE — Rejection before numbering (D).** The existing documents of the item's type are read first (DUP), then the
item takes one of three paths and is checked before any item transaction. *Existing document found* (`IN_PROGRESS` or
`ALREADY_EXISTS`): reported as is, no further check. *Create path:* type active, published template resolvable for the
format, numbering configuration present and active (BR-012), signature ownership, per-item selection authorization and
bounds (`DocumentSelectionService` rules), selected rows present and active. *Retry path (FAILED document):* type
active, signature ownership, data-readable checks and (for a refresh) selected rows present and active — **not** the
template or numbering checks, because a retry keeps its number and template version and must not be refused because
numbering was deactivated or a template unpublished after the document was created. A rejected item consumes no number.

**AUTH — Authorization (A4, D).**
- *AUTH-1 (BR-015):* checked at request time, initiator-based; accepted jobs continue if the initiator is later
  disabled. No service identity, no worker privilege change.
- *AUTH-2 strict check:* the bulk `POST` needs `DOCUMENT_GENERATE` (method security, generic 403). **`SHIPMENT_READ` is
  checked before the shipment is loaded**, so a caller without it gets the same 403 for an existing and an unknown
  shipment id and cannot probe which ids exist (the class of leak fixed for emails in BR-024); the shipment is then
  loaded (404) and the caller must hold the read authority of **every shipment-derived table the shipment actually contributes**
  (the `requireDocumentDataReadable` set). If any is missing the request is a 403 and the controller returns an
  `ApiError` whose `details` list the missing authority names only (for example `CUSTOMER_READ`) — no table, row,
  party or port data. This leaks nothing new: `ShipmentResponse` already shows the party names to any
  `SHIPMENT_READ` holder. The response is built in the bulk controller; the shared `GlobalExceptionHandler` is not
  changed. The check fails closed: if a contributed table has no registered read authority, the request is refused with
  the generic 403 and no `ApiError.details`, whatever else the caller holds (as `DocumentDataAccess` does). Per item: authority over each selected table and relation, and signature ownership, fail that item as
  `REJECTED` with a fixed reason, not the request. *(2026-10-20, decisions 25 DL-21, appended)* The tables actually
  resolved for the snapshot are checked again, in bulk generation and in retry-all, before any item and before the
  request audit: a contributed table added by a concurrent change after the strict check refuses the whole request with
  the generic 403 (no details); nothing is created, requeued or audited.
- *AUTH-3 readiness feedback:* `GET …/document-selection` also returns, for the caller and the shipment, whether the
  strict check would pass and, if not, the missing authority names. The defaults `GET` shows per-type readiness as in DEF.
- *No grant changes — see the U1 gate below.* Under the verified seed grants the strict bulk endpoint is
  ADMINISTRATOR-only. The manual path is deliberately not changed (requirement 4); its weaker check is recorded under
  "Separate findings".

**SNAP — Generation-time snapshot per item (D).** Each created item is stored `synced=false` with a snapshot composed as
`resolve()` composes it: the item's own selection tables plus the shipment tables not covered by those selections.
The shipment tables are resolved **once per batch** before the items and shared; each item adds only its own
selections. The consumer then renders from the snapshot, so render-time resolution disappears for these documents;
all items of a batch see the same shipment state ("as of request start"); later edits to the shipment or its master
data do not change them; a selected row deleted after the check does not fail the render. Cost: a snapshot of the
basic fields (`getBasicFields`) of about a dozen small tables per document, and no public re-sync. A new narrow
resolver method composes selections with the shared tables by the same precedence rule (a shared private merge; an
equivalence test pins it); `resolve()` and `unsync()` keep their behavior. The item audit uses the `UNSYNC` action name.

**MARK — Origin marker (D, derived from A3).** A3 limits the refresh to *bulk-generated* documents, and the schema
cannot tell a bulk document from a hand-made one that a user unsynced and edited (overwriting that snapshot would lose
the edits). So a column `generated_documents.bulk_generated BOOLEAN NOT NULL DEFAULT FALSE` (migration V32) is set
true only when the bulk path creates the document. It is server-owned (the mapper ignores it; no request field).
It also lets the reconciliation response say `origin: BULK|OTHER`.
- *Why a column (decided, former U2).* **V:** `GeneratedDocument` has no origin/source field (its fields are number,
  type, template version, shipment, status, file data, generation status/attempts/error, runtime values, `synced`,
  `data_snapshot`), and `synced=false` plus FAILED also describes a manually unsynced document, so existing state
  cannot identify a bulk document. Alternatives considered: (a) a reserved key in `runtimeValues` (there is a
  precedent, `_signatureId`) — rejected because the runtime-values update replaces the whole map in DRAFT/FAILED, so
  an edit would silently drop the marker (or a user could forge it), and it would be visible to templates; (b) looking
  up the `UNSYNC` audit record — rejected: a per-document audit query, weaker retention and no index to rely on; (c)
  refreshing every FAILED unsynced document of the shipment and type — rejected: it can overwrite a user's edited
  snapshot. The column is the smallest reliable option.
- *Migration impact (V32).* Additive `ADD COLUMN … BOOLEAN NOT NULL DEFAULT FALSE`; on PostgreSQL 16 a constant
  default is a catalog-only change (known PostgreSQL behavior, not tested here), no index. Every existing document gets
  `false`, so existing documents are never refreshed (conservative). An older application build ignores the column.
  The entity change is one field; `GeneratedDocumentMapper` must ignore it so no request can set it. Manual generation,
  `/requeue` and `unsync` are not changed: documents they create or touch keep `false`.

**RETRY — Retry semantics (A3, D).**
- *Automatic retry / redelivery* (the consumer's retry of a non-permanent failure, a duplicate or late delivery):
  unchanged; same accepted job, same attempt, same snapshot, number and template version.
- *Manual `/requeue`:* unchanged; keeps the snapshot.
- *Explicit bulk retry* (resubmitting the bulk request when the existing document of that shipment and type is FAILED):
  - FAILED, `synced=false` and `bulk_generated=true`: **refresh the snapshot**, recomposed from the document's current
    `document_selections` plus the batch's freshly resolved shipment tables, then `requeueForGeneration` (new attempt);
    number, template version and runtime values are preserved. The selected rows must still exist and be active, else
    that item is `REJECTED` (document stays FAILED). `selections`, `format` and `runtimeValues` of the retry item are
    ignored and the result says so; `wantsPdf` and `signatureId` apply as on the manual requeue. The data-readable and
    signature-ownership checks the manual requeue runs also run. The refresh and the requeue are one transaction, so a
    losing concurrent retry leaves no partial change.
  - FAILED but synced or not bulk-generated (for example a hand-made draft): requeued as is, no refresh (a synced
    document already renders live data).
- Because the refresh is explicit and user-initiated, a retry deliberately gives up batch-time consistency in favor of
  the corrected data. The shipment tables used are the ones resolved once at the start of the request (see "as of request start" above); a retry does not
  re-resolve them when it takes the shipment lock. Edits made after queueing still do not affect an accepted, not-yet-failed document.

**DUP — Duplicate rule and manual interplay (D).** Bulk checks the shipment's existing documents of the item's type:
active (`is_active`) and not CANCELLED. If several exist, the precedence is: any PROCESSING → `IN_PROGRESS`; else any
non-FAILED (including DRAFT) → `ALREADY_EXISTS` (the most recent is reported); else the most recent FAILED → retry per
RETRY; none → create. The check runs twice: a cheap read before the item and the authoritative re-check under the
shipment lock inside the transaction. Manual generation is unchanged and has no duplicate check:
- *Manual committed first, then bulk:* bulk reports `ALREADY_EXISTS`, `IN_PROGRESS`, or retries it if it is FAILED.
  The same-type number lock serializes the two (both contend on the type's numbering row), so the re-check sees the
  committed manual document.
- *Bulk committed first, then manual:* the manual request succeeds and creates an additional document for that type
  (current behavior, no error, no deadlock). Both documents then exist; a later bulk request reports `ALREADY_EXISTS`.
- Concurrent identical bulk requests create at most one document per type; the loser reports `ALREADY_EXISTS`.
This is not request idempotency and adds no idempotency key. v1 adds no table beyond V30, no idempotency key and no
request identity (DEC-01): recovery from a lost response is the reconciliation GET plus a safe resubmission, because the
duplicate rule makes resubmitting harmless.

**OUT — Per-item outcomes (D).** The response lists, per item in request order: `documentTypeId`, `documentTypeCode`,
`outcome`, `retryable`, `documentId`, `documentNumber`, `documentStatus`, `attempt`, `createdAt`, `createdBy`,
`origin`, `refreshed` (for retries), `ignoredOptions` (the retry item's `selections`, `format`, `runtimeValues` that
were not applied) and a fixed client-safe `reason` (no entity names or exception text, BR-008).

| `outcome` | Meaning | `retryable` |
|---|---|---|
| `QUEUED` | new document created and queued | false |
| `REQUEUED` | FAILED document queued again (snapshot refreshed when RETRY says so) | false |
| `IN_PROGRESS` | existing document is PROCESSING, or a concurrent retry/requeue won the optimistic lock | false (wait; read the reconciliation GET) |
| `ALREADY_EXISTS` | an active non-cancelled, non-FAILED document exists | false |
| `REJECTED` | deterministic: retrying the same input fails until the caller fixes the cause named in `reason` | false |
| `FAILED_TO_QUEUE` | unexpected error; the item's transaction rolled back (no document, number or outbox row) | true for transient database conflicts (deadlock, lock timeout, serialization or optimistic failure on create), false otherwise (an advisory hint: `true` for `TRANSIENT_DATABASE_CONFLICT` after a confirmed rollback, and for `COMMIT_OUTCOME_UNCERTAIN`, where the commit's result is unknown and a resubmission is safe) |

**OUT-R — Reason codes of the orchestrator (stable API identifiers).** `reason` is `null` unless the outcome is
`REJECTED` or `FAILED_TO_QUEUE`. The codes below are exact wire values (upper-case letters and `_` only);
the orchestrator, retry and executor tests (`ShipmentBulkGenerationServiceTest`, `ShipmentBulkGenerationRetryTest`,
`ShipmentBulkItemExecutorTest`) assert them as literals. They never carry an identifier, an authority or table name,
or exception text. The table lists every code of the create and retry paths. A *retry* is the path taken for a type
whose existing document is FAILED (RETRY, DUP).

| `reason` | `outcome` | `retryable` | Produced when | Can the caller resolve it? |
|---|---|---|---|---|
| `TYPE_NOT_FOUND` | `REJECTED` | false | the item's `documentTypeId` matches no document type. Found at request validation: the item carries no `documentTypeCode`. Found inside the item's transaction (the type was removed after validation): the item carries the code read at validation (D-I) | yes: send an existing type id; the same input fails again |
| `TYPE_INACTIVE` | `REJECTED` | false | the document type is inactive (create and retry; also a type deactivated after it was saved in a selection). Meaning as in DEF | not by the caller alone: an administrator must reactivate the type |
| `NO_TEMPLATE` | `REJECTED` | false | create path: the type has no published template, or the `format` the item named is not published for it. Meaning as in DEF | not by the caller alone: needs a published template, or a different `format` |
| `NUMBERING_INACTIVE` | `REJECTED` | false | create path only: the type has no active numbering configuration. A retry keeps its number and does not check this. Meaning as in DEF | not by the caller alone: needs active numbering |
| `FORMAT_REQUIRED` | `REJECTED` | false | create path: the item names no `format`, the type's active default template is not usable, and more than one format is published, so none can be chosen | yes: send `format` |
| `SIGNATURE_NOT_OWNED` | `REJECTED` | false | the item names a `signatureId` the requester does not own (create and retry path) | yes: omit it or use an own signature |
| `DATA_NOT_READABLE` | `REJECTED` | false | retry path only: the requester may not read the data of the existing FAILED document | not by the caller alone: needs the missing read access |
| `SELECTION_NOT_AUTHORIZED` | `REJECTED` | false | create path: an explicit selection reads a table whose read authority the requester lacks | not by the caller alone: needs the access, or drop the selection |
| `SELECTION_ROWS_MISSING` | `REJECTED` | false | selected rows no longer exist or are inactive: on the create path the item's explicit selection; on the retry path the FAILED document's stored selections (the document stays FAILED, nothing is refreshed or queued) | yes on create: select existing rows; on retry the stored selection cannot be edited here |
| `SELECTION_INVALID` | `REJECTED` | false | create path: any other selection-rule failure (for example a table not registered for selection). Retry path: a stored selection over the row limit | yes on create: correct the selection |
| `DOCUMENT_NO_LONGER_RETRYABLE` | `REJECTED` | false | retry path only: under the shipment lock, or on the re-read after a confirmed rollback of a lost optimistic race (see `TRANSIENT_DATABASE_CONFLICT`), the FAILED document is gone, inactive or CANCELLED, so it cannot be retried (a later request follows the DUP rules afresh) | no |
| `TRANSIENT_DATABASE_CONFLICT` | `FAILED_TO_QUEUE` | true | create path: a deadlock, lock timeout, serialization failure or optimistic-lock failure aborted the item. Retry path: a deadlock, lock timeout or serialization failure aborted it. Nothing was created or queued. On the retry path an *optimistic-lock* loss is not this code: the item is `IN_PROGRESS` (a concurrent retry or requeue won) and reports the document being retried; the document is re-read after the confirmed rollback and reported as it is then (current status and attempt); if it is then missing or no longer linked to the shipment, the item is `REJECTED`/`DOCUMENT_NO_LONGER_RETRYABLE` without document fields (R1); if inactive or CANCELLED, `REJECTED`/`DOCUMENT_NO_LONGER_RETRYABLE` with its fields; if still FAILED with the attempt count read before the lock (nobody requeued it; the optimistic-lock failure may be wrapped and come from elsewhere), this code, retryable, without document fields (decision Q-LR); if the re-read or its shipment-linkage check fails, `IN_PROGRESS` with the document id only. An uncertain commit or rollback is never re-read this way: it follows the uncertain-commit rule below | resubmit later; the existing-document rules make a repeat safe |
| `UNEXPECTED_ERROR` | `FAILED_TO_QUEUE` | false | any other unexpected failure of the item; its transaction rolled back. This includes a create item whose shipment was deactivated after the request resolved the shipment tables (no create-path code exists for it; a shipment already inactive before resolution is a 404 for the whole request) (D-I). The server log records the item's type id and exception class name only | no: do not repeat blindly; report it |
| `COMMIT_OUTCOME_UNCERTAIN` | `FAILED_TO_QUEUE` | true | the commit's result is unknown (a commit exception, a failed rollback, a transaction that could not be observed or started) and the re-read of the shipment's documents of the type found no blocking document. Nothing is claimed about whether the item was committed | read the reconciliation GET; resubmitting is safe because of the duplicate rule |

Compatibility rule: once a client may depend on a published reason code, it is not renamed and its meaning does not
change without an explicit contract change and a compatibility review. New codes may be added, so clients must treat
an unknown `reason` safely (show a generic message, never assume it is one of the codes above). `SELECTION_ROWS_MISSING`
is the one code for missing selected rows on both paths. RETRY describes when a retry item is rejected; the codes are
defined here.

Partial success is normal: items are independent and the order of results equals the order of the request.
**Item bounds (DEC-08b, S-16; amended 2026-10-19):** each item transaction (create and retry, bulk request and
RETRY-ALL) runs with `SET LOCAL lock_timeout = 5000 ms` and `SET LOCAL statement_timeout = 15000 ms`
(`app.bulk.item-lock-timeout-ms`, `app.bulk.item-statement-timeout-ms`; both at least 1). A lock wait over the bound is
`FAILED_TO_QUEUE`/`TRANSIENT_DATABASE_CONFLICT`, `retryable=true`, nothing written; a statement over the bound is
`FAILED_TO_QUEUE`/`UNEXPECTED_ERROR`, `retryable=false`, nothing written. The values end with the item transaction and
never apply to other work on the pooled connection. This supersedes "no lock timeout is added" for bulk item
transactions only; BR-040(b) (a production-wide `lock_timeout`) stays deferred. A PostgreSQL deadlock is reported as
`FAILED_TO_QUEUE` with `retryable=true`. **HTTP status:** 202 when at least one item is `QUEUED` or `REQUEUED`;
otherwise 200 (DEC-02; no 207). Whole-request errors: 400 (validation, over 50 items, duplicate ids), 403 (AUTH-2), 404
(unknown or inactive shipment), and **503** with `Retry-After: 5` and an `ApiError` body without details when the
instance already runs its maximum of concurrent bulk requests (`app.bulk.max-concurrent-requests`, default 4, counted
over bulk generation and RETRY-ALL together; refused at once: nothing is written and the orchestrator does not run,
although the strict check before it has read the shipment's tables). Precedence: authentication (401), request-body
validation (400), method security (403), the strict table check (403 with details, or 404), then the 503. Explicit items over 50 or with duplicate types are refused by body validation before it; the orchestrator's
own 400s (nothing to generate, or a saved selection or defaults set resolving to more than 50 types) come after it. No
request-duration limit is fixed (DEC-08b).

**Uncertain commit (DEC-03, DEC-14).** Each item runs in its own transaction, observed by `BulkTransactionRunner` as
`COMMITTED`, `CONFIRMED_ROLLBACK` or `UNCERTAIN`. `UNCERTAIN` (a commit whose result is unknown, a failed rollback, a
transaction that could not be observed) is settled only by re-reading the persisted documents of the shipment and type: a
blocking document is reported as it is now (`IN_PROGRESS` for PROCESSING, else `ALREADY_EXISTS`), never as `QUEUED`;
otherwise the item is `FAILED_TO_QUEUE` with reason `COMMIT_OUTCOME_UNCERTAIN` and `retryable=true`. A rollback is never
inferred from a missing document. A transaction that is rolled back although the item did not ask for it is
`FAILED_TO_QUEUE`/`UNEXPECTED_ERROR`, never `QUEUED`. Failures are classified by type (a selection the requester may not
read, vanished selected rows, a transient database conflict by SQLSTATE `55P03`, `40P01`, `40001` or a locking
exception); everything else is `UNEXPECTED_ERROR`, not retryable, with no exception text.

**REC — Reconciliation GET (A5, D).** `GET /api/v1/shipments/{shipmentId}/bulk-document-generation`, authority
`SHIPMENT_READ` and `DOCUMENT_READ` (it returns document metadata the shipment response already embeds). It is
**read-only**: it never creates, queues, requeues, allocates numbers, writes audit or outbox rows. It is uncached
(no `@Cacheable`, a direct repository read, `Cache-Control: no-store`), because the cached shipment response is not
evicted on requeue or completion (V). Optional repeated `documentTypeId` filter (at most 50). Response: `shipmentId`,
`generatedAt`, and per document type the most relevant active, non-cancelled document (same precedence as DUP) with
`documentId`, `documentNumber`, `documentStatus`, `generationStatus`, `attempt`, `origin`, `createdAt`, `createdBy`,
`failed` and, for FAILED, a **fixed generic `failureReason`** — never the stored `generation_error` (internal text, and
not exposed anywhere today), plus `documentsOfType` (the count when several exist). Documents created before the
latest request appear like any other: the response has no request identity, so the caller compares `createdAt` with its
own request time and uses `origin`. **Lookup versus retry:** this GET is lookup only. The `POST` is the only operation
that mutates; resubmitting it is a retry (it requeues FAILED items and creates missing ones) and must not be used as a
status check. A richer failure category would need a persisted category and is out of scope (unresolved decision U3).

**REC response contract (approved 2026-10-12; refines the field list above, adds no behavior).**
- Body: `shipmentId`, `generatedAt` and `items`, an array with one element per document type that has a relevant
  document (a type without one does not appear). The order of `items` is not specified.
- Each element: `documentTypeId` (identifies the type), `documentId`, `documentNumber`, `documentStatus`,
  `generationStatus`, `attempt`, `origin` (`BULK`|`OTHER`), `createdAt`, `createdBy`, `failed`, `failureReason`,
  `documentsOfType`. It is a dedicated minimal response record; no JPA entity is serialized.
- `failed` is `generationStatus == FAILED`. `failureReason` is present only then, as a fixed, generic, non-sensitive
  message (the same text for every failed document); it is omitted otherwise (field-level
  `@JsonInclude(NON_NULL)`, the convention of `EmployeeResponse` for conditionally visible fields; the bulk `POST`
  result serializes its nulls, which is a deliberate difference). The stored `generation_error` is never exposed.
- Filter: optional repeated `documentTypeId`. Duplicate values are accepted (and de-duplicated internally) and each
  submitted value counts toward the limit of 50; 51 or more submitted values, or a value that is not a UUID, is a 400.
- Unchanged: precedence as in DUP, authorities `SHIPMENT_READ` and `DOCUMENT_READ` checked before the shipment is looked
  up (the same 403 for an existing and an unknown id), 404 for an unknown or inactive shipment, `Cache-Control:
  no-store`, no write of any kind. The shipment is checked with the lightweight active-shipment read, not the graph or
  the cache.

**RETRY-ALL — Retry every eligible failed bulk document of a shipment (DEC-12, DEC-15; AC14).**
`POST /api/v1/shipments/{shipmentId}/bulk-document-generation/retry-failed`. It never creates a document, never takes a
numbering counter lock, and is separate from the bulk `POST`. Retrying one file is unchanged: send that document type to
the bulk `POST` (a FAILED document of the type is retried, `REQUEUED`); the manual `/requeue` requeues one document without
refreshing its snapshot.
- **Request.** The body is optional: `{ "wantsPdf": boolean, "signatureId": UUID }`. An omitted body or option means
  `wantsPdf=false` and no signature. The supplied options apply to every retried document of the call. A `signatureId` the
  requester does not own gives that item `REJECTED`/`SIGNATURE_NOT_OWNED`. **The original PDF and signature options of a
  document are not stored; a retry or retry-all that omits them does not reproduce them.** No migration stores them.
- **Authorization.** The same as the bulk `POST`: `DOCUMENT_GENERATE` and `SHIPMENT_READ` by method security before the
  shipment is looked up, plus the strict shipment-derived table-read check (the snapshot is re-resolved): generic 403, or 403
  naming only the missing authorities; 404 for a missing or inactive shipment. Under the seed grants this is
  ADMINISTRATOR-only (DEC-05).
- **Eligible documents.** Active, linked to this shipment, `status = FAILED`, `bulk_generated`, not `synced`. Others are not
  listed and not touched (a FAILED manual or synced document is requeued only by the manual endpoint). At most 50 documents per
  call, ordered by document-type code, then document id; a client calls again for any remainder (idempotent: requeued
  documents are no longer FAILED). There is no new response field. A document blocked by a live document of its type
  (active, neither FAILED nor CANCELLED: the DUP blocking set) is not a candidate, so blocked documents never take one of
  the 50 places (decision D-D).
- **Processing.** Candidates are read once outside any item transaction; the shipment tables are resolved once per request;
  each document is its own transaction: lock the shipment, re-read the document and re-check eligibility, linkage and shipment
  activity, refresh the snapshot, requeue, write exactly one outbox row, commit. Lock order shipment, document row, outbox; no
  counter lock. Number, template version and runtime values are kept. A document no longer eligible under the lock reports
  `REJECTED`/`DOCUMENT_NO_LONGER_RETRYABLE`, `IN_PROGRESS` (a concurrent retry won) or `ALREADY_EXISTS` (no longer FAILED);
  a candidate found blocked by a live document of its type (before or under the lock, for example an older candidate once
  a newer one of the type is requeued) is not retried and reports `REJECTED`/`DOCUMENT_NO_LONGER_RETRYABLE` with its own
  id and fields, never the blocking document (decision D-D);
  a failed item never affects the others. An unknown commit result follows the uncertain-commit rule above, except that
  the named document is re-read and reported as itself (PROCESSING: `IN_PROGRESS`; another live status but FAILED:
  `ALREADY_EXISTS`; otherwise `FAILED_TO_QUEUE`/`COMMIT_OUTCOME_UNCERTAIN`, retryable), never a sibling (decision Q-UC).
- **Response and status.** `ShipmentBulkGenerationResponse`, one item per retried document in the order above; 202 when any
  item is `REQUEUED`, otherwise 200 (also when nothing is eligible, with an empty `items` list); 404 and 403 as above.

**REL — Outbox, audit, errors (D).** Each item writes its outbox row in the item transaction exactly as the manual
path does (`OutboxMessagePublisher.saveOutboxMessage`; afterCommit publish; poller as fallback). Existing audit stays
(numbering allocation, status changes, `REQUEUE`, `UNSYNC`). One request-level audit entry records the shipment, the
requester and per-outcome counts by type code, never contents. Per-document audit rows join the item transaction, so a
rolled-back item (including the loser of an optimistic race) leaves none; the request-level entry is still written.
The request-level entry lists, per outcome, the type codes (the type id for an unknown type) and is written best effort
after the items committed; if a non-fatal `Error` interrupts the request, the entry is still written with the items done
so far and `"interrupted": true`, and the `Error` propagates (500) (decisions D-C, D-F). Saved-selection, custom-value and defaults writes are
audited as stated above. Logs carry ids and outcomes only.

**PERF — Query shape (D).** Per batch: one shipment-table resolution. Per item: a bounded, N-independent number of
statements. Duplicate reads filter on `shipment_id` (index V21). `shipment_document_selections` is read by shipment
id; its unique index covers that lookup. No other index, cache or infrastructure is added without a measurement. The
reconciliation GET is one query. The `create` cache eviction (once per item, `allEntries`) is left as is.

**GOV — Government files and manual links (D).** Not touched. Regression tests prove government-file upload and manual
link/unlink still work on a shipment with bulk documents; bulk documents are unsynced (V), so the existing rule that an
unsynced document's shipment link cannot change applies.

### Acceptance criteria
1. **Defaults:** `GET` returns the defaults; `PUT` changes only the flag; a caller with only `DOCUMENT_GENERATE` sees
   only `id`, `code`, `name`, `ready`; `DOCUMENT_TYPE_READ` sees full readiness; `PUT` needs `DOCUMENT_TYPE_UPDATE`;
   the literal path routes correctly beside `/{id}`.
2. **Saved selection:** `GET` without a saved selection returns the defaults (`DEFAULTS`) and persists nothing; `PUT`
   stores a copy (`SAVED`); changing the defaults afterwards leaves the saved selection unchanged; `DELETE` returns the
   shipment to the defaults; `PUT` rejects empty, over-50, duplicate or inactive types; a later-deactivated type stays
   saved, shows `ready=false`, and is `REJECTED` (not dropped) in a bulk request; authorities as in SEL.
3. **Custom values:** stored once per shipment; a document created by bulk gets shipment values overlaid by the item's
   `runtimeValues` (item wins); later shipment-value edits do not change existing documents; no master row is
   created or changed; an ordinary shipment update (`PUT /shipments/{id}`, status change) neither clears nor alters
   `custom_values`.
4. **Bulk creation:** each accepted item yields one document linked to the shipment with the type's published
   template, a number, a snapshot, `synced=false`, `bulk_generated=true`, PROCESSING/QUEUED and an outbox row; at most
   50 items; HTTP 202 when any item is `QUEUED`/`REQUEUED`, otherwise 200.
5. **Partial failure:** invalid create items (inactive type, no template, deactivated numbering, unreadable or missing
   selection) are `REJECTED` with a reason and consume no number; valid items are still created. A FAILED document is
   still retried when its numbering was deactivated or its template unpublished after creation.
6. **Strict authorization:** a caller missing a needed table authority gets 403 with the missing authority names only
   and no data; missing `DOCUMENT_GENERATE` gets the generic 403; no grant is changed. An authority-matrix test built
   from the verified seed role sets proves that SALES, DOCUMENTATION, LOGISTICS and MANAGEMENT are refused (403) and an
   ADMINISTRATOR-equivalent set is accepted.
7. **Duplicates and concurrency:** concurrent identical requests create at most one document per type with distinct
   numbers; manual-then-bulk and bulk-then-manual give the outcomes in DUP, with no deadlock or 5xx in either order;
   concurrent retries of one FAILED item queue it once and report the loser `IN_PROGRESS`; a deadlock or lock failure
   is `FAILED_TO_QUEUE` with `retryable=true` and leaves no document, number or outbox row.
8. **Retry:** automatic redelivery and manual `/requeue` keep the snapshot; an explicit bulk retry of a FAILED
   unsynced `bulk_generated` document refreshes it from current shipment data and keeps number, template version and
   runtime values; a FAILED synced or non-bulk document is requeued without a refresh; the refresh and the requeue are
   atomic.
9. **Snapshot:** an item's snapshot equals what `resolve()` returns for the same document; shipment edits after the
   request commits do not change an accepted document.
10. **Reconciliation:** the GET is read-only and uncached and shows the current status, number, attempt and generic
    failure reason immediately after a requeue or completion (no stale cache); it distinguishes `origin` and
    `createdAt`; it exposes no stored error text; authorities as in REC.
11. **Performance:** statements reading the shipment-derived tables (the list `DocumentDataResolver.shipmentSources`
    reads: shipments, containers, customers, consignees, notify parties, ports, terms, line, forwarder, companies) do
    not grow with the number of items for items without selections; the batch's
    statement count grows linearly with a constant per-item cost.
12. **Compatibility:** the manual endpoints, `unsync`, `resolve()`, the consumer and the existing controller, consumer,
    retry-flow and completion-guard tests behave and pass as before; shipment creation never triggers generation.
13. **Outbox and audit:** every committed item has exactly one outbox row; a rolled-back item has none; the existing
    audit records are still produced and one request-level entry is added.

### Unresolved decisions (only where the repository cannot determine the answer)
- **U1 GATE — grants (deployment usability gate, not an implementation blocker).** Decided on evidence: `SHIPMENT_UPDATE`
  is the write permission for selections and custom values (conventions verified in SEL), and the strict table-read
  check stays. **Under the verified seed grants (see "Verified facts") the strict bulk generation endpoint is
  ADMINISTRATOR-only**: SALES and DOCUMENTATION lack the party and port reads, LOGISTICS and MANAGEMENT lack
  `DOCUMENT_GENERATE`. Spec 011 changes no grant, adds no permission and assumes no broader role access; its acceptance
  tests prove the refusal for the other seed role sets (AC6). **Any future grant change — giving a role
  `DOCUMENT_GENERATE`, the table reads or `SHIPMENT_UPDATE` — needs a separate explicit owner decision with its own
  migration or administration step and tests, and is outside this feature.** The effective grants of running databases
  are not verified (I). **Decided (DEC-05): v1 accepts the verified seed-grant behavior**; any grant change is a separate task. Implementation
  of Spec 011 does not depend on a grant change, and the feature is usable only by ADMINISTRATOR until one is made.
- **U2 (resolved).** `bulk_generated` (V32) is retained; rationale, alternatives and migration impact are in MARK.
- **U3 (resolved).** The reconciliation GET keeps a fixed generic failure reason. **V:** the model has no error
  category — `GenerationStatus` is PENDING, QUEUED, GENERATING, COMPLETED, FAILED and `generation_error` is free text
  that no response exposes — and no need for a category is demonstrated, so none is added. A category would be a
  separate, later change.

### Separate findings (not part of this feature)
- **V** The manual first-generation path (`generateUnified`) checks only `shipments` read authority while the render
  reads all shipment-derived tables. Not changed here (requirement 4); candidate for its own registry item.
- **V** The shipment cache is not evicted when a linked document is requeued or completes, so `ShipmentResponse.documents`
  can show a stale status for the cache lifetime. Not changed here; the reconciliation GET avoids it.

## Clarification items (historical; the status of each is in "Refined v1 scope and decisions" above)

1. **Default-type persistence:** dedicated table (R1) versus the existing settings mechanism (`SystemSetting`). A
   table needs migration approval.
2. **Authorization.** To be decided, given the seed state above (no permission is invented here):
   - Who may read and who may update the default list, and whether existing permissions are reused, grants are
     widened, or a new permission is needed.
   - **Original stub requirement, restored:** authorization must cover (a) the shipment operation, (b) document
     generation, and (c) reading the source data each selected template needs (`DocumentDataAccess`, table
     readability). Shipment creation and bulk generation stay separate; creation does not trigger generation.
   - Who may **read bulk results** (per-item status, failure reasons, access to generated documents), and how that
     relates to existing document-read rules.
3. **Several documents of the same type per shipment:** may bulk generation intentionally create another one, and is
   an explicit override needed? Manual generation already allows it. Unresolved business decision.
4. **Format and signature per document type:** the manual request carries `format`, `wantsPdf` and `signatureId`
   per call. How these are chosen for each item of a bulk request is undecided.
5a. **Batch status and outcome discovery.** Whether a persistent batch resource is needed, and what read mechanism
   lets a client see the outcome of a bulk request (R4 proposes deriving it from the shipment's linked documents).
   Required scenario: the creation transaction commits but the response is lost (timeout-after-commit); the client
   must be able to discover which documents were created, queued, or failed. **Resolved (A5): the uncached reconciliation GET plus resubmission.**
5b. **Durable request identity and idempotency.** Whether a bulk request carries a durable identity (and what
   recognizes a repeated request), or whether best-effort duplicate prevention (R3, R5) is accepted. Without an
   approved identity, a retry cannot be told apart from a deliberate second request. No key, table or
   endpoint is chosen here. **Resolved (DEC-01): best-effort duplicate prevention; no durable identity in v1.**
6. **Shared logic versus a narrower implementation:** extract the controller's creation sequence into a shared
   service (refactors a `@Transactional` controller covered by existing tests), or have the new orchestrator call the
   same services in the same order (about 25 lines that may drift from the manual path). Extraction needs a
   demonstrated need, regression tests and your approval.
7. **Auditing.** Which audit events and fields record the bulk request, each item's outcome and each rejected item,
   and how they link the shipment, the bulk request (subject to 5a and 5b), the documents and their asynchronous
   jobs. The requirement itself is stated under Requirements; the existing audit behavior is preserved.
8. **Default type becomes unavailable.** Behavior when a configured default type is deactivated, or loses its
   published template or numbering configuration: how it appears in the offered list, and how a request that
   selects it is reported (per item, never silently dropped).
9. **Offered types and responses.** Which types are offered (all active types with a published template, or only
   the configured defaults); the per-item response shape for items that cannot be generated; regeneration after a
   shipment edit; frontend contract.
10. **Retryable failures and per-item retry reporting.** Which failure types are retryable by resubmission or requeue
    (for example number allocation failure, missing or unpublished template, incomplete source data, rendering,
    storage, message publication, a deactivated numbering configuration) and which are permanent. How a retry
    reports each item's new outcome, and whether a retry reuses the failed document's number or allocates a new one.
    The existing consumer already separates permanent failures (marked FAILED, not retried) from retried ones; that
    mapping is not yet assessed for bulk items. Open.
11. **In-flight requests when the defaults change** (see Requirements). Open until decided; no behavior is assumed.

## Risks

- A client retry after a timeout, or concurrent identical requests, can create duplicate documents and consume
  numbers unless a mechanism like R3 is adopted; R3 itself is only best effort (see its limit). Concurrent duplicate
  submissions for one shipment are serialized only by the shipment lock, and only for the part that runs after the
  lock is taken.
- **Cache invalidation.** `GeneratedDocumentService.create` clears the `shipmentList` and `shipment` caches for all
  entries each time a shipment-linked document is created, so a bulk request of N items clears them N times. No
  measurement exists; no performance impact is claimed or ruled out.
- Bulk generation adds load on the shipment lock and the numbering row lock of each selected type.
- Refactoring the manual path would put the existing controller tests at risk: `DocumentGenerationController*Test`
  (Routing, ShipmentLink, Requeue, Signature), `DocumentGenerationConsumerTest`, `DocumentGenerationRetryFlowTest`,
  `DocumentGenerationCompletionGuardTest`.
- Concurrency behavior needs a disposable PostgreSQL environment to test (see the spec 010 handoff).

## Not in scope

Replacing the manual engine or changing its API; mandatory shipment association; a parallel rendering, numbering or
workflow engine; auto-generating every configured type without selection; removing or altering `shipment_documents`;
adding permissions or changing existing grants as part of this documentation; any implementation before you approve
a plan. Nothing here is implemented by specs 009/010; do not start the feature before you approve a plan.
