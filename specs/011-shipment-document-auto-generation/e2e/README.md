# Spec 011: disposable Docker run and endpoint tests (Postman/newman)

Written for: an engineer who reruns the end-to-end check. Results and decisions: `../evidence.md` (EV-R19-*, and
EV-R20-* for the run after the E2E-F1..F12 fixes), `../decisions.md` sections 27 and 28, `../execution-plan.md`
sections 23 and 24.

**Never point this at a non-disposable database.** The repository's `docker-compose*.yml` use fixed container names
(`edms-postgres`, ...) and the dev overlay mounts the dev volume `postgres_data_dev` (`almanara_edms_dev`); do not use
them for this test. `e2e-compose.yml` is a separate project (`edms-e2e`) with no container names, host ports on loopback only (the app on
`127.0.0.1:18080`, the S3 mock on `127.0.0.1:19090`), its own anonymous volumes, the prod image (`Dockerfile.prod`) and the prod profile.
`adobe/s3mock` stands in for Cloudflare R2; Microsoft Graph gets dummy values, so no e-mail is ever delivered (the
collection never sends a valid e-mail).

## Files
| Path | Content |
|---|---|
| `edms-e2e.postman_collection.json` | Postman v2.1 collection (2,432 items; the recorded run executed 2,436 requests because polling items repeat; generated, do not edit by hand; `gen.py` also writes `manifest.json`, a by-product that is not kept) |
| `edms-e2e.postman_environment.template.json` | `baseUrl` only; passwords are supplied at run time (`--env-var`), never stored |
| `e2e-compose.yml` | the disposable stack |
| `side-effects.sql` | read-only database checks (one transaction, rolled back) |
| `endpoint-inventory.json` | 395 controller endpoints extracted from the source (`tools/inventory.py`) |
| `files/` | test fixtures: a minimal workbook, a 1x1 PNG, a tiny PDF, a non-workbook |
| `tools/` | generator (`gen.py`, `resources.py`, `flows.py`, `flows_special.py`), `run.sh`, `concurrency.py`, `summ.py`, `findings_map.py`, `report.py` |
| `results/` | the recorded run (EV-R20-16, after the E2E-F1..F13 fixes): endpoint table, newman JUnit, concurrency checks, SQL output, failure-to-finding map (empty: no failure) |

## Run
```sh
# 1. secrets for the stack and the personas: generated locally, kept out of Git
umask 077
printf 'DB_PASSWORD=%s\nRABBITMQ_PASSWORD=%s\nJWT_SECRET=%s\nREPO_DIR=%s\n' \
  "$(openssl rand -hex 24)" "$(openssl rand -hex 24)" "$(openssl rand -hex 48)" "<absolute repository path>" > /tmp/e2e.env
for p in admin none read user; do echo "pw_$p=$(openssl rand -hex 12)Aa1!"; done > /tmp/personas.env
# 2. build and start (fresh database: the collection registers the bootstrap administrator)
docker compose -p edms-e2e --env-file /tmp/e2e.env -f e2e-compose.yml up -d --build --wait --wait-timeout 420
# 3. collection, concurrency checks, database checks
NEWMAN=<path to newman 6.2.1> tools/run.sh final /tmp/personas.env
python -I -B tools/concurrency.py /tmp/personas.env files runs/concurrency.json
docker compose -p edms-e2e --env-file /tmp/e2e.env -f e2e-compose.yml exec -T postgres psql -U edms_e2e -d edms_e2e -v ON_ERROR_STOP=1 < side-effects.sql
python -I -B tools/findings_map.py runs/final.json runs/findings-map.json   # every failure must map to a recorded finding
python -I -B tools/report.py endpoint-inventory.json runs/final.json runs/findings-map.json runs/endpoint-results.md
# 4. remove only this project's containers, network and volumes
docker compose -p edms-e2e --env-file /tmp/e2e.env -f e2e-compose.yml down -v
```
A second run against the same database fails the bootstrap registration (registration closes after the first user);
this was observed during calibration, where the other requests created their own data with a random suffix.
`run.sh` passes the persona passwords on the newman command line: use throwaway passwords on a disposable stack only.
Run Python with `-B` so no bytecode cache lands in this folder.

**The `tools/*.py` files are ignored by the repository's `.gitignore` (`*.py`)** and are committed by name with
`git add -f` (decisions 28 E2E-D15). `runs/` (newman's JSON export holds the persona passwords) must never be committed:
move it out of the repository after a run. In a checkout without the tools only a
manual run works: `newman run edms-e2e.postman_collection.json -e edms-e2e.postman_environment.template.json
--working-dir . --env-var pw_admin=... --env-var pw_none=... --env-var pw_read=... --env-var pw_user=...`;
`run.sh`, regeneration, the concurrency checks and the reports need the tools (decisions 27 E2E-D8).

## What the collection checks
- `00 setup`: health, bootstrap registration (and that it closes), login, three personas (`e2e_none` with no
  permission, `e2e_read` with every seeded `*_READ`, a scoped bulk persona created in `06`).
- `02`-`04`: every protected endpoint anonymously (401), as `e2e_none` (403) and as `e2e_read` (403 or authorized,
  computed from the endpoint's own `@PreAuthorize` expression); request bodies are valid so authorization, not
  validation, decides.
- `05`/`07`: create (400 empty, 400 malformed, 201, 409 duplicate where the service declares one), read (200, 404,
  400 bad id), list (200, 400 unknown sort/filter), update (200, 400, 404), read-only user (403 on a real row),
  delete (204, 404 after), deleted list, purge (204, 404 again) for 40 standard CRUD resources (the other three CRUD controllers, documents, document selections and government files, are covered in `06`).
- `06`: the template chain, shipment defaults, saved selection, custom values, bulk generation (bounds, strict 403 with
  details, item outcomes, asynchronous completion through RabbitMQ, LibreOffice and S3, precedence of item values,
  idempotency, retry-failed), generated documents, numbering, signatures, government files and the other special
  endpoints.
- `08`: refresh-token reuse, logout (access token and refresh family revoked), logout-all.
- `tools/concurrency.py`: publishing a version whose file is missing is refused (E2E-F11); a permanent generation
  failure (a published template whose object the script deletes from the S3 mock), retry-failed and resubmission;
  8 concurrent identical bulk requests; 12 concurrent bulk requests against the limiter.
- E2E-F12 is checked in the server log after the run: the missing template object gives one `File not found` per
  generation attempt and no listener retry (`docker compose -p edms-e2e ... logs --no-color app | grep -c "File not found: templates/"`: two lines per attempt,
  one from the storage service and one `Permanent failure` from the consumer; a bare "File not found" also matches the
  government-file 404 warnings).
