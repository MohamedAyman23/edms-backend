# Handoff — Spec 010: Post-Merge Integration Hardening and Numbering Reconciliation

Written 2026-10-09, updated 2026-10-10 (HEAD `cb0731c`). **Start here.** Read this file, then [spec.md](spec.md), [research.md](research.md) and
[tasks.md](tasks.md). Do not repeat the merge, security or numbering audits; their evidence is in
[spec 009's handoff](../009-remote-main-integration/handoff.md) ("Closure status" and §0). Facts are VERIFIED
2026-10-09/10 unless labelled INFERENCE or OPEN.

## 1. Git state (2026-10-10)

- Branch `main`; HEAD = `cb0731cd4619917d911e0bb0eaee08e610ac6089` (fix(numbering): protect issued sequence
  history), on `e25399e` (fix(numbering): isolate configuration state and prevent sequence races), on the merge
  `cf34d55`.
- `main...origin/main [ahead 15]`, 0 behind (last fetched `origin/main` = `d80adc5`; nothing fetched since).
  **Nothing has been pushed.**
- Uncommitted tracked changes: this spec's documents (`spec.md`, `research.md`, `data-model.md`, `tasks.md`, this
  file) and `DocumentTypeIT.java` (asserts the dropped column is absent). Nothing staged.
- Uncommitted new files: `src/main/resources/db/migration/V24__drop_document_type_numbering_duplicates.sql`,
  `DocumentTypeNumberingColumnsMigrationPostgresTest.java`, `src/test/java/com/almanara/edms/migration/FlywayMigrationOrderPostgresTest.java`.
- Untracked, preserve, never stage unless asked: `EDMS-BUG-AUDIT.md`, `SECURITY-HANDOFF.md`,
  `specs/004-document-engine-hardening/`, `specs/006-email-delivery-hardening/`,
  `specs/009-remote-main-integration/`.
- `.specify/feature.json` (gitignored local pointer) points at this spec.

## 2. Local commits (none pushed)

| Commit | Subject |
|---|---|
| `7adcd66` | style: reformat DocumentGenerationController (formatting only, no code change) |
| `c7d8125` | fix(db): renumber local system metrics permission migration V19 to V23 (avoid collision with origin/main V19-V22) |
| `cf34d55` | merge: integrate origin/main (keep F1–F8; 401/503 entry point; ID-based self-status check) |
| `e25399e` | fix(numbering): isolate configuration state and prevent sequence races (T015–T020, T034; spec 010 documents) |
| `cb0731c` | fix(numbering): protect issued sequence history (T036: purge, document-type delete and reassignment guards) |

## 3. Verified test results (merge results below; later results in §7)

- `mvn -DskipTests compile` and `test-compile` succeeded.
- Targeted set: 28 classes, 159 tests, 0 failures, 0 errors, 0 skipped.
- Full suite (`mvn -q test`): 168 classes, 1,434 tests, 0 failures, 0 errors.
- **Not run meaningfully:** `DocumentTypeIT`, `ShipmentDocumentIT`, `TemplateUploadIT` — 0 tests each,
  `EDMS_TEST_JDBC_URL` unset. Remote document-type numbering, shipment link and template upload are unverified end
  to end. Their harness allows Flyway `clean`: never point it at `almanara_edms_dev`.
- **Update 2026-10-09 (T010):** the three classes were then run on the unchanged merge against disposable
  PostgreSQL/Redis containers (removed afterwards): 14 tests, 0 failures, 0 errors, 0 skipped. Exact command in
  [quickstart.md](quickstart.md) §1; evidence in [research.md](research.md) R2. The shipment-document add/remove
  endpoints and `documentIds` still have no tests.

## 4. Architecture decisions in force

- `NumberingConfiguration` is the **only** source of numbering configuration and allocation. Do not keep numbering
  in `document_types`; do not copy `document_types` values over configurations without a verified, approved rule.
- V19–V22 are shared: never edit, rename or remove them. V22 stays unchanged. Local system metrics is V23. V24
  (2026-10-10, uncommitted) drops the five V22 numbering columns and three checks with `IF EXISTS`; configuration
  values win; `default_template_id` stays.
- FR-013 (spec 009, decided): `generated_documents.shipment_id` is authoritative; 409 when linking to a different
  shipment at every entry point; same-shipment no-op; link changes need a synced `DRAFT` document; document
  permission + `SHIPMENT_READ` (+ `SHIPMENT_CREATE/UPDATE` on shipment endpoints); shipment `documentIds`
  replace-all is atomic over **active** linked documents (inactive ones stay linked; omitted/null = unchanged; empty
  = detach all active); **locking protocol**: every link-changing path takes a pessimistic write lock on the one
  shipment row it changes before reading its links, document rows keep their optimistic version check; cache
  eviction on successful changes; `shipment_documents` kept until spec 009 T047's gate. Source:
  [009 spec](../009-remote-main-integration/spec.md), [009 contracts](../009-remote-main-integration/contracts/api-behavior.md).
- Unauthenticated → 401; revocation-store outage → 503. Self-status check compares user ids.

## 5. Blockers and open decisions

- **T003/T004 stay OPEN and gate rollout of V24 (T037)**: unknown which shared or deployed databases applied
  `origin/main` V19–V22 or the teammate's pre-merge V12–V17 (task T003). Do not infer; do not inspect external
  databases without explicit authorization. 2026-10-09: the teammate confirmed **no code changes beyond the pulled
  `origin/main` commits** — code only, not database history; the database question (verbatim in
  [research.md](research.md) R1) is still unanswered. V24 is development-complete (user decision 2026-10-10) but
  must not reach a shared, staging, demo or production database, or be pushed toward one, until that history is
  known and each such database's `document_types` numbering values have been compared with its
  `numbering_configurations` (V24 discards the type copies; the data is not recoverable afterwards).
- **Decided 2026-10-09** (spec.md Clarifications): D2/FR-014 — V22 unchanged, columns dropped only by a later
  migration (2026-10-10: user chose V24 now, configuration wins, T003 gates rollout); D3 — Option B, numbering API fields kept as pass-throughs backed only
  by `NumberingConfiguration`; D4 — Option B, `default_template_id` kept as an independent setting.
- **Q4 (decided 2026-10-09)**: omitted/`null` numbering fields leave the configuration unchanged (no clearing or
  deactivation via document types); omitted/`null` `defaultTemplateId` is cleared; identical settings on an issued
  series are a no-op, protected changes 409.
- Spec 009 FR-015 is decided (`7adcd66`) but its marker in spec 009 `spec.md` is not updated yet (T008).

## 6. Evidence caveat carried from spec 009

Timestamps show spec 009 files were last modified by 21:42:09, before the integration commits began (after 21:58).
INFERENCE: spec 009 was not modified during the commits or merge; timestamps are not a byte-for-byte comparison.
Spec 009 was later edited deliberately for its post-merge update and closure note.

## 7. Status 2026-10-10 and next actions

Done and committed (`e25399e`, `cb0731c`): T015–T020 (numbering pass-through, Q4 semantics, four review
compatibility fixes), T034 (counter race fix) and T036 (issued-history guards), closing T021. Full suite at
`cb0731c`: 1,471 tests, 0 failures/errors/skips; the three `*IT` classes 15/15 on disposable containers.

Done, uncommitted: T022–T024 (V24 and its migration test; full suite 1,473/0; `*IT` 15/15 with the database at
V24 and no numbering columns on `document_types`). T013/T014 done: `FlywayMigrationOrderPostgresTest` plus the two related migration tests ran 8/8, 0 skipped, on Docker.

Open: T003/T004 (database history; gate rollout, T037), T008 (FR-015 wording approval), T035 (should a soft-deleted
configuration allocate numbers?), T013/T014 commit (tests pass), T025–T029 (FR-013 and sync
hardening), T031–T033 (closure, push on instruction only). Ordered next steps: commit the V24 change and tests on
the user's approval; get the T003/T004 answers before any shared rollout; decide T035 and T008; then T025–T029.

## 8. Not allowed without explicit authorization

Push, pull, fetch, reset, restore, amend, stash, rebase, branch creation, broad staging (`git add .`/`-A`),
commits without an approved message, database writes or inspection of non-authorized databases, editing shared
migrations, unrelated cleanup, and running `/speckit-plan` or `/speckit-tasks` on existing specs (they regenerate
whole files).
