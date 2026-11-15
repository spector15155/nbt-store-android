# Startup review export

## Current trial: registered-store startup

Target result: `nbt-session-20261115-184658.log.txt` confirms both ResultAck(0) replies, `libNpmManager.so` mapped, `hmi-attempt` present and `hmi-arm` absent. HMI PID `262200` is unchanged across the post-start snapshot. The user confirms a visible menu entry and an open store screen with buttons. The snapshot's manager log is empty and status file absent, so CLI initialization and button actions still need verification. Do not repeat the launcher; the attempt remains journaled. Use Scan on the already open screen, then collect Check store and save the session log. Scan does not install, remove or enable plugins; it writes selection/status data and may report an empty catalog.

APK 0.14.32 provides **Install > Start registered store once** for the expired, unconsumed trial captured at 18:14 UTC. Update only the APK; the installed store and guard do not need replacement. Confirm this action once, then export the automatic post-start check report and session log. A refusal or unknown completion stops the sequence and retains its journal. Do not clear markers, reinstall or repeat the operation to bypass a failure.

The separate APK-pinned RAM build performs fresh DSI discovery, one fixed NpmManager/RO unload and, only after a matching ResultAck(0), one load under a newly issued private arm. It requires the exact reviewed firmware and plugin hashes. It records the old arm/checkpoint before retiring the expired permission, never leaves boot-attempt absent, and releases the shared settings lock before HMI can spawn the CLI. A permanent attempt journal blocks replay and advanced load-only sends. There is no general marker-reset command, arbitrary plugin input, remount, boot-file edit or HMI restart.

The 90-second deadline covers preflight and DSI; the newly issued permission still lasts at most 60 seconds. Host tests cover callback/reply ordering, stop markers, wrong handles, persistence failures, interruption, replay and real process contention. They use a stub for global sync, retaining real file fsync and locks. QNX builds, asset checks and APK compilation do not verify successful target startup, UI health or recovery.

## Previous load-only trial

The 17:12 log on APK 0.14.31 confirms `ARMED` and `TRIAL_ALLOWED`, followed by one PluginLoad and ErrorAck `4e500100`. The shared lock is no longer blocking the trial. This response matches the pinned HMI's duplicate-registration path, not a successful store start. `autoStart=no` does not imply that the app-manager registry has no entry.

The 18:14 report supplied the requested post-trial marker snapshot; another firmware export is not needed. The current route is documented above. See [the native review](../../nbt-plugin-manager/docs/REGISTERED_PLUGIN_START.md).

## Previous guard repair

The 16:41 log on APK 0.14.30 reached the installed guard but `arm` returned `PM016: Guard/manager lock unavailable`. Status before and after was `trial=0 attempt=0 disabled=0 manifest=1 usb_stop=0 hmi_arm=0`. Start was blocked before any helper upload or PluginLoad. Check's PM003 referred to the absent arm, not a failed plugin initialization.

The old guard and CLI used `fcntl` record locking under `/dev/shmem`, which [QNX 6.5 explicitly does not support](https://www.qnx.com/developers/docs/6.5.0SP1.update/com.qnx.doc.neutrino_user_guide/fsystems.html). Its RAM objects may also report a different file type. The composite old PM016 does not identify which check failed and is not proof of a competing process.

Bundled store 0.1.2-dev uses one checked, private, empty regular file, `operation.lock`, under the physical settings root for both writers. The file stays in place. Kernel ownership ends on close/process exit; there is no stale-file deletion or RAM fallback. Failures report path, phase and errno. Read-only settings are refused before lock creation; no volume is remounted by this check. The HMI library is unchanged.

APK 0.14.31 checks `NBTPM-GUARD-2 settings-operation-lock` before requesting permission. Both guard and CLI must be replaced through the bundled kit; an APK update alone leaves the old guard installed. For this supplied unarmed trial, use the aside-and-reinstall flow in [README](../README.md#review-stock-hmi-startup), keeping the aside copy. Do not use it to clear an unknown live trial or crash latch.

Then use **Check start permission**. Its pinned RAM helper reports mount flags, metadata and read-only `F_GETLK` results for the new and legacy lock paths, without creating or acquiring a lock. A normal absent arm reports `permission_missing` with zero DSI activity. Unsafe state or read-only settings remain a refusal. After confirmed Allow permission, choose Start once within the 60-second window and save the session log. No automatic retry or marker cleanup is added.

Tests exercise real local contention, crash release, unsafe files, unsupported locking, read-only settings and non-mutating diagnostics. The native guard/CLI share the same implementation. Host state tests retain real file `fsync` and record locks, but stub global `sync` to avoid the known WSL FUSE stall; this does not qualify target durability. QNX execution of the new lock and successful UI startup still need target confirmation.

## Earlier findings

The 16:30 log confirmed the alias fix and exposed a 300-second Android timeout outside SSH's supported range. APK 0.14.30 fixed both `arm` and `gate` calls to 120 seconds. See [PLUGIN_EXPORT_REVIEW.md](PLUGIN_EXPORT_REVIEW.md) and `tests/test_allow_one_start.py`.

The 13:22 log (`nbt-session-20261115-132250.log.txt`, APK 0.14.27) identifies the PM025 cause: `readlink_result=9 errno=0 bytes_hex=2f66732f7364613100`, which is exactly `/fs/sda1` followed by one NUL. There were zero DSI registrations or PluginLoad requests and RAM cleanup was confirmed. APK 0.14.28 and bundled store 0.1.1-dev accept that exact representation as well as the eight-byte form. Other targets, embedded NULs, additional bytes and readlink failures remain rejected. No alias or filesystem link is changed.

The fixed permission helper runs from RAM immediately after an APK update. The installed guard and HMI library require replacement too; use the existing aside-and-reinstall flow described in [README](../README.md#review-stock-hmi-startup). Keep the aside copy, stop on an installation error and restart the HU before trying the new library. An older installed guard can still report PM025 until replaced. The fix resolves this observed alias check; it does not explain ErrorAck code 1 independently or verify successful native startup.

Local validation includes the observed link-result regression, malformed-target rejection, manager state tests, QNX builds and APK asset/hash checks. A WSL guard-test run stalled in host FUSE `sync`; its state-machine rerun stubbed only process-global `sync`, leaving file `fsync` unchanged. Neither that rerun nor the other host tests establish target durability or recovery.

Use APK 0.14.27 over ENET: **Install > Check start permission**, then **Activity > Save session log**. No new arm or persistent installation is needed. This uses the updated, APK-pinned load helper in its separate `permission-check` mode, before loading vendor libraries or attaching DSI. It writes only its private temporary RAM transfer files, then removes them after confirmed completion. It never writes or consumes permission state or sends PluginLoad. A successful check is valid only at that instant.

The November 15 12:45 session stopped at `PM025: Unexpected /var alias target`; no arm was written. The older Start action still sent a PluginLoad and received operation 9, recorded as `unexpected_payload`. Neither event confirms store initialization. The original failure frame remains a regression fixture.

The 0.14.27 settings resolver kept exactly the same accepted `/var` layouts and added `readlink_result`, `errno` and bounded `bytes_hex`. The 12:45 log's `ls` output alone was insufficient to explain the rejection. The 13:22 diagnostic supplied the missing bytes and led to the narrow representation fix above.

Start now requires a successful, strictly parsed installed-guard status before RAM upload. Immediately before sending, the native helper checks the private, unexpired arm and matching boot checkpoint, approved firmware, installed manifest/library hashes, trial identity and stop markers. It does not consume the arm; the HMI constructor gate does that. Denial sends no PluginLoad. Existing one-shot latches remain in force; there is no automatic rearm or retry.

The reply parser recognizes ErrorAck operation 9 as a big-endian UInt16 sender handle, one error byte and at most 20 detail bytes. It requires the fixed handle and current endpoints. Generic Error operation 15 is also reported separately from ResultAck. A correlated reply logs at most 32 payload bytes. Error code 1 has no verified cause yet. Even a successful ResultAck does not verify UI health or recovery.

## Export libraries and startup evidence

Install the current APK, connect SSH over ENET, then open **Install > Export startup review ZIP**. Choose a local destination on the phone. Send the `nbt-startup-review-*.zip` only after the app reports a saved archive. Keep the session log if export fails.

This export supplies evidence for manual plugin startup and selective recovery. It reads process arguments on the SSH entry node and `hu-omap`, HMI memory mappings, bounded startup-directory inventories and a fixed list of configuration/binary candidates. It collects `libhmiplugin.so`, `libhmibase.so`, known watchdog/pathology candidates, `libhmicom.so`, `libsys_dsi_colibry.cpp-ne.so.8`, `libimp_sys_most_base_nbt.cpp-ne.so.17`, starter/watchdog configuration and known HMI/webserver launcher scripts where available. It does not follow paths supplied by their contents, scan arbitrary files, upload software or execute the collected files.

Version 0.14.11 uses the paths found in the November 15 export: `/bin/watchdog5-omap` and the `.cpp-ne.so.17` MOST library. It adds `libhmibase.so` in place of the absent `libhmiremoting.so`: both HMI and `libhmicom.so` import the UInt16 stream functions needed to verify the manual-load payload. The previous archive is complete even though optional candidates are absent; it does not need to be repaired. A further export supplies these specific missing libraries.

No HU files, mounts, plugin states, startup settings or running services are changed. Export does not enable the store or install a boot hook. The native firmware approval list stays empty.

## Check the manual-start service

APK 0.14.12 adds **Install > Check manual-start service**. Connect SSH over ENET, run this check once while parked, then use **Activity > Save session log**. The log includes a `MANUAL SERVICE` report and the native result frame. Another startup ZIP is not required for this check.

This action differs from the file export: it temporarily copies an APK-pinned executable (currently about 35 KiB, limit 1 MiB) and an ownership claim to flat private names under `/dev/shmem`. SSH streaming and a SHA-256 readback verify the transfer. The separate process pins the actual DSI and MOST library hashes, opens `MOSTSubSystem.DSYSMOSTServer` 4.5 and subscribes to three attributes: device ID, communication state and registry. It does not register a MOST client/controller, send a MOST message, load a PluginApp or change startup policy. Vendor library code runs in the helper process, not HMI. This is an experimental native diagnostic, not a guarantee of zero risk or a qualified launcher.

The process has a 20-second monotonic timeout covering library loading and subscriptions. A confirmed process exit permits removal of only its own two RAM files. Unknown execution completion or a changed SSH connection leaves them alone; there is no automatic retry, reconnect, replay or kill of another process. The existing static recovery probe and its dependency restrictions are unchanged. This dynamic discovery probe needs the QNX loader and shared libraries; failure to start is reported.

APK 0.14.13 fixes RAM staging on QNX ksh: `unset` returns a nonzero status for an already absent parameter, so an unconditional `unset LD_PRELOAD` under `set -e` could silently stop both discovery and recovery staging. The script now checks whether the parameter exists, removes it only when needed and verifies its absence. Failure still blocks execution. Shell failures before `exec` emit `NBTPM-RAM-FAIL-1 phase=... exit=...` to the session log. The November 15 08:01 log stopped at the RAM claim; no diagnostic executable was transferred or started in that attempt. See the [QNX ksh builtin reference](https://www.qnx.com/developers/docs/6.5.0SP1/neutrino/utilities/k/ksh.html).

APK 0.14.14 removes the RAM wrappers' dependency on `id`, absent on this HU (08:15 log: `phase=identity exit=42`). Both wrappers now share the initial installer's `pidin -p "$$" -F '%a %W'` root check. It requires a matching shell PID, effective UID `0` and no extra fields; a failed query, absent PID or conflicting/non-root result blocks RAM writes. `%W` is the numeric effective UID in the [QNX pidin reference](https://www.qnx.com/developers/docs/6.5.0SP1.update/com.qnx.doc.neutrino_utilities/p/pidin.html). Native startup approval and the diagnostic executables are unchanged.

The 08:27 log confirms RAM staging, SHA-256 readback, native execution and cleanup. Library pins passed, but `dlopen` returned `Library cannot be found` before any DSI attachment. APK 0.14.15 supplies the fixed process-local library path `/boot/lib:/lib:/usr/lib:/fs/sda0/opt/sys/lib`, a subset of the actual `starter.cfg` paths with no current-directory or inherited entries. It enables `DL_DEBUG=libs` only for the discovery process and clears `LD_DEBUG_OUTPUT` so loader diagnostics go to stderr, not a HU file. An uncleared destination blocks execution. Long diagnostic text retains its final lines within the session-log entry budget. No global library path, firmware, services or startup policy is changed. See [QNX dlopen dependency search and diagnostics](https://qnx.com/developers/docs/6.5.0SP1.update/com.qnx.doc.neutrino_lib_ref/d/dlopen.html).

The 08:39 log confirms library loading, DSI attachment and subscriptions. APK 0.14.16 fixes the callback decoder: the live IPC buffer has separate capacity and received length, with cursor zero. It uses actual received bytes, rejects lengths beyond allocation or the diagnostic limit, and does not skip an assumed 16-byte header. `NBTPM-MANUAL-DISCOVERY-2` reports both `last_capacity` and `last_size`; the app refuses older or inconsistent success frames. For a rejected payload with valid metadata, the log contains at most 32 prefix bytes from that fixed attribute. Native startup remains unavailable.

The 08:54 log confirms successful discovery on APK 0.14.16: local MOST device `0x2000`, raw communication state `1`, one HMIControl candidate at `0x201B`/instance `1`, and confirmed cleanup. The exact result frame is retained in `tests/fixtures/manual-discovery-ipc-complete.txt` as a parser regression fixture; it contains no phone IP, VIN, credentials or loader trace. Tests accept its discovery result while rejecting mutated activation claims, broadcast targets and invalid lengths. This snapshot is not persisted as a future connection target or startup permission. No APK update or repeated collection is required just to confirm this result.

`complete` means three attribute values were decoded, including a bounded list of HMIControl candidates. It does not prove the load function is permitted, select among ambiguous services, approve firmware, verify recovery or start the store. Failure reports retain the fixed stage and last update type/size/cursor/error fields. Native firmware approval remains empty.

The asset is rebuilt explicitly from the independent native project, then pinned locally:

```sh
make build/lab/nbtpm-manual-discovery
python tools/build_transport_probe_asset.py ../nbt-plugin-manager/build/lab/nbtpm-manual-discovery
python tests/test_transport_probe.py
python tests/test_transport_probe_asset.py
python tests/test_transport_ram_scripts.py
```

Run the `make` command in `nbt-plugin-manager` with the QNX toolchain; run the Python commands in the Android repository. The asset builder checks the ARM executable, QNX interpreter and discovery markers and rejects sender/activation symbol markers. These checks supplement source review; they do not prove arbitrary native code harmless. The APK never takes this executable from a selected store ZIP.

## Check DSI request/reply

APK 0.14.17 adds **Install > Check DSI request/reply**. Connect ENET SSH, run it once while parked, then use **Activity > Save session log**. No new startup archive or repeat of the separate discovery button is needed. This action repeats discovery inside its own new DSI connection.

The separate pinned `registration.bin` uses the same RAM ownership, hash readback and connection-generation checks as discovery. It then sends only `registerMOSTClientExt` (DSI request `0xF`) with the fixed trace label `NbtPmTransportCheck`. A six-byte registration reply must match this process's request sequence and identify a non-refused client with a valid device address. On acceptance it submits `unregisterMOSTClientExt` (request `0x10`, the same registration sequence, empty payload). The latter has no removal acknowledgement: `complete` means the registration reply was verified and unregister was submitted, not that server cleanup was confirmed.

The helper never sends `processMessage`, registers a device/controller, changes communication control, loads a plugin or enables startup. Registration changes temporary service state, so this action is not a read-only collector or a zero-risk guarantee. A 20-second process deadline includes loading and requests. An unknown result is not retried or replayed. Private RAM files are cleaned only after confirmed execution completion on the same ENET SSH connection. The session report distinguishes registration/refusal, stream errors, a timeout and unregister submission failure; native metadata includes the actual reply sequence and length. The existing discovery and static recovery APK assets are unchanged.

The 09:36 log from APK 0.14.17 confirms request F was sent and a six-byte direct reply arrived with the matching sequence, capacity 128, cursor zero, no stream error and type `0x200` (`RESULT_OK`). The old helper incorrectly applied the attribute-only `0x202` decoder, so it did not decode the client ID or submit unregister. Its `registered_client=4294967295` is the initial value, not an observed refusal. RAM cleanup was confirmed. APK 0.14.18 uses a separate registration decoder requiring exactly `0x200`, reply ID `0x80000000`, the matching sequence and six bounded payload bytes. Attribute decoding still requires `0x202`. The original failure frame is retained as a regression fixture; it must not be reinterpreted as success.

The 09:49 log on APK 0.14.18 completes the registration check: one request F, matching reply, accepted client `93` with assigned device address `0x205D` (`8285`), one unregister request with `send_rc=0`, and confirmed RAM cleanup. No MOST messages or plugin loads were requested. Unregister submission has no removal acknowledgement. The device-ID attribute remains `0x2000`, and HMIControl is `0x2023`/instance 1: these are distinct values. Keep the assigned client address separate; do not substitute the device-ID attribute, infer an allocation formula or retain addresses after disconnect. The exact successful frame is in `tests/fixtures/manual-registration-ipc-complete.txt`. No repeat or APK update is needed to confirm this check.

The proposed `PluginLoad/GetInterface` check is not shipped: the inspected loader decoder accepts operations 6 and 7 and rejects other operations. A generic MOST base `onGetInterface` also enters an unsupported-operation handler. Offline review of the pinned HMI identifies `HMIVersionInfo` as FBlock `0xCF` function `0xC04`: operation 1. Payload `00 00` selects the string list and a Status `0xC` reply. The source address is the registration-assigned device address, a Status requires information `0x80000001`, and the default non-async send is transmission type 0 with variant tag 1 and value 0. A plain device-address target uses MOST tag 0. Readiness is communication-state word `1` at the proxy plus data-state `2` from that same `RESULT_DATA_OK` update. The halfword echoed by the getter is the device address at DSI frame offset 4, not the MOST tag. APK 0.14.19 added **Install > Check HMI version route** and subscribed before registration. The 11:24 log sent one Get and timed out with no `0x80000001` callback; HMI still answered a second registration. APK 0.14.20 subscribes once after registration is accepted, then sends one Get with payload `01 00`. That payload asks the stock writer for Status without walking the version-string list. `00 00` remains the string-list payload and is not sent. The helper accepts one correlated Status or error, then submits one unregister. There is no retry, broadcast, PluginLoad, or startup change. A Status does not approve store launch. The compiled firmware approval list remains empty. See the HMIVersionInfo section of [STOCK_PLUGIN_LOADER.md](../../nbt-plugin-manager/docs/STOCK_PLUGIN_LOADER.md).

```sh
# In nbt-plugin-manager, with the QNX toolchain:
make build/lab/nbtpm-manual-registration
# In this Android repository:
python tools/build_transport_probe_asset.py ../nbt-plugin-manager/build/lab/nbtpm-manual-registration --registration
make -C ../nbt-plugin-manager build/lab/nbtpm-manual-version
python tools/build_transport_probe_asset.py ../nbt-plugin-manager/build/lab/nbtpm-manual-version --version
python tests/test_registration_probe.py
python tests/test_version_probe.py
python tests/test_transport_probe_asset.py
python tests/test_transport_ram_scripts.py
```

## Limits and interpretation

- ENET SSH and the same connection generation are required throughout. Collection has a three-minute deadline and no automatic retry.
- Regular files only, with no symlink in the path, root ownership and no world-write or special permission bits. QNX name-special objects are refused. Metadata is compared before and after reading; this is not an atomic filesystem snapshot.
- Each binary is limited to 16 MiB and must have an ARM ELF32 header. Each configuration/script is limited to 256 KiB and must be UTF-8 text without NUL. Total accounted input is limited to 64 MiB. Individual SSH text output is also bounded.
- Directory inventories contain at most 64 names per fixed directory; oversized names and truncation are explicit. They are discovery hints, not commands or automatically followed references.
- Every candidate gets a status in `review.json`. Missing, unsafe and unsupported files are not exported. A completed ZIP can therefore contain gaps; `all_checks_available` remains false if checks fail. It never means recovery is verified.
- Text is redacted using the session-log rules. Process arguments and configuration can still contain identifiers or secrets not recognized by those rules. Review before sharing. Binaries are proprietary and are not text-redacted. Nothing is sent automatically.
- Source hashes identify the original bytes. Export hashes identify archive contents; these can differ for redacted text.
- `review.json` is written last with `schema=NBTPM-STARTUP-REVIEW-1` and `archive_complete=true`. If the export fails, the phone may retain a partial ZIP. Do not use it as a complete review archive.

## What follows

The supplied logs establish live service discovery, accepted DSI registration and unregister submission. APK 0.14.21 sends one parked HMIVersionInfo Get with payload `01 00` only after registration is accepted and information `0x80000001` is subscribed. The 11:42 log showed that information arriving as type `0x200`; APK 0.14.20 ignored it because it required `0x202` and then hit the SSH output limit by logging every message. Unrelated messages are no longer logged. A matching Status shows that this route answered. It does not approve store launch, autostart, or PluginLoad. The manager manifest already uses `autoStart=no`. Permission to invoke the load function, a native startup trial and subsequent boot without replay remain unqualified. Package records, rollback and selective quarantine still need qualification; a report or elapsed uptime alone cannot approve them.

## Local verification

```sh
python tests/test_startup_review_archive.py
python tests/test_qnx_read_scripts.py
python tests/test_firmware_review_archive.py
python tests/test_hu_collector.py
```

The tests use synthetic SSH endpoints or temporary host files. They never connect to a HU. A phone/HU export is still required to establish the actual layout and collection coverage.
