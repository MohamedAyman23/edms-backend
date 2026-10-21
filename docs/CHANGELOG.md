# Raabit Trade Platform - Changelog

All notable changes to the Raabit Trade EDMS project will be documented in this file.

## [Unreleased]

### Security
- HR employee onboarding can no longer hand out a role that carries a user, role or permission administration
  permission, `AUDIT_READ`, a system-settings change or purge permission, or `SYSTEM_METRICS_READ`. The previous block
  list named five permissions that do not exist and let `USER_UPDATE` and the `PERMISSION_*` writes through (DOC-GAP-11).

- A permission that a role holds can no longer be renamed, and no permission can be renamed from or to a
  system-level name (renaming re-pointed an authority for every holder without any grant check).
- A role's name no longer becomes an authority. A role named, for example, `UPDATE` gave its members the
  `ROLE_UPDATE` permission without any grant check; only permission names are authorities now (DL-20).
- A permission rename and a role edit that grants the same permission can no longer interleave so that the role ends
  up holding the renamed permission unchecked; the two now wait for each other (DL-19).
- Bulk document generation and retry-all re-check the caller's read permissions against the shipment tables actually
  read, so a party or port linked to the shipment a moment after the access check is refused (403) instead of being
  copied into a document snapshot (DL-21).

### Fixed
- Defects found by the Spec 011 end-to-end run and its review (E2E-F1..F13):
  - Unknown routes, unsupported methods or content types, unacceptable `Accept` headers and missing parameters or
    multipart parts answer 404, 405 (with `Allow`), 415, 406 and 400 instead of 500 or 401 (F1). Error bodies are
    always JSON, so a client that accepts only another type still gets the 4xx instead of a 500.
  - `GET /actuator/prometheus` exists (Micrometer Prometheus registry added) (F2); a signed-in user without
    `SYSTEM_METRICS_READ` gets 403 instead of 401 on the actuator endpoints (F3).
  - An unknown audit-log id is a 404 (F4).
  - A PUT that leaves out an optional field no longer clears a required column: `userStatus` on 16 resources, supplier
    code, employee employment type, salary currency and status, numbering sequence start, padding and reset policy (an
    omitted reset policy no longer resets the series to `NEVER`) (F5).
  - A deleted shipment is no longer readable by id (F6).
  - Deleting an employee answers 409 pointing to terminate (404 for an unknown id) instead of 500 (F7).
  - Creating a government file from JSON answers 400 pointing to the multipart upload (F8); the filtered
    government-file list works with and without a search, lists active files only and checks its sort field (F9);
    uploads to a deleted shipment are refused (404).
  - An unparseable termination date is a 400 (F10).
  - A template version whose stored file is missing can no longer be published (409) (F11), and a generation whose
    template file is missing fails at once instead of being retried as a transient error (F12). A storage error
    during the publish check is a server error, not "file missing".
  - Government-file routes under `/shipments/{shipmentId}/government-files` act only on that shipment's files: another
    shipment's file is a 404, the list and the deleted list show only that shipment's files, and a deleted file's
    download is a 404 instead of 500 (F13).
  - An invalid or expired password-reset token answers 400 instead of 409 (decision O1).
- Deleted lists and purge of document selections and system settings check their seeded permissions, so administrators
  can use them (DOC-GAP-01; the generated-document equivalents stay closed until a permission is seeded).
- `LIBREOFFICE_TIMEOUT_SECONDS` now sets the PDF conversion timeout (default 120); a value below 1 stops startup
  (DOC-GAP-09).

## [0.1.0] - 2026-08-11

### Added

#### Authentication & Security
- JWT-based authentication with access/refresh tokens
- Password reset flow with email tokens
- BCrypt password hashing
- Role-Based Access Control (RBAC) with granular permissions
- Pre-seeded roles: ADMINISTRATOR, SALES, DOCUMENTATION, LOGISTICS, FINANCE, MANAGEMENT

#### Master Data (24 Modules)
- Customers, Products, Suppliers, Companies, Countries, Ports
- Currencies, Incoterms, Payment Terms, Shipping Terms, Container Types
- Shipping Lines, Freight Forwarders, Customs Brokers, Inspection Companies
- Certificate Types, Banks, Shipping Marks, Standard Clauses
- Consignees, Notify Parties, Packing Types, Units of Measure
- Product Specifications

#### Document Management
- Document Type configuration
- Dynamic document numbering with sequence generation
- Thymeleaf HTML templates for document generation
- PDF generation using OpenHTMLToPDF
- Excel generation using Apache POI
- Document versioning (V1.0, V1.1, etc.)
- Document status workflow (DRAFT → PENDING_APPROVAL → APPROVED → ISSUED)
- Table → Row → Column document selection model

#### Shipment Management
- Shipment creation with customer, ports, incoterms
- Container management (types, weight, volume)
- Shipment status workflow (PLANNED → CONFIRMED → IN_TRANSIT → ARRIVED → DELIVERED)
- Link documents to shipments

#### Email Module
- Email template management with placeholders
- Microsoft Graph API integration for email sending
- Async email sending via RabbitMQ
- Sync and async email endpoints

#### Audit & Monitoring
- AOP-based audit logging (CREATE, UPDATE, DELETE, GENERATE, etc.)
- Audit log viewing with filters
- IP address and user tracking

#### System Settings
- Key-value system settings
- Default currency, language, timezone configuration

#### Reporting
- Dashboard summary
- Document report
- Shipment report

#### Infrastructure
- Modular monolith architecture
- PostgreSQL with Flyway migrations (V1–V44)
- Redis caching
- RabbitMQ message broker
- Cloudflare R2 file storage
- Docker Compose for development and production
- CORS configuration with environment variables

#### Documentation
- Complete API documentation (210+ endpoints)
- User manual
- Deployment guide
- Architecture documentation
- Security documentation

---

[Back to Documentation](./README.md)