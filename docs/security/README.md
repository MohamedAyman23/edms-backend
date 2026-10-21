# Security Documentation

## Overview

The Almanara EDMS uses **Spring Security** with **JWT** for authentication and **RBAC** for authorization.

## Security Architecture

```
┌─────────────────────────────────────────────────────────────────────────────┐
│ SECURITY ARCHITECTURE                                                        │
│                                                                                │
│ User → Login → JWT Token                                                     │
│         ↓                                                                    │
│ Request → JWT Filter → Validate Token                                        │
│         ↓                                                                    │
│ SecurityContext → Authentication Object                                      │
│         ↓                                                                    │
│ @PreAuthorize → Check Permission                                             │
│         ↓                                                                    │
│ Allow / Deny (403 Forbidden)                                                 │
└─────────────────────────────────────────────────────────────────────────────┘
```

## Authentication Flow

1. User sends credentials (`/auth/login`).
2. `AuthenticationManager` authenticates via `CustomUserDetailsService`.
3. `JwtService` generates Access Token (30 min) and Refresh Token (7 days).
4. Client sends `Authorization: Bearer <access_token>` with every request.
5. `JwtAuthenticationFilter` validates the token and sets `SecurityContext`.

## Authorization

Granular permissions are defined and checked using `@PreAuthorize`:

```java
@PreAuthorize("hasAuthority('DOCUMENT_GENERATE')")
public void generateDocument() { ... }
```

## Password Management

Passwords are hashed using BCrypt.

Password reset flow:

1. User requests reset (`/forgot-password`).
2. System generates a UUID token (expires in 1 hour).
3. User receives email with token.
4. User submits token + new password (`/reset-password`).

## Roles & Permissions

### Pre-seeded Roles

| Role | Description |
|------|-------------|
| ADMINISTRATOR | Full system access |
| SALES | Sales operations (customers, quotations) |
| DOCUMENTATION | Document management, generation, templates |
| LOGISTICS | Shipping and logistics data |
| FINANCE | Financial data (currencies, payment terms, banks) |
| MANAGEMENT | Read-only access to dashboards and reports |

### Permission Naming Convention

```
<MODULE>_<ACTION>

Examples:
- CUSTOMER_READ
- CUSTOMER_CREATE
- DOCUMENT_GENERATE
- TEMPLATE_UPDATE
```

## Security Headers

The application includes security headers via Spring Security defaults:

- `X-Content-Type-Options: nosniff`
- `X-Frame-Options: DENY`
- `X-XSS-Protection: 1; mode=block`

## Related Documents

- [Roles and Permissions](./roles-and-permissions.md)
- [Authentication Flow](../requirements/SRS.md#41-security-fr-sec)

---

[Back to Documentation](../README.md)
