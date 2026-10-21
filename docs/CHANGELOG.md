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