# API Documentation

The Almanara EDMS REST API is versioned at `/api/v1`. All endpoints require a valid JWT token (except authentication endpoints).

## Base URL

```
http://localhost:8080/api/v1
```

## Authentication

All endpoints except `/auth/**` require a Bearer token:

```
Authorization: Bearer <access_token>
```

## Endpoints Overview

| Module | Base Path | Documentation |
|--------|-----------|---------------|
| **Authentication** | `/auth` | [authentication.md](./authentication.md) |
| **User Management** | `/users` | [authentication.md](./authentication.md) |
| **Role Management** | `/roles` | [authentication.md](./authentication.md) |
| **Permission Management** | `/permissions` | [authentication.md](./authentication.md) |
| **Master Data** | Various | [API catalogue](../requirements/api-catalogue.md) |
| **Document Management** | `/documents`, `/document-types`, etc. | [documents.md](./documents.md) |
| **Shipment Management** | `/shipments`, `/containers` | [API catalogue: shipment](../requirements/api-catalogue.md#shipment) |
| **Email** | `/email` | [API catalogue: email](../requirements/api-catalogue.md#email) |
| **Audit** | `/audit-logs` | [API catalogue: audit](../requirements/api-catalogue.md#audit) |
| **Settings** | `/settings` | [API catalogue: settings](../requirements/api-catalogue.md#settings) |
| **Reports** | `/reports` | [API catalogue: reporting](../requirements/api-catalogue.md#reporting) |

## Common Query Parameters

| Parameter | Description | Example |
|-----------|-------------|---------|
| `page` | Page number (0-based) | `page=0` |
| `size` | Items per page | `size=20` |
| `sort` | Sort field and direction | `sort=createdAt,desc` |
| `filter` | Field-based filtering | `filter=country:eq:Egypt` |
| `search` | Free-text search | `search=Almanara` |

### Filter Operators

| Operator | Description | Example |
|----------|-------------|---------|
| `eq` | Equal | `country:eq:Egypt` |
| `ne` | Not equal | `country:ne:Egypt` |
| `gt` | Greater than | `createdAt:gt:2026-01-01` |
| `gte` | Greater than or equal | `createdAt:gte:2026-01-01` |
| `lt` | Less than | `createdAt:lt:2026-01-01` |
| `lte` | Less than or equal | `createdAt:lte:2026-01-01` |
| `like` | Contains | `companyName:like:Almanara` |
| `in` | In (comma-separated) | `country:in:Egypt,USA,UK` |

## Swagger UI

Swagger UI and the OpenAPI document are off by default (also in the shared dev environment) and always off in `prod`.
For a local run, start the application with `API_DOCS_ENABLED=true`; the interactive documentation is then at:

```
http://localhost:8080/swagger-ui/index.html
```

OpenAPI JSON specification:

```
http://localhost:8080/v3/api-docs
```

---

[Back to Documentation](../README.md)
