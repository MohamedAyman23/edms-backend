# Spec 013 — Evidence ledger (created 2026-10-22)

Rules (as Spec 011): a row exists only for something observed. A test row needs the command, date, source revision,
working-tree state, a source-file hash manifest, per-class run/failed/skipped counts and the owner's acceptance.
Zero-test or skipped classes do not count. REPORTED rows are historical reports, not reproduced evidence.

## 1. Source observations (verified by reading on 2026-10-22; uncommitted working tree)
The configuration and code listed in [spec.md](spec.md) section 3. No test, runtime or deployment claim.

## 2. Previously reported test runs (REPORTED; not reproduced; not acceptance evidence)
| ID | Report |
|---|---|
| R-1 | Focused and neighbouring tests, 18 classes: 184 run, 0 failures, errors or skips; reported completion 2026-10-22 13:03:06 +03:00 |
| R-2 | Regression suite excluding 65 Testcontainers classes: 2,374 run, 0 failures, errors or skips; reported completion about 13:01; compilation reportedly preceded the final `OutboxMessagePublisher` edit |
| R-3 | `E2eFindingsRegressionIT`: 0 tests (self-skipped without a throwaway database). Not evidence of success |
| R-4 | The 65 Testcontainers classes were not run |

R-1 per class, read from local Surefire XML reports present at planning time (tests/failures/errors/skipped;
written 13:02:50–13:03:06). Complete for all 18 classes; the counts sum to 184:

| Class | Counts |
|---|---|
| ManagementEndpointSecurityTest | 26/0/0/0 |
| ComposeManagementPortTest | 7/0/0/0 |
| SecurityConfigurationPropertiesTest | 5/0/0/0 |
| ActuatorAuthorizationTest | 5/0/0/0 |
| OutboxPublishMetricsTest | 7/0/0/0 |
| OutboxMetricsTest | 5/0/0/0 |
| DocumentGenerationMetricsTest | 7/0/0/0 |
| DocumentGenerationDlqMetricsTest | 2/0/0/0 |
| EmailDeliveryMetricsTest | 8/0/0/0 |
| OutboxFastPathAsyncTest | 5/0/0/0 |
| OutboxFastPathTest | 7/0/0/0 |
| OutboxMessagePublisherConfirmTest | 14/0/0/0 |
| DocumentGenerationConsumerTest | 17/0/0/0 |
| DocumentGenerationRetryFlowTest | 12/0/0/0 |
| EmailDeliveryWorkerTest | 7/0/0/0 |
| EmailDeliveryFailureRecovererTest | 3/0/0/0 |
| ComposeFlywayOverridesTest | 22/0/0/0 |
| FlywayTargetGuardTest | 25/0/0/0 |

The XML reports are temporary build artifacts, overwritten by any later build. They are not pinned to source content.
No source-file hash manifest was recorded for these runs, and their exact commands are not recorded here. They do
not establish which exact source content was tested. No owner acceptance is implied.

## 3. Pending fresh evidence (MON-D7; separate explicit authorization required)
If authorized, record: a SHA-256 manifest of `src/**`, `pom.xml` and the compose files before and after the run;
source revision (HEAD) and working-tree state; exact commands; per-class results; the authorized Testcontainers/IT
scope (PO-6). Nothing is recorded until it runs.

## 4. Unverified (UNVERIFIED-ENV)
Runtime security, network isolation, effective reachability of 8081, TLS, credentials, deployment behaviour,
end-to-end security, runtime metrics collection.

## 5. Missing evidence and release blockers
PO-3 undecided and not implemented (MON-D5, MON-D6); no fresh run under a hash manifest (roadmap F11 open); no
deployment-level verification (PO-3f); no owner acceptance; no commit authorization.

## 6. Archive integrity observations (2026-10-25; not test evidence)
Observed by command in the 2026-10-25 session. None is a test run of the Monitoring implementation; MON-D7 and
section 3 still apply.

| ID | Observation |
|---|---|
| A-1 | Archive created from the working tree at base `8add10d`: `git diff --binary --full-index 8add10d -- <14 files>` written to `parked-impl/monitoring-tracked.patch`; the 8 untracked files copied byte-for-byte (`cmp`) |
| A-2 | Before parking: `git apply --check` of the patch against the raw `8add10d` blobs (`core.autocrlf=false`) PASS; applying it reproduced all 14 working-tree files (identical Git blob IDs); `git apply --check -R` against the working tree PASS |
| A-3 | `sha256sum -c SHA256SUMS.txt` in `parked-impl/`: 10/10 OK, at creation and again on 2026-10-25 with HEAD and GitHub `main` at `1f76839` |
| A-4 | After parking: the 14 tracked files equal `8add10d` (blob IDs) and the 8 originals are absent from `src/` |
| A-5 | `git apply --check` against HEAD `1f76839` fails at `src/main/resources/application.properties:76`; reapplying needs a three-way merge |
| A-6 | Read-only scan of the archive: no private keys or tokens; the only key-like literal is the test JWT key already committed in 13 test files at `1f76839` |
| A-7 | Archive commit `66a923b` (parent `7b8ada1`): exactly the 11 `parked-impl/` paths, all added; each staged blob equal to the audited file (0 mismatches); checksums 10/10 OK before staging. `git diff --cached --check` flagged trailing whitespace and a blank last line in `monitoring-tracked.patch`: these are the patch's single-space context lines, kept unchanged |
| A-8 | After the push (push output `7b8ada1..66a923b`, fast-forward; REPORTED from the session): local HEAD, `origin/main` and `git ls-remote origin refs/heads/main` all `66a923b` (VERIFIED); `SHA256SUMS.txt` 10/10 OK in the working tree |
| A-9 | Not verified: checksums on a fresh checkout (see the line-ending note below). No test, build or runtime check of the archived implementation was made; it is not compiled (Maven builds only `src/`) |

Line endings: the archive files are LF; `SHA256SUMS.txt` covers working-tree bytes, so a checkout with
`core.autocrlf=true` may fail it; the README's Git blob IDs do not depend on line endings (roadmap F16).

Note (2026-10-25): section 5's "no commit authorization" concerns committing the implementation into the active
source. Committing the archive as PARKED material (A-7) does not change that.
