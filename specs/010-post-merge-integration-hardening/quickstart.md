# Quickstart: Post-Merge Integration Hardening

All commands run from the repository root. §1 was run on 2026-10-09 (Git Bash); §2 and §3 are reference commands.

## 1. End-to-end tests against a throwaway database (approved; run 2026-10-09, results in research R2)

Never use `edms-postgres` / `almanara_edms_dev`: the harness allows Flyway `clean`. Use new, disposable containers
on separate ports. First check that ports 55432, 56379 and 55672 are free. `RABBITMQ_PORT=55672` points at a closed
port so the local RabbitMQ service on 5672 is never contacted.

```bash
docker run -d --name edms-it-postgres-010 -e POSTGRES_PASSWORD=postgres -e POSTGRES_DB=edms_it \
  -p 127.0.0.1:55432:5432 --label purpose=spec010-it postgres:16-alpine
docker run -d --name edms-it-redis-010 -p 127.0.0.1:56379:6379 --label purpose=spec010-it redis:7-alpine

EDMS_TEST_JDBC_URL='jdbc:postgresql://localhost:55432/edms_it' EDMS_TEST_JDBC_USER=postgres \
EDMS_TEST_JDBC_PASSWORD=postgres REDIS_HOST=localhost REDIS_PORT=56379 RABBITMQ_HOST=localhost RABBITMQ_PORT=55672 \
  mvn -q test "-Dtest=DocumentTypeIT,ShipmentDocumentIT,TemplateUploadIT"

# afterwards: remove only these containers and the anonymous volumes they created (check CreatedAt first)
docker rm -f edms-it-postgres-010 edms-it-redis-010
```

Record for each class the `tests`, `failures`, `errors` and `skipped` counts from
`target/surefire-reports/TEST-*IT.xml`. A class with `tests="0"` did not run.

## 2. Regression after each change

```powershell
mvn -DskipTests compile
mvn -q test "-Dtest=NumberingServiceTest,NumberingConfigurationTest,GeneratedDocumentSyncTest,DocumentDataResolverTest,CrudEndpointAuthorizationTest,ControllerAuthorizationGuardTest"
git diff --check
```

Then the full suite (`mvn -q test`) before each commit. Report skips and 0-test classes.

## 3. Migration checks (Testcontainers, needs Docker)

```powershell
mvn -q test "-Dtest=SystemMetricsPermissionMigrationPostgresTest"
```

Add the new migration-order test (task T013) to this command once it exists.
