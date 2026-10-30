# User manual — Almanara EDMS

Version 1.1, 2026-10-30 (1.0: 2026-10-19). Describes the behaviour of the committed `main` at `5f7a242` (RECORDED: the
session-start repository snapshot and the owner's instruction; not independently verified in this phase). Local
uncommitted changes present at that snapshot (`docker-compose.yml`, `pom.xml`, untracked files) are not described.
Version 1.0 described `cc32464` plus the then-uncommitted tree. Status legend and evidence labels:
[documentation index](../DOCUMENTATION-INDEX.md#status-legend).

## 1. About this manual

**What it covers.** Every user-facing feature found in the system ([feature inventory](../traceability/feature-inventory.md)),
as tasks: who may do it, what to provide, what happens, what can go wrong.

**What it does not cover — read this first.** This repository is the server. It has no screens. The menus, buttons and
page names of the application you use come from a separate client application that was not available for this
documentation, so this manual names each task by the **operation** the client performs (for example
`POST /api/v1/documents/generate`). Your screen will show a button or form for it; its label is not known here. No
screenshots are included because no genuine screens exist in this repository. The older
[getting-started guide](getting-started.md) describes screens (Dashboard, menus) that could not be verified.

**Conventions.**
- Paths start with `/api/v1`. Your client signs every request for you after you log in.
- *Needs*: the permission(s) your role must hold. If you lack one you get **403 Forbidden**. Which roles hold which
  permission: [roles and permissions](../security/roles-and-permissions.md).
- Deleting a record is a **soft delete**: it disappears from normal lists, can be seen in the "deleted" list, and can
  later be **purged** (removed forever) by someone with the purge permission.
- Lists are paged (20 per page by default) and can be searched and filtered.
- Errors have a short message and, for invalid input, the list of fields in error ([section 13](#13-troubleshooting)).

## 2. Signing in and your account

### 2.1 Sign in (FEAT-01)
1. Enter your username and password. The client calls `POST /auth/login`.
2. On success you are signed in for 30 minutes; the client renews your session automatically (`POST /auth/refresh`)
   as long as it is used at least once every 7 days, and for at most 30 days after you signed in; then sign in again.
3. Wrong username or password: "Invalid username or password" (401). A disabled or locked account cannot sign in.

### 2.2 Sign out
- `POST /auth/logout` ends this session at once (the token becomes unusable even before it expires).
- `POST /auth/logout-all` ends all your sessions on every device.

### 2.3 Session ended unexpectedly
Your session ends when it expires, when you or an administrator signs out all sessions, when your account is disabled
or locked, or when your employee record is terminated. If the client reports that a renewal token was "reused", every
session of that login was ended for safety: sign in again and tell your administrator if you did not cause it.

### 2.4 Forgot your password (FEAT-03)
1. Enter your email address (`POST /auth/forgot-password`). The answer is the same whether or not the address is known.
2. If an active account has that email, you receive an email from the system with a reset link.
3. Open the link and choose a new password of at least 8 characters (`POST /auth/reset-password`).
4. An expired or already used link is refused: request a new one.

### 2.5 Too many attempts (FEAT-04)
After 5 failed sign-ins for one username from one network address within 15 minutes (or more broadly 20 per username,
100 per address), sign-in is refused with **429 Too Many Requests** until the window passes. Password-reset requests
are limited to 3 per email per hour, and password resets to 30 per network address per 15 minutes. If the system answers 503 while you are signed in, or when you sign out, a
supporting service is unavailable: try again later and tell your administrator.

## 3. Administration

### 3.1 Users (FEAT-05) — *Needs* `USER_READ` / `USER_CREATE` / `USER_UPDATE` / `USER_DELETE`
- **Create a user:** username (3-50 characters), email, full name, password (at least 8), roles. Username and email
  must be unique (409 otherwise).
- **Enable, disable or lock:** `PATCH /users/{id}/status` with ENABLED, DISABLED or LOCKED. Disabling or locking stops
  the user signing in.
- **Change roles:** update the user with the new list of roles.
- The very first account of a new installation is created by the registration step ([operations guide, section 4](../operations/admin-operations-guide.md#4-access-administration)).

### 3.2 Roles and permissions (FEAT-06) — *Needs* `ROLE_*`, `PERMISSION_*`
- Create a role, then add or remove permissions (`POST`, `DELETE` or `PATCH /roles/{id}/permissions`).
- The ADMINISTRATOR role cannot be changed, deleted or given other permissions.
- A role marked *HR-assignable* (it can be given to employees by HR) cannot receive any user, role or permission
  administration permission (create, update, delete, purge), `AUDIT_READ`, a system-settings change or purge
  permission, or `SYSTEM_METRICS_READ`; the request is refused with 400. Read-only access to users, roles,
  permissions and settings is allowed. The seeded MANAGEMENT role holds `AUDIT_READ`, so HR cannot give it to an
  employee; an administrator assigns it through user management (DOC-GAP-12). To change the MANAGEMENT role itself,
  send `"hrAssignable": false` in the same `PUT /roles/{id}` request, otherwise the change is refused with 400.
- A permission that a role holds cannot be renamed (400): remove it from every role first. The 18 system-level
  permission names can never be renamed, and no permission can be renamed to one of them. Descriptions can change.
- Deleted lists and purge of document selections and of system settings are available to administrators. The
  deleted list and purge of generated documents are not supported in this version and answer 403 to everyone
  (DOC-GAP-01, [gap register](../traceability/traceability-matrices.md#5-gaps-to-follow-up-actions)).

### 3.3 Employees as users
See [section 10, HR](#10-hr) (employees with a login).

### 3.4 Audit trail (FEAT-07) — *Needs* `AUDIT_READ`
- List audit entries (`GET /audit-logs`, filter and search), open one, or list all entries of one record
  (`GET /audit-logs/entity/{entityType}/{entityId}`).
- Entries show who did what and when, with a summary of before/after values. Secrets (passwords, tokens) and document
  contents are never stored.

### 3.5 System settings (FEAT-08) — *Needs* `SETTINGS_READ` / `SETTINGS_CREATE` / `SETTINGS_UPDATE` / `SETTINGS_DELETE`
Key/value settings: create (key up to 100 characters, value, description), change, delete; read one by key
(`GET /settings/key/{key}`). No setting is seeded in a new installation.

## 4. Master data

All master-data records follow the same pattern: list, open, create, change, delete (soft), see deleted, purge. Each
record type has its own permissions named after it, for example `CUSTOMER_READ`, `CUSTOMER_CREATE`,
`CUSTOMER_UPDATE`, `CUSTOMER_DELETE`, `CUSTOMER_VIEW_DELETED`, `CUSTOMER_PURGE`. Required fields and lengths:
[validation rules](../requirements/validation-rules.md).

### 4.1 Customers, suppliers, freight forwarders (FEAT-10, FEAT-11)
- **Customer:** company name required; code, country, city, address, contact person, email, phone, tax number,
  preferred currency, payment terms and incoterm optional.
- **Email must be unique** among active customers (likewise among suppliers and among forwarders): a duplicate is
  refused with 409 and a message naming the conflict.
- **Customer with totals:** `GET /customers/with-totals` lists customers with their order statistics.
- **A customer's orders:** `GET /customers/{id}/orders`.

### 4.2 Products and specifications (FEAT-12)
- Product: name required; code, category, HS code, country of origin, brand, default packing, unit of measure,
  description.
- Product specification: product code required; grade, size, crop year, moisture, purity, broken %, defects, colour,
  brix, storage temperature.

### 4.3 Reference lists (FEAT-13, FEAT-14)
Ports (name, UN/LOCODE, type required), incoterms (code, name), shipping lines, shipping terms, shipping marks (per
customer code, content up to 2000 characters), container types, packing types, consignees, notify parties, customs
brokers, inspection companies, company profile (name, registrations, logo URL), countries (name, ISO code), currencies
(code, name, exchange rate), banks (name, currency of 3 letters), payment terms, units of measure, certificate types,
standard clauses (title, content up to 4000 characters).

## 5. Orders (FEAT-15) — *Needs* `ORDER_*`

1. **Create an order** for an existing customer: type PURCHASE or SALE, currency, items (each: product or product name,
   unit, quantity above 0, unit price, optional discount and tax). The order starts as DRAFT; totals are computed.
2. **Create an order and a new customer together** (`POST /orders/with-customer`, *Needs* also `CUSTOMER_CREATE`): if
   either fails, neither is saved.
3. **Change an order:** sending items replaces them; sending an empty list removes all; leaving items out keeps them.
4. **Find by number:** `GET /orders/by-number/{orderNumber}`.
5. **Rules:** a COMPLETED or CANCELLED order can no longer be changed (409). There is currently no operation to move an
   order to another status (DOC-GAP-04).

## 6. Shipments

### 6.1 Create and maintain a shipment (FEAT-16) — *Needs* `SHIPMENT_CREATE` / `SHIPMENT_UPDATE`
- Required: the customer. Optional: consignee, notify party, ports of loading and discharge, place of delivery,
  incoterm, shipping term, shipping line, freight forwarder, vessel, voyage, B/L number, booking reference, shipping
  and arrival dates, notes, containers.
- Leave the shipment number empty to get one automatically (`SHP-<yyMMdd>-NNN`, for example `SHP-261019-001`); a
  number you type must be unique.
- Containers: add them with the shipment, attach existing ones by id, or manage them under `/containers`.

### 6.2 Move a shipment through its statuses (FEAT-17) — `PATCH /shipments/{id}/status?status=…`
Allowed: PLANNED → CONFIRMED → IN_TRANSIT → ARRIVED → DELIVERED, and CANCELLED from any status before DELIVERED.
DELIVERED and CANCELLED are final. Any other move is refused (400, "Invalid transition"). Other statuses that a client
may list (on hold, delayed, customs states…) cannot be set today (DOC-GAP-02).

### 6.3 Attach documents to a shipment (FEAT-18) — *Needs* `SHIPMENT_UPDATE`, `DOCUMENT_UPDATE`, `SHIPMENT_READ`
Attach (`POST /shipments/{id}/documents/{documentId}`) or detach (`DELETE …`), or send the document list when creating
or changing the shipment. A document linked to a shipment reads that shipment's data when generated.

### 6.4 Government files (FEAT-19)
Upload a PDF, Word, Excel or text file to a shipment, give it a name and description, list (also filtered), download,
delete. A shipment shows and changes only its own files, and a deleted file can no longer be downloaded. *Needs*
`SHIPMENT_UPDATE` to upload, `SHIPMENT_READ` to list or download, `SHIPMENT_DELETE` to delete.

## 7. Documents

### 7.1 Document types and numbering (FEAT-20) — *Needs* `DOCUMENT_TYPE_*`
1. Create a document type: name required, code (up to 20), description.
2. Give it numbering: prefix (required, up to 10), suffix, padding (digits), first number, reset NEVER, YEARLY or
   MONTHLY, and a number format. If you choose no format, the format is **compact**.
   - **Compact:** the prefix, then the suffix (if any), then the period (the two-digit year for YEARLY, or year and
     month for MONTHLY), then the zero-padded number.
   - **Dashed** (only if you choose it): `<code>-<yyyyMM>-<number>` (MONTHLY), `<code>-<yyyy>-<number>` (YEARLY) or
     `<code>-<number>` (NEVER), for example `CI-202610-00001`. The code is 2-10 capital letters or digits starting
     with a letter, and a dashed scheme has no suffix.

   Periods follow Cairo time. Once a series has issued a number, its scheme cannot be changed (409). A scheme that
   could produce another configuration's numbers is refused (409).
3. A type whose numbering is inactive cannot produce documents.
4. Five HR document types are present in a new installation (offer letter, employment contract, payslip, experience
   letter, warning letter), without numbering or templates.

### 7.1a Give a document your own number — *Needs* `DOCUMENT_CREATE`
When you create a document (`POST /documents`), you may enter its number (`documentNumber`); leave it empty to get the
next number.
- Allowed: letters, digits and `. _ / -`, up to 50 characters, starting with a letter or digit.
- If the document type has numbering, the number must fit its scheme (400; the message shows an example).
- A number that is already used is refused (409).
- Once the document is created, the number is reserved, and automatic numbering skips it.

The generate operation (7.4) has no field for a number of your own.

### 7.2 Templates (FEAT-21) — *Needs* `TEMPLATE_CREATE` / `TEMPLATE_READ` / `TEMPLATE_PUBLISH`
1. **Upload and analyse** an Excel or Word file (`POST /template-mapper/upload-and-analyze`): the system lists the
   placeholders and cells it found.
2. **Map** each placeholder to a data field, a repeating block (lines of a table), a runtime value (typed at generation)
   or the signature position, then create the template (`POST /template-mapper/create-from-mapping`). The template gets
   a first version in DRAFT.
3. **Preview** a version, download its file or see its analysis.
4. **Publish** the version (`PATCH /template-versions/{id}/publish`). Only the published version is used to generate.
   New versions start as DRAFT; a draft can be deleted.
5. Only Excel and Word templates can generate documents; PDF output is produced by converting them (DOC-GAP-03).

### 7.3 Choose the data of a document (FEAT-22) — *Needs* `DOCUMENT_CREATE` / `DOCUMENT_UPDATE`
A document's data is a set of **selections**: a table (for example customers, products, containers), the rows and the
fields. Limits: 5000 selected rows per table, 50000 rendered rows. You can only select tables you are allowed to read
(otherwise 403).

### 7.4 Generate a document (FEAT-23) — *Needs* `DOCUMENT_GENERATE`
1. Choose the document type, the format (EXCEL or WORD; the default template's format if omitted), the selections,
   optional runtime values (free text fields of the template), whether you want a **PDF**, optionally one of **your own
   signatures**, and optionally the shipment it belongs to.
2. The system creates the document with its next number and answers at once ("Document created and generation
   queued", 202). The document is PROCESSING.
3. Generation runs in the background, usually within seconds. When it finishes the document is COMPLETED and has a
   file; if it fails it is FAILED with a reason.
4. **Retry a failed or draft document:** `POST /documents/{id}/requeue` (optionally PDF and signature again). No new
   number is used.

### 7.5 Review, approve, issue, download (FEAT-24) — `PATCH /documents/{id}/status?status=…`, *Needs* `DOCUMENT_UPDATE`
- Approval path: COMPLETED → PENDING_APPROVAL → APPROVED → ISSUED → ARCHIVED. You may also approve or issue straight
  from COMPLETED, return a pending or approved document to DRAFT, or cancel it. ISSUED documents can only be archived;
  CANCELLED and ARCHIVED are final.
- You cannot set PROCESSING, COMPLETED or FAILED yourself, and a document without a generated file cannot enter
  approval (409 "has not been generated yet").
- **Download** the file (`GET /documents/{id}/download`) or get a temporary link valid 1 second to 1 hour, 5 minutes by
  default (`GET /documents/{id}/presigned-url`). *Needs* `DOCUMENT_DOWNLOAD` and read access to the document's data.
  The file is named after the document number, for example `CI-202610-00001.pdf`, also for documents generated before
  this change. The temporary link requests the same name (whether the storage service honours it is not verified).
- **Replace the file** with one you edited (`POST /documents/{id}/regenerate`, a PDF, XLSX, XLSM, XLS or DOCX file):
  allowed for DRAFT, COMPLETED or FAILED documents; the document's version goes up.
- **Change runtime values:** `PUT /documents/{id}/runtime-values`.

### 7.6 Keep a document's data fixed (FEAT-25)
New documents are *synced*: they always show current master data. **Unsync** (`PATCH /documents/{id}/unsync?confirm=true`)
freezes the data as it is now; this cannot be undone. After that you can view the frozen data
(`GET /documents/{id}/snapshot`) and edit it (`PUT …/snapshot`) while the document is still editable.

### 7.7 Your signatures (FEAT-26) — *Needs* `SIGNATURE_*`
Upload an image of your signature with a label, mark one as default, rename, delete (to a trash you can see) and purge.
Nobody else, administrators included, can see or use your signatures. Choose one when generating to stamp it on the
document at the position the template defines.

## 8. Shipment document set (Spec 011)

### 8.1 System default document types (FEAT-27) — read with `DOCUMENT_TYPE_READ` or `DOCUMENT_GENERATE`; change with `DOCUMENT_TYPE_UPDATE`
`GET/PUT /document-types/shipment-defaults`: 1 to 50 active document types used when a shipment has no own list.
Readiness details (why a type is not ready: inactive, no template, numbering inactive) are shown only with
`DOCUMENT_TYPE_READ`.

### 8.2 A shipment's own document list (FEAT-28) — read `SHIPMENT_READ`, change `SHIPMENT_UPDATE`
`GET/PUT/DELETE /shipments/{id}/document-selection`: 1 to 50 active types; deleting returns the shipment to the
defaults. A saved list that contains a type deactivated later cannot be saved again unchanged: remove that type first
(decision D-H, awaiting owner confirmation).

### 8.3 Shipment custom values (FEAT-29)
`GET/PUT /shipments/{id}/custom-values`: up to 100 name/value pairs (name up to 100, value up to 1000 characters) that
are copied into the runtime values of every document generated in bulk for the shipment; a value given for one item
overrides it. Sending `{}` clears them.

### 8.4 Generate the set (FEAT-30) — *Needs* `DOCUMENT_GENERATE`, `SHIPMENT_READ` and read access to every party and port of the shipment
1. `POST /shipments/{id}/bulk-document-generation` with up to 50 items (type, optional format, PDF, signature,
   runtime values, selections) or with no items, which uses the shipment's list, else the defaults.
2. Each item is handled on its own and reported: **QUEUED** (created and queued), **IN_PROGRESS** (one is already being
   generated), **ALREADY_EXISTS** (a live document of that type exists), **REQUEUED** (a failed one was retried),
   **REJECTED** (with a reason such as TYPE_INACTIVE, NO_TEMPLATE, NUMBERING_INACTIVE, SELECTION_NOT_AUTHORIZED),
   **FAILED_TO_QUEUE** (with *retryable* true or false). Answer 202 if anything was queued, else 200.
3. Under the default roles only an administrator can do this; others get 403 naming the read permissions they lack.
4. **503 "Too many bulk document requests are running"** with *Retry-After 5*: wait 5 seconds and send again; nothing
   was done.
5. Sending the same request again is safe: no second document of a type is created.

### 8.5 Retry failed bulk documents (FEAT-31)
Send the bulk request again (failed documents of the requested types are retried, keeping their number), or
`POST /shipments/{id}/bulk-document-generation/retry-failed` (optional PDF and signature) to retry all failed bulk
documents of the shipment, up to 50 at a time.

### 8.6 Check what exists (FEAT-32) — *Needs* `SHIPMENT_READ` and `DOCUMENT_READ`
`GET /shipments/{id}/bulk-document-generation` lists the shipment's bulk documents as they are now (never cached). Use
it when a response was lost or an item said FAILED_TO_QUEUE / COMMIT_OUTCOME_UNCERTAIN.

## 9. Email

### 9.1 Email templates (FEAT-33) — *Needs* `TEMPLATE_*`
Name (up to 50), subject (up to 255), body with `{{variable}}` placeholders, description. The `password_reset` template
is present in a new installation.

### 9.2 Send documents by email (FEAT-34) — *Needs* `EMAIL_SEND` and read access to every attached document
1. Recipients (to, cc, bcc; at most 50 in total), a one-line subject (up to 255), the message (HTML, up to 500000
   characters; unsafe content is removed), optional plain text, attached generated documents (at most 10, each at
   most 3 MB), optionally the shipment or customer it concerns.
2. The system accepts it at once (202) and sends it in the background through the company mailbox. If sending fails it
   retries automatically; an email that could not be sent after its attempts is marked FAILED. Attachments of newly
   queued emails are named after their document numbers.
3. There is currently no screen operation to view sent emails or retry one (DOC-GAP-05).
4. Older "send with template" operations (`/email/send/sync`, `/email/send/async`) send one templated email to one
   address.

## 10. HR

### 10.1 Departments and positions (FEAT-35) — *Needs* `DEPARTMENT_*`, `POSITION_*`
Department: name, code, description, manager. Position: name, code, description, grade.

### 10.2 Employees (FEAT-36) — *Needs* `EMPLOYEE_*`
1. Create: first and last name, hire date required; personal, contact and employment details; department and position.
2. **Give the employee a login** (`createLogin`, *Needs* also `USER_CREATE`): a user account is created with the roles
   you choose, but only HR-assignable roles are allowed.
3. Salary, national ID, bank and social-insurance details are visible and editable only with `EMPLOYEE_SENSITIVE_READ`.
4. Status: OFFERED, ACTIVE, ON_LEAVE.

### 10.3 Terminate an employee — `PATCH /employees/{id}/terminate`, *Needs* `EMPLOYEE_TERMINATE`
Give a date (today if omitted) and a reason. The employee becomes TERMINATED (final); a linked login is disabled and
all its sessions end immediately.

## 11. Finance (FEAT-37)

- **Finance settings** (`FINANCE_SETTINGS_*`): base currency (3 letters; cannot change once money records exist),
  fiscal-year start month, default VAT rate, default payment-terms days.
- **Financial documents** (`FINANCIAL_DOCUMENT_READ`): created automatically when a commercial invoice or proforma
  invoice (receivable) or a payslip (payroll) finishes generating; read-only.
- **Summary** (`FINANCE_SUMMARY_READ`): outstanding receivables, upcoming payables, cash in transit and receivables by
  age (0-30, 31-60, 61-90, over 90 days) in the base currency; recalculate on demand (`FINANCE_REPORT_READ`).
- **Payment methods** and **expense categories**: reference lists.
- Expenses and payments cannot be recorded yet (DOC-GAP-06).

## 12. Reports (FEAT-38) — *Needs* `REPORT_READ`
Dashboard summary with recent documents (`GET /reports/dashboard`), document statistics (`/reports/documents`) and
shipment statistics (`/reports/shipments`). Figures may be a few minutes old (cached).

## 13. Troubleshooting

| You see | Meaning | What to do |
|---|---|---|
| 400 with a list of fields | an input is missing, too long or invalid | correct the named fields ([validation rules](../requirements/validation-rules.md)) |
| 400 "Invalid transition" | the status change is not allowed from the current status | see 6.2 or 7.5 |
| 401 | not signed in or session ended | sign in again |
| 403 | your role lacks a permission or read access to the data | ask your administrator; for bulk generation the response lists the permissions |
| 404 | the record does not exist, was deleted, or (signatures) is not yours | check the id |
| 409 | duplicate (email, number, username), record cannot be changed in its state, or the document has no file yet | read the message |
| 400 "does not match the numbering format…" | your number does not fit the type's scheme | use the example in the message |
| 409 "Document number already exists" | the number is already used | choose another, or leave it empty |
| 409 "Cannot change an issued numbering series" or "…has no number left" | the scheme of an issued series cannot change, or the series is exhausted | ask your administrator |
| 413 | upload larger than 10 MB | use a smaller file |
| 422 | the template file is not valid | fix the template and upload again |
| 429 | too many attempts | wait as long as the `Retry-After` header says, otherwise 15 minutes (sign-in) or 1 hour (password-reset request) |
| 503 | a supporting service is unavailable, or the bulk limit is reached | wait and retry; bulk: after 5 seconds |
| Document stays PROCESSING | the background service is busy or the message broker is down; delivery is retried automatically | wait; if it ends FAILED, use requeue (7.4) |
| Email not received | delivery is retried; after the attempts it is FAILED | inform your administrator ([operations guide 7](../operations/admin-operations-guide.md#7-diagnostics-and-recovery)) |
