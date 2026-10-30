# Feature, role and flow inventory

Version 1.1, 2026-10-30 (1.0: 2026-10-19). Evidence-based inventory of what the Almanara EDMS backend actually
contains, for the committed `main` at `5f7a242` (RECORDED: the session-start repository snapshot and the owner's
instruction; not independently verified in this phase); local uncommitted changes present at that snapshot are not
described. Version 1.0 described `cc32464` plus uncommitted work. Sources: the controllers (395 endpoint mappings in
concrete controllers; effective runtime route count not established; [API catalogue](../requirements/api-catalogue.md)),
the V1-V32 schema and seed as generated (V34 adds no table) ([data model](../requirements/data-model.md),
[roles and permissions](../security/roles-and-permissions.md)), the services read for this inventory, and the final
regression reports ([test inventory](test-inventory.md), Spec 011 evidence EV-R18-14). Status codes:
[legend](../DOCUMENTATION-INDEX.md#status-legend).

**Scope boundary.** This repository is the backend only. It contains no web or mobile user interface, so screen
navigation, layouts and screenshots are **unknown** here; the [user manual](../user-manual/user-manual.md) describes each
task as the API operation a client performs. The README links an external documentation site
(`mohamedayman23.github.io/edms-backend`) that was not inspected (UK).

## 1. Counts

| Item | Count | Evidence |
|---|---|---|
| Top-level modules (`com.almanara.edms.*`) | 36 (35 functional + `common`) | source tree |
| REST endpoints | 395 endpoint mapping declarations in concrete controllers (VERIFIED 2026-10-30: 402 mapping annotations in controller sources, minus the 7 in the abstract `AbstractCrudController`); 388 permission-checked, 7 public auth (RECORDED from v1.0). The effective number of runtime routes has not been independently established | API catalogue; controller sources |
| Endpoints no seeded role can use (authority not seeded) | 2 (generated documents; 4 fixed 2026-10-20) | DOC-GAP-01 |
| Tables (schema `edms`) | 64 tables at the generated V32 baseline (RECORDED, data model dated 2026-10-19). V34 adds one column, one CHECK constraint and one partial unique index, but no table (VERIFIED). The current total has not been independently re-audited. Whether the original count includes `flyway_schema_history` is UNKNOWN. v1.0 breakdown (RECORDED): 59 mapped by JPA entities; the other 5: two join tables, `sequence_numbers`, `expenses`, `payments` | data model; V34 file |
| Seeded roles / permissions / grants | 6 / 268 / 423 | roles and permissions |
| Features in this inventory | 40: 31 VT, 7 VI without behavioural tests, 1 PI, 1 RO (FEAT-17 and FEAT-24 also have RO parts) | section 3 |
| End-to-end flows | 14 (section 5) | |
| v1 test classes / tests (final run) | 275 / 2592, 0 failures, 0 skipped (REPORTED) | EV-R18-14 |
| Later run (2026-10-30) | 294 / 2,823, 0 failures, on Amazon Corretto 21.0.13.0.11 (REPORTED); recorded as non-qualifying for Spec 015 D15-17 under the owner's instruction of 2026-10-30 (RECORDED); D15-17 stays OPEN for the committed tree | handoff §6, roadmap §14.6 |

## 2. Modules

| Module | Main / test classes | Endpoints | Purpose |
|---|---|---|---|
| security | 49 / 26 | 32 | authentication, users, roles, permissions, throttling, password reset |
| audit | 9 / 10 | 3 | audit trail (automatic CRUD audit, security events, query) |
| common | 36 / 22 | 0 | base entity/service/controller, outbox, errors, filtering, config |
| settings | 7 / 0 | 8 | key/value system settings |
| 24 master-data modules | 7 each (customer 10) | 7-9 each | bank, certificatetype, company, consignee, containertype, country, currency, customer, customsbroker, freightforwarder, incoterm, inspectioncompany, notifyparty, packingtype, paymentterm, port, product, productspec, shippingline, shippingmark, shippingterm, standardclause, supplier, unitofmeasure |
| order | 16 / 6 | 9 | purchase and sale orders with items |
| shipment | 40 / 20 | 32 | shipments, containers, government files, document links, Spec 011 selection and custom values |
| document | 177 / 157 | 83 | document types, numbering, templates and versions, template mapper, generation engine, generated documents, selections, signatures, bulk generation |
| email | 31 / 17 | 10 | email templates, queued delivery via Microsoft Graph, legacy send |
| file | 7 / 2 | 0 | storage abstraction (Cloudflare R2 or local) |
| hr | 21 / 5 | 22 | departments, positions, employees |
| finance | 36 / 5 | 21 | finance settings, summary, financial documents, payment methods, expense categories |
| reporting | 9 / 0 | 3 | dashboard and document/shipment reports |

(Test counts are by package; the bulk-generation tests of Spec 011 live under `document`.)

## 3. Feature inventory

Columns: **Status** (code + test status), **BRD** / **SRS** / **Manual** = section in each document, **Tests** = test
classes in the final run that exercise it (count of tests in brackets where useful).

| ID | Feature | Status | Endpoints (prefix `/api/v1`) | Tables | Tests (final run) | BRD | SRS | Manual | Gap |
|---|---|---|---|---|---|---|---|---|---|
| FEAT-01 | Login, token refresh (rotation), logout, logout-all | VT | `auth/login`, `auth/refresh`, `auth/logout`, `auth/logout-all` | users, refresh_tokens | AuthControllerErrorStatusTest, AuthServiceLogoutTest, RefreshTokenRevocationRacePostgresTest, RefreshTokenReuseAuditPostgresTest, JwtAuthenticationFilterTest, `*IT` (every IT logs in) | BRQ-01 | FR-SEC-01..04 | UM-2 | — |
| FEAT-02 | First-administrator bootstrap (register only while no user exists) | VT | `auth/register` | users, user_roles | AuthServiceRegisterTest, AuthBootstrapRegistrationPostgresTest | BRQ-01 | FR-SEC-05 | OPS-4.1 | — |
| FEAT-03 | Password reset by email | VT | `auth/forgot-password`, `auth/reset-password` (an invalid or expired token is a 400) | password_reset_tokens, email_templates | PasswordResetServiceTest, PasswordResetTokenRepositoryTest, PasswordResetTemplateSeedPostgresTest | BRQ-01 | FR-SEC-06 | UM-2.4 | — |
| FEAT-04 | Login and password-reset throttling (Redis counters). On a Redis error the throttle is skipped and the request proceeds (source VERIFIED, `LoginThrottleService`; see SRS FR-SEC-07 for the separate behaviour of token validation, refresh and logout) | VT | (on the auth endpoints) | — (Redis) | LoginThrottleServiceRedisTest, AuthControllerThrottleTest, SecurityRedisOutageFlowTest, LoginThrottleServiceOutageTest | BRQ-02 | FR-SEC-07, NFR-SEC-03 | UM-2.5 | — |
| FEAT-05 | User administration (CRUD, status ENABLED/DISABLED/LOCKED, roles) | VT | `users/**` | users, user_roles | UserServiceStatusTest, UserServiceRoleAssignmentTest, UserServicePasswordTest, UserRequestValidationTest, UserControllerPasswordTest | BRQ-02 | FR-SEC-08 | UM-3.1 | — |
| FEAT-06 | Role and permission administration | VT | `roles/**`, `permissions/**` | roles, permissions, role_permissions | RoleServicePermissionGrantTest, RoleServiceProtectionTest, RoleServiceNeverOnboardableTest, PermissionServiceSystemNameTest, PermissionCatalogueConsistencyPostgresTest | BRQ-02 | FR-SEC-09 | UM-3.2 | DOC-GAP-12 (decided) |
| FEAT-07 | Audit trail (automatic, redacted) and audit query | VT (audit query VI) | `audit-logs/**` | audit_logs | AuditAspectSnapshotTest, AuditLogServiceRedactionTest, SecurityEventAuditTest, CrudAuditIT, AuditTransactionPostgresTest | BRQ-03 | FR-AUD-01..03 | UM-3.4 | — |
| FEAT-08 | System settings (key/value) | VI (no behavioural test) | `settings/**` | system_settings | ControllerAuthorizationGuardTest only | BRQ-04 | FR-SET-01 | UM-3.5 | DOC-GAP-01, DOC-GAP-08 |
| FEAT-09 | Health, metrics (Prometheus), info | VT | `/actuator/health`, `/actuator/prometheus`, `/actuator/info` | — | ActuatorAuthorizationTest, E2eFindingsRegressionIT | BRQ-13 | FR-OPS-01 | OPS-6 | — |
| FEAT-10 | Customers (incl. totals view, orders of a customer, unique active email) | VT | `customers/**` | customers | CustomerEmailLookupPostgresTest, PartnerEmailLookupPostgresTest, PartnerEmailUniqueIndexPostgresTest, GlobalExceptionHandlerPartnerEmailConflictTest | BRQ-05 | FR-MD-01..02 | UM-4.1 | — |
| FEAT-11 | Suppliers and freight forwarders (unique active email) | VT (email uniqueness) / VI (CRUD) | `suppliers/**`, `freight-forwarders/**` | suppliers, freight_forwarders | PartnerEmailLookupPostgresTest, PartnerEmailUniqueIndexPostgresTest | BRQ-05 | FR-MD-01..02 | UM-4.1 | — |
| FEAT-12 | Products and product specifications | VT (products) / VI (specs) | `products/**`, `product-specifications/**` | products, product_specifications | ProductMapperTest, ProductServiceUpdateTest | BRQ-05 | FR-MD-01 | UM-4.2 | DOC-GAP-08 |
| FEAT-13 | Logistics references: ports, incoterms, shipping lines, shipping terms, shipping marks, container types, packing types, consignees, notify parties, customs brokers, inspection companies | VI (generic CRUD; no behavioural tests) | one CRUD resource each | one table each | ControllerAuthorizationGuardTest, GenericSpecificationBuilderTest, RelationFilterFlowPostgresTest (framework) | BRQ-05 | FR-MD-01 | UM-4.3 | DOC-GAP-08 |
| FEAT-14 | Commercial references: company profile, countries, currencies, banks, payment terms, units of measure, certificate types, standard clauses | VI (generic CRUD; CrudEndpointAuthorizationTest covers countries) | one CRUD resource each | one table each | CrudEndpointAuthorizationTest (countries), ControllerAuthorizationGuardTest | BRQ-05 | FR-MD-01 | UM-4.3 | DOC-GAP-08 |
| FEAT-15 | Orders: purchase/sale orders with items, create with a new customer, immutable when COMPLETED/CANCELLED | VT | `orders/**`, `customers/{id}/orders` | orders, order_items | OrderServiceMoneyTest, OrderServiceUpdateTest, OrderServiceCreateWithCustomerTest, OrderRequestValidationTest, OrderControllerCustomerIdValidationTest, OrderControllerRoutingTest | BRQ-06 | FR-ORD-01..04 | UM-5 | DOC-GAP-04 |
| FEAT-16 | Shipments and containers (CRUD, carrier references, cache) | VT | `shipments/**`, `containers/**` | shipments, containers | ShipmentMapperTest, ShipmentMapperUpdateTest, ShipmentServiceUpdateNumberTest, ShipmentChildWriteCacheEvictionTest, ShipmentCarrierReferenceMigrationPostgresTest | BRQ-07 | FR-SHP-01..02 | UM-6.1 | — |
| FEAT-17 | Shipment status lifecycle | VT (6 statuses) / RO (19 more enum values) | `shipments/{id}/status` | shipments | ShipmentServiceUpdateStatusTest | BRQ-07 | FR-SHP-03 | UM-6.2 | DOC-GAP-02 |
| FEAT-18 | Link and unlink documents to shipments | VT | `shipments/{id}/documents/{documentId}`, `documentIds` on create/update | shipment_documents, generated_documents.shipment_id | ShipmentServiceDocumentLinksTest, ShipmentDocumentLinkAuthorizationTest, ShipmentDocumentLinkConcurrencyTest, ShipmentDocumentLinkIT, ShipmentDocumentIT | BRQ-07 | FR-SHP-04 | UM-6.3 | — |
| FEAT-19 | Government files of a shipment (upload, metadata, download) | VT (upload, filtered list, JSON create refused, shipment scoping, deleted-file download) | `shipments/{shipmentId}/government-files/**` | government_files | ControllerAuthorizationGuardTest, E2eFindingsRegressionIT, ShipmentChildWriteCacheEvictionTest | BRQ-07 | FR-SHP-05 | UM-6.4 | DOC-GAP-08 |
| FEAT-20 | Document types and numbering (prefix/suffix/padding, reset NEVER/YEARLY/MONTHLY, period counters; number format COMPACT when omitted or DASHED when chosen; manual numbers reserved and skipped by automatic numbering, Spec 015) | VT (v1.0); Spec 015 parts: Implemented (source VERIFIED; results REPORTED; D15-17 OPEN) | `document-types/**`, `numbering/**`, `documents` (POST, manual number) | document_types, numbering_configurations, generated_documents | DocumentTypeIT, DocumentTypeServiceNumberingTest, NumberingServiceTest, NumberingSequencePostgresTest, NumberingCounterRacePostgresTest, NumberingDeactivatedIT, NumberingSchemeRulesTest, DocumentNumberReservationPostgresTest | BRQ-08, BRQ-14 | FR-DOC-01..03, FR-DOC-08 | UM-7.1, UM-7.1a | — |
| FEAT-21 | Templates and versions (Excel/Word upload, analysis, token mapping, publish, preview, file) | VT (preview/file/analysis endpoints VI) | `templates/**`, `template-versions/**`, `template-mapper/**`, `document-templates/**` | templates, template_versions, document_templates | TemplateCreationFormatRulesTest, TemplateMappingTempFileTest, TemplateStorageKeysTest, TemplateUploadIT, ExcelTemplateAnalyzerTest, WordTemplateAnalyzerTest | BRQ-08 | FR-DOC-04..06 | UM-7.2 | DOC-GAP-03 |
| FEAT-22 | Data selection for a document (table, rows, fields; row limits; read authority per table) | VT | `document-selections/**` | document_selections | DocumentSelectionLifecycleTest (73), DocumentSelectionAuthorizationTest, DocumentSelectionRelationAuthorizationTest, DocumentSelectionRowLimitTest | BRQ-08 | FR-DOC-07 | UM-7.3 | DOC-GAP-01 |
| FEAT-23 | Document generation (manual): create + queue, asynchronous rendering (Excel/Word), optional PDF via LibreOffice, signature stamping, retry/DLQ | VT | `documents/generate`, `documents/{id}/requeue` | generated_documents, outbox_messages | DocumentGenerationConsumerTest, DocumentGenerationRetryFlowTest, DocumentGenerationCompletionGuardTest, DocumentConversionServiceTest, DocumentEngineSignatureTest, Excel*/Word* renderer tests, LibreOfficeExternalImageContainerTest | BRQ-09 | FR-GEN-01..06 | UM-7.4 | DOC-GAP-03 |
| FEAT-24 | Generated-document lifecycle (status workflow, regenerate by upload, download with file name `{number}.{ext}`, presigned URL, runtime values) | VT (9 statuses) / RO (6 enum values); file name: Implemented (source VERIFIED; results REPORTED) | `documents/**` | generated_documents | GeneratedDocumentLifecycleTest, GeneratedDocumentRegenerateTest, GeneratedDocumentStorageProtectionTest, GeneratedDocumentMarkFailedTest, GeneratedDocumentRequeueTest, GeneratedDocumentFileNamesTest, PresignedDownloadUrlTest | BRQ-09, BRQ-14 | FR-GEN-07..10 | UM-7.5 | DOC-GAP-01, DOC-GAP-02 |
| FEAT-25 | Sync / unsync and data snapshot of a document | VT | `documents/{id}/unsync`, `documents/{id}/data`, `documents/{id}/snapshot` | generated_documents.data_snapshot | GeneratedDocumentSyncTest (40), GeneratedDocumentSyncAuthorizationTest | BRQ-09 | FR-GEN-11 | UM-7.6 | — |
| FEAT-26 | Personal signatures (upload image, default, owner-only access, trash) | VT | `signatures/**` | signatures | SignatureImageValidatorTest, SignatureServiceImageUploadTest, SignatureServiceStampingTest, SignatureStamper*Test | BRQ-09 | FR-GEN-12 | UM-7.7 | — |
| FEAT-27 | Spec 011: shipment default document types | VT | `document-types/shipment-defaults` | document_types.shipment_default | ShipmentDefaultsServiceTest, ShipmentDefaultsAuthorizationTest, ShipmentDefaultsConcurrencyPostgresTest, ShipmentDefaultsRepositoryIT | BRQ-10 | FR-BLK-01 | UM-8.1 | — |
| FEAT-28 | Spec 011: per-shipment document selection | VT | `shipments/{id}/document-selection` | shipment_document_selections | ShipmentDocumentSelectionServiceTest, ShipmentDocumentSelectionAuthorizationTest, ShipmentDocumentSelectionRepositoryIT | BRQ-10 | FR-BLK-02 | UM-8.2 | D-H (owner) |
| FEAT-29 | Spec 011: shipment custom values (seed runtime values) | VT | `shipments/{id}/custom-values` | shipments.custom_values | ShipmentCustomValuesServiceTest, ShipmentCustomValuesAuthorizationTest, ShipmentCustomValuesConcurrencyPostgresTest, RuntimeValuesPrecedenceTest | BRQ-10 | FR-BLK-03 | UM-8.3 | — |
| FEAT-30 | Spec 011: bulk generation for a shipment (up to 50, one transaction per item, strict access, bounds, 503) | VT | `shipments/{id}/bulk-document-generation` (POST) | generated_documents.bulk_generated | ShipmentBulkGenerationServiceTest, ShipmentBulkGenerationPostgresTest, ShipmentBulkConcurrencyPostgresTest, ShipmentBulkItemBoundsPostgresTest, ShipmentBulkGenerationIT, ShipmentBulkAuthorizationIT | BRQ-10 | FR-BLK-04..07 | UM-8.4 | owner items (Spec 011) |
| FEAT-31 | Spec 011: retry of failed bulk documents (in the bulk request and retry-all) | VT | `.../bulk-document-generation/retry-failed` | generated_documents | ShipmentBulkGenerationRetryTest, ShipmentBulkRetryFailedServiceTest, ShipmentBulkRetryAllPostgresTest, ShipmentBulkRetryAtomicityPostgresTest | BRQ-10 | FR-BLK-08 | UM-8.5 | — |
| FEAT-32 | Spec 011: reconciliation read (uncached) | VT | `.../bulk-document-generation` (GET) | generated_documents | BulkGenerationReconciliationTest, ShipmentBulkReconciliationPostgresTest | BRQ-10 | FR-BLK-09 | UM-8.6 | — |
| FEAT-33 | Email templates | VI (no behavioural test) | `email-templates/**` | email_templates | PasswordResetTemplateSeedPostgresTest (seed only) | BRQ-11 | FR-EML-01 | UM-9.1 | DOC-GAP-08 |
| FEAT-34 | Queued email with document attachments, delivery worker via Microsoft Graph, recovery; legacy template send (sync/async) | VT (bounce address VI; live Graph UK) | `emails` (POST), `email/send/sync`, `email/send/async` | email_messages, email_recipients, email_attachments, outbox_messages | EmailControllerTest, EmailDeliveryWorkerTest, EmailPersistencePostgresTest, EmailHtmlSanitizerTest (98), GraphEmailSenderTest, EmailSendControllerAuthorizationTest | BRQ-11 | FR-EML-02..05 | UM-9.2 | DOC-GAP-05 |
| FEAT-35 | HR: departments and positions | VI (no behavioural test) | `departments/**`, `positions/**` | departments, positions | ControllerAuthorizationGuardTest only | BRQ-12 | FR-HR-01 | UM-10.1 | DOC-GAP-08 |
| FEAT-36 | HR: employees (optional login account, role grant limited to HR-assignable roles, sensitive fields, termination revokes sessions) | VT | `employees/**` | employees, users | EmployeeServiceCreateLoginTest, EmployeeServiceRoleGrantTest, EmployeeSensitiveAccessTest, EmployeeServiceTerminationSessionTest, EmployeeServiceStatusValidationTest | BRQ-12 | FR-HR-02..04 | UM-10.2 | — |
| FEAT-37 | Finance: settings (base currency guard), summary (receivables ageing), financial documents recorded from generated invoices/payslips, payment methods, expense categories | VT (settings, summary, recording) / VI (payment methods, expense categories) | `finance-settings`, `finance/summary/**`, `financial-documents/**`, `payment-methods/**`, `expense-categories/**` | finance_settings, finance_summary, financial_documents, payment_methods, expense_categories | BaseCurrencyGuardPostgresTest, FinanceSettingsServiceBaseCurrencyTest, FinanceSummaryRefreshPostgresTest, FinancialDocumentSummaryRefreshTest | BRQ-12 | FR-FIN-01..04 | UM-11 | DOC-GAP-06 |
| FEAT-38 | Reporting: dashboard, document report, shipment report (cached) | VI (no behavioural test) | `reports/dashboard`, `reports/documents`, `reports/shipments` | (reads) | none | BRQ-13 | FR-REP-01 | UM-12 | DOC-GAP-08 |
| FEAT-39 | Expenses and payments | **PI** (tables and seeded permissions only; no entity, service or endpoint; the finance base-currency guard only counts their rows through `FinanceMoneyRecordProbes`) | none | expenses, payments | none | BRQ-12 | FR-FIN-05 | — | DOC-GAP-06 |
| FEAT-40 | File-management API, email history and retry API | **RO** (seeded permissions `FILE_*`, `EMAIL_READ_ALL/OWN`, `EMAIL_RETRY` only; BR-023 deferred) | none | — | none | BRQ-11 | FR-EML-06 | — | DOC-GAP-05 |

Status summary: **VT 31** (FEAT-01..07, 09..12, 15..18, 20..32, 34, 36, 37); **VI without behavioural tests 7**
(FEAT-08, 13, 14, 19, 33, 35, 38; only the structural authorization guard covers them); **PI 1** (FEAT-39); **RO 1**
(FEAT-40). FEAT-07, 11, 12, 21, 34 and 37 have VI parts (named in their status cell), and
FEAT-17 and FEAT-24 have RO parts (enum values no transition reaches); each such part is listed again in the
[gaps](traceability-matrices.md#5-gaps-to-follow-up-actions).

## 4. Roles

| Role (seed) | Intended use (seed description) | Holds | Can use the strict Spec 011 bulk endpoints under the seed |
|---|---|---|---|
| ADMINISTRATOR | Full system access | all 268 | yes |
| MANAGEMENT | Read-only access to dashboards and reports | 48 (reads) | no (no `DOCUMENT_GENERATE`) |
| DOCUMENTATION | Document management, generation, templates | 38 | no (lacks party/port reads; spec 011 U1) |
| FINANCE | Financial data | 37 | no |
| SALES | Sales operations | 17 | no |
| LOGISTICS | Shipping and logistics data | 15 | no |

Full matrix: [roles and permissions](../security/roles-and-permissions.md). The grants of any running database are
**unknown** (they are data and may have been changed through the API).

## 5. End-to-end flows

| ID | Flow | Steps (features) | Status | Evidence | Manual |
|---|---|---|---|---|---|
| FLOW-01 | First start and first administrator | migrations V1-V32, V34 → `auth/register` (once) → login | VT | AuthBootstrapRegistrationPostgresTest, FlywayTargetPostgresTest | OPS-4 |
| FLOW-02 | Sign in, use, refresh, sign out | FEAT-01, FEAT-04 | VT | `*IT`, auth tests | UM-2 |
| FLOW-03 | Forgot and reset password | FEAT-03, FEAT-34 (mail) | VT (mail delivery mocked) | PasswordResetServiceTest | UM-2.4 |
| FLOW-04 | Onboard staff: employee with login and an HR-assignable role | FEAT-36, FEAT-05 | VT | EmployeeServiceCreateLoginTest, EmployeeServiceRoleGrantTest | UM-10.2 |
| FLOW-05 | Prepare master data | FEAT-10..14 | VI | generic CRUD | UM-4 |
| FLOW-06 | Sale order for a new customer | FEAT-15 | VT | OrderServiceCreateWithCustomerTest | UM-5 |
| FLOW-07 | Set up a document type: type → numbering → template upload → mapping → publish | FEAT-20, FEAT-21 | VT | DocumentTypeIT, TemplateUploadIT, TemplateCreationFormatRulesTest | UM-7.1, UM-7.2 |
| FLOW-08 | Generate one document and download it | FEAT-22, FEAT-23, FEAT-24, FEAT-26 | VT | ShipmentDocumentIT, DocumentGenerationRetryFlowTest, GeneratedDocumentStorageProtectionTest | UM-7.4, UM-7.5 |
| FLOW-09 | Document approval workflow: COMPLETED → PENDING_APPROVAL → APPROVED → ISSUED → ARCHIVED | FEAT-24 | VT | GeneratedDocumentLifecycleTest | UM-7.5 |
| FLOW-10 | Ship: create shipment with containers → link documents → move through statuses | FEAT-16..18 | VT | ShipmentServiceDocumentLinksTest, ShipmentServiceUpdateStatusTest, ShipmentDocumentLinkIT | UM-6 |
| FLOW-11 | Generate a shipment's document set in bulk, resubmit, retry-all, reconcile | FEAT-27..32 | VT | ShipmentBulkGenerationIT, ShipmentBulkRetryAllPostgresTest | UM-8 |
| FLOW-12 | Email a generated document | FEAT-34 | VT (provider mocked) | EmailControllerTest, EmailDeliveryWorkerTest | UM-9.2 |
| FLOW-13 | Invoice to receivable: a COMMERCIAL_INVOICE or PROFORMA_INVOICE (or PAYSLIP) completes → financial document recorded → summary recalculated | FEAT-23, FEAT-37 | VT | FinancialDocumentSummaryRefreshTest, FinanceSummaryRefreshPostgresTest | UM-11 |
| FLOW-14 | Offboard: terminate an employee → linked login disabled and sessions revoked | FEAT-36 | VT | EmployeeServiceTerminationSessionTest | UM-10.3 |

## 6. Not found (checked, absent)

No user interface, no quotation or sales-contract module (the SALES role description names them; no table or endpoint
exists), no inventory/warehouse module, no customs-declaration integration, no tenant layer (BR-031 deferred), no CI
configuration (README). These are recorded so that the SRS does not imply them.
