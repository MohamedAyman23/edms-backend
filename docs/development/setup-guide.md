# Development Setup Guide

## Prerequisites

| Tool | Version |
|------|---------|
| Java | 21 (or 17+) |
| Maven | 3.9+ |
| Docker | 24.0+ |
| Docker Compose | 2.20+ |
| IDE | VS Code / IntelliJ IDEA |

## Step 1: Clone the Repository

```bash
git clone https://github.com/almanara/edms.git
cd edms
```

## Step 2: Build the Project

```bash
mvn clean install -DskipTests
```

## Step 3: Start Docker Services

First set the required credentials in the untracked `.env` (`DB_PASSWORD`, `REDIS_PASSWORD`, `RABBITMQ_USER`,
`RABBITMQ_PASSWORD`, `JWT_SECRET`) and create `secrets/redis-auth.conf` for Redis; there are no defaults, and the dev
compose file declares them required. See [Environment Variables](../deployment/environment-variables.md).

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d
```

To run the application from the IDE instead, export the same variables; add `API_DOCS_ENABLED=true` to get Swagger UI.

## Step 4: Verify Services

```bash
# Check all containers are running
docker compose ps

# Check application health
curl http://localhost:8080/actuator/health

# Check database
docker exec -it edms-postgres psql -U almanara -d almanara_edms_dev -c "\dt"
```

## Step 5: Register Admin User

```bash
curl -X POST http://localhost:8080/api/v1/auth/register \
  -H "Content-Type: application/json" \
  -d '{
    "username": "admin",
    "email": "admin@almanara.com",
    "password": "Admin@123",
    "fullName": "System Administrator"
  }'
```

## Step 6: Login

```bash
curl -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{
    "username": "admin",
    "password": "Admin@123"
  }'
```

## IDE Configuration

### VS Code Settings

Add to `.vscode/settings.json`:

```json
{
  "java.configuration.updateBuildConfiguration": "automatic",
  "java.compile.nullAnalysis.mode": "automatic",
  "java.project.sourcePaths": [
    "src/main/java",
    "target/generated-sources/annotations"
  ],
  "java.jdt.ls.vmargs": "-XX:+UseParallelGC -XX:GCTimeRatio=4 -XX:AdaptiveSizePolicyWeight=90 -Dsun.zip.disableMemoryMapping=true -Xmx4G -Xms100m"
}
```

### IntelliJ IDEA

**Enable Annotation Processing:**

1. Settings → Build, Execution, Deployment → Compiler → Annotation Processors
2. Check "Enable annotation processing"
3. Select "Obtain processors from project classpath"

**Mark Generated Sources:**

1. Right-click `target/generated-sources/annotations`
2. Mark Directory as → Generated Sources Root

---

[Back to Development README](../README.md)
