# Docker Setup

Two separate stacks:

| Stack | Command | Purpose |
|---|---|---|
| Development | `docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build` | Local DEV (hot source mount, JDWP on loopback 5005) |
| Production | `docker compose -f docker-compose.prod.yml --env-file .env.prod up -d` | Standalone production stack ([production-runbook.md](production-runbook.md)) |

The production file is not an overlay on `docker-compose.yml`, so no development default can shadow a production value.

## Dockerfiles

### Dockerfile.dev

Maven image that runs `mvn spring-boot:run` with the `dev` profile. The source is mounted, and the debugger
listens on 5005. Development only.

### Dockerfile.prod

- Build stage: `maven:3.9-eclipse-temurin-21-alpine` runs `mvn package`. The commit is passed as
  `--build-arg GIT_COMMIT=<sha>` and recorded in `META-INF/build-info.properties` and the image label.
- Runtime stage: `eclipse-temurin:21-jre-jammy` (Ubuntu, glibc) with LibreOffice Calc/Writer and fonts (DejaVu,
  Liberation, Noto including Arabic).
- Runs as the non-root user `edms` (uid 10001), with an image `HEALTHCHECK`.
- JVM flags: `-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError`. The rest of the container memory is left for
  LibreOffice.
- Both base images are build arguments (`BUILD_IMAGE`, `RUNTIME_IMAGE`). The release build pins them by digest.

## Production services (`docker-compose.prod.yml`)

| Service | Image | Published | Memory limit | Purpose |
|---------|-------|-----------|--------------|---------|
| proxy | caddy:2.8-alpine | 80, 443 | 256 MB | TLS termination, reverse proxy |
| app | almanara-edms:`EDMS_IMAGE_TAG` | no (internal 8080) | 3 GB | Spring Boot application |
| postgres | postgres:16.10-alpine | no | 2 GB | Primary database |
| redis | redis:7.4-alpine | no | 768 MB | Cache (allkeys-lru, password) |
| redis-security | redis:7.4-alpine | no | 128 MB | Token blacklist and login throttle (noeviction, password) |
| rabbitmq | rabbitmq:4.0-management-alpine | no | 1 GB | Message broker |

## Development services (`docker-compose.yml` + `docker-compose.dev.yml`)

| Service | Host port | Purpose |
|---------|-----------|---------|
| postgres | 127.0.0.1:5432 | Primary database |
| redis | 127.0.0.1:6379 | Cache |
| redis-security | not published | Security state |
| rabbitmq | 127.0.0.1:5673, 127.0.0.1:15673 | Broker (shifted by one for a native Windows RabbitMQ) |
| app | 8080, 127.0.0.1:5005 | Application, debugger |

All services communicate over the bridge network `edms-network`.

---

[Back to Deployment README](./README.md)
