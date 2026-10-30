# Traceability matrices

Version 1.1, 2026-10-30 (1.0: 2026-10-19). Describes the committed `main` at `5f7a242` (RECORDED: the session-start
repository snapshot and the owner's instruction; not independently verified in this phase); local uncommitted changes
present at that snapshot are not described. Test pass results in this file are REPORTED; test-class existence is
VERIFIED only where stated. IDs: BRQ (business requirement, [BRD](../requirements/BRD.md)), FR / NFR
([SRS](../requirements/SRS.md)), FEAT and FLOW ([feature inventory](feature-inventory.md)), UM (user-manual section,
[user manual](../user-manual/user-manual.md)), DOC-GAP (gaps found by this documentation). Status legend:
[index](../DOCUMENTATION-INDEX.md#status-legend). Test evidence: the final v1 run, Spec 011 EV-R18-14 (275 classes, 2592
tests, 0 failures; REPORTED) — [test inventory](test-inventory.md). A later run (2026-10-30: 294 classes, 2,823 tests,
0 failures, Amazon Corretto 21.0.13.0.11; REPORTED, handoff §6, roadmap §14.6) is recorded as non-qualifying for
Spec 015 D15-17 (roadmap §14.6; RECORDED); D15-17 stays OPEN for the committed tree.

## 1. BRD to SRS

| BRQ | SRS requirements | Features |
|---|---|---|
| BRQ-01 | FR-SEC-01..06, NFR-SEC-01, NFR-SEC-04 | FEAT-01..03 |
| BRQ-02 | FR-SEC-07..09, NFR-SEC-02, NFR-SEC-03 | FEAT-04..06 |
| BRQ-03 | FR-AUD-01..03, NFR-SEC-07 | FEAT-07 |
| BRQ-04 | FR-SET-01 | FEAT-08 |
| BRQ-05 | FR-MD-01..02 | FEAT-10..14 |
| BRQ-06 | FR-ORD-01..04 | FEAT-15 |
| BRQ-07 | FR-SHP-01..05 | FEAT-16..19 |
| BRQ-08 | FR-DOC-01..07 | FEAT-20..22 |
| BRQ-09 | FR-GEN-01..12, NFR-SEC-05, NFR-REL-01, NFR-LIM-01 | FEAT-23..26 |
| BRQ-10 | FR-BLK-01..09, NFR-PERF-01..02, NFR-CAP-01 | FEAT-27..32 |
| BRQ-11 | FR-EML-01..06, NFR-SEC-06 | FEAT-33, FEAT-34, FEAT-40 |
| BRQ-12 | FR-HR-01..04, FR-FIN-01..05 | FEAT-35..37, FEAT-39 |
| BRQ-13 | FR-REP-01, FR-OPS-01, NFR-OBS-01 | FEAT-09, FEAT-38 |
| BRQ-14 | FR-DOC-02, FR-DOC-08, FR-GEN-08, FR-EML-02 | FEAT-20, FEAT-24 |

Every BRQ has at least one FR; every FR section of the SRS traces to a BRQ (checked: no orphan FR group).

## 2. SRS to code, API and data model

| SRS | Main code | API (prefix `/api/v1`) | Tables |
|---|---|---|---|
| FR-SEC-01..04 | `security.service.AuthService`, `RefreshTokenService`, `security.jwt.JwtAuthenticationFilter`, `TokenBlacklistService` | `auth/login`, `auth/refresh`, `auth/logout`, `auth/logout-all` | users, refresh_tokens |
| FR-SEC-05 | `AuthService.register` | `auth/register` | users, user_roles, roles |
| FR-SEC-06 | `PasswordResetService` | `auth/forgot-password`, `auth/reset-password` | password_reset_tokens, email_templates |
| FR-SEC-07 | `LoginThrottleService` | auth endpoints | (Redis) |
| FR-SEC-08 | `UserService`, `UserController` | `users/**` | users, user_roles |
| FR-SEC-09 | `RoleService`, `PermissionService` | `roles/**`, `permissions/**` | roles, permissions, role_permissions |
| FR-AUD-01..03 | `audit.*` (`AuditAspect`, `AuditLogService`, `EntityAuditSnapshot`) | `audit-logs/**` | audit_logs |
| FR-SET-01 | `settings.*` | `settings/**` | system_settings |
| FR-OPS-01 | `common.config.SecurityConfig` | `/actuator/*` | — |
| FR-MD-01..02 | 24 master-data packages, `common.web.AbstractCrudController`, `common.service.AbstractCrudService`, `common.filter.GenericSpecificationBuilder` | one resource each ([catalogue](../requirements/api-catalogue.md)) | one table each, V26-V28 indexes |
| FR-ORD-01..04 | `order.service.OrderService` | `orders/**`, `customers/{id}/orders` | orders, order_items |
| FR-SHP-01..03 | `shipment.service.ShipmentService` | `shipments/**`, `containers/**` | shipments, containers |
| FR-SHP-04 | `ShipmentService`, `GeneratedDocumentService` | `shipments/{id}/documents/{documentId}` | shipment_documents, generated_documents |
| FR-SHP-05 | `shipment.controller.GovernmentFileController` | `shipments/{id}/government-files/**` | government_files |
| FR-DOC-01..03 | `document.type.*`, `document.numbering.NumberingService` | `document-types/**`, `numbering/**` | document_types, numbering_configurations, sequence_numbers |
| FR-DOC-04..06 | `document.template.*` (`TemplateService`, `TemplateVersionService`, `TemplateMappingService`) | `templates/**`, `template-versions/**`, `template-mapper/**`, `document-templates/**` | templates, template_versions, document_templates |
| FR-DOC-07 | `document.selection.*` (`DocumentSelectionService`, `DocumentDataAccess`) | `document-selections/**` | document_selections |
| FR-DOC-08 | `document.generated.GeneratedDocumentService.create`, `document.numbering.NumberingService.checkManualNumber` (VERIFIED 2026-10-30) | `documents` (POST) | generated_documents, numbering_configurations |
| FR-GEN-01..06 | `document.engine.controller.DocumentGenerationController`, `document.engine.messaging.DocumentGenerationConsumer`, `document.engine.service.*`, renderers | `documents/generate`, `documents/{id}/requeue` | generated_documents, outbox_messages |
| FR-GEN-07..11 | `document.generated.GeneratedDocumentService`, `GeneratedDocumentController` | `documents/**` | generated_documents |
| FR-GEN-12 | `document.signature.*` | `signatures/**` | signatures |
| FR-BLK-01 | `document.type.ShipmentDefaultsService` | `document-types/shipment-defaults` | document_types |
| FR-BLK-02 | `shipment.service.ShipmentDocumentSelectionService` | `shipments/{id}/document-selection` | shipment_document_selections |
| FR-BLK-03 | `shipment.service.ShipmentCustomValuesService`, `document.selection.RuntimeValuesPrecedence` | `shipments/{id}/custom-values` | shipments.custom_values |
| FR-BLK-04..09 | `document.engine.service.ShipmentBulkGenerationService`, `ShipmentBulkItemExecutor`, `BulkRequestLimiter`, `document.engine.ledger.BulkTransactionRunner`, `ShipmentBulkReconciliationService` | `shipments/{id}/bulk-document-generation[/retry-failed]` | generated_documents (bulk_generated), outbox_messages |
| FR-EML-01..05 | `email.*` (`EmailService`, `EmailDeliveryWorker`, `JpaEmailDeliveryStore`, `GraphEmailSender`, `EmailSendController`) | `email-templates/**`, `emails`, `email/send/*` | email_templates, email_messages, email_recipients, email_attachments |
| FR-HR-01..04 | `hr.*` (`EmployeeService`) | `departments/**`, `positions/**`, `employees/**` | departments, positions, employees |
| FR-FIN-01..04 | `finance.*` (`FinanceSettingsService`, `FinancialDocumentService`, `FinanceSummaryService`) | `finance-settings`, `finance/summary/**`, `financial-documents/**`, `payment-methods/**`, `expense-categories/**` | finance_settings, finance_summary, financial_documents, payment_methods, expense_categories |
| FR-FIN-05 | — (probes only: `FinanceMoneyRecordProbes`) | — | expenses, payments |
| FR-REP-01 | `reporting.service.ReportingService` | `reports/**` | (reads) |
| NFR-REL-01, async | `common.outbox.service.OutboxMessagePublisher`, `common.config.RabbitMQConfig` | — | outbox_messages |
| NFR-DATA-01 | `src/main/resources/db/migration` V1-V32, V34 (VERIFIED 2026-10-30), `application.properties` | — | all |

## 3. Requirements to tests

Final run EV-R18-14 unless stated. "None" means no behavioural test exists (only the structural authorization guard).
Columns added in v1.1: rows unchanged since v1.0 keep their legacy status code and leave the two new columns empty;
the new columns are filled only for rows changed or added in v1.1 (implementation status, evidence label and source).

| SRS | Test classes | Status (legacy code) / implementation status | Evidence label | Evidence source |
|---|---|---|---|---|
| FR-SEC-01..04 | AuthControllerErrorStatusTest, AuthServiceLogoutTest, RefreshTokenRevocationRacePostgresTest, RefreshTokenReuseAuditPostgresTest, JwtAuthenticationFilterTest, AppUserPrincipalTest | VT |
| FR-SEC-05 | AuthServiceRegisterTest, AuthBootstrapRegistrationPostgresTest | VT |
| FR-SEC-06 | PasswordResetServiceTest, PasswordResetTokenRepositoryTest, PasswordResetTemplateSeedPostgresTest | VT |
| FR-SEC-07 | LoginThrottleServiceRedisTest, AuthControllerThrottleTest, SecurityRedisOutageFlowTest, LoginThrottleServiceOutageTest, LoginThrottleServiceWiringTest | VT |
| FR-SEC-08 | UserServiceStatusTest, UserServiceRoleAssignmentTest, UserServicePasswordTest, UserRequestValidationTest, UserControllerPasswordTest, UserServiceUpdateStatusTest | VT |
| FR-SEC-09 | RoleServicePermissionGrantTest, RoleServiceProtectionTest | VT |
| FR-AUD-01..02 | AuditAspectSnapshotTest, EntityAuditSnapshotTest, AuditLogServiceRedactionTest, SecurityEventAuditTest, CrudAuditIT, AuditTransactionPostgresTest | VT |
| FR-AUD-03 | none | VI |
| FR-SET-01 | none | VI |
| FR-OPS-01 | ActuatorAuthorizationTest | VT |
| FR-MD-01 | CrudEndpointAuthorizationTest (countries), GenericSpecificationBuilderTest, RelationFilterFlowPostgresTest, ProductMapperTest, ProductServiceUpdateTest | VT (framework, products) / VI (other resources) |
| FR-MD-02 | PartnerEmailUniqueIndexPostgresTest, PartnerEmailLookupPostgresTest, CustomerEmailLookupPostgresTest, GlobalExceptionHandlerPartnerEmailConflictTest | VT |
| FR-ORD-01..03 | OrderServiceMoneyTest, OrderServiceUpdateTest, OrderServiceCreateWithCustomerTest, OrderRequestValidationTest, OrderControllerCustomerIdValidationTest, OrderControllerRoutingTest | VT |
| FR-ORD-04 | none (no endpoint) | PI |
| FR-SHP-01..02 | ShipmentMapperTest, ShipmentMapperUpdateTest, ShipmentServiceUpdateNumberTest, ShipmentChildWriteCacheEvictionTest, ShipmentCarrierReferenceMigrationPostgresTest | VT |
| FR-SHP-03 | ShipmentServiceUpdateStatusTest | VT |
| FR-SHP-04 | ShipmentServiceDocumentLinksTest, ShipmentDocumentLinkAuthorizationTest, ShipmentDocumentLinkConcurrencyTest, ShipmentDocumentLinkIT, ShipmentDocumentIT | VT |
| FR-SHP-05 | none | VI |
| FR-DOC-01..03 | DocumentTypeIT, DocumentTypeServiceNumberingTest, NumberingServiceTest, NumberingSequencePostgresTest, NumberingCounterRacePostgresTest, NumberingDeactivatedIT, NumberingConfigurationTest; added in v1.1 for FR-DOC-02 (Spec 015): NumberingSchemeRulesTest, DocumentNumberReservationPostgresTest | VT (v1.0 rows); Spec 015 number format: Implemented | Spec 015 format: source VERIFIED (`NumberingConfiguration.formatNumber`); added test files VERIFIED to exist; all results REPORTED; D15-17 OPEN for the committed tree | `NumberingConfiguration`; Spec 015 `plan.md` §2 |
| FR-DOC-08 | NumberingSchemeRulesTest, DocumentNumberReservationPostgresTest | Implemented | source VERIFIED; test files VERIFIED to exist; results REPORTED; D15-17 OPEN for the committed tree | `GeneratedDocumentService.create`, `NumberingService.checkManualNumber`; Spec 015 `plan.md` §2 |
| FR-DOC-04..06 | TemplateCreationFormatRulesTest, TemplateMapping*Test, TemplateStorageKeys*Test, TemplateUploadIT, TemplateVersionDefinitionPostgresTest, ExcelTemplateAnalyzerTest, WordTemplateAnalyzerTest | VT (preview/file/analysis endpoints VI) |
| FR-DOC-07 | DocumentSelectionLifecycleTest, DocumentSelectionAuthorizationTest, DocumentSelectionRelationAuthorizationTest, DocumentSelectionRowLimitTest, DocumentDataAccess*Test | VT |
| FR-GEN-01..06 | DocumentGenerationController*Test, DocumentGenerationConsumerTest, DocumentGenerationRetryFlowTest, DocumentGenerationCompletion*Test, DocumentGenerationFailureRecovererTest, DocumentConversion*Test, DocumentEngine*Test, Excel*Test, Word*Test, Token*Test, ExternalResourceStripperTest, PoiResourceLimitsTest, LibreOfficeExternalImageContainerTest | VT |
| FR-GEN-07..11 | GeneratedDocumentLifecycleTest, GeneratedDocumentRegenerateTest, GeneratedDocumentStorageProtectionTest, GeneratedDocumentMarkFailedTest, GeneratedDocumentRequeueTest, GeneratedDocumentSyncTest, GeneratedDocumentSyncAuthorizationTest, GeneratedDocumentMapperRuntimeValuesTest; added in v1.1 for FR-GEN-08 (Spec 015): GeneratedDocumentFileNamesTest, PresignedDownloadUrlTest | VT (v1.0 rows); Spec 015 download file name: Implemented | file-name helper: source VERIFIED (`GeneratedDocumentFileNames`); added test files VERIFIED to exist; all results REPORTED; R2 presigned overrides UNKNOWN (U4); D15-17 OPEN for the committed tree | `GeneratedDocumentFileNames`; Spec 015 `plan.md` §2 |
| FR-GEN-12 | SignatureImageValidatorTest, SignatureServiceImageUploadTest, SignatureServiceStampingTest, SignatureStamper*Test | VT |
| FR-BLK-01..09 | Spec 011 AC1-AC14 verdict table, `specs/011-…/execution-plan.md` 18.7a (ShipmentDefaults*, ShipmentDocumentSelection*, ShipmentCustomValues*, ShipmentBulk* incl. IT, BulkGenerationReconciliationTest, BulkRequestLimiterTest) | VT |
| FR-EML-01 | PasswordResetTemplateSeedPostgresTest (seed only) | VI |
| FR-EML-02..05 | EmailControllerTest, EmailServiceSanitizationTest, EmailHtmlSanitizerTest, EmailDeliveryWorkerTest, EmailDeliveryRabbitTest, EmailPersistencePostgresTest, EmailDeliveryFailureRecovererTest, EmailQueueListenerTest, GraphEmail*Test, EmailSendControllerAuthorizationTest | VT (live Graph UK) |
| FR-EML-06 | none (no endpoint) | RO |
| FR-HR-01 | none | VI |
| FR-HR-02..04 | EmployeeServiceCreateLoginTest, EmployeeServiceRoleGrantTest, EmployeeSensitiveAccessTest, EmployeeServiceTerminationSessionTest, EmployeeServiceStatusValidationTest | VT |
| FR-FIN-01..03 | BaseCurrencyGuardPostgresTest, FinanceSettingsServiceBaseCurrencyTest, TableMoneyRecordProbeTest, FinancialDocumentSummaryRefreshTest, FinanceSummaryRefreshPostgresTest | VT |
| FR-FIN-04 | none | VI |
| FR-FIN-05 | none (no code) | PI |
| FR-REP-01 | none | VI |
| NFR-SEC-01..07 | SecurityConfigurationPropertiesTest, ControllerAuthorizationGuardTest, GlobalExceptionHandler*Test, R2StorageConfigurationTest, AuditLogSecretCleanupPostgresTest, JacksonNumericStringCveTest | VT |
| NFR-PERF-01, NFR-CAP-01 | ShipmentBulkQueryCountPostgresTest, ShipmentBulkItemBoundsPostgresTest, OutboxFastPathAsyncTest | VT |
| NFR-LIM-01 | UploadLimitTest, DocumentRowLimitTest, DocumentLimitsConfigurationTest, TemplateResourceLimitsRenderTest | VT |
| NFR-DATA-01 | FlywayTargetGuardTest, FlywayTargetPostgresTest, FlywayMigrationOrderPostgresTest, FlywayValidationPolicyConfigTest, ComposeFlywayOverridesTest, SecurityEntitySchemaValidationPostgresTest | VT |

## 4. Features to user-manual sections

| Feature | UM | Feature | UM |
|---|---|---|---|
| FEAT-01 | 2.1-2.3 | FEAT-21 | 7.2 |
| FEAT-02 | operations guide 4.1 (administrators only) | FEAT-22 | 7.3 |
| FEAT-03 | 2.4 | FEAT-23 | 7.4 |
| FEAT-04 | 2.5 | FEAT-24 | 7.5 |
| FEAT-05 | 3.1 | FEAT-25 | 7.6 |
| FEAT-06 | 3.2 | FEAT-26 | 7.7 |
| FEAT-07 | 3.4 | FEAT-27..32 | 8.1-8.6 |
| FEAT-08 | 3.5 | FEAT-33 | 9.1 |
| FEAT-09 | operations guide 6 | FEAT-34 | 9.2 |
| FEAT-10, 11 | 4.1 | FEAT-35 | 10.1 |
| FEAT-12 | 4.2 | FEAT-36 | 10.2, 10.3 |
| FEAT-13, 14 | 4.3 | FEAT-37 | 11 |
| FEAT-15 | 5 | FEAT-38 | 12 |
| FEAT-16..19 | 6.1-6.4 | FEAT-39, FEAT-40 | not user-facing (no endpoint); mentioned in 9.2 and 11 |
| FEAT-20 | 7.1 | Errors | 13 |

All 38 user-facing features have a manual section; FEAT-39/40 have no operation to describe.

## 5. Gaps to follow-up actions

Found while preparing this documentation (DOC-GAP) or carried from the project records. Owner = needs a product or
governance decision. **Dispositions of 2026-10-20** (decisions taken under the user's explicit delegation; Spec 011
`decisions.md` section 22, evidence `evidence.md` EV-R14-*): DOC-GAP-11, DOC-GAP-09 and the selection/settings part of
DOC-GAP-01 are fixed in code with tests; DOC-GAP-03 was already mitigated in code; the others have a recorded interim
disposition and stay open where a product decision or a migration above V32 is needed. Observed in v1.1 (VERIFIED,
migration files): V34, the first migration above V32, did not carry the seed corrections (DOC-GAP-07, DOC-GAP-12).

| ID | Gap | Evidence | Severity (proposed) | Follow-up action | Owner? |
|---|---|---|---|---|---|
| DOC-GAP-01 | 6 endpoints check authorities that are not seeded (`DOCUMENT_PURGE`, `DOCUMENT_VIEW_DELETED`, `SETTINGS_PURGE`, `SETTINGS_VIEW_DELETED`); seeded near-equivalents `DOCUMENT_SELECTION_*` and `SYSTEM_SETTING_*` are unused, and no purge/deleted permission exists for generated documents; the guard test does not compare names with the seed. Granting them to ADMINISTRATOR is not possible (that role is protected) | [roles and permissions](../security/roles-and-permissions.md#consistency-between-code-and-seed), `listDeleted` and `purge` of `DocumentSelectionController`, `GeneratedDocumentController`, `SystemSettingController`; seed `V3__seed_data.sql` | Medium (features unusable, not a security hole: fails closed) | **Partly fixed 2026-10-20:** selections and settings now check the seeded `DOCUMENT_SELECTION_*` / `SYSTEM_SETTING_*` names (ADMINISTRATOR only); `PermissionCatalogueConsistencyPostgresTest` compares every checked authority with the seed. **Decided 2026-10-20 (DL-12):** the 2 generated-document endpoints stay closed and are unsupported in v1; no existing permission expresses the intent; optional future change `specs/011-…/proposals/post-v32-generated-document-purge.sql`. DL-15 stops a rename from giving the names to a role | no |
| DOC-GAP-02 | 19 shipment statuses and 6 document statuses exist but cannot be reached; a record in one of them could not move | SRS 6.2, 6.3 | Low (latent) | **Interim (delegated):** enums unchanged (removing a value could break reading an existing row; adding transitions would invent workflow). Read-only data check B2 added to the operator handoff. **Final (DL-13): legitimate future states, DEFERRED WITH RATIONALE** to a later workflow change | no |
| DOC-GAP-03 | Template source types DESIGNER and UPLOADED_PDF exist but cannot be generated | `DocumentGenerationController.requeue`, executor `formatOf` | Low | **Mitigated in code before this register (BR-030(b)):** template creation refuses both source types (TemplateCreationFormatRulesTest); only legacy rows could exist. Read-only check B3 added to the operator handoff | no (unless B3 finds rows) |
| DOC-GAP-04 | Order statuses beyond DRAFT have no endpoint | `OrderService` | Low/Medium | **Final (DL-14): DEFERRED WITH RATIONALE.** No status endpoint is invented; orders stay DRAFT until the order workflow is specified | no |
| DOC-GAP-05 | Email history/read/retry and file-management permissions exist without endpoints (BR-023 deferred) | seed, BUG-REGISTRY BR-023 | Low | **Decided (delegated):** stays deferred with BR-023; the seeded permissions grant nothing and are harmless | no |
| DOC-GAP-06 | `expenses` and `payments` tables (V9) and `EXPENSE_*`/`PAYMENT_*` permissions without any application code | data model, seed | Low | **Decided (delegated):** out of v1 scope; tables and permissions stay (removing them needs a migration and data check) | no |
| DOC-GAP-07 | SALES role description names quotations and sales contracts that do not exist | seed | Info | **Final (DL-16):** corrected by `specs/011-…/proposals/post-v32-seed-corrections.sql` with the first migration batch above V32; until then documents describe the actual capability. Observed at `5f7a242` (VERIFIED: migration and proposal files): V3 (line 218) still describes SALES as "customers, quotations, sales contracts"; the correction exists only in that proposal file, which is not in `classpath:db/migration`, and V34 does not contain it; whether to apply it is not decided here | no |
| DOC-GAP-08 | Implemented features without behavioural tests: settings, 20 reference resources, product specifications, government files, email templates, departments, positions, payment methods, expense categories, reports, audit query | [feature inventory](feature-inventory.md) | Low/Medium | add focused tests per area (open engineering backlog; not release-blocking for Spec 011) | no (engineering) |
| DOC-GAP-09 | `LIBREOFFICE_TIMEOUT_SECONDS` set in both compose files is read by nothing (timeout fixed at 120 s) | compose files, `application*.properties` | Low | **Fixed 2026-10-20:** bound in all three properties files with default 120 (compose sets 120, so no behaviour change); startup refuses a value below 1; LibreOfficeTimeoutPropertyTest | no |
| DOC-GAP-11 | `RoleService.NEVER_ONBOARDABLE_PERMISSIONS` (permissions an HR-assignable role may never hold) lists `USER_CREATE`, `USER_MANAGE`, `USER_DELETE`, `ROLE_CREATE`, `ROLE_UPDATE`, `ROLE_DELETE`, `ROLE_ASSIGN`, `PERMISSION_MANAGE`, `AUDIT_READ`, `SYSTEM_ADMIN`, `TENANT_MANAGE`; `USER_MANAGE`, `PERMISSION_MANAGE`, `ROLE_ASSIGN`, `SYSTEM_ADMIN`, `TENANT_MANAGE` are not seeded permissions, while seeded `USER_UPDATE` (changes a user's roles), `USER_PURGE`, `ROLE_PURGE`, `PERMISSION_CREATE/UPDATE/DELETE/PURGE` are not blocked; an administrator could therefore create an HR-assignable role that lets HR staff escalate privileges | `RoleService.java` lines 42-46, seed | Medium (security; needs an administrator's mistake) | **Fixed 2026-10-20 (delegated decision):** one shared list of 18 seeded names (user/role/permission create, update, delete, purge; `AUDIT_READ`; `SETTINGS_CREATE/UPDATE/DELETE`; `SYSTEM_SETTING_PURGE`; `SYSTEM_METRICS_READ`); tests RoleServiceNeverOnboardableTest, EmployeeServiceRoleGrantTest, PermissionCatalogueConsistencyPostgresTest; renames of held or system-level permissions refused (DL-15, PermissionServiceSystemNameTest). Correction to the earlier wording: seeded MANAGEMENT already held a listed name (`AUDIT_READ`), see DOC-GAP-12. Live custom roles: operator check B1 | no |
| DOC-GAP-12 | Seeded MANAGEMENT is `hr_assignable` and holds `AUDIT_READ` (on the list before and after DOC-GAP-11): HR cannot assign it, and a role edit keeping both is refused with 400 | V3/V12 seed, PermissionCatalogueConsistencyPostgresTest | Low (fails closed) | **Final (DL-11):** MANAGEMENT is not HR-assignable (already enforced; pinned by EmployeeServiceRoleGrantTest); no migration needed for safety; the flag is corrected by `specs/011-…/proposals/post-v32-seed-corrections.sql` with the first migration batch above V32. Observed at `5f7a242` (VERIFIED: migration and proposal files): V12 (lines 11-19) sets `roles.hr_assignable = TRUE` for MANAGEMENT; the correction exists only in that proposal file, which is not in `classpath:db/migration`, and V34, the first migration above V32, does not contain it; that HR cannot assign MANAGEMENT is enforced in code (REPORTED: EmployeeServiceRoleGrantTest, not run in this audit); whether to apply the correction is not decided here | no |
| DOC-GAP-10 | Existing pages were stale: `docs/README.md` links `user-manual/README.md` and `security/roles-and-permissions.md` (did not exist), states Spring Boot 4.1.0 (working tree 4.1.1, BR-033 uncommitted); `SECURITY-HANDOFF.md` 4 says unauthenticated requests get 403 (now 401) | link check | Info | fixed for the docs index and the two missing pages; handoff note recorded in the SRS NFR-SEC-08 | no |
| SPEC011-OWNER | Spec 011 closure items still outstanding (v1.1; RECORDED): C-0 closure evidence (no Spec 011 evidence row; the `execution-plan.md` §24.9 residual is not closed; roadmap F3, F15); owner item E2E-D11; owner item E2E-D14; the `spec.md` status line still reads "uncommitted" (roadmap F5, unresolved) | `specs/011-…/execution-plan.md` 18.5-18.9 | release-blocking for Spec 011 | owner/operator actions in the order of the documentation index. Updated in v1.1: the Spec 011 gates are recorded as passed and the closure records still outstanding are listed in the [index, Release gates](../DOCUMENTATION-INDEX.md#release-gates-spec-011) (RECORDED); Spec 011 is not recorded as closed, and the gates authorize no push, release or deployment | yes |
