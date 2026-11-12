# Initial manager installation

The Android installer places manager files in their final locations. It is experimental and has not been tested on a real HU. An unqualified native library can crash HMI before its startup checks run.

The compiled firmware allowlist and one-shot arm checks are unchanged. The allowlist is currently empty: the result is **installed, HMI startup blocked**, not a working store entry. Installation does not approve firmware, arm the plugin, configure boot recovery or restart HMI.

## Build the kit

Build the separate native project with `-LabBuild`, then run from this Android project:

```powershell
python tools/build_manager_bundle.py --manager-root ../nbt-plugin-manager --output build/nbtpm-initial-setup.zip
```

Use a current kit: `nbtpm-inspect capabilities` must advertise `NBTPM-INSPECT-2 fingerprint readonly`. An older or nonexecutable diagnostic tool is refused before the application volume becomes writable.

The ZIP contains `bootstrap.npm` and eight fixed payloads, with no installer scripts. Android uses its own packaged installer. Hashes prove integrity, not publisher identity. Use a trusted local build: its diagnostic executable will run as root. Distribute the native LICENSE and NOTICE alongside a kit.

## Phone workflow

1. **Package → Choose manager setup ZIP:** validate and cache the kit locally.
2. **Access:** connect using an independently verified SSH host key.
3. **Review → Check HU for initial setup:** read-only QNX/node/root/layout and conflict checks on hu-omap.
4. Within 60 seconds, choose **Install manager to HU** and confirm the actual verified SSH endpoint and effects. The kit and target are checked again before transfer.
5. Read Activity. Only verified copies and read-only restoration produce an installed result. There is no automatic restart or retry.

This is an initial installer. Existing core/plugin directories, a device profile, guard state or unresolved setup lock block installation. It does not update an existing manager or overwrite unmanaged files.

## Final paths

- `/fs/sda0/opt/nbtpm/`: manager, diagnostic reader, boot guard and bootstrap manifest.
- `/fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager/`: library, manifest, XML and two resource ZIPs.
- `/var/opt/nbtpm/device.conf`: exact diagnostic fingerprint with `deny-local-packages`. A fingerprint identifies files; it does not qualify the ABI or permit unsigned package changes.

Temporary RAM uploads and same-volume transaction directories allow verification before publication. The complete plugin directory is published last. SFTP uploads are read back; persistent copies are compared with `diff`. The installer executes only the diagnostic reader, never the manager or boot guard. It temporarily remounts `/fs/sda0` writable, then verifies its read-only flag independently with `statvfs`.

## Failures

The initial baseline is **manager absent**, so there is no old manager version to back up. Handled failures quarantine only operation-owned published directories and remove only the profile created by this operation. Factory plugins and Android Auto are not installation targets. Transaction files are retained as evidence.

The journal is `/var/opt/nbtpm-bootstrap-<operation>.state`. The setup lock and `volume-uncertain` marker prevent silent retries after incomplete or ambiguous changes. Power loss, SIGKILL or lost SSH can prevent cleanup; this is not independent boot recovery. Directory durability and actual power-loss behavior remain untested on hardware.

A private phone receipt is saved before transfer. **Check previous setup operation** compares the journal and bootstrap manifest to the receipt; it does not revalidate every payload, prove UI startup or clear recovery state. Legacy inactive-staging receipts remain readable. Passwords are not saved. Transaction cleanup/quotas are not implemented. Missing SFTP support stops delivery without an unverified fallback.

Tests cover bundle rejection, protocol parsing and the transaction in temporary POSIX trees with mocked QNX commands. Native QNX ARM builds and Android assembly/lint are checked separately. None of these checks establish safe installation or a working store on your HU.
