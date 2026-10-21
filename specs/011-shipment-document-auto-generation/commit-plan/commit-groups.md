# Spec 011 - frozen commit groups (decisions 23 CP-1, 2026-10-20)

Written for: the owner, who gives the commit instruction, and whoever stages the groups. Nothing here is staged or
committed; every commit needs the owner's explicit instruction and own message (no trailer). Stage explicit paths
only; mixed files by hunk (`git add -p` or a prepared patch), checked with `git diff --cached` before each commit;
B02-D5(b)(ii) (the BR-033/BR-015 hunk check) is repeated immediately before each commit.

Build order: **C-A, C-0, C-1, C-2, C-3, C-4b, C-4, C-9, C-5, C-6, C-10, C-11, C-8, C-12, C-13**. B02-D5(a) since EV-R20-21: states C-0..C-11 use HEAD's `pom.xml` (C-A is committed); C-13 adds the working-tree `pom.xml`. C-A is committed:
`5f54fabb69579d6892065563db7accab6618e9c7` (2026-10-20, under the owner's authorization of decisions 28 E2E-D10). C-B is the owner's own and
independent. C-7 and the "never" list are not committed with v1. B02-D5(a): every cumulative state from C-0 to C-11
was assembled from HEAD (`git archive`) plus C-A's `pom.xml` plus exactly the content below and passed
`mvn -o -q -DskipTests test-compile` (`evidence.md` EV-R15-7; rerun on the current lists and source: EV-R17-9). Hunk positions are the diff segments of the
working-tree file against HEAD ("op n", "new lines a-b" are 0-based line ranges of the working-tree file).

## C-A - BR-033 dependency pins (owner)

- `pom.xml` (whole diff: Spring Boot parent 4.1.1, `lombok.version` 1.18.48, new `tomcat.version` 11.0.25)
- `BUG-REGISTRY.md` hunk @56 (BR-033 row); `SECURITY-HANDOFF.md` hunk @210 (BR-033 Option B note)

## C-B - BR-015 policy notes (owner; documentation only, no build input)

- `BUG-REGISTRY.md` hunk @68 (BR-015 row); `SECURITY-HANDOFF.md` hunk @127 (BR-015 update)

## C-0 - Outbox fast path (AUD-27)

- `src/main/java/com/almanara/edms/common/outbox/service/OutboxMessagePublisher.java`
- `src/test/java/com/almanara/edms/common/outbox/service/OutboxFastPathAsyncTest.java`
- hunk of `src/main/resources/application.properties`: op2 lines 150-155

## C-1 - Shipment defaults (V29, FX-05)

- `src/main/java/com/almanara/edms/document/template/repository/PublishedFormat.java`
- `src/main/java/com/almanara/edms/document/template/repository/TemplateVersionRepository.java`
- `src/main/java/com/almanara/edms/document/type/DocumentTypeController.java`
- `src/main/java/com/almanara/edms/document/type/DocumentTypeMapper.java`
- `src/main/java/com/almanara/edms/document/type/DocumentTypeReadiness.java`
- `src/main/java/com/almanara/edms/document/type/ShipmentDefaultsService.java`
- `src/main/java/com/almanara/edms/document/type/dto/ShipmentDefaultDetail.java`
- `src/main/java/com/almanara/edms/document/type/dto/ShipmentDefaultSummary.java`
- `src/main/java/com/almanara/edms/document/type/dto/ShipmentDefaultView.java`
- `src/main/java/com/almanara/edms/document/type/dto/ShipmentDefaultsRequest.java`
- `src/main/java/com/almanara/edms/document/type/entity/DocumentType.java`
- `src/main/resources/db/migration/V29__add_shipment_default_to_document_types.sql`
- `src/test/java/com/almanara/edms/document/type/DocumentTypeShipmentDefaultMigrationPostgresTest.java`
- `src/test/java/com/almanara/edms/document/type/ShipmentDefaultsAuthorizationTest.java`
- `src/test/java/com/almanara/edms/document/type/ShipmentDefaultsConcurrencyPostgresTest.java`
- `src/test/java/com/almanara/edms/document/type/ShipmentDefaultsRepositoryIT.java`
- `src/test/java/com/almanara/edms/document/type/ShipmentDefaultsServiceTest.java`
- `src/test/java/com/almanara/edms/support/V1ChainPostgres.java`
- hunk of `src/main/java/com/almanara/edms/document/type/DocumentTypeRepository.java`: op1
- hunk of `src/main/java/com/almanara/edms/document/type/DocumentTypeRepository.java`: op2
- hunk of `src/main/java/com/almanara/edms/document/type/DocumentTypeRepository.java`: op4

## C-2 - Saved selection and strict access (V30)

- `src/main/java/com/almanara/edms/document/selection/ShipmentGenerationAccess.java`
- `src/main/java/com/almanara/edms/shipment/controller/ShipmentDocumentSelectionController.java`
- `src/main/java/com/almanara/edms/shipment/dto/EffectiveSelection.java`
- `src/main/java/com/almanara/edms/shipment/dto/ShipmentDocumentSelectionRequest.java`
- `src/main/java/com/almanara/edms/shipment/dto/ShipmentDocumentSelectionResponse.java`
- `src/main/java/com/almanara/edms/shipment/entity/ShipmentDocumentSelection.java`
- `src/main/java/com/almanara/edms/shipment/repository/ShipmentDocumentSelectionRepository.java`
- `src/main/java/com/almanara/edms/shipment/repository/ShipmentRepository.java`
- `src/main/java/com/almanara/edms/shipment/service/ShipmentDocumentSelectionService.java`
- `src/main/resources/db/migration/V30__create_shipment_document_selections.sql`
- `src/test/java/com/almanara/edms/document/engine/service/DocumentDataResolverShipmentTableNamesByIdTest.java`
- `src/test/java/com/almanara/edms/document/selection/ShipmentGenerationAccessTest.java`
- `src/test/java/com/almanara/edms/shipment/ShipmentDocumentSelectionMigrationPostgresTest.java`
- `src/test/java/com/almanara/edms/shipment/ShipmentDocumentSelectionRepositoryIT.java`
- `src/test/java/com/almanara/edms/shipment/controller/ShipmentDocumentSelectionAuthorizationTest.java`
- `src/test/java/com/almanara/edms/shipment/service/ShipmentDocumentSelectionServiceTest.java`
- hunk of `src/main/java/com/almanara/edms/document/engine/service/DocumentDataResolver.java`: op2
- hunk of `src/main/java/com/almanara/edms/document/engine/service/DocumentDataResolver.java`: op5

## C-3 - Shipment custom values (V31, FX-02)

- `src/main/java/com/almanara/edms/document/engine/service/DataFetcherService.java`
- `src/main/java/com/almanara/edms/document/generated/DocumentDataAuditSummary.java`
- `src/main/java/com/almanara/edms/document/selection/RuntimeValuesPrecedence.java`
- `src/main/java/com/almanara/edms/shipment/controller/ShipmentCustomValuesController.java`
- `src/main/java/com/almanara/edms/shipment/entity/Shipment.java`
- `src/main/java/com/almanara/edms/shipment/mapper/ShipmentMapper.java`
- `src/main/java/com/almanara/edms/shipment/service/ShipmentCustomValuesService.java`
- `src/main/resources/db/migration/V31__add_custom_values_to_shipments.sql`
- `src/test/java/com/almanara/edms/document/engine/service/DataFetcherExcludedFieldsTest.java`
- `src/test/java/com/almanara/edms/document/generated/entity/RuntimeValuesConverterTest.java`
- `src/test/java/com/almanara/edms/document/selection/RuntimeValuesPrecedenceTest.java`
- `src/test/java/com/almanara/edms/shipment/ShipmentCustomValuesConcurrencyPostgresTest.java`
- `src/test/java/com/almanara/edms/shipment/ShipmentCustomValuesMigrationPostgresTest.java`
- `src/test/java/com/almanara/edms/shipment/controller/ShipmentCustomValuesAuthorizationTest.java`
- `src/test/java/com/almanara/edms/shipment/dto/ShipmentDtosCustomValuesContractTest.java`
- `src/test/java/com/almanara/edms/shipment/service/ShipmentCustomValuesDataLossGuardTest.java`
- `src/test/java/com/almanara/edms/shipment/service/ShipmentCustomValuesServiceTest.java`

## C-4b - Runtime-values update fix (B02-D2)

- `src/test/java/com/almanara/edms/document/generated/GeneratedDocumentMapperRuntimeValuesTest.java`
- hunk of `src/main/java/com/almanara/edms/document/generated/GeneratedDocumentMapper.java`: op1

## C-4 - Bulk marker and snapshot methods (V32)

- `src/main/java/com/almanara/edms/document/generated/entity/GeneratedDocument.java`
- `src/main/resources/db/migration/V32__add_bulk_generated_to_generated_documents.sql`
- `src/test/java/com/almanara/edms/document/generated/GeneratedDocumentBulkGeneratedMigrationPostgresTest.java`
- `src/test/java/com/almanara/edms/document/generated/GeneratedDocumentBulkGeneratedProtectionTest.java`
- `src/test/java/com/almanara/edms/document/generated/GeneratedDocumentBulkSnapshotTest.java`
- `src/test/java/com/almanara/edms/support/V1ChainPostgresTest.java`
- hunk of `src/main/java/com/almanara/edms/document/generated/GeneratedDocumentMapper.java`: op0
- hunk of `src/main/java/com/almanara/edms/document/generated/GeneratedDocumentMapper.java`: op2
- hunk of `src/main/java/com/almanara/edms/document/generated/GeneratedDocumentRepository.java`: op0 lines 36-43
- hunk of `src/main/java/com/almanara/edms/document/generated/GeneratedDocumentService.java`: op2

## C-9 - Flyway pin at V32 (FX-01)

- `src/test/java/com/almanara/edms/migration/ComposeFlywayOverridesTest.java`
- `src/test/java/com/almanara/edms/migration/FlywayTargetGuardTest.java`
- `src/test/java/com/almanara/edms/migration/FlywayTargetPostgresTest.java`
- hunk of `src/main/resources/application.properties`: op0

## C-5 - Error classification

- `src/main/java/com/almanara/edms/common/exception/LockNotAvailableClassifier.java`
- `src/main/java/com/almanara/edms/document/generated/NoPublishedTemplateException.java`
- `src/main/java/com/almanara/edms/document/numbering/NumberingInactiveException.java`
- `src/main/java/com/almanara/edms/document/numbering/NumberingService.java`
- `src/test/java/com/almanara/edms/common/exception/LockNotAvailableClassifierTest.java`
- `src/test/java/com/almanara/edms/common/exception/LockNotAvailablePostgresTest.java`
- `src/test/java/com/almanara/edms/document/generated/GeneratedDocumentCreateReadinessTest.java`
- `src/test/java/com/almanara/edms/document/generated/GeneratedDocumentRequeueTest.java`
- `src/test/java/com/almanara/edms/document/numbering/NumberingServiceTest.java`
- hunk of `src/main/java/com/almanara/edms/document/generated/GeneratedDocumentService.java`: op0
- hunk of `src/main/java/com/almanara/edms/document/generated/GeneratedDocumentService.java`: op1

## C-6 - Bulk core (orchestrator, executor, controllers, bounds, retry-all, reconciliation, tests)

- `src/main/java/com/almanara/edms/document/engine/controller/ShipmentBulkGenerationController.java`
- `src/main/java/com/almanara/edms/document/engine/controller/ShipmentBulkReconciliationController.java`
- `src/main/java/com/almanara/edms/document/engine/controller/ShipmentBulkRetryFailedController.java`
- `src/main/java/com/almanara/edms/document/engine/ledger/BulkTransactionRunner.java`
- `src/main/java/com/almanara/edms/document/engine/service/BulkDuplicates.java`
- `src/main/java/com/almanara/edms/document/engine/service/BulkFailureClassifier.java`
- `src/main/java/com/almanara/edms/document/engine/service/BulkRequestLimiter.java`
- `src/main/java/com/almanara/edms/document/engine/service/ItemDecision.java`
- `src/main/java/com/almanara/edms/document/engine/service/ShipmentBulkGenerationService.java`
- `src/main/java/com/almanara/edms/document/engine/service/ShipmentBulkItemExecutor.java`
- `src/main/java/com/almanara/edms/document/engine/service/ShipmentBulkReconciliationService.java`
- `src/main/java/com/almanara/edms/document/selection/DocumentSelectionService.java`
- `src/main/java/com/almanara/edms/shipment/dto/BulkItemOutcome.java`
- `src/main/java/com/almanara/edms/shipment/dto/BulkOrigin.java`
- `src/main/java/com/almanara/edms/shipment/dto/DistinctDocumentTypes.java`
- `src/main/java/com/almanara/edms/shipment/dto/ShipmentBulkGenerationRequest.java`
- `src/main/java/com/almanara/edms/shipment/dto/ShipmentBulkGenerationResponse.java`
- `src/main/java/com/almanara/edms/shipment/dto/ShipmentBulkItemRequest.java`
- `src/main/java/com/almanara/edms/shipment/dto/ShipmentBulkItemResult.java`
- `src/main/java/com/almanara/edms/shipment/dto/ShipmentBulkReconciliationResponse.java`
- `src/main/java/com/almanara/edms/shipment/dto/ShipmentBulkRetryFailedRequest.java`
- `src/test/java/com/almanara/edms/audit/AuditLogServiceSerializationFailureTest.java`
- `src/test/java/com/almanara/edms/document/engine/controller/BulkGenerationReconciliationTest.java`
- `src/test/java/com/almanara/edms/document/engine/controller/ShipmentBulkAuthorizationIT.java`
- `src/test/java/com/almanara/edms/document/engine/controller/ShipmentBulkGenerationControllerTest.java`
- `src/test/java/com/almanara/edms/document/engine/controller/ShipmentBulkGenerationIT.java`
- `src/test/java/com/almanara/edms/document/engine/controller/ShipmentBulkRetryFailedControllerTest.java`
- `src/test/java/com/almanara/edms/document/engine/ledger/BulkTransactionRunnerPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/ledger/BulkTransactionRunnerTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkFailureClassifierTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkRequestLimiterTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkTestSupport.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkTransactionRunnerClassificationTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/DocumentDataResolverSharedTablesTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/RecordingTransactionManager.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkConcurrencyPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkGenerationPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkGenerationRetryTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkGenerationServiceTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkGenerationTransactionTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkItemBoundsPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkItemExecutorCreateTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkItemExecutorTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkLostAckPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkQueryCountPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkReconciliationPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkRetryAllPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkRetryAtomicityPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkRetryFailedServiceTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkRetryLostRacePostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/ShipmentBulkSnapshotConsistencyPostgresTest.java`
- `src/test/java/com/almanara/edms/document/generated/GeneratedDocumentRetryFailedCandidatesPostgresTest.java`
- `src/test/java/com/almanara/edms/document/type/DocumentTypeDefaultTemplateLoadingPostgresTest.java`
- `src/test/java/com/almanara/edms/evidence/AppDatasourceLockEvidencePostgresTest.java`
- `src/test/java/com/almanara/edms/evidence/BulkManualLockOrderPostgresTest.java`
- `src/test/java/com/almanara/edms/shipment/dto/ShipmentBulkGenerationDtoValidationTest.java`
- `src/test/java/com/almanara/testfixtures/bulkrunner/BulkRunnerEntities.java`
- hunk of `src/main/java/com/almanara/edms/document/engine/service/DocumentDataResolver.java`: op0
- hunk of `src/main/java/com/almanara/edms/document/engine/service/DocumentDataResolver.java`: op1
- hunk of `src/main/java/com/almanara/edms/document/engine/service/DocumentDataResolver.java`: op3
- hunk of `src/main/java/com/almanara/edms/document/engine/service/DocumentDataResolver.java`: op4
- hunk of `src/main/java/com/almanara/edms/document/generated/GeneratedDocumentRepository.java`: op0 lines 43-62
- hunk of `src/main/java/com/almanara/edms/document/generated/GeneratedDocumentRepository.java`: op1
- hunk of `src/main/java/com/almanara/edms/document/type/DocumentTypeRepository.java`: op0
- hunk of `src/main/java/com/almanara/edms/document/type/DocumentTypeRepository.java`: op3
- hunk of `src/main/resources/application.properties`: op2 lines 155-161

## C-10 - LibreOffice container test, loopback bind (O6)

- `src/test/java/com/almanara/edms/document/engine/service/LibreOfficeExternalImageContainerTest.java`

## C-11 - DOC-GAP fixes (eighth to eleventh sessions)

- `src/main/java/com/almanara/edms/document/engine/service/DocumentConversionService.java`
- `src/main/java/com/almanara/edms/document/selection/DocumentSelectionController.java`
- hunk of `src/main/java/com/almanara/edms/hr/employee/service/EmployeeService.java`: op0
- hunk of `src/main/java/com/almanara/edms/hr/employee/service/EmployeeService.java`: op1
- hunk of `src/main/java/com/almanara/edms/hr/employee/service/EmployeeService.java`: op2
- `src/main/java/com/almanara/edms/security/principal/AppUserPrincipal.java` (tenth session, DL-20)
- `src/main/java/com/almanara/edms/security/repository/PermissionRepository.java` (tenth session, DL-19)
- `src/main/java/com/almanara/edms/security/service/PermissionService.java`
- `src/main/java/com/almanara/edms/security/service/RoleService.java`
- `src/main/java/com/almanara/edms/settings/controller/SystemSettingController.java`
- `src/main/resources/application-dev.properties`
- `src/main/resources/application-prod.properties`
- `src/test/java/com/almanara/edms/document/engine/service/LibreOfficeTimeoutPropertyTest.java`
- `src/test/java/com/almanara/edms/document/selection/DocumentSelectionAuthorizationTest.java`
- `src/test/java/com/almanara/edms/hr/employee/service/EmployeeServiceRoleGrantTest.java`
- `src/test/java/com/almanara/edms/security/PermissionCatalogueConsistencyPostgresTest.java`
- `src/test/java/com/almanara/edms/security/PermissionRenameGrantLockPostgresTest.java` (tenth session, DL-19)
- `src/test/java/com/almanara/edms/security/principal/AppUserPrincipalTest.java` (tenth session, DL-20)
- `src/test/java/com/almanara/edms/security/service/PermissionServiceSystemNameTest.java`
- `src/test/java/com/almanara/edms/security/service/RoleServiceNeverOnboardableTest.java`
- `src/test/java/com/almanara/edms/security/service/RoleServicePermissionGrantTest.java` (tenth session, DL-19)
- hunk of `src/main/resources/application.properties`: op1

## C-8 - Spec 011 records and repository notes

- `README.md` (both hunks: `*IT` list, PowerShell variables), staged from `D:\AlmanaraEDMS\spec011-evidence\preF\README.md`: the working-tree `*IT` list also names `E2eFindingsRegressionIT`, which is C-13
- `BUG-REGISTRY.md` hunks @76 (BR-040 note) and @86 (BR-042 row); `SECURITY-HANDOFF.md` hunk @197 (section 7a)
- `specs/011-shipment-document-auto-generation/spec.md` (tracked, modified) and every untracked file of that folder except the eight `archive/` files (never committed by this work: execution-plan section 11; see the last section):
  - `specs/011-shipment-document-auto-generation/architecture.md`
  - `specs/011-shipment-document-auto-generation/commit-plan/commit-groups.md`
  - the thirteenth-session record folder `e2e/` (added 2026-10-20, decisions 27; no secrets, see `e2e/README.md`); the 10
    `e2e/tools/*.py` files are ignored by `.gitignore` (`*.py`) and are staged with `git add -f` naming each path
    (decisions 28 E2E-D15; never a directory or a glob):
    - `specs/011-shipment-document-auto-generation/e2e/README.md`
    - `specs/011-shipment-document-auto-generation/e2e/e2e-compose.yml`
    - `specs/011-shipment-document-auto-generation/e2e/edms-e2e.postman_collection.json`
    - `specs/011-shipment-document-auto-generation/e2e/edms-e2e.postman_environment.template.json`
    - `specs/011-shipment-document-auto-generation/e2e/endpoint-inventory.json`
    - `specs/011-shipment-document-auto-generation/e2e/files/gov.pdf`
    - `specs/011-shipment-document-auto-generation/e2e/files/not-a-workbook.xlsx`
    - `specs/011-shipment-document-auto-generation/e2e/files/signature.png`
    - `specs/011-shipment-document-auto-generation/e2e/files/template.xlsx`
    - `specs/011-shipment-document-auto-generation/e2e/results/concurrency-final.json`
    - `specs/011-shipment-document-auto-generation/e2e/results/endpoint-results.md`
    - `specs/011-shipment-document-auto-generation/e2e/results/findings-map.json`
    - `specs/011-shipment-document-auto-generation/e2e/results/newman-final.junit.xml`
    - `specs/011-shipment-document-auto-generation/e2e/results/side-effects-final.txt`
    - `specs/011-shipment-document-auto-generation/e2e/side-effects.sql`
    - `specs/011-shipment-document-auto-generation/e2e/tools/run.sh`
    - `specs/011-shipment-document-auto-generation/e2e/tools/concurrency.py` (`git add -f`)
    - `specs/011-shipment-document-auto-generation/e2e/tools/findings_map.py` (`git add -f`)
    - `specs/011-shipment-document-auto-generation/e2e/tools/flows.py` (`git add -f`)
    - `specs/011-shipment-document-auto-generation/e2e/tools/flows_special.py` (`git add -f`)
    - `specs/011-shipment-document-auto-generation/e2e/tools/gen.py` (`git add -f`)
    - `specs/011-shipment-document-auto-generation/e2e/tools/inventory.py` (`git add -f`)
    - `specs/011-shipment-document-auto-generation/e2e/tools/probe_lib.py` (`git add -f`)
    - `specs/011-shipment-document-auto-generation/e2e/tools/report.py` (`git add -f`)
    - `specs/011-shipment-document-auto-generation/e2e/tools/resources.py` (`git add -f`)
    - `specs/011-shipment-document-auto-generation/e2e/tools/summ.py` (`git add -f`)
  - `specs/011-shipment-document-auto-generation/decisions.md`
  - `specs/011-shipment-document-auto-generation/evidence.md`
  - `specs/011-shipment-document-auto-generation/execution-plan.md`
  - `specs/011-shipment-document-auto-generation/final-plan.md`
  - `specs/011-shipment-document-auto-generation/m01/M01BulkMeasurementPostgresTest-b.java.txt`
  - `specs/011-shipment-document-auto-generation/m01/M01BulkMeasurementPostgresTest.java.txt`
  - `specs/011-shipment-document-auto-generation/m01/results-after-aud27.txt`
  - `specs/011-shipment-document-auto-generation/m01/results.txt`
  - `specs/011-shipment-document-auto-generation/opdb1/RUN-SHEET.md` (fourteenth session, OPDB-1 operator procedure)
  - `specs/011-shipment-document-auto-generation/opdb1/opdb1-readonly.sql`
  - `specs/011-shipment-document-auto-generation/operator-handoff-db-status.md`
  - `specs/011-shipment-document-auto-generation/operator-seed-permissions.txt`
  - `specs/011-shipment-document-auto-generation/plan.md`
  - `specs/011-shipment-document-auto-generation/proposals/post-v32-generated-document-purge.sql`
  - `specs/011-shipment-document-auto-generation/proposals/post-v32-seed-corrections.sql`
  - `specs/011-shipment-document-auto-generation/release-readiness.md` (fifteenth session: gate criteria, OPDB-1 handoff, external verification)
  - `specs/011-shipment-document-auto-generation/session-handoff.md`
  - `specs/011-shipment-document-auto-generation/tasks.md`

## C-12 - System documentation (`docs/`)

- `docs/CHANGELOG.md`
- `docs/DOCUMENTATION-INDEX.md`
- `docs/README.md`
- `docs/api/README.md`
- `docs/architecture/README.md`
- `docs/architecture/architecture-and-decisions.md`
- `docs/development/setup-guide.md`
- `docs/operations/admin-operations-guide.md`
- `docs/requirements/BRD.md`
- `docs/requirements/SRS.md`
- `docs/requirements/api-catalogue.md`
- `docs/requirements/data-model.md`
- `docs/requirements/validation-rules.md`
- `docs/security/README.md`
- `docs/security/roles-and-permissions.md`
- `docs/traceability/feature-inventory.md`
- `docs/traceability/test-inventory.md`
- `docs/traceability/traceability-matrices.md`
- `docs/user-manual/README.md`
- `docs/user-manual/getting-started.md`
- `docs/user-manual/user-manual.md`

## C-13 - E2E defect fixes F1-F13 and decision O1 (decisions 28; after C-12 because it shares `EmployeeService` with C-11)

- `pom.xml` (the `micrometer-registry-prometheus` dependency; the only diff against HEAD once C-A is committed)
- `src/main/java/com/almanara/edms/audit/service/AuditLogService.java`
- `src/main/java/com/almanara/edms/common/config/SecurityConfig.java`
- `src/main/java/com/almanara/edms/common/web/GlobalExceptionHandler.java`
- `src/main/java/com/almanara/edms/document/engine/messaging/DocumentGenerationConsumer.java`
- `src/main/java/com/almanara/edms/document/template/service/TemplateVersionService.java`
- `src/main/java/com/almanara/edms/file/exception/StorageObjectNotFoundException.java`
- `src/main/java/com/almanara/edms/file/service/LocalFileStorageService.java`
- `src/main/java/com/almanara/edms/file/service/R2FileStorageService.java`
- `src/main/java/com/almanara/edms/hr/employee/controller/EmployeeController.java`
- `src/main/java/com/almanara/edms/security/service/PasswordResetService.java`
- `src/main/java/com/almanara/edms/shipment/controller/GovernmentFileController.java` (F13, decisions 28 E2E-D13)
- `src/main/java/com/almanara/edms/shipment/repository/GovernmentFileRepository.java`
- `src/main/java/com/almanara/edms/shipment/service/GovernmentFileService.java`
- `src/main/java/com/almanara/edms/shipment/service/ShipmentService.java`
- the 19 mappers (F5; `NumberingConfigurationMapper` also R20-3):
  - `src/main/java/com/almanara/edms/certificatetype/CertificateTypeMapper.java`
  - `src/main/java/com/almanara/edms/company/CompanyMapper.java`
  - `src/main/java/com/almanara/edms/shipment/mapper/ContainerMapper.java`
  - `src/main/java/com/almanara/edms/hr/employee/mapper/EmployeeMapper.java`
  - `src/main/java/com/almanara/edms/freightforwarder/FreightForwarderMapper.java`
  - `src/main/java/com/almanara/edms/incoterm/IncotermMapper.java`
  - `src/main/java/com/almanara/edms/inspectioncompany/InspectionCompanyMapper.java`
  - `src/main/java/com/almanara/edms/notifyparty/NotifyPartyMapper.java`
  - `src/main/java/com/almanara/edms/document/numbering/NumberingConfigurationMapper.java`
  - `src/main/java/com/almanara/edms/packingtype/PackingTypeMapper.java`
  - `src/main/java/com/almanara/edms/paymentterm/PaymentTermMapper.java`
  - `src/main/java/com/almanara/edms/port/PortMapper.java`
  - `src/main/java/com/almanara/edms/productspec/ProductSpecificationMapper.java`
  - `src/main/java/com/almanara/edms/shippingline/ShippingLineMapper.java`
  - `src/main/java/com/almanara/edms/shippingmark/ShippingMarkTemplateMapper.java`
  - `src/main/java/com/almanara/edms/shippingterm/ShippingTermMapper.java`
  - `src/main/java/com/almanara/edms/standardclause/StandardClauseMapper.java`
  - `src/main/java/com/almanara/edms/supplier/SupplierMapper.java`
  - `src/main/java/com/almanara/edms/unitofmeasure/UnitOfMeasureMapper.java`
- `src/test/java/com/almanara/edms/common/dto/EntityMapperNotNullUpdateGuardTest.java`
- `src/test/java/com/almanara/edms/common/web/E2eFindingsRegressionIT.java`
- `src/test/java/com/almanara/edms/document/engine/messaging/DocumentGenerationConsumerTest.java`
- `src/test/java/com/almanara/edms/document/template/service/TemplateVersionPublishFileCheckTest.java`
- `src/test/java/com/almanara/edms/file/service/StorageObjectNotFoundTest.java`
- `src/test/java/com/almanara/edms/security/service/PasswordResetServiceTest.java`
- `src/test/java/com/almanara/edms/shipment/service/ShipmentChildWriteCacheEvictionTest.java` (F13 scoped-method eviction)
- hunk of `src/main/java/com/almanara/edms/hr/employee/service/EmployeeService.java`: op3 (the `delete` method: `getOrThrow` + `ConflictException`; ops 0-2 are C-11)
- `docs/api/authentication.md` (reset-password 400)
- `README.md`: the working-tree file, which adds `E2eFindingsRegressionIT` to the `*IT` list on top of C-8's version (review R22 finding 2)
- hunks of C-12 files that name F1-F12 / O1: `docs/CHANGELOG.md` (the "Defects found by the Spec 011 end-to-end run"
  entry), `docs/requirements/SRS.md` (FR-OPS-01, NFR-OBS-01 rows), `docs/user-manual/user-manual.md` (section 6.4 sentence, F13), `docs/operations/admin-operations-guide.md` (Metrics
  row), `docs/traceability/feature-inventory.md` (FEAT-03, FEAT-09, FEAT-19 rows; FEAT-19 includes F13), `docs/traceability/test-inventory.md`
  (rows of the new classes and the counts they change). Staging rule: C-12 is staged from the pre-C-13 snapshot of
  these files (`D:\AlmanaraEDMS\spec011-evidence\preF\`, rebuilt after the scratch loss: evidence EV-R20-10), C-13 then stages the working-tree file.

## C-7 - Parked (exclusion set X, blob IDs in `D:\AlmanaraEDMS\spec011-evidence\tools\X.blobs`, unchanged on 2026-10-21; never in v1)

- `src/main/resources/db/migration/V33__create_bulk_generation_ledger.sql`
- `src/main/java/com/almanara/edms/document/engine/ledger/BulkGenerationLedger.java`
- `src/main/java/com/almanara/edms/document/engine/service/BulkAcceptanceService.java`
- `src/main/java/com/almanara/edms/document/engine/service/BulkItemProtocol.java`
- `src/test/java/com/almanara/edms/document/engine/ledger/BulkGenerationLedgerPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/ledger/BulkGenerationLedgerSchemaPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkAcceptancePostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkAcceptanceServiceTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkAcceptanceUncertainOutcomeTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkItemProtocolPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkItemProtocolTest.java`
- `src/test/java/com/almanara/edms/evidence/BulkItemProtocolApplicationPathPostgresTest.java`
- `src/test/java/com/almanara/edms/evidence/BulkItemProtocolGateLockOrderPostgresTest.java`
- `src/test/java/com/almanara/edms/evidence/GateProtocolScratchPostgresTest.java`
- `src/test/java/com/almanara/edms/migration/FlywayTargetAlreadyAtV33ParkedPostgresTest.java`

## Never committed by this work (protected: owner's own, other specs, or execution-plan section 11)

- `.claude/agents/opus-reviewer.md`
- `.claude/agents/sonnet-implementer.md`
- `.claude/settings.json`
- `EDMS-BUG-AUDIT.md`
- `specs/004-document-engine-hardening/handoff.md`
- `specs/006-email-delivery-hardening/handoff.md`
- `specs/009-remote-main-integration/checklists/requirements.md`
- `specs/009-remote-main-integration/contracts/api-behavior.md`
- `specs/009-remote-main-integration/data-model.md`
- `specs/009-remote-main-integration/handoff.md`
- `specs/009-remote-main-integration/plan.md`
- `specs/009-remote-main-integration/quickstart.md`
- `specs/009-remote-main-integration/research.md`
- `specs/009-remote-main-integration/spec.md`
- `specs/009-remote-main-integration/tasks.md`
- `specs/010-post-merge-integration-hardening/commit-plan/05_GlobalExceptionHandler.java.patch`
- `specs/010-post-merge-integration-hardening/commit-plan/05_application.properties.patch`
- `specs/010-post-merge-integration-hardening/commit-plan/07_EmailController.java.patch`
- `specs/010-post-merge-integration-hardening/commit-plan/08_EmailController.java.patch`
- `specs/010-post-merge-integration-hardening/commit-plan/08_GlobalExceptionHandler.java.patch`
- `specs/010-post-merge-integration-hardening/commit-plan/08_NumberingService.java.patch`
- `specs/010-post-merge-integration-hardening/commit-plan/09_NumberingService.java.patch`
- `specs/010-post-merge-integration-hardening/commit-plan/10_application.properties.patch`
- `specs/010-post-merge-integration-hardening/session-handoff.md`
- `specs/011-shipment-document-auto-generation/archive/2026-10-15-pre-rebuild/SHA256SUMS.txt` (this and the next seven:
  execution-plan section 11 excludes `archive/` from this work; they were listed in C-8 until 2026-10-21, where the
  `spec.md` entry cited "decisions 24 CP-2", which has no matching decision record; evidence EV-R21-6, owner decision
  `decisions.md` 30 CP-1a)
- `specs/011-shipment-document-auto-generation/archive/2026-10-15-pre-rebuild/architecture.md`
- `specs/011-shipment-document-auto-generation/archive/2026-10-15-pre-rebuild/decisions.md`
- `specs/011-shipment-document-auto-generation/archive/2026-10-15-pre-rebuild/evidence.md`
- `specs/011-shipment-document-auto-generation/archive/2026-10-15-pre-rebuild/plan.md`
- `specs/011-shipment-document-auto-generation/archive/2026-10-15-pre-rebuild/session-handoff.md`
- `specs/011-shipment-document-auto-generation/archive/2026-10-15-pre-rebuild/spec.md`
- `specs/011-shipment-document-auto-generation/archive/2026-10-15-pre-rebuild/tasks.md`
