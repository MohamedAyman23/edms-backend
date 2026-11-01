# Spec 011 — Execution plan to completion (2026-10-18)

**Status (2026-10-19, seventh session): see section 18 for the current completion and gate state.** Original status: PROPOSED, awaiting the owner's review of the S-07 closure report (section 12) and the decisions in section 5.** Update 2026-10-19: D-A is APPROVED (minimal scope) by decisions.md section 14; D-B..D-K remain PROPOSED/unresolved; see section 15 for FX-01/FX-05.
Nothing downstream of S-07 is implemented until that review. This plan authorizes no commit, staging, push, migration
against a non-disposable database, or contract change.

## 0. Authority and relation to the other files

| Concern | Authoritative source | Note |
|---|---|---|
| Requirements and API contract | `spec.md` (D-01 wording applied) | unchanged by this plan |
| Implementation contracts 1–12 | `final-plan.md` §13.1 | unchanged by this plan |
| Decisions | `decisions.md` | new decisions are proposed here (section 5) and recorded there only after the owner decides |
| **Task order, status, gates, test strategy, release criteria** | **this file** | supersedes `final-plan.md` §8 and §13.2/13.3 for execution; `final-plan.md` §8 stays as the historical graph |
| Evidence | `evidence.md` | append-only; this plan adds EV-S07-R4 |
| `tasks.md`, `plan.md`, `architecture.md`, `session-handoff.md` | historical / reference | `tasks.md` gets a pointer banner and an S-07 note only |

Labels: **CONFIRMED** = verified by reading the working tree on 2026-10-18 (file:line given) or by a run in this
session; **HYPOTHESIS** = plausible, needs the named test; **REPORTED** = from an earlier session, not reproduced.

## 1. Executive summary and verified baseline

- Repository `D:\AlmanaraEDMS\almanara-edms-master-data`, branch `main`, HEAD `cc324647e346674919fdfbc75c88321fd477bd60`,
  0 staged, 137 status entries (22 modified tracked, 115 untracked). All Spec 011 code, tests, V29–V33 and docs are uncommitted.
- Source manifest (every file under `src/` + `pom.xml`, 918 files, `LC_ALL=C` sorted `sha256sum`): digest
  `ad9e908eaec1e0eb2c78c54e900d3882ed3413a716b9ffe94a9668d8e135a645`, identical to EV-S07-F2b/F2e. No build input changed since F2.
- Fresh S-07 run in this session (EV-S07-R4): 127 unit + 6 PostgreSQL tests, all exit 0, manifest unchanged before/after.
- Implementation is substantially complete (S-01..S-04, RA-01/02, foundation). Remaining work is mostly **verification**
  (foundation PG/IT evidence, reconciliation, snapshot consistency, query counts, retry-all PG, authorization over HTTP, E2E,
  full suite) plus **six confirmed defects** (section 4) and **two PC-VERIFY contract gaps** that make the commit gate unpassable as written.
- Audit method: four independent read-only Opus reviews (bulk core; foundation; retry-all/reconciliation/authorization;
  tests/infrastructure/plan) plus direct verification by the main session of every High/Blocker finding.

## 2. Requirement traceability (AC → implementation → tests → verdict)

| AC / contract | Implementation (CONFIRMED by reading) | Tests today | Level | Verdict | Closing task |
|---|---|---|---|---|---|
| AC1 Defaults | V29; `ShipmentDefaultsService`; `DocumentTypeController` GET/PUT | `ShipmentDefaultsServiceTest`, `…AuthorizationTest`, `ShipmentDefaultsRepositoryIT`, `DocumentTypeShipmentDefaultMigrationPostgresTest` | unit ran; IT/PG never run | partial; **AUD-05** race | FX-05, B-03 |
| AC2 Saved selection | V30; selection entity/service/controller | service, authorization, `…RepositoryIT`, `…MigrationPostgresTest` | unit ran; IT/PG never run | partial | B-03 |
| AC3 Custom values | V31; `ShipmentCustomValuesService`; `RuntimeValuesPrecedence`; mapper ignores | service, data-loss guard, DTO contract, `…ConcurrencyPostgresTest`, `…MigrationPostgresTest` | unit ran; PG never run | partial; **AUD-02** leak | FX-02, B-03 |
| AC4 Bulk creation | orchestrator + executor + runner | `ShipmentBulkGenerationPostgresTest` (S-05), unit, controller | PG (partial context, mocked resolver/access) | partial: `bulk_generated`, `synced`, template version not asserted on PG | S-14, S-13 |
| AC5 Partial failure | PRE in orchestrator | S-05 PG, unit | PG + unit | mostly adequate | S-13 re-run |
| AC6 Strict authorization | `ShipmentGenerationAccess`, controllers | controller MockMvc with literal role sets and mocked authority map | mock | **inadequate** (AUD-10) | S-11 |
| AC7 Duplicates/concurrency | lock order, DUP re-check | `ShipmentBulkConcurrencyPostgresTest` 16, `BulkManualLockOrderPostgresTest` 7 | PG service level | adequate for 55P03; 40P01/40001 unit only | S-13 re-run |
| AC8 Retry | executor `retry`, `replaceBulkSnapshot` | S-07 PG 6 + unit 127 | PG | adequate for explicit/manual retry; automatic retry untested | S-09 |
| AC9 Snapshot | `composeWithShipmentTables`, shared `merge` | `GeneratedDocumentBulkSnapshotTest`, `DocumentDataResolverSharedTablesTest` | mock (parity by construction) | weak; AUD-22 order | S-09 |
| AC10 Reconciliation | `ShipmentBulkReconciliationService` | `BulkGenerationReconciliationTest` (mocked repositories) | mock | inadequate | S-08 |
| AC11 Performance | resolve once per request | none (mock `verify` only) | — | **missing** | S-10 |
| AC12 Compatibility | manual path untouched except AUD-02 | non-Docker suite 2094 (REPORTED); no `*IT` ever run | unit | partial; AUD-02 changes `resolve()` output | FX-02, S-12, S-13 |
| AC13 Outbox/audit | one outbox row per committed item; request audit | S-05/S-06 PG outbox; audit by mock `verify` | PG + mock | partial; AUD-04, AUD-17 | FX-04, S-14 |
| AC14 Retry-all (RETRY-ALL) | `retryFailed`, `ShipmentBulkRetryFailedController`, `findRetryFailedCandidates` | service 22, controller 14 | unit/mock | **inadequate** (no PG); AUD-06 | D-D, RA-03 |
| REL uncertain commit | `uncertain()`, runner classification | unit; PG rollback branch only | unit | lost-ack-after-commit never on PG | S-02b |
| Contract 11 chain | V29–V32 needed; V33 parked | — | — | **AUD-01**: V33 applied on any app start | FX-01 |

## 3. File-by-file audit summary

Bulk core — `ShipmentBulkGenerationService`, `ShipmentBulkItemExecutor`, `BulkTransactionRunner`, `ItemDecision`, `BulkDuplicates`,
`BulkFailureClassifier`, `LockNotAvailableClassifier`, `ShipmentBulkGenerationController`: contracts 1–5, 8, 12 verified by reading
(no QUEUED/REQUEUED without `COMMITTED`; `UNCERTAIN` never infers rollback; runner refuses an outer transaction, `REQUIRES_NEW`,
rollback-only honoured; create lock order counter → shipment; retry shipment → document, no numbering; R1, R2, S07-D10/D11 present;
classifier by SQLSTATE and type, no message text; legacy adapters removed). Defects AUD-03, AUD-04; hypotheses AUD-23.

Foundation — V29–V32, `ShipmentDefaultsService`, `DocumentTypeReadiness`, selection and custom-values services/controllers,
`RuntimeValuesPrecedence`, `ShipmentGenerationAccess`, mapper ignores (`shipmentDefault`, `customValues`, `bulkGenerated`),
`freezeWithSnapshot`, `replaceBulkSnapshot`, resolver shared `merge`: verified by reading. Defects AUD-01, AUD-02, AUD-05; Low AUD-20..22.

Retry-all / reconciliation / authorization — method security before lookup, fail-closed strict check with authority names only,
`JOIN FETCH` candidate query ordered by type code then id, 50 bound, optional body, 202/200, reconciliation read-only,
`no-store`, generic failure reason, `NON_NULL` on `failureReason` only: verified. Owner item AUD-06; Low AUD-17..19.

Unchanged shared code that materially affects behaviour and was read: `DataFetcherService` (class-level `@Transactional(readOnly=true)`,
`getBasicFields`), `GeneratedDocumentService.create/requeueForGeneration/resolveShipment`, `NumberingService.generateNextNumber`,
`OutboxMessagePublisher`, `AuditLogService.logAction`, `GlobalExceptionHandler`, `application*.properties` (Flyway).

Parked (DEC-10, not audited for v1 behaviour): V33, `BulkGenerationLedger`, `BulkAcceptanceService`, `BulkItemProtocol` and their tests.

## 4. Findings register

Severity: Blocker / High / Medium / Low / Info. "Owner" = needs a decision in section 5 before the fix.

| ID | Sev | Status | Finding (evidence) | Ref | Correction | Verify | Task |
|---|---|---|---|---|---|---|---|
| AUD-01 | High | CONFIRMED | V33 is in `classpath:db/migration`; no profile sets `spring.flyway.target` (`application.properties:29-35`, `-dev:31-37`, `-prod:23-29`), so any app start applies the parked ledger (immutable once applied) | contract 11, DEC-10, GATE-V33-APPLY | set `spring.flyway.target=32` in all three profiles (DEC-10 forbids moving the file) — **owner D-A** | boot/Flyway test asserting `max(version)=32` | FX-01 |
| AUD-02 | High | CONFIRMED | `Shipment.customValues` (`@Convert` map, `Shipment.java:170-172`) is a basic attribute; `getBasicFields` keeps every non-association, non-collection attribute (`DataFetcherService.java:620-626`). It therefore appears in every `resolve()`, every unsync/bulk snapshot (including manual documents) and as a mappable template field (`TemplateMappingService.java:137`), bypassing the keys+digest-only CV audit | CV ("no new template feature"), AC12 | exclude `customValues` from basic fields — **owner D-B** confirms it is not a feature | unit: `getBasicFields(Shipment.class)` lacks it; resolver snapshot test | FX-02 |
| AUD-03 | Medium | CONFIRMED | Retry path, stored selection over the row limit: `requireWithinRowLimit` throws through `DataFetcherService`'s class-level `@Transactional(readOnly=true)` proxy (`DataFetcherService.java:38,78-81`), marking the item transaction rollback-only; `REJECTED` has `mustRollBack=false` (`ShipmentBulkItemExecutor.java:205`), so the runner reports `CONFIRMED_ROLLBACK` and `rolledBackUnasked` turns it into `UNEXPECTED_ERROR` (`ShipmentBulkGenerationService.java:352,410`) instead of `SELECTION_INVALID`. Unit test mocks the proxy away | OUT-R `SELECTION_INVALID` | retry-path `REJECTED` decisions roll back (`mustRollBack=true`; nothing written yet), or check the limit without the proxy | PG test through the full service with the real `DataFetcherService` | FX-03 |
| AUD-04 | Medium | CONFIRMED | An `Error` in one item escapes: runner rethrows body `Error`s and does not catch `Error` from commit/rollback (`BulkTransactionRunner.java:133,148,152-154`); orchestrator catches `RuntimeException` only (`ShipmentBulkGenerationService.java:239,281,334`), so committed items' results and the request audit (`:152,199`) are lost and the client gets 500 | REL, OUT "partial success" | **owner D-C**: (a) try/finally so the audit and collected results survive and the request still fails, or (b) map non-fatal `Error` to per-item `UNEXPECTED_ERROR` | unit: `AssertionError` on item 2 of 3 | FX-04 |
| AUD-05 | Medium | CONFIRMED (code path) | Concurrent defaults PUTs read the flagged set without a lock (`ShipmentDefaultsService.java:75-94`); two PUTs merge ({x}+{y}), up to 100 defaults, after which every no-items bulk request is 400 | DEF ("never exceeds 50", whole-set replace) | serialize `replace` (transaction-scoped advisory lock or `FOR UPDATE` before reading) | PG test with two barrier-synchronised PUTs | FX-05 |
| AUD-06 | Medium | CONFIRMED, **owner D-D** | Retry-all applies DUP between same-type documents (`ShipmentBulkGenerationService.java:207-213`, executor `:237-245`): a FAILED candidate with a live sibling (e.g. a manual DRAFT) is reported with the sibling's id and never retried; it stays eligible and takes a slot of the 50 on every call. Deliberate in EV-RA2 but never written into the spec | RETRY-ALL outcomes (spec 680-691) | (a) keep DUP, report the candidate's own id as `REJECTED`/`DOCUMENT_NO_LONGER_RETRYABLE` and amend the spec; and/or (b) exclude blocked candidates in the query | service test + PG 51-candidate test | FX-06 |
| AUD-07 | Blocker (gate) | CONFIRMED | PC-VERIFY requires "no zero-test `*IT` class" for every command, but surefire includes `*IT` in plain `mvn test` (`pom.xml:245-251`) and they report `tests=0` unless `EDMS_TEST_JDBC_URL` is set (`EdmsApiIntegrationTest.java:91-94`, README) | PC-D1 | **owner D-E1**: run the full `mvn test` with the README throwaway-container variables set, so `*IT` run inside it; check every `TEST-*.xml` | surefire XML check | PC-D3 |
| AUD-08 | Blocker (gate) | CONFIRMED | PC-D1 manifest equality cannot hold while BR-033 `pom.xml` hunks stay uncommitted (B02-D6) and C-7 parked files stay out (DEC-10); committing C-7 would ship V33 | PC-D1, B02-D6, DEC-10 | **owner D-E2**: (a) BR-033 (C-A) committed first so `pom.xml` matches, and the manifest compared minus a declared C-7 exclusion list with each path and hash recorded; or (b) exclusion list for both | filtered `cmp` | PC-D4 |
| AUD-09 | Major | CONFIRMED | No HTTP end-to-end test for any Spec 011 endpoint; all PG tests use a partial context (no method security, JWT, real access check or resolver) | AC4–AC6, AC10, AC14 | S-14 on `EdmsApiIntegrationTest` | `*IT` run, tests>0 | S-14 |
| AUD-10 | Major | CONFIRMED | AC6 matrix uses literal role sets and a mocked authority map that omits `shipping_lines`, `freight_forwarders`, `companies` (`ShipmentBulkGenerationControllerTest.java:91-116`) | AC6 | `*IT` with users holding the real seed roles (pattern `DocumentTypeIT.java:265-276`) | per-role 403/202 | S-11 |
| AUD-11 | Major | CONFIRMED | AC11 has no statement-count test | AC11, PERF | PG test with Hibernate statistics or `StatementInspector`, N = 1, 5, 10, 50, real `resolveShipmentTables` | counts | S-10 |
| AUD-12 | Major | CONFIRMED | AC14 has no PG evidence (eligibility, lock-time re-check, concurrency, no counter lock, outbox, 0/1/50/51) | AC14, §7 | `ShipmentBulkRetryAllPostgresTest` | PG | RA-03 |
| AUD-13 | Major | CONFIRMED | "Commit succeeded, acknowledgement lost" never ran on PG; fault tests accept either reason (`isIn`) at `ShipmentBulkGenerationPostgresTest.java:293`, `ShipmentBulkRetryAtomicityPostgresTest.java:332` | DEC-03/14 | PG test throwing after a real commit (`RecordingTransactionManager`); assert never `QUEUED` and no duplicate on resubmit; pin observed reasons | PG | S-02b |
| AUD-14 | Major | CONFIRMED | S-05/S-06 PG evidence predates S07-D10's change to `ShipmentBulkGenerationService`; G-RELEASE needs evidence after the last source change | G-RELEASE | S-13 re-runs every v1 PG class by name | per-class counts | S-13 |
| AUD-15 | Minor | CONFIRMED | Automatic redelivery keeping the snapshot has no test (S07-D8) | AC8 | consumer-path test | unit/PG | S-09 |
| AUD-16 | Minor | CONFIRMED | AC10 freshness only against mocks | AC10 | real JPA + warm cache | PG | S-08 |
| AUD-17 | Low | CONFIRMED | Request audit stores type codes per outcome (not counts), `"null"` for an unknown type, best-effort write (`ShipmentBulkGenerationService.java:528-541`); retry-all audit content unasserted (`ShipmentBulkRetryFailedServiceTest:123` uses `any()`) | REL, AC13 | record type id when code is null; assert content — **owner D-F** on format/best-effort | unit | FX-07 |
| AUD-18 | Low | HYPOTHESIS | Strict check and table resolution are two reads; a link added in between enters the snapshot unchecked | AUTH-2 | accept and record, or derive the check from the resolved tables — owner D-G | concurrency test | D-G |
| AUD-19 | Low | CONFIRMED (path) | Shipment deactivated between lookup and table resolution → `DocumentGenerationException` → 400 with id echoed (`GlobalExceptionHandler.java:178-182`) instead of 404 | RETRY-ALL/bulk 404 | map to `ResourceNotFoundException` | unit | FX-07 |
| AUD-20 | Low | CONFIRMED | Custom-values PUT does not evict `shipment`/`shipmentList` caches (`ShipmentCustomValuesService.java:54-55`) | — | add `@CacheEvict` or record | unit | FX-07 |
| AUD-21 | Low | CONFIRMED, owner | A saved selection/defaults set holding a later-deactivated type cannot be re-saved unchanged (`ShipmentDocumentSelectionService.java:93`, `ShipmentDefaultsService.java:71`) | SEL | owner D-H | — | D-H |
| AUD-22 | Low | HYPOTHESIS | Bulk snapshot selection order may differ from `resolve()` (no ORDER BY) | AC9 | PG parity test with ≥2 selections | PG | S-09 |
| AUD-23 | Low | HYPOTHESIS | Post-commit mapping inside the same `try` as `runner.run` (`:277-283,330-336`); direct `instanceof` OLFE at `:344` misses wrapped/JPA optimistic exceptions | OUT | narrow the `try`; walk the cause chain | unit | FX-04 |
| AUD-24 | Info | CONFIRMED | `TYPE_NOT_FOUND` from the executor carries a type code; a shipment deactivated during create gives `UNEXPECTED_ERROR` (no create-path code) | OUT-R | record in spec, no code change unless owner asks (D-I) | — | S-15 |
| AUD-25 | Info | CONFIRMED | `DocumentGenerationMessageEvent` has no listener; unused 6-arg `RetryCommand` constructor; retry-all does not re-check `bulk_generated/!synced` under the lock (safe today); reconciliation loads whole entities; malformed ids give 400 before 403; V30 FK is NO ACTION (same effect); `IF NOT EXISTS` in V29/V31/V32; custom-values may coerce numbers to strings (HYPOTHESIS) | — | record; no change in v1 | — | S-15 |
| AUD-26 | Minor (docs) | CONFIRMED | `tasks.md` says "no box changed" yet S-05..S-07 are `[x]`; S-07 checked while EV-S07-F1 notes say F2 open (superseded by PC-D2 without a note); `tasks.md` vs `final-plan.md` §8 dependencies differ (§8 wins); README `*IT` list misses two classes and gives bash syntax only | — | banner + S-07 note (done in this revision); README fix in S-15 | — | S-15 |

## 5. Decisions

Resolved and unchanged: A1–A6, P-1..P-3, DEC-01..DEC-15, S07-D1..D11, FG-01, S00-D1..D8, B02-D1..D7, PC-D1, PC-D2.

**Open, owner-level (proposed answers; recorded in `decisions.md` only after the owner decides):**

| ID | Question | Recommendation | Blocks |
|---|---|---|---|
| D-A | How to keep V33 off non-disposable databases (AUD-01) | `spring.flyway.target=32` in the three profiles. Side effect: Spring-context PG tests and `*IT` then run V1–V32 (good; the intended chain) **[2026-10-19: approved as a single line in application.properties only (decisions.md section 14); the "three profiles" recommendation is superseded by it. The claim that Spring-context PG tests run V1-V32 is shown false in this file's section 14 (only the *IT family and the FX-01 tests read the real properties).]** | FX-01, any dev/prod start |
| D-B | Should `shipments.customValues` be renderable/snapshotted as a shipment field? (AUD-02) | No: exclude it; values reach documents only as runtime values (CV) | FX-02 |
| D-C | A non-fatal `Error` in one item (AUD-04) | try/finally: write the request audit with the results collected so far, then let the error propagate (500). Do not swallow `Error` | FX-04 |
| D-D | Retry-all and same-type siblings (AUD-06) | keep DUP; report the candidate's own id as `REJECTED`/`DOCUMENT_NO_LONGER_RETRYABLE`; spec RETRY-ALL amended | FX-06, RA-03 |
| D-E1 (PC-D3) | PC-VERIFY full suite (AUD-07) | full `mvn test` run with the README throwaway-container variables; every `TEST-*.xml` has tests>0 and skipped=0 except a declared list of Docker-free skips (none expected) | PC-VERIFY |
| D-E2 (PC-D4) | PC-VERIFY manifest equality (AUD-08) | BR-033 (C-A) and BR-015 (C-B) committed by the owner before the Spec 011 groups; manifest compared minus the declared C-7 exclusion list (path + hash each); V33 never committed in v1 | PC-VERIFY |
| D-F | Request audit format and best-effort write (AUD-17) | keep lists per outcome (counts derivable), add the type id for an unknown type, accept fail-open after items committed (items are already durable) | FX-07 |
| D-G | Strict-check/snapshot gap (AUD-18) | accept and record (narrow, read-authority only; item-level checks still apply) | — |
| D-H | Re-saving a selection that keeps a deactivated type (AUD-21) | allow keeping an already-saved inactive id; refuse adding a new one | optional FX |
| D-I | Wording of `TYPE_NOT_FOUND` with code and create-path deactivated shipment (AUD-24) | spec wording only | S-15 |
| D-J | Is RA-03 (retry-all PG) release-blocking? | yes (DEC-12 makes RETRY-ALL a v1 requirement) | G-RELEASE |
| D-K | AUTH-RUN for this plan's RUN tasks | one standing authorization for Testcontainers and README throwaway containers (`edms-it-*`, `127.0.0.1` ports), never the dev database | all RUN tasks |

## 6. Task breakdown (dependency order)

Every implementation task: (1) baseline (`git status`, manifest of touched files); (2) **Opus pre-review** of scope, contract,
approach, risks, tests; (3) Sonnet implements only that scope (tests first); (4) main session reviews the diff for unrelated
changes; (5) **Opus post-review** of diff and tests; (6) targeted tests, then the area's regression set, then
`mvn -o -DskipTests compile` and `git diff --check`; (7) evidence row; (8) owner acceptance where the task requires it.
Disagreements between Opus and Sonnet are resolved against code, spec and test evidence and recorded in the evidence row.

| # | ID | Scope (files) | Acceptance | Needs | Risk |
|---|---|---|---|---|---|
| 0 | **S07-CLOSE** | owner reviews section 12 | owner accepts EV-S07-R4 and the closure wording | — | — |
| 1 | DEC round | owner answers D-A..D-K | recorded in `decisions.md` | S07-CLOSE | — |
| 2 | FX-01 | three `application*.properties` (`spring.flyway.target=32`) | Flyway test: chain stops at 32; `BulkManualLockOrderPostgresTest` and `*IT` run V1–V32 [2026-10-19: scope governed by decisions.md section 14 (application.properties only; this row's older scope and acceptance text is superseded, e.g. BulkManualLockOrderPostgresTest stays at V33, EV-FX01-4; *IT not run); implemented, uncommitted; acceptance remains open; the 14.3 consequences remain undecided - section 15] | D-A | parked tests that rely on Spring Boot autoconfig with V33 (none known; B-04 says parked tests pin their own targets) |
| 3 | FX-02 | `DataFetcherService.getBasicFields` (+ test) | `customValues` absent from basic fields, `resolve()` output, template field list | D-B | shared engine code: run `DataFetcher*`, `DocumentDataResolver*`, `TemplateMapping*` tests |
| 4 | FX-05 | `ShipmentDefaultsService.replace` (+ PG test) | two concurrent PUTs end with one request's set [implemented 2026-10-19, uncommitted; not accepted - section 15] | — | lock choice must not invert any order (defaults touch only `document_types`) |
| 5 | B-03 (RUN) | run plan (per class: chain, command) then run foundation unit/PG/IT classes | every class tests>0, skipped=0, exit 0 | FX-01..FX-05 done or waived, D-K | — |
| 6 | F-01..F-04, G-FOUND | owner acceptance rows | per DEC-11 | B-03 | — |
| 7 | S-00 | shared test helper, target 32 + `max(version)=32` assertion | helper test passes | G-FOUND | — |
| 8 | FX-03 | executor retry `REJECTED` → `mustRollBack=true` (or limit check without proxy) + PG test | `SELECTION_INVALID`, document FAILED, no outbox row | S-00 | changes retry decision mapping: re-run S-07 classes |
| 9 | FX-04 | orchestrator try/finally (per D-C), narrow `try`, OLFE cause chain + unit tests | audit written on `Error`; committed results never reported as failed | D-C | — |
| 10 | S-01..S-04 acceptance | evidence review of existing unit evidence + FX-03/04 | owner rows (they gate C-6, B02-D5) | FX-03, FX-04 | — |
| 11 | FX-06 | retry-all per D-D + spec RETRY-ALL wording + tests | candidate's own id reported; bound not exhausted by blocked candidates (if (b)) | D-D | — |
| 12 | FX-07 | AUD-17/19/20 small fixes per D-F | unit tests | D-F | — |
| 13 | S-02b (RUN) | PG lost-ack-after-commit test; pin the reasons in the two `isIn` fault assertions | never `QUEUED`; no duplicate on resubmit | S-00, FX-04 | — |
| 14 | S-08 (RUN) | reconciliation PG test (warm cache, requeue/complete, GET current, statement count, no write) | AC10 | G-FOUND, S-00 | — |
| 15 | S-09 (RUN) | consumer automatic retry keeps snapshot; later edits do not change snapshot; selection survives defaults change; snapshot parity with ≥2 selections (AUD-22) | AC8 (automatic), AC9 | S-00 | — |
| 16 | S-10 (RUN) | statement counts N=1,5,10,50 | AC11 | S-00 | — |
| 17 | M-01 → DEC-08b → S-16 | measure; owner picks limits; apply + tests | per DEC-08 | S-10 | BR-040(b) and production `lock_timeout` stay deferred unless D-08b says otherwise |
| 18 | RA-01/02 acceptance, RA-03 (RUN) | `ShipmentBulkRetryAllPostgresTest`: eligibility matrix, 0/1/50/51, concurrent retry-alls, vs `/requeue`, vs unlink/PUTs, no counter lock probe, one outbox row each | AC14 | FX-06, S-00, S-06 | — |
| 19 | S-11 (RUN) | `*IT` with real seed roles over HTTP | AC6 | S-14 harness | — |
| 20 | S-12 (RUN) | manual-path regression set (tasks.md S-12 list) + `*IT` | each class tests>0 | S-02b, S-08, S-09, S-11, RA-03 | — |
| 21 | S-14 (RUN) | `ShipmentBulkGenerationIT` on `EdmsApiIntegrationTest`: valid, partial failure, duplicates, GET then resubmit, retry, retry-all, 400/403/404, audit row present | each scenario | S-08, RA-03, S-02b | RabbitMQ on a closed port: publisher-confirm waits may slow each item (HYPOTHESIS, `OutboxMessagePublisher.java:236-241`; check when designing) |
| 22 | S-13 (RUN) | compile; full `mvn test` with IT env (PC-D3); every v1 PG class by name (AUD-14); parked classes reported separately; `git diff --check` | all green, per-class counts | S-12, S-14, S-16 | — |
| 23 | S-15 | BR-042, `SECURITY-HANDOFF.md` (separate hunks), README `*IT` list, spec wording D-I, separate findings | owner reads | S-13 | mixed files with BR-033/BR-015 hunks |
| 24 | G-RELEASE | section 10 checklist; manifest recorded | script-checkable | S-15 | — |
| 25 | B02-D5 | compile-alone check of each group on a scratch copy; BR-033/BR-015 hunk check | each group compiles | G-RELEASE | — |
| 26 | COMMIT-GATE | owner sees exact file/hunk lists per group and approves; owner's message; no trailer, no push | owner approval | B02-D5, D-E2 | — |
| 27 | PC-VERIFY (RUN) | section 9 | section 9 | COMMIT-GATE | — |
| 28 | P-01 | parked disposition | separate decision | G-RELEASE | — |

```deps
S07-CLOSE:
DEC-ROUND: S07-CLOSE
FX-01: DEC-ROUND
FX-02: DEC-ROUND
FX-05: S07-CLOSE
B-03: FX-01, FX-02, FX-05
G-FOUND: B-03
S-00: G-FOUND
FX-03: S-00
FX-04: DEC-ROUND
S-01..S-04-ACCEPT: FX-03, FX-04
FX-06: DEC-ROUND
FX-07: DEC-ROUND
S-02b: S-00, FX-04
S-08: G-FOUND, S-00
S-09: S-00
S-10: S-00
M-01: S-10
DEC-08b: M-01
S-16: DEC-08b
RA-03: FX-06, S-00
S-14: S-08, RA-03, S-02b
S-11: S-14
S-12: S-02b, S-08, S-09, S-11, RA-03
S-13: S-12, S-14, S-16
S-15: S-13
G-RELEASE: S-15, S-01..S-04-ACCEPT, FX-07
B02-D5: G-RELEASE
COMMIT-GATE: B02-D5
PC-VERIFY: COMMIT-GATE
P-01: G-RELEASE
```

## 7. Test strategy

| Category | Mechanism (CONFIRMED from `pom.xml:245-251`, README, `EdmsApiIntegrationTest`) | Command |
|---|---|---|
| Unit | surefire, `*Test` | `mvn -o test -Dtest=<classes>` |
| PostgreSQL / concurrency | `*PostgresTest`, `@Testcontainers(disabledWithoutDocker=true)`, `postgres:16-alpine`; a Docker-less run silently skips, so every run checks Docker first and each `TEST-*.xml` | `mvn -o test -Dtest=<classes>` |
| Integration / E2E (`*IT`) | `EdmsApiIntegrationTest`: `@SpringBootTest(RANDOM_PORT)`, real JWT + Spring Security, Flyway on `EDMS_TEST_JDBC_URL`; `assumeTrue` gives tests=0 when unset | README: `edms-it-postgres` (127.0.0.1:55432, db `edms_it`) + `edms-it-redis` (56379), env vars, `mvn test "-Dtest=*IT"`, then `docker rm -f edms-it-postgres edms-it-redis` |
| Full regression | one surefire run of `*Test` + `*IT` | `mvn test` with the IT env set (PC-D3) |
| Hygiene | | `mvn -o -DskipTests compile`; `git diff --check`; `git diff --no-index --check /dev/null <untracked file>` |

Pass rule: exit 0 **and** every class in scope has `tests>0`, `skipped=0`, read from `target/surefire-reports/TEST-*.xml`, not
from the console summary. Parked classes (final-plan §5) exist only in the working tree: they are run in the G-RELEASE working-tree suite and reported separately (a parked failure is reported, not hidden), and they are outside the committed-SHA gate (absent from the worktree). The corrected, fail-closed rules are proposed in section 13 (PROPOSED, 2026-10-19). The pass rule above must also match a frozen class inventory (missing report = failure).

## 8. Database and container safety

- Only Testcontainers instances and the README's named throwaway containers (`edms-it-*`, bound to 127.0.0.1). Never
  `almanara_edms_dev`, never `docker-compose*.yml`, never `down -v`, never a migration against a non-disposable database.
- Each PG/IT run greps its log for `almanara_edms_dev` (must be 0) and records JDBC URLs (must be `localhost:<port>/test` or `edms_it`).
- Until FX-01, every non-pinned run applies V1–V33 and is labelled so (S00-D5). After FX-01 Spring-context runs apply V1–V32.
- The throwaway IT containers are removed after each run; only containers this session created are removed.

## 9. Evidence, source identity and COMMIT-GATE / PC-VERIFY

Every evidence row: task, exact command, date, HEAD, exit code (process `$?`), per-class run/failed/errors/skipped from
surefire XML, environment (PostgreSQL version, chain), and the 918-file manifest digest before and after (scratchpad `manifest.sh`:
`{ find src -type f; echo pom.xml; } | LC_ALL=C sort`, each path through `sha256sum`). A manifest change during a run invalidates the run.

**PC-VERIFY (PC-D1 as amended by proposed PC-D3/PC-D4) — steps 1-7 below are the 2026-10-18 proposal; reviewed APPROVE WITH CHANGES (EV-PCV-REV1); the corrected design is section 13 and supersedes them where they conflict:**
1. `git worktree add --detach <scratch>/pcv <SHA>`; the main tree is not touched. In the worktree, `git rev-parse HEAD` = intended SHA and `git status --porcelain` is empty, before and after.
2. Each group commit SHA: `mvn -o -DskipTests compile` exit 0.
3. Final SHA: `mvn -o -DskipTests compile`; full `mvn test` with the README IT env on fresh `edms-it-*` containers; then explicitly
   `mvn -o test -Dtest=ShipmentBulkRetryLostRacePostgresTest,ShipmentBulkRetryAtomicityPostgresTest` (S-07) and the other v1 PG classes.
4. Every class tests>0 and skipped=0 (surefire XML); exit codes 0.
5. Worktree manifest = G-RELEASE manifest minus the declared exclusion list (PC-D4), each excluded path listed with its hash; `cmp` exit 0.
6. Record SHA, commands, exit codes, counts, manifests. Any failure or mismatch blocks release until resolved and PC-VERIFY passes on a new SHA.
7. `git worktree remove <scratch>/pcv` (a worktree this session created; no other Git mutation).

## 10. Release criteria (G-RELEASE checklist)

- [ ] Every AC1–AC14 row of section 2 has a passing test at the stated level, dated after the last source change.
- [ ] AUD-01..AUD-06 fixed or explicitly waived by the owner; AUD-07/08 resolved by PC-D3/PC-D4.
- [ ] B-03, F-01..F-04, G-FOUND, S-00, S-01..S-04, RA-01..RA-03, S-02b, S-08..S-16 accepted.
- [ ] Full `mvn test` (with IT env) green; every v1 PG class and every `*IT` class tests>0, skipped=0.
- [ ] `git diff --check` clean; manifest recorded.
- [ ] `spec.md`, this plan, `decisions.md`, `evidence.md` agree with the verified state; no open decision marked release-blocking.
- [ ] BR-033/BR-015 hunks, `EDMS-BUG-AUDIT.md`, specs 004/006/009/010 files untouched and unstaged.
- [ ] BR-040(b) and production `lock_timeout` still deferred (unless separately approved).
- [ ] COMMIT-GATE approved by the owner with exact file lists; PC-VERIFY passed on the final SHA.

## 11. Protected files (never edited or staged by this work)

`pom.xml` (BR-033); BR-033/BR-015 hunks of `BUG-REGISTRY.md` and `SECURITY-HANDOFF.md` (S-15 adds BR-042 as separate hunks only);
`EDMS-BUG-AUDIT.md`; `specs/004-*`, `specs/006-*`, `specs/009-*`, `specs/010-*/commit-plan/`, `specs/010-*/session-handoff.md`;
`.claude/`; V29–V33 (no edit once applied anywhere; V33 parked); `archive/`.

## 12. S-07 closure and F2 resolution (for owner review)

- **What passed (fresh, this session, EV-S07-R4):** the S-07 unit set (127) and PostgreSQL set (6) on uncommitted working-tree source,
  manifest `ad9e908e…a645` unchanged before and after, equal to EV-S07-F2.
- **F2 as originally defined (test re-run at a commit, with that commit's SHA) is NOT met** and is not claimed. PC-D2 replaced it,
  for S-07 only, with working-tree source identity; this session's run reproduces that revised contract.
- **Commit identity** is deferred to PC-VERIFY, which is release-blocking (PC-D1). As written, PC-VERIFY cannot pass (AUD-07,
  AUD-08); PC-D3 and PC-D4 (section 5, D-E1/D-E2) are the proposed amendments.
- **Not covered by S-07** (unchanged limits): HTTP layer and method security, the consumer, retry-all, `40P01`/`55P03` on PostgreSQL,
  the V32-pinned chain. AUD-03 (retry-path row-limit reason) is a new defect in S-07's area that S-07's tests could not detect
  (they mock `DataFetcherService`); it does not reopen S-07's accepted criteria and is assigned to FX-03.
- **Owner decision requested:** accept EV-S07-R4 as the S-07/F2 closure under PC-D2, with commit identity owed by PC-VERIFY; and answer D-E1/D-E2.

## 13. PC-VERIFY corrected design (PROPOSED 2026-10-19; not accepted; supersedes section 9 steps 1-7 where they conflict)

Basis: review APPROVE WITH CHANGES (EV-PCV-REV1) and the owner's design directions (decisions section 11, PC-D3..PC-D9, all PROPOSED).
It changes no business contract and authorizes no commit, push, staging, worktree operation or run. Labels as in section 0.

### 13.1 Identity: Git blob IDs
- Manifest `M(x)` = sorted lines `<blob-id> <path>` for every file under `src/` plus `pom.xml`.
- Committed side: `git ls-tree -r <SHA> -- src pom.xml`. Working-tree or scratch side: `git hash-object --path=<path> <file>` per file (same clean filter, so `core.autocrlf=true` cannot cause a difference; no `.gitattributes` is added).
- Required build inputs are never excluded to force equality. The current `pom.xml` diff is three dependency-version pins (Boot 4.1.1, lombok 1.18.48, new `tomcat.version`), BR-033 (C-A). They must be committed (by the owner, C-A) before the Spec 011 groups, otherwise `M(SHA)` differs on `pom.xml` and the gate fails by design. C-B (BR-015) is a prerequisite only if `git diff -- src` shows BR-015 hunks outside Spec 011 files (check at G-RELEASE; HYPOTHESIS that it has none).
- Pass: `M(SHA)` equals `M(working tree at G-RELEASE)` minus the exclusion set `X`; every path in `X` is absent from `M(SHA)` and present in the working tree with its recorded blob ID; no path in `M(SHA)` is missing from the working tree (both directions). The pre-commit dry run applies the same rule to the scratch copy.

### 13.2 Exclusion set X (C-7, parked)
- Frozen at G-RELEASE, before COMMIT-GATE: exact paths and blob IDs, equal to the C-7 set of B02-D4 / `final-plan.md` section 5 (V33, `BulkGenerationLedger`, `BulkAcceptanceService`, `BulkItemProtocol`, their tests, `GateProtocolScratchPostgresTest`). The owner reviews it. CONFIRMED 2026-10-19: no C-7 file is tracked at HEAD.
- A shared file containing a C-7 hunk cannot be excluded whole: the freeze step asserts there is none (otherwise stop and ask).
- Any addition or removal after the freeze without owner approval blocks release.
- Parked-check scope. **In v1 scope:** the v1 classes (13.3) pass without C-7 present, on the V1-V32 chain. **Outside v1 scope:** the parked classes and the V33 chain; they run only in the G-RELEASE working-tree suite and are reported separately. A parked failure alone does not block v1. A parked failure that is really a v1 class failure, or any unapproved change to X, does.

### 13.3 Frozen class inventory and report matching
- Per gate phase (dry run, each group SHA, final SHA) a script lists every concrete `*Test` / `*IT` class under `src/test/java` of the tree under test (abstract and nested classes excluded; the report behaviour of abstract `EdmsApiIntegrationTest` is settled by the first dry run and written into the list), stores the list with blob IDs, and freezes it before the run.
- Pass: exactly one `TEST-<fqcn>.xml` per listed class and no unlisted report; each has `tests>0`, `failures=0`, `errors=0`, `skipped=0` except the rows of 13.4. A missing report, `tests=0` or an unlisted skip fails the phase. Exit code 0 is necessary, not sufficient.
- The v1 PostgreSQL classes (S-05, S-06, S-07, `BulkManualLockOrderPostgresTest`, the foundation PG classes, and RA-03 `ShipmentBulkRetryAllPostgresTest` once it exists) are required by name in the final-SHA inventory.

### 13.4 Expected skips (the only ones allowed)
| Class | Condition (CONFIRMED from source) | Treatment |
|---|---|---|
| `LibreOfficeExternalImageContainerTest` | skips unless `docker image inspect $EDMS_LO_TEST_IMAGE` (default `almanara-edms-master-data-app:latest`) succeeds | **Required, no skip.** `EDMS_LO_TEST_IMAGE` is set explicitly to an image ID; the evidence row records the ID (local image today `d53beb192643`, built from an unrecorded tree), creation time, `soffice --version`, and the blob ID of the `Dockerfile` it was built from. If the Dockerfile's LibreOffice layers differ from the recorded build, or provenance cannot be shown, the image is rebuilt under a separate owner authorization (local, non-destructive). Design review to check: the test uses the image only for `soffice`, not for the Java under test (HYPOTHESIS) |
| `BulkGenerationReconciliationTest` (T034 pair) | `noReconciliationComponentIsCachedOrCacheEvicting` skips while no `*Reconciliation*` component exists; `aReconciliationReadServiceExistsInTheEngineServicePackage` fails until then | Dependency is S-08 / AC10. `ShipmentBulkReconciliationService` exists, so **zero skips expected**; a skip means the detector found nothing and fails the gate. Whether the pair passes today is unknown and is S-08 work, not a waiver |
| `*IT` | `assumeTrue(EDMS_TEST_JDBC_URL)` reports `tests=0` | not allowed: the IT environment (13.5) is set inside the single full `mvn test` |

### 13.5 Infrastructure (127.0.0.1 only; never `almanara_edms_dev`; never `docker-compose*.yml`)
- Precheck: no container named `edms-it-*` exists and ports 55432/56379 are free; otherwise stop and ask (containers this session did not create are never removed).
- Start `edms-it-postgres` and `edms-it-redis` per the README; record container IDs, creation times and image IDs (observed locally: `postgres:16-alpine` `721873c34ceb`, `redis:7-alpine` `858f009f9709`); wait for readiness before Maven starts.
- One `mvn -o test` (offline; the BR-033 artifacts must already be in `~/.m2`) with the README variables set, covering `*Test` and `*IT`. The variables reach non-IT Spring tests too; the dry run (13.6) is the first evidence of that interaction.
- After the run: record `max(version)` of `edms.flyway_schema_history` in `edms_it` (must be 32 once FX-01 holds; before FX-01 the chain is V1-V33 and the run is labelled so), grep the log for `almanara_edms_dev` (0), remove only containers this run created.

### 13.6 Pre-commit dry run (PC-DRY, before COMMIT-GATE)
- Input: the planned commit content for C-A and the Spec 011 groups, without X, assembled as a **plain file copy in the scratchpad directory** (not a Git worktree): files tracked at HEAD, overlaid by the working-tree versions of the planned paths. The main tree is only read.
- Checks: the 13.1 identity rule, `mvn -o -DskipTests test-compile`, then the full suite per 13.3-13.5.
- Purpose: first exercise of the C-7-free bean graph and the V1-V32 chain, so PC-VERIFY is not the first time. A failure is fixed in the working tree as a new task and the dry run is repeated; no commit exists yet.

### 13.7 PC-VERIFY at the final SHA
1. State the exact worktree path and effect and obtain approval for that operation (D-K does not cover it). The worktree is detached at the intended SHA, outside the repository; `git status --porcelain` is empty before and after; the main tree is untouched. Removal is a second stated operation.
2. Every group SHA in order: `mvn -o -DskipTests test-compile` (tests included), exit 0. The same applies to B02-D5(a).
3. Final SHA: frozen inventory, the single full `mvn -o test` with the IT environment (13.5), then the named v1 PG classes explicitly (13.3).
4. Identity rule 13.1 against the G-RELEASE manifest and the frozen X. Record SHA, commands, exit codes, per-class counts, container and image identity, manifests.
5. Any failure or mismatch blocks release.

### 13.8 Failure recovery
Block release, diagnose, correct in a new controlled change group (own task, Opus pre- and post-review, owner-approved commit), then rerun the complete applicable gate on the new target SHA: group `test-compile` for new SHAs, the dry run if the change touches content not yet run, the final-SHA suite, a re-recorded G-RELEASE manifest and a re-frozen, re-approved X if it changed. A pass is never carried over from another SHA; existing history is never rewritten.

### 13.9 Open points for the design review
Abstract `EdmsApiIntegrationTest` report behaviour; whether the LibreOffice test needs only `soffice` from the image; whether `ShipmentBulkReconciliationService` satisfies the T034 pair today; whether BR-015 has `src/` hunks; whether the IT environment changes non-IT tests; `-o` readiness of `~/.m2` and the Docker images.

### 13.10 Addendum after the design review (2026-10-19; PROPOSED; review result: APPROVE WITH CHANGES, EV-PCV-REV2)
Amendments that need no owner choice (they make 13.1-13.8 stricter; they replace the conflicting text above):
1. **Stale reports:** every phase starts from an empty `target/` (fresh scratch copy or `mvn clean` in the scratch copy or worktree only, never the main tree). Each report must be newer than the recorded run start. The inventory check runs on the full-run reports before any explicit PG rerun; the rerun writes to its own reports directory or the full-run reports are snapshotted first.
2. **PC-DRY in the graph:** new node `PC-DRY (RUN): G-RELEASE, AUTH-RUN`; `COMMIT-GATE` additionally depends on `PC-DRY`. A fix found by PC-DRY is a source change: it reopens G-RELEASE (rows must postdate the last source change).
3. **Blob-ID mechanics:** run `git -C <repo> hash-object --path=<repo-relative path> <file>` from inside the main repository, never with `-w`; precheck `git ls-files --eol -- src pom.xml` and list every `i/crlf` or `i/mixed` path (HYPOTHESIS: such paths may give false mismatches, which fail closed). Enumerate the working tree with `find`, not `git ls-files`, so untracked and ignored files are included.
4. **One manifest format:** G-RELEASE records the blob-ID manifest; every run's before/after manifest must equal it (the section 9 SHA-256 manifest remains for the uncommitted S-07 evidence only).
5. **Flyway check per phase:** PC-DRY and PC-VERIFY require `max(version)=32` unconditionally (33 means C-7 leaked); the G-RELEASE working-tree run is labelled V1-V33 until FX-01 and then expects 32.
6. **Inventory:** name every v1 PG class by fully qualified name at freeze time (the foundation PG classes of tasks.md F-01..F-04 plus S-05/S-06/S-07, `BulkManualLockOrderPostgresTest`, RA-03). Abstract `EdmsApiIntegrationTest` (CONFIRMED abstract) is listed as "no report expected"; the first run must confirm it, not define it.
7. **Infrastructure precheck/record:** also assert port 55672 is closed; list the exact variables (`EDMS_TEST_JDBC_URL=jdbc:postgresql://localhost:55432/edms_it`, `EDMS_TEST_JDBC_USER/PASSWORD`, `REDIS_HOST/PORT=56379`, `RABBITMQ_HOST/PORT`) and record that `DB_*`/`SPRING_*` are unset (`EdmsApiIntegrationTest` uses profile `dev` with `flyway.clean-disabled=false`, so these values are the only guard against the dev database and dev Redis); remove containers by recorded ID; record Testcontainers image IDs (postgres, ryuk), since `-o` does not stop Docker pulls.
8. **B02-D5(a) amendment (proposed, for owner acceptance):** compile-alone becomes `test-compile` (13.7 step 2).
9. **Dry-run assembly:** HEAD content read with `git archive`/`git show` (read-only), overlaid by the planned paths, planned deletions applied; the build script and inventory script are recorded by hash.
10. **Worktree operation statement** also says: `git worktree add` writes metadata under `.git/worktrees/`; `--force` and `git worktree prune` are not pre-authorized.
11. **Test environment note:** `LibreOfficeExternalImageContainerTest` runs `docker run` with a bind mount and `--add-host host.docker.internal:host-gateway` and binds an `HttpServer` to `0.0.0.0` (ephemeral port); a firewall block fails the test, it does not skip it. This is not a use of `docker-compose*.yml`; `ComposeFlywayOverridesTest` only reads those files (see owner decision O2).

Answers to 13.9 (CONFIRMED by the reviewer reading source, nothing run): the LibreOffice image is used only to run `soffice` through `sh` (the code under test runs in the host JVM), so image ID plus `soffice --version` identify what matters; the scanner of the T034 pair finds `ShipmentBulkReconciliationService` and `ShipmentBulkReconciliationController`, so the pair should not skip (whether all its ~25 tests pass is unknown until run); the IT variables are read only by `EdmsApiIntegrationTest` (HYPOTHESIS: no effect on non-IT tests). Still open: surefire behaviour for abstract classes, BR-015 `src/` hunks, `~/.m2` and Docker image readiness for `-o`.

**Owner decisions still open (not decided here):** O1 parked-class failures at G-RELEASE: run parked classes in a separate named invocation (then the main run must be green) or require the single run to be fully green including parked classes. O2 extend the manifest to `docker-compose.yml`, `docker-compose.dev.yml`, `docker-compose.prod.yml` (read by `src/test/.../ComposeFlywayOverridesTest.java:40`; PC-D2's "whole build input set" is therefore incomplete) or use whole-tree identity. O3 LibreOffice provenance: image ID + `soffice --version`, or a Dockerfile-matched rebuild. O4 accept the B02-D5(a) test-compile amendment. O5 C-A timing relative to G-RELEASE/PC-DRY and how B02-D5(b) "repeat at commit time" applies once C-A is committed. O6 acceptability of the `0.0.0.0` listener in the LibreOffice test.

### 13.11 Owner decisions on O1-O6 (2026-10-19, working conversation; design direction, not an authorization)
These replace the matching open points of 13.10. PC-VERIFY itself is **NOT PASSED**; the design still needs its final re-review/acceptance as a whole. No commit, staging, push, worktree operation or run is authorized by this section. The other open decisions D-A..D-K (except as stated) stay unresolved.

- **O1 (decided):** parked classes run in a **separate named invocation** (their names listed in the frozen X inventory); the main required suite must be green on its own. No silent waiver, no deletion. Parked results are reported separately; an unapproved change to X still blocks release.
- **O2 (decided):** the manifest adds `docker-compose.yml`, `docker-compose.dev.yml`, `docker-compose.prod.yml` (read by `ComposeFlywayOverridesTest.java:40`). The list is not assumed complete: a read-only grep of `src/test/java` for file reads found only `src/...` paths (migrations, `application.properties`; already under `src/`) and the compose files. `Dockerfile.dev` and `Dockerfile.prod` are not read by any test (CONFIRMED by grep) and enter the record as provenance (O3), not as manifest inputs. The grep was a pattern search (HYPOTHESIS that no read goes through a computed path); the frozen-inventory step repeats it on the tree under test and any new root-file read must be added before the freeze.
- **O3 (decided):** record the exact LibreOffice image ID and `soffice --version` run inside that image, plus Dockerfile/build-context provenance where it can be shown (image labels or history, Dockerfile blob ID, build time). No rebuild is claimed unless one is performed; a rebuild needs its own authorization. If provenance cannot be shown, the evidence row says so.
- **O4 (decided):** B02-D5(a) uses `mvn -o -DskipTests test-compile`, not `compile` (13.7 step 2).
- **O5 (decided):** no commit is authorized. The scratch-copy dry run (PC-DRY, 13.6) runs on the exact proposed inputs. The owner then reviews the exact changed-file list and contents and explicitly approves a commit; after that commit the required gate is rerun against the actual commit SHA (PC-VERIFY 13.7). **B02-D5(b) defined accordingly:** the BR-033/BR-015 hunk check (`BUG-REGISTRY.md`, `SECURITY-HANDOFF.md`, `pom.xml`) is made (i) on the working tree before the owner's review of the changed-file list, and (ii) again immediately before each commit the owner approves; it asserts the protected hunks are still unstaged and unchanged or, for C-A, that exactly the approved `pom.xml` hunks are staged. Pre-commit evidence (dry run, G-RELEASE) never proves commit identity; only PC-VERIFY on the SHA does.
- **O6 (not approved):** `LibreOfficeExternalImageContainerTest.java:62` binds `HttpServer` to the wildcard address on an ephemeral port, and the container reaches it through `--add-host host.docker.internal:host-gateway` (`:111`, `:127`). A loopback bind would not be reachable from the container through the host gateway, so the wildcard bind is not an accident but is unproven safe. Required before approval: (i) during a run, capture the listener's local address, port and lifetime (the server runs only for the test duration; it serves one fixed generated PNG and records request paths) and the active firewall profile/inbound rules for the test JVM; (ii) show whether the port is reachable from a non-local host, or document that it is not; (iii) prefer a bind to loopback or to the specific Docker bridge gateway address, which is a test-code change and needs its own task, pre/post review and owner authorization. Until then the class stays a required, non-skipped test and the exposure stays an open risk in the evidence row.

Frozen-inventory consequences: `LibreOfficeExternalImageContainerTest` is required (no skip); the T034 pair is required with zero skips; parked classes are inventoried separately (O1).

## 14. AUD-01 / D-A: design review result and corrected proposal (2026-10-19; PROPOSED; not implemented)

Review (read-only Opus, EV-AUD01-REV1): **D-A as written = APPROVE WITH CHANGES.** No code changed; FX-01 is NOT started. Labels: CONFIRMED = read in file by the reviewer; HYPOTHESIS = needs a test.

- **V33 (CONFIRMED):** strictly additive: three `bulk_generation_*` tables, three functions, eight triggers (update guards, no-delete, no-truncate, append-only events), no ALTER of existing objects, no backfill, no grants, no FK to business tables. Harmless operationally, permanent once applied (immutable checksum; retiring it needs a successor migration that drops the triggers first). Not an `@Entity`, so Hibernate validate is unaffected. "High" fits its permanence, not harm.
- **Correction to AUD-01 wording:** V33 is applied only by builds that contain the file: the working tree, the dev `./src` mount (`docker-compose.dev.yml:83`) or a local image (`COPY src src`). A build from a v1 commit without V33 would not apply it.
- **Correction to D-A / FX-01 (execution-plan §5, §6, §8):** the claim that "Spring-context PG tests and `*IT` then run V1-V32" is **false** except for the `*IT` family. About 30 PG classes build their own context with inline `spring.flyway.*` and never read `application*.properties`; only `FlywayValidationPolicyConfigTest` and `UploadLimitTest` load the real files, and the only `@SpringBootTest` is `EdmsApiIntegrationTest` (profile `dev`) and its 8 `*IT` subclasses. So FX-01's acceptance "`BulkManualLockOrderPostgresTest` runs V1-V32" cannot be met by the property; that class keeps its own retarget (S00-D4, `final-plan.md` 12.5). `FlywayMigrationOrderPostgresTest` builds its own Flyway without target and keeps asserting V33.
- **Mechanism (HYPOTHESIS for Flyway 12.4.0 until tested):** with `spring.flyway.target=32`, V33 pending is above target and not applied, validate passes; on a database that already has V33 the target does not undo it and does not fail (state SUCCESS, no-op); `failOnMissingTarget` is satisfied by V32. Alternatives rejected: ignore patterns (validation only), moving the file (forbidden by DEC-10), Maven resource exclusion (breaks parked tests and touches the BR-033 `pom.xml`), doing nothing (protects only commit-built images).
- **Maintenance trap:** target 32 silently blocks any V34+, and no safety net exists (`ddl-auto=none` in prod and compose), so a missing column would appear only as a runtime SQL error.
- **Proposed smallest change (needs the owner decisions below):** one line `spring.flyway.target=32` in `application.properties` (inherited by dev and prod; the reviewer found no target in the dev/prod files) with a comment naming DEC-10, P-01 and the removal procedure; no change to compose, migrations, dev/prod properties (unless the owner prefers three files).
- **Tests proposed:** (1) Docker-free config test in the `FlywayValidationPolicyConfigTest` pattern for default, dev and prod: `FlywayProperties.getTarget()` equals `32` and the migrations above 32 on `classpath:db/migration` are exactly {33}, so a V34 fails the build until the target is revisited; (2) extend `ComposeFlywayOverridesTest` so `SPRING_FLYWAY_TARGET` is a forbidden key (environment variables outrank the properties files); (3) `@Testcontainers(disabledWithoutDocker = true)` test loading the real properties: (a) empty database ends at 32 with no `bulk_generation_*` tables; (b) a database first migrated to 33 by plain Flyway still starts with target 32 and stays at 33 (records the hypotheses as evidence).
- **Conflicts to resolve in writing:** D-A supersedes S00-D3's "no deployment-level Flyway target" wording and the DB-01 compose-override plan for dev (`final-plan.md:186-189, 195`). `plan.md:69` says 6 triggers; V33 has 8.
- **`*IT` database:** `max(version)=32` holds only on a freshly created `edms_it` (a database already at V33 stays at 33). Whether any dev, prod or `edms_it` database already has V33 is UNKNOWN (`evidence.md:14, 44`); V1-V33 is evidenced only on Testcontainers databases.

**Owner decisions required before FX-01:** (1) approve D-A as reworded: pin the chain to V32 with `spring.flyway.target=32` in `application.properties` only (or in all three files), superseding S00-D3 wording and DB-01 for dev: yes/no, one file or three. (2) Guard policy: must every new migration (V34+) fail the build until the target is consciously revisited? (3) A non-disposable database found at V33: accept permanently, or plan a successor migration after P-01 (outside FX-01, needed before release). (4) `edms_it` is created fresh before the `max(version)=32` check.

### 14.1 Owner decisions on AUD-01 / D-A (2026-10-19, working conversation)
- **D-A (decided):** approve the minimal change in `application.properties` only (`spring.flyway.target=32` plus a comment naming DEC-10, P-01 and the removal procedure). The property is **not** added to the dev/prod files by default. FX-01 tests must show that all three profiles behave as intended and that no profile or environment override bypasses the guard. If the tests show the single property is insufficient, stop and report the exact discrepancy before broadening. D-A supersedes the S00-D3 wording ("no deployment-level Flyway target") and the DB-01 compose-override plan for dev (`final-plan.md:186-189, 195`) for the deployed chain only.
- **Guard policy (decided):** any migration above V32, including a future V34+, must fail the build or the applicable mandatory gate until the target and the migration plan are consciously reviewed and updated. The guard must not accidentally permit an unreviewed migration. V33 behaviour and DEC-10 stay explicit (V33 stays in place, unmoved and unapplied by the deployed chain).
- **Disposable databases (decided):** a fresh database per applicable run; its identity and the absence of any Flyway history are verified before migration; afterwards `max(version)` is exactly 32 and V33 was not applied. A separate test uses a disposable database already at V33 and shows `target=32` neither undoes nor downgrades it. Never `almanara_edms_dev` or any non-disposable database.
- **Non-disposable databases at V33:** the successor-migration decision may wait until release; it is **unresolved and release-blocking if any target environment is found already at V33**.
- The other D-B..D-K decisions stay unresolved. PC-VERIFY is NOT PASSED.

### 14.2 FX-01 test-first plan (final; submitted to the Opus pre-review)
Files (nothing else):
1. `src/main/resources/application.properties`: one line `spring.flyway.target=32` in the Flyway block, with the comment.
2. New `src/test/java/com/almanara/edms/migration/FlywayTargetGuardTest.java` (Docker-free, `FlywayValidationPolicyConfigTest` pattern: `ApplicationContextRunner` + `ConfigDataApplicationContextInitializer` + `FlywayProperties`):
   - for default, `dev` and `prod` profiles: `FlywayProperties.getTarget()` is `32`; `spring.flyway.locations` is exactly `classpath:db/migration`; the Flyway `enabled` flag is true;
   - `application-dev.properties` and `application-prod.properties` contain no `spring.flyway.target` line (so the single source stays single);
   - migration inventory: the versions of `classpath*:db/migration/V*__*.sql` greater than 32 are exactly `{33}`; the failure message names DEC-10, P-01 and the procedure; V33 file still exists (DEC-10: not moved);
   - the guard fails closed: a unit-level check of the version parser (a synthetic list containing 34 is rejected).
3. `src/test/java/com/almanara/edms/migration/ComposeFlywayOverridesTest.java`: add `SPRING_FLYWAY_TARGET` to the forbidden keys (per file: compose `app.environment`); also assert, for each compose file, that the `app` service defines no `command`, `entrypoint` or `env_file` that could carry `spring.flyway.*`, and that `SPRING_FLYWAY_LOCATIONS` (set today in the base and dev files) equals `classpath:db/migration`; add a Dockerfile check (`Dockerfile.dev`, `Dockerfile.prod`: no `SPRING_FLYWAY`, no `flyway.target`, no `-D`/`--spring.flyway` argument). Fix the header comment that cites ignore patterns "application.properties configures" (none exist) only if it stays within this file.
4. New `src/test/java/com/almanara/edms/migration/FlywayTargetPostgresTest.java` (`@Testcontainers(disabledWithoutDocker = true)`, `postgres:16-alpine`, JDBC host must be `localhost`): in one container, each case creates its own database by `CREATE DATABASE` with a unique name.
   - (a) fresh: assert `current_database()` equals the created name and differs from `almanara_edms_dev`; assert no `edms.flyway_schema_history` exists; start a context with the real properties (`ConfigDataApplicationContextInitializer` + `DataSourceAutoConfiguration` + `FlywayAutoConfiguration`, datasource properties overridden to the new database); assert `max(version::int)=32` over successful history rows, version `33` absent, no `bulk_generation_*` table in schema `edms`, 32 successful rows.
   - (b) already at V33: in another new database run plain Flyway without target to 33 (assert 33), record the history row count and checksums, then start the same real-properties context; assert startup succeeds, `max(version)` still 33, history rows unchanged, `bulk_generation_*` tables still present (no undo, no downgrade).
5. No change to compose files, migrations, `pom.xml`, dev/prod properties, `BulkManualLockOrderPostgresTest`, or any other test.

`BulkManualLockOrderPostgresTest` (verification only): it builds its context with inline properties and `AnnotationConfigApplicationContext` (`:176-187`) and never reads `application.properties`, so FX-01 does not change its chain. Evidence is its own run (the log still says "now at version v33") and the source read; its retarget stays a separate item (S00-D4, `final-plan.md` 12.5) needing its own authorization.

Verification (relevant tests only): the three new or changed classes, `FlywayValidationPolicyConfigTest`, `FlywayMigrationOrderPostgresTest` (still V1-V33, unaffected), `BulkManualLockOrderPostgresTest` (chain check), then `mvn -o -DskipTests test-compile` and `git diff --check`. The `*IT` family needs the README throwaway containers and a fresh `edms_it`; it is not run in FX-01 (B-03 does it) and no existing `*IT` run is claimed.

### 14.3 FX-01 pre-review result and revised plan (2026-10-19; EV-FX01-PRE)
Opus pre-review of 14.2: **REJECT as written** (nothing run). It found: (B1) the plan assumed V33 exists, but V33 is in X and absent from the committed v1 tree, so "versions above 32 == {33}", "V33 exists" and case (b) fail in PC-DRY/PC-VERIFY; (B2) `docker-compose.prod.yml:23-24` has `env_file: .env.prod`, so "no env_file" fails today; plus majors: the Dockerfile rule `-D` fails on `Dockerfile.dev:43-44`; reading Dockerfiles makes them build inputs (O2); the PG test needs loopback binding (FX-05 precedent `ShipmentDefaultsConcurrencyPostgresTest.java:67-71`) and a fail-safe identity check because `application-dev.properties:8` resolves `${DB_HOST}/${DB_NAME}` from the environment; the compose denylist is bypassable by relaxed env names; the version scan is weaker than Flyway's; "32 successful rows" is wrong (the schema-creation row has a NULL version); all three profiles must be exercised at runtime. The corrected plan below applies those corrections verbatim; it is **not separately re-reviewed**: conformance is checked by the Opus post-review.

**Revised FX-01 (files: `application.properties`, `FlywayTargetGuardTest`, `ComposeFlywayOverridesTest`, `FlywayTargetPostgresTest`, `FlywayTargetAlreadyAtV33ParkedPostgresTest`; nothing else):**
- `application.properties`: `spring.flyway.target=32` plus comment (DEC-10, P-01, removal procedure, V34 trap).
- `FlywayTargetGuardTest` (Docker-free, v1 tree): per profile default/dev/prod target `"32"`, locations exactly `classpath:db/migration`, enabled true; exactly one normalised target key (lower-case, `-`/`_` stripped) in `application.properties` and none in dev/prod, dev/prod Flyway key set equals today's; resources contain only the three `application*.properties` (no yml/yaml/`config/`), no `spring.config.*` key; no `SPRING_FLYWAY_*`/`FLYWAY_*` in the test process env or system properties; migrations above 32 are a **subset of {33}** (classpath set equals `src/main/resources/db/migration` set; fail closed on names not matching `^V\d+(?:[._]\d+)*__.+\.sql$`, on `R__`, subdirectories, `.java`/`.class`; compare with `MigrationVersion`; message names each offending file, the property, DEC-10, P-01, the procedure); parser unit tests (accepts {} and {33}; rejects {34}, {33,34}, `V32.1`, `V32_1`, `R__x.sql`, `v34__x.sql`, `sub/V34__x.sql`, `V34__x.java`).
- `ComposeFlywayOverridesTest` (keep existing assertions): normalise env keys (upper-case, `.`/`-` to `_`); allow `SPRING_FLYWAY_*` only as {ENABLED=true, LOCATIONS=classpath:db/migration, BASELINE_ON_MIGRATE=false}; reject `FLYWAY_*`, `SPRING_APPLICATION_JSON`, `SPRING_CONFIG_*`, `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS`, `_JAVA_OPTIONS`; `app` has no `command`/`entrypoint`; `env_file` only exactly `[".env.prod"]` and only in the prod file; Dockerfiles (`Dockerfile.dev`, `Dockerfile.prod`) contain none of `spring.flyway`, `spring_flyway`, `SPRING_FLYWAY`, `flyway.`, `FLYWAY_`, `spring.config.`, `SPRING_APPLICATION_JSON`, `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS`, `spring-boot.run.arguments`, and no flyway text in `jvmArguments`.
- `FlywayTargetPostgresTest` (v1 class, `@Testcontainers(disabledWithoutDocker = true)`, `postgres:16-alpine`, container port bound to `127.0.0.1`, JDBC host `localhost`/`127.0.0.1`): `freshDatabaseStopsAt32` parameterised over default/dev/prod, one new database each (`fx01_` + UUID without dashes, validated `^[a-z0-9_]+$`, `CREATE DATABASE` with autocommit on the admin database); assert no `DB_*`/`SPRING_DATASOURCE_*` env vars; override url, username and password; a test `FlywayMigrationStrategy` asserts `current_database()` equals the created name and is not `almanara_edms_dev` before `migrate()`; before: `to_regclass('edms.flyway_schema_history')` is null; after: `max(version)=32` among `success AND version IS NOT NULL` rows, versions 1..32 each once, no 33, no `bulk_generation_%` relation in `edms`, the `Flyway` bean target is 32.
- `FlywayTargetAlreadyAtV33ParkedPostgresTest` (**parked**, run in the O1 invocation; present only in the working tree): `databaseAlreadyAt33IsNotDowngraded` (plain Flyway to 33, snapshot history version/checksum/installed_rank, start the real-properties context, no failure, snapshot unchanged, max 33, three `bulk_generation_*` tables still present) and `v33FilePresentAtRecordedPath` (DEC-10). Same safety rules as above.
- `BulkManualLockOrderPostgresTest`: unchanged, verification only (source read `:175-187` plus its own run log; observed chain recorded as V33 in the working tree, V32 in the v1 tree).

**Consequences needing the owner (not decided here):** (1) adding `FlywayTargetAlreadyAtV33ParkedPostgresTest` to the C-7 exclusion set X (PC-D5); (2) the O2 manifest gains `Dockerfile.dev` and `Dockerfile.prod` because a test now reads them; (3) `.env.prod` content and deploy-time `docker run -e` stay an untestable residual risk (key-only deploy check proposed); (4) the guard runs in `mvn test` gates, not in image builds (`Dockerfile.prod:14` uses `-DskipTests`), accepted by the owner's "build or applicable mandatory gate" wording. The implementation below is uncommitted working-tree work; these items must be settled before G-RELEASE. `execution-plan.md:223` ("after FX-01 Spring-context runs apply V1-V32") is stale: only `*IT` and the new tests read the real properties (§14).

## 15. FX-01 and FX-05 closure status (2026-10-19; appended; documentation only)

Task closure is separate from release readiness. Neither task is closed. This section changes no code, test, migration or property. FX-01 ran ahead of DEC-ROUND under the owner's explicit authorization; the deps block is not changed. Section 14's heading ("not implemented") and "FX-01 is NOT started" are historical.

| | FX-01 (AUD-01, D-A) | FX-05 (AUD-05) |
|---|---|---|
| Decision | D-A approved, minimal scope; task authorized (decisions.md section 14) | Authorized (decisions.md, section titled "S07-CLOSE acceptance and FX-05 authorization") |
| Implemented | `application.properties` (5 lines); `FlywayTargetGuardTest`, `FlywayTargetPostgresTest`, `FlywayTargetAlreadyAtV33ParkedPostgresTest`; `ComposeFlywayOverridesTest` changes | `DocumentTypeRepository.lockShipmentDefaults`; `ShipmentDefaultsService.replace`; tests in `ShipmentDefaultsServiceTest`, `ShipmentDefaultsConcurrencyPostgresTest` |
| Reviews | Pre-review REJECT as written (EV-FX01-PRE); post-review APPROVE WITH CHANGES (EV-FX01-POST) | Pre-review APPROVE WITH CHANGES; post-review APPROVE (EV-FX05-REV1/2) |
| Test evidence | EV-FX01-7 records one `mvn` command covering six classes, with a recorded total of 58. The saved per-class surefire reports show 25, 20, 3, 3, 2 and 5 (0 failures, errors, skipped) but cannot by themselves prove a single invocation. The 58 includes two unchanged regression classes (`FlywayValidationPolicyConfigTest` 3, `FlywayMigrationOrderPostgresTest` 5); the four FX-01 classes account for 50. | EV-FX05-R1 records 35 tests over 5 classes, attributing 3 classes to surefire XML and 2 (`DocumentTypeDefaultTemplateLoadingPostgresTest` 1, `DocumentTypeShipmentDefaultMigrationPostgresTest` 4) to the first run's console. Currently saved reports (read-only check 2026-10-19) show 19, 9, 2, 1 and 4 (0 failures, errors, skipped); the last two are timestamped later (about 11:31) than the first three (about 11:26) and no evidence row records the command that produced them. No single invocation of all five is recorded. Chain V1-V33. |
| Remaining acceptance | (1) **A fresh Opus review of the FX-01 changes made after EV-FX01-POST is required; none is recorded.** (2) Decision on 14.3 consequences 1-4 (consequence 2 conflicts with decided O2). (3) Owner acceptance row. | (1) Explicit owner disposition of the unbounded lock wait (accept as-is, or a separately authorized bounded-wait task). (2) Disposition of the three unapplied NITs. (3) Owner acceptance row. |
| Unresolved risk | V33 status of non-disposable databases: UNKNOWN; release-blocking if any target environment is found at V33 (14.1), and release safety cannot be shown until determined. Target 32 skips V34+ (the guard test is the only protection). `.env.prod` and deploy-time overrides untestable. `*IT` family and the V33-free tree unexercised. Removal of the target needs migration-safety verification (P-01). | Unbounded lock wait. HYPOTHESIS (source-read, not tested): the advisory lock is held (`ShipmentDefaultsService.java:73`) while the `REQUIRES_NEW` audit write (`:104`) needs a second connection, so a burst of PUTs equal to the pool size could starve the lock holder until the pool's connection timeout fails it. |
| Not covered | `BulkManualLockOrderPostgresTest` still runs V33 (retarget needs its own authorization, S00-D4). | `*IT`, B-03 foundation run. |

Release readiness additionally requires G-RELEASE, PC-DRY, COMMIT-GATE and PC-VERIFY (NOT PASSED). Completing FX-01 and FX-05 satisfies none of these.

## 16. Completion plan, 2026-10-19 (second session; supersedes the order of section 6 where they conflict)

Basis: owner decisions in `decisions.md` section 15 (FX-05 wait accepted as-is; D-B, D-C, D-D, D-F, D-K, O2 amendment, 14.3 (1)(3)(4)). Labels as in section 0. Acceptance rows remain the owner's; nothing here accepts a task.

| # | Task | Outcome / files | Tests | Opus review | Closure condition | State |
|---|---|---|---|---|---|---|
| 1 | FX-01 | review findings 1-4, 6 fixed; pin kept (O2 amended) | six FX-01 classes, one invocation | focused post-review (done, EV-FX01-REV3) | EV-FX01-9 + owner acceptance row | implemented, verified; acceptance owed |
| 2 | FX-05 | 3 NITs; wait accepted as-is | five FX-05 classes, one invocation | not needed (test-only NITs) | EV-FX05-R2 + owner acceptance row | implemented, verified; acceptance owed |
| 3 | FX-02 | `DataFetcherService` excludes `Shipment.customValues` from basic fields and rejects it as a requested field; `DataFetcherExcludedFieldsTest` | DataFetcher*, DocumentDataResolver*, TemplateMapping*, ShipmentCustomValues*, RuntimeValues*, GeneratedDocumentBulkSnapshotTest | combined review with 4-6 | evidence row + owner acceptance | implemented, verified (EV-FX02-1) |
| 4 | FX-03 | executor: retry REJECTED rolls back (AUD-03) | executor + orchestrator units; PG proof with the real `DataFetcherService` in RA-03/S-09 work | combined review | unit + PG evidence | implemented |
| 5 | FX-04 | try/finally audit with `interrupted`, narrowed post-commit `try` (committed never reported failed), OLFE cause chain (D-C, AUD-23) | orchestrator units | combined review (transaction/reporting risk) | units + review | implemented |
| 6 | FX-06 | candidate query excludes DUP-blocked candidates; blocked candidates reported as themselves; spec RETRY-ALL amended (D-D) | retry-all units; JPQL validated by Spring-context PG start; RA-03 | combined review | units + RA-03 | implemented |
| 7 | FX-07 | audit type id for unknown type; deactivated shipment during table resolution -> 404; custom-values PUT evicts shipment caches (D-F) | units | combined review | units | implemented |
| 8 | B-03 (RUN) | foundation classes F-01..F-04 incl. `*IT` on fresh `edms-it-*` containers (D-K) | per class tests>0, skipped=0 | no | evidence rows; then owner G-FOUND | next |
| 9 | S-00, RA-03, S-02b, S-08, S-09, S-10 (RUN) | new PG tests per section 6 rows 7, 13-16, 18 | PG Testcontainers | one focused review of the new tests (done, EV-R9-REV) | evidence rows | implemented, verified (EV-R9-4); RA-03 vs unlink/PUTs implemented and run (EV-R10-3, decisions 19); NITs EV-R10-1; acceptance owed |
| 10 | S-11, S-14, S-12, S-13 (RUN) | `*IT` scenarios and full regression | IT + full suite | review of IT scenarios | evidence rows | run green on the working tree (EV-R10-4, EV-R10-5, EV-R10-8; first S-13 attempt failed and was fixed, EV-R10-6, EV-R10-7); IT review not done; S-16 open; acceptance owed |
| 11 | S-15 | BUG-REGISTRY BR-042 / SECURITY-HANDOFF hunks (separate), README `*IT` list, deploy key-only checklist (14.3 (3)) | — | no | owner reads | after 10 |
| — | G-RELEASE, PC-DRY, COMMIT-GATE, PC-VERIFY | release gates | — | — | owner decisions D-E2, PC-D3..PC-D9, O6, D-J; owner acceptance rows; V33 status of non-disposable databases | blocked on owner |

## 17. Sixth session (2026-10-19): M-01 result, DEC-08b recommendation, AUD-27, closure status

Authority: owner's master execution directive (decisions.md section 20). Labels as in section 0. Evidence rows: `evidence.md` EV-R12-*.

### 17.1 M-01 measurements (EV-R12-6; raw lines in `m01/results.txt`, harness `m01/M01BulkMeasurementPostgresTest.java.txt`)
Method: the S-10 context (real orchestrator, executor, runner, numbering, resolver, fetcher, documents, outbox, audit), run from a scratch copy of `src/` + `pom.xml` so the repository test tree is unchanged; disposable `postgres:16-alpine` on the same host (no network latency; production latency UNKNOWN); Hikari pool 10 (prod profile sets none, so Hikari's default 10 applies; dev sets 20); `app.outbox.confirm-timeout-ms=5000` (the default); broker modelled by an immediately acknowledging mock unless stated. 8 CPUs, JDK 21.0.10, Windows 10 + Docker Desktop (WSL2). Numbers are from run 4 unless stated.

| Scenario | Result (median unless stated) |
|---|---|
| S1 one request, N items, 5 reps | N=1 127 ms; 5: 335; 10: 566; 25: 1184; 50: 2129 ms (max 2460); about 40-55 ms per item at N >= 10 |
| S2 K concurrent requests, one shipment, 10 distinct types each | K=2: 595 ms; K=4: 1007; K=8: 2231 ms (max 2281); max observed lock wait 193 ms (run 1: 520 ms); pool max active 9/10 |
| S3 K concurrent requests, K shipments, the same 10 types (numbering counter contention) | K=2: 523; K=4: 763; K=8: 1200 ms; lock wait <= 206 ms (run 1: 316); pool **10/10 active, 1 waiting** at K=8 |
| S4 retry-all of 50 FAILED bulk documents, 3 reps | 1959 / 1557 / 1521 ms (30-39 ms per item) |
| S5 broker silent (no confirm), N=2 | 10107 ms: each committed item waits the full 5 s confirm timeout in the request, holding **2** pool connections |
| S0 pool of ONE connection, N=1, 2 reps | item QUEUED, request 3.2-4.2 s, outbox row left PENDING: the after-commit publish could not get a second connection (3 s connection timeout) |
| S6 K=10 concurrent requests on pool 10 (same types) | all 100 items QUEUED but every request took **~300 s**: 10/10 active, 10 waiting; each immediate publish timed out after 30 s and fell back to the poller |
| run 2: K=12 | a whole request failed with `DataAccessResourceFailureException` (no connection within 30 s while resolving the shipment tables): an HTTP 500 |
| run 1: K=16 | 8 items `FAILED_TO_QUEUE`/`UNEXPECTED_ERROR` (`DataAccessResourceFailureException`) |

### 17.2 AUD-27 (Major, CONFIRMED by S0/S5/S6; owner item, decisions 20)
`OutboxMessagePublisher.publishAfterCommit` publishes in `afterCommit` through a `REQUIRES_NEW` transaction. Spring runs `afterCommit` before it releases the committing transaction's connection, so each committing item holds connection 1 while acquiring connection 2, and keeps both for the broker confirmation (up to `confirm-timeout-ms`). With pool P, about P/2 concurrent committing requests saturate the pool; beyond that requests stall in 30 s Hikari waits, then items or whole requests fail. The pool is shared with all other traffic. Pre-existing, shared with the manual path (one document per request there); bulk multiplies the number of commits per request. Not a Spec 011 regression; a fix is a new task (tasks.md rule) and touches shared code.
Fix options (owner): (a) publish after the item transaction has completed and released its connection (for bulk: the orchestrator publishes the committed item's outbox id after `runner.run` returns; manual path unchanged or the same pattern); (b) a short confirm timeout for the immediate path only (the poller delivers anyway); (c) S-16 concurrency limit (below), which bounds but does not remove it; (d) larger pool (infrastructure). Recommendation: (a) + (b) as one owner-authorized task, then (c).

### 17.3 DEC-08b recommendation (owner selects; nothing applied)
| Limit | Recommendation | Basis and trade-off |
|---|---|---|
| Concurrent bulk requests (POST + retry-all) per instance | **3** while AUD-27 is open (peak 6 of 10 connections, 4 left for other traffic); revisit after AUD-27 (a) | S3/S6: K=8 saturates pool 10, K=10 stalls 300 s. A limit needs a rejection contract (e.g. 503 or 429 with `Retry-After`), which is a new API outcome: owner |
| Item-transaction `lock_timeout` (`SET LOCAL`) | **5 s** | max observed lock wait 520 ms (S2 K=8, local DB): about 10x headroom; 55P03 already maps to `FAILED_TO_QUEUE` retryable with no residue (S-06 evidence) |
| Item-transaction `statement_timeout` | **15 s** | a whole item takes 40-55 ms locally; a safety net only |
| Immediate-publish confirm wait | **<= 1 s** for the request path (keep 5 s for the poller) | S5: 5 s per item holding 2 connections; 50 items under a broker outage = 250 s |
| Request deadline | none until the production gateway timeout G is known; then require 50 x (item cost + confirm wait) < G | healthy N=50 is 2.1-2.8 s locally; production latency unknown |
BR-040(b) and a production-wide `lock_timeout` stay deferred unless the owner says otherwise.

### 17.4 Other results this session
- **O6 resolved in the repository (EV-R12-3/4):** the Windows firewall does not contain the old `0.0.0.0` listener: the test JVM (`C:\Program Files\Java\jdk-21.0.10\bin\java.exe`) has an inbound TCP Allow rule for any remote address on the Private profile, and the active network is Private, so the old listener was LAN-reachable while the test ran. Docker Desktop forwards `host.docker.internal` to the host loopback (probe), so the test now binds `InetAddress.getLoopbackAddress()`; each of the three tests has a fetch control, so an unreachable server fails the test. Native Linux Docker (host-gateway = bridge address) would fail the class: environment limit, recorded. No firewall or host setting changed.
- **O3 recorded (EV-R12-5):** image `sha256:d53beb19...0741` (compose dev image, built 2026-10-10; LibreOffice layer 2026-09-23); LibreOffice 7.3.7.2, `libreoffice-core 1:7.3.7-0ubuntu0.22.04.12`, Ubuntu 22.04.5; the layer's RUN text equals `Dockerfile.dev` (blob `066b364`, unchanged since `e2d497d`). Not reproducible: floating base tag and unpinned apt packages. No rebuild performed or claimed.
- **O1 executed (EV-R12-8/9):** main v1 suite with the 11 parked classes excluded, then the parked classes in their own invocation.
- **IT review done (EV-R12-1/2):** APPROVE WITH CHANGES; all findings fixed test-only and re-run.
- **Inventory corrected (EV-R12-10):** 279 test sources = 267 v1 + 11 parked + 1 abstract; counts from surefire reports.

### 17.5 Closure status (what blocks formal closure)
| Item | State | Needed |
|---|---|---|
| S-16 | not started | DEC-08b (owner), then implementation + timeout/rejection tests |
| S-13 | full suites green on the working tree (EV-R12-8/9) | re-run after S-16 (row 22 requires S-16) |
| S-15 | not started | after S-13; includes D-G limitation, AUD-27, deploy key-only checklist, README `*IT` list |
| AUD-27 | open | owner scope decision |
| Acceptance rows | missing for FX-01..FX-07, S-00, S-01..S-04, RA-01..RA-03, S-02b, S-08..S-14, S-16, B-03 (G-FOUND accepted, decisions 17) | owner |
| OPDB-1 | not done | named operator runs `operator-handoff-db-status.md`; owner records EV-OPDB rows |
| D-H, D-E2, PC-D3..PC-D9 | open | owner |
| G-RELEASE, PC-DRY, COMMIT-GATE, PC-VERIFY | NOT PASSED (not executed) | all of the above; commits only on the owner's instruction |

## 18. Seventh session (2026-10-19): AUD-27, DEC-08b / S-16, S-15, final regression, closure status

Authority: the owner's master directive of the seventh session (decisions.md section 21). Labels as in section 0. Evidence: `evidence.md` EV-R13-*. This section passes no gate and records no owner acceptance.

### 18.1 AUD-27 (fixed)
Root cause confirmed by the Opus pre-review (EV-R13-1) and by measurement (M-01 S0/S5/S6; M1 mutant, EV-R13-5): the after-commit publish ran on the committing thread while its connection was still held, took a second pool connection and waited up to the broker confirmation timeout. Fix: bounded fast-path pool inside `OutboxMessagePublisher` (decisions 21 AUD-27). It covers every caller (bulk create/retry/retry-all, manual generate/requeue, email). Guarantees kept: a row is published only after its transaction committed; SENT only on a confirmed and routed publish; the fast path and the poller still lock with `FOR UPDATE SKIP LOCKED` on `status='PENDING'`, so they never publish one row together; rollback publishes nothing; an uncertain commit leaves at most a PENDING row for the poller; a dropped hand-off (queue full, shutdown, crash) leaves a committed PENDING row for the poller. Unchanged pre-existing duplicate sources (confirmed but not marked SENT; a confirmation later than the timeout; shutdown interrupting after the publish) are absorbed by the consumers: generation ignores non-PROCESSING, COMPLETED and stale-attempt messages; email delivery claims before sending. New behaviour: the fast publish is asynchronous (it may happen after the HTTP response; this was never a contract). Measured after the fix (M-01b, EV-R13-9): pool of one works, a silent broker no longer delays the request (10.1 s -> 92 ms for N=2), K=10 and K=16 concurrent bulk requests on pool 10 complete in 1.7 s / 2.5 s with nothing lost (before: about 300 s, then failures).

### 18.2 DEC-08b and S-16 (implemented)
Numbers and rationale: decisions 21 DEC-08b-1..7 and revisit criteria DEC-08b-R. Contract: spec.md "Item bounds (DEC-08b, S-16)". Tests: `ShipmentBulkItemBoundsPostgresTest` (bounds on PostgreSQL, no leak, outcomes), `BulkRequestLimiterTest`, the 503 tests in both bulk controller tests (503 + `Retry-After`, service not called, 403/404 first, permit returned after an exception); mutants EV-R13-5. Flush before a queued result (DEC-08b-5) moved deferred-write faults into the body; three fault-injection harnesses were adapted without changing their assertions (EV-R13-6).

### 18.3 S-15 (documentation; done in the working tree)
- `BUG-REGISTRY.md`: BR-042 row (state, bounds, access limit, AUD-27, separate candidates, D-G/D-H limitations, next owner actions) and a BR-040(b) note; both are separate hunks from the user's BR-033/BR-015 hunks (lines 56/68).
- `SECURITY-HANDOFF.md`: new section 7a, separate from the user's hunks (lines 127 and 215).
- `README.md`: `*IT` list completed (`ShipmentBulkGenerationIT`, `ShipmentBulkAuthorizationIT`) and the PowerShell form of the variables (AUD-26).
- Separate findings recorded as candidates (not fixed, not Spec 011 scope): manual `generateUnified` checks only the `shipments` read authority; the shipment cache is not evicted on requeue or completion.
- Known limitations recorded: D-G (decisions 20), D-H (decisions 21), AUD-25 items (section 4), the per-statement nature of the DEC-08b bounds (DEC-08b-7), an `OutOfMemoryError` from thread creation inside the fast-path hand-off would escape the commit callback (EV-R13-7 F7).
- **Deploy key-only checklist (14.3 (3)), for the person who deploys v1** (keys only, never values; item (2) also needs the two timeout values compared): (1) `.env.prod` and every `docker run -e`/orchestrator environment contain no key starting `SPRING_FLYWAY_` other than `SPRING_FLYWAY_ENABLED=true`, `SPRING_FLYWAY_LOCATIONS=classpath:db/migration`, `SPRING_FLYWAY_BASELINE_ON_MIGRATE=false`, and no `FLYWAY_*`, `SPRING_APPLICATION_JSON`, `SPRING_CONFIG_*`, `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS`, `_JAVA_OPTIONS`; (2) if `APP_BULK_*` or `APP_OUTBOX_*` keys are set, each value is a positive integer and the item lock timeout is below the item statement timeout (startup fails otherwise); (3) the Hikari pool size actually used is recorded next to `app.bulk.max-concurrent-requests` (DEC-08b-1 assumes 10); (4) OPDB-1 evidence exists for the target database before the first start of a v1 build.

### 18.4 Final regression (EV-R13-16..18)
O1 main required suite (all `*Test` and `*IT` with the README IT environment, the 11 parked classes excluded), then the 11 parked classes in their own invocation, then the PC-DRY rehearsal: the full suite on a copy of the build inputs without the 15 X files, with its own fresh `edms-it-*` containers. Each run: fresh `target/surefire-reports`, a frozen class inventory, one report per class, tests>0 and skipped=0, no stale report, `max(version)` of the fresh `edms_it` recorded, `almanara_edms_dev` absent from the log, containers removed by recorded ID, manifest of the build inputs before and after.

### 18.5 Completion matrix (all Spec 011 tasks of section 6 and 16)
| Task | Engineering state | Evidence (latest) | Owner item left |
|---|---|---|---|
| FX-01 (AUD-01) | implemented, verified | EV-FX01-9, final run | acceptance row |
| FX-02 (AUD-02) | implemented, verified | EV-FX02-1, final run | acceptance row |
| FX-03 (AUD-03) | implemented, verified | EV-R9-*, final run | acceptance row |
| FX-04 (AUD-04/23) | implemented, verified | EV-R9-*, final run | acceptance row |
| FX-05 (AUD-05) | implemented, verified | EV-FX05-R2, final run | acceptance row |
| FX-06 (AUD-06) | implemented, verified | EV-R9-*, RA-03, final run | acceptance row |
| FX-07 (AUD-17/19/20) | implemented, verified | EV-R9-*, final run | acceptance row |
| B-03 / G-FOUND | G-FOUND accepted by the owner (decisions 17) | EV-B03-1 | — |
| S-00 | implemented, verified | EV-R9-4, final run | acceptance row |
| S-01..S-04 | implemented, verified | EV-S07-*, EV-R9-*, final run | acceptance rows |
| S-02b, S-08, S-09, S-10 | implemented, verified (S-10 per-thread count, EV-R13-2) | EV-R9-4, final run | acceptance rows |
| RA-01..RA-03 | implemented, verified (RA-03 release-blocking, D-J) | EV-R10-3, EV-R12-7, final run | acceptance rows |
| S-11, S-12, S-14 | run green over HTTP / regression | EV-R10-4/5, EV-R12-7, final run | acceptance rows |
| M-01, M-01b | measured | EV-R12-6, EV-R13-9 | — |
| DEC-08b | decided (delegated) | decisions 21 | may overturn |
| AUD-27 | fixed, verified | EV-R13-1..9, final run | acceptance row |
| S-16 | implemented, verified | EV-R13-4..8, final run | acceptance row |
| S-13 | re-run after S-16 | EV-R13-16..18 | acceptance row |
| S-15 | done (working tree) | 18.3 | owner reads |
| O1, O3, O6 | executed / recorded / fixed | EV-R12-3..9, final run | — |
| D-G, D-I, D-J | decided | decisions 20 | may overturn |
| D-H | decided "no contract change" | decisions 21 | confirm (reserved to the owner in decisions 20) |
| B-02 amendment | proposed (18.7b) | 18.7b | approve the amended commit groups |
| PC-D3..PC-D9 | **open (owner)** | decisions 11, 12, 21 | accept the corrected PC-VERIFY design |
| D-E2 / PC-D4 | **open (owner)** | decisions 12, 21 | decide and commit BR-033 first |
| OPDB-1 | **not done (operator)** | `operator-handoff-db-status.md`, EV-R12-11/12 | named operator runs it |
| P-01 (parked V33 disposition) | out of v1 | decisions DEC-10 | separate decision |

### 18.6 Engineering verification verdicts (not owner acceptance)
For every row of 18.5 marked "implemented, verified": the task's acceptance tests are in the frozen v1 inventory and must pass in the final O1 main run on the final source (EV-R13-16, below), together with their earlier task-specific evidence. The verdict is void if that run fails or the source changes after it. This is the engineering verdict the directive asks for; DEC-11 and G-RELEASE require explicit owner acceptance rows, which this session does not write.

### 18.7 Release-gate matrix
| Gate | State | Missing prerequisites |
|---|---|---|
| G-RELEASE | **NOT PASSED** | owner acceptance rows (DEC-11, tasks.md G-RELEASE); OPDB-1 operator evidence (release-blocking if any target database is at V33); D-E2/PC-D4; PC-D3..PC-D9 (the gate design); manifest recorded at G-RELEASE |
| PC-DRY | **NOT PASSED** (a rehearsal ran, EV-R13-18, which is not the gate) | G-RELEASE |
| COMMIT-GATE | **NOT PASSED** | PC-DRY, B02-D5, D-E2, DEC-09 and B-02 (tasks.md), the amended commit groups (18.7b); owner's explicit commit instruction with the exact file/hunk lists |
| PC-VERIFY | **NOT PASSED** | COMMIT-GATE; owner approval of the worktree operation (PC-D7) |

### 18.7a Final verdict per requirement (AC1-AC14 of section 2, which keeps the 2026-10-18 audit verdicts)
| AC | Final verdict (engineering) | Evidence |
|---|---|---|
| AC1 defaults | met, incl. AUD-05 race | FX-05 (EV-FX05-R2), foundation PG/IT (EV-B03-1), final run |
| AC2 saved selection | met | EV-B03-1, final run |
| AC3 custom values | met, incl. AUD-02 | FX-02 (EV-FX02-1), final run |
| AC4 bulk creation | met on PG and over HTTP | S-05..S-07, S-14 (`ShipmentBulkGenerationIT`), final run |
| AC5 partial failure | met | S-05, S-14, final run |
| AC6 strict authorization | met over HTTP with real seed roles | S-11 (`ShipmentBulkAuthorizationIT`, EV-R10-4, EV-R12-7), final run |
| AC7 duplicates/concurrency | met at service level on PG (not two HTTP clients) | S-06, RA-03 races (EV-R10-3), final run |
| AC8 retry | met, incl. automatic redelivery | S-07, S-09 (EV-R9-4), final run |
| AC9 snapshot | met, incl. AUD-22 order | S-09, EV-R9-1/3, final run |
| AC10 reconciliation | met on real JPA with warm cache | S-08 (EV-R9-4), final run |
| AC11 performance | met (shipment reads constant, linear statements) | S-10 (EV-R9-4; per-thread count EV-R13-2), M-01/M-01b, final run |
| AC12 compatibility | met: manual path and `*IT` green | S-12, O1 main (EV-R12-8), final run |
| AC13 outbox/audit | met, incl. AUD-27 | S-14 audit, EV-R13-*, final run |
| AC14 retry-all | met on PG and HTTP | RA-03 (EV-R10-3), S-14, final run |
| REL uncertain commit | met on PG | S-02b (`ShipmentBulkLostAckPostgresTest`), deferred-trigger faults (EV-R13-6), final run |
| Contract 11 chain | met: v1 at V32, V33 parked | FX-01, `edms_it` max version 32 in the final run |
"Final run" means EV-R13-16; every verdict above is void if that run fails.

### 18.7b B-02 amendment proposal (commit groups; for owner approval, nothing staged)
The approved groups (`final-plan.md` lines 78-111) predate FX-01..FX-07, O6, AUD-27 and S-16. Proposed additions, keeping "each group compiles alone" (verified only by B02-D5, not yet run):
- **C-A (owner, BR-033):** unchanged, first.
- **C-0 outbox fast path (AUD-27, new, before C-6; touches shared code):** `common/outbox/service/OutboxMessagePublisher.java`; `OutboxFastPathAsyncTest`; the `app.outbox.*` lines of `application.properties`.
- **C-1..C-5:** unchanged; FX-02 (`DataFetcherService`, `DataFetcherExcludedFieldsTest`) joins C-3; FX-05 (`DocumentTypeRepository.lockShipmentDefaults`, `ShipmentDefaultsService`, its tests) joins C-1; FX-07's custom-values cache eviction joins C-3.
- **C-6 bulk core:** as approved plus `BulkRequestLimiter`, the limiter use in both controllers, the executor bounds and flush, `GeneratedDocumentRepository.setLocalTimeouts`, the `app.bulk.*` lines of `application.properties`, FX-03/04/06/07 bulk changes, `BulkRequestLimiterTest`, `ShipmentBulkItemBoundsPostgresTest`, all v1 bulk PG classes and `*IT` classes, `V1ChainPostgres` support. C-6 depends on C-0 only through the outbox class it already uses (no new API), so the order C-0 then C-6 is a convenience, not a compile need.
- **C-9 Flyway pin (FX-01):** the `spring.flyway.target=32` lines of `application.properties`, `FlywayTargetGuardTest`, `FlywayTargetPostgresTest`, the `ComposeFlywayOverridesTest` changes; before or with C-1 so no v1 commit can apply V33 from its own tree (V33 is not in any v1 commit anyway).
- **C-10 test-only O6:** `LibreOfficeExternalImageContainerTest` (loopback bind).
- **C-7 parked:** unchanged (never in v1), plus `FlywayTargetAlreadyAtV33ParkedPostgresTest`.
- **C-8 docs:** as approved plus `README.md` (the Spec 011 `*IT` hunk), the BR-042/BR-040 hunks of `BUG-REGISTRY.md` and section 7a of `SECURITY-HANDOFF.md` (separate from the BR-033/BR-015 hunks, which stay with C-A/C-B).
- `application.properties` therefore needs a hunk split between C-0, C-6 and C-9; listed for B02-D5(b).

### 18.8 Risk and limitation register
- Proven on disposable PostgreSQL 16 on the same host only; production latency, pool size, instance count and gateway timeout are unknown (DEC-08b-R).
- The V31/V33 state of every non-disposable database is UNKNOWN (OPDB-1).
- Race coverage is service-level on PostgreSQL, not two HTTP clients; no RabbitMQ consumer-completion test (EV-R12-13).
- The fast path is asynchronous: under sustained broker trouble, delivery falls back to the poller's 5 s cadence (and 10-minute FAILED reset), as before for failed fast publishes.
- `LibreOfficeExternalImageContainerTest` depends on Docker Desktop's `host.docker.internal` loopback forwarding (native Linux Docker would fail it, not skip it) and on an image that is not reproducible from the repository (O3).
- `.env.prod` contents and deploy-time overrides are untestable (checklist 18.3).
- Commit identity is unproven until PC-VERIFY.

### 18.9 Closure status (2026-10-19, end of the seventh session)
**NOT CLOSED — OWNER ACTION REQUIRED.** The final regression passed on the final source: O1 main 2539/2539 (EV-R13-16), parked 125/125 (EV-R13-17), X-free rehearsal 2539/2539 (EV-R13-18); the engineering verdicts of 18.6 and 18.7a therefore hold for this source and become void with any later source change. No technical task found by the three Opus reviews remains open. Remaining items are owner-only: acceptance rows (DEC-11, G-RELEASE), OPDB-1 (named operator), D-E2/PC-D4 and committing BR-033, PC-D3..PC-D9 (gate design), approval of the amended commit groups (18.7b), confirmation or overturning of D-H and the DEC-08b numbers, then COMMIT-GATE (explicit commit instruction) and PC-VERIFY (worktree approval). G-RELEASE, PC-DRY, COMMIT-GATE and PC-VERIFY are NOT PASSED.

## 19. Eighth session (2026-10-20): delegated decisions, DOC-GAP fixes, final regression, closure status

Authority: the user's handoff of 2026-10-20 (decisions.md section 22). Evidence: `evidence.md` EV-R14-*. This section
passes no gate and writes no owner acceptance; the delegated engineering acceptance record in `evidence.md` needs the
owner's ratification.

### 19.1 Summary
- Baseline equal to the handoff (EV-R14-1); the seventh-session evidence was intact.
- Decided under delegation: D-H, DEC-08b (confirmed), PC-D3..PC-D9 (adopted), X freeze, D-E2/PC-D4 option (a), the
  18.7b commit groups plus C-11, and the DOC-GAP dispositions DL-01..DL-10 (decisions 22).
- Fixed in code with tests: DOC-GAP-11 (HR onboarding deny-list), DOC-GAP-01 for selections and settings, DOC-GAP-09
  (LibreOffice timeout binding and startup guard). New gap DOC-GAP-12 (seeded MANAGEMENT holds `AUDIT_READ`).
- Because the source changed, the seventh-session engineering verdicts (18.6, 18.7a) were void; the full final
  regression was re-run on the new source and passed (EV-R14-5/6/7). The 18.6 and 18.7a verdicts therefore hold again,
  with "final run" meaning **EV-R14-5** from now on, and become void with any later source change.

### 19.2 Files changed this session
- Code and tests: EV-R14-2.
- Spec 011 records: `decisions.md` section 22, this section, `evidence.md` eighth-session section,
  `operator-handoff-db-status.md` section B.
- Documentation: `docs/DOCUMENTATION-INDEX.md`, `docs/CHANGELOG.md`, `docs/requirements/{BRD,SRS,api-catalogue}.md`,
  `docs/security/roles-and-permissions.md`, `docs/user-manual/user-manual.md`,
  `docs/operations/admin-operations-guide.md`, `docs/architecture/architecture-and-decisions.md`,
  `docs/traceability/{traceability-matrices,feature-inventory,test-inventory}.md`.
- Not touched: `pom.xml`, the BR-033/BR-015 hunks, `BUG-REGISTRY.md`, `SECURITY-HANDOFF.md`, `EDMS-BUG-AUDIT.md`,
  specs 004/006/009/010, `.claude/`, V29-V33, the parked files, `tasks.md` checkboxes, compose files and Dockerfiles.

### 19.3 Gap dispositions (detail: decisions 22.1, docs gap register)
| Gap | Status |
|---|---|
| DOC-GAP-11 | IMPLEMENTED AND VERIFIED (DL-01) |
| DOC-GAP-01 | selections and settings IMPLEMENTED AND VERIFIED; generated documents fail-closed, OPEN (owner, needs a migration above V32) |
| DOC-GAP-09 | IMPLEMENTED AND VERIFIED (DL-04) |
| DOC-GAP-03 | already mitigated in code (BR-030(b)); legacy rows: operator check B3 |
| DOC-GAP-12 (new) | interim unchanged; OPEN (owner; migration above V32) |
| DOC-GAP-02, -04 | interim recorded; OPEN (product); data check B2 |
| DOC-GAP-05, -06 | DELEGATED DECISION RECORDED: deferred / out of v1 |
| DOC-GAP-07 | DELEGATED DECISION RECORDED: interim, seed text unchanged |
| DOC-GAP-08 | engineering backlog |
| DOC-GAP-10 | fixed earlier (documentation follow-up) |

### 19.4 Commit group C-11 (DOC-GAP fixes; independent of Spec 011 code)
Paths: `security/service/RoleService.java`, `hr/employee/service/EmployeeService.java`,
`document/selection/DocumentSelectionController.java`, `settings/controller/SystemSettingController.java`,
`document/engine/service/DocumentConversionService.java`, `application-dev.properties`, `application-prod.properties`,
the `app.libreoffice.timeout-seconds` hunk of `application.properties` (a fourth hunk split of that file, next to C-0,
C-6 and C-9), `DocumentSelectionAuthorizationTest`, `EmployeeServiceRoleGrantTest`, and the new
`RoleServiceNeverOnboardableTest`, `PermissionCatalogueConsistencyPostgresTest`, `LibreOfficeTimeoutPropertyTest`.
The new PostgreSQL test uses no Spec 011 test support (no `V1ChainPostgres`), so C-11 should compile on HEAD plus C-A
(to be confirmed by B02-D5(a)). Its tests, however, expect the V1-V32 chain (target 32) and the audit action names
added by C-1..C-6 (`SHIPMENT_DEFAULTS_UPDATE`, `SELECTION_UPDATE`, `CUSTOM_VALUES_UPDATE`, `SNAPSHOT_UPDATE`), so
**C-11 is ordered after C-6**. The `docs/` changes join C-8.

### 19.5 B02-D5
- (b)(i) working-tree check of the protected hunks: **done** (EV-R14-1: `pom.xml`, `BUG-REGISTRY.md`,
  `SECURITY-HANDOFF.md` byte-identical to the seventh-session record; nothing staged). (b)(ii) is repeated immediately
  before each commit the owner approves.
- (a) compile-alone per group: **not run.** It must be made on the exact file and hunk lists the owner approves at
  COMMIT-GATE (O5); a run on a provisional split would not be evidence for the commits actually made. Engineering runs it
  (scratch copies, `mvn -o -DskipTests test-compile` per cumulative group) as soon as C-A is committed and the lists are
  final.

### 19.6 Release-gate matrix
| Gate | State | Missing prerequisites |
|---|---|---|
| G-RELEASE | **NOT PASSED** | OPDB-1 operator evidence (release-blocking if any target database is at V33); owner ratification of the delegated acceptance rows (DEC-11); manifest recorded at the gate run |
| PC-DRY | **NOT PASSED** (rehearsal green again, EV-R14-7; not the gate) | G-RELEASE |
| B02-D5 | **NOT PASSED** ((b)(i) done; (a) pending) | C-A committed; final file and hunk lists |
| COMMIT-GATE | **NOT PASSED** | PC-DRY, B02-D5, the owner's explicit commit instruction with the exact lists |
| PC-VERIFY | **NOT PASSED** | COMMIT-GATE; owner approval of the stated worktree operation (PC-D7) |

### 19.7 Closure status (2026-10-20, end of the eighth session)
**NOT CLOSED — OWNER ACTION REQUIRED.** Engineering work that can be done without the owner or an operator is
complete and verified on the final source (EV-R14-5/6/7). Remaining, in order: (1) named operator runs
`operator-handoff-db-status.md` sections A and B on every non-disposable database (OPDB-1); (2) owner ratifies the
delegated acceptance record; (3) owner commits C-A; (4) engineering runs G-RELEASE, the PC-DRY gate and B02-D5 on the
final lists; (5) owner's explicit commit instruction (COMMIT-GATE); (6) owner approves the worktree operation, then
PC-VERIFY. Product decisions DL-03 (DOC-GAP-12), the generated-document part of DOC-GAP-01, DOC-GAP-02/04 and P-01
are not release-blocking for Spec 011 v1.

## 20. Ninth session (2026-10-20): remaining delegated decisions, DL-15, acceptance policy, final regression, closure status

Authority: the user's ninth-session handoff of 2026-10-20 (decisions.md section 23). Evidence: `evidence.md` EV-R15-*.
Engineering verification, delegated acceptance and personal owner acceptance are kept apart (decisions 23.2 AP-4). This
section passes no gate.

### 20.1 Summary
- Baseline equal to the end of the eighth session (EV-R15-1).
- Final delegated decisions: DOC-GAP-12 (DL-11, MANAGEMENT not HR-assignable), the generated-document endpoints (DL-12,
  closed and unsupported in v1), DOC-GAP-02 and -04 (DL-13, DL-14, DEFERRED WITH RATIONALE), DOC-GAP-07 (DL-16), the
  acceptance policy (AP-1..AP-4), the frozen commit plan (CP-1).
- DOC-GAP-11 re-verified across every role- and permission-assignment path. One alternate path was found and closed:
  renaming a permission re-pointed an authority for every holder without a grant check (DL-15, `PermissionService`).
  The post-fix review found no other path (EV-R15-13); two low residuals are recorded (DL-19).
- Because the source changed, the full final regression was rerun on the final source and passed (EV-R15-8/9/10);
  "final run" means **EV-R15-8** from now on. B02-D5(a) passed on the frozen lists (EV-R15-7).
- Read-only operator procedure OPDB-1 completed with checks B4-B6 and validated on disposable databases only (EV-R15-4).
- Mermaid diagrams rendered (EV-R15-5).

### 20.2 Files changed this session
- Code and tests: `src/main/java/com/almanara/edms/security/service/PermissionService.java`,
  `src/test/java/com/almanara/edms/security/service/PermissionServiceSystemNameTest.java` (new),
  `src/test/java/com/almanara/edms/hr/employee/service/EmployeeServiceRoleGrantTest.java`,
  `src/test/java/com/almanara/edms/security/PermissionCatalogueConsistencyPostgresTest.java` (comment).
- Spec 011 records: `decisions.md` section 23, this section, `evidence.md` ninth-session section,
  `operator-handoff-db-status.md` (section B), new `operator-seed-permissions.txt`,
  `proposals/post-v32-seed-corrections.sql`, `proposals/post-v32-generated-document-purge.sql` (both not on the
  classpath, not migrations), `commit-plan/commit-groups.md`.
- Documentation: `docs/DOCUMENTATION-INDEX.md`, `docs/CHANGELOG.md`, `docs/requirements/{BRD,SRS,api-catalogue}.md`,
  `docs/security/roles-and-permissions.md`, `docs/user-manual/user-manual.md`,
  `docs/operations/admin-operations-guide.md`, `docs/architecture/architecture-and-decisions.md`,
  `docs/traceability/{traceability-matrices,feature-inventory,test-inventory}.md`.
- Not touched: `pom.xml`, the BR-033/BR-015 hunks, `BUG-REGISTRY.md`, `SECURITY-HANDOFF.md`, `EDMS-BUG-AUDIT.md`,
  specs 004/006/009/010, `.claude/`, V29-V33, the parked files X, `tasks.md` checkboxes, compose files and Dockerfiles
  (EV-R15-12).

### 20.3 Gap dispositions (detail: decisions 22.1 and 23.1, docs gap register)
| Gap | Status |
|---|---|
| DOC-GAP-11 | IMPLEMENTED AND VERIFIED (DL-01, DL-15; residuals DL-19) |
| DOC-GAP-01 | selections and settings IMPLEMENTED AND VERIFIED; generated documents DELEGATED DECISION RECORDED (DL-12: closed, unsupported in v1; optional future SQL prepared) |
| DOC-GAP-12 | DELEGATED DECISION RECORDED (DL-11; behaviour already enforced and TESTED; flag correction prepared for the first migration batch above V32) |
| DOC-GAP-02 | DEFERRED WITH RATIONALE (DL-13); data check B2 |
| DOC-GAP-04 | DEFERRED WITH RATIONALE (DL-14) |
| DOC-GAP-03 | mitigated in code earlier (DL-05, BR-030(b)); legacy rows: check B3 |
| DOC-GAP-05, -06 | DELEGATED DECISION RECORDED (DL-07: deferred / out of v1) |
| DOC-GAP-07 | DELEGATED DECISION RECORDED (DL-16; SQL prepared, adopted above V32) |
| DOC-GAP-08 | DEFERRED WITH RATIONALE (DL-09, engineering backlog) |
| DOC-GAP-09 | IMPLEMENTED AND VERIFIED (DL-04) |
| DOC-GAP-10 | fixed earlier (documentation follow-up) |

### 20.4 Commit plan
Frozen in `commit-plan/commit-groups.md` (CP-1): C-A (owner: `pom.xml` BR-033 pins, BR-033 hunks), C-0, C-1, C-2, C-3,
C-4b, C-4, C-9, C-5, C-6, C-10, C-11 (now including `PermissionService.java` and `PermissionServiceSystemNameTest`),
C-8 (Spec 011 records, README, BR-040/BR-042 notes), C-12 (`docs/`); C-B is the owner's own (BR-015 hunks); C-7 (X)
and the "never" list are not in v1. Every cumulative state compiles (EV-R15-7). Nothing is staged.

### 20.5 B02-D5
- (a) **passed** on the frozen lists and the final source (EV-R15-7), with C-A simulated from the working-tree
  `pom.xml`. It is void if the lists or a build input change before the commits.
- (b)(i) working-tree check of the protected hunks: passed (EV-R15-1, EV-R15-12).
- (b)(ii) the staged-content check of the BR-033/BR-015 hunks runs immediately before each commit; **not run** (nothing
  may be staged without the commit instruction).

### 20.6 Release-gate matrix
| Gate | State | Missing prerequisites |
|---|---|---|
| G-RELEASE | **FORMAL GATE NOT PASSED** | OPDB-1 operator evidence (release-blocking if any target database is at V33); manifest recorded at the gate run. Task acceptance is met by the delegated record (AP-1) |
| PC-DRY | **FORMAL GATE NOT PASSED** (rehearsal green, EV-R15-10; not the gate) | G-RELEASE |
| B02-D5 | **FORMAL GATE NOT PASSED** as a whole ((a) and (b)(i) passed) | (b)(ii) at commit time |
| COMMIT-GATE | **FORMAL GATE NOT PASSED** | PC-DRY, B02-D5, C-A committed by the owner, the owner's explicit commit instruction with the exact lists |
| PC-VERIFY | **FORMAL GATE NOT PASSED** | COMMIT-GATE; owner approval of the stated worktree operation (PC-D7) |

### 20.7 Closure status (2026-10-20, end of the ninth session)
**NOT CLOSED — OWNER ACTION REQUIRED.** Engineering work that can be done without the owner or an operator is
complete and verified on the final source (EV-R15-7/8/9/10, fingerprint `de2d3507...7f81`). Remaining, in order:
(1) **OPERATOR ACTION REQUIRED:** a named operator runs `operator-handoff-db-status.md` sections A and B (B1-B6) on
every non-disposable database and returns the results (OPDB-1); (2) the owner commits C-A with their own message;
(3) engineering runs G-RELEASE, the PC-DRY gate and B02-D5(b)(ii); (4) the owner's explicit commit instruction for each
group (COMMIT-GATE); (5) the owner approves the worktree operation, then PC-VERIFY on the commit SHA. The owner may
revoke any delegated decision or the delegated acceptance (AP-1). P-01 (V33 successor) stays parked; v1 stays pinned
at V32.

## 21. Tenth and eleventh sessions (2026-10-20): recovered tenth-session work, DL-19-B/DL-20/DL-21, final regression, closure status

Authority: the user's eleventh-session instruction (decisions.md section 25). Evidence: `evidence.md` EV-R16-* (tenth
session, as recorded by it) and EV-R17-* (eleventh session). This section passes no gate.

### 21.1 Summary
- The tenth session recorded DL-19-A ("not fixed") and then, without recording it, fixed DL-19, added DL-20 and DL-21,
  added two gap tests, edited three `docs/` files and `commit-groups.md`, and ran B02-D5(a); it ran no full regression
  (EV-R17-1). This session reconstructed the exact delta, had it reviewed independently (EV-R17-3), recorded it
  (decisions 25: DL-19-B superseding DL-19-A, DL-19-C, DL-20, DL-21, DL-22, DL-23, TC-11), fixed the two test-hygiene
  findings (DL-23), proved the PostgreSQL lock test kills both lock mutants (EV-R17-4), and reran everything on the
  final source: main 2591/2591 (EV-R17-6, **the final run from now on**), parked 125/125 (EV-R17-7), X-free rehearsal
  2591/2591 (EV-R17-8), B02-D5(a) 11/11 IDENTICAL (EV-R17-9), docs validator, Mermaid, `git diff --check`
  (EV-R17-10); post-fix review APPROVE (EV-R17-12). Fingerprint `d7fb3280...ae6bb`.
- The 18.6 and 18.7a engineering verdicts hold for this source with "final run" = EV-R17-6; AC6 additionally covers the
  resolved-table re-check (DL-21); AC5 and AC12 gained the TC-11 tests. They are void with any later build-input change.

### 21.2 Files changed (tenth and eleventh sessions; nothing staged)
- Code: `document/engine/service/ShipmentBulkGenerationService.java` (DL-21), `security/principal/AppUserPrincipal.java`
  (DL-20), `security/repository/PermissionRepository.java`, `security/service/PermissionService.java`,
  `security/service/RoleService.java` (DL-19-B).
- Tests: `ShipmentBulkAuthorizationIT`, `ShipmentBulkRetryAtomicityPostgresTest` (TC-11), `ShipmentBulkGenerationServiceTest`
  (DL-21), `AppUserPrincipalTest` (DL-20), `PermissionServiceSystemNameTest`, `RoleServicePermissionGrantTest`, new
  `PermissionRenameGrantLockPostgresTest` (DL-19-B, DL-23).
- Records: `decisions.md` 25, this section, `evidence.md` eleventh-session section, `spec.md` AUTH-2 note (DL-21),
  `commit-plan/commit-groups.md` (tenth session: C-11 list; eleventh: header reference).
- Docs: `CHANGELOG.md`, `requirements/SRS.md`, `security/roles-and-permissions.md` (tenth session);
  `traceability/test-inventory.md`, `DOCUMENTATION-INDEX.md`, `operations/admin-operations-guide.md`,
  `traceability/feature-inventory.md`, `traceability/traceability-matrices.md` (counts, eleventh session).
- Not touched: `pom.xml`, BR-033/BR-015 hunks, `BUG-REGISTRY.md`, `SECURITY-HANDOFF.md`, `EDMS-BUG-AUDIT.md`, specs
  004/006/009/010, `.claude/`, V29-V33, the 15 X files, `tasks.md` checkboxes, compose files, Dockerfiles (EV-R17-11).

### 21.3 Residuals and deferred items (complete list; detail in decisions 20-25)
| Item | Disposition |
|---|---|
| DL-19-C (rename of a permission held only by inactive roles) | accepted residual; no restore path exists |
| DL-22 (soft delete vs concurrent grant) | accepted residual; grants nothing |
| DOC-GAP-02, -04 | DEFERRED WITH RATIONALE (DL-13, DL-14); data check B2 |
| DOC-GAP-05, -06 | deferred / out of v1 (DL-07) |
| DOC-GAP-07, -12 | SQL prepared above V32 (DL-16, DL-11; `proposals/`) |
| DOC-GAP-08 | engineering backlog (DL-09) |
| DOC-GAP-01 generated documents | closed and unsupported in v1 (DL-12) |
| P-01 (V33 successor), C-7 parked set X | not in v1; v1 pinned at V32 |
| 18.8 risk register | unchanged (local-host proof only, OPDB-1 unknown, service-level races, no RabbitMQ consumer-completion test, LibreOffice image not reproducible, `.env.prod` untestable, commit identity until PC-VERIFY) |
| 18.3 separate candidates | manual `generateUnified` checks only the `shipments` authority; shipment cache not evicted on requeue/completion (not Spec 011 scope) |

### 21.4 Release-gate matrix
| Gate | State | Missing prerequisites |
|---|---|---|
| OPDB-1 | **NOT DONE (operator)** | a named operator runs `operator-handoff-db-status.md` sections A and B (B1-B6) on every non-disposable database and returns the results |
| C-A | **NOT DONE (owner)** | the owner commits the three BR-033 `pom.xml` pins with their own message |
| G-RELEASE | **FORMAL GATE NOT PASSED** | OPDB-1 evidence (release-blocking if any target database is at V33); manifest recorded at the gate run. Task acceptance is met by the eleventh-session delegated record (AP-1) |
| PC-DRY | **FORMAL GATE NOT PASSED** (rehearsal green, EV-R17-8; not the gate) | G-RELEASE |
| B02-D5 | **FORMAL GATE NOT PASSED** as a whole ((a) passed EV-R17-9; (b)(i) passed EV-R17-11) | (b)(ii) at commit time, on the staged content |
| COMMIT-GATE | **FORMAL GATE NOT PASSED** | PC-DRY, B02-D5, C-A committed, the owner's explicit commit instruction per group with the exact lists |
| PC-VERIFY | **FORMAL GATE NOT PASSED** | COMMIT-GATE; owner approval of the worktree operation (PC-D7) and the commit SHA |

### 21.5 Closure status and checkpoint (2026-10-20, end of the eleventh session)
**NOT CLOSED — OWNER AND OPERATOR ACTION REQUIRED.** All engineering work that can be done without the owner or an
operator is complete and verified on fingerprint `d7fb3280e84e5c263625773426ebb9696c55104bba9900b67d56835f610ae6bb`.
Repository: HEAD `cc32464`, 0 staged, 49 tracked modified, 154 untracked entries, 245 paths. Remaining, in order:
(1) OPDB-1 by a named operator; (2) the owner commits C-A; (3) engineering runs G-RELEASE, the PC-DRY gate and
B02-D5(b)(ii); (4) the owner's explicit commit instruction for each group (COMMIT-GATE); (5) the owner approves the
worktree operation, then PC-VERIFY on the commit SHA. Owner options (not blockers): ratify or revoke DL-19-B, DL-20,
DL-21 (including the race-time generic 403) and the other delegated decisions. **Next session:** recompute the
fingerprint first; if it is not `d7fb3280...ae6bb`, every EV-R17 run is void and the regression, B02-D5(a) and a
review are owed before anything else.

## 22. Twelfth session (2026-10-20): DL-20 compatibility, mandatory-requirement traceability, TC-12, final regression, closure status

Authority: the user's twelfth-session instruction (decisions.md section 26). Evidence: `evidence.md` EV-R18-*. This
section passes no gate. Sections 1-21 stay as written; where they disagree with this section, this section is current.

### 22.1 Summary
- Baseline equal to EV-R17-11 (fingerprint `d7fb3280...ae6bb`, X and protected files byte-identical; EV-R18-1), so the
  eleventh session's evidence was intact at the start.
- DL-20 compatibility investigated (EV-R18-2, review EV-R18-4): no contract, token or cache depends on `ROLE_<role name>`;
  the only possible effect is on members of a role whose name collides with a `ROLE_*` authority, which the repository
  cannot know. New read-only operator check **B7** (OPDB-1) measures it per database, validated on disposable databases
  only (EV-R18-3). Recommendation recorded: keep DL-20 (decisions 26 DL-20-A).
- The review found mandatory requirement 5 proven only with mocks for `format`, `wantsPdf`, `signatureId` and item
  runtime values: closed with one HTTP test (TC-12, mutants EV-R18-5; strengthened after the post-fix review so the
  `format` assertion cannot pass vacuously, mutant EV-R18-13).
- Records corrected: the stale `spec.md` header is superseded; mandatory requirements 1-8 are traced (22.2).
- Because a build input changed, the full regression was rerun on the final source and passed: main **2592/2592**
  (EV-R18-14, **the final run from now on**), parked 125/125 (EV-R18-15), X-free rehearsal 2592/2592 (EV-R18-17, after
  a first attempt failed on a Testcontainers start timeout, EV-R18-16), B02-D5(a) (EV-R18-18). Fingerprint
  **`744da24868f5ab499e22e60affc2609fb5c1faa7217e5e7c6efa602643041755`**. EV-R18-6..9 hold only for the intermediate
  source `717b3a56...59fe`. The 18.6 and 18.7a verdicts hold for this source with "final run" = EV-R18-14 and are void
  with any later build-input change. Delegated acceptance: the twelfth-session record in `evidence.md`.

### 22.2 Traceability: mandatory requirements (spec.md "Mandatory requirements" 1-8)
| MR | Requirement (short) | Implementation | Tests (level) | Verdict |
|---|---|---|---|---|
| MR-1 | central defaults; per-shipment subset without changing the defaults | V29, `ShipmentDefaultsService`; V30, `ShipmentDocumentSelectionService` | `ShipmentDefaultsServiceTest`, `ShipmentDefaultsRepositoryIT`, `ShipmentDefaultsConcurrencyPostgresTest`, `ShipmentDocumentSelectionServiceTest`, `ShipmentDocumentSelectionRepositoryIT` (unit, PG, IT) | met (AC1, AC2) |
| MR-2 | shipment creation and bulk generation stay separate | no generation hook in shipment creation | `ShipmentBulkAuthorizationIT.creatingAShipmentNeverGeneratesADocumentEvenWithAReadyShipmentDefault` (IT; TC-11) | met (AC12) |
| MR-3 | master references plus shipment values, existing model | V31 `shipments.custom_values`; `RuntimeValuesPrecedence`; FX-02 exclusion | `ShipmentCustomValuesServiceTest` (no master row touched), `RuntimeValuesPrecedenceTest`, `ShipmentBulkGenerationServiceTest` (custom values merged), `DataFetcherExcludedFieldsTest`, TC-12 IT (merged values stored, absent from the snapshot) | met (AC3) |
| MR-4 | manual API unchanged | manual controller and `requeue` unchanged in contract | `DocumentGenerationController*Test`, `DocumentGenerationRetryFlowTest`, `DocumentGenerationCompletionGuardTest`, `ShipmentDocumentIT`, `ShipmentDocumentLinkIT` (unit, IT) | met (AC12) |
| MR-5 | per-item selections, format, PDF option, signature, runtime values | `ShipmentBulkItemRequest`, orchestrator, executor | selections: `ShipmentBulkGenerationPostgresTest`, `ShipmentBulkSnapshotConsistencyPostgresTest` (PG); the other four: `ShipmentBulkGenerationServiceTest`, `ShipmentBulkGenerationRetryTest`, `ShipmentBulkItemExecutorCreateTest` (unit) and **TC-12** `ShipmentBulkGenerationIT.theItemOptionsAndTheShipmentCustomValuesReachTheStoredDocumentAndTheQueuedMessage` (IT) | met (new IT evidence) |
| MR-6 | documents linked to the shipment; government uploads untouched | `shipment_id` set at create; no `GovernmentFile*` class changed (EV-R18-2) | `ShipmentBulkGenerationIT` (`shipment_id`), S-05 PG | met (AC4) |
| MR-7 | a saved selection survives default changes | V30 copy semantics | `ShipmentBulkSnapshotConsistencyPostgresTest.aSavedShipmentSelectionSurvivesReplacingTheDefaultsAndIsWhatTheNextBulkGenerateUses` (PG), `ShipmentDocumentSelectionServiceTest` | met (AC2) |
| MR-8 | shipment values never become master data | the custom-values service writes only `shipments.custom_values` | `ShipmentCustomValuesServiceTest`, `ShipmentCustomValuesDataLossGuardTest` (unit) | met (AC3) |

AC1-AC14, REL and contract 11: 18.7a stays current with "final run" = EV-R18-14; AC3 and AC4 additionally rest on the
TC-12 IT, AC6 on DL-21 (21.1).

### 22.3 Files changed this session (nothing staged)
- Build input: `src/test/java/com/almanara/edms/document/engine/controller/ShipmentBulkGenerationIT.java` (TC-12; C-6).
- Records (C-8): `spec.md` (status line), `decisions.md` 26, this section, `evidence.md` twelfth-session section,
  `operator-handoff-db-status.md` (B7), `tasks.md` and `session-handoff.md` (pointer banners; no checkbox changed).
- Docs (C-12): `DOCUMENTATION-INDEX.md`, `operations/admin-operations-guide.md`, `security/roles-and-permissions.md`,
  `traceability/{feature-inventory,traceability-matrices,test-inventory}.md`.
- Commit lists unchanged: every path above is already listed whole-file in its group.
- Not touched: `pom.xml`, BR-033/BR-015 hunks, `BUG-REGISTRY.md`, `SECURITY-HANDOFF.md`, `EDMS-BUG-AUDIT.md`, specs
  004/006/009/010, `.claude/`, V29-V33, the 15 X files, compose files, Dockerfiles, main source (EV-R18-20).

### 22.4 Residuals and deferred items
21.3 unchanged, plus: B7 models the pre-DL-20 behaviour of HEAD `cc32464` only; external API clients were not inspected
(none exist in this workspace); the handoff SQL is validated by a scratch test, not a repository test (REC-12).

### 22.5 Release-gate matrix
| Gate | State | Missing prerequisites |
|---|---|---|
| OPDB-1 | **NOT DONE (operator)** | a named operator runs `operator-handoff-db-status.md` sections A and B (**B1-B7**) on every non-disposable database and returns the results |
| C-A | **NOT DONE (owner)** | the owner commits the three BR-033 `pom.xml` pins with their own message |
| G-RELEASE | **FORMAL GATE NOT PASSED** | OPDB-1 evidence (release-blocking if any target database is at V33; a B7 row with `users_losing_it` > 0 needs an owner decision first); manifest recorded at the gate run. Task acceptance: the twelfth-session delegated record (AP-1) |
| PC-DRY | **FORMAL GATE NOT PASSED** (rehearsal green, EV-R18-17; not the gate) | G-RELEASE |
| B02-D5 | **FORMAL GATE NOT PASSED** as a whole ((a) EV-R18-18; (b)(i) EV-R18-20) | (b)(ii) at commit time, on the staged content |
| COMMIT-GATE | **FORMAL GATE NOT PASSED** | PC-DRY, B02-D5, C-A committed, the owner's explicit commit instruction per group with the exact lists |
| PC-VERIFY | **FORMAL GATE NOT PASSED** | COMMIT-GATE; owner approval of the worktree operation (PC-D7) and the commit SHA |

### 22.6 Closure status and checkpoint (2026-10-20, end of the twelfth session)
**NOT CLOSED — OWNER AND OPERATOR ACTION REQUIRED.** All engineering work that can be done without the owner or an
operator is complete and verified on fingerprint `744da24868f5ab499e22e60affc2609fb5c1faa7217e5e7c6efa602643041755`.
Remaining, in order: (1) OPDB-1 (B1-B7) by a named operator; (2) the owner commits C-A; (3) engineering runs G-RELEASE,
the PC-DRY gate and B02-D5(b)(ii); (4) the owner's explicit commit instruction for each group (COMMIT-GATE); (5) the owner
approves the worktree operation, then PC-VERIFY on the commit SHA. Owner options (not blockers): ratify or revoke DL-20 /
DL-20-A, TC-12, DL-19-B, DL-21 and the other delegated decisions. **Next session:** recompute the fingerprint first; if it
is not `744da248...1755`, every EV-R18 run is void.

## 23. Thirteenth session (2026-10-20): disposable Docker run, endpoint tests, production-readiness assessment, closure status

Authority: the user's thirteenth-session instruction and decisions 27. Evidence: `evidence.md` EV-R19-*. This section
passes no gate. Sections 1-22 stay as written; where they disagree with this section, this section is current.

### 23.1 Summary
- Baseline equal to EV-R18-14 (fingerprint `744da248...1755`); EV-R18-14..21 and the twelfth-session delegated
  acceptance record remain valid; **no build input changed in this session** (EV-R19-1, EV-R19-11).
- OPDB-1: procedure A and B1-B7 is complete and validated on disposable databases (EV-R18-3); nothing more can be done
  without the operator. V33: parked, `target=32` unchanged, and the prod container on an empty database stops at 32 with
  V33 inside the image (EV-R19-4).
- Docker: the repository compose workflow would reuse the dev container names and the dev volume (EV-R19-2); a
  disposable project `edms-e2e` (prod image, prod profile) was built and started cleanly (EV-R19-4).
- Endpoint tests (current run EV-R19-17, after two reviews EV-R19-12/17): 404 routes (395 controller endpoints, 4
  actuator/OpenAPI routes, 5 framework probes), 2,422 requests; 393 of 395 controller endpoints with functional cases
  (EP-120/EP-128 authorization-only under DL-12; e-mail send negative-only); controller endpoints 366 pass, 29 fail; all
  40 failing requests explained by pre-existing defects E2E-F1..F10 (strict mapping, 0 unmapped); plus E2E-F11 and F12
  from the failure scenario (EV-R19-7, EV-R19-15). The Spec 011 surface passed completely, including real asynchronous
  generation, failure and retry, concurrency and the limiter (EV-R19-6..8, EV-R19-14).

### 23.2 Release-gate matrix (unchanged from 22.5 except the notes)
| Gate | State | Missing prerequisites |
|---|---|---|
| OPDB-1 | **NOT DONE (operator)** | a named operator runs `operator-handoff-db-status.md` A and B1-B7 on every non-disposable database and returns the verbatim results |
| C-A | **NOT DONE (owner)** | the owner commits the three BR-033 `pom.xml` pins with their own message |
| G-RELEASE | **FORMAL GATE NOT PASSED** | OPDB-1 evidence; the owner's disposition of E2E-F1..F12 (23.5); manifest recorded at the gate run |
| PC-DRY | **FORMAL GATE NOT PASSED** (rehearsal green, EV-R18-17) | G-RELEASE |
| B02-D5 | **FORMAL GATE NOT PASSED** as a whole ((a) EV-R18-18; (b)(i) EV-R18-20) | (b)(ii) at commit time on the staged content |
| COMMIT-GATE | **FORMAL GATE NOT PASSED** | PC-DRY, B02-D5, C-A committed, the owner's explicit commit instruction per group with the exact lists (C-8 now includes `e2e/`) |
| PC-VERIFY | **FORMAL GATE NOT PASSED** | COMMIT-GATE; owner approval of the worktree operation (PC-D7) and the commit SHA |
| E2E-DOCKER (new, informative) | **RUN on the working tree** (EV-R19-4, EV-R19-17) | rerun on the commit SHA at PC-VERIFY if the owner wants commit-level runtime evidence |

### 23.3 Production-readiness matrix
Legend: VERIFIED = shown by a recorded run; DEFECT = verified failing; UNVERIFIED = not exercised; BLOCKED = waits on a
gate; DEFERRED = decided out of v1.

| Area | State | Evidence or reason |
|---|---|---|
| Build reproducibility, automated tests | VERIFIED (working tree) | EV-R18-14 2592/2592, EV-R18-15 125/125, EV-R18-17 X-free 2592/2592, EV-R18-18; Docker prod image builds (EV-R19-4) |
| Dependency pins | BLOCKED | C-A (owner commit) |
| Migrations on an empty database, V33 never applied | VERIFIED | EV-R19-4, EV-R19-8 (repeated in EV-R19-17), FlywayMigrationOrderPostgresTest |
| Migrations against real databases | BLOCKED | OPDB-1 |
| Rollback / recovery | UNVERIFIED | Flyway has no down migrations; rollback = restore from backup; no backup or restore was exercised |
| Startup and configuration (env-only, prod profile) | VERIFIED | EV-R19-4 (0 ERROR at startup); `.env.prod` itself never read or tested |
| Secret management | VERIFIED for the repository | no secret in the image context (`.dockerignore`), none in `e2e/` (EV-R19-11, EV-R19-16); `e2e-compose.yml` takes DB, RabbitMQ and JWT secrets from an env file and carries inline dummy R2/Graph values; production secret storage not inspected |
| Authentication, tokens, sessions | VERIFIED | bootstrap closes, bad credentials 401, refresh rotation, reuse 401, logout revokes access token and refresh family, logout-all, disabled user token rejected (EV-R19-5 setup/public/08) |
| Authorization boundaries | VERIFIED with one DEFECT | 395 endpoints x 3 personas as each `@PreAuthorize` predicts (EV-R19-17); E2E-F3 (actuator URL rule answers 401 instead of 403; `ActuatorAuthorizationTest` cannot see it under MockMvc) |
| Spec 011 bulk generation, queue, documents | VERIFIED | EV-R19-6..8 (RabbitMQ, LibreOffice, S3 mock, DLQ, retry, idempotency, concurrency, limiter) |
| Persistence and transaction side effects | VERIFIED | EV-R19-8, EV-R19-17 |
| Validation and error responses | DEFECT | E2E-F1 (client errors as 500: 404, 405, 415, missing parameter or part, 406 as 401), F4, F7, F8, F10; reset-password invalid token 409 without a documented contract (O1) |
| Data contract of updates | DEFECT | E2E-F5 (PUT without optional field fails on 19 resources) |
| Soft delete | DEFECT | E2E-F6 (deleted shipment readable) |
| Government files listing | DEFECT | E2E-F9 |
| Template publishing, missing stored objects | DEFECT (low) | E2E-F11, E2E-F12 (permanent cause retried as transient) |
| Observability | DEFECT | E2E-F2 (no Prometheus endpoint); ERROR noise from F1; health and info work |
| E-mail delivery (Microsoft Graph) | UNVERIFIED | external service; only validation and authorization were tested, no e-mail sent |
| Cloudflare R2 | UNVERIFIED | S3 mock used; real bucket, credentials, presigned URL host not tested |
| External API clients (DL-20) | UNVERIFIED | none in the workspace; B7 measures the effect on live data (OPDB-1) |
| Production infrastructure (TLS, proxy, firewall, multi-instance, load, backups) | UNVERIFIED | not inspected (out of authorization) |
| Residuals | DEFERRED | 21.3 list unchanged; risk "no RabbitMQ consumer-completion test" now covered at runtime by EV-R19-6/7 (disposable, working tree) |

**Verdict: NOT PRODUCTION-READY.** Mandatory gates remain (23.2), and the release needs the owner's disposition of the
verified defects E2E-F1..F12 (none is a Spec 011 regression; several are user-visible: F5, F6, F9, F1).

### 23.4 Files changed this session (nothing staged)
- Records (C-8): `evidence.md` (thirteenth-session section), `decisions.md` 27, this section, `session-handoff.md`
  (pointer banner), `commit-plan/commit-groups.md` (C-8 list: the 16 committable `e2e/` files), new folder `e2e/` (26 files;
  the 10 Python tools are ignored by `.gitignore`).
- Not touched: every build input (fingerprint unchanged), `pom.xml`, `BUG-REGISTRY.md`, `SECURITY-HANDOFF.md`,
  `EDMS-BUG-AUDIT.md`, specs 004/006/009/010, `.claude/`, `docs/`, the 15 X files, compose files, Dockerfiles.

### 23.5 Owner decisions requested
1. **OPDB-1** (operator action, not a decision): run `operator-handoff-db-status.md` A and B1-B7 on every non-disposable
   database and return the verbatim output.
2. **C-A** (owner action): commit the three BR-033 pins.
3. **Disposition of E2E-F1..F12.** Options: (A) fix all except F2 now in a new commit group after C-A (small, separate
   changes with tests; the full regression, PC-DRY rehearsal, B02-D5(a) and the Docker run are repeated); F2 needs a
   `pom.xml` dependency (`micrometer-registry-prometheus`) or a documentation correction - owner's choice; (B) release
   v1 with them as known issues and register them (BUG-REGISTRY is the owner's file); (C) fix only the user-visible
   ones (F1, F5, F6, F9) now and defer the rest. Recommendation: (A), because F5/F6/F9 are user-visible data and
   feature defects, F1 hides client errors as server errors in monitoring, and each fix is local; Spec 011 commit
   groups C-0..C-12 stay unchanged. F12 (and F11) also need a classification choice: treat a missing stored object as a
   permanent failure, and check the object at publish or readiness time.
4. **Smaller owner choices:** the reset-password invalid-token status (400 or keep 409, O1); whether EP-120/EP-128 stay
   unreachable for every seeded role (DL-12, as decided); `git add -f` for the 10 `e2e/tools/*.py` files (E2E-D8).

### 23.6 Closure status and checkpoint (2026-10-20, end of the thirteenth session)
**NOT CLOSED - OWNER AND OPERATOR ACTION REQUIRED.** All engineering work that can be done without the owner or an
operator is complete on fingerprint `744da248...1755`. **Next session:** recompute the fingerprint first; if it is not
`744da248...1755`, every EV-R18 run and EV-R19-4..17 are void for the new source.

## 24. Fourteenth and fifteenth sessions (2026-10-20/21): E2E-F1..F13 fixed and verified, checkpoint

Authority: the user's instructions of 2026-10-20 (option A, commit authorization, delegated decisions) and 2026-10-21
(resume, review changes, F13). Decisions: `decisions.md` 28. Evidence: `evidence.md` EV-R20-*. This section passes no gate.

### 24.1 Summary
- C-A committed (`5f54fab`). E2E-F1..F12 fixed in C-13; review R20 led to four further fixes and the new finding F13
  (government files reachable through another shipment), fixed too; review R21 approved with one change (blank
  `resetPolicy`), fixed. Every fix has a regression test; the defect-failing (red) evidence is: F1-F12 on a pre-fix copy (REPORTED, fourteenth session, logs lost), R20-1, R20-3 and F13 by mutants (EV-R20-23), R20-2 by the mutant run EV-R20-20.
- Final build-input fingerprint **`f5151217beba9600eab931d2673f11da4725c2d44fe13c22cccab103950da203`**: main suite
  279 / 2678 green (EV-R20-11), parked 11 / 125 (EV-R20-12), X-free rehearsal 279 / 2678 (EV-R20-13), B02-D5(a) with
  C-13 green (EV-R20-15), disposable Docker run **405 / 405 routes PASS, 0 failed requests** (EV-R20-16), OPDB-1
  script validated on a disposable database (EV-R20-17).
- Scratch loss on 2026-10-21 (EV-R20-10): evidence now lives in `D:\AlmanaraEDMS\spec011-evidence\` (outside the
  repository and the temp folder); `preF/` was rebuilt there and verified.

### 24.2 Release-gate matrix (supersedes 23.2)
| Gate | State | Missing prerequisites |
|---|---|---|
| OPDB-1 | **NOT DONE (operator)** | the user, as named operator, runs `opdb1/RUN-SHEET.md` on every in-scope non-disposable database (production; staging/UAT if any; `almanara_edms_dev` as applicable) and returns each output file with the four lines of RUN-SHEET section 5; the script itself is validated (EV-R20-17) |
| C-A | **DONE** | `5f54fabb69579d6892065563db7accab6618e9c7` |
| G-RELEASE | **FORMAL GATE NOT PASSED** | OPDB-1 evidence; the E2E-F1..F12 disposition is now done (option A, fixed and verified); manifest recorded at the gate run |
| PC-DRY | **FORMAL GATE NOT PASSED** (rehearsal green on the final source, EV-R20-13) | G-RELEASE |
| B02-D5 | **FORMAL GATE NOT PASSED** as a whole ((a) EV-R20-15) | (b)(ii) at commit time on the staged content |
| COMMIT-GATE | **FORMAL GATE NOT PASSED** | PC-DRY, B02-D5; the commit authorization of 2026-10-20 covers the groups in plan order once these pass |
| PC-VERIFY | **FORMAL GATE NOT PASSED** | COMMIT-GATE; the user's approval of the exact worktree operation (section 9 step 1 and 7: `git worktree add --detach <evidence>/pcv <SHA>` and its removal) |
| E2E-DOCKER (informative) | **RUN on the final working tree** (EV-R20-16) | rerun on the commit SHA at PC-VERIFY if commit-level runtime evidence is wanted |

### 24.3 Production-readiness changes (rows of 23.3 not listed are unchanged)
| Area | State | Evidence |
|---|---|---|
| Build, automated tests | VERIFIED (working tree) | EV-R20-11..13, EV-R20-15 |
| Dependency pins | VERIFIED (committed) | `5f54fab` |
| Validation and error responses | VERIFIED | E2E-F1, F4, F7, F8, F10, O1 fixed; JSON error bodies for any `Accept` (R20-1); EV-R20-16 |
| Data contract of updates | VERIFIED | F5 and `resetPolicy` (R20-3); guard EV-R20-5/7 |
| Soft delete | VERIFIED | F6; F13 deleted-file download |
| Government files | VERIFIED | F8, F9, F13 (shipment scoping) |
| Template publishing, missing objects | VERIFIED | F11, F12 (EV-R20-16 log check), R20-2 |
| Observability | VERIFIED (endpoint) | F2 `/actuator/prometheus` with `SYSTEM_METRICS_READ`; scraper token handling is an owner item (E2E-D11) |
| Authorization boundaries | VERIFIED | F3 fixed; 395 endpoints x personas (EV-R20-16) |
| Known residuals (recorded, not release-blocking by this work) | OPEN (owner) | decisions 28 E2E-D14 (storage writes inside DB transactions in government files; `handleResponseStatus` drops exception headers; `Instant.now()` in password reset; supplierCode / userStatus mapping choices) |

E-mail delivery (Graph), real Cloudflare R2, external API clients, production infrastructure, backup and restore stay
**UNVERIFIED** (23.3): they need sandbox or production credentials and the user's authorization.

**Verdict: NOT PRODUCTION-READY yet.** No verified defect remains open in the tested surface; the release waits on
OPDB-1 and the formal gates that follow it, and the external integrations above are unverified.

### 24.4 Checkpoint (end of the fifteenth session's autonomous work)
Next session: recompute the fingerprint with `{ find src -type f; echo pom.xml; ls docker-compose*.yml Dockerfile*; } |
LC_ALL=C sort` through `sha256sum`; if it is not `f5151217...da203`, EV-R20-11..17 are void for the new source. Then:
reconcile the OPDB-1 files the user returns (`EV-OPDB-*`), run the formal G-RELEASE / PC-DRY, stage and check each
group (B02-D5(b)(ii)) and commit in plan order C-0, C-1, C-2, C-3, C-4b, C-4, C-9, C-5, C-6, C-10, C-11, C-8, C-12, C-13
under the existing authorization, then PC-VERIFY after the user approves the worktree operation.

### 24.5 Sixteenth session (2026-10-21): verification of the handoff, gate preparation (appended)
- Baseline re-verified (EV-R20-18): fingerprint `f5151217...da203` unchanged; every EV-R20-11..17 log re-read.
- Review R22 (EV-R20-22) approved the last source change; its record findings were corrected; B02-D5(a) rerun with
  HEAD's `pom.xml` for C-0..C-11 (EV-R20-21); red evidence observed for R20-1, R20-2, R20-3, F13 (EV-R20-20, EV-R20-23).
- **Sixteenth-session delegated acceptance record** written on this fingerprint (`evidence.md`): the G-RELEASE task
  acceptance condition is met (AP-1, AP-4); it is not the owner's signature and is void on any build-input change.
- Gate tooling prepared and rehearsed: `gate_pcdry.sh` (formal PC-DRY, rehearsal PASS EV-R20-19),
  `opdb1_reconcile.py` (tested on real and tampered output), `plan_coverage.py` (305 / 305 paths). Criteria, OPDB-1
  handoff and the external verification list: `release-readiness.md` (new, C-8).
- Gate states unchanged from 24.2 except: G-RELEASE now misses only OPDB-1 (and the manifest recorded at the gate run).
- The 2026-10-21 instruction requires a **separate explicit authorization** before any staging or commit; the
  2026-10-20 commit authorization is not used until it is given.

### 24.6 Development database (2026-10-21, owner-authorized; decisions 29, evidence EV-DEV-*)
- `almanara_edms_dev` identified (container `edms-postgres`, volume `almanara-edms-master-data_postgres_data_dev`); OPDB-1
  DEV run read-only: at V25, clear. Migrated V25 -> V32 (approved chain, target 32 unchanged) after a verified backup; data
  unchanged; the dev app starts and validates the schema at V32. Dev containers stopped again.
- **V33 not applied** (DEV-D3): inconsistent with DEC-01/DEC-10; owner decision (a) keep parked or (b) reopen DEC-01.
- OPDB-1: DEV row done; production and any staging/UAT still need the named operator. Build inputs unchanged
  (fingerprint `f5151217...da203`): every EV-R20 result stays valid.

### 24.7 Seventeenth session (2026-10-21): inventory, OPDB-1, G-RELEASE, PC-DRY (decisions 30, evidence EV-R21-*)
| Gate | State | Missing prerequisites |
|---|---|---|
| OPDB-1 | **MET** for the owner's inventory (DEV only; PROD no, STAGING/UAT none exists) | a run on any database created later, before a v1 build starts on it |
| G-RELEASE | **PASS** (EV-R21-4) | - |
| PC-DRY | **PASS** (formal gate, EV-R21-5) | - |
| B02-D5 | (a) passed (EV-R20-21); (b)(ii) per group at commit time | staging, which needs the owner's authorization |
| COMMIT-GATE | **NOT PASSED** | the owner's separate explicit authorization naming the groups and their messages (no trailer) |
| PC-VERIFY | **NOT PASSED** | COMMIT-GATE; the owner's approval of the worktree add/remove |

Production deployment readiness: not verifiable (no infrastructure); classified in `release-readiness.md` 4.1.
Any build-input change voids EV-R21-5 and the delegated acceptance record.

### 24.8 Local commits (2026-10-21; evidence EV-R21-8, EV-R21-9)
| Gate | State | Missing prerequisites |
|---|---|---|
| COMMIT-GATE | **DONE for C-0..C-12** (13 local commits, `83f24d6`..`9ffca42`) | C-13: the owner's execution-plan section 11 exception for the `pom.xml` F2 hunk |
| PC-VERIFY | **NOT PASSED** (informative full suite on `9ffca42` green, EV-R21-9) | C-13 decision; the owner's approval of the worktree add/remove |
| Push | not authorized | the owner's decision after review |

### 24.9 C-13, section 7a and PC-VERIFY (2026-10-21; evidence EV-R21-10, EV-R21-11)
| Gate | State | Missing prerequisites |
|---|---|---|
| COMMIT-GATE | **DONE** (C-0..C-13; C-13 `ce57a6f` under the owner's section 11 exception for the `pom.xml` F2 hunk) | - |
| PC-VERIFY | **PASS** at `a135ff9` (EV-R21-11) | - |
| Push / release / deployment | not authorized | the owner's decisions; production readiness unverifiable without infrastructure (`release-readiness.md` 4.1) |

Residuals kept open: the C-0 shutdown-test evidence gap (the test does not prove the interrupt); owner items E2E-D11
(metrics scraper token handling) and E2E-D14.

## 25. Reconciliation (2026-10-31, appended; decisions §32, evidence EV-REC-*)

Sections 1-24 are unchanged. State against the committed baseline `8e7209c`:

| Gate or item | State | Record |
|---|---|---|
| COMMIT-GATE (C-0..C-13, §7a) | DONE (§24.9) | EV-R21-8, EV-R21-10 |
| PC-VERIFY | PASS at `a135ff9`, historical for that commit; later build-input changes listed; `8e7209c` (`pom.xml` only) has no targeted verification | EV-R21-11; REC-D15; EV-REC-8 |
| Push / release / deployment (§24.9 row) | Pushes recorded in roadmap §12: 2026-10-21 `eefc550` (authorized, RM-D3) and 2026-10-25 `8add10d..1f76839`, `1f76839..7b8ada1`, `7b8ada1..66a923b` (push events REPORTED, remote tips VERIFIED by `git ls-remote` at the time); 2026-10-30 publication: roadmap §14.6. This closes roadmap F1 as a record gap; it grants no future push. Release and deployment: **not authorized** | REC-D8 (d)/(e)/(g), (h)/(i) |
| §24.9 residual "C-0 shutdown-test evidence gap" | C-0 committed as `8449d19`; evidence row EV-REC-4; assertions target the interrupt path; passing execution RECORDED only. **Stays OPEN** until the owner accepts RECORDED execution | REC-D7 |
| E2E-D11 | DEFERRED / OPEN in Spec 013 | REC-D3 |
| E2E-D14 #1, #3-#6 | OPEN, non-blocking for Spec 011; #2 mapped to GF-01/GF-04 | REC-D6 |
| Go-Live blockers (not Spec 011 closure dependencies) | SEC-01, GF-01..GF-04 | REC-D10, REC-D11; `release-readiness.md` §6 |
| Spec 011 closure | **Not declared.** Recommendation for the owner | REC-D17 |

**Clarification (2026-10-31, owner decisions; decisions §33):** E2E-D14 #2 maps to GF-01 only; GF-04 is a separate
lifecycle relationship, not a direct mapping (REC-D22). C-0 stays RECORDED and the §24.9 proof question OPEN (REC-D19).
The `8e7209c` verification gap is accepted by the owner (REC-D20). Spec 011 closure: not ready (REC-D23).

**Clarification (2026-10-31, later owner decisions; decisions §34):** the §24.9 residual "C-0 shutdown-test evidence
gap" is **CLOSED** on existing retained Surefire reports, with no new test run (REC-D26, EV-REC-10; the WARN assertion's
evaluation is an accepted INFERENCE; these runs are not PC-VERIFY evidence). EV-BC-13 preservation is closed by the
accepted copy `D:\AlmanaraEDMS\spec011-evidence\baseline-closure-20261025\` and the count reconciliation (REC-D24,
REC-D25, EV-REC-9). Spec 011 closure: **not declared**; recommendation REC-D27 (replaces REC-D23).
