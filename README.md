# Raabit Trade Platform

**Backend Service for the Raabit Trade Export Documentation Management System**

This is the backend service for the Raabit Trade platform – a modular monolith built with Java 21 and Spring Boot for managing export documentation, shipments, and master data.

---

## 📖 Full Documentation

All project documentation (architecture, API reference, deployment guides, user manual, etc.) is hosted here:

👉 [**https://mohamedayman23.github.io/edms-backend/**](https://mohamedayman23.github.io/edms-backend/)

---

## Quick Links

- [API Reference](https://mohamedayman23.github.io/edms-backend/api/)
- [Deployment Guide](https://mohamedayman23.github.io/edms-backend/deployment/)
- [User Manual](https://mohamedayman23.github.io/edms-backend/user-manual/)
- [Security & Roles](https://mohamedayman23.github.io/edms-backend/security/)

---

## Tech Stack

- Java 21, Spring Boot 4.1.0
- PostgreSQL 16, Redis, RabbitMQ
- Docker & Docker Compose
- Cloudflare R2 for file storage

---

## Running the tests

`mvn test` runs every test class (`*Test` and `*IT`). Tests that need infrastructure use disposable Testcontainers
(PostgreSQL 16, RabbitMQ, Redis) and skip themselves without Docker. The full-stack integration tests (`*IT`:
`CrudAuditIT`, `DocumentTypeIT`, `ShipmentDocumentIT`, `ShipmentDocumentLinkIT`, `TemplateUploadIT`,
`NumberingDeactivatedIT`, `ShipmentDefaultsRepositoryIT`, `ShipmentDocumentSelectionRepositoryIT`,
`ShipmentBulkGenerationIT`, `ShipmentBulkAuthorizationIT`, `E2eFindingsRegressionIT`, `IntegrationHarnessIT`) share one
set of containers and one Spring context (`EdmsApiIntegrationTest`); they need no environment variables and never use the
dev database. No RabbitMQ listener runs in them (the tests play the consumer's part); `IntegrationHarnessIT` checks it.

Every test container publishes its ports on `127.0.0.1` only (`LoopbackContainers`, enforced by
`TestContainerLoopbackGuardTest`). Testcontainers' Ryuk sidecar publishes its own port on all interfaces; to avoid it,
run with `TESTCONTAINERS_RYUK_DISABLED=true` (containers are then removed when the test JVM exits normally).
`LibreOfficeExternalImageContainerTest` skips unless `EDMS_LO_TEST_IMAGE` names a local image with LibreOffice
(default `almanara-edms-master-data-app:latest`); set it explicitly for a run that must have no skipped class.

Do not let the shell leak configuration into a test run: unset `SPRING_*`, `DB_*`, `RABBITMQ_*`, `REDIS_*`, `R2_*`,
`GRAPH_*` and `JWT_SECRET` (the tests set what they need).

**Recognizing skipped tests.** A Testcontainers class skipped for lack of Docker is not always reported as skipped: Maven
may print `Tests run: 0, Failures: 0, Errors: 0, Skipped: 0` for it, and its `target/surefire-reports/TEST-*.xml` has
`tests="0"`. After a run, check that each container-backed class shows a non-zero `tests` count.

**CI.** This repository contains no CI configuration, and whether an external CI runs the `*IT` classes has not been
verified. Do not assume they are covered by an automated build.

---

## License

Proprietary – Raabit Trade