# Feature: Document numbering and download filename standards

**Status (2026-10-29)**: revision 7, **CLOSED** (D15-21). The owner approved the core product rules on 2026-10-25 (manual reservation,
automatic skipping, format changes, numbering scope) and delegated the remaining D15 decisions to "the simplest safe
behavior consistent with the current architecture"; every D15 decision is now DECIDED ([decisions.md](decisions.md)
§3). The design was implemented in the working tree and committed on 2026-10-30 (production code unchanged since
the C1 tree tested on 2026-10-29). The migration V34 has been applied
only to disposable databases (Testcontainers, and the throwaway containers of the 2026-10-27 dry runs and rollback
rehearsal), never to a persistent one. Revision history: revisions 1-5 were the
draft and review cycle; revision 6 replaces the open D15-04 options with the approved manual-number rules.
Revision 7 (2026-10-29) records the closure gates and their results; the requirements are unchanged.
2026-10-28 (records only): the owner accepted D15-07 (U11 deferred to configuration time), the D15-14 scope
clarification, D15-15 (clients follow `docs/api/documents.md`) and D15-16 (R2 check as a rollout gate); Java 21
verification stays open (D15-17).
2026-10-29: D15-17 corrected (the JDK of the 2732-test run is UNKNOWN) and passed (the agreed suite on Amazon
Corretto 21: 2734 tests, 0 failures, errors or skips; the `*IT` classes are outside the gate and their coverage
was not exercised); the mandatory real HTTP create-to-download E2E passed with local storage (D15-21; not R2);
the stale generated documentation has its recorded follow-up (D15-19, roadmap §8.3 F17). Spec 015 is closed.
2026-10-30 (records only; requirements unchanged): that closure binds to the historical tree C1. The committed tree
differs from C1 in test code and a `pom.xml` comment only; its full suite passed on 2026-10-30 on a runtime that is
not eligible under the owner's instruction of that day (Java 21 build officially fixing CVE-2026-91403 and
CVE-2026-114820), so **D15-17 is OPEN for the committed tree** (decisions D15-17, D15-21; plan §3 "Current tree").
Phases, tests, results and rollout: [plan.md](plan.md).

**Baseline**: `main` at `d472d05`. 32 protected untracked paths are out of scope and untouched.

## Labels

These definitions apply to all three Spec 015 records (spec, plan, decisions; D15-20, 2026-10-27).

- **VERIFIED**: read in the source, established by a test that was run and passed (named in plan §2-§3), or shown
  by a retained file in [evidence/](evidence/) (checked by `evidence/SHA256SUMS.txt`).
- **RECORDED**: observed in a session's command output that was not retained as an evidence file.
- **REPORTED**: stated in an earlier session or by the owner, and not re-checked since.
- **INFERENCE**: reasoned from source, configuration or documented tool behavior, but not executed.
- **UNKNOWN**: no evidence either way.

Status words for gates: **NOT VERIFIED** and **NOT RUN** mean the check has no evidence yet, so its facts are
UNKNOWN; **PASSED** means a named test ran and passed (VERIFIED).

## Terminology

- **Numbering scope**: the set of documents within which a document number is unique and the set of configurations
  that can collide. Today: the whole installation (one database, one `UNIQUE` constraint). Future SaaS: one tenant.
  Every rule below is stated per numbering scope; nothing in this spec adds tenant schema (§2, non-goals).
- **Document code** (`{DOCUMENT_CODE}`): the `prefix` of a `DASHED` configuration, e.g. `CI`. Independent of the
  document-type code (`document_types.code`); they need not be equal (D15-07).
- **Scheme**: prefix, suffix, number format, padding, sequence start and reset policy of one configuration.
- **Issued series**: `current_sequence > 0 OR current_period IS NOT NULL` (`NumberingConfigurationRepository.hasIssuedNumbers`).
- **COMPACT stem** `P`: the prefix followed by the suffix when it is not blank (`NumberingConfiguration.stem()`).
- **Registered number**: the `document_number` of any document row, active or soft-deleted. A document row is the
  reservation of its number: once inserted (and committed), no allocation can issue that number again.

## 1. Problem

1. Numbers were not business-readable: the only format was prefix + suffix + period marker + padded sequence without
   separators (VERIFIED, `NumberingConfiguration.formatNumber`: monthly `PRE2610000007`). The target
   `CI-202610-00001` could not be configured.
2. Downloads exposed internals: the direct download sent the storage-key basename with a random UUID, concatenated
   into the header without encoding (VERIFIED, `GeneratedDocumentController.download`).
3. Allocation races (VERIFIED code paths): the stored period could move backwards at a month boundary (B3), and the
   number was formatted from a configuration read before the row lock (B4).
4. A manual number equal to a future automatic number blocked the series: every later allocation of that number
   failed the duplicate check and rolled back (stuck series).

## 2. Goals and non-goals

Goals:
- G1. Document numbers `{DOCUMENT_CODE}-{YYYYMM}-{SEQUENCE}`, e.g. `CI-202610-00001`: monthly reset in
  `Africa/Cairo`, at least five digits, an independent sequence per document type, unique within the numbering scope.
- G2. User-facing filename `{documentNumber}.{extension}`, e.g. `CI-202610-00001.xlsx`, on every download surface.
- G3. Every issued series and every issued number stays exactly as it is.
- G4. Manual numbers are allowed when valid; they are reserved on acceptance, and automatic allocation skips them.

Non-goals:
- Renumbering documents, or switching an issued series to another format (Spec 010 FR-005 stays; D15-10).
- Tenant infrastructure or tenant columns. Future constraint only: numbering configurations, sequence state, the
  overlap rule, the DASHED code index and document-number uniqueness must become per-tenant, so that two tenants can
  issue the same visible number and one tenant never affects another's sequence or configuration. The single
  scheme-lock key would then be derived per tenant (today it is correct, only coarser than needed).
- Shipment numbers, document-type codes, COMPACT-vs-COMPACT overlaps (decisions §4), government files, Ledger
  (Spec 012; the parked V33 files stay untouched and outside the migration path), Monitoring, Notification Center.

## 3. Requirements (all VERIFIED by the tests named in plan §2 unless labelled)

### 3.1 Number format

| ID | Requirement |
|---|---|
| FR-N01 | A configuration has a number format, `COMPACT` (the existing format, byte-for-byte unchanged) or `DASHED`. |
| FR-N02 | `DASHED`: `{code}-{yyyyMM}-{sequence}` (MONTHLY), `{code}-{yyyy}-{sequence}` (YEARLY), `{code}-{sequence}` (NEVER). The sequence is zero-padded to `padding` digits and widens past `10^padding - 1` (a WARN is logged at `10^padding`). |
| FR-N03 | The standard scheme is `DASHED` + `MONTHLY` + padding 5. It is opt-in: a request that omits the format creates a `COMPACT` configuration (D15-01). |
| FR-N04 | Every configuration that exists when V34 is applied becomes `COMPACT` and issues exactly the numbers it would have issued before. |
| FR-N05 | A `DASHED` code matches `^[A-Z][A-Z0-9]{1,9}$` and a `DASHED` configuration has no suffix; violations are 400 (D15-03). |
| FR-N06 | The format is part of the protected scheme: changing any scheme field of an issued series is 409 (Spec 010 FR-005), with the issued-series rule of the Terminology section on every path. |
| FR-N12 | A scheme must fit `document_number VARCHAR(50)`: COMPACT prefix + suffix + 6 + padding; DASHED code + 2 + 6 + padding; else 400. An allocation whose formatted number would exceed 50 characters is 409 ("no number left"), never truncated. |
| FR-N13 | Both the numbering-configuration API (`numberFormat`) and the document-type API (`numberingFormat`) carry the format; an omitted or blank value never changes a stored one; an unknown value is 400; responses report it. |

### 3.2 Uniqueness and scheme serialization

| ID | Requirement |
|---|---|
| FR-N09 | `document_number` is unique within the numbering scope. Today this is the existing installation-wide `UNIQUE` constraint `generated_documents_document_number_key` (VERIFIED name). |
| FR-N10 | **Overlap rule.** A scheme write is refused (409) when its scheme and any other non-purged configuration (active or deactivated) could produce the same number, compared upper-cased: two DASHED codes that are equal; or a DASHED code `K` with policy `r` beside a COMPACT stem `P` with `upper(P) = upper(K) + "-" + R`, `R` matching `^[0-9]*$` (NEVER), `^[0-9]{4}-[0-9]*$` (YEARLY), `^[0-9]{4}(0[1-9]\|1[0-2])-[0-9]*$` (MONTHLY). The rule is necessary for a collision (it never admits a colliding pair, VERIFIED against the real formatters) and deliberately conservative (it ignores padding and treats every period as reachable; decisions §2.4). COMPACT vs COMPACT is out of scope. |
| FR-N10a | The rule runs in both directions on every scheme-writing path that changes a scheme: `createConfiguration`, `updateConfiguration`, `applyDocumentTypeNumbering` (document-type create/update with numbering fields). Prefix and suffix input is trimmed before the check and before storing. |
| FR-N10b | **Scheme lock.** Every scheme write takes the transaction-scoped advisory lock `pg_advisory_xact_lock(7_015_000_001)` before reading or locking any configuration row; in `applyDocumentTypeNumbering` it is the first numbering statement. The lock query declares the query space `numbering_configurations`, so Hibernate does not flush a dirty `document_types` row before it; no `document_types` row is written before the configuration row lock. Allocation and manual-number checks never take this lock. |
| FR-N10c | Database backstop: partial unique index `uk_numbering_dashed_code` on `upper(prefix)` where `number_format = 'DASHED'`; its violation is answered 409. |

### 3.3 Automatic allocation

| ID | Requirement |
|---|---|
| FR-N07 | The requested period `R` is the allocation date in `app.numbering.zone` (default `Africa/Cairo`) from the injected `Clock`, taken when the document is created (DRAFT). The number carries the **effective period**, the later of `R` and the stored period (D15-12 option A). |
| FR-N08 | Allocation is atomic and row-locked in the caller's transaction; a rollback returns the number and every number skipped on the way. |
| FR-N14 | **Monotonic period.** YEARLY/MONTHLY with stored period `S`: `S` null or `S < R` → restart at `sequence_start`, store `R`; `S = R` → next sequence; `S > R` → next sequence in `S` (the stored period never moves backwards; a WARN names the clock difference). Periods compare in the `C` collation; `R` is chosen in SQL by the row's own reset policy. NEVER is unchanged. |
| FR-N15 | **One snapshot.** The number is formatted only from the prefix, suffix, padding, reset policy, format and period returned by the locked statement itself; the unlocked pre-read only finds the row id and reports "deactivated". |
| FR-N16 | The allocation audit records the issued number, the sequence, the period and the count of skipped numbers, from the locked row. |
| FR-N17 | **Skipping.** After each locked counter step, if the formatted number is already registered (any document row, any type), the counter advances again under the same row lock until a free number is found. Skipping is driven only by this explicit existence check; no database error is caught or retried. The loop always ends: each step consumes one registered number, and the 50-character bound (FR-N12) ends an exhausted series with 409. |

### 3.4 Manual document numbers (owner rule, 2026-10-25)

| ID | Requirement |
|---|---|
| FR-N11 | **Validity.** A supplied number is trimmed and must match `^[A-Za-z0-9][A-Za-z0-9._/-]{0,49}$` (400). If the document type has a numbering configuration (active or deactivated), the number must be one that configuration can produce, for any period: exact stem or code (case-sensitive), a valid period marker for its policy, and a sequence of exactly `padding` digits or a longer one without a leading zero (400, with an example number). A type without a configuration accepts any valid number. |
| FR-N11a | **Reservation.** A valid number is registered by inserting its document in the same transaction; it is reserved from that commit on, whether it is behind, at or ahead of the automatic sequence. The counter is not moved; allocation skips it (FR-N17). Example: sequence at 41, manual `…-0045` → automatic 42, 43, 44, 46. |
| FR-N11b | **Used numbers.** A number already registered is refused with 409 (`Document number already exists`), checked after the locks of FR-N11c. A number issued by `POST /numbering/generate/{code}` without a document is not registered and may be used once (reserve-then-create, D15-05). |
| FR-N11c | **Locks.** Before the existence check, the manual path locks, in id order (`ORDER BY id FOR UPDATE`), the type's own configuration and every other configuration whose scheme can produce the number, and validates against the schemes read under those locks. An allocation of an equal number in any of those series then either commits first (the manual request gets 409) or waits and skips the manual number. |

### 3.5 Format and scheme changes

| ID | Requirement |
|---|---|
| FR-N18 | Supported formats can be configured for future allocations of an **unissued** series (explicit update, D15-02). An issued series cannot change format or any scheme field (409, FR-N06). No document is ever renumbered. A scheme change is validated by FR-N05, FR-N10 and FR-N12; numbers already registered in the new scheme's shape stay valid and are skipped (FR-N17), so a change can neither create a duplicate nor leave the series unable to allocate. |

### 3.6 Concurrency, transactions and conflict handling

| ID | Requirement |
|---|---|
| FR-N19 | Isolation is PostgreSQL's default READ COMMITTED (VERIFIED: no isolation is configured, `transaction_isolation = read committed` in the test database); each check after a lock is a new statement that sees rows committed by the transaction it waited for. |
| FR-N20 | Lock order, every path: numbering-scheme lock (scheme writes only) → configuration rows in id order → shipment row → `document_types` / `generated_documents` writes and foreign-key share locks. |
| FR-N21 | Recognized conflicts: a unique violation of `generated_documents_document_number_key` (a lost race for one number, e.g. two manual creates of a type without configuration) is 409 `Document number already exists`; of `uk_numbering_dashed_code`, 409. Every other integrity violation keeps its existing answer (400). Neither is retried inside the transaction; the client may retry, and a retried automatic create skips the number that won. |

### 3.7 API status codes (body: the existing `ApiError` JSON, `message` as below)

| Situation | Status | Message (start) |
|---|---|---|
| Manual number with invalid characters or length | 400 | `A document number may contain only letters, digits…` |
| Manual number the type's configuration cannot produce | 400 | `Document number … does not match the numbering format of this document type, for example …` |
| Manual number already registered (checked) | 409 | `Document number already exists: …` |
| Same number won by a concurrent request (unique index) | 409 | `Document number already exists` |
| Unknown number format | 400 | `Invalid number format…` / `Invalid numbering format…` |
| DASHED code outside the rule, DASHED with suffix, scheme over 50 characters | 400 | `A DASHED document code must…` / `…has no suffix` / `Numbering scheme is too long…` |
| Change to an issued series | 409 | `Cannot change an issued numbering series…` |
| Overlapping scheme | 409 | `The numbering scheme overlaps the numbering configuration with prefix '…'…` |
| DASHED code taken (index backstop) | 409 | `Another DASHED numbering configuration already uses this code` |
| Allocation beyond 50 characters | 409 | `The numbering series of document type … has no number left…` |
| Numbering deactivated (unchanged) | 409 | `Numbering is deactivated for document type: …` |

### 3.8 User-facing filenames

| ID | Requirement |
|---|---|
| FR-F01 | `GET /api/v1/documents/{id}/download` sends `Content-Disposition: attachment; filename="{name}"` built with `ContentDisposition.attachment().filename(name)` (the name is ASCII after FR-F02, so no charset). |
| FR-F02 | Name = `sanitizeComponent(documentNumber, "document", 100)` + `"."` + extension (characters outside `[A-Za-z0-9_-]` become `_`), one shared helper (`GeneratedDocumentFileNames`) used by regenerate too. |
| FR-F03 | Extension: the storage key's last extension, lower-cased, if it is `pdf`, `xlsx`, `xlsm`, `xls` or `docx`; else the extension of a parseable stored MIME type; else none. |
| FR-F04 | Content type: the type of the FR-F03 extension; else the stored MIME type if it parses and is concrete; else the storage object's type if it parses and is concrete; else `application/octet-stream`. A malformed value never fails a download. |
| FR-F05 | The name is derived from the record at read time, so documents generated before the change get it without a data migration. |
| FR-F06 | New generations store the FR-F02 name as `fileName` (engine output; DRAFT placeholders too). Storage keys keep their per-attempt UUID and are never a user-facing name. |
| FR-F07 | Consistency (D15-11): the direct download, presigned URLs, newly queued e-mail attachments (`EmailService`) and Graph attachments use the derived name and the FR-F04 content type (the Graph path no longer guesses the type from the request's `format`); an additive read-only `downloadFileName` is returned on `GeneratedDocumentResponse` and the shipment document list; the existing `fileName` keeps its stored meaning (legacy rows keep their old value; it stays searchable). Already queued e-mails keep their snapshot. |
| FR-F08 | Presigned URLs (`GET /documents/{id}/presigned-url`) request `response-content-disposition` and `response-content-type` with the same name and type (D15-06). Whether Cloudflare R2 honours the overrides is NOT VERIFIED (U4); local storage returns its plain URL. |
| FR-F09 | `Cache-Control: no-store` and the authorization (`DOCUMENT_DOWNLOAD` plus data access) are unchanged. |

### 3.9 Migration

| ID | Requirement |
|---|---|
| FR-M01 | `V34__add_numbering_number_format.sql`: column `number_format VARCHAR(20) NOT NULL DEFAULT 'COMPACT'`, `CHECK` (`chk_numbering_number_format`), partial unique index `uk_numbering_dashed_code`. Additive, no data rewrite; existing rows become COMPACT. Version 33 stays unused (the parked Ledger file). |
| FR-M02 | A fresh database migrates through V1-V32 and V34 with no version-33 row and no ledger tables (VERIFIED on disposable containers). Applying V34 to any persistent database is a separate, explicitly authorized deployment step. |

## 4. Acceptance criteria (test evidence in plan §2-§3)

- AC-1 A DASHED/MONTHLY/5 configuration `CI` issues `CI-202610-00001`, `-00002` in October 2026 (Cairo) and
  `CI-202611-00001` for the first allocation at or after `2026-10-31T22:00:00Z`. The period comes from the injected
  `Clock` (D15-12 option A), so the boundary is tested with fixed clocks.
- AC-2 Every configuration present before V34 is COMPACT after it and formats exactly as before.
- AC-3 Changing the format, or any other protected field, of an issued series is 409, also when only the stored
  period marks it issued.
- AC-4 The overlap table of decisions §2.4 holds in both directions, also against a deactivated configuration;
  allowed pairs never produce an equal number; two concurrent overlapping scheme writes serialize and the second is
  409; a DASHED code outside FR-N05 is 400.
- AC-5 After a November number is issued, an allocation that computed October issues in November and never stores an
  older period, also when it waited for the November allocation's lock.
- AC-6 A scheme change committed before an allocation's locked statement yields a number in the new scheme.
- AC-7 Manual numbers: valid and unused → accepted and registered without moving the counter; ahead of the sequence →
  skipped by allocation (sequence 41, manual 45 → 42, 43, 44, 46); used → 409; not producible by the type's
  configuration or invalid characters → 400 and nothing written.
- AC-8 Downloads send `{number}.{ext}` with the matching type for `.pdf`/`.xlsx`/`.xlsm`/`.xls`/`.docx`, for legacy
  UUID keys too, with malformed or wildcard stored MIME types falling back; the header carries no UUID; presigned URLs
  request the same name and type; e-mail attachments and `downloadFileName` use the same name.
- AC-9 Existing tests for numbering, generation, downloads, e-mail and migrations pass, changed only where they pin the
  old readable name, the old allocation statement or the V32 migration target.
- AC-10 No deadlock (`40P01`), lock timeout (`55P03`) or race-caused 409 in: document-type update (new code, equal
  numbering fields) vs allocation, both interleavings (AC-10a); manual vs automatic of the same number, both
  interleavings; concurrent manual submissions of one number (exactly one wins, the rest 409); concurrent automatic
  allocations (distinct, gap-free around a reserved number); a manual number in another series' shape (that series
  waits and skips it). AC-10b (scheme change on an unissued series racing its first allocation) is covered by the
  existing Spec 010 race tests (`NumberingCounterRacePostgresTest`), unchanged.
- AC-11 A rolled-back create returns its number and its skips; the next allocation issues the same number (no gap,
  no stuck series).
- AC-12 A fresh database migrates through V34 (FR-M02).

## 5. Remaining limitations

See decisions §5. On 2026-10-27, read-only checks of `almanara_edms_dev` verified U1, U2 and U12 for that database
only (plan §3, "Authorized verification"). U11 is NOT VERIFIED and deferred to configuration time (D15-07, owner,
2026-10-28); a run with an empty code list does not verify it. No other database was checked.

On 2026-10-27 an isolated rollback rehearsal VERIFIED (on JDK 25, not Java 21) that the HEAD `d472d05` build starts
on a V34 database in the prod and default profiles and allocates a COMPACT number (U5, partly; plan §3). Not covered:
DASHED configurations, manual numbers ahead of a sequence, or a stored period later than the clock after a rollback;
the rollout rules of decisions D15-14 address them. Per the owner (REPORTED, 2026-10-28) there is no existing
production deployment and no legacy numbers or generated files, so these risks apply from the second release onward;
the first-deployment recovery requirements remain (D15-14).

Closure gates, all passed on 2026-10-29 for the historical tree C1 (decisions §3; plan §3 "Closure verification").
For the committed tree, D15-17 is OPEN pending an eligible Java 21 runtime (2026-10-30; plan §3 "Current tree"):
- Java 21 verification (D15-17): the agreed suite on Amazon Corretto 21.0.13.0.11, 2734 tests, 0 failures, errors or
  skips, `LibreOfficeExternalImageContainerTest` executed and passed. The JDK of the 2732-test run of 2026-10-27 is
  UNKNOWN. `*IT` coverage was not exercised (0 tests executed); the classes are outside the gate, which does not mean
  they pass.
- Real HTTP create-to-download E2E (D15-21, plan §4 step 7): passed with local file storage; it does not establish R2
  verification (U4).
- Stale generated documentation (D15-19): accepted with the follow-up recorded as roadmap §8.3 row F17.

Accepted on 2026-10-28: client usage, with a partial inventory only (U3, U10, U13;
D15-15). Rollout gates: R2 presigned-override behavior before the first production use (U4; D15-16, NOT VERIFIED);
deployment topology and the previous build (U8; D15-18). Other open items: stored MIME quality (U9); the generated
documentation is known-stale (D15-19). The statement-order capture of U14/U16 was not built; the lock order is
evidenced by the race tests only. Spec 015 is **closed** under D15-21 (2026-10-29); closure does not establish R2
behavior, a deployment target or deployment readiness, which stay with the rollout gates above and plan §4.
