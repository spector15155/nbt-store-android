# Read-only HU report

This is the first investigation step before native store installation. It does not approve a firmware profile or unlock HMI startup.

## Collect and save

1. Select ENET or existing CarPlay Wi-Fi and choose **Connect automatically**. Confirm a new SSH key once; remembered keys are checked thereafter. SSH activation is a separate ENET-only optional operation and is not part of collection. See [WIRELESS_ACCESS.md](WIRELESS_ACCESS.md).
2. Open **Activity → Collect HU report**. Shortcuts are also available on SSH and Install.
3. Wait for completion. The collector reads through the existing connection and routes to `hu-omap` when SSH terminates on `hu-jacinto`.
4. Choose **Save report JSON** and select a destination in Android's document picker. No report is sent automatically. A cloud destination selected in the picker is managed by that provider.

The report stays in phone memory until another collection or activity recreation. It can be saved after disconnecting. A new collection clears the previous in-memory report. Screen recreation during export requires recollection; an interrupted export may leave an empty or partial destination document. Passwords are not retained.

## Store plan report

Activity → **Collect store plan report**, then **Save store plan JSON**. The same action is on the SSH page after a connection. This runs the HU report above and then one extra read-only script. The saved file uses schema `NBTPM-STORE-PLAN-1`.

The extra section records tool paths, `ls -ldn` of `/opt`, `/fs/sda0`, `/var` and `/mnt`, `df` and filtered `mount` text, USB directory names under `/mnt/umass*`, presence of `NBT_SAFE_MODE`, package directory names, plugin directory names, and whether two fixed boot scripts contain known marker text. It does not print those scripts, remount a volume, install software, or execute anything from USB. Mount text is not a `statvfs` proof. `native_compatibility_verified`, `recovery_verified` and `boot_integration_verified` stay false.

Send that JSON back before changing the firmware allowlist, device profile, or boot path. A partial readiness section can still contain the firmware report.

## Contents

Schema: `NBTPM-HU-REPORT-1`.

- App version, UTC collection time and sanitized QNX release/architecture.
- SHA-256, size, owner, permissions and the first 52 ELF-header bytes for `HmiMain3D`, `libAppFramework.A.so` and `libCoreFramework.A.so` at fixed paths.
- Combined fingerprint using the same three-hash algorithm as the native manager. All three ordered file records must be valid for this field to be present.
- Presence-only states for manager/Android Auto manifests, the device profile, pending transaction, setup lock and native recovery/arm markers. Transport and fallback metadata precision are recorded in `states`.
- Explicit `native_compatibility_verified=false` and `recovery_verified=false`, completion status and fixed issue codes.

VIN, MAC, IP address, SSH endpoint/key fingerprint, username/password, Wi-Fi configuration, logs and profile contents are not collected. Firmware binaries are streamed into a hash on the phone; their contents are not saved or included in JSON, apart from the bounded ELF header.

## Boundaries

Node identification selects direct execution on `hu-omap` or `on -f /net/hu-omap`. Diagnostic scripts use inline `/bin/sh -c`, without depending on forwarded stdin. Runtime data uses `uname -s`, `-r`, `-m`, `-p`; hardware and processor names are handled separately. Stdout is parsed separately from stderr.

File access prefers SFTP `lstat`/`get`. If the SFTP channel cannot open/connect, a finite allowlist of shell commands checks fixed path ancestors, obtains numeric `ls -ldn` metadata and streams file bytes through `cat` into SHA-256 on the phone. Before/after metadata must match; bytes are never cached or logged. No helper is uploaded. Marker presence is queried in one fixed shell script. There are no installs, remounts, process-control commands, recovery-state changes or relay calls.

The hashing phase is limited to 90 seconds, 128 MiB per file and 256 MiB total. File metadata is compared before/after reading. Symlinks, unexpected architectures and changed files are refused. This is not an atomic filesystem snapshot. Shell fallback uses the timestamp precision available in `ls` output, weaker than SFTP metadata; the report records that limit. Failed SSH identification stops collection. Missing files, unsupported shell output or unavailable metadata produce a partial report. Cancellation or a changed SSH session discards the in-progress report.

Volume read-only state and runtime HMI health are not established by this collector. The volume-mode field records that it was not collected without native execution. File identity does not establish ABI compatibility, safe loading or independent recovery.

The supplied 0.12.0 session confirms node routing, but SFTP channel startup failed and the shell lacked `printf`. Version 0.12.1 uses `echo` for fixed text framing; binary firmware still streams through `cat`. Host script tests run with `printf` deliberately unavailable. Complete real-HU collection needs another check. A partial report without firmware hashes cannot identify the native firmware profile. The collector does not upload a helper or activate SSH. Save the [session log](SESSION_LOG.md) for phase-specific errors and stderr; raw remote errors are not copied into report JSON.

SFTP-free collection does not provide an installation transport. Initial installation still requires SFTP. State prechecks do not test that subsystem or installation-parent permissions; both are checked before RAM staging or final-path writes.

## Host checks

```sh
python tests/test_hu_report.py
python tests/test_hu_collector.py
```

These tests use synthetic firmware and a fake SSH/SFTP transport. They never access a vehicle or change a real mount.

## Android export check

Build `:app:assembleDebugAndroidTest`, install both debug APKs on an API 29+ emulator, then run:

```sh
adb -s emulator-5554 shell am instrument -w dev.nbt.workbench.test/dev.nbt.workbench.ReportExportInstrumentation
```

The check supplies a synthetic report and intercepts the document-picker result. It verifies the app's save button, callback and actual ContentResolver write, then deletes its own fixture document. It uses no SSH or vehicle. It does not test interaction with the system picker or cloud providers. Production export supports API 26+.
