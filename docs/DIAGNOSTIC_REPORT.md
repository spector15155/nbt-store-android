# Read-only HU report

This is the first investigation step before native store installation. It does not approve a firmware profile or unlock HMI startup.

## Collect and save

1. Select ENET or existing CarPlay Wi-Fi and establish an existing SSH session with a verified host key. SSH activation is a separate ENET-only optional operation and is not part of collection. See [WIRELESS_ACCESS.md](WIRELESS_ACCESS.md).
2. Open **Activity → Collect HU report**. Shortcuts are also available on SSH and Install.
3. Wait for completion. The collector reads through the existing connection and routes to `hu-omap` when SSH terminates on `hu-jacinto`.
4. Choose **Save report JSON** and select a destination in Android's document picker. No report is sent automatically. A cloud destination selected in the picker is managed by that provider.

The report stays in phone memory until another collection or activity recreation. It can be saved after disconnecting. A new collection clears the previous in-memory report. Screen recreation during export requires recollection; an interrupted export may leave an empty or partial destination document. Passwords are not retained.

## Contents

Schema: `NBTPM-HU-REPORT-1`.

- App version, UTC collection time and sanitized QNX release/architecture.
- SHA-256, size, owner, permissions and the first 52 ELF-header bytes for `HmiMain3D`, `libAppFramework.A.so` and `libCoreFramework.A.so` at fixed paths.
- Combined fingerprint using the same three-hash algorithm as the native manager. All three ordered file records must be valid for this field to be present.
- Presence-only states for manager/Android Auto manifests, the device profile, pending transaction, setup lock and native recovery/arm markers.
- Explicit `native_compatibility_verified=false` and `recovery_verified=false`, completion status and fixed issue codes.

VIN, MAC, IP address, SSH endpoint/key fingerprint, username/password, Wi-Fi configuration, logs and profile contents are not collected. Firmware binaries are streamed into a hash on the phone; their contents are not saved or included in JSON, apart from the bounded ELF header.

## Boundaries

The only remote shell commands are node identification and `uname -s`, `uname -r`, `uname -m`. File access uses SFTP `lstat` and `get` with fixed paths. There are no uploads, installs, native diagnostic execution, remounts, process-control commands, recovery-state changes or relay calls.

The hashing phase is limited to 90 seconds, 128 MiB per file and 256 MiB total. File metadata is compared before/after reading. Symlinks, unexpected architectures and changed files are refused. This is not an atomic filesystem snapshot. Failed SSH identification stops collection; unavailable SFTP, individual files or marker metadata produce an exportable partial report. Cancellation or a changed SSH session discards the in-progress report.

Volume read-only state and runtime HMI health are not established by this collector. The volume-mode field records that it was not collected without native execution. File identity does not establish ABI compatibility, safe loading or independent recovery.

The SFTP subsystem and actual node routing still need real-HU validation. A partial report without firmware hashes cannot identify the native firmware profile. The collector does not work around missing SFTP by uploading a program or activating SSH.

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
