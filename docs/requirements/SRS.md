# Software Requirements Specification (SRS) — Almanara EDMS backend

| | |
|---|---|
| Version | 1.1, 2026-10-30 (1.0: 2026-10-19) |
| Describes | the committed `main` at `5f7a242` (RECORDED: the session-start repository snapshot and the owner's instruction; not independently verified in this phase). Local uncommitted changes present at that snapshot (`docker-compose.yml`, `pom.xml`, untracked files) are not described. Version 1.0 described `cc32464` plus the then-uncommitted tree (Spec 011, AUD-27, S-16, BR-033 `pom.xml`) |
| Method | v1.0: every statement was checked against source, configuration, a V1-V32 migrated disposable database, or the final regression reports; each carries a status ([legend](../DOCUMENTATION-INDEX.md#status-legend)). v1.1 changes carry the evidence labels of the [index](../DOCUMENTATION-INDEX.md#evidence-labels-v11) |
| Companion documents | [BRD](BRD.md), [API catalogue](api-catalogue.md) (395 endpoint mappings in concrete controllers; effective runtime route count not established), [data model](data-model.md) (64 tables at the generated V32 baseline; see the [index coverage summary](../DOCUMENTATION-INDEX.md#coverage-summary)), [validation rules](validation-rules.md) (72 request types), [roles and permissions](../security/roles-and-permissions.md), [architecture and decisions](../architecture/architecture-and-decisions.md), [feature inventory](../traceability/feature-inventory.md), [traceability](../traceability/traceability-matrices.md) |

## 1. Scope

The Almanara EDMS backend is a REST service that manages master data, orders, shipments, document types, templates and
generated documents, email, HR and finance records for an export company, and generates documents asynchronously. It
exposes `/api/v1/**` (395 endpoint mappings in concrete controllers; runtime route count not established), Actuator health/metrics, and OpenAPI/Swagger UI only when `API_DOCS_ENABLED=true` (never in the `prod` profile).

Out of scope of this repository and of this SRS: any user interface (none exists here), the external documentation
site named in the README (not inspected), deployment infrastructure beyond the Docker files in the repository.

## 2. System overview and architecture

Modular monolith, one Maven module, root package `com.almanara.edms`, Java 21, Spring Boot 4.1 (4.1.1 per the developer
handoff; not re-checked against the committed `pom.xml`; REPORTED), Hibernate 7, Jackson 3. Detailed diagrams and decisions:
[architecture and decisions](../architecture/architecture-and-decisions.md).

| Concern | Implementation | Status |
|---|---|---|
| Persistence | PostgreSQL 16, schema `edms`, Flyway V1-V32 and V34 (no target pin since 2026-10-25; version 33 unused: the parked Ledger file, outside `classpath:db/migration`, Spec 011 §31, Spec 015 FR-M01; chain VERIFIED from the migration folder) | VT |
| Cache, token blacklist, throttling | Redis (Lettuce) | VT |
| Asynchronous work | transactional outbox table + RabbitMQ (publisher confirms) | VT |
| File storage | Cloudflare R2 through the AWS S3 SDK (`R2FileStorageService`), or local storage (`LocalFileStorageService`) | VT (R2 config), VI (local) |
| Document rendering | Apache POI (Excel/Word), OpenHTMLToPDF / PDFBox, LibreOffice `soffice` for Office→PDF | VT |
| Mail | Microsoft Graph (`GraphEmailSender`), Spring Mail starter present | VT (mocked provider) |
| API docs | springdoc OpenAPI 3.0.3 (off unless `API_DOCS_ENABLED=true`; always off in `prod`) | VT (SecurityConfigurationPropertiesTest) |

## 3. Modules

See [feature inventory section 2](../traceability/feature-inventory.md#2-modules). Every CRUD resource follows one
pattern (BaseEntity → AbstractCrudService → AbstractCrudController) with explicit filter/search/sort whitelists.

## 4. Functional requirements

Each requirement: ID, statement, evidence, status. "Endpoint" paths are relative to `/api/v1`.

### 4.1 Security (FR-SEC)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| FR-SEC-01 | `POST auth/login` with username and password returns an access token (JWT, HMAC, 30 min) and a refresh token (opaque, stored hashed; 7-day idle window, and a session ends at the latest 30 days after login: `app.jwt.refresh-token-max-session-days`) | `AuthService`, `app.jwt.*` | VT |
| FR-SEC-02 | `POST auth/refresh` rotates the refresh token and issues a new access token; presenting an already-rotated token after a 10 s grace (`app.jwt.refresh-reuse-grace-seconds`) is treated as reuse: the whole family is revoked, the event audited, 401; an access token is never accepted there | `RefreshTokenService`, RefreshTokenReuseAuditPostgresTest, RefreshTokenRevocationRacePostgresTest | VT |
| FR-SEC-03 | `POST auth/logout` blacklists the current access token's id in Redis (until it expires) and revokes its refresh-token family; `POST auth/logout-all` revokes every session of the caller | `AuthService`, AuthServiceLogoutTest | VT |
| FR-SEC-04 | Every other request needs `Authorization: Bearer <access token>` of an active user; a disabled or locked user, or a revoked session, is refused (401) | `JwtAuthenticationFilter`, JwtAuthenticationFilterTest | VT |
| FR-SEC-05 | `POST auth/register` creates the first user as ADMINISTRATOR only while no user exists (serialized on the ADMINISTRATOR role row); afterwards 403 | `AuthService.register`, AuthBootstrapRegistrationPostgresTest | VT |
| FR-SEC-06 | `POST auth/forgot-password` sends a reset link using the seeded `password_reset` email template (same answer whether or not the email exists); `POST auth/reset-password` with token and new password (min 8) | `PasswordResetService`, V15 | VT |
| FR-SEC-07 | Login is throttled per username+IP (5 / 15 min), per username (20 / 15 min), per IP (100 / 15 min); forgot-password per email (3 / h); reset-password per IP (30 / 15 min); 429 when exceeded. Behaviour when Redis is unavailable, per mechanism (corrected in v1.1): (a) throttling of login, forgot-password and reset-password: the counters are skipped and the request proceeds, with a WARN logged (`LoginThrottleService`, class comment and `fail open` comment); (b) access-token blacklist check on each request: a token that cannot be checked is not authenticated, the request continues unauthenticated, and protected endpoints answer 503 (`JwtAuthenticationFilter`, `AuthenticationUnavailableEntryPoint`); (c) refresh tokens are stored in the database (`RefreshTokenService` uses `RefreshTokenRepository`), and refresh is expected to work without Redis (REPORTED: `SecurityRedisOutageFlowTest.loginAndRefreshDoNotDependOnRedis`); (d) logout revokes the refresh-token family and writes the audit row, then answers 503 "Logout could not be completed, please try again" if the access token could not be blacklisted (`AuthService.logout`) | `LoginThrottleService`, `JwtAuthenticationFilter`, `AuthenticationUnavailableEntryPoint`, `AuthService`, `app.auth.throttle.*` (source VERIFIED 2026-10-30); SecurityRedisOutageFlowTest (results REPORTED) | VT |
| FR-SEC-08 | Users: CRUD (`users/**`), status `PATCH users/{id}/status` (ENABLED, DISABLED, LOCKED), role assignment; password min 8 | `UserService`, UserServiceStatusTest | VT |
| FR-SEC-09 | Roles and permissions: CRUD, add/remove/patch a role's permissions. The ADMINISTRATOR role cannot be updated, deleted or re-permissioned. An HR-assignable role can never hold the 18 seeded system-level permissions of `NEVER_ONBOARDABLE_PERMISSIONS` (user, role and permission create/update/delete/purge, `AUDIT_READ`, `SETTINGS_CREATE/UPDATE/DELETE`, `SYSTEM_SETTING_PURGE`, `SYSTEM_METRICS_READ`; one list shared by `RoleService` and `EmployeeService`; DOC-GAP-11 fixed 2026-10-20). Seeded MANAGEMENT holds `AUDIT_READ` and therefore cannot be assigned by HR (DOC-GAP-12, decided: not HR-assignable). Observed at `5f7a242` (VERIFIED: migration and proposal files): V12 (lines 11-19) sets `roles.hr_assignable = TRUE` for MANAGEMENT; the DL-11 correction exists only in `specs/011-…/proposals/post-v32-seed-corrections.sql`, which is not in `classpath:db/migration`, and V34, the first migration above V32, does not contain it; that HR cannot assign MANAGEMENT is enforced in code (REPORTED: EmployeeServiceRoleGrantTest, not run in this audit); whether to apply the correction is not decided here. A permission held by an active role, or with a system-level name, cannot be renamed (400; DL-15) | `RoleService`, `EmployeeService`, `PermissionService`, RoleServiceNeverOnboardableTest, EmployeeServiceRoleGrantTest, PermissionServiceSystemNameTest, PermissionCatalogueConsistencyPostgresTest, RoleServiceProtectionTest, RoleServicePermissionGrantTest | VT |

### 4.2 Audit (FR-AUD)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| FR-AUD-01 | Create/update/delete/purge of CRUD resources writes an audit row with a flat, allowlisted, redacted snapshot (no entity graphs, no secrets) | `AuditAspect`, `EntityAuditSnapshot`, CrudAuditIT, AuditLogServiceRedactionTest | VT |
| FR-AUD-02 | Security events are audited: LOGIN_SUCCESS, LOGIN_FAILURE, LOGIN_THROTTLED, LOGOUT, LOGOUT_ALL, PASSWORD_RESET_REQUESTED, PASSWORD_RESET, REFRESH_TOKEN_REUSE | SecurityEventAuditTest | VT |
| FR-AUD-03 | `GET audit-logs`, `GET audit-logs/{id}`, `GET audit-logs/entity/{type}/{id}` need `AUDIT_READ` | `AuditLogController` | VI |

### 4.3 Settings and operations (FR-SET, FR-OPS)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| FR-SET-01 | Key/value system settings CRUD and `GET settings/key/{key}`; cached (`systemSettings`) | `SystemSettingController` | VI; deleted/purge need the seeded `SYSTEM_SETTING_VIEW_DELETED`/`SYSTEM_SETTING_PURGE` (ADMINISTRATOR; DOC-GAP-01 fixed 2026-10-20) |
| FR-OPS-01 | `/actuator/health` public; `/actuator/prometheus` and `/actuator/info` need `SYSTEM_METRICS_READ` (an authenticated caller without it gets 403) | `SecurityConfig`, `micrometer-registry-prometheus`; ActuatorAuthorizationTest, E2eFindingsRegressionIT (real endpoint, E2E-F2/F3) | VT |

### 4.4 Master data (FR-MD)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| FR-MD-01 | 24 reference resources offer list (paged, filter, search), get, create, update, soft delete, deleted list and purge, each with its own permissions (`<RESOURCE>_READ/_CREATE/_UPDATE/_DELETE/_VIEW_DELETED/_PURGE`); companies and banks have one extra endpoint each, customers two | API catalogue | VI (generic CRUD framework VT) |
| FR-MD-02 | Customer, supplier and freight-forwarder email is unique among active rows (409 with a client-safe message) | V26-V28, PartnerEmailUniqueIndexPostgresTest, GlobalExceptionHandlerPartnerEmailConflictTest | VT |

### 4.5 Orders (FR-ORD)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| FR-ORD-01 | Orders of type PURCHASE or SALE with items (quantity > 0, unit price ≥ 0, discount and tax ≥ 0); totals computed in the order currency | `OrderService`, OrderServiceMoneyTest | VT |
| FR-ORD-02 | `POST orders/with-customer` creates a customer and an order atomically (`ORDER_CREATE` and `CUSTOMER_CREATE`) | OrderServiceCreateWithCustomerTest | VT |
| FR-ORD-03 | Update: COMPLETED/CANCELLED orders are immutable; items null = keep, empty = remove all, otherwise replace; currency rules | OrderServiceUpdateTest | VT |
| FR-ORD-04 | New orders start DRAFT; statuses DRAFT, PENDING, CONFIRMED, PROCESSING, COMPLETED, CANCELLED, REJECTED exist but no endpoint changes an order's status | `OrderService`, API catalogue | PI (DOC-GAP-04) |

### 4.6 Shipments (FR-SHP)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| FR-SHP-01 | Shipments reference a customer (required), consignee, notify party, ports of loading/discharge, incoterm, shipping term, shipping line, freight forwarder; carry vessel, voyage, B/L number, booking reference, dates, notes; numbered automatically (`SHP-<yyMMdd>-NNN`, date of the JVM time zone, daily sequence) when no number is sent; a sent number must be unique | `ShipmentService` (uniqueness: ShipmentServiceUpdateNumberTest) | VT (uniqueness) / VI (auto-numbering, no test) |
| FR-SHP-02 | Containers (number, type, seal, weights, volume) are created with the shipment, attached by id, or managed through `containers/**` | `ContainerController`, ShipmentMapperUpdateTest | VT |
| FR-SHP-03 | Status `PATCH shipments/{id}/status`: see section 6.3 | ShipmentServiceUpdateStatusTest | VT (DOC-GAP-02) |
| FR-SHP-04 | Documents are linked by `documentIds` on create/update or `POST/DELETE shipments/{id}/documents/{documentId}` (needs `SHIPMENT_UPDATE`, `DOCUMENT_UPDATE`, `SHIPMENT_READ`); link changes are serialized on the shipment row | ShipmentServiceDocumentLinksTest, ShipmentDocumentLinkConcurrencyTest | VT |
| FR-SHP-05 | Government files (PDF, WORD, EXCEL, TEXT) are uploaded, listed, filtered, downloaded per shipment | `GovernmentFileController` | VI |

### 4.7 Document setup (FR-DOC)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| FR-DOC-01 | Document types (code ≤ 20, name, description, default template, numbering columns) | DocumentTypeIT | VT |
| FR-DOC-02 | Numbering configuration per type: prefix ≤ 10 (required), suffix, padding ≥ 1, start ≥ 1, reset NEVER/YEARLY/MONTHLY, number format COMPACT (default) or DASHED (`CI-202610-00001`; code 2-10 upper-case letters/digits, no suffix); the counter is per period in `app.numbering.zone` (Africa/Cairo), taken under a row lock, never moves to an earlier period, and skips numbers already held by a document; an issued series cannot change its scheme and overlapping schemes are refused (409); manual numbers must match the type's scheme (400) and be unused (409) (Spec 015). Full contract: Spec 015 FR-N01..FR-N21 (authoritative). A request that omits the format creates COMPACT (FR-N03, D15-01). An allocation whose number would exceed 50 characters is 409 and is never truncated (FR-N12) | NumberingService, NumberingCounterRacePostgresTest, NumberingSchemeRulesTest, DocumentNumberReservationPostgresTest | VT |
| FR-DOC-03 | A type whose numbering is inactive cannot create documents (refused before any number is taken) | NumberingDeactivatedIT, BR-012 | VT |
| FR-DOC-04 | Templates belong to a document type and a format; versions are DRAFT or PUBLISHED; source types DESIGNER, UPLOADED_EXCEL, UPLOADED_WORD, UPLOADED_PDF; publishing a version makes it the one used | `TemplateVersionService`, TemplateCreationFormatRulesTest | VT |
| FR-DOC-05 | Template mapper: `upload-and-analyze` stores the uploaded Excel/Word file in a temporary area and returns the tokens/cells found; `create-from-mapping` builds the template and version from the mapping (field, block, collection, runtime mappings, signature location) | `TemplateMappingService`, TemplateMappingTempFileTest, spec 002 | VT |
| FR-DOC-06 | `GET template-versions/{id}/preview`, `/file`, `/analysis`, `latest` | TemplateVersionController | VI |
| FR-DOC-07 | Data selection: per generated document, rows and fields of registered tables (`document-selections/**`); row limits (`app.document.max-selected-rows` 5000, child 5000, expanded 10000, rendered 50000); reading a table needs that table's read authority | DocumentSelectionLifecycleTest, DocumentSelectionRowLimitTest, DocumentSelectionRelationAuthorizationTest | VT |
| FR-DOC-08 | Manual document numbers (new in v1.1): `POST documents` (`DOCUMENT_CREATE`) accepts an optional `documentNumber` (at most 50 characters). Blank or absent: the next number is allocated. Otherwise the number is validated (Spec 015 FR-N11; 400) under the configuration locks (FR-N11c), refused if already registered (409, FR-N11b), and reserved by inserting the document; automatic allocation then skips it (FR-N11a, FR-N17). A number issued by `POST numbering/generate/{code}` without a document is not registered (FR-N11b). `DocumentGenerationRequest` has no number field | `GeneratedDocumentService.create`, `GeneratedDocumentController.create`, `GeneratedDocumentRequest.documentNumber`, `NumberingService.checkManualNumber` (source VERIFIED 2026-10-30); Spec 015 FR-N11..N11c, FR-N17 (RECORDED); NumberingSchemeRulesTest, DocumentNumberReservationPostgresTest (existence VERIFIED; results REPORTED) | Implemented; D15-17 OPEN for the committed tree |

### 4.8 Document generation and lifecycle (FR-GEN)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| FR-GEN-01 | `POST documents/generate` (`DOCUMENT_GENERATE`): creates a DRAFT document with the next number and the published template, saves the selections, moves it to PROCESSING, stores an outbox message in the same transaction and answers 202 | `DocumentGenerationController.generateUnified` | VT |
| FR-GEN-02 | An explicit `signatureId` must be the caller's own active signature (404 otherwise); a `shipmentId` needs that shipment's read authority | DocumentGenerationControllerSignatureTest, DocumentGenerationControllerShipmentLinkTest | VT |
| FR-GEN-03 | The generation worker renders the published Excel or Word template with the selected data and runtime values, optionally converts to PDF (`wantsPdf`) with LibreOffice, stamps the signature, uploads the file under a per-attempt storage key, and marks the document COMPLETED; only UPLOADED_EXCEL and UPLOADED_WORD templates can be generated | DocumentGenerationConsumerTest, DocumentConversionServiceTest, DocumentEngineSignatureTest, c3c441a | VT |
| FR-GEN-04 | Duplicate, stale (attempt number) or out-of-state generation messages are ignored; permanent failures mark the document FAILED with a reason; transient failures retry with back-off (2-15 s) and then FAILED via the recoverer and the dead-letter queue | DocumentGenerationRetryFlowTest, DocumentGenerationFailureRecovererTest | VT |
| FR-GEN-05 | `POST documents/{id}/requeue` queues a DRAFT or FAILED document again (no new document) | GeneratedDocumentRequeueTest, DocumentGenerationControllerRequeueTest | VT |
| FR-GEN-06 | External resources in templates (remote images, links) are stripped before conversion; POI resource limits apply | ExternalResourceStripperTest, PoiResourceLimitsTest, LibreOfficeExternalImageContainerTest | VT |
| FR-GEN-07 | Status `PATCH documents/{id}/status`: see section 6.2; PROCESSING, COMPLETED and FAILED are set only by the system; PENDING_APPROVAL, APPROVED and ISSUED need a generated file | GeneratedDocumentLifecycleTest | VT |
| FR-GEN-08 | `GET documents/{id}/download` streams the file (`no-store`) as `{documentNumber}.{extension}` with the extension's content type; `GET documents/{id}/presigned-url?expirySeconds=` (1..3600, default 300) returns a time-limited URL that requests the same name and type; both need `DOCUMENT_DOWNLOAD`, the document's data read access, and a generated file; document responses carry the same name as `downloadFileName` (Spec 015). Whether Cloudflare R2 honours the presigned name and type overrides is NOT VERIFIED (Spec 015 FR-F08, U4; rollout gate D15-16; UNKNOWN); local storage returns its plain URL. The existing `fileName` keeps its stored meaning (FR-F07) | GeneratedDocumentStorageProtectionTest, GeneratedDocumentFileNamesTest, PresignedDownloadUrlTest | VT |
| FR-GEN-09 | `POST documents/{id}/regenerate` replaces the file by an uploaded one (PDF, XLSX, XLSM, XLS, DOCX validated by extension, type and content) for DRAFT, COMPLETED or FAILED documents; the document's minor version is incremented and the change audited | GeneratedDocumentRegenerateTest | VT |
| FR-GEN-10 | `PUT documents/{id}/runtime-values` replaces the runtime values (free key/value map) | GeneratedDocumentMapperRuntimeValuesTest | VT |
| FR-GEN-11 | Synced documents read live master data; `PATCH documents/{id}/unsync?confirm=true` freezes a snapshot (irreversible); `GET data` returns live or snapshot data, `GET/PUT snapshot` reads/edits the snapshot of an unsynced editable document | GeneratedDocumentSyncTest | VT |
| FR-GEN-12 | Signatures: upload an image (validated), label, default flag, owner-only listing, image proxy, trash and purge | SignatureImageValidatorTest, SignatureServiceImageUploadTest | VT |

### 4.9 Shipment bulk generation, Spec 011 (FR-BLK)

Authoritative contract: `specs/011-shipment-document-auto-generation/spec.md` (outcome and reason tables OUT, OUT-R).
Summary here.

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| FR-BLK-01 | `GET/PUT document-types/shipment-defaults`: the system-wide default types (1-50 distinct active types; PUT serialized) | ShipmentDefaultsServiceTest, ShipmentDefaultsConcurrencyPostgresTest | VT |
| FR-BLK-02 | `GET/PUT/DELETE shipments/{id}/document-selection`: the shipment's own list of types (PUT/DELETE lock the shipment) | ShipmentDocumentSelectionServiceTest | VT |
| FR-BLK-03 | `GET/PUT shipments/{id}/custom-values`: a key/value map (≤ 100 entries, key ≤ 100, value ≤ 1000 chars) that seeds each bulk document's runtime values; item values override; never rendered as a shipment field; audit stores keys and a digest only | ShipmentCustomValuesServiceTest, RuntimeValuesPrecedenceTest, DataFetcherExcludedFieldsTest | VT |
| FR-BLK-04 | `POST shipments/{id}/bulk-document-generation`: up to 50 items (or the saved selection, else the defaults), one transaction per item, outcomes QUEUED, REQUEUED, IN_PROGRESS, ALREADY_EXISTS, REJECTED, FAILED_TO_QUEUE with fixed reason codes; 202 if any item was queued, else 200 | ShipmentBulkGenerationServiceTest, ShipmentBulkGenerationPostgresTest, ShipmentBulkGenerationIT | VT |
| FR-BLK-05 | Strict access: `DOCUMENT_GENERATE` + `SHIPMENT_READ`, then every table the shipment contributes must be readable (403 listing authority names only); the tables actually resolved for the snapshot are re-checked (generic 403, nothing created, DL-21) | ShipmentBulkAuthorizationIT, ShipmentBulkGenerationServiceTest | VT |
| FR-BLK-06 | Duplicate rule: never a second live document of a type for the shipment; concurrency-safe lock order (counter → shipment) | ShipmentBulkConcurrencyPostgresTest | VT |
| FR-BLK-07 | Bounds (DEC-08b, delegated decision, owner confirmation pending): 4 concurrent bulk requests per instance (503, `Retry-After: 5`); per item `lock_timeout` 5 s, `statement_timeout` 15 s; an uncertain commit is never reported as queued | ShipmentBulkItemBoundsPostgresTest, ShipmentBulkLostAckPostgresTest | VT |
| FR-BLK-08 | Retry: a FAILED bulk document is retried by the bulk request or by `POST .../retry-failed` (up to 50 candidates, snapshot refreshed, number kept) | ShipmentBulkRetryAllPostgresTest | VT |
| FR-BLK-09 | `GET shipments/{id}/bulk-document-generation`: uncached reconciliation of the shipment's bulk documents (`no-store`) | ShipmentBulkReconciliationPostgresTest | VT |

### 4.10 Email (FR-EML)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| FR-EML-01 | Email templates CRUD (name ≤ 50, subject ≤ 255, body); `{{variable}}` placeholders | `EmailTemplateController` | VI |
| FR-EML-02 | `POST emails` (`EMAIL_SEND`): to/cc/bcc lists, single-line subject ≤ 255, HTML body (sanitized), optional text body, attachments = generated documents the caller may read, optional shipment/customer link; at most 50 recipients, 10 attachments of at most 3 MB each, 500000 body characters (`app.email.max-*`); stored QUEUED with an outbox event in one transaction; 202. Newly queued attachments use the derived `{documentNumber}.{ext}` name and content type; emails already queued keep their snapshot (Spec 015 FR-F07; RECORDED) | `EmailController`, `EmailService`, EmailControllerTest, EmailHtmlSanitizerTest | VT |
| FR-EML-03 | Delivery worker claims QUEUED → PROCESSING, reads attachments from storage, sends via Microsoft Graph, marks SENT; a failure releases the claim and retries (1-5 s back-off), then FAILED and dead-letter; a worker that dies leaves PROCESSING, recovered after the lease (30 min) by the recovery job (every 60 s), up to 5 attempts | `EmailDeliveryWorker`, `JpaEmailDeliveryStore`, EmailDeliveryWorkerTest, EmailPersistencePostgresTest | VT |
| FR-EML-04 | Legacy `POST email/send/sync` and `email/send/async`: one recipient, a named template with variables, optional document attachment | `EmailSendController`, EmailSendControllerAuthorizationTest | VT |
| FR-EML-05 | Bounces go to `microsoft.graph.bounce-email` | config | VI (part of FEAT-34) |
| FR-EML-06 | Email history, read-all/read-own and retry endpoints | permissions seeded only | RO (DOC-GAP-05, BR-023) |

### 4.11 HR (FR-HR) and finance (FR-FIN)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| FR-HR-01 | Departments (code, name, manager) and positions (code, name, grade) CRUD | controllers | VI |
| FR-HR-02 | Employees: personal, contact, employment data; `hireDate` required; optional login account (`createLogin`, needs `EMPLOYEE_CREATE` and `USER_CREATE`), roles limited to HR-assignable ones | EmployeeServiceCreateLoginTest, EmployeeServiceRoleGrantTest | VT |
| FR-HR-03 | Sensitive fields (salary, national ID, bank, social insurance) only with `EMPLOYEE_SENSITIVE_READ` | EmployeeSensitiveAccessTest | VT |
| FR-HR-04 | `PATCH employees/{id}/terminate`: status TERMINATED (statuses OFFERED, ACTIVE, ON_LEAVE, TERMINATED), date and reason; the linked user is deactivated and its sessions revoked | EmployeeServiceTerminationSessionTest | VT |
| FR-FIN-01 | Finance settings: base currency (3 letters, unchangeable once money records exist), fiscal-year start month, default VAT rate, default payment-terms days | BaseCurrencyGuardPostgresTest | VT |
| FR-FIN-02 | Financial documents are recorded automatically and idempotently when a generated COMMERCIAL_INVOICE or PROFORMA_INVOICE (receivable) or PAYSLIP (payroll) completes; read-only API | FinancialDocumentSummaryRefreshTest | VT |
| FR-FIN-03 | Finance summary: outstanding receivables, upcoming payables, cash in transit, receivables ageing 0-30/31-60/61-90/90+ in the base currency; recalculated after a new financial document or on `POST finance/summary/recalculate` | FinanceSummaryRefreshPostgresTest | VT |
| FR-FIN-04 | Payment methods and expense categories CRUD | controllers | VI |
| FR-FIN-05 | Expenses and payments | tables `expenses`, `payments` (V9) and `EXPENSE_*`/`PAYMENT_*` permissions only | PI (DOC-GAP-06) |

### 4.12 Reporting (FR-REP)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| FR-REP-01 | `GET reports/dashboard` (summary counts and recent documents), `reports/documents` and `reports/shipments` (statistics), `REPORT_READ`, cached | `ReportingService` | VI (no test) |

## 5. Roles and permissions

Permission-based; 6 seeded roles, 268 permissions, 423 grants (RECORDED, generated at V32; V34 adds no permission:
VERIFIED): [roles and permissions](../security/roles-and-permissions.md). Deny by default for the inherited CRUD handlers (`denyAll()` in `AbstractCrudController`); every other handler must carry its own `@PreAuthorize`, which ControllerAuthorizationGuardTest enforces structurally; at URL level every request except the public paths needs authentication (`anyRequest().authenticated()`). Known inconsistency: 2 endpoints (deleted list and purge of generated documents) reference authorities that are not
seeded and stay closed on purpose (DOC-GAP-01, remaining part); 21 seeded permissions are referenced by no endpoint.

## 6. State models

### 6.1 Generation status (per document, set by the system)

`PENDING` (never requested) → `QUEUED` (outbox written) → `GENERATING` → `COMPLETED` or `FAILED`. Status VT
(GeneratedDocumentMarkFailedTest, DocumentGenerationCompletionGuardTest).

### 6.2 Document status (`GeneratedDocumentService.validateStatusTransition`)

```mermaid
stateDiagram-v2
    [*] --> DRAFT
    DRAFT --> PROCESSING : generate / requeue (system)
    DRAFT --> PENDING_APPROVAL
    DRAFT --> CANCELLED
    PROCESSING --> COMPLETED : system
    PROCESSING --> FAILED : system
    PROCESSING --> CANCELLED
    COMPLETED --> APPROVED
    COMPLETED --> ISSUED
    COMPLETED --> CANCELLED
    PENDING_APPROVAL --> APPROVED
    PENDING_APPROVAL --> DRAFT
    PENDING_APPROVAL --> CANCELLED
    APPROVED --> ISSUED
    APPROVED --> DRAFT
    APPROVED --> CANCELLED
    ISSUED --> ARCHIVED
    FAILED --> DRAFT
    FAILED --> CANCELLED
    CANCELLED --> [*]
    ARCHIVED --> [*]
```

Clients may request DRAFT, PENDING_APPROVAL, APPROVED, ISSUED, CANCELLED, ARCHIVED (the last three of the approval path
need a generated file); PROCESSING, COMPLETED and FAILED are system-only (400). An invalid step is 400
(`InvalidStateTransitionException`). **Gap DOC-GAP-02:** SENT, PAID, REJECTED, REVOKED, EXPIRED and ON_HOLD exist in the
enum, but no transition leads to them and a document in one of them could not move ("Unknown status"). Status: VT for
the diagram, RO for the six extra values.

### 6.3 Shipment status (`ShipmentService.validateStatusTransition`)

`PLANNED → CONFIRMED → IN_TRANSIT → ARRIVED → DELIVERED`; `CANCELLED` from PLANNED, CONFIRMED, IN_TRANSIT or ARRIVED;
DELIVERED and CANCELLED are final. **Gap DOC-GAP-02:** 19 further enum values (RETURNED, ON_HOLD, DELAYED, LOST,
DAMAGED, UNDER_INSPECTION, customs states and their PARTIALLY_* forms) are not reachable through the API. Status: VT /
RO.

### 6.4 Other state models

| Entity | States | Transitions | Status |
|---|---|---|---|
| Template version | DRAFT, PUBLISHED | create DRAFT → `publish` → PUBLISHED; DRAFT versions can be deleted | VT |
| Outbox message | PENDING, SENT, FAILED | fast path or poller publishes PENDING → SENT on broker confirmation; publish failure (poller) → FAILED (attempt +1); FAILED reset to PENDING after 1 h up to 5 attempts; SENT purged after 30 days | VT |
| Email message | QUEUED, PROCESSING, SENT, FAILED | claim, send, release on failure, recovery after the lease, FAILED after max attempts | VT |
| Order | DRAFT … REJECTED (7) | created DRAFT; immutable at COMPLETED/CANCELLED; no status endpoint | PI (DOC-GAP-04) |
| Employee | OFFERED, ACTIVE, ON_LEAVE, TERMINATED | set on create/update (validated), TERMINATED via terminate (final) | VT |
| User account | ENABLED, DISABLED, LOCKED (request); stored active flag and user status | `PATCH users/{id}/status` | VT |

## 7. Workflows

Sequence of the main flows: [feature inventory section 5](../traceability/feature-inventory.md#5-end-to-end-flows)
and the [architecture](../architecture/architecture-and-decisions.md#3-runtime-flows) (generation, email, bulk).

## 8. Validation

Bean Validation on every request DTO: [validation rules](validation-rules.md). Service-level rules (uniqueness,
existence, state, ownership, row limits, money rules) are in section 4.

## 9. Errors

One error body: `ApiError {timestamp, status, error, message, path, details[]}`; messages are client-safe (no
exception text, BR-008; GlobalExceptionHandlerLeakTest).

| Condition | HTTP |
|---|---|
| Validation, unreadable body, type mismatch, invalid filter, invalid state transition, `IllegalArgumentException`, `BadRequestException`, `DocumentGenerationException` | 400 |
| Not authenticated / invalid token | 401 |
| Missing permission or data access | 403 |
| Not found (`ResourceNotFoundException`, `DocumentNotFoundException`) | 404 |
| Duplicate, conflict, `IllegalStateException`, `PermanentFailureException`, partner-email, document-number or DASHED numbering-code unique-index violation | 409 |
| Any other data-integrity violation ("Data integrity constraint violated") | 400 |
| Upload too large | 413 |
| Template validation failure | 422 |
| Throttled | 429 (`TooManyRequestsException`) |
| Unexpected | 500 (generic message) |
| Authentication store (Redis) unavailable; bulk capacity reached | 503 |

Numbering and manual-number messages and statuses: Spec 015 `spec.md` §3.7 (RECORDED).

## 10. Security requirements (NFR-SEC)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| NFR-SEC-01 | Stateless JWT; CSRF disabled (no cookies); CORS limited to `app.cors.allowed-origins` (`CORS_ALLOWED_ORIGINS` in prod) | `SecurityConfig` | VT |
| NFR-SEC-02 | Inherited CRUD handlers deny by default; every other handler declares method security (structural guard test); everything else needs authentication | ControllerAuthorizationGuardTest, CrudEndpointAuthorizationTest | VT |
| NFR-SEC-03 | Brute-force protection (FR-SEC-07). Redis-outage behaviour differs per mechanism; see FR-SEC-07 (a)-(d) | SecurityRedisOutageFlowTest (results REPORTED) | VT |
| NFR-SEC-04 | Secrets only from the environment (`JWT_SECRET`, `R2_*`, `GRAPH_*`, DB password); R2 credentials have no defaults | `application-*.properties`, 18ed966, R2StorageConfigurationTest | VT |
| NFR-SEC-05 | Uploaded and generated files are validated by content, not only by extension; storage keys of generated files are system-assigned and protected | GeneratedDocumentStorageProtectionTest, TemplateStorageKeyEnforcementTest | VT |
| NFR-SEC-06 | Email HTML is sanitized; legacy path escapes variables | EmailHtmlSanitizerTest (98), GraphEmailServiceHtmlEscapingTest | VT |
| NFR-SEC-07 | Audit rows never hold secrets (redaction, V16 cleanup) | AuditLogSecretCleanupPostgresTest | VT |
| NFR-SEC-08 | Known open items: JWT signed with one HMAC key without key id (no rotation); see `SECURITY-HANDOFF.md` section 4. Note: that handoff's "unauthenticated requests get 403" is outdated; the current entry point answers 401 (`AuthenticationUnavailableEntryPoint` falls back to Spring's HTTP-status entry point with 401, 503 when the authentication store is unavailable) | `SecurityConfig`, GlobalExceptionHandlerAuthTest | documented |

## 11. Integrations

| System | Use | Configuration | Status |
|---|---|---|---|
| PostgreSQL 16 | all persistent data | `spring.datasource.*`, `DB_*` | VT |
| Redis | caches, access-token blacklist, throttling | `REDIS_HOST/PORT` | VT |
| RabbitMQ | queues `edms.document.queue`, `edms.email.delivery.queue`, `edms.email.queue` (legacy) with DLX/DLQ; publisher confirms | `RABBITMQ_*` | VT |
| Cloudflare R2 (S3 API) | template files, generated files, government files, signature images; presigned URLs | `R2_ENDPOINT`, `R2_ACCESS_KEY`, `R2_SECRET_KEY`, `R2_BUCKET` | VT (config), VI (live service not tested); presigned name and type overrides UNKNOWN (Spec 015 U4) |
| Microsoft Graph | sending mail as `GRAPH_SENDER_EMAIL` | `GRAPH_TENANT_ID`, `GRAPH_CLIENT_ID`, `GRAPH_CLIENT_SECRET` | VT with a mocked client; live tenant UK |
| LibreOffice | Office → PDF conversion (`soffice`, 120 s timeout, 2 concurrent) | `LIBREOFFICE_BINARY` | VT (container image) |

## 12. Asynchronous processing

| Mechanism | Detail | Status |
|---|---|---|
| Transactional outbox | business change and outbox row commit together; after commit a bounded fast-path pool (2 threads, queue 500) publishes; the poller (every 5 s, rows older than 2 s) publishes the rest; FAILED rows retried after 1 h up to 5 attempts; SENT rows purged daily 03:00 after 30 days. A job every 10 minutes first marks FAILED any document whose latest generation message has used all its publish attempts (the document can then be requeued), then resets FAILED messages older than 1 hour to PENDING, up to 5 attempts (`OutboxMessagePublisher.retryFailedMessages`; VERIFIED 2026-10-30) | VT (AUD-27 fix, Spec 011 EV-R13) |
| Document generation consumer | prefetch 1, 2-8 consumers, stateless retry with back-off 2-15 s, recoverer marks FAILED; DLQ listener | VT |
| Email delivery worker | prefetch/concurrency configurable (2-4 default), retry 1-5 s, recoverer FAILED + DLQ; recovery job every 60 s with a 30-minute lease, max 5 attempts | VT |
| Legacy email listener | `edms.email.queue`, 2 retries, then DLQ | VT |
| Refresh-token purge | cron `0 30 3 * * *` | VI |

## 13. Non-functional requirements (evidence only)

| ID | Requirement | Evidence | Status |
|---|---|---|---|
| NFR-PERF-01 | A bulk request of N items reads the shipment tables once (constant) and issues a constant number of statements per item | S-10 `ShipmentBulkQueryCountPostgresTest` | VT |
| NFR-PERF-02 | Measured on one host (local PostgreSQL, pool 10): bulk N=50 ≈ 2.1 s median; 16 concurrent bulk requests ≈ 2.5 s, none lost | Spec 011 M-01b (`specs/011-…/m01/results-after-aud27.txt`) | measured locally only; production UK |
| NFR-CAP-01 | At most 4 concurrent bulk requests per instance; outbox fast path ≤ 2 connections | DEC-08b, AUD-27 | VT |
| NFR-REL-01 | Every document generation or email is delivered at least once (outbox + poller + recovery); consumers are idempotent (generation attempt check, email claim) | outbox, consumer tests | VT |
| NFR-LIM-01 | Upload ≤ 10 MB (request ≤ 12 MB); row limits 5000/5000/10000/50000; LibreOffice 120 s; presigned URL ≤ 3600 s; list page size default 20 (signatures max 100) | config, UploadLimitTest, DocumentRowLimitTest | VT |
| NFR-DATA-01 | Schema changes only by Flyway; validate on migrate; no Flyway target: pending migrations discovered at `classpath:db/migration` are applied at startup (V1-V32, V34); Hibernate `validate` (base and dev properties) or `none` (prod; the compose files also force `none`) | FlywayTargetGuardTest, FlywayValidationPolicyConfigTest | VT |
| NFR-OBS-01 | Health, Prometheus metrics, structured logs (no exception text to clients); client errors (unknown route, wrong method or media type, missing parameter) keep their 4xx status instead of a logged 500 | ActuatorAuthorizationTest, E2eFindingsRegressionIT (E2E-F1/F2) | VT |
| NFR-PORT-01 | Runs in Docker (`Dockerfile.dev/prod`, compose files) with LibreOffice in the image | Docker files | VI (image not reproducible: floating base tag, unpinned packages; Spec 011 O3) |

## 14. Conflicts between requirements and implementation

| ID | Conflict | Location |
|---|---|---|
| DOC-GAP-01 | 2 generated-document endpoints require unseeded authorities and are unsupported in v1 (decided; the 4 others fixed 2026-10-20) | [roles and permissions](../security/roles-and-permissions.md#consistency-between-code-and-seed) |
| DOC-GAP-02 | 19 shipment and 6 document statuses unreachable (deferred to a later workflow change) | sections 6.2, 6.3 |
| DOC-GAP-03 | DESIGNER and UPLOADED_PDF template source types exist but cannot be generated; creation already refuses them (BR-030(b)), so only legacy rows are affected | FR-DOC-04, FR-GEN-03 |
| DOC-GAP-04 | Order statuses beyond DRAFT have no endpoint (deferred to a later workflow change) | FR-ORD-04 |
| DOC-GAP-05 | Email history/retry and file-management permissions without endpoints | FR-EML-06 |
| DOC-GAP-06 | Expenses and payments schema without application code | FR-FIN-05 |
| DOC-GAP-07 | The SALES role names quotations and sales contracts; none exist. Observed at `5f7a242` (VERIFIED: migration and proposal files): V3 (line 218) still describes SALES as "customers, quotations, sales contracts"; the DL-16 correction exists only in `specs/011-…/proposals/post-v32-seed-corrections.sql`, which is not in `classpath:db/migration`, and V34 does not contain it; whether to apply it is not decided here | BRD Q-04 |
| DOC-GAP-08 | Several implemented features have no behavioural tests | [feature inventory](../traceability/feature-inventory.md) |
| DOC-GAP-11 | The HR-assignable block list named five permissions that do not exist and missed seeded administration permissions (fixed 2026-10-20) | FR-SEC-09 |
| DOC-GAP-12 | Seeded MANAGEMENT is HR-assignable but holds `AUDIT_READ`, so HR cannot assign it (decided: not HR-assignable; the stored flag has not been corrected by any migration — see FR-SEC-09) | FR-SEC-09 |

Follow-up actions: [traceability matrix 5](../traceability/traceability-matrices.md#5-gaps-to-follow-up-actions).
