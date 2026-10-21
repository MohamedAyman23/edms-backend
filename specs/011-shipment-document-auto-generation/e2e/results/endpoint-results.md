Routes: 395 controller endpoints + 4 actuator/OpenAPI routes + 6 framework probes (MVC-*) = 405.
Executed requests (newman): 2436; failed requests: 0.
Endpoints PASS: 405; FAIL: 0; NOT EXECUTED: 0.
Failures not explained by a recorded finding: 0.

| ID | Method | Path | Authorization | Requests | Cases executed | Statuses seen | Result | Failures (finding) |
|---|---|---|---|---|---|---|---|---|
| ACT-1 | GET | `/actuator/health` | `public` | 1 | public-200 | 200 | PASS |  |
| ACT-2 | GET | `/actuator/info` | `URL rule SYSTEM_METRICS_READ` | 3 | anon-401, authorized-200, none-403 | 200, 401, 403 | PASS |  |
| ACT-3 | GET | `/actuator/prometheus` | `URL rule SYSTEM_METRICS_READ` | 3 | anon-401, authorized-200, none-403 | 200, 401, 403 | PASS |  |
| DOC-1 | GET | `/v3/api-docs` | `public (disabled in prod)` | 1 | prod-disabled-404 | 404 | PASS |  |
| EP-001 | GET | `/api/v1/audit-logs` | `hasAuthority('AUDIT_READ')` | 4 | anon-401, list-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-002 | GET | `/api/v1/audit-logs/entity/{entityType}/{entityId}` | `hasAuthority('AUDIT_READ')` | 4 | anon-401, none-403, read-allowed, side-effect-200 | 200×2, 401, 403 | PASS |  |
| EP-003 | GET | `/api/v1/audit-logs/{id}` | `hasAuthority('AUDIT_READ')` | 5 | anon-401, get-200, none-403, notfound-404, read-allowed | 200, 401, 403, 404×2 | PASS |  |
| EP-004 | POST | `/api/v1/auth/forgot-password` | `public` | 2 | accepted-202, validation-400 | 202, 400 | PASS |  |
| EP-005 | POST | `/api/v1/auth/login` | `public` | 10 | badcreds-401×2, disabled-401, login-200×6, validation-400 | 200×6, 400, 401×3 | PASS |  |
| EP-006 | POST | `/api/v1/auth/logout` | `public` | 2 | logout-200, noop-200 | 200×2 | PASS |  |
| EP-007 | POST | `/api/v1/auth/logout-all` | `public` | 2 | anon-401, logout-all-200 | 200, 401 | PASS |  |
| EP-008 | POST | `/api/v1/auth/refresh` | `public` | 5 | invalid-401, reuse-401, revoked-401, rotate-200, validation-400 | 200, 400, 401×3 | PASS |  |
| EP-009 | POST | `/api/v1/auth/register` | `public` | 4 | bootstrap-201, closed-403, validation-400×2 | 201, 400×2, 403 | PASS |  |
| EP-010 | POST | `/api/v1/auth/reset-password` | `public` | 2 | invalid-400, validation-400 | 400×2 | PASS |  |
| EP-011 | GET | `/api/v1/banks` | `hasAuthority('BANK_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-012 | POST | `/api/v1/banks` | `hasAuthority('BANK_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-013 | GET | `/api/v1/banks/deleted` | `hasAuthority('BANK_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-014 | DELETE | `/api/v1/banks/{id}` | `hasAuthority('BANK_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-015 | GET | `/api/v1/banks/{id}` | `hasAuthority('BANK_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-016 | PUT | `/api/v1/banks/{id}` | `hasAuthority('BANK_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-017 | PATCH | `/api/v1/banks/{id}/primary` | `hasAuthority('BANK_UPDATE')` | 5 | anon-401, none-403, notfound-404, read-403, update-200 | 200, 401, 403×2, 404 | PASS |  |
| EP-018 | DELETE | `/api/v1/banks/{id}/purge` | `hasAuthority('BANK_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-019 | GET | `/api/v1/certificate-types` | `hasAuthority('CERTIFICATE_TYPE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-020 | POST | `/api/v1/certificate-types` | `hasAuthority('CERTIFICATE_TYPE_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-021 | GET | `/api/v1/certificate-types/deleted` | `hasAuthority('CERTIFICATE_TYPE_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-022 | DELETE | `/api/v1/certificate-types/{id}` | `hasAuthority('CERTIFICATE_TYPE_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-023 | GET | `/api/v1/certificate-types/{id}` | `hasAuthority('CERTIFICATE_TYPE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-024 | PUT | `/api/v1/certificate-types/{id}` | `hasAuthority('CERTIFICATE_TYPE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-025 | DELETE | `/api/v1/certificate-types/{id}/purge` | `hasAuthority('CERTIFICATE_TYPE_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-026 | GET | `/api/v1/companies` | `hasAuthority('COMPANY_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-027 | POST | `/api/v1/companies` | `hasAuthority('COMPANY_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-028 | GET | `/api/v1/companies/active` | `hasAuthority('COMPANY_READ')` | 4 | anon-401, get-200, none-403, read-allowed | 200, 401, 403, 404 | PASS |  |
| EP-029 | GET | `/api/v1/companies/deleted` | `hasAuthority('COMPANY_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-030 | DELETE | `/api/v1/companies/{id}` | `hasAuthority('COMPANY_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-031 | GET | `/api/v1/companies/{id}` | `hasAuthority('COMPANY_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-032 | PUT | `/api/v1/companies/{id}` | `hasAuthority('COMPANY_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-033 | DELETE | `/api/v1/companies/{id}/purge` | `hasAuthority('COMPANY_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-034 | GET | `/api/v1/consignees` | `hasAuthority('CONSIGNEE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-035 | POST | `/api/v1/consignees` | `hasAuthority('CONSIGNEE_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-036 | GET | `/api/v1/consignees/deleted` | `hasAuthority('CONSIGNEE_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-037 | DELETE | `/api/v1/consignees/{id}` | `hasAuthority('CONSIGNEE_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-038 | GET | `/api/v1/consignees/{id}` | `hasAuthority('CONSIGNEE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-039 | PUT | `/api/v1/consignees/{id}` | `hasAuthority('CONSIGNEE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-040 | DELETE | `/api/v1/consignees/{id}/purge` | `hasAuthority('CONSIGNEE_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-041 | GET | `/api/v1/container-types` | `hasAuthority('CONTAINER_TYPE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-042 | POST | `/api/v1/container-types` | `hasAuthority('CONTAINER_TYPE_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-043 | GET | `/api/v1/container-types/deleted` | `hasAuthority('CONTAINER_TYPE_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-044 | DELETE | `/api/v1/container-types/{id}` | `hasAuthority('CONTAINER_TYPE_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-045 | GET | `/api/v1/container-types/{id}` | `hasAuthority('CONTAINER_TYPE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-046 | PUT | `/api/v1/container-types/{id}` | `hasAuthority('CONTAINER_TYPE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-047 | DELETE | `/api/v1/container-types/{id}/purge` | `hasAuthority('CONTAINER_TYPE_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-048 | GET | `/api/v1/containers` | `hasAuthority('SHIPMENT_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-049 | POST | `/api/v1/containers` | `hasAuthority('SHIPMENT_CREATE')` | 7 | anon-401, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3 | PASS |  |
| EP-050 | GET | `/api/v1/containers/deleted` | `hasAuthority('SHIPMENT_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-051 | DELETE | `/api/v1/containers/{id}` | `hasAuthority('SHIPMENT_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-052 | GET | `/api/v1/containers/{id}` | `hasAuthority('SHIPMENT_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-053 | PUT | `/api/v1/containers/{id}` | `hasAuthority('SHIPMENT_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-054 | DELETE | `/api/v1/containers/{id}/purge` | `hasAuthority('SHIPMENT_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-055 | GET | `/api/v1/countries` | `hasAuthority('COUNTRY_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-056 | POST | `/api/v1/countries` | `hasAuthority('COUNTRY_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-057 | GET | `/api/v1/countries/deleted` | `hasAuthority('COUNTRY_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-058 | DELETE | `/api/v1/countries/{id}` | `hasAuthority('COUNTRY_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-059 | GET | `/api/v1/countries/{id}` | `hasAuthority('COUNTRY_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-060 | PUT | `/api/v1/countries/{id}` | `hasAuthority('COUNTRY_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-061 | DELETE | `/api/v1/countries/{id}/purge` | `hasAuthority('COUNTRY_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-062 | GET | `/api/v1/currencies` | `hasAuthority('CURRENCY_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-063 | POST | `/api/v1/currencies` | `hasAuthority('CURRENCY_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-064 | GET | `/api/v1/currencies/deleted` | `hasAuthority('CURRENCY_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-065 | DELETE | `/api/v1/currencies/{id}` | `hasAuthority('CURRENCY_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-066 | GET | `/api/v1/currencies/{id}` | `hasAuthority('CURRENCY_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-067 | PUT | `/api/v1/currencies/{id}` | `hasAuthority('CURRENCY_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-068 | DELETE | `/api/v1/currencies/{id}/purge` | `hasAuthority('CURRENCY_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-069 | GET | `/api/v1/customers` | `hasAuthority('CUSTOMER_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-070 | POST | `/api/v1/customers` | `hasAuthority('CUSTOMER_CREATE')` | 9 | anon-401, conflict-409, create-201×2, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201×2, 400×2, 401, 403×3, 409 | PASS |  |
| EP-071 | GET | `/api/v1/customers/deleted` | `hasAuthority('CUSTOMER_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-072 | GET | `/api/v1/customers/with-totals` | `hasAuthority('CUSTOMER_READ')` | 4 | anon-401, list-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-073 | DELETE | `/api/v1/customers/{id}` | `hasAuthority('CUSTOMER_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-074 | GET | `/api/v1/customers/{id}` | `hasAuthority('CUSTOMER_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-075 | PUT | `/api/v1/customers/{id}` | `hasAuthority('CUSTOMER_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-076 | GET | `/api/v1/customers/{id}/orders` | `hasAuthority('CUSTOMER_READ')` | 5 | anon-401, list-200, none-403, notfound-404, read-allowed | 200, 401, 403, 404×2 | PASS |  |
| EP-077 | DELETE | `/api/v1/customers/{id}/purge` | `hasAuthority('CUSTOMER_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-078 | GET | `/api/v1/customs-brokers` | `hasAuthority('CUSTOMS_BROKER_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-079 | POST | `/api/v1/customs-brokers` | `hasAuthority('CUSTOMS_BROKER_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-080 | GET | `/api/v1/customs-brokers/deleted` | `hasAuthority('CUSTOMS_BROKER_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-081 | DELETE | `/api/v1/customs-brokers/{id}` | `hasAuthority('CUSTOMS_BROKER_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-082 | GET | `/api/v1/customs-brokers/{id}` | `hasAuthority('CUSTOMS_BROKER_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-083 | PUT | `/api/v1/customs-brokers/{id}` | `hasAuthority('CUSTOMS_BROKER_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-084 | DELETE | `/api/v1/customs-brokers/{id}/purge` | `hasAuthority('CUSTOMS_BROKER_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-085 | GET | `/api/v1/departments` | `hasAuthority('DEPARTMENT_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-086 | POST | `/api/v1/departments` | `hasAuthority('DEPARTMENT_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-087 | GET | `/api/v1/departments/deleted` | `hasAuthority('DEPARTMENT_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-088 | DELETE | `/api/v1/departments/{id}` | `hasAuthority('DEPARTMENT_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-089 | GET | `/api/v1/departments/{id}` | `hasAuthority('DEPARTMENT_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-090 | PUT | `/api/v1/departments/{id}` | `hasAuthority('DEPARTMENT_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-091 | DELETE | `/api/v1/departments/{id}/purge` | `hasAuthority('DEPARTMENT_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-092 | GET | `/api/v1/document-selections` | `hasAuthority('DOCUMENT_READ')` | 4 | anon-401, list-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-093 | POST | `/api/v1/document-selections` | `hasAuthority('DOCUMENT_CREATE')` | 5 | anon-401, create-201, none-403, read-403, validation-400 | 201, 400, 401, 403×2 | PASS |  |
| EP-094 | DELETE | `/api/v1/document-selections/by-document/{documentId}` | `hasAuthority('DOCUMENT_DELETE')` | 4 | anon-401, delete-204, none-403, read-403 | 204, 401, 403×2 | PASS |  |
| EP-095 | GET | `/api/v1/document-selections/by-document/{documentId}` | `hasAuthority('DOCUMENT_READ')` | 4 | anon-401, get-200, none-403, read-allowed | 200, 401, 403, 404 | PASS |  |
| EP-096 | POST | `/api/v1/document-selections/by-document/{documentId}` | `hasAuthority('DOCUMENT_UPDATE')` | 4 | anon-401, none-403, read-403, save-200 | 200, 401, 403×2 | PASS |  |
| EP-097 | GET | `/api/v1/document-selections/deleted` | `hasAuthority('DOCUMENT_SELECTION_VIEW_DELETED')` | 4 | anon-401, deleted-list-200, none-403, read-403 | 200, 401, 403×2 | PASS |  |
| EP-098 | DELETE | `/api/v1/document-selections/{id}` | `hasAuthority('DOCUMENT_DELETE')` | 4 | anon-401, delete-204, none-403, read-403 | 204, 401, 403×2 | PASS |  |
| EP-099 | GET | `/api/v1/document-selections/{id}` | `hasAuthority('DOCUMENT_READ')` | 4 | anon-401, get-200, none-403, read-allowed | 200, 401, 403, 404 | PASS |  |
| EP-100 | PUT | `/api/v1/document-selections/{id}` | `hasAuthority('DOCUMENT_UPDATE')` | 4 | anon-401, none-403, read-403, update-200 | 200, 401, 403×2 | PASS |  |
| EP-101 | DELETE | `/api/v1/document-selections/{id}/purge` | `hasAuthority('DOCUMENT_SELECTION_PURGE')` | 4 | anon-401, none-403, purge-204, read-403 | 204, 401, 403×2 | PASS |  |
| EP-102 | GET | `/api/v1/document-templates` | `hasAuthority('TEMPLATE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-103 | POST | `/api/v1/document-templates` | `hasAuthority('TEMPLATE_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-104 | GET | `/api/v1/document-templates/deleted` | `hasAuthority('TEMPLATE_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-105 | DELETE | `/api/v1/document-templates/{id}` | `hasAuthority('TEMPLATE_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-106 | GET | `/api/v1/document-templates/{id}` | `hasAuthority('TEMPLATE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-107 | PUT | `/api/v1/document-templates/{id}` | `hasAuthority('TEMPLATE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-108 | DELETE | `/api/v1/document-templates/{id}/purge` | `hasAuthority('TEMPLATE_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-109 | GET | `/api/v1/document-types` | `hasAuthority('DOCUMENT_TYPE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-110 | POST | `/api/v1/document-types` | `hasAuthority('DOCUMENT_TYPE_CREATE')` | 10 | anon-401, conflict-409, create-201×3, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201×3, 400×2, 401, 403×3, 409 | PASS |  |
| EP-111 | GET | `/api/v1/document-types/deleted` | `hasAuthority('DOCUMENT_TYPE_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-112 | GET | `/api/v1/document-types/shipment-defaults` | `hasAnyAuthority('DOCUMENT_TYPE_READ', 'DOCUMENT_GENERATE')` | 5 | anon-401, get-200×2, none-403, read-allowed | 200×3, 401, 403 | PASS |  |
| EP-113 | PUT | `/api/v1/document-types/shipment-defaults` | `hasAuthority('DOCUMENT_TYPE_UPDATE')` | 7 | anon-401, none-403, read-403×2, replace-200, unknown-type-400, validation-400 | 200, 400×2, 401, 403×3 | PASS |  |
| EP-114 | DELETE | `/api/v1/document-types/{id}` | `hasAuthority('DOCUMENT_TYPE_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-115 | GET | `/api/v1/document-types/{id}` | `hasAuthority('DOCUMENT_TYPE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-116 | PUT | `/api/v1/document-types/{id}` | `hasAuthority('DOCUMENT_TYPE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-117 | DELETE | `/api/v1/document-types/{id}/purge` | `hasAuthority('DOCUMENT_TYPE_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-118 | GET | `/api/v1/documents` | `hasAuthority('DOCUMENT_READ')` | 4 | anon-401, list-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-119 | POST | `/api/v1/documents` | `hasAuthority('DOCUMENT_CREATE')` | 6 | anon-401, create-201, no-template-409, none-403, notfound-404, read-403 | 201, 401, 403×2, 404, 409 | PASS |  |
| EP-120 | GET | `/api/v1/documents/deleted` | `hasAuthority('DOCUMENT_VIEW_DELETED')` | 4 | anon-401, dl12-403, none-403, read-403 | 401, 403×3 | PASS |  |
| EP-121 | POST | `/api/v1/documents/generate` | `hasAuthority('DOCUMENT_GENERATE')` | 5 | accepted-202, anon-401, none-403, read-403, validation-400 | 202, 400, 401, 403×2 | PASS |  |
| EP-122 | DELETE | `/api/v1/documents/{id}` | `hasAuthority('DOCUMENT_DELETE')` | 4 | anon-401, delete-204, none-403, read-403 | 204, 401, 403×2 | PASS |  |
| EP-123 | GET | `/api/v1/documents/{id}` | `hasAuthority('DOCUMENT_READ')` | 8 | anon-401, async-completed-200×4, none-403, read-allowed, side-effect-200 | 200×5, 401, 403, 404 | PASS |  |
| EP-124 | PUT | `/api/v1/documents/{id}` | `hasAuthority('DOCUMENT_UPDATE')` | 4 | anon-401, none-403, read-403, update-200 | 200, 401, 403×2 | PASS |  |
| EP-125 | GET | `/api/v1/documents/{id}/data` | `hasAuthority('DOCUMENT_READ')` | 4 | anon-401, get-200, none-403, read-allowed | 200, 401, 403, 404 | PASS |  |
| EP-126 | GET | `/api/v1/documents/{id}/download` | `hasAuthority('DOCUMENT_DOWNLOAD')` | 5 | anon-401, download-200, none-403, read-403×2 | 200, 401, 403×3 | PASS |  |
| EP-127 | GET | `/api/v1/documents/{id}/presigned-url` | `hasAuthority('DOCUMENT_DOWNLOAD')` | 5 | anon-401, bounds-400, get-200, none-403, read-403 | 200, 400, 401, 403×2 | PASS |  |
| EP-128 | DELETE | `/api/v1/documents/{id}/purge` | `hasAuthority('DOCUMENT_PURGE')` | 4 | anon-401, dl12-403, none-403, read-403 | 401, 403×3 | PASS |  |
| EP-129 | POST | `/api/v1/documents/{id}/regenerate` | `hasAuthority('DOCUMENT_GENERATE')` | 5 | anon-401, none-403, not-regeneratable-409, read-403, regenerate-200 | 200, 401, 403×2, 409 | PASS |  |
| EP-130 | POST | `/api/v1/documents/{id}/requeue` | `hasAuthority('DOCUMENT_GENERATE')` | 5 | accepted-202, anon-401, none-403, not-requeueable-409, read-403 | 202, 401, 403×2, 409 | PASS |  |
| EP-131 | PUT | `/api/v1/documents/{id}/runtime-values` | `hasAuthority('DOCUMENT_UPDATE')` | 5 | anon-401, none-403, not-editable-409, read-403, update-200 | 200, 401, 403×2, 409 | PASS |  |
| EP-132 | GET | `/api/v1/documents/{id}/snapshot` | `hasAuthority('DOCUMENT_READ')` | 5 | anon-401, get-200, none-403, read-allowed, side-effect-200 | 200×2, 401, 403, 404 | PASS |  |
| EP-133 | PUT | `/api/v1/documents/{id}/snapshot` | `hasAuthority('DOCUMENT_UPDATE')` | 6 | anon-401, none-403, not-editable-409, read-403, synced-409, update-200 | 200, 401, 403×2, 409×2 | PASS |  |
| EP-134 | PATCH | `/api/v1/documents/{id}/status` | `hasAuthority('DOCUMENT_UPDATE')` | 7 | anon-401, bad-enum-400, invalid-transition-400, none-403, not-generated-409, read-403, transition-200 | 200, 400×2, 401, 403×2, 409 | PASS |  |
| EP-135 | PATCH | `/api/v1/documents/{id}/unsync` | `hasAuthority('DOCUMENT_UPDATE')` | 6 | anon-401, confirm-400, none-403, read-403, unsync-200×2 | 200×2, 400, 401, 403×2 | PASS |  |
| EP-136 | GET | `/api/v1/email-templates` | `hasAuthority('TEMPLATE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-137 | POST | `/api/v1/email-templates` | `hasAuthority('TEMPLATE_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-138 | GET | `/api/v1/email-templates/deleted` | `hasAuthority('TEMPLATE_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-139 | DELETE | `/api/v1/email-templates/{id}` | `hasAuthority('TEMPLATE_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-140 | GET | `/api/v1/email-templates/{id}` | `hasAuthority('TEMPLATE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-141 | PUT | `/api/v1/email-templates/{id}` | `hasAuthority('TEMPLATE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-142 | DELETE | `/api/v1/email-templates/{id}/purge` | `hasAuthority('TEMPLATE_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-143 | POST | `/api/v1/email/send/async` | `hasAuthority('EMAIL_SEND')` | 4 | anon-401, none-403, read-403, validation-400 | 400, 401, 403×2 | PASS |  |
| EP-144 | POST | `/api/v1/email/send/sync` | `hasAuthority('EMAIL_SEND')` | 4 | anon-401, none-403, read-403, validation-400 | 400, 401, 403×2 | PASS |  |
| EP-145 | POST | `/api/v1/emails` | `hasAuthority('EMAIL_SEND')` | 5 | anon-401, header-injection-400, none-403, read-403, validation-400 | 400×2, 401, 403×2 | PASS |  |
| EP-146 | GET | `/api/v1/employees` | `hasAuthority('EMPLOYEE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-147 | POST | `/api/v1/employees` | `hasAuthority('EMPLOYEE_CREATE') and hasAuthority('USER_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-148 | GET | `/api/v1/employees/deleted` | `hasAuthority('EMPLOYEE_VIEW_DELETED')` | 5 | anon-401, deleted-list-200, none-403, read-403×2 | 200, 401, 403×3 | PASS |  |
| EP-149 | DELETE | `/api/v1/employees/{id}` | `hasAuthority('EMPLOYEE_DELETE')` | 6 | anon-401, none-403, notfound-404, read-403, read-403-real-row, retained-409 | 401, 403×3, 404, 409 | PASS |  |
| EP-150 | GET | `/api/v1/employees/{id}` | `hasAuthority('EMPLOYEE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, retained-200 | 200×2, 400, 401, 403, 404×2 | PASS |  |
| EP-151 | PUT | `/api/v1/employees/{id}` | `hasAuthority('EMPLOYEE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-152 | DELETE | `/api/v1/employees/{id}/purge` | `hasAuthority('EMPLOYEE_PURGE')` | 6 | anon-401, none-403, notfound-404, read-403×2, retained-409 | 401, 403×3, 404, 409 | PASS |  |
| EP-153 | PATCH | `/api/v1/employees/{id}/terminate` | `hasAuthority('EMPLOYEE_TERMINATE')` | 5 | anon-401, none-403, read-403, terminate-200, validation-400 | 200, 400, 401, 403×2 | PASS |  |
| EP-154 | GET | `/api/v1/expense-categories` | `hasAuthority('EXPENSE_CATEGORY_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-155 | POST | `/api/v1/expense-categories` | `hasAuthority('EXPENSE_CATEGORY_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-156 | GET | `/api/v1/expense-categories/deleted` | `hasAuthority('EXPENSE_CATEGORY_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-157 | DELETE | `/api/v1/expense-categories/{id}` | `hasAuthority('EXPENSE_CATEGORY_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-158 | GET | `/api/v1/expense-categories/{id}` | `hasAuthority('EXPENSE_CATEGORY_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-159 | PUT | `/api/v1/expense-categories/{id}` | `hasAuthority('EXPENSE_CATEGORY_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-160 | DELETE | `/api/v1/expense-categories/{id}/purge` | `hasAuthority('EXPENSE_CATEGORY_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-161 | GET | `/api/v1/finance-settings` | `hasAuthority('FINANCE_SETTINGS_READ')` | 4 | anon-401, get-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-162 | PUT | `/api/v1/finance-settings` | `hasAuthority('FINANCE_SETTINGS_UPDATE')` | 5 | anon-401, none-403, read-403, update-200, validation-400 | 200, 400, 401, 403×2 | PASS |  |
| EP-163 | GET | `/api/v1/finance/summary` | `hasAuthority('FINANCE_SUMMARY_READ')` | 4 | anon-401, get-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-164 | POST | `/api/v1/finance/summary/recalculate` | `hasAuthority('FINANCE_REPORT_READ')` | 4 | anon-401, none-403, read-allowed, recalc-200 | 200×2, 401, 403 | PASS |  |
| EP-165 | GET | `/api/v1/financial-documents` | `hasAuthority('FINANCIAL_DOCUMENT_READ')` | 4 | anon-401, list-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-166 | GET | `/api/v1/financial-documents/by-document/{documentId}` | `hasAuthority('FINANCIAL_DOCUMENT_READ')` | 4 | anon-401, none-403, notfound-404, read-allowed | 401, 403, 404×2 | PASS |  |
| EP-167 | GET | `/api/v1/financial-documents/{id}` | `hasAuthority('FINANCIAL_DOCUMENT_READ')` | 4 | anon-401, none-403, notfound-404, read-allowed | 401, 403, 404×2 | PASS |  |
| EP-168 | GET | `/api/v1/freight-forwarders` | `hasAuthority('FREIGHT_FORWARDER_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-169 | POST | `/api/v1/freight-forwarders` | `hasAuthority('FREIGHT_FORWARDER_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-170 | GET | `/api/v1/freight-forwarders/deleted` | `hasAuthority('FREIGHT_FORWARDER_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-171 | DELETE | `/api/v1/freight-forwarders/{id}` | `hasAuthority('FREIGHT_FORWARDER_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-172 | GET | `/api/v1/freight-forwarders/{id}` | `hasAuthority('FREIGHT_FORWARDER_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-173 | PUT | `/api/v1/freight-forwarders/{id}` | `hasAuthority('FREIGHT_FORWARDER_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-174 | DELETE | `/api/v1/freight-forwarders/{id}/purge` | `hasAuthority('FREIGHT_FORWARDER_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-175 | GET | `/api/v1/incoterms` | `hasAuthority('INCOTERM_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-176 | POST | `/api/v1/incoterms` | `hasAuthority('INCOTERM_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-177 | GET | `/api/v1/incoterms/deleted` | `hasAuthority('INCOTERM_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-178 | DELETE | `/api/v1/incoterms/{id}` | `hasAuthority('INCOTERM_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-179 | GET | `/api/v1/incoterms/{id}` | `hasAuthority('INCOTERM_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-180 | PUT | `/api/v1/incoterms/{id}` | `hasAuthority('INCOTERM_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-181 | DELETE | `/api/v1/incoterms/{id}/purge` | `hasAuthority('INCOTERM_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-182 | GET | `/api/v1/inspection-companies` | `hasAuthority('INSPECTION_COMPANY_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-183 | POST | `/api/v1/inspection-companies` | `hasAuthority('INSPECTION_COMPANY_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-184 | GET | `/api/v1/inspection-companies/deleted` | `hasAuthority('INSPECTION_COMPANY_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-185 | DELETE | `/api/v1/inspection-companies/{id}` | `hasAuthority('INSPECTION_COMPANY_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-186 | GET | `/api/v1/inspection-companies/{id}` | `hasAuthority('INSPECTION_COMPANY_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-187 | PUT | `/api/v1/inspection-companies/{id}` | `hasAuthority('INSPECTION_COMPANY_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-188 | DELETE | `/api/v1/inspection-companies/{id}/purge` | `hasAuthority('INSPECTION_COMPANY_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-189 | GET | `/api/v1/notify-parties` | `hasAuthority('NOTIFY_PARTY_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-190 | POST | `/api/v1/notify-parties` | `hasAuthority('NOTIFY_PARTY_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-191 | GET | `/api/v1/notify-parties/deleted` | `hasAuthority('NOTIFY_PARTY_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-192 | DELETE | `/api/v1/notify-parties/{id}` | `hasAuthority('NOTIFY_PARTY_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-193 | GET | `/api/v1/notify-parties/{id}` | `hasAuthority('NOTIFY_PARTY_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-194 | PUT | `/api/v1/notify-parties/{id}` | `hasAuthority('NOTIFY_PARTY_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-195 | DELETE | `/api/v1/notify-parties/{id}/purge` | `hasAuthority('NOTIFY_PARTY_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-196 | GET | `/api/v1/numbering/configurations` | `hasAuthority('DOCUMENT_TYPE_READ')` | 4 | anon-401, list-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-197 | POST | `/api/v1/numbering/configurations` | `hasAuthority('DOCUMENT_TYPE_CREATE')` | 5 | anon-401, conflict-409, none-403, read-403, validation-400 | 400, 401, 403×2, 409 | PASS |  |
| EP-198 | GET | `/api/v1/numbering/configurations/by-document-type/{documentTypeCode}` | `hasAuthority('DOCUMENT_TYPE_READ')` | 6 | anon-401, get-200×2, none-403, notfound-404, read-allowed | 200×2, 401, 403, 404×2 | PASS |  |
| EP-199 | GET | `/api/v1/numbering/configurations/deleted` | `hasAuthority('DOCUMENT_TYPE_VIEW_DELETED')` | 4 | anon-401, deleted-list-200, none-403, read-403 | 200, 401, 403×2 | PASS |  |
| EP-200 | DELETE | `/api/v1/numbering/configurations/{id}` | `hasAuthority('DOCUMENT_TYPE_DELETE')` | 5 | anon-401, delete-204, none-403, notfound-404, read-403 | 204, 401, 403×2, 404 | PASS |  |
| EP-201 | GET | `/api/v1/numbering/configurations/{id}` | `hasAuthority('DOCUMENT_TYPE_READ')` | 4 | anon-401, get-200, none-403, read-allowed | 200, 401, 403, 404 | PASS |  |
| EP-202 | PUT | `/api/v1/numbering/configurations/{id}` | `hasAuthority('DOCUMENT_TYPE_UPDATE')` | 8 | anon-401, issued-409, none-403, omitted-kept-200×2, read-403, update-200×2 | 200×4, 401, 403×2, 409 | PASS |  |
| EP-203 | DELETE | `/api/v1/numbering/configurations/{id}/purge` | `hasAuthority('DOCUMENT_TYPE_PURGE')` | 5 | anon-401, issued-409, none-403, purge-204, read-403 | 204, 401, 403×2, 409 | PASS |  |
| EP-204 | POST | `/api/v1/numbering/generate/{documentTypeCode}` | `hasAuthority('DOCUMENT_GENERATE')` | 7 | anon-401, generate-200×2, inactive-409, none-403, notfound-404, read-403 | 200×2, 401, 403×2, 404, 409 | PASS |  |
| EP-205 | GET | `/api/v1/orders` | `hasAuthority('ORDER_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-206 | POST | `/api/v1/orders` | `hasAuthority('ORDER_CREATE')` | 7 | anon-401, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3 | PASS |  |
| EP-207 | GET | `/api/v1/orders/by-number/{orderNumber}` | `hasAuthority('ORDER_READ')` | 5 | anon-401, get-200, none-403, notfound-404, read-allowed | 200, 401, 403, 404×2 | PASS |  |
| EP-208 | GET | `/api/v1/orders/deleted` | `hasAuthority('ORDER_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-209 | POST | `/api/v1/orders/with-customer` | `hasAuthority('ORDER_CREATE') and hasAuthority('CUSTOMER_CREATE')` | 5 | anon-401, create-201, none-403, read-403, validation-400 | 201, 400, 401, 403×2 | PASS |  |
| EP-210 | DELETE | `/api/v1/orders/{id}` | `hasAuthority('ORDER_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-211 | GET | `/api/v1/orders/{id}` | `hasAuthority('ORDER_READ')` | 8 | anon-401, badid-400, get-200×2, none-403, notfound-404, read-allowed, soft-deleted-404 | 200×2, 400, 401, 403, 404×3 | PASS |  |
| EP-212 | PUT | `/api/v1/orders/{id}` | `hasAuthority('ORDER_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-213 | DELETE | `/api/v1/orders/{id}/purge` | `hasAuthority('ORDER_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-214 | GET | `/api/v1/packing-types` | `hasAuthority('PACKING_TYPE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-215 | POST | `/api/v1/packing-types` | `hasAuthority('PACKING_TYPE_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-216 | GET | `/api/v1/packing-types/deleted` | `hasAuthority('PACKING_TYPE_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-217 | DELETE | `/api/v1/packing-types/{id}` | `hasAuthority('PACKING_TYPE_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-218 | GET | `/api/v1/packing-types/{id}` | `hasAuthority('PACKING_TYPE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-219 | PUT | `/api/v1/packing-types/{id}` | `hasAuthority('PACKING_TYPE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-220 | DELETE | `/api/v1/packing-types/{id}/purge` | `hasAuthority('PACKING_TYPE_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-221 | GET | `/api/v1/payment-methods` | `hasAuthority('PAYMENT_METHOD_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-222 | POST | `/api/v1/payment-methods` | `hasAuthority('PAYMENT_METHOD_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-223 | GET | `/api/v1/payment-methods/deleted` | `hasAuthority('PAYMENT_METHOD_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-224 | DELETE | `/api/v1/payment-methods/{id}` | `hasAuthority('PAYMENT_METHOD_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-225 | GET | `/api/v1/payment-methods/{id}` | `hasAuthority('PAYMENT_METHOD_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-226 | PUT | `/api/v1/payment-methods/{id}` | `hasAuthority('PAYMENT_METHOD_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-227 | DELETE | `/api/v1/payment-methods/{id}/purge` | `hasAuthority('PAYMENT_METHOD_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-228 | GET | `/api/v1/payment-terms` | `hasAuthority('PAYMENT_TERM_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-229 | POST | `/api/v1/payment-terms` | `hasAuthority('PAYMENT_TERM_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-230 | GET | `/api/v1/payment-terms/deleted` | `hasAuthority('PAYMENT_TERM_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-231 | DELETE | `/api/v1/payment-terms/{id}` | `hasAuthority('PAYMENT_TERM_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-232 | GET | `/api/v1/payment-terms/{id}` | `hasAuthority('PAYMENT_TERM_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-233 | PUT | `/api/v1/payment-terms/{id}` | `hasAuthority('PAYMENT_TERM_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-234 | DELETE | `/api/v1/payment-terms/{id}/purge` | `hasAuthority('PAYMENT_TERM_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-235 | GET | `/api/v1/permissions` | `hasAuthority('PERMISSION_READ')` | 8 | anon-401, filter-whitelist-400, list-200×3, none-403, read-allowed, sort-whitelist-400 | 200×4, 400×2, 401, 403 | PASS |  |
| EP-236 | POST | `/api/v1/permissions` | `hasAuthority('PERMISSION_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-237 | GET | `/api/v1/permissions/deleted` | `hasAuthority('PERMISSION_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-238 | DELETE | `/api/v1/permissions/{id}` | `hasAuthority('PERMISSION_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-239 | GET | `/api/v1/permissions/{id}` | `hasAuthority('PERMISSION_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-240 | PUT | `/api/v1/permissions/{id}` | `hasAuthority('PERMISSION_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-241 | DELETE | `/api/v1/permissions/{id}/purge` | `hasAuthority('PERMISSION_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-242 | GET | `/api/v1/ports` | `hasAuthority('PORT_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-243 | POST | `/api/v1/ports` | `hasAuthority('PORT_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-244 | GET | `/api/v1/ports/deleted` | `hasAuthority('PORT_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-245 | DELETE | `/api/v1/ports/{id}` | `hasAuthority('PORT_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-246 | GET | `/api/v1/ports/{id}` | `hasAuthority('PORT_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-247 | PUT | `/api/v1/ports/{id}` | `hasAuthority('PORT_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-248 | DELETE | `/api/v1/ports/{id}/purge` | `hasAuthority('PORT_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-249 | GET | `/api/v1/positions` | `hasAuthority('POSITION_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-250 | POST | `/api/v1/positions` | `hasAuthority('POSITION_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-251 | GET | `/api/v1/positions/deleted` | `hasAuthority('POSITION_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-252 | DELETE | `/api/v1/positions/{id}` | `hasAuthority('POSITION_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-253 | GET | `/api/v1/positions/{id}` | `hasAuthority('POSITION_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-254 | PUT | `/api/v1/positions/{id}` | `hasAuthority('POSITION_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-255 | DELETE | `/api/v1/positions/{id}/purge` | `hasAuthority('POSITION_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-256 | GET | `/api/v1/product-specifications` | `hasAuthority('PRODUCT_SPECIFICATION_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-257 | POST | `/api/v1/product-specifications` | `hasAuthority('PRODUCT_SPECIFICATION_CREATE')` | 7 | anon-401, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3 | PASS |  |
| EP-258 | GET | `/api/v1/product-specifications/deleted` | `hasAuthority('PRODUCT_SPECIFICATION_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-259 | DELETE | `/api/v1/product-specifications/{id}` | `hasAuthority('PRODUCT_SPECIFICATION_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-260 | GET | `/api/v1/product-specifications/{id}` | `hasAuthority('PRODUCT_SPECIFICATION_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-261 | PUT | `/api/v1/product-specifications/{id}` | `hasAuthority('PRODUCT_SPECIFICATION_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-262 | DELETE | `/api/v1/product-specifications/{id}/purge` | `hasAuthority('PRODUCT_SPECIFICATION_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-263 | GET | `/api/v1/products` | `hasAuthority('PRODUCT_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-264 | POST | `/api/v1/products` | `hasAuthority('PRODUCT_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-265 | GET | `/api/v1/products/deleted` | `hasAuthority('PRODUCT_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-266 | DELETE | `/api/v1/products/{id}` | `hasAuthority('PRODUCT_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-267 | GET | `/api/v1/products/{id}` | `hasAuthority('PRODUCT_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-268 | PUT | `/api/v1/products/{id}` | `hasAuthority('PRODUCT_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-269 | DELETE | `/api/v1/products/{id}/purge` | `hasAuthority('PRODUCT_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-270 | GET | `/api/v1/reports/dashboard` | `hasAuthority('REPORT_READ')` | 4 | anon-401, get-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-271 | GET | `/api/v1/reports/documents` | `hasAuthority('REPORT_READ')` | 4 | anon-401, get-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-272 | GET | `/api/v1/reports/shipments` | `hasAuthority('REPORT_READ')` | 4 | anon-401, get-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-273 | GET | `/api/v1/roles` | `hasAuthority('ROLE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-274 | POST | `/api/v1/roles` | `hasAuthority('ROLE_CREATE')` | 11 | anon-401, conflict-409, create-201×4, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201×4, 400×2, 401, 403×3, 409 | PASS |  |
| EP-275 | GET | `/api/v1/roles/deleted` | `hasAuthority('ROLE_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-276 | DELETE | `/api/v1/roles/{id}` | `hasAuthority('ROLE_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-277 | GET | `/api/v1/roles/{id}` | `hasAuthority('ROLE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-278 | PUT | `/api/v1/roles/{id}` | `hasAuthority('ROLE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-279 | DELETE | `/api/v1/roles/{id}/permissions` | `hasAuthority('ROLE_UPDATE')` | 4 | anon-401, none-403, read-403, update-200 | 200, 401, 403×2 | PASS |  |
| EP-280 | PATCH | `/api/v1/roles/{id}/permissions` | `hasAuthority('ROLE_UPDATE')` | 4 | anon-401, none-403, read-403, update-200 | 200, 401, 403×2 | PASS |  |
| EP-281 | POST | `/api/v1/roles/{id}/permissions` | `hasAuthority('ROLE_UPDATE')` | 6 | anon-401, none-403, read-403×2, unknown-permission-404, update-200 | 200, 401, 403×3, 404 | PASS |  |
| EP-282 | DELETE | `/api/v1/roles/{id}/purge` | `hasAuthority('ROLE_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-283 | GET | `/api/v1/settings` | `hasAuthority('SETTINGS_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-284 | POST | `/api/v1/settings` | `hasAuthority('SETTINGS_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-285 | GET | `/api/v1/settings/deleted` | `hasAuthority('SYSTEM_SETTING_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-286 | GET | `/api/v1/settings/key/{key}` | `hasAuthority('SETTINGS_READ')` | 5 | anon-401, get-200, none-403, notfound-404, read-allowed | 200, 401, 403, 404×2 | PASS |  |
| EP-287 | DELETE | `/api/v1/settings/{id}` | `hasAuthority('SETTINGS_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-288 | GET | `/api/v1/settings/{id}` | `hasAuthority('SETTINGS_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-289 | PUT | `/api/v1/settings/{id}` | `hasAuthority('SETTINGS_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-290 | DELETE | `/api/v1/settings/{id}/purge` | `hasAuthority('SYSTEM_SETTING_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-291 | GET | `/api/v1/shipments` | `hasAuthority('SHIPMENT_READ')` | 9 | anon-401, badtoken-401, disabled-401, filter-whitelist-400, list-200, none-403, read-allowed, revoked-401, sort-whitelist-400 | 200×2, 400×2, 401×4, 403 | PASS |  |
| EP-292 | POST | `/api/v1/shipments` | `hasAuthority('SHIPMENT_CREATE') and (#request.documentIds() == null or` | 9 | anon-401, create-201×3, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201×3, 400×2, 401, 403×3 | PASS |  |
| EP-293 | GET | `/api/v1/shipments/deleted` | `hasAuthority('SHIPMENT_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-294 | DELETE | `/api/v1/shipments/{id}` | `hasAuthority('SHIPMENT_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-295 | GET | `/api/v1/shipments/{id}` | `hasAuthority('SHIPMENT_READ')` | 8 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, side-effect-200, soft-deleted-404 | 200×2, 400, 401, 403, 404×3 | PASS |  |
| EP-296 | PUT | `/api/v1/shipments/{id}` | `hasAuthority('SHIPMENT_UPDATE') and (#request.documentIds() == null  o` | 8 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200×2, validation-400 | 200×2, 400, 401, 403×3, 404 | PASS |  |
| EP-297 | DELETE | `/api/v1/shipments/{id}/documents/{documentId}` | `hasAuthority('SHIPMENT_UPDATE') and hasAuthority('DOCUMENT_UPDATE') an` | 6 | anon-401, none-403, notfound-404, read-403, unlink-200, unsynced-409 | 200, 401, 403×2, 404, 409 | PASS |  |
| EP-298 | POST | `/api/v1/shipments/{id}/documents/{documentId}` | `hasAuthority('SHIPMENT_UPDATE') and hasAuthority('DOCUMENT_UPDATE') an` | 6 | anon-401, link-200×2, none-403, notfound-404, read-403 | 200×2, 401, 403×2, 404 | PASS |  |
| EP-299 | DELETE | `/api/v1/shipments/{id}/purge` | `hasAuthority('SHIPMENT_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-300 | PATCH | `/api/v1/shipments/{id}/status` | `hasAuthority('SHIPMENT_UPDATE')` | 6 | anon-401, bad-enum-400, invalid-transition-400, none-403, read-403, transition-200 | 200, 400×2, 401, 403×2 | PASS |  |
| EP-301 | GET | `/api/v1/shipments/{shipmentId}/bulk-document-generation` | `hasAuthority('SHIPMENT_READ') and hasAuthority('DOCUMENT_READ')` | 9 | anon-401, async-completed-200×3, authorized-200, filter-200, none-403, notfound-404, read-allowed | 200×5, 401, 403, 404×2 | PASS |  |
| EP-302 | POST | `/api/v1/shipments/{shipmentId}/bulk-document-generation` | `hasAuthority('DOCUMENT_GENERATE') and hasAuthority('SHIPMENT_READ')` | 12 | anon-401, bounds-400×2, bulk-202, duplicates-400, idempotent-200, item-rejected-200, none-403, notfound-404, read-403×2, strict-access-403 | 200×2, 202, 400×3, 401, 403×4, 404 | PASS |  |
| EP-303 | POST | `/api/v1/shipments/{shipmentId}/bulk-document-generation/retry-failed` | `hasAuthority('DOCUMENT_GENERATE') and hasAuthority('SHIPMENT_READ')` | 7 | anon-401, malformed-400, none-403, noop-200, notfound-404, read-403×2 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-304 | GET | `/api/v1/shipments/{shipmentId}/custom-values` | `hasAuthority('SHIPMENT_READ')` | 7 | anon-401, get-200×2, none-403, read-allowed, side-effect-200×2 | 200×4, 401, 403, 404 | PASS |  |
| EP-305 | PUT | `/api/v1/shipments/{shipmentId}/custom-values` | `hasAuthority('SHIPMENT_UPDATE')` | 7 | anon-401, bounds-400, malformed-400, none-403, read-403×2, replace-200 | 200, 400×2, 401, 403×3 | PASS |  |
| EP-306 | DELETE | `/api/v1/shipments/{shipmentId}/document-selection` | `hasAuthority('SHIPMENT_UPDATE')` | 4 | anon-401, none-403, read-403, reset-204 | 204, 401, 403×2 | PASS |  |
| EP-307 | GET | `/api/v1/shipments/{shipmentId}/document-selection` | `hasAuthority('SHIPMENT_READ')` | 6 | anon-401, get-200×2, none-403, notfound-404, read-allowed | 200×2, 401, 403, 404×2 | PASS |  |
| EP-308 | PUT | `/api/v1/shipments/{shipmentId}/document-selection` | `hasAuthority('SHIPMENT_UPDATE')` | 5 | anon-401, bounds-400, none-403, read-403, replace-200 | 200, 400, 401, 403×2 | PASS |  |
| EP-309 | GET | `/api/v1/shipments/{shipmentId}/government-files` | `hasAuthority('SHIPMENT_READ')` | 5 | anon-401, list-200, none-403, read-allowed, scoped-list-200 | 200×2, 401, 403, 404 | PASS |  |
| EP-310 | POST | `/api/v1/shipments/{shipmentId}/government-files` | `hasAuthority('SHIPMENT_UPDATE')` | 6 | anon-401, missing-part-400, none-403, read-403, upload-200×2 | 200×2, 400, 401, 403×2 | PASS |  |
| EP-311 | POST | `/api/v1/shipments/{shipmentId}/government-files/create` | `hasAuthority('SHIPMENT_CREATE')` | 4 | anon-401, none-403, read-403, refused-400 | 400, 401, 403×2 | PASS |  |
| EP-312 | GET | `/api/v1/shipments/{shipmentId}/government-files/deleted` | `hasAuthority('SHIPMENT_VIEW_DELETED')` | 4 | anon-401, deleted-list-200, none-403, read-403 | 200, 401, 403×2 | PASS |  |
| EP-313 | GET | `/api/v1/shipments/{shipmentId}/government-files/filtered` | `hasAuthority('SHIPMENT_READ')` | 5 | anon-401, bad-enum-400, filter-200, none-403, read-allowed | 200, 400, 401, 403, 404 | PASS |  |
| EP-314 | GET | `/api/v1/shipments/{shipmentId}/government-files/{fileId}/download` | `hasAuthority('SHIPMENT_READ')` | 6 | anon-401, cross-shipment-404, deleted-404, download-200, none-403, read-allowed | 200, 401, 403, 404×3 | PASS |  |
| EP-315 | DELETE | `/api/v1/shipments/{shipmentId}/government-files/{id}` | `hasAuthority('SHIPMENT_DELETE')` | 5 | anon-401, cross-shipment-404, delete-204, none-403, read-403 | 204, 401, 403×2, 404 | PASS |  |
| EP-316 | GET | `/api/v1/shipments/{shipmentId}/government-files/{id}` | `hasAuthority('SHIPMENT_READ')` | 6 | anon-401, cross-shipment-404, get-200×2, none-403, read-allowed | 200×2, 401, 403, 404×2 | PASS |  |
| EP-317 | PUT | `/api/v1/shipments/{shipmentId}/government-files/{id}` | `hasAuthority('SHIPMENT_UPDATE')` | 5 | anon-401, cross-shipment-404, none-403, read-403, update-200 | 200, 401, 403×2, 404 | PASS |  |
| EP-318 | DELETE | `/api/v1/shipments/{shipmentId}/government-files/{id}/purge` | `hasAuthority('SHIPMENT_PURGE')` | 5 | anon-401, cross-shipment-404, none-403, purge-204, read-403 | 204, 401, 403×2, 404 | PASS |  |
| EP-319 | GET | `/api/v1/shipping-lines` | `hasAuthority('SHIPPING_LINE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-320 | POST | `/api/v1/shipping-lines` | `hasAuthority('SHIPPING_LINE_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-321 | GET | `/api/v1/shipping-lines/deleted` | `hasAuthority('SHIPPING_LINE_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-322 | DELETE | `/api/v1/shipping-lines/{id}` | `hasAuthority('SHIPPING_LINE_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-323 | GET | `/api/v1/shipping-lines/{id}` | `hasAuthority('SHIPPING_LINE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-324 | PUT | `/api/v1/shipping-lines/{id}` | `hasAuthority('SHIPPING_LINE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-325 | DELETE | `/api/v1/shipping-lines/{id}/purge` | `hasAuthority('SHIPPING_LINE_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-326 | GET | `/api/v1/shipping-marks` | `hasAuthority('SHIPPING_MARK_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-327 | POST | `/api/v1/shipping-marks` | `hasAuthority('SHIPPING_MARK_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-328 | GET | `/api/v1/shipping-marks/deleted` | `hasAuthority('SHIPPING_MARK_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-329 | DELETE | `/api/v1/shipping-marks/{id}` | `hasAuthority('SHIPPING_MARK_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-330 | GET | `/api/v1/shipping-marks/{id}` | `hasAuthority('SHIPPING_MARK_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-331 | PUT | `/api/v1/shipping-marks/{id}` | `hasAuthority('SHIPPING_MARK_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-332 | DELETE | `/api/v1/shipping-marks/{id}/purge` | `hasAuthority('SHIPPING_MARK_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-333 | GET | `/api/v1/shipping-terms` | `hasAuthority('SHIPPING_TERM_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-334 | POST | `/api/v1/shipping-terms` | `hasAuthority('SHIPPING_TERM_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-335 | GET | `/api/v1/shipping-terms/deleted` | `hasAuthority('SHIPPING_TERM_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-336 | DELETE | `/api/v1/shipping-terms/{id}` | `hasAuthority('SHIPPING_TERM_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-337 | GET | `/api/v1/shipping-terms/{id}` | `hasAuthority('SHIPPING_TERM_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-338 | PUT | `/api/v1/shipping-terms/{id}` | `hasAuthority('SHIPPING_TERM_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-339 | DELETE | `/api/v1/shipping-terms/{id}/purge` | `hasAuthority('SHIPPING_TERM_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-340 | GET | `/api/v1/signatures` | `hasAuthority('SIGNATURE_READ')` | 4 | anon-401, list-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-341 | POST | `/api/v1/signatures` | `hasAuthority('SIGNATURE_CREATE')` | 5 | anon-401, create-201, invalid-file-400, none-403, read-403 | 201, 400, 401, 403×2 | PASS |  |
| EP-342 | GET | `/api/v1/signatures/deleted` | `hasAuthority('SIGNATURE_VIEW_DELETED')` | 4 | anon-401, deleted-list-200, none-403, read-403 | 200, 401, 403×2 | PASS |  |
| EP-343 | DELETE | `/api/v1/signatures/{id}` | `hasAuthority('SIGNATURE_DELETE')` | 5 | anon-401, delete-204, none-403, notfound-404, read-403 | 204, 401, 403×2, 404 | PASS |  |
| EP-344 | PUT | `/api/v1/signatures/{id}` | `hasAuthority('SIGNATURE_UPDATE')` | 5 | anon-401, none-403, read-403, update-200, validation-400 | 200, 400, 401, 403×2 | PASS |  |
| EP-345 | PATCH | `/api/v1/signatures/{id}/default` | `hasAuthority('SIGNATURE_UPDATE')` | 4 | anon-401, none-403, read-403, update-200 | 200, 401, 403×2 | PASS |  |
| EP-346 | GET | `/api/v1/signatures/{id}/image` | `hasAuthority('SIGNATURE_READ')` | 5 | anon-401, download-200, none-403, owner-scoped-404, read-allowed | 200, 401, 403, 404×2 | PASS |  |
| EP-347 | DELETE | `/api/v1/signatures/{id}/purge` | `hasAuthority('SIGNATURE_PURGE')` | 4 | anon-401, none-403, purge-204, read-403 | 204, 401, 403×2 | PASS |  |
| EP-348 | GET | `/api/v1/standard-clauses` | `hasAuthority('STANDARD_CLAUSE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-349 | POST | `/api/v1/standard-clauses` | `hasAuthority('STANDARD_CLAUSE_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-350 | GET | `/api/v1/standard-clauses/deleted` | `hasAuthority('STANDARD_CLAUSE_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-351 | DELETE | `/api/v1/standard-clauses/{id}` | `hasAuthority('STANDARD_CLAUSE_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-352 | GET | `/api/v1/standard-clauses/{id}` | `hasAuthority('STANDARD_CLAUSE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-353 | PUT | `/api/v1/standard-clauses/{id}` | `hasAuthority('STANDARD_CLAUSE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-354 | DELETE | `/api/v1/standard-clauses/{id}/purge` | `hasAuthority('STANDARD_CLAUSE_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-355 | GET | `/api/v1/suppliers` | `hasAuthority('SUPPLIER_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-356 | POST | `/api/v1/suppliers` | `hasAuthority('SUPPLIER_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-357 | GET | `/api/v1/suppliers/deleted` | `hasAuthority('SUPPLIER_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-358 | DELETE | `/api/v1/suppliers/{id}` | `hasAuthority('SUPPLIER_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-359 | GET | `/api/v1/suppliers/{id}` | `hasAuthority('SUPPLIER_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-360 | PUT | `/api/v1/suppliers/{id}` | `hasAuthority('SUPPLIER_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-361 | DELETE | `/api/v1/suppliers/{id}/purge` | `hasAuthority('SUPPLIER_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-362 | POST | `/api/v1/template-mapper/create-from-mapping` | `hasAuthority('TEMPLATE_CREATE')` | 5 | anon-401, create-200, none-403, read-403, validation-400 | 200, 400, 401, 403×2 | PASS |  |
| EP-363 | POST | `/api/v1/template-mapper/upload-and-analyze` | `hasAuthority('TEMPLATE_CREATE')` | 5 | analyze-200, anon-401, invalid-file-400, none-403, read-403 | 200, 400, 401, 403×2 | PASS |  |
| EP-364 | GET | `/api/v1/template-versions/latest` | `hasAuthority('TEMPLATE_READ')` | 5 | anon-401, get-200, none-403, notfound-404, read-allowed | 200, 401, 403, 404×2 | PASS |  |
| EP-365 | GET | `/api/v1/template-versions/templates/{templateId}/versions` | `hasAuthority('TEMPLATE_READ')` | 4 | anon-401, list-200, none-403, read-allowed | 200×2, 401, 403 | PASS |  |
| EP-366 | POST | `/api/v1/template-versions/templates/{templateId}/versions` | `hasAuthority('TEMPLATE_CREATE')` | 5 | anon-401, create-200, none-403, read-403, validation-400 | 200, 400, 401, 403×2 | PASS |  |
| EP-367 | DELETE | `/api/v1/template-versions/{versionId}` | `hasAuthority('TEMPLATE_DELETE')` | 5 | anon-401, delete-204, none-403, published-409, read-403 | 204, 401, 403×2, 409 | PASS |  |
| EP-368 | GET | `/api/v1/template-versions/{versionId}` | `hasAuthority('TEMPLATE_READ')` | 5 | anon-401, get-200, none-403, notfound-404, read-allowed | 200, 401, 403, 404×2 | PASS |  |
| EP-369 | GET | `/api/v1/template-versions/{versionId}/analysis` | `hasAuthority('TEMPLATE_READ')` | 4 | anon-401, get-200, none-403, read-allowed | 200, 401, 403, 404 | PASS |  |
| EP-370 | GET | `/api/v1/template-versions/{versionId}/file` | `hasAuthority('TEMPLATE_READ')` | 4 | anon-401, download-200, none-403, read-allowed | 200, 401, 403, 404 | PASS |  |
| EP-371 | GET | `/api/v1/template-versions/{versionId}/preview` | `hasAuthority('TEMPLATE_READ')` | 4 | anon-401, download-200, none-403, read-allowed | 200, 401, 403, 404 | PASS |  |
| EP-372 | PATCH | `/api/v1/template-versions/{versionId}/publish` | `hasAuthority('TEMPLATE_PUBLISH')` | 5 | anon-401, none-403, publish-200, read-403×2 | 200, 401, 403×3 | PASS |  |
| EP-373 | GET | `/api/v1/templates` | `hasAuthority('TEMPLATE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-374 | POST | `/api/v1/templates` | `hasAuthority('TEMPLATE_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-375 | GET | `/api/v1/templates/deleted` | `hasAuthority('TEMPLATE_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-376 | POST | `/api/v1/templates/with-version` | `hasAuthority('TEMPLATE_CREATE')` | 8 | anon-401, conflict-409, create-201, foreign-key-400, none-403, read-403, validation-400×2 | 201, 400×3, 401, 403×2, 409 | PASS |  |
| EP-377 | DELETE | `/api/v1/templates/{id}` | `hasAuthority('TEMPLATE_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-378 | GET | `/api/v1/templates/{id}` | `hasAuthority('TEMPLATE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-379 | PUT | `/api/v1/templates/{id}` | `hasAuthority('TEMPLATE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-380 | DELETE | `/api/v1/templates/{id}/purge` | `hasAuthority('TEMPLATE_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-381 | GET | `/api/v1/units-of-measure` | `hasAuthority('UNIT_OF_MEASURE_READ')` | 6 | anon-401, filter-whitelist-400, list-200, none-403, read-allowed, sort-whitelist-400 | 200×2, 400×2, 401, 403 | PASS |  |
| EP-382 | POST | `/api/v1/units-of-measure` | `hasAuthority('UNIT_OF_MEASURE_CREATE')` | 8 | anon-401, conflict-409, create-201, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201, 400×2, 401, 403×3, 409 | PASS |  |
| EP-383 | GET | `/api/v1/units-of-measure/deleted` | `hasAuthority('UNIT_OF_MEASURE_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-384 | DELETE | `/api/v1/units-of-measure/{id}` | `hasAuthority('UNIT_OF_MEASURE_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-385 | GET | `/api/v1/units-of-measure/{id}` | `hasAuthority('UNIT_OF_MEASURE_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-386 | PUT | `/api/v1/units-of-measure/{id}` | `hasAuthority('UNIT_OF_MEASURE_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-387 | DELETE | `/api/v1/units-of-measure/{id}/purge` | `hasAuthority('UNIT_OF_MEASURE_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-388 | GET | `/api/v1/users` | `hasAuthority('USER_READ')` | 7 | anon-401, filter-whitelist-400, list-200×2, none-403, read-allowed, sort-whitelist-400 | 200×3, 400×2, 401, 403 | PASS |  |
| EP-389 | POST | `/api/v1/users` | `hasAuthority('USER_CREATE')` | 11 | anon-401, conflict-409, create-201×4, malformed-400, none-403, read-403, read-403-real-body, validation-400 | 201×4, 400×2, 401, 403×3, 409 | PASS |  |
| EP-390 | GET | `/api/v1/users/deleted` | `hasAuthority('USER_VIEW_DELETED')` | 6 | anon-401, deleted-list-200, none-403, purged-gone, read-403×2 | 200×2, 401, 403×3 | PASS |  |
| EP-391 | DELETE | `/api/v1/users/{id}` | `hasAuthority('USER_DELETE')` | 6 | anon-401, delete-204, none-403, notfound-404, read-403, read-403-real-row | 204, 401, 403×3, 404 | PASS |  |
| EP-392 | GET | `/api/v1/users/{id}` | `hasAuthority('USER_READ')` | 7 | anon-401, badid-400, get-200, none-403, notfound-404, read-allowed, soft-deleted-404 | 200, 400, 401, 403, 404×3 | PASS |  |
| EP-393 | PUT | `/api/v1/users/{id}` | `hasAuthority('USER_UPDATE')` | 7 | anon-401, none-403, notfound-404, read-403, read-403-real-row, update-200, validation-400 | 200, 400, 401, 403×3, 404 | PASS |  |
| EP-394 | DELETE | `/api/v1/users/{id}/purge` | `hasAuthority('USER_PURGE')` | 6 | anon-401, none-403, notfound-404, purge-204, read-403×2 | 204, 401, 403×3, 404 | PASS |  |
| EP-395 | PATCH | `/api/v1/users/{id}/status` | `hasAuthority('USER_UPDATE')` | 7 | anon-401, bad-enum-400, none-403, read-403, self-409, update-200×2 | 200×2, 400, 401, 403×2, 409 | PASS |  |
| MVC-1 | PATCH | `/api/v1/countries (unsupported method)` | `framework probe` | 1 | method-405 | 405 | PASS |  |
| MVC-2 | POST | `/api/v1/countries (text/plain body)` | `framework probe` | 1 | media-415 | 415 | PASS |  |
| MVC-3 | PATCH | `/api/v1/shipments/{id}/status (no status parameter)` | `framework probe` | 1 | missing-param-400 | 400 | PASS |  |
| MVC-4 | GET | `/api/v1/countries (Accept: application/xml)` | `framework probe` | 1 | not-acceptable-406 | 406 | PASS |  |
| MVC-5 | GET | `/api/v1/no-such-route` | `framework probe` | 1 | unknown-route-404 | 404 | PASS |  |
| MVC-6 | GET | `/api/v1/countries/{id} (unknown id, Accept: application/xml)` | `framework probe` | 1 | xml-accept-404 | 404 | PASS |  |
