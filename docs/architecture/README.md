# Architecture Documentation

## Overview

The Almanara EDMS follows a **Modular Monolith** architecture – a single deployable unit with clearly separated business modules.

## Architecture Diagram

```
┌─────────────────────────────────────────────────────────────────────────────┐
│ FRONTEND (Next.js/React)                                                     │
└─────────────────────────────────────────────────────────────────────────────┘
                                      │
                                      ▼
┌─────────────────────────────────────────────────────────────────────────────┐
│ NGINX (Reverse Proxy)                                                        │
└─────────────────────────────────────────────────────────────────────────────┘
                                      │
                                      ▼
┌─────────────────────────────────────────────────────────────────────────────┐
│ SPRING BOOT MODULAR MONOLITH (Port 8080)                                     │
│                                                                                │
│ ┌─────────────────────────────────────────────────────────────────────┐     │
│ │ SECURITY LAYER                                                       │     │
│ │ • JWT Authentication Filter • @PreAuthorize • UserDetailsService     │     │
│ └─────────────────────────────────────────────────────────────────────┘     │
│                                                                                │
│ ┌──────────────┐ ┌──────────────┐ ┌──────────────┐ ┌──────────────┐        │
│ │ MASTER       │ │ DOCUMENT     │ │ SHIPMENT     │ │ SETTINGS     │        │
│ │ DATA         │ │ ENGINE       │ │ MODULE       │ │ MODULE       │        │
│ │ (24 modules) │ │ (PDF/Excel)  │ │              │ │              │        │
│ └──────────────┘ └──────────────┘ └──────────────┘ └──────────────┘        │
│                                                                                │
│ ┌──────────────┐ ┌──────────────┐ ┌──────────────┐ ┌──────────────┐        │
│ │ AUDIT        │ │ EMAIL        │ │ REPORT       │ │ COMMON       │        │
│ │ MODULE       │ │ MODULE       │ │ MODULE       │ │ (Base)       │        │
│ └──────────────┘ └──────────────┘ └──────────────┘ └──────────────┘        │
└─────────────────────────────────────────────────────────────────────────────┘
     │                │                │                │
     ▼                ▼                ▼                ▼
┌──────────┐   ┌──────────┐    ┌──────────┐     ┌──────────┐
│PostgreSQL│   │ Redis    │    │RabbitMQ  │     │R2/S3     │
│Primary DB│   │ Cache    │    │Async Jobs│     │File Store│
└──────────┘   └──────────┘    └──────────┘     └──────────┘
```

## Module Overview

| Module | Package | Description |
|--------|---------|-------------|
| **Common** | `com.almanara.edms.common` | Base classes, utilities, configurations |
| **Security** | `com.almanara.edms.security` | JWT, authentication, user/role management |
| **Master Data** | `com.almanara.edms.*` (24 modules) | Customers, Products, Ports, etc. |
| **Document** | `com.almanara.edms.document` | Document generation, templates, numbering |
| **Shipment** | `com.almanara.edms.shipment` | Shipment and container management |
| **Email** | `com.almanara.edms.email` | Email templates and sending via Graph API |
| **Audit** | `com.almanara.edms.audit` | AOP-based audit logging |
| **Settings** | `com.almanara.edms.settings` | System settings (key-value) |
| **Reporting** | `com.almanara.edms.reporting` | Dashboard and reports |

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
- [Database Schema](./database-schema.md)
- [Security Architecture](./security-architecture.md)
- [Document Generation Flow](./document-generation-flow.md)

---

[Back to Documentation](../README.md)
