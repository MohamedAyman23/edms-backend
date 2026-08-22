# Docker Setup

## Dockerfiles

### Dockerfile.dev

```dockerfile
FROM maven:3.9-eclipse-temurin-21-alpine

WORKDIR /app

COPY pom.xml .
RUN mvn dependency:go-offline -B

COPY src src

EXPOSE 8080
EXPOSE 5005

CMD ["mvn", "spring-boot:run", "-Dspring-boot.run.profiles=dev", "-Dspring-boot.run.jvmArguments=-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=*:5005"]
```

### Dockerfile.prod

```dockerfile
FROM maven:3.9-eclipse-temurin-21-alpine AS build

WORKDIR /app

COPY pom.xml .
RUN mvn dependency:go-offline -B

COPY src src
RUN mvn package -DskipTests

FROM eclipse-temurin:21-jre-alpine

WORKDIR /app

COPY --from=build /app/target/*.jar app.jar

EXPOSE 8080

CMD ["java", "-jar", "app.jar"]
```

## Docker Compose Files

### Main Services

| Service | Image | Ports | Purpose |
|---------|-------|-------|---------|
| postgres | postgres:16-alpine | 5432 | Primary database |
| redis | redis:7-alpine | 6379 | Cache |
| rabbitmq | rabbitmq:4.0-management-alpine | 5672, 15672 | Message broker |
| app | Custom (Dockerfile.dev/prod) | 8080 | Spring Boot application |

### Volumes

| Volume | Purpose |
|--------|---------|
| postgres_data | PostgreSQL data persistence |
| redis_data | Redis data persistence |
| rabbitmq_data | RabbitMQ data persistence |
| maven_repo_dev | Maven repository cache (dev only) |

### Networks

All services communicate over a custom bridge network: `edms-network`.

---

[Back to Deployment README](./README.md)
