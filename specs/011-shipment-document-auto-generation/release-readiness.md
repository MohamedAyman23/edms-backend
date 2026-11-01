# Spec 011 - release readiness: gate criteria, OPDB-1 handoff, external verification

Written for: the owner, who is also the database operator, and the engineer who runs the remaining gates. State as of
2026-10-21, HEAD `5f54fab`, build-input fingerprint `f5151217...da203`. Decisions: `decisions.md` 28. Evidence:
`evidence.md` EV-R20-*. Scripts and logs: `D:\AlmanaraEDMS\spec011-evidence\` (outside the repository). Nothing here
passes a gate.

## 1. OPDB-1 operator handoff (owner action)

**Why:** the release starts a V1-V32 build on databases whose real Flyway state, permission rows and role names the
repository cannot see. A database with an earlier draft of V29-V32, with the parked V33, or with runtime-edited
permissions would fail at start or change who can do what. Only a named operator on each real database can show this.

**What to run:** `opdb1/RUN-SHEET.md` section 3, once per in-scope database: production; each staging/UAT database a
v1 build will start against (or "none exists"); `almanara_edms_dev` if it is in scope. The script is read-only, one
transaction rolled back, session forced read-only; it was validated on a disposable database (EV-R20-17).

**What to return per database (no credentials, no host names):** the output file unchanged, and these four lines:

```text
Environment: <label>
Checked at: <the checked_at value printed by the script>
Operator: <full name>
Statement: read-only transaction, rolled back, no other command run
```

**How it is reconciled:** `spec011-evidence/tools/opdb1_reconcile.py <repo> <file>` applies the rules of
`operator-handoff-db-status.md` ("How the owner reads the result" and the B tables) and prints CLEAR / BLOCKS / OWNER /
REVIEW / INVALID per check (exit 0 / 2 / 1). It was tested on the validation output (all CLEAR) and on six tampered
copies (wrong V31 checksum, V33 table, missing final line, an ERROR line: BLOCKS or INVALID; 270 permissions, a B7
user losing an authority: OWNER). Expected V29-V32 checksums re-confirmed against the final source (EV-R20-18):
29 `281951637`, 30 `880418493`, 31 `-936161935`, 32 `-1832639599`. A BLOCKS result stops the release; an OWNER result
needs the owner's written decision before G-RELEASE; B2 is always read by a person.

## 2. Gate criteria (objective; each is pass only if every line holds)

### G-RELEASE (execution-plan section 10)
| # | Criterion | Check | State now |
|---|---|---|---|
| 1 | Every in-scope database has a returned OPDB-1 file, reconciled with no BLOCKS and every OWNER item decided in writing | `opdb1_reconcile.py` per file; `EV-OPDB-*` / `EV-DEV-*` rows | met (seventeenth session): in scope = DEV only by the owner's inventory (PROD no, STAGING/UAT none exists; decisions 30 ENV-D1/D2); DEV EV-DEV-2, EV-DEV-5 re-reconciled CLEAR, B2 reachable (EV-R21-3). Any database created later needs its own run before a v1 build starts on it |
| 2 | Tasks accepted on the final source: a delegated acceptance record (AP-1) on fingerprint `f5151217...` resting on the full regression and an independent review of every change | `evidence.md` sixteenth-session delegated acceptance record | met (EV-R20-22 review, record written) |
| 3 | Full `mvn test` with the IT environment green; every class tests>0, skipped=0; report list equals the frozen inventory | EV-R20-11 (279 / 2678), EV-R20-12 parked separately (O1) | met on the working tree |
| 4 | `git diff --check` clean; blob-ID manifest recorded (src/**, `pom.xml`, three compose files; O2) | `gate_pcdry.sh` step 2 writes `M-worktree.txt` | met: `pcdry-gate/M-worktree.txt` (EV-R21-4) |
| 5 | Records agree with the verified state; no open decision marked release-blocking | review R22 (EV-R20-22) and its corrections; decisions 28 | met; E2E-D14 residuals and E2E-D11 are owner items, not marked release-blocking |
| 6 | BR-033/BR-015 hunks, `EDMS-BUG-AUDIT.md`, specs 004/006/009/010, `.claude/` untouched and unstaged | 42 of 43 protected-file hashes equal; `pom.xml` differs only by the authorized F2 dependency (E2E-D11); nothing staged | met |
| 7 | BR-040(b) and production `lock_timeout` still deferred | not changed | met |
| 8 | `spring.flyway.target=32` only in `application.properties`, no override in profiles or compose; V33 untracked | grep; `git ls-files` | met |

### PC-DRY (13.6, 13.10, 13.11) - `gate_pcdry.sh <repo> <out> GATE`, only after G-RELEASE
Pass when the script ends with `PC-DRY GATE: PASS`: infrastructure precheck (no `edms-it-*`, ports 55432/56379/55672
closed, `DB_*`/`SPRING_*` unset); X frozen (15 paths, blob IDs equal `tools/X.frozen`); copy assembled from
`git archive HEAD` + C-A `pom.xml` + every group's planned content; blob-ID manifest of the copy == working-tree
manifest minus X; frozen inventory of the copy; LibreOffice image ID and `soffice --version` recorded; one `mvn -o
test` from an empty `target/` on fresh containers: exit 0, 0 bad reports, `edms_it` max version 32, 0 V33 rows, dev
database never mentioned; report list == inventory, every report newer than the run start. A failure is a new task
and reopens G-RELEASE (13.10 item 2). The same script run before G-RELEASE is labelled REHEARSAL (EV-R20-19).

### B02-D5 (b)(ii) - immediately before each commit
`git diff --cached` shows exactly the group's listed paths and hunks; no BR-033 / BR-015 hunk of `BUG-REGISTRY.md` or
`SECURITY-HANDOFF.md` is staged (C-B: `BUG-REGISTRY.md` @68, `SECURITY-HANDOFF.md` @127 stay unstaged); `README.md` for C-8 from `preF`; `runs/`, any
secret or generated file is absent; the index compiles (`git checkout-index -a --prefix=<scratch>/` exports the staged content without touching the
working tree or writing objects; then `mvn -o -DskipTests test-compile` there). (a) passed: EV-R20-21 (states C-0..C-11 on HEAD's `pom.xml`).

### COMMIT-GATE
PC-DRY passed; B02-D5 passed for the group; the owner's explicit authorization naming the group and its exact file
list. Order: C-0, C-1, C-2, C-3, C-4b, C-4, C-9, C-5, C-6, C-10, C-11, C-8, C-12 (from `spec011-evidence/preF/docs`),
C-13 (working tree). C-A is committed; C-B is the owner's own; C-7 and the never-list are never committed.

### PC-VERIFY (13.7) - after the last commit
Needs the owner's approval of two stated operations: (1) `git worktree add --detach D:\AlmanaraEDMS\spec011-evidence\pcv
<final SHA>` (writes metadata under `.git/worktrees/`; the main tree is untouched; no `--force`, no `prune`), (2) its
removal with `git worktree remove D:\AlmanaraEDMS\spec011-evidence\pcv`. Pass: every group SHA `test-compile` exit 0;
at the final SHA the frozen inventory, one full `mvn -o test` with the IT environment, the named v1 PostgreSQL classes,
Flyway max 32, and the 13.1 identity: `git ls-tree -r <SHA> -- src pom.xml docker-compose*.yml` == the G-RELEASE
manifest minus X, every X path absent from the SHA.

## 3. Commit authorization still required (owner)
Per the 2026-10-21 instruction, staging and committing need a separate explicit authorization. Requested, once
PC-DRY passes: "Commit C-0 ... C-13 as listed in `commit-plan/commit-groups.md`, each after its B02-D5(b)(ii) check", or
one group at a time. Coverage of the plan: of the 305 changed paths (`git status --porcelain -uall`; 85 modified, 220
untracked), 258 are named by a commit group, 15 by C-7 and 32 by the never-list (the 24 protected paths listed before
and the 8 `archive/` files that execution-plan section 11 excludes from this work) (`tools/plan_coverage.py`,
EV-R20-18; reconciliation EV-R21-6, decisions 30 CP-1a); the 10 `e2e/tools/*.py` are ignored files outside the 305 and
are added by explicit `git add -f <path>`.

## 4. External and production verification still required
Mocks, the S3 mock and dummy Graph values prove none of these. Each needs non-production (sandbox) credentials or
infrastructure access and the owner's authorization; the evidence expected is named.

| Area | What is unverified | Required verification | Evidence expected |
|---|---|---|---|
| Microsoft Graph e-mail | real token acquisition, `sendMail` as `GRAPH_SENDER_EMAIL`, bounce mailbox, attachment size limits | sandbox tenant app registration with `Mail.Send` (application) scoped by an application access policy to the sender mailbox; send one document e-mail to a controlled test mailbox; trigger one bounce | delivery record in the test mailbox, the application log line, the `email_messages` row status |
| Cloudflare R2 | real bucket, credentials, path-style endpoint, presigned URL host and expiry, HEAD on a missing key (`NoSuchKey` vs 404, R20-2) | a test bucket and API token with object read/write on it only; upload, download, presigned GET from a browser, HEAD on a missing key, delete | request log and HTTP results; bucket listing before/after |
| Deployment image | runs as root (no `USER` in `Dockerfile.prod`); floating base tags (`maven:3.9-...`, `eclipse-temurin:21-jre-jammy`) | owner choice: add a non-root user and pin base images by digest (a build-input change: reruns the regression and Docker run) | image `USER`, pinned digests, rebuilt run |
| Network and TLS | the app speaks plain HTTP; `docker-compose.prod.yml` publishes `8080` on all interfaces; `server.forward-headers-strategy=none` | TLS at a reverse proxy or Cloudflare; bind the app port to the proxy only; set `forward-headers-strategy=native` behind a trusted proxy, otherwise all clients share one IP for the login rate limit and the audit IP | proxy config, port scan, one audit row with the real client IP |
| Configuration and secrets | `.env.prod` never read or tested; `CORS_ALLOWED_ORIGINS` defaults to `http://localhost:3000`; `JWT_SECRET` strength | owner reviews `.env.prod` against `docs/deployment/environment-variables.md` (not pasted into chat); secret storage outside Git | owner statement |
| Monitoring | `/actuator/prometheus` needs a JWT with `SYSTEM_METRICS_READ`; access tokens live 30 minutes | owner decision on scraping (E2E-D11): token refresh in the scraper, or a network-restricted metrics port | scraper config, one successful scrape |
| Backup and restore | no down migrations; never exercised | `pg_dump` of production (or a copy) restored into an isolated instance, app started read-only against it; R2 versioning or lifecycle checked; RPO/RTO stated | restore log, row counts compared, recovery time |
| Production infrastructure | multi-instance (the bulk limiter is per instance), load, firewall, RabbitMQ/Redis persistence | owner's infrastructure review | review record |

### 4.1 Classification (seventeenth session, owner inventory: no production, staging or UAT exists; decisions 30)
Checked against the source on fingerprint `f5151217...da203`: `Dockerfile.prod` has no `USER` and uses
`maven:3.9-eclipse-temurin-21-alpine` / `eclipse-temurin:21-jre-jammy` by tag; `docker-compose.prod.yml` publishes
`"8080:8080"`; `application.properties` has `server.forward-headers-strategy=none`; `application-prod.properties` reads
`CORS_ALLOWED_ORIGINS` with no default.

| Item | Class | Basis |
|---|---|---|
| `/actuator/prometheus` exists, needs `SYSTEM_METRICS_READ` | verified locally | EV-R20-16 (F2) |
| Backup and restore of a PostgreSQL 16 dump | verified locally (DEV only) | EV-DEV-3, EV-DEV-5; says nothing about the eventual target |
| Graph e-mail, R2 storage | future external prerequisite (sandbox tenant / test bucket and the owner's authorization) | mocks only |
| OPDB-1 on any future production/staging/UAT database | future external prerequisite, mandatory before the first v1 start on it | RUN-SHEET section 1 |
| TLS, reverse proxy, port binding, `forward-headers-strategy` | future external prerequisite; the setting is an owner decision tied to the chosen proxy (`native` only behind a trusted proxy) | no infrastructure exists |
| `.env.prod` review, secret storage, `CORS_ALLOWED_ORIGINS` | future external prerequisite (owner) | file never read by engineering |
| Backup/restore and RPO/RTO in the target, R2 versioning | future external prerequisite | no target exists |
| Multi-instance limits, load, firewall, broker/cache persistence | future external prerequisite (owner review) | no target exists |
| Non-root image user, base images pinned by digest | optional hardening, owner decision; a build-input change (voids the fingerprint, reruns the regression and Docker run) | `Dockerfile.prod` |
| Scraper token handling | owner decision (E2E-D11) | 30-minute access tokens |

Mandatory release gates for the v1 code are only those of section 2 (OPDB-1 met, G-RELEASE, PC-DRY, B02-D5(b)(ii),
COMMIT-GATE, PC-VERIFY). A production deployment is a separate, later milestone whose prerequisites are the
future-external rows above; none of them is claimed.

## 5. Readiness verdict
**Not production-ready yet.** The tested surface has no open verified defect (EV-R20-11..16). Release waits on OPDB-1,
then G-RELEASE, PC-DRY, the commits and PC-VERIFY; section 4 is unverified and partly needs owner decisions.

Seventeenth session: OPDB-1 met for the owner's inventory (DEV only). Production readiness cannot be shown at all
while no production infrastructure exists (4.1); the v1 code release can still close through the section 2 gates.

## 6. Status update (2026-10-31, appended; decisions §32)

Sections 1-5 are kept as written; the header's HEAD `5f54fab` is historical (roadmap F2). Current baseline: `main` at
`8e7209c`. The section 2 gates were met and PC-VERIFY passed at `a135ff9` (`execution-plan.md` §24.9, §25). The v1 code
release gates and Go-Live are different things: **Spec 011 closure does not depend on the Go-Live blockers below, and
none of them is claimed as met.**

### 6.1 Go-Live blockers (owner classification, 2026-10-31; policy, not implementation authorization)
| ID | Blocker | Current state (source, EV-REC-5/-6) | Required before Go-Live |
|---|---|---|---|
| SEC-01 | Actuator and monitoring access | `/actuator/health` anonymous on 8080; `/actuator/prometheus` and `/actuator/info` gated only by the company-level `SYSTEM_METRICS_READ` (seeded to `ADMINISTRATOR`); no network restriction; prod overlay publishes 8080 | full securing of the existing endpoints: Platform Admin only (not Tenant Admin, Company Admin or ordinary users), least privilege, network restriction; no invented temporary role, no weakened control; a compatible remediation plan under separate authorization. Not deferred because PO-1 is unbuilt |
| GF-01 | Government File name validation and orphan upload | original file name stored without validation; storage upload happens inside the database transaction, so a rollback leaves an orphan object (E2E-D14 #2) | validation and no orphan objects |
| GF-02 | Shipment Permanent Purge vs. Government File retention | `Shipment.governmentFiles` is `cascade = ALL, orphanRemoval = true`; the shipment purge guard ignores government files (INFERENCE: rows removed with the shipment) | files retained until legal/contractual retention expires; references, audit and retention history survive independently of the Shipment |
| GF-03 | Concurrent rename/delete | no specific concurrency control found in these methods | safe concurrent behaviour |
| GF-04 | Soft Delete and individual Permanent Purge retention | soft delete and purge both delete the R2 object, with no retention check | Soft Delete only marks the record inactive and keeps the R2 object; physical deletion needs retention expiry and authorized clearance |

The section 4 and 4.1 prerequisites (Graph, R2, image, TLS/network, secrets, backup, infrastructure) remain
UNVERIFIED-ENV and also precede Go-Live. Owner-confirmed, not independently verified: the historical R2 key is revoked
and the repository is private (REC-D12). Release and deployment stay unauthorized; Phase 4 stays BLOCKED.

## 7. Go-Live blocker status update (2026-10-31, appended; decisions §35)

Section 6 is kept as written. Under the owner's Go-Live Remediation & Verification Authorization of 2026-10-31 the
blockers of §6.1 were remediated in the working tree (uncommitted; base `8e7209c`) and verified (`evidence.md`
EV-GL-1..EV-GL-10; full suite 2848 run, 0 failed, 0 skipped).

| ID | Original blocker | Remediation | Verification | Status |
|---|---|---|---|---|
| SEC-01 | actuator reachable on 8080: health anonymous, metrics/info by company `SYSTEM_METRICS_READ`, no network restriction | all actuator paths denied to every company user; only status-only health, anonymous, loopback peer only; exposure `health` only (REC-D28) | unit matrix, real HTTP incl. a real non-loopback connection, DEV compose topology (EV-GL-1..5) | CLOSED |
| GF-01 | unvalidated names; orphan object on rollback | name validation before storage; object deleted on rollback (REC-D29) | real PostgreSQL failure after upload, store failure, name matrix (EV-GL-6, -7) | CLOSED |
| GF-02 | shipment purge cascades government files | shipment purge refused while any file exists, under the shipment row lock; JPA cascade removed (REC-D30) | real DB, incl. upload/purge race (EV-GL-6) | CLOSED (DB FK cascade remains, EV-GL-10 e) |
| GF-03 | no concurrency control on rename/delete | file row lock on rename, delete, purge (REC-D31) | forced overlap on real DB row locks (EV-GL-6) | CLOSED |
| GF-04 | soft delete and purge delete the object; no retention check | soft delete keeps the object; purge needs soft-deleted + `SHIPMENT_PURGE` + expired retention; unset period = no purge (REC-D32) | EV-GL-6, -7 | CLOSED (owner confirmation of clearance interpretation and retention period requested) |

Remaining before Go-Live, unchanged and **not** claimed as met: the §4 and §4.1 prerequisites (UNVERIFIED-ENV),
including real Cloudflare R2 behaviour (the GF flows were verified against the local-file-system store), production
host and network, secrets and backup. Owner-side items: commit of this work, setting
`GOVERNMENT_FILE_RETENTION_PERIOD` when a purge is wanted, and acceptance of REC-D28 (no metrics scrape until a
Platform Admin path exists). Spec 011 formal closure stays an owner decision (REC-D27); Phase 4 stays BLOCKED;
release and deployment stay unauthorized.

## 8. Final Go-Live remediation (2026-10-31, appended; decisions §36)

Section 7 is kept as written; this section supersedes its GF-02 and GF-04 rows and its retention-period owner item.

| ID | Change | Verification | Status |
|---|---|---|---|
| System role | immutable `roles.system_key` (V35); protection and bootstrap by key; display name editable (REC-D35) | V35 on disposable PostgreSQL, unit, real HTTP (EV-FGL-1..3) | IMPLEMENTED |
| `SHIPMENT_PURGE` | system role only, on every role path and HR onboarding (REC-D36) | EV-FGL-1..3 | IMPLEMENTED; deployed data UNKNOWN (REC-D37) |
| GF-02 | Shipment purge removes all files in one transaction; objects after commit (REC-D38) | EV-FGL-4, -5 | CLOSED (new policy) |
| GF-04 | no retention gate; setting removed (REC-D39) | EV-FGL-4, -6 | CLOSED (new policy) |
| Storage cleanup | durable, retried, idempotent records (V36, REC-D40); audit (REC-D41) | EV-FGL-4..6 | IMPLEMENTED |

New prerequisites before deploying V35/V36: confirm (authorized read-only query in REC-D37) that no custom role holds
`SHIPMENT_PURGE`, or accept that V35 will stop and name them; monitor open rows of `government_file_storage_cleanups`.
Unchanged and **not** claimed as met: §4 and §4.1 (UNVERIFIED-ENV), including real Cloudflare R2, production host and
network, secrets and backup. Spec 011 formal closure stays an owner decision (REC-D27); Phase 4 stays BLOCKED; release
and deployment stay unauthorized.
