# Deployment Guide

## Overview

The Almanara EDMS is deployed using **Docker Compose** with separate configurations for development and production environments.

## Environment Profiles

| Profile | File | Description |
|---------|------|-------------|
| **Development** | `docker-compose.yml` + `docker-compose.dev.yml` | Local development with hot reload |
| **Production** | `docker-compose.yml` + `docker-compose.prod.yml` | Production deployment |

## Quick Start

### Prerequisites

- Docker Desktop (or Docker Engine + Compose)
- Git
- Make sure ports `8080`, `5432`, `6379`, `5672`, `15672` are free.

### Development

```bash
# Build the JAR
mvn clean package -DskipTests

# Start all services
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d

# Watch logs
docker compose -f docker-compose.yml -f docker-compose.dev.yml logs -f app
```

### Production

```bash
# Create .env.prod with production secrets
cp .env.example .env.prod

# Start all services
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d
```

## Access Points

| Service | Port | URL |
|---------|------|-----|
| Application | 8080 | http://localhost:8080 |
| Swagger UI | 8080 | http://localhost:8080/swagger-ui/index.html |
| PostgreSQL | 5432 | localhost:5432 |
| Redis | 6379 | localhost:6379 |
| RabbitMQ Management | 15672 | http://localhost:15672 (guest/guest) |

## Documentation

- [Docker Setup](./docker-setup.md)
- [Docker Compose Details](./docker-compose.md)
- [Environment Variables](./environment-variables.md)
- [Production Deployment](./production-deployment.md)

---

[Back to Documentation](../README.md)
