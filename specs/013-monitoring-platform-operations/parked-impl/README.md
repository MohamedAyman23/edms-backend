# Parked Monitoring implementation (Spec 013) — preservation archive

**Status: PARKED. Not part of the current Core release. Do not reapply, copy back into `src/`, compile or run any of
this without a separate, explicit owner approval naming the scope.**

- Created: 2026-10-25, from the uncommitted working tree of `main`.
- Base commit: `8add10d34975f6150fe412cd48f9a8cf3ca5fc4c` (`docs: finalize baseline and add developer handoff`).
- Same principle as the parked Ledger work (`specs/012-bulk-generation-ledger/parked-c7/`): kept outside the compiled
  tree (Maven compiles only `src/`), unchanged, with checksums.
- Owning spec and open decisions: `../spec.md`, `../decisions.md` (MON-D1..MON-D9, MON-H0, PO-1..PO-6),
  `../evidence.md` (REPORTED runs only). Nothing in this archive is verified, approved or accepted.

## Contents

| Path | What it is |
|---|---|
| `monitoring-tracked.patch` | `git diff --binary --full-index 8add10d -- <the 14 files below>`: the Monitoring changes to 14 tracked files. Every hunk in these files is Monitoring; no Core change is mixed in |
| `src/...` (8 files) | Byte-for-byte copies of the 8 untracked Monitoring files, under their original repository paths |
| `SHA256SUMS.txt` | SHA-256 of every other file in this directory (`sha256sum -c SHA256SUMS.txt` from this directory) |

## Known security issues (OUT OF SCOPE FOR CURRENT RELEASE; must be resolved before any reapplication)

- MD-1 (High if released): `SecurityConfig.managementFilterChain` permits `/actuator/prometheus` and `/actuator/info`
  anonymously on management port 8081; `docker-compose.yml` binds it to `0.0.0.0` on `edms-network`. Does not meet
  MON-D5 (authenticated and network-restricted).
- MD-2 (Medium): 8080 no longer serves actuator, which drops the `SYSTEM_METRICS_READ` access model (E2E-D11, PO-3).
- MD-3 (Low): `build-info` plus anonymous `/actuator/info` exposes build metadata (MON-D6, PO-3e).
- MD-5: `docker-compose.prod.yml` leaves 8081 on container loopback: healthcheck works, no scraper can reach it (PO-2).
- MD-6: interaction with the unchanged `ActuatorAuthorizationTest` was never verified.

## Validation performed when the archive was created (2026-10-25)

- `git apply --check` of `monitoring-tracked.patch` against the raw base blobs (extracted with `git cat-file`,
  `core.autocrlf=false`): PASS. Applying it reproduced all 14 working-tree files exactly (same Git blob ids,
  identical bytes after removing CR).
- `git apply --check -R` against the working tree: PASS.
- The 8 copies are byte-identical (`cmp`) to the originals.
- No tests, builds or Docker were run; the implementation's behavior is not verified.

## Line endings

The patch and all 8 copies are LF. In the working tree at archiving time, 8 of the 14 tracked files were CRLF and 6
were LF (the index is LF for all). The system Git config sets `core.autocrlf=true`, which can convert LF to CRLF on
checkout or when applying the patch; checksums in `SHA256SUMS.txt` are of the LF bytes written here. If a checksum
fails after a fresh checkout, compare with CR removed or use the Git blob ids below, which do not depend on line endings.

## Original files at archiving time

`Blob` is `git hash-object` (line-ending independent); `SHA-256` is of the working-tree bytes at archiving time.

### 14 tracked files (changes in `monitoring-tracked.patch`)

| Path | EOL | Blob | SHA-256 |
|---|---|---|---|
| `docker-compose.prod.yml` | crlf | `78fcf3dec5d62351df4a6a25f0be5f94dc2f465a` | `ed153b72db065c77f17bc897503290bd9057b08e6304d8085f3008ab81a2d67f` |
| `docker-compose.yml` | lf | `88a6fe3136b1e8fb249276dd4466dc06115baea3` | `f2c23d5fc216aecfaccec3f6cb31552484e3a4101bcf79711cdca62ff65134b6` |
| `docs/operations/admin-operations-guide.md` | lf | `89fa3e1a1eeb2dec2be53cbc018477e436396b0d` | `4bdad6acb0551d2fc54f0207682816cea21b6203d685590d43c4a7e8c8e38525` |
| `pom.xml` | lf | `6fb1f366266219bdf447c03ede076b8764a417ce` | `f9a1507c272490b4c205f65030a63412832a07464f678cf8e740ef6a768cae82` |
| `src/main/java/com/almanara/edms/common/config/SecurityConfig.java` | lf | `956802423015d81d9ab62f05b8e92f2d316cf2c0` | `f9e55df0265a7fdad1e66458ee15b94bd37f64ff93deee3aedf471739d7ddaa5` |
| `src/main/java/com/almanara/edms/common/outbox/repository/OutboxRepository.java` | crlf | `c2daa08dd9d4b34617ad896f62b01d6127e8fa1e` | `2a8eb3eccb7ac656a8a87e697d3d826785cd5e69ffbf09fb188e03a5b2c16022` |
| `src/main/java/com/almanara/edms/common/outbox/service/OutboxMessagePublisher.java` | crlf | `03afc2ab901b389ec1f69e21965c6f9e31ab16dc` | `9c2a1b68423a31256ac5449427c2da9dc2142fb32e3403a56da7ca5663acb998` |
| `src/main/java/com/almanara/edms/document/engine/messaging/DocumentGenerationConsumer.java` | crlf | `15bfdb360816c12bfb8f47cae1229597493cca72` | `43fc9f859a726e9c2e53e9905247ed6733139d1d88ffef3841aa3cfe35fec360` |
| `src/main/java/com/almanara/edms/document/engine/messaging/DocumentGenerationDlqListener.java` | crlf | `f74dcdc9fde31c87cee4f897499392ecd0ce0b4c` | `e20b0b5a04fa8b6f4b9004cbed2c453fb159cf3ec77d0d6a1c6885789467623e` |
| `src/main/java/com/almanara/edms/email/delivery/EmailDeliveryFailureRecoverer.java` | crlf | `6e0b851904c038016426b0c065e32dae47d97247` | `3e894f7da5d70e42c993b7edc3f19bf4acfa66f2d392f2c56788d367365c5ae7` |
| `src/main/java/com/almanara/edms/email/delivery/EmailDeliveryWorker.java` | crlf | `9e52d0f95877c0c495ae0ab79aed70a81c2cfb79` | `661e4ab95667fa23c4cdded4ac56e8ad3b1af5e547f30a311983bb8b02baf915` |
| `src/main/resources/application.properties` | lf | `46886f58b5563d31bc3e82175dc4b16c6f8cc810` | `8f66fc5a649fda666f6c9727faa1d81bcf279d0a3d0dfc0c840eab75d4bea3ca` |
| `src/test/java/com/almanara/edms/common/config/SecurityConfigurationPropertiesTest.java` | lf | `77cc69ccbf4fed5f9e3b506103aba064c4e3de71` | `5f6e24eecf40628296b8d408509289405cf894ddb3e3bfc6eedcfe6ab43b0bc8` |
| `src/test/java/com/almanara/edms/common/web/E2eFindingsRegressionIT.java` | lf | `131052efa657c13cad0092019e1b2405ed0069bf` | `72355b0d7b8bbe3500aca50811639ad27e0c239a062892fd49e8da5ac8e3c078` |

### 8 untracked files (copied under `src/`)

| Path | EOL | Blob | SHA-256 |
|---|---|---|---|
| `src/main/java/com/almanara/edms/common/outbox/service/OutboxMetrics.java` | lf | `7d31de634b2b39c886c7dbff5273ab60c9180aed` | `1b264083fa003833c62824e6f8dfcb3e261c17a5b82ed3984acaa0ac8032c2c1` |
| `src/test/java/com/almanara/edms/common/config/ComposeManagementPortTest.java` | lf | `6cd1085043198e1ec3f54fc0aa95facd52a658bc` | `85957f4088d6e6eb0bcbded9f134e14a6e1d8284fd574babc388e6395541ab42` |
| `src/test/java/com/almanara/edms/common/config/ManagementEndpointSecurityTest.java` | lf | `f5dc026a035d9259e17e35c3850852612b4b3aae` | `5e86395ae2fc36bb7ba2b520c993d9d07aff201c8ea37b679d25dcb86be1cb7d` |
| `src/test/java/com/almanara/edms/common/outbox/service/OutboxMetricsTest.java` | lf | `3ec1296c8654f55ea5734e78fd0c946788f22f19` | `0ee0eaee718f2bb297508d2f90783f36a6f227b0ba9054c373ffec9a04c97509` |
| `src/test/java/com/almanara/edms/common/outbox/service/OutboxPublishMetricsTest.java` | lf | `4067dd474bdf7916b23d02311abca1cf3ffc8e98` | `fb6f5bec2fa1cf45bef1d8255628cd4b2bad47c4a658725a2bba8526e4132240` |
| `src/test/java/com/almanara/edms/document/engine/messaging/DocumentGenerationDlqMetricsTest.java` | lf | `ba3c5638cb1d93f6f2bc51cc19db8bc42a9c516a` | `2d83eb055f52fe9652ca8f51e4d1dfcc78accb610ef563bd76816eb1fa15ccb3` |
| `src/test/java/com/almanara/edms/document/engine/messaging/DocumentGenerationMetricsTest.java` | lf | `b2a53c44a5932886cc6259d930cabe183e0f3d6c` | `f35a592600e4e67f5854993ddf5724b4a71868add4c4402936e9d0dd49fe7e4e` |
| `src/test/java/com/almanara/edms/email/delivery/EmailDeliveryMetricsTest.java` | lf | `29c2b97ce7bd798d3b89b2f8b655c518e480bda8` | `21d235eb7cf91a05a85d12233add5dbd22e740cc4eab6dd1cc6c2824b9f24f47` |
