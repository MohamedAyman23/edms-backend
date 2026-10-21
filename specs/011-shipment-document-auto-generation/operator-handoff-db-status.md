# Spec 011 — Operator handoff: V31/V33 status of non-disposable databases (G-RELEASE prerequisite)

Written for: the named authorized database operator for each environment. Prepared 2026-10-19 by the main session.
The Spec 011 engineering session did **not** connect to any of these databases and must not. Results come back to the
owner, who records them in `evidence.md` (row family `EV-OPDB-*`).

## Why
- Spec 011 adds migrations V29–V32 (released with v1) and a parked V33 that v1 must never apply
  (`spring.flyway.target=32`, decisions DEC-10, D-A). The target does not undo a V33 that is already applied.
- Release is blocked if any target environment is already at V33 (`execution-plan.md` 14.1, decisions 14 D-A open item b).
- V31 (`shipments.custom_values`) was declared unreleased (decisions 17, Q-CV); this check confirms it.

## Which databases
Every non-disposable PostgreSQL database that a v1 build will start against: production, any staging/UAT, and the
development database `almanara_edms_dev` (container `edms-postgres`, currently stopped). The operator lists them; the
Spec 011 repository does not hold their connection details (prod uses `.env.prod`, not in the repository).

## Procedure (read-only; one transaction that is rolled back; no DDL, no DML, no Flyway command)
Run as a role that can read schema `edms`. Do not start the application against the database to "check": a start
with a V33-bearing build would apply V33.

```sql
BEGIN TRANSACTION READ ONLY;
SELECT current_database() AS db, now() AS checked_at;
SELECT to_regclass('edms.flyway_schema_history') IS NOT NULL AS has_history;
-- If has_history is false: STOP here, run ROLLBACK, and return that result (the queries below would fail).
-- every Spec 011 row, with checksum (compare with the expected values below)
SELECT installed_rank, version, description, script, checksum, success, installed_on
  FROM edms.flyway_schema_history
 WHERE version IS NOT NULL AND string_to_array(version, '.')::int[] >= ARRAY[29]
 ORDER BY installed_rank;
SELECT max(string_to_array(version, '.')::int[]) AS max_success_version
  FROM edms.flyway_schema_history WHERE success AND version IS NOT NULL;
SELECT count(*) AS failed_rows FROM edms.flyway_schema_history WHERE NOT success;
SELECT table_name FROM information_schema.tables
 WHERE table_schema = 'edms' AND table_name LIKE 'bulk_generation\_%' ORDER BY 1;          -- V33 objects
SELECT column_name FROM information_schema.columns
 WHERE table_schema = 'edms' AND table_name = 'shipments' AND column_name = 'custom_values'; -- V31 column
ROLLBACK;
```

If (and only if) the `custom_values` column exists, also run (read-only):

```sql
BEGIN TRANSACTION READ ONLY;
SELECT count(*) AS shipments_with_custom_values FROM edms.shipments WHERE custom_values IS NOT NULL;
ROLLBACK;
```

## What to return (no credentials, no host names beyond an environment label)
Per database: environment label, `checked_at`, operator name, the output of every query above (verbatim), and the
statement "read-only transaction, rolled back, no other command run".

## How the owner reads the result
| Observation | Meaning | Release effect |
|---|---|---|
| no rows for 29–33, max ≤ 28 | Spec 011 not yet deployed | none (expected) |
| 29–32 present, checksums equal the expected values, no 33, no `bulk_generation_*` | v1 chain already applied | none |
| 29–32 present with a **different** checksum | an earlier draft of a migration was applied | **blocks release**; Flyway validation would fail at start; owner decision |
| 33 present, or any `bulk_generation_*` table | parked ledger applied | **blocks release** (decisions 14 D-A open item b); successor-migration decision needed (P-01) |
| any version > 33, or failed rows | unknown migration state | **blocks release**; stop and ask |
| `custom_values` present and non-NULL rows > 0 | V31 data exists despite Q-CV "unreleased" | owner decision (Q-CV) |

Expected Flyway checksums (fresh disposable chain of the working tree, 2026-10-19, EV-R12-11; re-confirm against the
release SHA at PC-VERIFY, since any edit of these files changes them):

| Version | Script | Checksum | Git blob |
|---|---|---|---|
| 29 | `V29__add_shipment_default_to_document_types.sql` | 281951637 | `b240d0f8` |
| 30 | `V30__create_shipment_document_selections.sql` | 880418493 | `c0d5b32c` |
| 31 | `V31__add_custom_values_to_shipments.sql` | -936161935 | `46544f4a` |
| 32 | `V32__add_bulk_generated_to_generated_documents.sql` | -1832639599 | `7caeacbb` |

## B. Additional read-only checks (added 2026-10-20; same database list, same rules, same return format)

These support decisions taken on 2026-10-20 under the user's delegation (`decisions.md` sections 22 and 23). They are not a
G-RELEASE gate by themselves; DOC-GAP-11 (B1) can change what an administrator or HR user sees after the v1 build starts.

```sql
BEGIN TRANSACTION READ ONLY;
-- B1 (DOC-GAP-11): active hr_assignable roles holding a permission the v1 build never lets HR assign
SELECT r.name AS role, p.name AS permission
  FROM edms.roles r JOIN edms.role_permissions rp ON rp.role_id = r.id JOIN edms.permissions p ON p.id = rp.permission_id
 WHERE r.is_active AND r.hr_assignable AND p.name IN (
       'USER_CREATE','USER_UPDATE','USER_DELETE','USER_PURGE','ROLE_CREATE','ROLE_UPDATE','ROLE_DELETE','ROLE_PURGE',
       'PERMISSION_CREATE','PERMISSION_UPDATE','PERMISSION_DELETE','PERMISSION_PURGE','AUDIT_READ',
       'SETTINGS_CREATE','SETTINGS_UPDATE','SETTINGS_DELETE','SYSTEM_SETTING_PURGE','SYSTEM_METRICS_READ')
 ORDER BY 1, 2;
-- B2 (DOC-GAP-02): status distribution (compare with the reachable states in docs/requirements/SRS.md 6.2 and 6.3)
SELECT 'shipment' AS kind, status, count(*) FROM edms.shipments GROUP BY status
UNION ALL SELECT 'generated_document', status, count(*) FROM edms.generated_documents GROUP BY status
ORDER BY 1, 2;
-- B3 (DOC-GAP-03): template versions with a source type that is never generated
SELECT source_type, status, count(*) FROM edms.template_versions
 WHERE source_type IN ('DESIGNER', 'UPLOADED_PDF') GROUP BY 1, 2 ORDER BY 1, 2;
ROLLBACK;
```

| Observation | Meaning |
|---|---|
| B1 returns only `MANAGEMENT / AUDIT_READ` (or nothing) | as seeded; v1 behaves as before for every role (DOC-GAP-12) |
| B4a differs from `operator-seed-permissions.txt` in either direction, or B4b is not 268 | a permission was created or renamed at runtime; owner review before release (DL-15 makes held permissions non-renamable from v1 on) |
| B4c returns rows | a permission row was edited (description or name); compare with B4a/B4b |
| B5 returns rows | `DOCUMENT_VIEW_DELETED`/`DOCUMENT_PURGE` already exist; the generated-document endpoints would open for their holders, and `proposals/post-v32-generated-document-purge.sql` aborts; owner decision |
| B6 returns only `MANAGEMENT / AUDIT_READ` rows (or nothing) | as seeded and expected (DL-11: MANAGEMENT is assigned by administrators and keeps `AUDIT_READ`) |
| B6 returns any other row | active users already hold a system-level permission through an HR-assignable role; owner/HR review before release |
| B1 returns another row | a custom or edited HR-assignable role now fails onboarding and role edits until the permission or the flag is removed by an administrator; owner informs HR before release |
| B2 shows a status outside the reachable set | that record cannot move (DOC-GAP-02); owner decision before any enum change |
| B3 returns rows | legacy versions that can never be generated (DOC-GAP-03); owner decides whether to archive them |

Checks B4-B6 (added 2026-10-20, ninth session, after the Opus review EV-R15-3; same read-only rules). B4a/B4b compare
with `operator-seed-permissions.txt` in this folder (the 268 permission names a fresh V1-V32 chain seeds; sha256
`719ac27e40fd316187c3dc3a23aac59ad8ec85a91f46b86591dd3312ff6052bb`): return the full output of B4a so the comparison can
be repeated.

```sql
BEGIN TRANSACTION READ ONLY;
-- B4a: every permission name with its state (compare with operator-seed-permissions.txt, both directions)
SELECT name, is_active FROM edms.permissions ORDER BY name;
-- B4b: count of active permissions (268 expected on an unmodified V1-V32 chain)
SELECT count(*) AS active_permissions FROM edms.permissions WHERE is_active;
-- B4c: permission rows changed after they were created
SELECT name, version, created_at, updated_at, updated_by FROM edms.permissions WHERE version > 0 ORDER BY name;
-- B5 (DL-12): the two generated-document authorities, in any state, and who holds them
SELECT p.name, p.is_active, r.name AS role, r.is_active AS role_active
  FROM edms.permissions p LEFT JOIN edms.role_permissions rp ON rp.permission_id = p.id
  LEFT JOIN edms.roles r ON r.id = rp.role_id
 WHERE p.name IN ('DOCUMENT_VIEW_DELETED', 'DOCUMENT_PURGE') ORDER BY 1, 3;
-- B6 (DOC-GAP-11): active users holding a system-level permission through an active hr_assignable role
-- (user_roles.is_active is deliberately not filtered: the application loads a user's roles without reading it)
SELECT r.name AS role, p.name AS permission, count(DISTINCT u.id) AS active_users
  FROM edms.users u JOIN edms.user_roles ur ON ur.user_id = u.id JOIN edms.roles r ON r.id = ur.role_id
  JOIN edms.role_permissions rp ON rp.role_id = r.id JOIN edms.permissions p ON p.id = rp.permission_id
 WHERE u.is_active AND r.is_active AND r.hr_assignable AND p.name IN (
       'USER_CREATE','USER_UPDATE','USER_DELETE','USER_PURGE','ROLE_CREATE','ROLE_UPDATE','ROLE_DELETE','ROLE_PURGE',
       'PERMISSION_CREATE','PERMISSION_UPDATE','PERMISSION_DELETE','PERMISSION_PURGE','AUDIT_READ',
       'SETTINGS_CREATE','SETTINGS_UPDATE','SETTINGS_DELETE','SYSTEM_SETTING_PURGE','SYSTEM_METRICS_READ')
 GROUP BY 1, 2 ORDER BY 1, 2;
ROLLBACK;
```

Check B7 (added 2026-10-20, twelfth session; same read-only rules). Before DL-20 (`decisions.md` section 25) every
active role also gave its members the authority `ROLE_<role name>`. The v1 build no longer does. B7 lists every active
role whose name, prefixed with `ROLE_`, is an authority the code checks (`ROLE_READ`, `ROLE_CREATE`, `ROLE_UPDATE`,
`ROLE_DELETE`, `ROLE_PURGE`, `ROLE_VIEW_DELETED`) or the name of any permission row (the grant guard compares a caller's
authorities with permission names). For each such role it counts the members who can sign in (active, enabled, not
locked, as the application requires) and how many of them do **not** also hold that permission through a real grant:
those users lose that ability when the v1 build starts. Disabled or locked members are not counted; they would lose it
only if re-enabled. The pre-DL-20 behaviour assumed here is that of HEAD `cc32464` (active roles only); a build older
than HEAD on the target is not covered. Return the full output.

```sql
BEGIN TRANSACTION READ ONLY;
-- B7 (DL-20): roles whose name doubled as a ROLE_* authority, and the active users who relied on it
-- (user_roles.is_active and role_permissions.is_active are deliberately not filtered: the application ignores them)
SELECT r.name AS role, 'ROLE_' || r.name AS authority,
       count(DISTINCT u.id) AS active_users,
       count(DISTINCT u.id) FILTER (WHERE NOT EXISTS (
           SELECT 1 FROM edms.user_roles ur2 JOIN edms.roles r2 ON r2.id = ur2.role_id
             JOIN edms.role_permissions rp2 ON rp2.role_id = r2.id JOIN edms.permissions p2 ON p2.id = rp2.permission_id
            WHERE ur2.user_id = u.id AND r2.is_active AND p2.is_active AND p2.name = 'ROLE_' || r.name)) AS users_losing_it
  FROM edms.roles r LEFT JOIN edms.user_roles ur ON ur.role_id = r.id
  LEFT JOIN edms.users u ON u.id = ur.user_id AND u.is_active AND u.enabled AND u.account_non_locked
 WHERE r.is_active
   AND (r.name IN ('READ', 'CREATE', 'UPDATE', 'DELETE', 'PURGE', 'VIEW_DELETED')
        OR EXISTS (SELECT 1 FROM edms.permissions p WHERE p.name = 'ROLE_' || r.name))
 GROUP BY r.name ORDER BY 1;
ROLLBACK;
```

| Observation | Meaning |
|---|---|
| B7 returns no rows | DL-20 changes nothing on this database (the seeded roles never collide) |
| B7 rows with `active_users` = 0 | the role name collides but has no member who can sign in; from v1 on, assigning it no longer gives that authority |
| B7 rows with `active_users` > 0 and `users_losing_it` = 0 | the role name collides, but every such member also holds the permission through a grant; no visible change |
| B7 rows with `users_losing_it` > 0 | those users lose that ability (the `ROLE_*` role-management endpoints, or granting that permission) when v1 starts; owner decision before release: grant the permission explicitly to a role (through the normal grant checks) or accept the loss. Restoring the old behaviour would mean revoking DL-20 (owner); it was an ungated grant channel |
