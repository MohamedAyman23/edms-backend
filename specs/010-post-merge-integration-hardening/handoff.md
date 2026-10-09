# Handoff — Spec 010: Post-Merge Integration Hardening and Numbering Reconciliation

Written 2026-10-09. **Start here.** Read this file, then [spec.md](spec.md), [research.md](research.md) and
[tasks.md](tasks.md). Do not repeat the merge, security or numbering audits; their evidence is in
[spec 009's handoff](../009-remote-main-integration/handoff.md) ("Closure status" and §0). Facts are VERIFIED
2026-10-09 unless labelled INFERENCE or OPEN.

## 1. Git state

- Branch `main`; HEAD = merge `cf34d55a3cb470aa7e21c505b4e530feaf6455f1`, parents `c7d8125` (local `main`) and
  `d80adc5` (`origin/main`).
- `main...origin/main [ahead 13]`, 0 behind. **Nothing has been pushed.**
- No tracked changes, nothing staged, no merge in progress.
- Untracked, preserve, never stage unless asked: `EDMS-BUG-AUDIT.md`, `SECURITY-HANDOFF.md`,
  `specs/004-document-engine-hardening/`, `specs/006-email-delivery-hardening/`,
  `specs/009-remote-main-integration/`, and this directory `specs/010-post-merge-integration-hardening/`.
- `.specify/feature.json` (gitignored local pointer) points at this spec.

## 2. Commits from spec 009 (local only)

| Commit | Subject |
|---|---|
| `7adcd66` | style: reformat DocumentGenerationController (formatting only, no code change) |
| `c7d8125` | fix(db): renumber local system metrics permission migration V19 to V23 (avoid collision with origin/main V19-V22) |
| `cf34d55` | merge: integrate origin/main (keep F1–F8; 401/503 entry point; ID-based self-status check) |

## 3. Verified test results (on the merge)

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
- V19–V22 are shared: never edit, rename or remove them. V22 stays unchanged. Local system metrics is V23.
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

- **V24 blocked**: unknown which shared or deployed databases applied `origin/main` V19–V22 or the teammate's
  pre-merge V12–V17 (task T003). Do not infer; do not inspect external databases without explicit authorization.
  2026-10-09: the teammate confirmed **no code changes beyond the pulled `origin/main` commits** — code only, not
  database history; the database question (verbatim in [research.md](research.md) R1) is still unanswered.
- **Decided 2026-10-09** (spec.md Clarifications): D2/FR-014 — V22 unchanged, columns dropped only by a later
  migration after T003 and an approved rule; D3 — Option B, numbering API fields kept as pass-throughs backed only
  by `NumberingConfiguration`; D4 — Option B, `default_template_id` kept as an independent setting.
- **Q4 (decided 2026-10-09)**: omitted/`null` numbering fields leave the configuration unchanged (no clearing or
  deactivation via document types); omitted/`null` `defaultTemplateId` is cleared; identical settings on an issued
  series are a no-op, protected changes 409.
- Spec 009 FR-015 is decided (`7adcd66`) but its marker in spec 009 `spec.md` is not updated yet (T008).

## 6. Evidence caveat carried from spec 009

Timestamps show spec 009 files were last modified by 21:42:09, before the integration commits began (after 21:58).
INFERENCE: spec 009 was not modified during the commits or merge; timestamps are not a byte-for-byte comparison.
Spec 009 was later edited deliberately for its post-merge update and closure note.

## 7. First actions for the new session

1. T001: confirm the Git state above (read-only).
2. T003 and T005: ask the user to obtain the teammate's migration-history answer and the frontend usage answer.
3. T006 + T009: get approval for the throwaway test containers, then T010 to run the three `*IT` classes.

Status 2026-10-09: T001, T005 (backend evidence only), T006, T009–T012 done. Open: T003 (shared/deployed database
history — the user's own environment is confirmed only), T004, T008. T007 done (D2/FR-014, D3 = B, D4 = B). Next:
approve Q4 (document-type missing-field semantics) to unblock T018; V24 (T022–T024) stays blocked on T003.
Status 2026-10-09 (later): Q4 recorded; T015–T020 implemented and verified (unit tests, disposable `*IT` run 15/15,
full suite 1,446/0 failures); uncommitted, awaiting review and a commit message (T021). Next after that: FR-013/sync
(T025–T029); V24 still blocked on T003; T008 still awaits wording approval.

Status 2026-10-09 (review follow-up, uncommitted): the four approved document-type compatibility fixes done and
tested (full suite 1,459/0). Counter write-back race reproduced by `NumberingCounterRacePostgresTest` and fixed 2026-10-10 (T034; was failing by
design; research R6): test now 4/4, full suite 1,463/0, `*IT` 15/15). Allocation from soft-deleted configurations documented,
decision pending (T035). T021 commit still awaits review and a message.

## 8. Not allowed without explicit authorization

Push, pull, fetch, reset, restore, amend, stash, rebase, branch creation, broad staging (`git add .`/`-A`),
commits without an approved message, database writes or inspection of non-authorized databases, editing shared
migrations, unrelated cleanup, and running `/speckit-plan` or `/speckit-tasks` on existing specs (they regenerate
whole files).
