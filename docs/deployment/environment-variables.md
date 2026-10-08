# Environment Variables

## Required Variables

| Variable | Description | Example |
|----------|-------------|---------|
| `DB_NAME` | Database name | `almanara_edms_dev` |
| `DB_USER` | Database user | `almanara` |
| `DB_PASSWORD` | Database password | `almanara` |
| `JWT_SECRET` | JWT signing secret (min 32 chars) | `change-me-in-production-please-32bytes-min` |

## Optional Variables

| Variable | Description | Default |
|----------|-------------|---------|
| `DB_HOST` | Database host | `localhost` |
| `DB_PORT` | Database port | `5432` |
| `REDIS_HOST` | Redis host | `localhost` |
| `REDIS_PORT` | Redis port | `6379` |
| `RABBITMQ_HOST` | RabbitMQ host | `localhost` |
| `RABBITMQ_PORT` | RabbitMQ port | `5672` |
| `RABBITMQ_USER` | RabbitMQ username | `guest` |
| `RABBITMQ_PASSWORD` | RabbitMQ password | `guest` |
| `SPRING_PROFILES_ACTIVE` | Spring profile | `dev` |

## R2 Storage Variables

All four are required and have no defaults: the application refuses to start if any is missing or blank.
Never commit real values; keep them in an untracked `.env` or your secret manager.

| Variable | Description | Example |
|----------|-------------|---------|
| `R2_ENDPOINT` | R2 endpoint URL | `https://account.r2.cloudflarestorage.com` |
| `R2_ACCESS_KEY` | R2 access key | `your-access-key` |
| `R2_SECRET_KEY` | R2 secret key | `your-secret-key` |
| `R2_BUCKET` | R2 bucket name | `almanara-documents` |

## Microsoft Graph Variables

| Variable | Description | Example |
|----------|-------------|---------|
| `GRAPH_TENANT_ID` | Azure tenant ID | `your-tenant-id` |
| `GRAPH_CLIENT_ID` | Azure client ID | `your-client-id` |
| `GRAPH_CLIENT_SECRET` | Azure client secret | `your-client-secret` |
| `GRAPH_SENDER_EMAIL` | Default sender email | `notifications@almanara.com` |

## Example `.env` File

```properties
# Database
DB_NAME=almanara_edms_dev
DB_USER=almanara
DB_PASSWORD=almanara

# JWT
JWT_SECRET=change-me-in-production-please-32bytes-min

# R2 Storage
R2_ENDPOINT=https://your-account.r2.cloudflarestorage.com
R2_ACCESS_KEY=your-access-key
R2_SECRET_KEY=your-secret-key
R2_BUCKET=almanara-documents

# Microsoft Graph
GRAPH_TENANT_ID=your-tenant-id
GRAPH_CLIENT_ID=your-client-id
GRAPH_CLIENT_SECRET=your-client-secret
GRAPH_SENDER_EMAIL=notifications@almanara.com
```

## CORS Configuration

| Variable | Description | Default |
|----------|-------------|---------|
| `CORS_ALLOWED_ORIGINS` | Comma-separated allowed origins | `http://localhost:3000` |

---

[Back to Deployment README](./README.md)
