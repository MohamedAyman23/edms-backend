# Almanara EDMS Documentation

Welcome to the **Almanara Export Documentation Management System (EDMS)** documentation.

## Table of Contents

**Start here: [Documentation index](./DOCUMENTATION-INDEX.md)** — BRD, SRS, user manual, operations guide, architecture and decisions, traceability (version 1.1, 2026-10-30; evidence labels in the index).

1. API: [API catalogue](./requirements/api-catalogue.md) (generated; known-stale for Spec 015) and [Document management API](./api/documents.md)
2. [Architecture and decisions](./architecture/architecture-and-decisions.md)
3. Deployment and operations: [Administrator and operations guide](./operations/admin-operations-guide.md) and [Environment variables](./deployment/environment-variables.md)
4. [User manual](./user-manual/user-manual.md)
5. [Development Guide](./development/setup-guide.md)
6. [Roles and permissions](./security/roles-and-permissions.md)

## Quick Links

| Topic | Link |
|-------|------|
| **Getting Started** | [User Manual - Getting Started](./user-manual/getting-started.md) |
| **API Reference** | [API Documentation](./api/README.md) |
| **Docker Setup** | [Deployment - Docker Setup](./deployment/docker-setup.md) |
| **Roles & Permissions** | [Security - Roles & Permissions](./security/roles-and-permissions.md) |

## Project Overview

The **Almanara EDMS** is a comprehensive export documentation management system designed for agricultural export companies. It manages:

- Master Data (Customers, Products, Suppliers, Ports, etc.)
- Document Generation (PDF/Excel)
- Shipment Management
- Email Notifications
- Audit Trail
- User & Role Management

## Technology Stack

| Layer | Technology |
|-------|------------|
| Language | Java 21 |
| Framework | Spring Boot 4.1 (4.1.1 per the developer handoff; not re-checked against the committed `pom.xml`) |
| Security | Spring Security + JWT |
| Database | PostgreSQL 16 |
| Migration | Flyway |
| Caching | Redis |
| Messaging | RabbitMQ |
| File Storage | Cloudflare R2 |
| Document Generation | Apache POI (Excel/Word templates), OpenHTMLToPDF/PDFBox, LibreOffice (Office → PDF) |
| Email | Microsoft Graph API |
| Container | Docker + Docker Compose |

## License

Proprietary - Raabit Trade

---

© 2026 Raabit Trade. All rights reserved.