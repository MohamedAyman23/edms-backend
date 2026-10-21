# Raabit Trade Architecture Documentation

## Overview

The Raabit Trade EDMS follows a **Modular Monolith** architecture – a single deployable unit with clearly separated business modules.

## Technology Stack

| Layer | Technology |
|-------|------------|
| **Language** | Java 21 |
| **Framework** | Spring Boot 4.1.0 |
| **Security** | Spring Security + JWT |
| **ORM** | Spring Data JPA + Hibernate |
| **Database** | PostgreSQL 16 |
| **Migration** | Flyway |
| **Caching** | Redis |
| **Messaging** | RabbitMQ |
| **File Storage** | Cloudflare R2 (S3-compatible) |
| **Document Generation** | Thymeleaf + OpenHTMLToPDF + Apache POI |
| **Email** | Microsoft Graph API |
| **API Docs** | SpringDoc OpenAPI / Swagger |
| **Testing** | JUnit 5 + Mockito + Testcontainers |
| **Container** | Docker + Docker Compose |

## Key Design Decisions

1. **Modular Monolith** – Not microservices initially.
2. **PostgreSQL as Primary Database** – Not using JSONB for everything.
3. **Redis for Caching** – Master Data, session management.
4. **RabbitMQ for Async Jobs** – Document generation, email sending.
5. **Cloudflare R2** – S3-compatible object storage.
6. **JWT + RBAC** – Stateless authentication with granular permissions.

## Related Documents

- [System Architecture](./system-architecture.md)
- [Database Schema](../requirements/data-model.md)
- [Security Architecture](../requirements/SRS.md#10-security-requirements-nfr-sec)
- [Document Generation Flow](./architecture-and-decisions.md#31-document-generation-manual--vt)

---

[Back to Documentation](../README.md)