# Raabit Trade Documentation

Welcome to the **Raabit Trade Export Documentation Management System (EDMS)** documentation.

## Table of Contents

**Start here: [Documentation index](./DOCUMENTATION-INDEX.md)** — BRD, SRS, user manual, operations guide, architecture and decisions, traceability (2026-10-19, verified against the code).

1. [API Documentation](./api/README.md)
2. [Architecture](./architecture/README.md)
3. [Deployment Guide](./deployment/README.md)
4. [User Manual](./user-manual/README.md)
5. [Development Guide](./development/setup-guide.md)
6. [Security](./security/README.md)

## Quick Links

| Topic | Link |
|-------|------|
| **Getting Started** | [User Manual - Getting Started](./user-manual/getting-started.md) |
| **API Reference** | [API Documentation](./api/README.md) |
| **Docker Setup** | [Deployment - Docker Setup](./deployment/docker-setup.md) |
| **Roles & Permissions** | [Security - Roles & Permissions](./security/roles-and-permissions.md) |

## Project Overview

The **Raabit Trade EDMS** is a comprehensive export documentation management system designed for agricultural export companies. It manages:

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
| Framework | Spring Boot 4.1 (4.1.0 at HEAD `cc32464`; 4.1.1 in the uncommitted BR-033 `pom.xml`) |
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