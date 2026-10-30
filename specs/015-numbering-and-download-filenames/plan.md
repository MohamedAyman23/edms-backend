# Spec 015 — Implementation, verification and rollout (revision 8, 2026-10-30)

Labels as in [spec.md](spec.md). The phases P1-P4 of revisions 1-5 were implemented together in one working-tree
change (committed on 2026-10-30, see §3 "Current tree"). Every test result below was observed on disposable
Testcontainers PostgreSQL 16 databases; no persistent database was touched and no migration was applied outside
those containers. Revision 8 (records only) adds §3 "Current tree (2026-10-30)": the "Closure verification" below
binds to a historical tree (C1), not to the tree that was later committed.

## 1. Changes

### Numbering (P2, P3, P4)
- `db/migration/V34__add_numbering_number_format.sql` — new: `number_format`, its CHECK, `uk_numbering_dashed_code`.
- `NumberingConfiguration` — `NumberFormat` enum and column; `formatNumber(sequence, period)` for COMPACT and DASHED
  (the date-based overload delegates, output unchanged); `stem()`; `matchesNumber()`.
- `NumberingSchemeRules` — new: DASHED code rule, length bound, overlap rule.
- `NumberingConfigurationRepository` — scheme lock (advisory, query-space hint), native scheme reads, locked scheme
  reads in id order, `isDocumentNumberRegistered`.
- `NumberingService` — monotonic single-snapshot `NEXT_SEQUENCE_SQL`; skip loop; 50-character bound; audit from the
  locked row; `checkManualNumber`; scheme lock + trim + validation + overlap on `createConfiguration`,
  `updateConfiguration`, `applyDocumentTypeNumbering`; issued test includes the stored period; format in the scheme.
- `NumberingConfigurationRequest/Response`, `NumberingConfigurationMapper` — `numberFormat` (blank keeps; unknown 400).
- `DocumentTypeRequest/Response`, `DocumentTypeMapper`, `DocumentTypeService` — `numberingFormat` pass-through
  (the request keeps a constructor without it).
- `GeneratedDocumentService.create` — manual numbers go through `checkManualNumber`; placeholder `fileName` derived.
- `UniqueIndexViolations`, `GlobalExceptionHandler` — 409 for the document-number and DASHED-code unique indexes.

### Filenames (P1)
- `GeneratedDocumentFileNames` — new shared helper (name, extension, content type); `sanitizeComponent` moved here.
- `GeneratedDocumentController` — download header and type; presigned URL with name and type.
- `FileStorageService.generatePresignedDownloadUrl` (default: plain URL); `R2FileStorageService` override.
- `DocumentEngineService` — stores `{number}.{ext}` (removes the unused type-name sanitizer).
- `GeneratedDocumentResponse.downloadFileName`, `GeneratedDocumentMapper`, `ShipmentMapper`.
- `EmailService` (queued snapshot), `GraphEmailService` — derived attachment name.

### Tests
- New: `NumberingSchemeRulesTest`, `DocumentNumberReservationPostgresTest`, `GeneratedDocumentFileNamesTest`,
  `PresignedDownloadUrlTest`, `DocumentTypeRequestJsonTest` (JSON binds through the canonical record constructor).
- New (2026-10-29, D15-21): `GenerateToDownloadE2ePostgresTest`, the real HTTP create-to-download E2E (§3, §4 step 7).
- Updated for the FR-F06/FR-F07 name: `DocumentEngineExcelOutputTest`, `DocumentEngineUniqueKeyTest`,
  `EmailPersistencePostgresTest`.
- Extended: `NumberingConfigurationTest`, `NumberingServiceTest`, `NumberingSequencePostgresTest`,
  `GeneratedDocumentStorageProtectionTest`.
- Adapted (constructor arity, presign method, allocation statement, V34 target): `NumberingCounterRacePostgresTest`,
  `EntityMapperNotNullUpdateGuardTest`, `DocumentGenerationControllerSignatureTest`,
  `ShipmentBulkConcurrencyPostgresTest`, `ShipmentBulkReconciliationPostgresTest`,
  `GeneratedDocumentSyncAuthorizationTest`, `DocumentTypeServiceNumberingTest`, `FlywayTargetPostgresTest`,
  `V1ChainPostgres` (target 34, `assertAtV34`) and its 13 callers, `V1ChainPostgresTest`.

## 2. Test map (acceptance criteria → tests)

| AC | Tests |
|---|---|
| AC-1 | `NumberingServiceTest.theRequestedMonthFollowsTheCairoBoundary`, `issuesNumberForBusinessZonePeriod`; `NumberingConfigurationTest.dashedFormatsCodePeriodAndSequence`; `NumberingSequencePostgresTest.monthlyPolicyContinuesWithinPeriod` |
| AC-2 | `NumberingSequencePostgresTest.v34MakesExistingConfigurationsCompactAndAddsItsConstraints`; `NumberingConfigurationTest.compactFromAPeriodEqualsCompactFromADate`; `DocumentNumberReservationPostgresTest.aCompactSeriesKeepsItsExactNumbersAndSkipsAReservedOne` |
| AC-3 | `NumberingServiceTest.updateConfigurationRefusesChangingAnIssuedSeries`, `aSeriesIssuedOnlyByItsPeriodRefusesAFormatChange`; `DocumentNumberReservationPostgresTest.aFormatChangeKeepsRegisteredNumbersAndSkipsThem` |
| AC-4 | `NumberingSchemeRulesTest` (table, both directions, property check, code rule, length); `NumberingServiceTest.anOverlappingSchemeIsRefused` (deactivated counterpart), `aDashedCodeOutsideTheRuleIsRefused`; `DocumentNumberReservationPostgresTest.overlappingSchemeWritesSerializeAndTheSecondIsRefused`; `NumberingSequencePostgresTest.v34RefusesAnUnknownFormatAndASecondDashedConfigurationWithTheSameCode` |
| AC-5 | `NumberingSequencePostgresTest.anOlderRequestedPeriodNeverMovesTheStoredPeriodBack`, `aWaitingOctoberAllocationDoesNotRegressAfterNovemberCommits`; `NumberingServiceTest.aStoredPeriodLaterThanTheRequestedOneIsKept` |
| AC-6 | `NumberingServiceTest.theNumberIsFormattedFromTheLockedRowNotThePreRead` (unit; the statement's RETURNING columns run on PostgreSQL in every allocation test); `DocumentNumberReservationPostgresTest.aFormatChangeKeepsRegisteredNumbersAndSkipsThem` (a committed COMPACT→DASHED change, then an allocation on PostgreSQL in the new scheme; also AC-3) |
| AC-7 | `DocumentNumberReservationPostgresTest.aManualNumberAheadOfTheSequenceIsReservedAndSkipped`, `aManualNumberAlreadyUsedIsRefusedWith409`, `aManualNumberNotProducibleByTheTypesConfigurationIsRefusedWith400`; `NumberingServiceTest` manual cases; `NumberingConfigurationTest.matchesNumberAcceptsOnlyProducibleNumbers` |
| AC-8 | `GeneratedDocumentStorageProtectionTest.downloadSendsTheDocumentNumberAndTheMatchingType`, `presignedUrlsAskForTheSameNameAndType`; `GeneratedDocumentFileNamesTest`; `PresignedDownloadUrlTest`; end to end over HTTP: `GenerateToDownloadE2ePostgresTest` (local storage; not R2) |
| AC-9 | the full `mvn test` run (§3) |
| AC-10 | `DocumentNumberReservationPostgresTest`: `aDocumentTypeUpdateWaitingBehindAnAllocationDoesNotDeadlock`, `anAllocationWaitingBehindADocumentTypeUpdateDoesNotDeadlock`, `manualWaitsForAnInFlightAllocationOfTheSameNumberAndIsRefused`, `anAllocationWaitsForAnInFlightManualNumberAndSkipsIt`, `concurrentManualSubmissionsOfOneNumberRegisterItOnce`, `concurrentAutomaticAllocationsAreDistinctAndGapFreeAroundAReservedNumber`, `aManualNumberOfAnotherSeriesShapeIsSkippedByThatSeries`, `aManualNumberRaceWithoutConfigurationIsARecognizedUniqueConflict`, `movingAConfigurationRacingACodeChangeOfItsNewTypeEndsWithoutDeadlockEitherWay` (S-1); `NumberingCounterRacePostgresTest` (AC-10b, Spec 010) |
| AC-11 | `DocumentNumberReservationPostgresTest.aRolledBackCreateReturnsItsNumberAndItsSkips` |
| AC-12 | `FlywayTargetPostgresTest` (default, dev, prod profiles), `V1ChainPostgresTest`, `DocumentNumberReservationPostgresTest.start` (`assertAtV34`) |

## 3. Verification results

Observed in this session (Docker Desktop, Testcontainers `postgres:16-alpine`; nothing persistent touched):
- `mvn -q -DskipTests compile` and `mvn -q clean -DskipTests test-compile`: success.
- Full `mvn test` (17:18 min): 2714 tests, 8 failures, 0 errors, 0 skipped. The 8 failures all pinned the old
  readable name (`DocumentEngineExcelOutputTest` ×4 parameters, `DocumentEngineUniqueKeyTest` ×2,
  `EmailPersistencePostgresTest` ×2); they were updated to the FR-F06/FR-F07 name.
- Re-run after those updates and after adding S-1 and the AC-1 boundary test:
  `DocumentEngineExcelOutputTest` 8/8, `DocumentEngineUniqueKeyTest` 7/7, `EmailPersistencePostgresTest` 11/11,
  `DocumentNumberReservationPostgresTest` 16/16, `NumberingServiceTest` 35/35, `NumberingSchemeRulesTest` 30/30,
  `GeneratedDocumentStorageProtectionTest` 36/36 — all passed, none skipped.
- In the full run: `NumberingSequencePostgresTest` 13/13, `NumberingCounterRacePostgresTest`, `FlywayTargetPostgresTest`
  3/3 (default, dev, prod), `V1ChainPostgresTest` 3/3, the 13 `V1ChainPostgres` callers, `NumberingConfigurationTest`,
  `GeneratedDocumentFileNamesTest`, `PresignedDownloadUrlTest` passed.
- Second full `mvn test` on the final tree (15:54 min): **2717 tests, 0 failures, 0 errors, 0 skipped, BUILD
  SUCCESS**.
- After that run, two edits: `GraphEmailService` debug log names the attached (derived) name; new
  `DocumentTypeRequestJsonTest`. Re-run: `GraphEmailService*Test` 17/17, `EmailQueueListenerTest` 2/2,
  `DocumentTypeRequestJsonTest` 2/2 — passed.
- Third full `mvn test` on the exact final tree, including both edits (15:56 min): **2719 tests, 0 failures,
  0 errors, 0 skipped, BUILD SUCCESS**.
- API documentation: `docs/api/documents.md` (numberFormat, numberingFormat, manual numbers, file names,
  downloadFileName, the 400/409 messages, each checked verbatim against the source). The generated
  `docs/requirements/api-catalogue.md` and `validation-rules.md` (no new endpoint; two DTO rows gain an optional
  field) and the requirement rows SRS FR-DOC-02 / BRD BRL-07 are not hand-edited: regenerate / update separately.
- `git diff --check`: clean.
- Not run: the `*IT` suite (0 tests executed; it needs the manually started `edms-it-*` containers of the README,
  not an existing approved setup), E2E on `edms-e2e`, R2 presigned overrides (no S3-compatible test
  infrastructure exists; decisions U4).

### Production-readiness pass (2026-10-26; no containers authorized)
- Defects fixed: D1 `GraphEmailService` attached the derived name with a type guessed from `request.format`
  (a `.docx` as `application/pdf`); D2 `EmailService` snapshotted the raw stored MIME type (NULL or malformed on legacy
  rows). Both now use `GeneratedDocumentFileNames.contentType`.
- Regression tests added: `GraphEmailServiceAttachmentTest.theAttachmentNameAndTypeComeFromTheFile`,
  `EmailServiceAttachmentSnapshotTest` (4), `GlobalExceptionHandlerNumberConflictTest` (4: document-number and
  DASHED-code 409, other violations 400), `NumberingServiceTest` (skip-check and counter failures propagate; Egyptian
  summer-time month boundary).
- Run: all non-container tests, `mvn test "-Dtest=!*PostgresTest,!*IT,!AuthControllerThrottleTest,
  !EmailDeliveryRabbitTest,!LoginThrottleServiceRedisTest,!OutboxPublisherRabbitConfirmTest"` — **2398 tests,
  0 failures, 0 errors, 0 skipped**. Container-backed tests (PostgreSQL, Rabbit, Redis) were NOT RUN in this pass;
  their last result is the 2719-test run above, before D1/D2.
- Resumed pass (2026-10-27, no containers): no new code defect found (lock order across manual, automatic, bulk and
  scheme-write paths re-read; filename surfaces re-checked, including queued e-mail delivery). Re-run of the 14
  non-container Spec 015 test classes: **236 tests, 0 failures, 0 errors, 0 skipped**; `git diff --check` clean.
- REPORTED, not verified evidence (stated by the 2026-10-26 session; no output retained, and those runs' Surefire
  reports were overwritten, so it cannot be re-checked): the 2026-10-26 runs used JDK 25.0.4 (tzdb 2026b). The JDK of
  the 2026-10-27 2732-test run is UNKNOWN (§3, D15-17). Production runs `eclipse-temurin:21-jre-jammy` (floating
  tag): NOT VERIFIED on the deployed image's tzdata.

### Authorized verification (2026-10-27)
Each step below was separately authorized by the owner. Evidence is in [evidence/](evidence/) and is checked by
[evidence/SHA256SUMS.txt](evidence/SHA256SUMS.txt). The "NOT RUN in this pass" statement above remains true for the
2026-10-26 pass; this section records the later results. Labels as defined in [spec.md](spec.md) "Labels" (D15-20):
here **VERIFIED** facts are shown by a retained file in [evidence/](evidence/), and **RECORDED** facts were observed
in the session's command output, which was not retained.
- **Full suite, container-backed tests included:**
  - VERIFIED ([evidence/full-test-20261027-summary.txt](evidence/full-test-20261027-summary.txt), a reproducible
    summary whose header records the full log's SHA-256; the full log itself is not retained): **2732 tests,
    0 failures, 0 errors, 0 skipped, BUILD SUCCESS**, 16:21 min, finished 2026-10-27T16:16:45+03:00.
  - VERIFIED by calculation, not stated in the summary: its per-class lines show 331 tests in the 56 classes named
    `*PostgresTest`, `*RabbitTest`, `*RedisTest` or `*ThrottleTest`, and 0 tests in every `*IT` class. Classifying
    classes as container-backed by their names is approximate.
  - RECORDED:
    - the command was `mvn test` on the working tree (`main` at `d472d05` with the uncommitted Spec 015 change);
    - the `*IT` classes skip because `EDMS_TEST_JDBC_URL` was unset;
    - the isolation analysis before the run: every test datasource comes from a disposable Testcontainers database,
      no environment or Maven configuration injects a database, and no test reaches the host's own RabbitMQ service
      on port 5672.
  - JDK (corrected 2026-10-29, D15-17): UNKNOWN; the summary names none. RECORDED: the 289 Surefire XML reports in
    the ignored `target/surefire-reports` (not retained), written 2026-10-27 16:00-16:16, all record Oracle
    Corporation 21.0.10. INFERENCE from the timestamps only, not established: they are this run's reports. Observed
    2026-10-29 (current state, not the state of 2026-10-27): on this workstation `mvn` runs on `JAVA_HOME` = Oracle
    JDK 21.0.10, while `java` on the PATH is Temurin 25.0.4, which may explain the earlier "JDK 25" statement
    (INFERENCE).
  - `*IT` classes: every one executed 0 tests (`EDMS_TEST_JDBC_URL` unset) and Surefire counted none as skipped. This
    run provides no `*IT` coverage evidence; it does not show that they pass (D15-17: outside the gate).
- **Audit script dry runs (first run RECORDED; second run partly VERIFIED):** the read-only audit script is
  [evidence/opdb015-readonly.sql](evidence/opdb015-readonly.sql).
  - First run, RECORDED (outputs not retained): it found four script defects, which were corrected with the owner's
    approval:
    - N5 reported the stem equal to the code as overlapping;
    - F5 listed Flyway's `SCHEMA` marker row;
    - the never-migrated branch queried missing tables;
    - there was no guard for a missing `codes` variable.
  - Second run, VERIFIED from the retained outputs
    [evidence/dryrun-20261027/](evidence/dryrun-20261027/) S1-S6:
    - throwaway databases `opdb015_dryrun*`; read-only `on` in S1-S4 and S6;
    - S1 (V32 as migrated): highest version `{32}`, F5 0 rows, O1 all false;
    - S2 (V32 with scenario rows): N5 matches decisions §2.4 (`CI` f/f/f, `CI-` t/f/f, `CI-202610-` f/f/t,
      NEVER/YEARLY/MONTHLY);
    - S3 (V34 with a DASHED configuration): highest version `{34}`, O1 all true, N5b lists `CI`;
    - S4 (never migrated): the STOP line, then the completion marker, with no ERROR;
    - S5 (`codes` missing): only the guard's STOP message;
    - S6 (injected SQL error): an ERROR at F4 and no later section and no completion marker (`ON_ERROR_STOP`).
  - Second run, RECORDED (not shown in the retained outputs):
    - psql exit codes 0, 0, 0, 0, 0 and 3;
    - a full `pg_dump` fingerprint before and after each run, unchanged in every case;
    - the containers were fresh `postgres:16-alpine` containers;
    - the databases were migrated by the project's Flyway 12.4.0 from the repository's migrations with the
      application's settings (target 32, or 34 for the V34 case).
    The migration launcher, the seed statements and the injected-error copy of the script are not retained.
- **DEV database audit (the DEV database only):**
  - VERIFIED from the raw audit (not committed; see [evidence/opdb015-DEV-summary.md](evidence/opdb015-DEV-summary.md)):
    `current_database()` is the DEV database (checked on 2026-10-27);
    `default_transaction_read_only` and `transaction_read_only` are both `on`; a `BEGIN` … `ROLLBACK` transaction;
    the completion marker is present. Results:
    - highest applied version 32, with no history row for version 33 or above;
    - no V34 objects and no `bulk_generation_*` tables;
    - `generated_documents_document_number_key UNIQUE (document_number)` is present;
    - at least one numbering configuration has issued numbers and the others are unissued (values in the raw audit only);
    - no shared stems, no stems with surrounding blanks, and no COMPACT-vs-COMPACT overlaps;
    - no registered number outside the manual-number rule.
  - RECORDED (not shown in the retained file):
    - psql exited 0;
    - the session ran with `statement_timeout=60s`, `lock_timeout=2s` and `ON_ERROR_STOP`;
    - only the existing local PostgreSQL container was started, and it was stopped afterwards;
    - the audit ran once, in a single `docker exec … psql` session.
  Limitations:
  - **no DASHED code list is approved (D15-07)**, so the run used an empty `codes` value. The code-dependent checks
    N5 and R1 returned 0 rows by construction, and N5b did not run (it needs the V34 column); **this does not verify
    them** (U11 stays open);
  - no before/after fingerprint was taken, because only one session was authorized;
  - no other database was checked: the owner's 2026-10-21 statement that no production, staging or UAT database
    exists was not re-checked.
  Evidence: [evidence/opdb015-DEV-summary.md](evidence/opdb015-DEV-summary.md) (the raw audit is kept outside Git).
- **Binary-rollback rehearsal (HEAD `d472d05` on a V34 database), on JDK 25.0.4, not Java 21:**
  - VERIFIED from [evidence/rollback-rehearsal-20261027/](evidence/rollback-rehearsal-20261027/) (8 files; one copy
    redacted on line 11 for a local path and user name, as disclosed in `SHA256SUMS.txt`):
    - V34 was applied to two throwaway databases (`s015rb_prod`, `s015rb_default`) from the working tree's
      migrations (`step3-*.log.txt`: 33 migrations, current version 34);
    - with HEAD's migration set and settings (no target, `*:future`), Flyway classified V34 as `FUTURE_SUCCESS`,
      validation succeeded with 0 errors, 0 migrations ran, and Flyway logged that the schema is newer than the
      latest available migration (32) (`step4-*.log.txt`);
    - the HEAD build started in the prod profile (`app-prod.log.txt`) and in the default profile, where
      `ddl-auto=validate` applies (`app-default.redacted.log.txt`: `Started EdmsApplication`, Java 25.0.4);
    - in each profile one COMPACT allocation returned `RBT2610000001` (`app-*-http.txt`).
  - RECORDED (not in the retained files): the HEAD-created configuration rows have `number_format = COMPACT` from
    the column default; the throwaway containers and their volumes were removed afterwards.
  - Not covered (decisions §2.10, INFERENCE): R1 DASHED configurations, R2 manual numbers ahead of a sequence, R3 a
    stored period later than the clock, after a rollback. They are handled by the D15-14 rules.
- **Partial Java 21 run, Option A (2026-10-29), RECORDED (not in `evidence/`, not copied):** in a temporary copy of
  the working tree under an earlier session's scratchpad (`…\scratchpad\spec015-j21-592f19b99d9c\`), 16
  non-container classes ran offline on Amazon Corretto 21.0.13.0.11: 251 tests, 0 failures, 0 errors, 0 skipped
  (`21-optionA-results.txt` there). Read-only check of 2026-10-29: the seven files listed in that folder's
  `SHA256SUMS-evidence-optionA.txt` match it (one line checked by a separate hash because of a byte-order mark); the
  manifest itself (SHA-256 `df7f822354c98114803858c9966ddd9b96823b706db95df0510965fc21f2290c`) is not anchored by a
  retained file. It is partial evidence only and is superseded by the full run below.

### Closure verification (2026-10-29)
Evidence: [evidence/corretto21-20261029/](evidence/corretto21-20261029/), checked by
[evidence/SHA256SUMS.txt](evidence/SHA256SUMS.txt). Every file there is derived (summarized and/or redacted: local
scratchpad paths that contain the Windows user name are replaced), as disclosed in the manifest.
- **Environment:** VERIFIED (`full-mvn-version.txt`, `docker-images.txt`, `surefire-jvm.txt`): this workstation
  (Windows 10), Docker client and server 29.8.0 with a Linux engine, Maven 3.9.10 run offline (`-o`), Amazon Corretto
  21.0.13.0.11 (`21.0.13+11-LTS`); all 490 extracted JDK files re-checked against the manifest of its download on
  2026-10-29 (`jdk-integrity.txt`). RECORDED (the earlier session's files, not copied): the download was
  SHA-256-checked and GPG-verified. RECORDED (this session's commands; no retained file shows a negative): the JDK was
  used only through a process-local `JAVA_HOME`, nothing was installed, no Java or Docker configuration changed, and
  the Oracle JDK 21.0.10 that `mvn` uses by default here was not used.
- **Isolation:** every run used a fresh copy of the working tree (`src/`, `pom.xml`, the three Compose files and the
  two Dockerfiles; no `.env`, no `target/`) in this session's scratchpad, so the repository's `target/` (including the
  2026-10-27 Surefire reports) was not touched. Secrets were removed from the process environment (`JWT_SECRET`,
  `MAIL_*` and others, values never read); the test JVM had its own `user.home` and temporary directory. The source
  tree of the full-run copy has the same digest as the repository's `src/` (`tree-binding.txt`), and its `pom.xml`,
  Compose files and Dockerfiles match the repository's byte for byte (`tree-binding-extra.txt`). It is an isolated
  copy on this workstation, not a separate machine or VM; that it satisfies the owner's "isolated environment" is
  this session's reading of the instruction of 2026-10-29, not a separate owner statement.
- **Containers:** disposable Testcontainers only (`postgres:16-alpine`, `rabbitmq:3.13-alpine`, `redis:7-alpine`,
  Ryuk; RECORDED: all already present locally, nothing pulled), and the existing local image
  `almanara-edms-master-data-app:latest` (built 2026-10-21, not rebuilt) for `LibreOfficeExternalImageContainerTest`; image ids in `docker-images.txt`. No
  persistent or shared database (no `almanara_edms_dev`), no R2, no network service.
- **D15-21 E2E — PASSED (VERIFIED):** `GenerateToDownloadE2ePostgresTest`, 2 tests, 0 failures, 0 errors, 0 skipped,
  in its targeted final run (`e2e-final.txt`) and in the full run. The whole application runs on a random port
  (`@SpringBootTest(RANDOM_PORT)`, default profile) against disposable, loopback-bound PostgreSQL 16 (migrated through
  V34, checked by `V1ChainPostgres.assertAtV34`), RabbitMQ and Redis containers and the existing
  `LocalFileStorageService` (`app.file-storage.provider=local`, a temporary directory). Everything goes through HTTP
  and the real security chain: the administrator is bootstrapped by `POST /api/v1/auth/register` on the empty
  database; roles, users, two DASHED/NEVER/5 document types (`E2EGEN`, `E2ESEC`), a customer, and an uploaded,
  mapped and published Excel template (`{{document.number}}`, `{{customers.companyName}}`) are created through the
  API; every token comes from `POST /api/v1/auth/login`. Asserted:
  - `POST /api/v1/documents/generate` (`EXCEL`, `wantsPdf` false, one customer selection) returns 202 with
    `E2EGEN-00001`;
  - polling `GET /api/v1/documents/{id}` (250 ms, 60 s bound; FAILED or timeout fails with `generation_error`)
    reaches COMPLETED, asynchronously through the outbox, RabbitMQ and `DocumentGenerationConsumer`;
  - the `generated_documents` row: number `E2EGEN-00001`, file name `E2EGEN-00001.xlsx`, status COMPLETED, the
    `.xlsx` MIME type, a `generated/excel/` key and a size equal to the stored file; the API's `downloadFileName`;
  - `GET /api/v1/documents/{id}/download`: 200, `Content-Disposition: attachment; filename="E2EGEN-00001.xlsx"`,
    the `.xlsx` content type, body byte-identical to the stored file, and the workbook renders the number and the
    customer;
  - without a token both endpoints answer 401; a user holding `DOCUMENT_READ`, `CUSTOMER_READ` and
    `DOCUMENT_DOWNLOAD` gets 403 on generate (no document row is created) but 200 on download; a user holding
    `DOCUMENT_READ`, `CUSTOMER_READ` and `DOCUMENT_GENERATE` gets 403 on download but 202 on generate. The role
    permissions are asserted from the API's responses.
  - Negative controls (scratch copies only, the repository unchanged): with the download endpoint's `@PreAuthorize`
    removed the test fails (`expected: 403, but was: 200`); with the generate endpoint's removed it fails (`expected
    HTTP 403 but got 202`) (`mutant-download.txt`, `mutant-generate.txt`). Bound in `tree-binding-extra.txt`: each
    mutant copy differs from the repository only in its mutated controller line, except that the download control
    ran on the version of the test before the review's minor fixes (timeouts, fixture reset, `assertAtV34`), with the
    same 401/403/200 assertions; the generate control and the targeted final run used the final test file.
  - Limits: local storage only, so R2 is not verified (U4, D15-16); the template is minimal (one sheet, two tokens).
- **D15-17 full suite — PASSED (VERIFIED):** `mvn -o -B -ntp test` on the final tree: **2734 tests, 0 failures,
  0 errors, 0 skipped, BUILD SUCCESS**, 18:00 min, finished 2026-10-29T16:15:40+03:00 (`full-test-summary.txt`,
  `full-command.txt`, `full-mvn-version.txt`). All 290 Surefire reports record `java.vendor` Amazon.com Inc.,
  `java.version` 21.0.13, `java.runtime.version` 21.0.13+11-LTS (`surefire-jvm.txt`).
  `LibreOfficeExternalImageContainerTest` executed 3 tests and passed; `GenerateToDownloadE2ePostgresTest` 2 tests.
  By total, 2734 = the 2732 tests of the 2026-10-27 run plus the 2 new E2E tests (not compared class by class).
  - `*IT` classes, outside the gate (D15-17): all 11 executed 0 tests (`EDMS_TEST_JDBC_URL` unset) and Surefire
    counted none as skipped. Their coverage was **not exercised**; this run does not show that they pass.

### Current tree (2026-10-30)
- **C1 is historical.** The tree tested above (src digest `2b05c45e…`, `tree-binding.txt`) is called C1. After that
  run the working tree changed: every Testcontainers container was bound to loopback (`LoopbackContainers`,
  `TestContainerLoopbackGuardTest`), the `*IT` classes were moved onto disposable Testcontainers
  (`EdmsApiIntegrationTest`, `IntegrationHarnessIT`, `pom.xml` comment), `GenerateToDownloadE2ePostgresTest` gained a
  third test (a generation the consumer refuses ends FAILED, is not dead-lettered and its download answers 409), and
  `LoopbackContainersTest` and `RunOwnedTempDirectoryTest` were added. The Spec 015 production code and V34 are
  unchanged since C1 (VERIFIED 2026-10-30 by content comparison). The D15-17 result above therefore proves C1 only.
- **External historical runs (RECORDED; evidence kept outside the repository, not retained here):** on 2026-10-29 the
  intermediate trees after C1 ran on Oracle JDK 21.0.10: two full suites (2735 and 2818 tests, 0 failures, errors or
  skips) and one targeted run. Oracle JDK 21.0.10 is excluded from D15-17 (decisions D15-17), so these runs are
  historical information only and do not satisfy any gate.
- **Current-tree full suite — PASSED, NON-QUALIFYING (VERIFIED 2026-10-30; evidence outside the repository):**
  `mvn -o -B -ntp test` on an isolated, byte-verified copy of the current tree (959 build inputs, unchanged in the
  repository during the run): **294 classes, 2823 tests, 0 failures, 0 errors, 0 skipped, no zero-test class**, BUILD
  SUCCESS; `LibreOfficeExternalImageContainerTest` 3, the E2E 3, all 12 `*IT` classes executed; all published
  container ports were on 127.0.0.1. All 294 Surefire reports record Amazon Corretto 21.0.13 (`21.0.13+11-LTS`), the
  same extracted JDK as C1 (process-local `JAVA_HOME`; nothing installed). This runtime is **not eligible** for D15-17
  under the owner's instruction of 2026-10-30 (decisions D15-17), so the run supports the current tree but does not
  close the gate.
- **Qualifying Java 21 full suite of the current tree: NONE.** D15-17 is OPEN (BLOCKED on an eligible runtime) for
  the committed tree.

## 4. Rollout (each step needs its own authorization)
Spec 015 closes under D15-21; the deployment-specific steps below stay in this checklist until a target exists
(D15-18). On 2026-10-28 the open closure gate was Java 21 verification (D15-17: not run on Oracle JDK 21.0.10
pending an authoritative security assessment). 2026-10-29: the closure gates passed (D15-17 on Amazon Corretto 21,
the D15-21 E2E, the D15-19 follow-up; §3 "Closure verification"); Spec 015 is closed. 2026-10-30: that closure binds
to the historical tree C1; for the committed tree D15-17 is OPEN pending an eligible Java 21 runtime (§3 "Current
tree"). The steps below remain the rollout checklist. Accepted by the owner on 2026-10-28: U11 codes deferred to configuration time
(D15-07, step 6), clients follow `docs/api/documents.md` (D15-15), R2 presigned overrides kept as a rollout gate
(D15-16, step 3; not passed), and the D15-14 scope (rollback and legacy-filename risks apply from the second release
onward; REPORTED: no existing production deployment, legacy numbers or legacy generated files).
1. Review and commit the change (owner).
2. Read-only checks before deployment if wanted: U1/U2/U11 (dev series and stems vs planned codes), U12 (no
   version-33 row, highest applied version 32). 2026-10-27: U1, U2 and U12 done for `almanara_edms_dev` only (§3,
   "Authorized verification"); U11 deferred to configuration time (step 6); any other target database needs its
   own run of [evidence/opdb015-readonly.sql](evidence/opdb015-readonly.sql).
3. Before a rollout (D15-18): identify the target and the previous build (commit or image), audit the target
   read-only, confirm host clock synchronization, and run the R2 presigned-GET check before the first production
   use of presigned URLs (D15-16).
4. Deploy (D15-14): back up the database; stop every old instance first (no mixed versions, U8); deploy V34 and the
   code together.
5. Soak (D15-14): 7 days COMPACT-only; no manual numbers ahead of a sequence. A binary rollback to the previous build
   is possible in this window (§3 rehearsal, with the limits stated there); on the first deployment there is no
   previous build in production, so recovery is the backup or a forward fix (D15-14 scope).
6. Configure DASHED/MONTHLY/5 codes (D15-07) on unissued configurations or new document types, after the owner
   approves the codes and the U11 check is rerun with them on the target (deferred to here, 2026-10-28). The first DASHED
   configuration is the point of no return for a binary rollback; afterwards only forward fixes apply.
7. Closure gate (D15-21, 2026-10-29; mandatory, not tied to a deployment target): real HTTP create-to-download E2E.
   **PASSED 2026-10-29** with `GenerateToDownloadE2ePostgresTest` (§3, "Closure verification"): real JWT login, no
   security bypass; `POST /api/v1/documents/generate` (`EXCEL`, `wantsPdf` false) → 202 and the allocated number;
   bounded wait for COMPLETED (FAILED or timeout fails); the persisted row, number and derived file name; stored bytes
   equal the bytes of `GET /api/v1/documents/{id}/download`; 200 with the attachment file name and content type;
   401 without a token and 403 for each missing authority (`DOCUMENT_GENERATE`, `DOCUMENT_DOWNLOAD`). Disposable
   PostgreSQL 16, RabbitMQ and Redis; the existing `LocalFileStorageService`. It runs in the `mvn test` gate (a
   `*Test` class, no `EDMS_TEST_JDBC_URL`, not based on `EdmsApiIntegrationTest`, which skips without it and disables
   the RabbitMQ listeners); without Docker it reports skipped, which fails the D15-17 gate. It does not verify R2,
   which stays step 3 (D15-16, U4). The disposable `edms-e2e` stack was not used.
8. Documentation: `docs/api/documents.md`, SRS FR-DOC-02 / FR-GEN-08 / §9 and BRD BRL-07 are updated (2026-10-26).
   Known-stale as of 2026-10-27 (D15-19): the generator is not identified in the repository records, so
   `validation-rules.md` (`numberFormat`, `numberingFormat` rows), `data-model.md`
   (`numbering_configurations.number_format`, its CHECK and `uk_numbering_dashed_code`), `api-catalogue.md`
   (handler line references) and the index counts are not updated and are not hand-edited. Regenerate them when the
   generator is available.
   2026-10-29 (D15-19): accepted for closure with the follow-up recorded as roadmap §8.3 row F17. The generator
   remains UNKNOWN.

## 5. Risks
- Numbering is high-risk (constitution V): the change was reviewed against the race tests above; the statement-order
  capture of U14/U16 was not built.
- Clients that send manual numbers outside the new character or format rules now get 400 (U3).
- Once V34 is on the classpath it is applied at the next startup of any environment (no target pin); a later
  migration must be numbered above 34.
- Mixed formats coexist permanently; reports and searches must not assume one format.
- MONTHLY/YEARLY boundaries depend on the JDK's own time-zone rules for `Africa/Cairo` (summer time since 2023,
  UTC+3). `java.time` reads the JDK's bundled `tzdb.dat`, not the OS tzdata; the 2023 Egyptian rule is in tzdata 2023c,
  which every JDK 21 release includes (INFERENCE, 2026-10-27). Check the version on the deployed image
  (`ZoneRulesProvider.getVersions("Africa/Cairo")`).
- The parked Ledger `V33__create_bulk_generation_ledger.sql` cannot be restored as version 33 once V34 is applied:
  with `out-of-order=false` and `validate-on-migrate=true`, Flyway refuses a resolved version below the applied one
  and startup fails. Renumber it above 34 (and its parked `FlywayTargetAlreadyAtV33ParkedPostgresTest`) before
  restoring it (INFERENCE from Flyway's validation rules; not run).
- Redis `shipment` (2 min) and `shipmentList` (5 min) cache entries written by the old version are read with
  `downloadFileName = null` until they expire; an unknown field written by the new version does not break the old
  one's reads (RECORDED 2026-10-27: an offline check with the `CacheConfig` serializer; the temporary probe and its
  output were not retained). Evicting
  `edms:shipment*` at deploy and rollback is optional.
- Bulk generation classifies a document-number unique violation as `UNEXPECTED_ERROR` (not retryable, Spec 011). It
  is reachable only through COMPACT-vs-COMPACT overlaps (out of scope); a resubmission succeeds by skipping.
