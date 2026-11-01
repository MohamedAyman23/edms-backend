# Go-Live security requirements (Phase 1: S1, S3, S6)

Audience: the operator who deploys Almanara EDMS (single tenant) and the owner who approves the deployment. Written
2026-10-31 with the Phase 1 remediation (`specs/011-shipment-document-auto-generation/decisions.md` §38). Nothing here
has been run on a server: no production, staging or UAT environment exists yet.

## 1. The access-token blacklist has its own Redis (S1)

**What changed.** When a user logs out, the access token's id (jti) is blacklisted until the token would expire
(at most 30 minutes). That blacklist used to share one Redis with the application caches, which run with
`maxmemory-policy allkeys-lru`: under memory pressure Redis could evict a blacklist entry, and the logged-out token
would be accepted again. The blacklist now lives in a separate Redis (`app.security.redis.*`). The caches,
the login throttle counters and everything else stay on the cache Redis.

**Deployment requirements.**
- A separate Redis instance (not a separate database number: `maxmemory` and the eviction policy apply to the whole
  instance) with `maxmemory-policy noeviction` and persistence (`appendonly yes`), so a restart does not forget
  blacklisted tokens. The compose files define it as `redis-security` (64 MB, not published on the host).
- `SECURITY_REDIS_HOST` and `SECURITY_REDIS_PORT` are required by the prod profile; it has no fallback to the cache
  Redis, so a production start without them fails instead of silently sharing the evicting instance.
- Supported configuration: the application connects with host, port, an optional password
  (`app.security.redis.password`; password-only AUTH, no ACL username), database and timeout. The connection is
  plaintext: no TLS, no ACL user. The prod profile defines no password property for it; an operator may set
  `app.security.redis.password`, e.g. through the environment variable `APP_SECURITY_REDIS_PASSWORD` (Spring Boot's
  standard relaxed binding; not verified by a test). The instance must therefore be reachable only on the
  application's private network. Compatibility with managed Redis services (which often require TLS/ACL or disable
  `CONFIG`) is not verified. In DEV it uses the same password file as the cache Redis.
  *Corrected 2026-11-01: an earlier version of this section said to give the instance TLS; the application does not
  support TLS for it.*
- The prod profile sets `app.security.redis.require-dedicated=true`. `SecurityRedisEndpointCheck` then fails startup
  with `SECURITY_REDIS_NOT_DEDICATED` when the security `host:port` equals the cache Redis `host:port` (`localhost`,
  `127.0.0.1` and `::1` are treated as one name; the database index is ignored, so a different database on the same
  instance is refused), or when `spring.data.redis.url`, sentinel or cluster settings are used (not comparable, fail
  closed). Limitation: it compares configured names only; two names that resolve to the same instance (a DNS alias,
  another IP) are not detected, so keeping the instances physically separate is an operational requirement. There is
  still no fallback to the cache Redis in prod (unchanged).
- At startup the application asks the instance for its policy. `SECURITY_REDIS_EVICTION_POLICY policy=<x>` at ERROR
  means the instance may evict: fix it before go-live. `policy=UNKNOWN` at WARN means the policy could not be read
  (some managed Redis services disable `CONFIG`): the operator must confirm `noeviction` with the provider. This
  eviction-policy check still only logs; making it fail startup in prod is an owner decision.

**Behaviour (fail closed, unchanged).** Security Redis unreachable: every authenticated request answers 503; login and
refresh still work (they do not read the blacklist); logout revokes the refresh family and answers 503. Security
Redis full: existing entries are kept; a new logout is refused with 503 instead of evicting anything. Size estimate:
one entry is about 100 bytes, so 64 MB holds several hundred thousand logouts per 30 minutes (ESTIMATE).

## 2. First administrator: bootstrap before exposure (S3)

**The rule (unchanged).** While the `users` table is empty, `POST /api/v1/auth/register` is open to anyone and the first
registration becomes the `ADMINISTRATOR`; afterwards it answers 403. An empty database that is reachable from a
network can therefore be taken over by whoever registers first. At startup on an empty database the application logs
`BOOTSTRAP_REGISTRATION_OPEN` at WARN.

*Corrected 2026-11-01: the earlier procedure relied on the host firewall; Docker-published ports bypass UFW/host
INPUT rules, so that step did not restrict access.* The `BOOTSTRAP_REGISTRATION_OPEN` warning is only a log line, not an
access control.

**Port publication.** `docker-compose.yml` and `docker-compose.prod.yml` publish the app as `"8080:8080"` on all
interfaces (asserted by the tripwire test `ComposeAppPortTripwireTest`; a change must revisit this section). Compose
merges `ports` lists, so an overlay cannot narrow that mapping except with `!override` (Docker Compose 2.24.4 or
later).

**Restriction options for the bootstrap window (one is required):**
- (a) A network or cloud firewall / security group in front of the host that blocks inbound 8080 from everywhere.
- (b) A local, uncommitted bootstrap overlay that replaces the app ports with `ports: !override ["127.0.0.1:8080:8080"]`.
  Check it with `docker compose ... config` (shows only 127.0.0.1) and, after the start, with
  `docker compose port app 8080` / `docker ps` (shows 127.0.0.1:8080).
- (c) A `DOCKER-USER` iptables rule dropping inbound 8080 on the external interface.

**Procedure, in this order, for every new empty database** (first installation, a restore of an empty schema, every
reset of a test or performance environment):
1. Restrict external access (one of a-c) and confirm from a machine outside the host that `http://<host>:8080` does
   not connect. This external probe is the deciding check.
2. Start the application.
3. Confirm the `BOOTSTRAP_REGISTRATION_OPEN` line.
4. Register the first Administrator over loopback, with the password typed at a prompt rather than written into a
   file or the shell history:
   ```sh
   read -rs ADMIN_PASSWORD
   curl -sS -X POST http://127.0.0.1:8080/api/v1/auth/register -H 'Content-Type: application/json' \
     -d "{\"username\":\"<admin>\",\"email\":\"<admin email>\",\"password\":\"$ADMIN_PASSWORD\",\"fullName\":\"<name>\"}"
   unset ADMIN_PASSWORD
   ```
   Expect HTTP 201.
5. Verify a second registration answers 403 (and that the administrator can log in).
6. Only then expose the intended route (proxy or firewall change; remove the bootstrap overlay if one was used) and
   repeat the external check for the intended path.

Not implemented, owner decision: restricting registration to a loopback caller or to a one-time bootstrap token. Both
change the API's behaviour (a remote setup page, if one exists, would stop working), so they were not decided here.
Binding the app to 127.0.0.1 in prod behind the proxy is a separate proposed technical change, tied to §3 (proxy
topology); it is not made.

## 3. Login throttling and client IPs behind a proxy (S6)

**Current state (unchanged on purpose).** `server.forward-headers-strategy=none`: the client IP is the TCP peer.
`X-Forwarded-For` and similar headers are never trusted, so no client can fake its IP to escape the login limits or
to appear as loopback (SEC-01 serves the health check to loopback peers only).

**Consequence behind a reverse proxy.** Every request then comes from the proxy's address, so:
- the per-IP login limit (100 attempts per 15 minutes) applies to all users together; a morning login peak or one
  attacker can lock everyone out of login for up to 15 minutes. The per-username limits (5 per username and IP, 20
  per username) still apply;
- audit rows record the proxy's IP instead of the client's;
- an external load balancer's health probe of `/actuator/health` gets 403 (not loopback): probe the TCP port or rely
  on the container healthcheck.

**Before go-live behind a proxy (blocked until the topology is known and verified):**
1. The owner names the proxy (product, addresses, whether it overwrites or appends `X-Forwarded-For`).
2. Then, and only then: `server.forward-headers-strategy=native` with `server.tomcat.remoteip.internal-proxies` set to
   exactly the proxy's addresses, the proxy configured to **overwrite** the forwarded headers, and the application
   port reachable from the proxy only.
3. Re-verify SEC-01 with forwarded headers enabled: a request through the proxy with `X-Forwarded-For: 127.0.0.1` must
   not reach the health endpoint as loopback, and a direct request from outside must not be possible at all.
4. Verify one audit row with the real client IP and one rejected spoof attempt.

Raising the per-IP limit instead is a security-policy decision (owner), not a fix.

## 4. Container stop grace period (F7)

The application needs up to about 75 s to shut down cleanly (runbook §7). The compose files give the app container
`stop_grace_period: 90s`. Any other deployment (systemd, Kubernetes, a PaaS) must grant the same, or SIGKILL
interrupts uploads, generations and storage cleanups (they recover, but users see failures).

## API exposure of storage identifiers (F6, recorded 2026-11-01)

Unchanged response fields that carry storage identifiers or URLs: `GeneratedDocumentResponse.storageKey`,
`TemplateVersionResponse.storageKey` and `originalStorageKey`, `SignatureResponse.storageKey` (and `imageUrl`),
`GovernmentFileResponse.downloadUrl` (presigned, 1 h, `GovernmentFileService`), and
`GET /api/v1/documents/{id}/presigned-url` (`DOCUMENT_DOWNLOAD`, default 300 s, maximum
`app.document.presigned-url.max-seconds` 3600).

A storage key is an object identifier, not a credential: reading the object still needs the application's store
credentials or a presigned URL. Presigned URLs are bearer credentials until they expire; clients must treat them as
secrets and not log them. Removing keys from responses is a possible future API contract change for the owner; it is
not done (client compatibility).
