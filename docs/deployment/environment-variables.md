# Environment Variables

## Required Variables

The credentials below have no defaults. With the `dev` profile the application refuses to start, naming the variable,
if one is missing or blank (unit-tested). `docker-compose.dev.yml` declares them required (`${VAR:?}`), so
`docker compose -f docker-compose.yml -f docker-compose.dev.yml` is expected to stop with an error naming the variable.
Generate each one (for example `openssl rand -hex 32`) and keep it in the untracked `.env`; never commit it.

| Variable | Description | Example |
|----------|-------------|---------|
| `DB_NAME` | Database name | `almanara_edms_dev` |
| `DB_USER` | Database user | `almanara` |
| `DB_PASSWORD` | Database password (no default) | *generated* |
| `REDIS_PASSWORD` | Redis password (no default); must equal the one in `secrets/redis-auth.conf` (below) | *generated* |
| `RABBITMQ_USER` | RabbitMQ username (no default, never `guest`) | `edms` |
| `RABBITMQ_PASSWORD` | RabbitMQ password (no default) | *generated* |
| `JWT_SECRET` | JWT signing secret (min 32 chars) | *generated* |

## Optional Variables

| Variable | Description | Default |
|----------|-------------|---------|
| `DB_HOST` | Database host | `localhost` |
| `DB_PORT` | Database port | `5432` |
| `REDIS_HOST` | Redis host | `localhost` |
| `REDIS_PORT` | Redis port | `6379` |
| `SECURITY_REDIS_HOST` | Host of the access-token blacklist's own Redis, run with `maxmemory-policy noeviction` (S1, [go-live-security-requirements.md](go-live-security-requirements.md)). **Required by the prod profile** (no fallback); the compose files set `redis-security`. The prod profile also refuses a host:port equal to the cache Redis (`SECURITY_REDIS_NOT_DEDICATED`). TLS and ACL users are not supported. Other profiles fall back to `REDIS_HOST` | `redis-security` in compose |
| `SECURITY_REDIS_PORT` | Port of that Redis; required by the prod profile | `6379` in compose |
| `RABBITMQ_HOST` | RabbitMQ host | `localhost` |
| `RABBITMQ_PORT` | RabbitMQ port | `5672` |
| `SPRING_PROFILES_ACTIVE` | Spring profile | `dev` |
| `API_DOCS_ENABLED` | Serve Swagger UI and `/v3/api-docs`; set `true` only for a local run. No compose file passes it, and the `prod` profile ignores it | `false` |

## Redis Password File (dev compose)

The dev compose Redis reads its password from `secrets/redis-auth.conf` (git-ignored), mounted read-only, so the
password is not on the Redis command line. The file holds one line, with the same value as `REDIS_PASSWORD`:

```text
requirepass <the REDIS_PASSWORD value>
```

- Use a value without spaces or quotes (a hex string as above).
- Linux host: `mkdir -m 700 secrets`, then create the file with mode `644`: the directory keeps other host users out,
  and the container's `redis` user must be able to read the file.
- By design, a missing file stops Redis from starting (`create_host_path: false`), and a file that does not match
  `REDIS_PASSWORD` fails the Redis healthcheck, so the app (which waits for a healthy Redis) does not start.
- **Not yet verified in a running environment:** the file mount and its permissions, Redis enforcing the password, and
  the healthcheck. Only the configuration has been checked (ComposeCredentialsTest). Verify after the first start:
  every service healthy, and `redis-cli ping` without a password answers `NOAUTH`.
- Existing data volumes keep the credentials they were created with: `POSTGRES_PASSWORD` and
  `RABBITMQ_DEFAULT_USER`/`RABBITMQ_DEFAULT_PASS` only apply to an empty volume, so set `DB_PASSWORD` to the existing
  database password and create the RabbitMQ user in the existing broker before switching (an operator task).

## Production

Production uses the standalone `docker-compose.prod.yml` with `--env-file .env.prod`; start from the tracked template
`.env.prod.example`. Every credential is required (`${VAR:?}`), and Compose stops with an error naming any missing one.
No `env_file` and no development default is involved. Both Redis servers read `requirepass` from
`secrets/redis-auth.conf`, which must match `REDIS_PASSWORD`. Production-only variables:

| Variable | Description |
|----------|-------------|
| `EDMS_IMAGE_TAG` | Image tag of the release (e.g. `1.0.0`) |
| `GIT_COMMIT` | Commit built into the image (`git rev-parse HEAD`); optional |
| `EDMS_DOMAIN` | Public host name; Caddy obtains its TLS certificate |
| `ACME_EMAIL` | Contact address for the certificate authority |
| `FRONTEND_URL` | Base URL of the web front end; password reset links point to `<FRONTEND_URL>/reset-password` (required) |
| `TRUSTED_PROXY_REGEX` | Optional. Regex of the only peer whose `X-Forwarded-*` headers are trusted; default `172\.30\.0\.10` (the proxy's fixed Compose address) |
| `BOOTSTRAP_ADMIN_USERNAME`, `BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_PASSWORD` | First start only: create the first administrator when no user exists (password at least 12 characters). Remove them after the first login |

## Registration and bootstrap

| Variable | Description | Default |
|----------|-------------|---------|
| `REGISTRATION_ENABLED` | Allow `POST /api/v1/auth/register` to create the first administrator while no user exists. The prod profile forces `false` | `false` (dev profile: `true`) |
| `APP_SECURITY_BOOTSTRAP_ADMIN_FULL_NAME` | Display name of the bootstrap administrator (the prod Compose file maps `BOOTSTRAP_ADMIN_*` to the `APP_SECURITY_BOOTSTRAP_ADMIN_*` names Spring reads) | empty |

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
| `GRAPH_BOUNCE_EMAIL` | Mailbox that receives delivery reports (required in production) | `bounces@almanara.com` |

## Example `.env` File

```properties
# Database
DB_NAME=almanara_edms_dev
DB_USER=almanara
DB_PASSWORD=<generated>

# Redis (same value as in secrets/redis-auth.conf)
REDIS_PASSWORD=<generated>

# RabbitMQ
RABBITMQ_USER=edms
RABBITMQ_PASSWORD=<generated>

# JWT
JWT_SECRET=<generated, at least 32 characters>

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
