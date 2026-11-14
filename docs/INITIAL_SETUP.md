# Installation over ENET

Use the bundled kit selected by default, or a trusted local manager ZIP. Connect existing ENET SSH first. The app uses the same QNX node route and SFTP/shell-streaming approach inspected in nbt-aa-installer-v0.5.apk. A successful copy does not establish native HMI compatibility.

## Two installation actions

- **Install diagnostics** deploys four helper files under `/fs/sda0/opt/nbtpm`, creates a deny-by-default device profile and leaves the HMI plugin on the phone. Existing helper/profile/recovery state blocks a fresh helper installation.
- **Install plugin files** transfers the five PluginApp files and publishes `/fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager` next to NbtAad. Existing diagnostics can remain installed. Existing NpmManager, pending/uncertain operations, unresolved plugin locks and unsupported layouts are refused.

Neither action restarts HMI, changes Android Auto, modifies boot scripts or bypasses the native firmware gate. The current native allowlist is empty: plugin files can be installed, but this does not create a working store menu item.

The supplied 2026-11-14 log shows diagnostics installed successfully at 12:52:26 UTC. The following plugin action stopped before its first upload with `Invalid staging directory`. It does not show a completed plugin installation. Installing the diagnostics again is not needed for that state; use the separate plugin action after checking the current target.

The later `nbt-session-20261114-144654.log.txt` confirms a completed 0.14.4 plugin-file installation on hu-omap at 14:46:49 UTC: all five shell uploads/readbacks succeeded, the script returned `PLUGIN_INSTALLED`, and Java cleanup received `NBTPM-READONLY-REMOUNT-ACK`. SFTP was unavailable and the expected shell fallback worked. The user reports HMI started successfully afterward. This is one-device evidence of file delivery and reported stock-HMI startup, not proof that NpmManager's constructor/init ran, that its menu works, or that independent recovery is qualified. No native allowlist entry was added.

`nbt-store-check-20261114-152919.txt` confirms all nine files match the kit, root ownership, expected permission bits, no plugin installation lock and HMI PID 262200 observed before/after the mapping read. HMI reports `opt/hmi/bin/zipped/HmiMain3D`. Version 0.14.5 incorrectly rejected the HU's known `/var` alias, leaving startup markers and logs unreadable while suggesting firmware review. Version 0.14.6 fixes that read-only path policy and reports unreadable markers as a blocking diagnostic gap. Reinstalling matching files is unnecessary.

`nbt-store-check-20261114-162410.txt` confirms the `/var` correction: the device profile is present; pending, uncertainty, disable, arm, attempt and bootstrap-lock markers are absent. All nine installed files still match. HMI PID 241722 is observed before/after mapping collection. All three regular firmware files were hashed; no required BMW symbols were missing from the compared binaries. Manager log/status are absent and native startup remains unverified. The zipped HMI path reports a non-regular `n` type and is deliberately not read; the other runtime-path candidate is absent. Neither is treated as permission to read special objects or change firmware.

## Delivery and verification

After a successful installation and the next normal HMI start:

1. Connect the phone over ENET and connect SSH in the app.
2. Select the same bundled or local kit used for installation.
3. Open **Install > Check store**. No reinstall or manual SSH command is needed. The firmware comparison can take a few minutes.
4. Read the file counts, HMI observation, startup markers and next action on that page.
5. Use **Save check report** to export the snapshot. The last completed report also remains in private phone storage across app restarts.

The report includes SHA-256 observations for five plugin and four helper files, file ownership/permissions, the plugin installation lock, HMI process identities before/after a QNX `pidin memory` snapshot, recovery markers and bounded manager log/status excerpts. It uses fixed read-only commands without SFTP, uploads, remounts, manager execution, activation or HMI restart. A changed SSH session discards the result. Unavailable tools or unreadable files remain unconfirmed. Older reports remain dated snapshots, not live connection indicators.

The full app check also includes fixed path/link metadata and firmware file hashes/symbol comparisons under a shared three-minute deadline. The runtime-path candidate is `/fs/sda0/opt/hmi/bin/zipped/HmiMain3D`; unreadable or linked candidates remain unconfirmed. No process-provided path becomes a shell command. Mapping exports retain bounded `.so` rows rather than physical-memory noise.

Read-only commands accept a `/var` directory alias only when physical resolution reaches the fixed `/fs/sda1` directory and `/fs` and `/fs/sda1` are real directories. Links below that root, including manager state directories and log files, remain refused. Unknown marker states are included in report notes and cannot produce a proceed message. Installation/write policies and native startup gates are unchanged.

## Export firmware for offline review

Use **Install > Export firmware review ZIP** while ENET SSH is connected, then choose a local phone destination. Version 0.14.7 streams only `FILES`' three fixed regular paths: `HmiMain3D`, `libAppFramework.A.so` and `libCoreFramework.A.so`. No ZIP or helper is uploaded, and no firmware is executed, replaced or restarted. This export is separate from the store kit and cannot enable its native gate.

The ZIP has `firmware/<name>` entries and a final `review.json` (`NBTPM-FIRMWARE-REVIEW-1`). Each file has bounded numeric metadata before/after the read, a SHA-256 digest and an ARM ELF32 LE header check. Root ownership, no special mode bits/world write, a 128 MiB per-file metadata bound, a 256 MiB total read budget and a shared three-minute read deadline are enforced. The existing no-symlink guards apply. Metadata timestamps have `ls` precision; the snapshot is not atomic or ABI qualification.

The request is tied to the SSH generation at document selection. A disconnect, changed source, oversized/short stream, wrong ELF, failed read or phone write error stops export without retry. Failed source validation never writes the completion manifest. A later destination failure can still leave a partial ZIP, so require both app-reported success and a valid ZIP with complete `review.json` before using it. No existing phone document is automatically deleted. Successful export includes firmware hashes for offline analysis, not recovery approval.

Library mapping and historical logs do not prove current `create`/`init` execution. This check neither qualifies the firmware nor opens the native gate. The separate **Compare HMI binary** action reads required firmware files; an absent optional `bin/zipped/HmiMain3D` copy no longer reports required-file collection as incomplete.

The kit has one manifest and eight fixed payloads. Scripts come from the APK, not from the ZIP. Archive bounds, hashes and ARM ELF headers are checked on the phone. These checks establish integrity, not publisher identity or firmware ABI qualification.

Diagnostic staging is `/fs/sda0/opt/nbtpm-setup-<32 hex digits>`; plugin staging is `/fs/sda0/opt/nbtpm-plugin-<32 hex digits>`. Each directory is private (0700). Remote transfer addresses may have the fixed `/net/hu-omap` prefix. One shared validator checks the directory and its permitted file set before the volume is remounted.

SFTP is tried once until subsystem failure is established for the SSH session. The installer then uses guarded shell streaming on hu-omap. Metadata/refusal errors after SFTP connected do not trigger an overwrite through shell fallback. Shell writes refuse existing files/symlinks, check private staging ownership, and verify bounded readback size and SHA-256. A changed source, session or failed readback stops publication.

A Java-side staging transaction attempts read-only restoration after staging creation, upload, validation or final-script failure. This covers failures before the native installer script starts. Changed/lost SSH prevents confirmation and is reported; no automatic reconnect or replay occurs. Remount acknowledgement alone is not an independent filesystem-durability or power-loss guarantee.

## Plugin publication and failures

All five plugin files are copied and verified in a private directory outside the HMI plugin tree, then published as one directory. Handled publication failures quarantine only files attributable to that operation. Android Auto is not a destination. No partially copied NpmManager directory is exposed by the copy phase.

The plugin journal is `/fs/sda0/opt/nbtpm-plugin-<operation>/install.state`. The cooperative lock is `/fs/sda0/opt/nbtpm-plugin.lock`. Failed/unconfirmed read-only restoration or rollback retains the lock. Do not delete an unknown lock or automatically retry. Successful/handled-failure lock records and staging remain under that operation for inspection.

The diagnostic journal remains `/var/opt/nbtpm-bootstrap-<operation>.state`, with its existing setup lock and uncertainty marker. An existing transaction-base directory is not by itself a failed transaction; individual pending state and operation records matter. No historical staging, backups or recovery evidence are automatically erased.

The phone saves an unconfirmed operation receipt before delivery and updates it only after confirmed completion. Errors include the operation reference and cleanup failures in the session log. A closed connection, timeout, interrupted script or power loss can leave unconfirmed state; host tests cannot establish independent boot recovery.

## Build and checks

Build a native kit with `tools/build_manager_bundle.py` from a trusted native build. The diagnostic executable must advertise `NBTPM-INSPECT-2 fingerprint readonly`. License/notice distribution and native qualification remain the native project's responsibility.

Host checks:

```sh
python tests/test_staging_transfer.py
python tests/test_plugin_install.py
python tests/test_final_install.py
python tests/test_enet_status.py
python tests/test_store_verification.py
python tests/test_hmi_binary_check.py
python tests/test_qnx_read_scripts.py
python tests/test_firmware_review_archive.py
```

The Java checks exercise production path validation, no-SFTP transfer and the full controller using in-memory SSH. Script checks rewrite HU paths into temporary trees and simulate QNX tools/failures. None accesses a vehicle. Actual target installation, loader behavior, disconnect recovery and power loss remain unqualified.
