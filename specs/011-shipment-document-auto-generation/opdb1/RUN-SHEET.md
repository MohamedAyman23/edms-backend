# OPDB-1 run sheet (operator)

Written for: the named database operator of each environment. It runs `operator-handoff-db-status.md` sections A and
B1-B7 as one read-only script, `opdb1-readonly.sql` (this folder). Nothing in this procedure writes, migrates or
starts the application. Do not paste credentials, host names or passwords into chat or into the returned file.

## 1. Databases in scope (fill in; one run per row)

| Env label | Database | Present? | Run by | Returned file |
|---|---|---|---|---|
| PROD | production database of v1 | yes / no | | |
| STAGING / UAT | each one that a v1 build will start against | yes / no / none exists | | |
| DEV | `almanara_edms_dev` (container `edms-postgres`, stopped) | yes / no | | |

An environment that does not exist is recorded as "none exists" by the operator; it needs no run.

## 2. Safety checks before each run

1. You are connected to the intended database: the script prints `current_database()` first; stop if it is wrong.
2. Use a role that can only read schema `edms` if one exists; otherwise the application role is acceptable, because
   the session is forced read-only (step 3) and the transaction is `READ ONLY` and rolled back.
3. Never start the application, `docker compose up`, `edms-app`, or any Flyway command against these databases: a
   v1-or-later build starting on them can apply migrations.
4. Run on a quiet period for production if possible; every statement is a plain `SELECT` with a 60 s statement timeout
   and a 2 s lock timeout.

## 3. Command

The password is read from `.pgpass` / `PGPASSFILE` or typed at psql's prompt, never placed on the command line.

Bash (Linux, macOS, Git Bash):

```bash
cd specs/011-shipment-document-auto-generation/opdb1
ENV_LABEL=PROD; OPERATOR="Full Name"
PGOPTIONS='-c default_transaction_read_only=on -c statement_timeout=60s -c lock_timeout=2s' \
psql "host=<host> port=<port> dbname=<database> user=<role> sslmode=require" -X -v ON_ERROR_STOP=1 \
     -v env_label="$ENV_LABEL" -v operator="$OPERATOR" -f opdb1-readonly.sql \
     > "opdb1-$ENV_LABEL-$(date -u +%Y%m%dT%H%MZ).txt" 2>&1; echo "psql exit $?"
```

PowerShell (Windows):

```powershell
cd specs\011-shipment-document-auto-generation\opdb1
$envLabel = 'PROD'; $operator = 'Full Name'
$env:PGOPTIONS = '-c default_transaction_read_only=on -c statement_timeout=60s -c lock_timeout=2s'
psql "host=<host> port=<port> dbname=<database> user=<role> sslmode=require" -X -v ON_ERROR_STOP=1 `
     -v env_label=$envLabel -v operator="$operator" -f opdb1-readonly.sql *> "opdb1-$envLabel-$((Get-Date).ToUniversalTime().ToString('yyyyMMddTHHmmZ')).txt"
"psql exit $LASTEXITCODE"
Remove-Item Env:PGOPTIONS
```

DEV database in the stopped `edms-postgres` container (start only the database container, never `edms-app`; stop it
again afterwards if it was stopped before):

```bash
docker start edms-postgres
docker exec -i -e PGOPTIONS='-c default_transaction_read_only=on -c statement_timeout=60s -c lock_timeout=2s' \
  edms-postgres psql -U "<db user>" -d almanara_edms_dev -X -v ON_ERROR_STOP=1 -v env_label=DEV \
  -v operator="Full Name" -f - < opdb1-readonly.sql > "opdb1-DEV-$(date -u +%Y%m%dT%H%MZ).txt" 2>&1; echo "psql exit $?"
docker stop edms-postgres
```

## 4. What a correct run looks like

- `psql exit 0`; the file starts with `default_transaction_read_only = on` and `transaction_read_only = on`.
- The last line is `OPDB-1 finished: read-only transaction, rolled back, no other command run`.
- If the file says `A: no edms.flyway_schema_history: STOP`, that database was never migrated; return the file as is.
- Any `ERROR:` line means the script stopped; the transaction was rolled back by the disconnect. Return the file.

## 5. What to return (per database)

The output file unchanged, plus these four lines (no credentials, no host names):

```text
Environment: <label>
Checked at: <the checked_at value printed by the script>
Operator: <full name>
Statement: read-only transaction, rolled back, no other command run
```

How each result is read is in `operator-handoff-db-status.md` (A: "How the owner reads the result"; B1-B7: the
observation tables). Engineering reconciles the returned files into `evidence.md` (`EV-OPDB-*`); OPDB-1 passes only
when every in-scope database has a returned file.
