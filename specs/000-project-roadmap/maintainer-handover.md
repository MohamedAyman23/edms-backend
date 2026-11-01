# Almanara EDMS — Maintainer handover

Written for: a developer taking over Almanara EDMS who has not seen the earlier conversations. State as of 2026-10-31,
`main` at `8e7209c`. This guide summarises and links; it grants no permission. Where it differs from a decision or
evidence record, the record wins: Spec 011 `decisions.md` §32 and `evidence.md` EV-REC-1..8 for this reconciliation,
`roadmap.md` for the project register, `handoff.md` for the technical baseline details.

## 1. What the system is and what is in the baseline
A Spring Boot 4.1 / Java 21 modular monolith for export documentation: master data, orders, shipments, finance, HR and
document generation (PostgreSQL 16 schema `edms`, Flyway, Redis, RabbitMQ, Cloudflare R2, LibreOffice). Start with
`CLAUDE.md`, `.specify/memory/constitution.md` and `README.md`.

The committed baseline on `main` contains:
- **Spec 011** shipment document auto-generation: bulk generation per shipment, saved selections, custom values,
  retry, reconciliation read (migrations V29-V32), plus the E2E defect fixes F1-F13 (commit groups C-A, C-0..C-13).
- **Baseline closure (2026-10-25):** Flyway target pin removed (`a7e9315`); dev security hardening (`3fe2f6b`); C-0
  shutdown test (`8449d19`); compiler-warning cleanup (`1f76839`); the parked Ledger and Monitoring archives as
  reference material only.
- **Spec 015** numbering formats, manual numbers and derived download file names (V34), and a test harness that runs
  every container on loopback and the `*IT` classes on disposable Testcontainers.

Migrations on the classpath: V1-V32 and V34. Version 33 is deliberately unused; the Ledger's V33 is parked outside
the migration path. **Flyway has no target pin, so starting the application against a real database can migrate it**
(`handoff.md` §2).

## 2. What is complete
| Item | Evidence |
|---|---|
| Spec 011 gates G-RELEASE, PC-DRY, COMMIT-GATE, PC-VERIFY | Spec 011 EV-R21-4, -5, -8, -10, -11 (PC-VERIFY is for `a135ff9`) |
| Baseline closure commits and their pushes of 2026-10-25 | roadmap §12, §14 |
| Spec 015 and harness commits, published 2026-10-30 | roadmap §14.6 |
| C-0 test committed (`8449d19`) | Spec 011 EV-REC-4 |
| Monitoring implementation preserved as a parked archive (`66a923b`) | Spec 013 `decisions.md` §8 |
| Spec 011 evidence directory restored and D2 closed | Spec 011 `evidence.md` D2-CLOSE |

**Spec 011 is not formally closed and is not ready to close** (Spec 011 REC-D23, which replaces REC-D17). Two
conditions are still open: the C-0 interrupt-proof question and durable preservation of the EV-BC-13 evidence (section
4, items 1-2).

## 3. What is deferred, and where (DEFERRED / OPEN; nothing here is done)
| Area | Spec | Items |
|---|---|---|
| Bulk-generation request Ledger | `specs/012-bulk-generation-ledger/` (`decisions.md` §6) | O-02, L-00, DEC-04, DEC-06, DEC-07, Ledger part of P-01. Parked code in `parked-c7/`; never copy V33 back; renumber it above 34 if ever revived |
| Monitoring / Platform Operations | `specs/013-monitoring-platform-operations/` (`decisions.md` §9) | E2E-D11, advanced Prometheus scraper (post-Go-Live), PO-1..PO-6 with PO-2a and PO-3a..g, MON-H0, O-01 (bulk unique index; depends on DEC-07 in Spec 012). Parked code in `parked-impl/`; its patch no longer applies cleanly |
| Notification Center | `specs/014-notification-center/` | architecture proposal only |
| SaaS / multi-tenancy | roadmap 6.0 and 6 | not started; no speculative tenancy |

## 4. What remains open (not blocking Spec 011 unless stated)
1. **C-0 interrupt proof** (REC-D19): `8449d19` and its 5/0/0/0 run are RECORDED, not VERIFIED. The assertion's
   design does not by itself show that it ran and passed. `execution-plan.md` §24.9 stays OPEN until existing evidence
   or a separately authorized fresh run settles it. *Needed for Spec 011 closure.*
2. **Evidence preservation** (REC-D21): the 2026-10-25 candidate test reports sit in a temporary folder that is not
   accepted as durable storage, with an unresolved count discrepancy (section 7). It needs a separately authorized
   preservation step. *Needed for Spec 011 closure.*
3. `8e7209c` (a `pom.xml`-only Surefire change) has no recorded test run; **the owner accepted this gap** (REC-D20).
4. O-01 (bulk unique index) is in **Spec 013** and depends on DEC-07 in **Spec 012** (REC-D18). Not a closure
   dependency.
5. E2E-D14 residuals #1, #3, #4, #5, #6 (REC-D6): small code-quality items, non-blocking; #5 and #6 have **no** owner
   approval on record. #2 is tracked as GF-01 (REC-D22).
6. DEC-05 / O-03 (REC-D14): whether non-administrator roles get bulk-generation grants; usability only.
7. D2 line-ending hygiene (REC-D9, roadmap F16): parked archives' `SHA256SUMS.txt` may fail on a CRLF checkout.
8. Java 21 security patch gate (Spec 015 D15-17): waiting for a free Java 21 build fixing CVE-2026-91403 and
   CVE-2026-114820; Java and Docker configuration stay unchanged until then.
9. Other register items: `BUG-REGISTRY.md` §1 (for example BR-010 production Compose credentials), roadmap §8.3.

## 5. What blocks Go-Live
Go-Live is separate from Spec 011 closure and from Phase 4 (BLOCKED). Blockers (owner, 2026-10-31):
- **SEC-01:** the actuator endpoints at HEAD are reachable on port 8080 with a company-level permission or anonymously
  (health). Required: Platform Admin only, least privilege, network restriction; no invented role, no weakened control.
- **GF-01..GF-04:** Government Files. File-name validation and orphan uploads; retention that survives a Shipment
  purge; safe concurrent rename/delete; Soft Delete keeps the R2 object, physical deletion only after retention expiry
  and authorized clearance. Today's code does not meet this (Spec 011 EV-REC-6).
- The external prerequisites of Spec 011 `release-readiness.md` §4/§4.1 (Graph e-mail, R2, image hardening, TLS and
  network, secrets review, backup/restore, infrastructure). No production, staging or UAT environment exists.

Full table: Spec 011 `release-readiness.md` §6.1; `BUG-REGISTRY.md` §11.

## 6. What is not authorized
Every change, test run against shared infrastructure, database access, migration, application start against a real
database, staging, commit, push, fetch, branch, release and deployment needs the owner's explicit approval for that
exact operation. In particular: no V33, no reapplying parked Monitoring code, no Git history rewrite (the historical R2
key is owner-confirmed revoked, not independently verified), no Oracle JDK or Java/Docker change, never read `.env*` or
`secrets/`. Do not share `EDMS-BUG-AUDIT.md` or `.claude/settings.json` (roadmap §7.3).

## 7. Where evidence is
| Evidence | Location | Durability |
|---|---|---|
| Decision and evidence ledgers | `specs/<NNN>/decisions.md`, `evidence.md` (Spec 011 is the largest) | in Git |
| Spec 011 gate evidence, DEV backup, tools | `D:\AlmanaraEDMS\spec011-evidence\` (owner's machine) | local only |
| Spec 015 evidence | `D:\AlmanaraEDMS\spec015-evidence\`; committed summary under `specs/015-…/evidence/` | local + summary in Git |
| Backup of untracked paths (2026-10-25) | `D:\AlmanaraEDMS\untracked-backup-2026-10-25-1f76839\` | local, not off-machine |
| EV-BC-5..9 candidate reports (EV-BC-13) | `C:\Users\moham\AppData\Local\Temp\claude\d--AlmanaraEDMS-almanara-edms-master-data\dd19cc6f-2d20-4133-899e-aa501d53386c\scratchpad\` (Spec 011 EV-REC-7, REC-D21); 279 + 15 `TEST-*.xml` found versus 279 + 21 recorded (unresolved) | **temporary, not accepted as durable; left in place untouched until an authorized preservation step** |
| 2026-10-30 full-suite run | outside the repository (roadmap §14.6) | not retained in Git |

## 8. Recommended next work sequence
Each step needs its own owner approval.
1. Resolve section 4 items 1-2 (a decision on the §24.9 proof, with a fresh run only if authorized; an authorized
   durable preservation of the EV-BC-13 reports, which also settles the count discrepancy); then reassess Spec 011
   closure (REC-D23).
2. Until then, leave the EV-BC-13 folder untouched.
3. Plan SEC-01 remediation (Platform Admin only, network-restricted) compatible with the future PO-1 design.
4. Design GF-01..GF-04 (retention model first, then upload/delete transaction handling and concurrency).
5. When an eligible Java 21 build exists, rerun the agreed suite (D15-17); this also covers `8e7209c`.
6. Then the deferred specs in the owner's order: Ledger (012), Notification Center (014), SaaS design (6.0),
   Monitoring (013); then Core closure (Phase 4), Almanara deployment (Phase 5).

## 9. Reconciliation matrix (owner decisions of 2026-10-31)
| Source item | Destination | Final status |
|---|---|---|
| Spec 011 closure scope | Spec 011 REC-D1 | assessed on the committed baseline; not closed, not ready to close (REC-D23) |
| Phase 4 | roadmap §13, §15 | BLOCKED |
| O-02, L-00 | Spec 012 §6 | DEFERRED / OPEN |
| DEC-04, DEC-06 | Spec 012 §6 (with L-00) | DEFERRED / OPEN (closed for v1 by DEC-01) |
| DEC-07 | Spec 012 §6 | DEFERRED / OPEN |
| O-01 | Spec 013 §9 (REC-D18) | DEFERRED / OPEN; depends on DEC-07 in Spec 012 |
| P-01 (Ledger part) | Spec 012 §6 | DEFERRED / OPEN; not a Spec 011 dependency (EV-REC-3) |
| E2E-D11, advanced scraper | Spec 013 §9 | DEFERRED / OPEN |
| PO-1, PO-2/2a, PO-3 (8081), PO-4, PO-5, PO-6, MON-H0 | Spec 013 §9 | DEFERRED / OPEN |
| E2E-D14 #1, #3, #4, #5, #6 | Spec 011 REC-D6 | OPEN, non-blocking |
| E2E-D14 #2 | GF-01 (REC-D22) | Go-Live blocker; GF-04 is only a related lifecycle policy, not a direct mapping |
| C-0 / F15 / §24.9 | Spec 011 REC-D19, EV-REC-4 | commit complete; run RECORDED, not VERIFIED; proof question OPEN |
| BC-D9 (a) evidence | REC-D21, EV-REC-7 | OPEN: not durable; 279+15 vs 279+21 unresolved; authorized preservation step needed |
| BC-D9 (b) Monitoring preservation | `66a923b` | CLOSED (superseded) |
| BC-D9 (c) D2 line endings | REC-D9 | OPEN |
| BC-D9 (d)/(e)/(g) staging, commits, push | REC-D8 | authorized past events COMPLETE; no future permission |
| BC-D9 (f) fetch | REC-D8 | standing rule, not a task |
| BC-D9 (h)/(i) release, deployment | REC-D8 | NOT AUTHORIZED |
| BC-D9 (j) start on a non-disposable DB | REC-D8 | operational gate, OPEN |
| BC-D9 (m) Phase 4 | REC-D8 | BLOCKED |
| SEC-01 | Spec 011 REC-D10; `release-readiness.md` §6.1 | Go-Live blocker, OPEN |
| GF-01..GF-04 | Spec 011 REC-D11; `release-readiness.md` §6.1 | Go-Live blockers, OPEN |
| R2 historical key | REC-D12; BR-009 | owner-confirmed revoked; not verified; history kept |
| Java 21 | REC-D13 | unchanged |
| DEC-05 / O-03 | REC-D14 | DEC-05 stands; O-03 OPEN, non-blocking |
| PC-VERIFY | REC-D15, REC-D20, EV-REC-8 | historical for `a135ff9`; `8e7209c` unverified, gap accepted by the owner |

## 10. Update after the evidence reconciliation (2026-10-31, later; Spec 011 `decisions.md` §34)
Sections 1-9 are kept as written. Where they say otherwise about C-0 or EV-BC-13 (sections 2, 4 items 1-2, 7, 8 and
9), this section is current:
- **C-0 / §24.9: CLOSED** on existing retained Surefire reports, no new run (REC-D26, `evidence.md` EV-REC-10). The
  reports show the method passed and the interrupt-path WARN in its output; that the WARN assertion was evaluated is an
  accepted INFERENCE. Runs: `D:\AlmanaraEDMS\e1-evidence\20261029-210315-commit-trees\runs\c2-full` and `c3-full`
  (Oracle 21.0.10), `D:\AlmanaraEDMS\e1-evidence\20261030-current-tree\run` (Corretto 21.0.13). Not PC-VERIFY evidence.
- **EV-BC-13: CLOSED** (REC-D24, REC-D25, EV-REC-9). Reference copy:
  `D:\AlmanaraEDMS\spec011-evidence\baseline-closure-20261025\` (local only, outside Git; 599/599 verified against its
  `SHA256SUMS.txt`, SHA-256 `1fb850e093bbf032dd98efafb1ea84ef5cf4ba9d8864bfecbd91a96aa725b8de`). Do not modify it. No
  second off-disk copy exists or is authorized yet. The count difference was a counting method: 279 + 21 files =
  279 + 15 XML + 6 `.txt`; the 15 focused XML are copies of 6 distinct reports. The scratchpad original stays untouched.
- **Spec 011:** not declared closed. Recommendation REC-D27: it can be formally closed by an explicit owner decision;
  no other closure dependency was found. Closure is not Go-Live; SEC-01 and GF-01..GF-04 stay blockers; Phase 4 stays
  BLOCKED; Specs 012 and 013 keep their deferred work.
- Next work sequence (section 8): step 1 is now only the owner's closure decision; step 2 applies to both the
  scratchpad and the reference copy.
