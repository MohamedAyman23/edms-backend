# Spec 013 — Decision register (append-only; created 2026-10-22)

Labels: OWNER — owner instruction given in the conversation on 2026-10-22, first recorded in the repository by this
file. HISTORICAL — existing repository record, linked, not rewritten. RECOMMENDATION — engineering proposal from
read-only reviews on 2026-10-22, not approved. OPEN — undecided. PENDING-CONFIRMATION — awaiting explicit owner
confirmation before classification.

Process rule (OWNER, 2026-10-22; unnumbered): Documentation changes may be applied only after the owner has reviewed
the proposed scope and given separate explicit authorization. That authorization does not implicitly authorize tests,
builds, Docker, database operations, Git writes, commits, release, or deployment.

Project sequencing (OWNER, 2026-10-22; unnumbered): 1. complete the current Spec 013 documentation task only;
2. resume and complete the Ledger work under its intended Spec 012 scope, preserving the existing C-7/Ledger changes;
3. complete the Notification Center work after its scope and dependencies are established; 4. complete the SaaS
platform work and establish its architecture; 5. return to Monitoring implementation, reassess it against the
resulting SaaS architecture, resolve the open security decisions, and obtain separate authorizations for
implementation, testing and release work. This is a sequencing decision, not authorization to implement the
Monitoring feature or any other step; none of the Ledger, Notification Center or SaaS work is complete.

Sequencing reconciliation (OWNER, 2026-10-22; unnumbered; appended): as first recorded, steps 4 and 5 conflicted
with the roadmap dependencies (row 4 BLOCKED by 2.x; roadmap section 4.6 and row 6 placed all SaaS work after the
Almanara deployment; roadmap F14). The owner resolved it as follows. Before Monitoring implementation resumes, step 4
is limited to owner-driven requirements/discovery and architecture design (roadmap milestone 6.0, design only). This
authorizes no SaaS implementation, tenant provisioning, speculative tenancy decision, Phase 6 completion or SaaS
deployment; SaaS implementation and deployment (roadmap 6) remain after the Almanara baseline is reviewed, published
and deployed (5.3). Core closure (4) and the Phase 5 criteria are unchanged, and Monitoring remains a Core closure
requirement. Any architecture decision that needs product requirements not yet supplied is recorded as unresolved
until the owner supplies them. Resulting order: Ledger (Spec 012, roadmap 1.x); Notification Center (3.x); SaaS
design (6.0); Monitoring (2.2); Core closure (4); Almanara baseline and deployment (5); SaaS implementation and
deployment (6).

## 1. Owner decisions (OWNER, 2026-10-22)
| ID | Decision |
|---|---|
| MON-D1 | Monitoring and Platform Operations documentation belongs in Spec 013; Spec 012 remains the expected location for Ledger work |
| MON-D2 | Prefer a separate, network-restricted management/monitoring path over a Prometheus scraper holding an EDMS JWT |
| MON-D3 | Use liveness for the Compose healthcheck |
| MON-D4 | Prometheus and Grafana are separate services from the EDMS application initially. This does not decide whether they run on separate physical servers; topology remains open (PO-2a) |
| MON-D5 | The management/monitoring path must be both authenticated and network-restricted; a separate port alone is insufficient. Mechanism open (PO-3) |
| MON-D6 | `/actuator/info` must not be disclosed to company users; the precise exposure policy is open (PO-3e) |
| MON-D7 | Fresh test evidence must be collected under a recorded source-file hash manifest, only after separate explicit authorization |
| MON-D8 | The Platform Operations screen remains a proposed direction under roadmap RM-D4; this is not authorization to implement it |
| MON-D9 | Roadmap history is preserved and the F10 reconciliation uses dated updates; historical files under `specs/011-*` are not modified |

## 2. Pending confirmation
| ID | Item | State |
|---|---|---|
| MON-H0 | Previously reported implementation-scope authorization reference: "Almanara EDMS — Implement Performance Tracking". The reference and its exact scope remain subject to explicit owner confirmation. It does not authorize this documentation task, any future test run, Docker, database operations, Git writes, commit, release, or deployment. | PENDING-CONFIRMATION |

## 3. Historical records (HISTORICAL; links only)
| Record | Location | Note |
|---|---|---|
| E2E-D11 | `specs/011-shipment-document-auto-generation/decisions.md` section 28 | Prometheus registry added (C-13); JWT-scraper acceptability left as an owner item. Unchanged; followed up as PO-3 |
| `SYSTEM_METRICS_READ` | `src/main/resources/db/migration/V23__add_system_metrics_permission.sql`; `src/main/java/com/almanara/edms/security/service/RoleService.java` (`NEVER_ONBOARDABLE_PERMISSIONS`) | Seeded and granted to ADMINISTRATOR; cannot be onboarded by HR; a company-level permission, not a platform gate. Seed history not rewritten |
| RM-D4 | `specs/000-project-roadmap/roadmap.md` sections 4.2.1 and 6 | Platform Operations screen, PROPOSED |

## 4. Recommendations (RECOMMENDATION; not approved)
Options from the 2026-10-22 read-only reviews, for consideration under PO-3: HTTP Basic for a dedicated machine
identity; TLS; a private CA (development) with a `.internal` server name; mTLS as later hardening; an
`internal: true` monitoring network with the listener bound to the application's address on it; host firewall
restrictions; anonymous access limited to liveness; `/actuator/info` removed or authenticated; readiness and root
health authenticated; root-owned secret files outside the repository.

## 5. Open decisions (OPEN)
Identifiers PO-2a and PO-3a..PO-3g are approved as identifiers only (owner, 2026-10-22); their answers are undecided.

| ID | Open question |
|---|---|
| PO-1 | Platform identity, authentication, MFA, sessions, authorization enforcement, and separation from company/tenant role administration |
| PO-2 | Monitoring data source and server-side data path |
| PO-2a | Monitoring deployment topology and placement |
| PO-3 | Final security of the management/monitoring path (PO-3a..PO-3g) |
| PO-3a | Authentication and machine identity |
| PO-3b | TLS requirements |
| PO-3c | Certificate and CA management |
| PO-3d | Network restrictions and firewall controls |
| PO-3e | `/actuator/info` exposure policy, consistent with MON-D6 |
| PO-3f | Operational verification and responsible operator |
| PO-3g | Secret storage and rotation |
| PO-4 | Dashboard indicators, data retention, audit events, administrative actions |
| PO-5 | Navigation and tenancy integration |
| PO-6 | Tests, acceptance criteria, release gates, and authorized Testcontainers/IT scope |

## 6. Status (2026-10-25, appended)
- Owner decision (Spec 011 §31 BC-D7): Monitoring / Performance Tracking is deferred; plan kept; no implementation in
  the proposed baseline.
- This folder, including `evidence.md`, is kept unchanged as deferred planning and evidence documentation. Its REPORTED
  rows do not show that the Monitoring implementation is implemented, approved, accepted or verified.
- The working-tree implementation listed in `spec.md` section 3 stays uncommitted on the owner's machine and is
  excluded from the proposed baseline; whether and how it is preserved requires a separate owner decision.
- PO-1..PO-6 and MON-D5/MON-D6 stay open. Sections 1-5 above remain as written.

## 7. Status (2026-10-25, appended; HEAD and GitHub `main` at `1f76839`)
- OWNER (conversation, 2026-10-25): the entire Monitoring implementation is out of scope for the current Core
  release and is parked, following the principle used for the parked V33 migration; the owner approved the
  parking workflow. It was parked under `parked-impl/` in this folder: the 14 tracked files were returned to their
  `8add10d` content and the 8 untracked files were removed from `src/` (byte-identical copies kept in the archive)
  after the archive was verified (`evidence.md` §6). The archive is untracked and not compiled; committing it is a
  separate owner decision.
- OWNER (conversation, 2026-10-25): preserving the archive does not authorize reapplying the patch or activating
  Monitoring. VERIFIED: the patch does not apply to `1f76839`; reapplying would need a reviewed three-way merge
  (`evidence.md` §6).
- Risks of the parked implementation (REPORTED: the assistant's read-only review in the 2026-10-25 conversation;
  not tested). RECOMMENDATION (not approved): resolve them before any reapplication.
  - MD-1 (High if released): `/actuator/prometheus` and `/actuator/info` anonymous on management port 8081; the
    parked patch sets `MANAGEMENT_SERVER_ADDRESS: 0.0.0.0` in the base compose file (container network; 8081 not
    published). Does not meet MON-D5.
  - MD-2 (Medium): 8080 no longer serves actuator, dropping the `SYSTEM_METRICS_READ` access model (E2E-D11, PO-3).
  - MD-3 (Low): `build-info` plus anonymous `/actuator/info` discloses build metadata (MON-D6, PO-3e).
  - MD-4: the management chain is selected by local port and falls back to the main chain without a separate port;
    classified as accepted design in that review (not an owner decision), so it is not listed in
    `parked-impl/README.md`.
  - MD-5: `docker-compose.prod.yml` leaves 8081 on container loopback; the healthcheck works but no scraper can
    reach it (PO-2).
  - MD-6: interaction with the unchanged `ActuatorAuthorizationTest` never verified.
- PO-1..PO-6 (with PO-2a, PO-3a..PO-3g), MON-D5 and MON-D6 stay open; MON-H0 stays PENDING-CONFIRMATION. Sections
  1-6 remain as written.

## 8. Status (2026-10-25, appended after the archive commit `66a923b`)
- OWNER (conversation, 2026-10-25): preserve the Monitoring archive on GitHub as explicitly PARKED work, not active or
  approved implementation. Done: the 11 `parked-impl/` paths were committed as `66a923b` and are on GitHub `main`
  (`evidence.md` §6, A-7..A-9). This supersedes the §7 sentence "The archive is untracked and not compiled;
  committing it is a separate owner decision": the archive is now tracked, and still not compiled.
- Unchanged by the commit: the implementation stays PARKED; it is not approved, activated, compiled, run, tested or
  runtime-verified, and reapplying it requires separate explicit owner approval and a reviewed three-way merge (§7).
- The `parked-impl/README.md` heading "must be resolved before any reapplication" remains a RECOMMENDATION (not
  approved), as in §7; the `66a923b` commit message states this. The README was not edited, so its checksums stay
  valid.
- Known caveat: line endings of a fresh checkout can fail `SHA256SUMS.txt` (roadmap F16); `.gitattributes` unchanged.
- PO-1..PO-6 (with PO-2a, PO-3a..PO-3g), MON-D5, MON-D6 and the risks MD-1..MD-6 stay open; MON-H0 stays
  PENDING-CONFIRMATION. Sections 1-7 remain as written.
