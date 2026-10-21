# Roles and permissions

Generated on 2026-10-19 from the working tree (branch `main`, HEAD `cc32464` plus uncommitted work) by reading the source and by migrating a disposable Testcontainers PostgreSQL 16 database to V32 (the deployed chain). Regenerate rather than hand-edit; status legend in [the documentation index](../DOCUMENTATION-INDEX.md#status-legend).

Authorization is permission-based: every endpoint names the authorities it needs (see the [API catalogue](../requirements/api-catalogue.md)); a user holds the union of the permissions of their active roles. Roles and grants are data, changed through `/api/v1/roles` and `/api/v1/permissions` (`ROLE_*`, `PERMISSION_*`). The tables below are the **seed** after V1-V32 on an empty database (**verified implemented**); the grants of any running database may differ and are **unknown** to this documentation.

## Seeded roles

| Role | Description | HR-assignable | Permissions |
|---|---|---|---|
| ADMINISTRATOR | Full system access | no | 268 |
| MANAGEMENT | Read-only access to dashboards and reports | yes | 48 |
| DOCUMENTATION | Document management, generation, templates | yes | 38 |
| FINANCE | Financial data: currencies, payment terms, banks | yes | 37 |
| SALES | Sales operations: customers, quotations, sales contracts | yes | 17 |
| LOGISTICS | Shipping and logistics data | yes | 15 |

268 permissions are seeded and 423 grants. ADMINISTRATOR holds every seeded permission (V3 grants it all, later migrations add new ones to it).

## Consistency between code and seed

- Authorities referenced by controllers or `SecurityConfig`: 247; seeded: 268.
- **Referenced but not seeded (2), DOC-GAP-01 (remaining part):** `DOCUMENT_VIEW_DELETED` and `DOCUMENT_PURGE`, checked only by `GET /api/v1/documents/deleted` and `DELETE /api/v1/documents/{id}/purge` (generated documents). No seeded equivalent exists, so both endpoints stay closed to every role on purpose (fail-closed) and are unsupported in v1 (decided 2026-10-20, Spec 011 `decisions.md` 23 DL-12; an optional future change is `specs/011-…/proposals/post-v32-generated-document-purge.sql`).
- **Fixed 2026-10-20 (DOC-GAP-01):** the deleted list and purge of document selections now check the seeded `DOCUMENT_SELECTION_VIEW_DELETED` / `DOCUMENT_SELECTION_PURGE`, and those of system settings the seeded `SYSTEM_SETTING_VIEW_DELETED` / `SYSTEM_SETTING_PURGE` (before, they checked names that are not seeded). All four are held by ADMINISTRATOR only. `PermissionCatalogueConsistencyPostgresTest` compares every authority the code checks with a freshly seeded V32 database.
- **Seeded but referenced by no controller (21):** `EMAIL_READ_ALL`, `EMAIL_READ_OWN`, `EMAIL_RETRY`, `EMPLOYEE_SENSITIVE_READ`, `EXPENSE_CREATE`, `EXPENSE_DELETE`, `EXPENSE_PURGE`, `EXPENSE_READ`, `EXPENSE_UPDATE`, `EXPENSE_VIEW_DELETED`, `FILE_DELETE`, `FILE_READ`, `FILE_UPLOAD`, `FINANCIAL_DOCUMENT_PURGE`, `FINANCIAL_DOCUMENT_VIEW_DELETED`, `PAYMENT_CREATE`, `PAYMENT_DELETE`, `PAYMENT_PURGE`, `PAYMENT_READ`, `PAYMENT_UPDATE`, `PAYMENT_VIEW_DELETED`. `EMPLOYEE_SENSITIVE_READ` is checked inside `EmployeeService` (it gates national id, date of birth and similar fields); the others belong to features that have no endpoint (expenses, payments, file management, email history/retry; see the [feature inventory](../traceability/feature-inventory.md)).

## HR-assignable roles (DOC-GAP-11, fixed 2026-10-20)

HR staff can give an employee's user account only roles flagged `hr_assignable`, only if they hold every permission of the role themselves, and never a role holding a system-level permission. That list (`RoleService.NEVER_ONBOARDABLE_PERMISSIONS`, also used by `EmployeeService`) holds 18 seeded names: `USER_CREATE`, `USER_UPDATE`, `USER_DELETE`, `USER_PURGE`, `ROLE_CREATE`, `ROLE_UPDATE`, `ROLE_DELETE`, `ROLE_PURGE`, `PERMISSION_CREATE`, `PERMISSION_UPDATE`, `PERMISSION_DELETE`, `PERMISSION_PURGE`, `AUDIT_READ`, `SETTINGS_CREATE`, `SETTINGS_UPDATE`, `SETTINGS_DELETE`, `SYSTEM_SETTING_PURGE`, `SYSTEM_METRICS_READ`. Read-only `USER_READ`, `ROLE_READ`, `PERMISSION_READ` and `SETTINGS_READ` stay allowed. The previous list named five permissions that do not exist and missed `USER_UPDATE` (which changes a user's roles), `USER_PURGE`, `ROLE_PURGE` and the `PERMISSION_*` writes. No seeded role changes behaviour.

**Permission names are fixed once assigned (DL-15, 2026-10-20).** A permission held by any active role cannot be renamed, and no permission can be renamed from or to one of the 18 system-level names (`PUT /api/v1/permissions/{id}` answers 400; the description can still change). A rename would give every holder the new authority without the role grant checks. ADMINISTRATOR holds every seeded permission, so the seeded names, which the code checks, cannot be renamed. The held-by-a-role check and the rename are atomic against a concurrent role edit (DL-19, fixed 2026-10-20): the rename locks the permission row first, and every role path that grants permissions share-locks them before reading their names, so one of the two waits for the other.

**A role name is never an authority (DL-20, 2026-10-20).** A user's authorities are exactly the active permission names of their active roles. Earlier, every active role also added `ROLE_<role name>`, so a role named `UPDATE` or `PURGE` gave its members `ROLE_UPDATE` or `ROLE_PURGE` without any grant check, and the grant guard let them grant a permission of that name; no endpoint was meant to be opened by a role name. Role names are still returned at login (`roles`) for display. Compatibility: the login and refresh responses keep their `roles` and `permissions` fields unchanged and the access token carries no authorities, so the only visible effect is on members of a role named `READ`, `CREATE`, `UPDATE`, `DELETE`, `PURGE`, `VIEW_DELETED` or `X` where a permission `ROLE_X` exists; no seeded role is named so. Operator check B7 (`specs/011-shipment-document-auto-generation/operator-handoff-db-status.md`) lists such roles and the users affected (members who can sign in) on a live database.

**MANAGEMENT is not HR-assignable (DOC-GAP-12, decided 2026-10-20).** The seeded role is flagged `hr_assignable` but holds `AUDIT_READ`, so HR onboarding refuses it; administrators assign it through user management. Until a later migration corrects the flag (`specs/011-…/proposals/post-v32-seed-corrections.sql`), every change to the MANAGEMENT role is refused with 400 unless the administrator sends `hrAssignable=false` in a `PUT` (or removes `AUDIT_READ`).

## Permission matrix (seeded grants; ADMINISTRATOR column omitted: it holds all)

| Permission | MANAGEMENT | DOCUMENTATION | FINANCE | SALES | LOGISTICS | Description |
|---|---|---|---|---|---|---|
| `AUDIT_READ` | ✓ |  |  |  |  | Can view audit logs |
| `BANK_CREATE` |  |  | ✓ |  |  | Can create banks |
| `BANK_DELETE` |  |  | ✓ |  |  | Can delete banks |
| `BANK_PURGE` |  |  |  |  |  | Can permanently purge banks |
| `BANK_READ` | ✓ |  | ✓ |  |  | Can view banks |
| `BANK_UPDATE` |  |  | ✓ |  |  | Can update banks |
| `BANK_VIEW_DELETED` |  |  |  |  |  | Can view deleted banks |
| `CERTIFICATE_TYPE_CREATE` |  |  |  |  |  | Can create certificate types |
| `CERTIFICATE_TYPE_DELETE` |  |  |  |  |  | Can delete certificate types |
| `CERTIFICATE_TYPE_PURGE` |  |  |  |  |  | Can permanently purge certificate types |
| `CERTIFICATE_TYPE_READ` | ✓ |  |  |  |  | Can view certificate types |
| `CERTIFICATE_TYPE_UPDATE` |  |  |  |  |  | Can update certificate types |
| `CERTIFICATE_TYPE_VIEW_DELETED` |  |  |  |  |  | Can view deleted certificate types |
| `COMPANY_CREATE` |  |  |  |  |  | Can create company info |
| `COMPANY_DELETE` |  |  |  |  |  | Can delete company info |
| `COMPANY_PURGE` |  |  |  |  |  | Can permanently purge companies |
| `COMPANY_READ` | ✓ |  |  |  |  | Can view company info |
| `COMPANY_UPDATE` |  |  |  |  |  | Can update company info |
| `COMPANY_VIEW_DELETED` |  |  |  |  |  | Can view deleted companies |
| `CONSIGNEE_CREATE` |  |  |  |  |  | Can create consignees |
| `CONSIGNEE_DELETE` |  |  |  |  |  | Can delete consignees |
| `CONSIGNEE_PURGE` |  |  |  |  |  | Can permanently purge consignees |
| `CONSIGNEE_READ` | ✓ |  |  |  |  | Can view consignees |
| `CONSIGNEE_UPDATE` |  |  |  |  |  | Can update consignees |
| `CONSIGNEE_VIEW_DELETED` |  |  |  |  |  | Can view deleted consignees |
| `CONTAINER_TYPE_CREATE` |  |  |  |  |  | Can create container types |
| `CONTAINER_TYPE_DELETE` |  |  |  |  |  | Can delete container types |
| `CONTAINER_TYPE_PURGE` |  |  |  |  |  | Can permanently purge container types |
| `CONTAINER_TYPE_READ` | ✓ |  |  |  |  | Can view container types |
| `CONTAINER_TYPE_UPDATE` |  |  |  |  |  | Can update container types |
| `CONTAINER_TYPE_VIEW_DELETED` |  |  |  |  |  | Can view deleted container types |
| `COUNTRY_CREATE` |  |  |  |  |  | Can create countries |
| `COUNTRY_DELETE` |  |  |  |  |  | Can delete countries |
| `COUNTRY_PURGE` |  |  |  |  |  | Can permanently purge countries |
| `COUNTRY_READ` | ✓ |  |  |  |  | Can view countries |
| `COUNTRY_UPDATE` |  |  |  |  |  | Can update countries |
| `COUNTRY_VIEW_DELETED` |  |  |  |  |  | Can view deleted countries |
| `CURRENCY_CREATE` |  |  |  |  |  | Can create currencies |
| `CURRENCY_DELETE` |  |  |  |  |  | Can delete currencies |
| `CURRENCY_PURGE` |  |  |  |  |  | Can permanently purge currencies |
| `CURRENCY_READ` | ✓ |  |  |  |  | Can view currencies |
| `CURRENCY_UPDATE` |  |  |  |  |  | Can update currencies |
| `CURRENCY_VIEW_DELETED` |  |  |  |  |  | Can view deleted currencies |
| `CUSTOMER_CREATE` |  |  |  | ✓ |  | Can create customers |
| `CUSTOMER_DELETE` |  |  |  |  |  | Can delete customers |
| `CUSTOMER_PURGE` |  |  |  |  |  | Can permanently purge customers |
| `CUSTOMER_READ` | ✓ |  | ✓ | ✓ | ✓ | Can view customers |
| `CUSTOMER_UPDATE` |  |  |  | ✓ |  | Can update customers |
| `CUSTOMER_VIEW_DELETED` |  |  |  |  |  | Can view deleted customers |
| `CUSTOMS_BROKER_CREATE` |  |  |  |  |  | Can create customs brokers |
| `CUSTOMS_BROKER_DELETE` |  |  |  |  |  | Can delete customs brokers |
| `CUSTOMS_BROKER_PURGE` |  |  |  |  |  | Can permanently purge customs brokers |
| `CUSTOMS_BROKER_READ` | ✓ |  |  |  |  | Can view customs brokers |
| `CUSTOMS_BROKER_UPDATE` |  |  |  |  |  | Can update customs brokers |
| `CUSTOMS_BROKER_VIEW_DELETED` |  |  |  |  |  | Can view deleted customs brokers |
| `DEPARTMENT_CREATE` |  | ✓ |  |  |  | Can create departments |
| `DEPARTMENT_DELETE` |  | ✓ |  |  |  | Can delete departments |
| `DEPARTMENT_PURGE` |  |  |  |  |  | Can permanently purge departments |
| `DEPARTMENT_READ` | ✓ | ✓ | ✓ | ✓ | ✓ | Can view departments |
| `DEPARTMENT_UPDATE` |  | ✓ |  |  |  | Can update departments |
| `DEPARTMENT_VIEW_DELETED` |  |  |  |  |  | Can view deleted departments |
| `DOCUMENT_CREATE` |  | ✓ |  | ✓ |  | Can create documents |
| `DOCUMENT_DELETE` |  | ✓ |  |  |  | Can delete documents |
| `DOCUMENT_DOWNLOAD` |  | ✓ | ✓ | ✓ | ✓ | Can download documents |
| `DOCUMENT_GENERATE` |  | ✓ |  | ✓ |  | Can generate documents |
| `DOCUMENT_READ` | ✓ | ✓ | ✓ | ✓ | ✓ | Can view documents |
| `DOCUMENT_SELECTION_PURGE` |  |  |  |  |  | Can permanently purge document selections |
| `DOCUMENT_SELECTION_VIEW_DELETED` |  |  |  |  |  | Can view deleted document selections |
| `DOCUMENT_TYPE_CREATE` |  |  |  |  |  | Can create document types |
| `DOCUMENT_TYPE_DELETE` |  |  |  |  |  | Can delete document types |
| `DOCUMENT_TYPE_PURGE` |  |  |  |  |  | Can permanently purge document types |
| `DOCUMENT_TYPE_READ` | ✓ |  |  |  |  | Can view document types |
| `DOCUMENT_TYPE_UPDATE` |  |  |  |  |  | Can update document types |
| `DOCUMENT_TYPE_VIEW_DELETED` |  |  |  |  |  | Can view deleted document types |
| `DOCUMENT_UPDATE` |  | ✓ |  |  |  | Can update documents |
| `EMAIL_READ_ALL` |  |  |  |  |  | Can view the history of all sent emails |
| `EMAIL_READ_OWN` |  |  |  |  |  | Can view the history of emails they sent |
| `EMAIL_RETRY` |  |  |  |  |  | Can retry a failed email |
| `EMAIL_SEND` |  | ✓ |  |  |  | Can send emails |
| `EMPLOYEE_CREATE` |  | ✓ |  |  |  | Can create employees |
| `EMPLOYEE_DELETE` |  | ✓ |  |  |  | Can soft-delete employees |
| `EMPLOYEE_PURGE` |  |  |  |  |  | Can permanently purge employees |
| `EMPLOYEE_READ` | ✓ | ✓ | ✓ | ✓ | ✓ | Can view employees |
| `EMPLOYEE_SENSITIVE_READ` |  |  |  |  |  | Can view and edit employee salary, national ID, bank and social insurance details |
| `EMPLOYEE_TERMINATE` |  | ✓ |  |  |  | Can terminate an employee |
| `EMPLOYEE_UPDATE` |  | ✓ |  |  |  | Can update employees |
| `EMPLOYEE_VIEW_DELETED` |  |  |  |  |  | Can view deleted employees |
| `EXPENSE_CATEGORY_CREATE` |  |  | ✓ |  |  | Can create expense categories |
| `EXPENSE_CATEGORY_DELETE` |  |  | ✓ |  |  | Can delete expense categories |
| `EXPENSE_CATEGORY_PURGE` |  |  |  |  |  | Can permanently purge expense categories |
| `EXPENSE_CATEGORY_READ` | ✓ | ✓ | ✓ |  | ✓ | Can view expense categories |
| `EXPENSE_CATEGORY_UPDATE` |  |  | ✓ |  |  | Can update expense categories |
| `EXPENSE_CATEGORY_VIEW_DELETED` |  |  |  |  |  | Can view deleted expense categories |
| `EXPENSE_CREATE` |  |  | ✓ |  |  | Can record expenses |
| `EXPENSE_DELETE` |  |  | ✓ |  |  | Can delete expenses |
| `EXPENSE_PURGE` |  |  |  |  |  | Can permanently purge expenses |
| `EXPENSE_READ` | ✓ | ✓ | ✓ |  | ✓ | Can view expenses |
| `EXPENSE_UPDATE` |  |  | ✓ |  |  | Can update expenses |
| `EXPENSE_VIEW_DELETED` |  |  |  |  |  | Can view deleted expenses |
| `FILE_DELETE` |  |  |  |  |  | Can delete files |
| `FILE_READ` | ✓ |  |  |  |  | Can read files |
| `FILE_UPLOAD` |  |  |  |  |  | Can upload files |
| `FINANCE_REPORT_READ` | ✓ |  | ✓ |  |  | Can view finance reports (aging, etc.) |
| `FINANCE_SETTINGS_READ` | ✓ |  | ✓ |  |  | Can view finance settings |
| `FINANCE_SETTINGS_UPDATE` |  |  | ✓ |  |  | Can update finance settings |
| `FINANCE_SUMMARY_READ` | ✓ | ✓ | ✓ | ✓ |  | Can view the finance dashboard |
| `FINANCIAL_DOCUMENT_PURGE` |  |  | ✓ |  |  | Can permanently purge financial documents |
| `FINANCIAL_DOCUMENT_READ` | ✓ |  | ✓ |  |  | Can view financial documents |
| `FINANCIAL_DOCUMENT_VIEW_DELETED` |  |  | ✓ |  |  | Can view deleted financial documents |
| `FREIGHT_FORWARDER_CREATE` |  |  |  |  |  | Can create freight forwarders |
| `FREIGHT_FORWARDER_DELETE` |  |  |  |  |  | Can delete freight forwarders |
| `FREIGHT_FORWARDER_PURGE` |  |  |  |  |  | Can permanently purge freight forwarders |
| `FREIGHT_FORWARDER_READ` | ✓ |  |  |  |  | Can view freight forwarders |
| `FREIGHT_FORWARDER_UPDATE` |  |  |  |  |  | Can update freight forwarders |
| `FREIGHT_FORWARDER_VIEW_DELETED` |  |  |  |  |  | Can view deleted freight forwarders |
| `INCOTERM_CREATE` |  |  |  |  |  | Can create incoterms |
| `INCOTERM_DELETE` |  |  |  |  |  | Can delete incoterms |
| `INCOTERM_PURGE` |  |  |  |  |  | Can permanently purge incoterms |
| `INCOTERM_READ` | ✓ |  |  |  |  | Can view incoterms |
| `INCOTERM_UPDATE` |  |  |  |  |  | Can update incoterms |
| `INCOTERM_VIEW_DELETED` |  |  |  |  |  | Can view deleted incoterms |
| `INSPECTION_COMPANY_CREATE` |  |  |  |  |  | Can create inspection companies |
| `INSPECTION_COMPANY_DELETE` |  |  |  |  |  | Can delete inspection companies |
| `INSPECTION_COMPANY_PURGE` |  |  |  |  |  | Can permanently purge inspection companies |
| `INSPECTION_COMPANY_READ` | ✓ |  |  |  |  | Can view inspection companies |
| `INSPECTION_COMPANY_UPDATE` |  |  |  |  |  | Can update inspection companies |
| `INSPECTION_COMPANY_VIEW_DELETED` |  |  |  |  |  | Can view deleted inspection companies |
| `NOTIFY_PARTY_CREATE` |  |  |  |  |  | Can create notify parties |
| `NOTIFY_PARTY_DELETE` |  |  |  |  |  | Can delete notify parties |
| `NOTIFY_PARTY_PURGE` |  |  |  |  |  | Can permanently purge notify parties |
| `NOTIFY_PARTY_READ` | ✓ |  |  |  |  | Can view notify parties |
| `NOTIFY_PARTY_UPDATE` |  |  |  |  |  | Can update notify parties |
| `NOTIFY_PARTY_VIEW_DELETED` |  |  |  |  |  | Can view deleted notify parties |
| `ORDER_CREATE` |  |  |  | ✓ |  | Can create orders |
| `ORDER_DELETE` |  |  |  |  |  | Can delete orders |
| `ORDER_PURGE` |  |  |  |  |  | Can permanently purge orders |
| `ORDER_READ` | ✓ | ✓ | ✓ | ✓ | ✓ | Can view orders |
| `ORDER_UPDATE` |  |  |  | ✓ |  | Can update orders |
| `ORDER_VIEW_DELETED` |  |  |  |  |  | Can view deleted orders |
| `PACKING_TYPE_CREATE` |  |  |  |  |  | Can create packing types |
| `PACKING_TYPE_DELETE` |  |  |  |  |  | Can delete packing types |
| `PACKING_TYPE_PURGE` |  |  |  |  |  | Can permanently purge packing types |
| `PACKING_TYPE_READ` | ✓ |  |  |  |  | Can view packing types |
| `PACKING_TYPE_UPDATE` |  |  |  |  |  | Can update packing types |
| `PACKING_TYPE_VIEW_DELETED` |  |  |  |  |  | Can view deleted packing types |
| `PAYMENT_CREATE` |  |  | ✓ |  |  | Can record payments |
| `PAYMENT_DELETE` |  |  | ✓ |  |  | Can delete payments |
| `PAYMENT_METHOD_CREATE` |  |  | ✓ |  |  | Can create payment methods |
| `PAYMENT_METHOD_DELETE` |  |  | ✓ |  |  | Can delete payment methods |
| `PAYMENT_METHOD_PURGE` |  |  |  |  |  | Can permanently purge payment methods |
| `PAYMENT_METHOD_READ` | ✓ | ✓ | ✓ |  |  | Can view payment methods |
| `PAYMENT_METHOD_UPDATE` |  |  | ✓ |  |  | Can update payment methods |
| `PAYMENT_METHOD_VIEW_DELETED` |  |  |  |  |  | Can view deleted payment methods |
| `PAYMENT_PURGE` |  |  |  |  |  | Can permanently purge payments |
| `PAYMENT_READ` | ✓ | ✓ | ✓ | ✓ |  | Can view payments |
| `PAYMENT_TERM_CREATE` |  |  |  |  |  | Can create payment terms |
| `PAYMENT_TERM_DELETE` |  |  |  |  |  | Can delete payment terms |
| `PAYMENT_TERM_PURGE` |  |  |  |  |  | Can permanently purge payment terms |
| `PAYMENT_TERM_READ` | ✓ |  |  |  |  | Can view payment terms |
| `PAYMENT_TERM_UPDATE` |  |  |  |  |  | Can update payment terms |
| `PAYMENT_TERM_VIEW_DELETED` |  |  |  |  |  | Can view deleted payment terms |
| `PAYMENT_UPDATE` |  |  | ✓ |  |  | Can update payments |
| `PAYMENT_VIEW_DELETED` |  |  |  |  |  | Can view deleted payments |
| `PERMISSION_CREATE` |  |  |  |  |  | Can create permissions |
| `PERMISSION_DELETE` |  |  |  |  |  | Can delete permissions |
| `PERMISSION_PURGE` |  |  |  |  |  | Can permanently purge permissions |
| `PERMISSION_READ` | ✓ |  |  |  |  | Can view permissions |
| `PERMISSION_UPDATE` |  |  |  |  |  | Can update permissions |
| `PERMISSION_VIEW_DELETED` |  |  |  |  |  | Can view deleted permissions |
| `PORT_CREATE` |  |  |  |  |  | Can create ports |
| `PORT_DELETE` |  |  |  |  |  | Can delete ports |
| `PORT_PURGE` |  |  |  |  |  | Can permanently purge ports |
| `PORT_READ` | ✓ |  |  |  |  | Can view ports |
| `PORT_UPDATE` |  |  |  |  |  | Can update ports |
| `PORT_VIEW_DELETED` |  |  |  |  |  | Can view deleted ports |
| `POSITION_CREATE` |  | ✓ |  |  |  | Can create positions |
| `POSITION_DELETE` |  | ✓ |  |  |  | Can delete positions |
| `POSITION_PURGE` |  |  |  |  |  | Can permanently purge positions |
| `POSITION_READ` | ✓ | ✓ | ✓ | ✓ | ✓ | Can view positions |
| `POSITION_UPDATE` |  | ✓ |  |  |  | Can update positions |
| `POSITION_VIEW_DELETED` |  |  |  |  |  | Can view deleted positions |
| `PRODUCT_CREATE` |  |  |  |  |  | Can create products |
| `PRODUCT_DELETE` |  |  |  |  |  | Can delete products |
| `PRODUCT_PURGE` |  |  |  |  |  | Can permanently purge products |
| `PRODUCT_READ` | ✓ |  | ✓ | ✓ | ✓ | Can view products |
| `PRODUCT_SPECIFICATION_CREATE` |  |  |  |  |  | Can create product specifications |
| `PRODUCT_SPECIFICATION_DELETE` |  |  |  |  |  | Can delete product specifications |
| `PRODUCT_SPECIFICATION_PURGE` |  |  |  |  |  | Can permanently purge product specifications |
| `PRODUCT_SPECIFICATION_READ` | ✓ |  |  |  |  | Can view product specifications |
| `PRODUCT_SPECIFICATION_UPDATE` |  |  |  |  |  | Can update product specifications |
| `PRODUCT_SPECIFICATION_VIEW_DELETED` |  |  |  |  |  | Can view deleted product specifications |
| `PRODUCT_UPDATE` |  |  |  |  |  | Can update products |
| `PRODUCT_VIEW_DELETED` |  |  |  |  |  | Can view deleted products |
| `REPORT_READ` | ✓ |  | ✓ |  | ✓ | Can view reports |
| `ROLE_CREATE` |  |  |  |  |  | Can create roles |
| `ROLE_DELETE` |  |  |  |  |  | Can delete roles |
| `ROLE_PURGE` |  |  |  |  |  | Can permanently purge roles |
| `ROLE_READ` | ✓ |  |  |  |  | Can view roles |
| `ROLE_UPDATE` |  |  |  |  |  | Can update roles |
| `ROLE_VIEW_DELETED` |  |  |  |  |  | Can view deleted roles |
| `SETTINGS_CREATE` |  |  |  |  |  | Can create system settings |
| `SETTINGS_DELETE` |  |  |  |  |  | Can delete system settings |
| `SETTINGS_READ` | ✓ |  |  |  |  | Can view system settings |
| `SETTINGS_UPDATE` |  |  |  |  |  | Can update system settings |
| `SHIPMENT_CREATE` |  |  |  |  | ✓ | Can create shipments |
| `SHIPMENT_DELETE` |  |  |  |  |  | Can delete shipments |
| `SHIPMENT_PURGE` |  |  |  |  |  | Can permanently purge shipments |
| `SHIPMENT_READ` | ✓ | ✓ |  |  | ✓ | Can view shipments |
| `SHIPMENT_UPDATE` |  |  |  |  | ✓ | Can update shipments |
| `SHIPMENT_VIEW_DELETED` |  |  |  |  |  | Can view deleted shipments |
| `SHIPPING_LINE_CREATE` |  |  |  |  |  | Can create shipping lines |
| `SHIPPING_LINE_DELETE` |  |  |  |  |  | Can delete shipping lines |
| `SHIPPING_LINE_PURGE` |  |  |  |  |  | Can permanently purge shipping lines |
| `SHIPPING_LINE_READ` | ✓ |  |  |  |  | Can view shipping lines |
| `SHIPPING_LINE_UPDATE` |  |  |  |  |  | Can update shipping lines |
| `SHIPPING_LINE_VIEW_DELETED` |  |  |  |  |  | Can view deleted shipping lines |
| `SHIPPING_MARK_CREATE` |  |  |  |  |  | Can create shipping marks |
| `SHIPPING_MARK_DELETE` |  |  |  |  |  | Can delete shipping marks |
| `SHIPPING_MARK_PURGE` |  |  |  |  |  | Can permanently purge shipping marks |
| `SHIPPING_MARK_READ` | ✓ |  |  |  |  | Can view shipping marks |
| `SHIPPING_MARK_UPDATE` |  |  |  |  |  | Can update shipping marks |
| `SHIPPING_MARK_VIEW_DELETED` |  |  |  |  |  | Can view deleted shipping marks |
| `SHIPPING_TERM_CREATE` |  |  |  |  |  | Can create shipping terms |
| `SHIPPING_TERM_DELETE` |  |  |  |  |  | Can delete shipping terms |
| `SHIPPING_TERM_PURGE` |  |  |  |  |  | Can permanently purge shipping terms |
| `SHIPPING_TERM_READ` | ✓ |  |  |  |  | Can view shipping terms |
| `SHIPPING_TERM_UPDATE` |  |  |  |  |  | Can update shipping terms |
| `SHIPPING_TERM_VIEW_DELETED` |  |  |  |  |  | Can view deleted shipping terms |
| `SIGNATURE_CREATE` |  | ✓ |  |  |  | Can create signatures |
| `SIGNATURE_DELETE` |  | ✓ |  |  |  | Can delete signatures |
| `SIGNATURE_PURGE` |  | ✓ |  |  |  | Can permanently purge signatures |
| `SIGNATURE_READ` | ✓ | ✓ | ✓ | ✓ | ✓ | Can view signatures |
| `SIGNATURE_UPDATE` |  | ✓ |  |  |  | Can update signatures |
| `SIGNATURE_VIEW_DELETED` |  | ✓ |  |  |  | Can view deleted signatures |
| `STANDARD_CLAUSE_CREATE` |  |  |  |  |  | Can create standard clauses |
| `STANDARD_CLAUSE_DELETE` |  |  |  |  |  | Can delete standard clauses |
| `STANDARD_CLAUSE_PURGE` |  |  |  |  |  | Can permanently purge standard clauses |
| `STANDARD_CLAUSE_READ` | ✓ |  |  |  |  | Can view standard clauses |
| `STANDARD_CLAUSE_UPDATE` |  |  |  |  |  | Can update standard clauses |
| `STANDARD_CLAUSE_VIEW_DELETED` |  |  |  |  |  | Can view deleted standard clauses |
| `SUPPLIER_CREATE` |  |  |  |  |  | Can create suppliers |
| `SUPPLIER_DELETE` |  |  |  |  |  | Can delete suppliers |
| `SUPPLIER_PURGE` |  |  |  |  |  | Can permanently purge suppliers |
| `SUPPLIER_READ` | ✓ |  |  |  |  | Can view suppliers |
| `SUPPLIER_UPDATE` |  |  |  |  |  | Can update suppliers |
| `SUPPLIER_VIEW_DELETED` |  |  |  |  |  | Can view deleted suppliers |
| `SYSTEM_METRICS_READ` |  |  |  |  |  | Can read operational metrics and build info (actuator) |
| `SYSTEM_SETTING_PURGE` |  |  |  |  |  | Can permanently purge system settings |
| `SYSTEM_SETTING_VIEW_DELETED` |  |  |  |  |  | Can view deleted system settings |
| `TEMPLATE_CREATE` |  | ✓ |  |  |  | Can create templates |
| `TEMPLATE_DELETE` |  | ✓ |  |  |  | Can delete templates |
| `TEMPLATE_PUBLISH` |  | ✓ |  |  |  | Can publish template versions |
| `TEMPLATE_PURGE` |  |  |  |  |  | Can permanently purge templates |
| `TEMPLATE_READ` | ✓ | ✓ |  |  |  | Can view templates |
| `TEMPLATE_UPDATE` |  | ✓ |  |  |  | Can update templates |
| `TEMPLATE_VIEW_DELETED` |  |  |  |  |  | Can view deleted templates |
| `UNIT_OF_MEASURE_CREATE` |  |  |  |  |  | Can create units of measure |
| `UNIT_OF_MEASURE_DELETE` |  |  |  |  |  | Can delete units of measure |
| `UNIT_OF_MEASURE_PURGE` |  |  |  |  |  | Can permanently purge units of measure |
| `UNIT_OF_MEASURE_READ` | ✓ |  |  |  |  | Can view units of measure |
| `UNIT_OF_MEASURE_UPDATE` |  |  |  |  |  | Can update units of measure |
| `UNIT_OF_MEASURE_VIEW_DELETED` |  |  |  |  |  | Can view deleted units of measure |
| `USER_CREATE` |  |  |  |  |  | Can create users |
| `USER_DELETE` |  |  |  |  |  | Can delete users |
| `USER_PURGE` |  |  |  |  |  | Can permanently purge users |
| `USER_READ` | ✓ |  |  |  |  | Can view users |
| `USER_UPDATE` |  |  |  |  |  | Can update users |
| `USER_VIEW_DELETED` |  |  |  |  |  | Can view deleted users |
