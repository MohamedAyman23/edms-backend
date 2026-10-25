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

`mvn test` runs the unit tests and the Testcontainers tests (`*PostgresTest`, which need Docker and skip themselves
without it). The full-stack integration tests (`*IT`: `CrudAuditIT`, `DocumentTypeIT`, `ShipmentDocumentIT`,
`ShipmentDocumentLinkIT`, `TemplateUploadIT`, `NumberingDeactivatedIT`, `ShipmentDefaultsRepositoryIT`,
`ShipmentDocumentSelectionRepositoryIT`, `ShipmentBulkGenerationIT`, `ShipmentBulkAuthorizationIT`, `E2eFindingsRegressionIT`) are **skipped unless
`EDMS_TEST_JDBC_URL` is set**, so a plain
`mvn test` is green without having run them.

**Use a throwaway database only.** The harness migrates from scratch and may run Flyway `clean`; never point it at a
database you care about (for example the dev database).

```bash
docker run -d --name edms-it-postgres -e POSTGRES_PASSWORD=postgres -e POSTGRES_DB=edms_it   -p 127.0.0.1:55432:5432 postgres:16-alpine
docker run -d --name edms-it-redis -p 127.0.0.1:56379:6379 -v "$PWD/secrets/redis-auth.conf:/usr/local/etc/redis/redis-auth.conf:ro" redis:7-alpine redis-server /usr/local/etc/redis/redis-auth.conf

EDMS_TEST_JDBC_URL='jdbc:postgresql://localhost:55432/edms_it' EDMS_TEST_JDBC_USER=postgres EDMS_TEST_JDBC_PASSWORD=postgres REDIS_HOST=localhost REDIS_PORT=56379 REDIS_PASSWORD="$REDIS_PASSWORD" RABBITMQ_HOST=localhost RABBITMQ_PORT=55672 RABBITMQ_USER=it-unused RABBITMQ_PASSWORD=it-unused   mvn test "-Dtest=*IT"

docker rm -f edms-it-postgres edms-it-redis
```

PowerShell (same values; set the variables, then run `mvn test "-Dtest=*IT"`):
`$env:EDMS_TEST_JDBC_URL='jdbc:postgresql://localhost:55432/edms_it'; $env:REDIS_HOST='localhost';
$env:REDIS_PORT='56379'; $env:RABBITMQ_HOST='localhost'; $env:RABBITMQ_PORT='55672'`, plus `REDIS_PASSWORD`,
`RABBITMQ_USER` and `RABBITMQ_PASSWORD`. Make sure `DB_*` and `SPRING_*` variables are not set in that shell: the
harness runs with the `dev` profile, which requires the Redis and RabbitMQ credentials (no defaults; the harness sets
the datasource itself). `REDIS_PASSWORD` must match `secrets/redis-auth.conf` (see
`docs/deployment/environment-variables.md`); the RabbitMQ values only need to be non-empty, since the harness points
RabbitMQ at a closed port and starts no listener.
`LibreOfficeExternalImageContainerTest` skips unless `EDMS_LO_TEST_IMAGE` names a local image with LibreOffice
(default `almanara-edms-master-data-app:latest`); set it explicitly for a run that must have no skipped class.

`RABBITMQ_PORT` deliberately points at a closed port so no local RabbitMQ is contacted (the listeners are disabled in
the harness). `EDMS_TEST_JDBC_USER` and `EDMS_TEST_JDBC_PASSWORD` default to `postgres`.

**Recognizing skipped integration tests.** A skipped `*IT` class is not reported as skipped: Maven prints
`Tests run: 0, Failures: 0, Errors: 0, Skipped: 0` for it, and its `target/surefire-reports/TEST-*IT.xml` has
`tests="0"`. After an integration run, check that each `*IT` class shows a non-zero `tests` count.

**CI.** This repository contains no CI configuration, and whether an external CI runs the `*IT` classes has not been
verified. Do not assume they are covered by an automated build.

---

## License

Proprietary – Raabit Trade