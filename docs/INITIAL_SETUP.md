# Installation over ENET

Use the bundled kit selected by default, or a trusted local manager ZIP. Connect existing ENET SSH first. The app uses the same QNX node route and SFTP/shell-streaming approach inspected in nbt-aa-installer-v0.5.apk. A successful copy does not establish native HMI compatibility.

## Two installation actions

- **Install diagnostics** deploys four helper files under `/fs/sda0/opt/nbtpm`, creates a deny-by-default device profile and leaves the HMI plugin on the phone. Existing helper/profile/recovery state blocks a fresh helper installation.
- **Install plugin files** transfers the five PluginApp files and publishes `/fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager` next to NbtAad. Existing diagnostics can remain installed. Existing NpmManager, pending/uncertain operations, unresolved plugin locks and unsupported layouts are refused.

Neither action restarts HMI, changes Android Auto, modifies boot scripts or bypasses the native firmware gate. The current native allowlist is empty: plugin files can be installed, but this does not create a working store menu item.

The supplied 2026-11-14 log shows diagnostics installed successfully at 12:52:26 UTC. The following plugin action stopped before its first upload with `Invalid staging directory`. It does not show a completed plugin installation. Installing the diagnostics again is not needed for that state; use the separate plugin action after checking the current target.

The later `nbt-session-20261114-144654.log.txt` confirms a completed 0.14.4 plugin-file installation on hu-omap at 14:46:49 UTC: all five shell uploads/readbacks succeeded, the script returned `PLUGIN_INSTALLED`, and Java cleanup received `NBTPM-READONLY-REMOUNT-ACK`. SFTP was unavailable and the expected shell fallback worked. The user reports HMI started successfully afterward. This is one-device evidence of file delivery and reported stock-HMI startup, not proof that NpmManager's constructor/init ran, that its menu works, or that independent recovery is qualified. No native allowlist entry was added.

## Delivery and verification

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
```

The Java checks exercise production path validation, no-SFTP transfer and the full controller using in-memory SSH. Script checks rewrite HU paths into temporary trees and simulate QNX tools/failures. None accesses a vehicle. Actual target installation, loader behavior, disconnect recovery and power loss remain unqualified.
