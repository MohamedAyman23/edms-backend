# Spec 015 — Evidence, design and decision register (revision 9, 2026-10-30)

Labels as in [spec.md](spec.md). Baseline `main` at `d472d05`. Revisions 1-5 were the draft and review cycle (design
review B1-B4, lock-order review, grammar-derived overlap rule, sanitizer alignment, V34, strict AC-10, decision status
inventory). Revision 6 records the owner's product rules of 2026-10-25, resolves every remaining D15 decision under
the owner's delegation, and records the implementation evidence. Revision 7 (records only) records the owner's
acceptances of 2026-10-28 for D15-07 (U11), D15-14 (scope), D15-15 and D15-16, and the Java 21 hold of D15-17.
Revision 8 (2026-10-29) corrects the JDK statement of D15-17, records the owner's decisions of 2026-10-29 (the
Amazon Corretto 21 gate and its scope with the `*IT` exclusion, D15-17; the follow-up condition of D15-19; the
mandatory real HTTP E2E, D15-21) and their results: every closure gate passed and Spec 015 is closed.
Revision 9 (2026-10-30, records only) clarifies D15-17 and D15-21: the 2026-10-29 results bind to the historical
tree C1; the owner's instruction of 2026-10-30 requires a Java 21 build officially fixing CVE-2026-91403 and
CVE-2026-114820, and no such runtime is available, so D15-17 is OPEN for the committed tree.
Nothing here was run against a persistent database.

## 1. Evidence (VERIFIED by source read at the baseline, or by a test run in this session)

### 1.1 Numbering model
- `numbering_configurations` (V1, V14): `prefix VARCHAR(10) NOT NULL`, `suffix VARCHAR(10)`, `sequence_start`,
  `current_sequence`, `padding`, `reset_policy`, `is_active`, unique `document_type_id`, `current_period VARCHAR(7)`.
- **U15 closed.** `NumberingConfiguration.formatNumber` (lines 60-72, read in full): `prefix`, then `suffix` when not
  blank, then `yy` (YEARLY) or `yyMM` (MONTHLY) from the issue date, then `String.format("%0" + padding + "d")`. So a
  COMPACT number is its stem followed only by digits; the grammar of §2.4 holds as derived.
- Before Spec 015, `NEXT_SEQUENCE_SQL` restarted whenever the stored period was *distinct* from the requested one (B3)
  and returned only the sequence; `generateNextNumber` formatted with the unlocked pre-read (B4) and audited its stale
  counter. `createConfiguration` neither locked nor trimmed. `requireIssuedSeriesUnchanged` used `current_sequence > 0`
  only, unlike `hasIssuedNumbers`.
- `GeneratedDocumentService.create` accepted any caller-supplied number (`@Size(max = 50)`) after an
  `existsByDocumentNumber` check; `documentNumber` is ignored on update (immutable).
- Isolation: no isolation level is configured anywhere; the test database reports `transaction_isolation = read
  committed` (`NumberingSequencePostgresTest`).
- `generated_documents.document_number` is `UNIQUE` with the PostgreSQL default name
  `generated_documents_document_number_key` (verified in `pg_constraint`). Before Spec 015 its violation fell through
  `GlobalExceptionHandler.handleDataIntegrity` to **400** "Data integrity constraint violated".
- Hibernate 7 honours the `org.hibernate.query.native.spaces` hint on native queries
  (`NativeQueryImpl.applySynchronizeSpacesHint`); evidenced end-to-end by the AC-10a race tests (§5, U14).

### 1.2 Files and downloads
- Engine output: `.pdf`, `.xlsx`, `.docx`; the stored readable name was `{sanitized type name}_{number}{ext}`; storage
  keys are `{prefix}/{sanitized name}_{uuid}{ext}`. Regenerate stores `sanitizeComponent(number, "document", 100)
  + "." + ext` under `generated/{folder}/{type-code}`. The download sent the key basename; presigned URLs carried no
  response overrides. E-mail attachments copied the stored `fileName`.

### 1.3 Migrations
- V1-V32 on the classpath; a parked `V33__create_bulk_generation_ledger.sql` exists under
  `specs/012-bulk-generation-ledger/parked-c7/` (not on the classpath, untouched). Constitution line 14: number above
  every existing version, so Spec 015 uses **V34** and leaves 33 unused.
- `out-of-order=false`, `validate-on-migrate=true`, default `*:future`; no target pin.
- `FlywayTargetPostgresTest` migrates a **freshly created database per case** (`CREATE DATABASE` per test, VERIFIED),
  so its "no V33 row" assertion stays valid with V34.

## 2. Design (implemented)

### 2.1 Schema — V34
`number_format VARCHAR(20) NOT NULL DEFAULT 'COMPACT'`, `CHECK (number_format IN ('COMPACT','DASHED'))`, partial
unique index `uk_numbering_dashed_code` on `upper(prefix)` where DASHED. The entity field defaults to COMPACT.

### 2.2 Allocation
One statement per counter step: `UPDATE … RETURNING current_sequence, current_period, prefix, suffix, padding,
reset_policy, number_format, requested period`. It receives both `:year` and `:month` and chooses `R` by the row's own
reset policy, so a policy change committed between the pre-read and the lock cannot mismatch the period shape. Period
rule: `S IS NULL OR S <C R` → restart at `sequence_start`, store `R`; otherwise `GREATEST(current_sequence + 1,
sequence_start)` in `S`. Formatting uses only the returned row. Then: while the number is registered
(`EXISTS … generated_documents WHERE document_number = ?`), run the statement again (same row lock, same transaction).

### 2.3 Manual numbers
1. Trim; character rule (400).
2. Read every configuration's scheme with native SQL (no managed entity can be stale).
3. Candidates = own configuration + every configuration whose `matchesNumber` is true.
4. `SELECT … WHERE id IN (…) ORDER BY id FOR UPDATE`; validate against the own scheme read under the lock (400).
5. The caller checks `existsByDocumentNumber` (409) and inserts the document; that row is the reservation.

### 2.4 Overlap rule (grammar-derived)
A COMPACT number is `P` followed only by digits (U15 closed). A DASHED number with code `K` is `K-` + period and
separators + digits. They can be equal only if `upper(P) = upper(K) + "-" + R` with `R` a possible start of the DASHED
remainder through its last separator:

| DASHED reset policy of `K` | Refused when `R` matches |
|---|---|
| NEVER | `^[0-9]*$` |
| YEARLY | `^[0-9]{4}-[0-9]*$` |
| MONTHLY | `^[0-9]{4}(0[1-9]\|1[0-2])-[0-9]*$` |

Two DASHED configurations overlap exactly when their codes are equal (case-insensitive). Deliberate over-restrictions
(decided, D15-03): every year and month counts as reachable, paddings are not modelled (e.g. NEVER `CI`/5 beside
COMPACT `CI-0`/6 is refused although it cannot collide), and comparison is case-insensitive (look-alike numbers make
look-alike filenames on case-insensitive filesystems).

| COMPACT stem `P` | NEVER `CI` | YEARLY `CI` | MONTHLY `CI` | Collision example |
|---|---|---|---|---|
| `CI-202610-` | allow | allow | refuse | `CI-202610-00001` |
| `CI-`, `CI`+`-`, `C`+`I-` | refuse | allow | allow | `CI-100000` |
| `CI-2026-`, `CI-2026-0` | allow | refuse | allow | `CI-2026-00001` (`CI-2026-0` with COMPACT padding 4) |
| `CI-2026` | refuse | allow | allow | `CI-202600001` |
| `CI-202613-`, `CI-EXP`, `CI-A`, `CI`, `CIX`, `CI2` | allow | allow | allow | — |
| `ci-` | refuse | allow | allow | none in the database (case over-restriction) |

`NumberingSchemeRulesTest` checks every row in both directions, reproduces the stated collisions with the real
formatters, and asserts that no allowed pair produces an equal number over a grid of sequences, paddings, periods and
both COMPACT and DASHED policies.

### 2.5 Serialization and lock order
- Scheme writes: advisory lock (exclusive) → configuration row → entity changes → save. The lock query declares
  query space `numbering_configurations`, so it does not flush a dirty `document_types` row; the configuration lock
  query (JPQL) touches only that table too. Native checks after the configuration lock may flush the document type,
  which is the required order.
- Allocation: configuration row → shipment → insert (KEY SHARE on `document_types`).
- Manual: configuration rows in id order → shipment → insert.
- No path takes the scheme lock after a configuration row lock; the manual and allocation paths never take it. The
  shipment-defaults lock is never combined with a numbering lock.

### 2.6 Skipping versus "skip on collision"
Allocation skips a number only after an explicit `EXISTS` check under its row lock. It never catches a database
error to retry. A unique violation can still occur when the competing insert is not serialized by a common
configuration lock (a manual number for a type without configuration, raced by another such request); it surfaces as
409 and the transaction rolls back; a retry succeeds or skips.

### 2.7 Format changes
An unissued series may change any scheme field, including the format; an issued one may not. Existing documents
keep their numbers; numbers already registered in the new scheme's shape are skipped by allocation. The overlap rule
prevents two live series from competing for the same numbers.

### 2.8 Filenames
`GeneratedDocumentFileNames` derives `{sanitized number}.{ext}` and the content type (spec FR-F02-F04). The engine
stores that name (FR-F06), the download, presigned URL, e-mail queue and Graph attachment use it, and the API adds
`downloadFileName`.

### 2.9 Future SaaS (constraint, not implemented)
Tenant-neutral as written: the formatter, the overlap grammar, skipping, the manual rules, filenames, storage keys and
the lock order. To become per-tenant later: the `UNIQUE` on `document_number` → (tenant, number); the overlap scan and
the manual-number scan → same-tenant configurations; `uk_numbering_dashed_code` → (tenant, `upper(prefix)`); the
scheme-lock key → derived per tenant; `document_types.code` uniqueness and the generate endpoint keyed by it. Nothing
in Spec 015 assumes that two tenants cannot share a visible number.

### 2.10 Rollout and rollback
V34 and the code deploy together, in a separately authorized step; the rules are D15-14 and plan §4. No undo
script: a schema rollback is not supported, so recovery from a failed release is a binary rollback or a forward fix.

Binary rollback to HEAD `d472d05` on a V34 database (2026-10-27):
- VERIFIED by the isolated rehearsal ([evidence/rollback-rehearsal-20261027/](evidence/rollback-rehearsal-20261027/),
  JDK 25, not Java 21): with HEAD's settings Flyway classifies V34 as `FUTURE_SUCCESS`, validation passes and nothing
  is migrated; the HEAD build starts in the prod and default profiles (the default profile runs `ddl-auto=validate`)
  and allocates one COMPACT number in each.
- RECORDED (not in the retained files): rows the HEAD build inserts get `number_format = COMPACT` from the column
  default; the rehearsal containers were removed afterwards.
- INFERENCE (from HEAD's source, not executed), the risks the rehearsal did not cover:
  - R1: HEAD formats a DASHED configuration as COMPACT; a DASHED `CI` beside a COMPACT `CI` (allowed by §2.4) would
    then produce equal numbers, failing on the unique index and blocking the series;
  - R2: HEAD's allocation does not skip registered numbers, so a manual number reserved ahead of a sequence blocks
    that series when the counter reaches it;
  - R3: HEAD restarts a period whenever the stored period differs from the requested one, so a stored period later
    than the clock can make it reissue numbers already used.
- UNKNOWN: the rehearsal's behavior on Java 21 (the full suite passed on Amazon Corretto 21 on 2026-10-29, D15-17,
  but the rehearsal was not repeated); which build is "previous" in a real deployment (D15-18).
- Scope (D15-14, owner, 2026-10-28): REPORTED by the owner, not re-checked: there is no existing production
  deployment, no legacy document number and no legacy generated file. R1-R3 and the legacy-filename compatibility of
  D15-11 therefore apply from the second release onward. The first deployment keeps its recovery requirements
  (backup, no mixed versions, forward fix; plan §4). This narrows when the risks apply; it does not eliminate them.
Do not run old and new versions together.

## 3. Decisions

Status: **DECIDED (owner)** = the owner's rule of 2026-10-25, the owner's closure policy of 2026-10-27 (D15-14 to
D15-21), the owner's acceptances of 2026-10-28, the owner's decisions of 2026-10-29 (D15-17, D15-19, D15-21), or an earlier
owner instruction; **DECIDED (delegated)** =
resolved under the owner's instruction to use "the simplest safe behavior consistent with the current architecture",
open to owner revision.

| ID | Decision | Status | Outcome and rationale |
|---|---|---|---|
| D15-01 | Default format for new configurations | DECIDED (delegated) | Opt-in: an omitted format is COMPACT. Existing clients and tests keep their behavior; a default switch would be a separate change. |
| D15-02 | Unissued existing configurations | DECIDED (delegated) | Explicit update per configuration; no data-changing migration. |
| D15-03 | Code rule, overlap scope, case | DECIDED (delegated) | `^[A-Z][A-Z0-9]{1,9}$`; the §2.4 rule against every non-purged configuration, both directions, on every scheme write; case-insensitive; every period reachable. |
| D15-04 | Manual document numbers | DECIDED (owner) | Allowed when valid under the type's configuration and not already registered; reserved by its document on acceptance; automatic allocation skips registered numbers; duplicates are 409, at the database level too. Replaces the earlier "refuse future numbers" options. |
| D15-05 | Standalone allocation endpoint | DECIDED (delegated) | Kept unchanged (authority `DOCUMENT_GENERATE`); it issues a number without a document, which may be used once by a manual create; it can no longer move the period back and it skips registered numbers. |
| D15-06 | Presigned URL filename | DECIDED (delegated) | Presigned document URLs carry `response-content-disposition` / `response-content-type` with the derived name and type. R2 support of the overrides is NOT VERIFIED (U4); if R2 ignores them, the URL still works with the key's name. |
| D15-07 | Document code per type | DECIDED (delegated); U11 deferral ACCEPTED (owner, 2026-10-28) | No forced equality with `document_types.code`. The code table (e.g. `PI`, `CI`, `PL`, `COO`, `SI`) is configuration data the owner enters per type; not needed for the implementation. 2026-10-28: the owner accepted deferring the document-code check (U11) to configuration time. No code list is approved and none is invented or implied here; the examples are not approved codes. |
| D15-08 | Dev database issued series | DECIDED (delegated) | Stay COMPACT; never renumbered. |
| D15-09 | Migration number | DECIDED (owner) | V34; version 33 unused. Selecting the number does not authorize applying it to any database. |
| D15-10 | Switching an issued COMPACT series to DASHED | DECIDED (owner) | Not in Spec 015 (Spec 010 FR-005; preserve issued series). An issued type reaches the target format through a new document type or an unissued configuration. |
| D15-11 | Filename consistency | DECIDED (delegated) | One derived name on every surface (download, presigned URL, new e-mail attachments, Graph attachments, `downloadFileName`); new generations store it as `fileName`; legacy `fileName` values and queued e-mail snapshots are left as they are. |
| D15-12 | Requested period older than stored; clock source | DECIDED (delegated) | Option A: allocate in the later of the two; the stored period never moves back; the injected `Clock` stays the source (constitution IV); a WARN names the difference. Option B would fail requests at boundaries; option C conflicts with constitution IV. |
| D15-13 | Failure policy for the type-update vs allocation race | DECIDED (delegated) | Strict: no deadlock, lock timeout or race-caused 409 is acceptable; the race tests pass under that criterion. |
| D15-14 | Rollout and binary-rollback policy | DECIDED (owner) | Back up the database before deploying; stop every old instance before deploying; run COMPACT-only for a 7-day soak; no manual numbers ahead of a sequence during the soak (R2 in §2.10); the first DASHED configuration is the point of no return for a binary rollback (R1), after which only forward fixes apply; host clock synchronization is required (R3). Scope clarification ACCEPTED (owner, 2026-10-28): the binary-rollback and legacy-filename compatibility risks apply from the second release onward, because the owner reports no existing production deployment, no legacy document numbers and no legacy generated files (§2.10). The first-deployment recovery requirements above stay in force; not every rollback risk is eliminated. |
| D15-15 | Client compatibility (U3, U10, U13) | DECIDED (owner): ACCEPTED 2026-10-28 | Document the available client inventory and the residual risk (§5, U3 row). 2026-10-28: the owner accepted that clients must follow `docs/api/documents.md`. This is a written risk acceptance; it does not establish that an external frontend exists, has been found or has been inspected. |
| D15-16 | R2 presigned overrides (U4; refines D15-06) | DECIDED (owner): rollout gate, ACCEPTED 2026-10-28 | One presigned GET against a non-production R2 bucket before the first production use of presigned URLs. Not performed (no R2 access authorized). If it cannot be run, or R2 rejects the parameters, the gate stays open and the next authorized action is proposed; no hotfix is implemented under this decision. 2026-10-28: the owner accepted keeping this check as a rollout gate (plan §4 step 3), not a closure condition. R2 integration has NOT passed. |
| D15-17 | Java 21 verification | DECIDED (owner): gate **PASSED 2026-10-29** | **Correction (2026-10-29):** the earlier statement that the full suite ran on JDK 25.0.4 only is withdrawn. The JDK that produced the 2732-test run of 2026-10-27 (plan §3) is UNKNOWN; its retained summary names no JDK. RECORDED (read 2026-10-29; not retained in `evidence/`): the 289 Surefire XML reports in the ignored `target/surefire-reports`, written 2026-10-27 16:00-16:16 (the run finished 16:16:45), all record `java.vendor` Oracle Corporation and `java.version` 21.0.10. INFERENCE from the timestamps only, not established: they are that run's reports. **Historical context (2026-10-28):** the owner decided not to run the Spec 015 suite on Oracle JDK 21.0.10 for now, pending an authoritative security assessment of the Java SE 21 advisories recorded in the project handoff (§7, EV-BC-12); that hold is unchanged and Oracle JDK 21.0.10 was not used on 2026-10-29. **Acceptance gate (owner, 2026-10-29):** the agreed suite passes on Amazon Corretto 21 in an isolated environment with 0 failures, 0 errors and 0 skipped; `LibreOfficeExternalImageContainerTest` executes and passes (a skipped or absent class does not satisfy it); the JDK identity is retained; the final tree, including the D15-21 E2E test, is tested. **Agreed scope:** `mvn test` in the configuration of the 2732-test run, container-backed tests included. **`*IT` exclusion:** the `*IT` classes are outside the gate. They execute 0 tests without `EDMS_TEST_JDBC_URL`, so `*IT` coverage was **not exercised**; their exclusion does **not** mean they passed; including them requires a separate owner decision and authorization of the isolated test environment they need. **Result (VERIFIED, plan §3 "Closure verification", [evidence/corretto21-20261029/](evidence/corretto21-20261029/)):** 2734 tests, 0 failures, 0 errors, 0 skipped, on Amazon Corretto 21.0.13.0.11 (all 290 Surefire reports record Amazon.com Inc. 21.0.13); `LibreOfficeExternalImageContainerTest` 3/3 and the E2E 2/2 executed and passed; all 11 `*IT` classes executed 0 tests. The tested `src/` tree, `pom.xml`, Compose files and Dockerfiles match the repository's (VERIFIED, `tree-binding.txt`, `tree-binding-extra.txt`). Environment: an isolated copy of the working tree on this workstation with a process-local `JAVA_HOME`; the JDK's 490 files were re-checked against the manifest of its download (VERIFIED), whose SHA-256 check and GPG verification by an earlier session are RECORDED; that nothing was installed and no Java or Docker configuration changed is RECORDED. It is not a separate machine or VM; treating it as the "isolated environment" of the owner's instruction is this session's reading, not a separate owner statement. Option A (16 classes, 251 tests, 2026-10-29) stays RECORDED partial evidence. **Clarification (2026-10-30):** the PASSED result above is historical and binds to the tree C1 (`tree-binding.txt`). The committed tree differs from C1 in test code and a `pom.xml` comment only (plan §3 "Current tree"), so C1's pass does not prove it. **Owner instruction (2026-10-30):** keep the Java 21 configuration unchanged, install no Oracle JDK, change no Java or Docker configuration, and wait for a free Java 21 distribution or build that officially fixes CVE-2026-91403 and CVE-2026-114820; Oracle JDK 21.0.10 runs do not close this gate. Amazon Corretto 21.0.13.0.11 (`JAVA_VERSION_DATE` 2026-10-20) predates both vendor fixes recorded in Spec 011 EV-BC-12 (2026-10-21, 2026-10-24), and no vendor statement that it fixes either CVE was found (INFERENCE from dates; checked 2026-10-30), so it is not eligible. Oracle JDK 21.0.10 runs of the intermediate trees (2026-10-29) are external historical evidence only. A full suite of the current tree on that Corretto build passed on 2026-10-30 (2823 tests, 0 failures, errors or skips, all 12 `*IT` classes executed; VERIFIED, plan §3) and is **non-qualifying**. **Status for the committed tree: OPEN, BLOCKED on an eligible runtime.** Closes when the agreed suite passes on an eligible Java 21 build with the acceptance conditions above. |
| D15-18 | Deployment target and previous build | DECIDED (owner) | REPORTED: no production, staging or UAT target is confirmed (owner statement of 2026-10-21, not re-checked). Before any rollout, the target and the previous build (commit or image) must be identified, and the target audited read-only with [evidence/opdb015-readonly.sql](evidence/opdb015-readonly.sql). |
| D15-19 | Generated documentation | DECIDED (owner) | The generator is not identified in the repository records: the generated files name only their method ("by reading the source and by migrating a disposable Testcontainers PostgreSQL 16 database to V32"). `docs/requirements/api-catalogue.md`, `data-model.md` and `validation-rules.md` are known-stale for Spec 015 as of 2026-10-27 and are not hand-edited; regenerate them when the generator is available. 2026-10-29 (owner): the three files may remain stale for Spec 015 closure only if a follow-up is recorded. VERIFIED 2026-10-29: the follow-up is row F17 of roadmap §8.3 ("Known stale records — follow-ups"), added as a one-row change; it names the three files, the unidentified generator and the condition for regenerating them. The generator remains UNKNOWN; no current evidence identifies it. The files are not hand-edited. |
| D15-20 | Evidence labels | DECIDED (owner) | One vocabulary for the three records: VERIFIED, RECORDED, REPORTED, INFERENCE, UNKNOWN, defined in spec.md "Labels". |
| D15-21 | Closure rule | DECIDED (owner) | Spec 015 closes when the required records, verifications and owner decisions are complete or explicitly accepted in writing. Deployment-specific checks (target audit, backup, soak, first DASHED configuration, time-zone data on the image) stay in the plan §4 rollout checklist until a target exists. Spec 015 is not closed as of 2026-10-27. 2026-10-28: still **not closed**; after the acceptances of D15-07, D15-14, D15-15 and D15-16, the open closure gate is Java 21 verification (D15-17). The U4 (R2) check stays in the rollout checklist. 2026-10-29 (owner): a real HTTP create-to-download E2E is a mandatory closure gate, part of this rule; acceptance criteria and result in plan §4 step 7 and §3 ("Closure verification"). It PASSED on 2026-10-29 (`GenerateToDownloadE2ePostgresTest`) with local file storage, which does not verify R2 (U4, D15-16). **Spec 015 is CLOSED on 2026-10-29:** D15-17 passed, the E2E passed, and the D15-19 follow-up is recorded (roadmap §8.3 F17). Closure does not establish R2 behavior, a deployment target or deployment readiness: U4, U8, U9, U11 and the plan §4 rollout steps stay open as rollout gates. **Clarification (2026-10-30):** the closure of 2026-10-29 is a historical record bound to the tree C1 and is preserved as written. For the committed tree the D15-17 gate is OPEN (see D15-17); the E2E closure gate was re-run with the current, three-test `GenerateToDownloadE2ePostgresTest` only in the non-qualifying current-tree suite (plan §3 "Current tree"). Spec 015 is therefore **closed for C1, with the Java 21 gate open for the committed tree**; this changes no requirement or design. |

## 4. Related findings outside scope (unchanged)
- COMPACT-vs-COMPACT overlaps remain possible (`A`/6 and `A0`/5 both format `A000001`); with skipping they no longer
  stick a series, but two such series share one number space.
- `ShipmentService.generateShipmentNumber` and `SequenceNumberService` use the server default zone.
- `docs/api/documents.md` lists numbering-configuration authorities as `DOCUMENT_*`; the controller uses
  `DOCUMENT_TYPE_*`.

## 5. Unknowns and verification gates

| ID | Item | Status |
|---|---|---|
| U1 | Dev database: issued series | VERIFIED for the DEV database only, by the read-only audit of 2026-10-27 (plan §3, "Authorized verification"; [evidence/opdb015-DEV-summary.md](evidence/opdb015-DEV-summary.md), N1). At least one configuration has issued numbers and the others are unissued; the per-configuration values are in the raw audit only, which is kept outside Git. No other database was checked. |
| U2 | Dev database: duplicate prefixes | VERIFIED for `almanara_edms_dev` only (same audit, N2-N4). No configurations share a stem (case-insensitive), no prefix or suffix has surrounding blanks, and there are no COMPACT-vs-COMPACT overlaps. No other database was checked. |
| U11 | Existing stems overlapping a planned DASHED code | **NOT VERIFIED; deferred to configuration time (D15-07, owner, 2026-10-28).** Run the check below with the codes when they are configured, before the first DASHED configuration (plan §4 step 6). D15-07 has no approved code list (none found in the repository records on 2026-10-27). The 2026-10-27 audit ran with an empty `codes` value, so N5 and R1 returned 0 rows by construction and N5b did not run (it needs the V34 column, absent on the DEV database); this does not verify them. Owner input needed: for each document type that should use DASHED, its code (`^[A-Z][A-Z0-9]{1,9}$`), reset policy and padding (standard MONTHLY, 5), and whether the issued DEV type stays COMPACT or gets a new document type (D15-10). Closes when the owner approves the codes and the same script is rerun with them. INFERENCE from §2.4 and the raw DEV audit (not committed; [evidence/opdb015-DEV-summary.md](evidence/opdb015-DEV-summary.md)): the existing unissued DEV stems would refuse an equal DASHED code only under a NEVER reset policy; not tested. V34 and the overlap rule do not depend on U11, but a planned DASHED code may be refused if an existing stem overlaps it. |
| U3, U10, U13 | Client use of manual numbers, reserve-then-create, `fileName` | NOT VERIFIED; risk ACCEPTED (D15-15, owner, 2026-10-28): clients must follow `docs/api/documents.md`. No external frontend has been found or inspected. Available inventory, checked 2026-10-27: the repository tracks no JS/TS/HTML or HTTP client code. It does track a Postman collection and environment template (`specs/011-shipment-document-auto-generation/e2e/edms-e2e.postman_collection.json`, `…environment.template.json`); the collection calls `/download` and presigned URLs, and a text search found no assertions on `Content-Disposition`, file names or document numbers (VERIFIED by search; the correction of the 2026-10-26 statement "no … Postman files"). `OpenApiConfig` publishes the API description (springdoc is disabled in the prod profile); whether anyone generated a client from it is UNKNOWN. Outside the repository, the owner's local workspace folder holds this repository, an E2E preparation folder (an env file, a logging override and a template), the Spec 011 evidence folder, the 2026-10-25 untracked-path backup and an archive, whose contents were not opened (UNKNOWN); no frontend repository was found (local folder names generalised for publication, 2026-10-30). The inventory is therefore partial: external clients are UNKNOWN, and the residual risk is that a client sending manual numbers outside the new rules, or relying on the old download file name, sees a 400 or a new name. `docs/api` lists the endpoints but no client behavior. In-repo consumers of `fileName` are server-side only (regenerate audit text, e-mail snapshot and delivery, `ShipmentMapper`). New: manual numbers with characters outside `[A-Za-z0-9._/-]`, or not producible by the type's configuration, are now 400. |
| U4 | R2 / S3-mock behavior of presigned response overrides | NOT VERIFIED; the URL's parameters are VERIFIED offline (`PresignedDownloadUrlTest`). No S3-compatible test infrastructure exists (Testcontainers core, JUnit and PostgreSQL modules only; no MinIO/LocalStack/S3Mock dependency, image or compose service), and an S3-compatible substitute would not prove R2 behavior. Verification needs an authorized check against a non-production R2 bucket. Rollout gate (D15-16, accepted 2026-10-28): open until that check runs before the first production use. |
| U5, U8 | Older version against V34; deployment topology and clocks | U5 partly VERIFIED: HEAD `d472d05` starts on a V34 database (prod and default profiles) and allocates one COMPACT number, on JDK 25 ([evidence/rollback-rehearsal-20261027/](evidence/rollback-rehearsal-20261027/); §2.10). The R1-R3 risks are INFERENCE and handled by the D15-14 rules; the rehearsal on Java 21 is UNKNOWN (not repeated after the 2026-10-29 Corretto 21 suite). U8 NOT VERIFIED: the deployment topology, the previous build and the host clocks are UNKNOWN (D15-14, D15-18). |
| U6 | Exact `Content-Disposition` header | VERIFIED: `attachment; filename="{name}"` (`GeneratedDocumentStorageProtectionTest`). |
| U9 | Quality of stored MIME types | NOT VERIFIED; the fallback chain never fails (tested with malformed, wildcard and NULL values). |
| U12 | Version-33 rows in persistent databases | VERIFIED for the DEV database only, by the read-only audit of 2026-10-27 (plan §3; [evidence/opdb015-DEV-summary.md](evidence/opdb015-DEV-summary.md), F1-F5 and O1-O2). The highest applied version is 32; there is no history row for version 33 or above, no failed row, no V34 objects and no `bulk_generation_*` tables. No other database was checked: per the owner's statement of 2026-10-21 none exists, which was not re-checked. |
| U14 | Lock order of scheme-writing paths | Race evidence PASSED: AC-10a both interleavings (no `40P01`/`55P03`), scheme-lock serialization of overlapping creates, existing Spec 010 races. A statement-order capture (SQL listing) was **not** built; the order itself is evidenced only through these race outcomes. The S-1 race (configuration moved to a type whose code changes concurrently) PASSED (`DocumentNumberReservationPostgresTest`). |
| U15 | COMPACT grammar | VERIFIED (source read, §1.1) and corroborated by the overlap property test. |
| U16 | Lock order of the manual path | Race evidence PASSED: manual vs automatic both interleavings, manual vs manual, manual in another series' shape. No statement-order capture (as U14). |
