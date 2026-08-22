# Raabit Trade Deployment Guide

## Overview

The Raabit Trade EDMS is deployed using **Docker Compose** with separate configurations for development and production environments.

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
mvn clean package

# Start all services
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d

# Watch logs
docker compose -f docker-compose.yml -f docker-compose.dev.yml logs -f app