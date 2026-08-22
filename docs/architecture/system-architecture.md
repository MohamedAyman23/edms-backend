# System Architecture

## High-Level Architecture

The system is built as a **Modular Monolith** with clear separation of concerns.

### Layers

| Layer | Description |
|-------|-------------|
| **Presentation Layer** | REST Controllers |
| **Application Layer** | Services (business logic) |
| **Domain Layer** | Entities, Enums, DTOs |
| **Infrastructure Layer** | Repositories, Configurations, External Integrations |

### Module Dependencies

```
┌─────────────────────────────────────────────────────────────────────────────┐
│ MODULE DEPENDENCIES                                                          │
│                                                                                │
│ Common (BaseEntity, BaseRepository, AbstractCrudService, etc.)               │
│   ▲                                                                           │
│   ├── Security (User, Role, Permission, JWT)                                 │
│   ├── Master Data (Customer, Product, Supplier, etc.)                        │
│   ├── Document (DocumentType, Template, Numbering, GeneratedDocument)        │
│   ├── Document Engine (Generation, PDF, Excel)                               │
│   ├── Document Selection (Table → Row → Column)                              │
│   ├── Shipment (Shipment, Container)                                         │
│   ├── Email (Template, Send via Graph API)                                   │
│   ├── Audit (AuditLog, Aspect)                                               │
│   ├── Settings (System Settings)                                             │
│   └── Reporting (Reports)                                                    │
└─────────────────────────────────────────────────────────────────────────────┘
```

## Package Structure

```
com.almanara.edms/
├── common/
│   ├── config/          # Configurations (Security, JPA, etc.)
│   ├── dto/              # Common DTOs (ApiError, PageResponse)
│   ├── entity/           # BaseEntity (audit, version, soft-delete)
│   ├── exception/        # Custom exceptions
│   ├── filter/           # GenericSpecificationBuilder
│   ├── repository/       # BaseRepository
│   ├── service/          # AbstractCrudService
│   └── web/              # AbstractCrudController
├── security/
│   ├── controller/       # AuthController, UserController, etc.
│   ├── dto/               # Request/Response DTOs
│   ├── entity/            # User, Role, Permission
│   ├── jwt/                # JwtService, JwtAuthenticationFilter
│   ├── repository/        # UserRepository, RoleRepository
│   ├── service/            # CustomUserDetailsService, UserService
│   └── scheduler/          # TokenCleanupScheduler
├── customer/
│   ├── controller/        # CustomerController
│   ├── dto/                 # CustomerRequest, CustomerResponse
│   ├── entity/               # Customer
│   ├── mapper/                # CustomerMapper
│   ├── repository/             # CustomerRepository
│   └── service/                 # CustomerService
├── product/
│   └── ...                       # Same structure
├── document/
│   ├── type/
│   │   └── ...                     # DocumentType module
│   ├── numbering/
│   │   └── ...                       # Numbering module
│   ├── template/
│   │   └── ...                         # DocumentTemplate module
│   ├── generated/
│   │   └── ...                           # GeneratedDocument module
│   ├── selection/
│   │   └── ...                             # DocumentSelection module
│   └── engine/
│       └── ...                               # DocumentEngine (PDF/Excel generation)
├── shipment/
│   ├── controller/                             # ShipmentController, ContainerController
│   ├── dto/                                      # ShipmentRequest, ShipmentResponse
│   ├── entity/                                    # Shipment, Container
│   ├── mapper/                                     # ShipmentMapper, ContainerMapper
│   ├── repository/                                  # ShipmentRepository, ContainerRepository
│   └── service/                                       # ShipmentService, ContainerService
├── email/
│   ├── controller/                                      # EmailTemplateController, EmailSendController
│   ├── dto/                                               # EmailTemplateRequest, SendEmailRequest
│   ├── entity/                                             # EmailTemplate
│   ├── mapper/                                              # EmailTemplateMapper
│   ├── repository/                                           # EmailTemplateRepository
│   ├── service/                                               # EmailTemplateService, GraphEmailService
│   └── listener/                                                # EmailQueueListener
├── audit/
│   ├── aspect/                                                    # AuditAspect (AOP)
│   ├── controller/                                                  # AuditLogController
│   ├── dto/                                                           # AuditLogResponse
│   ├── entity/                                                         # AuditLog
│   ├── mapper/                                                          # AuditLogMapper
│   ├── repository/                                                       # AuditLogRepository
│   └── service/                                                            # AuditLogService
├── settings/
│   └── ...                                                                    # SystemSetting module
└── reporting/
    └── ...                                                                        # Reporting module
```

## External Integrations

| Integration | Purpose |
|-------------|---------|
| **Cloudflare R2** | Storage for generated PDF/Excel files |
| **Microsoft Graph API** | Sending emails |
| **RabbitMQ** | Asynchronous job processing |
| **Redis** | Caching frequently accessed data |

---

[Back to Architecture README](./README.md)
