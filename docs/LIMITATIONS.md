# Limits and next steps

| ID | Status | Requirement |
| --- | --- | --- |
| AW001 | Experimental | Vehicle confirmation precedes relay activation; automatic SSH discovery follows provider success. Explicit existing-SSH search skips activation. No automatic relay retry. A supplied 0.12.0 log reached the provider but aborted on log kind handling, corrected in 0.12.1. Full activation and firmware behavior remain unqualified. |
| AW002 | Partial | ENET identifies vehicles through UDP 6811 and checks diagnostic TCP 6801 without requiring SSH or manual IP. Limited/link broadcasts and on-link gateway queries are supported; control 0x0011/0x0012 replies require complete identity fields. No full /16 scan. Replies are unauthenticated; SSH banners do not identify a trusted HU. Ethernet tethering and real-car qualification remain pending. |
| AW003 | Partial | Bundled snapshot and optional local manager ZIP use the fixed bootstrap schema and integrity checks. Publisher signatures, resource semantics and firmware ABI qualification remain pending. General third-party plugin installation is unavailable. |
| AW004 | Experimental | Initial manager installation writes final helper/plugin directories with a journal, verified copies, initial-only refusal, failure quarantine and RO verification. No HMI restart, boot hook or native firmware-gate bypass. Real HU installation and independent recovery remain unqualified. |
| AW005 | Implemented | SSH host-key checks enforced. New keys require first-use confirmation; remembered endpoint key changes are refused. Only public fingerprints are persisted. Custom credentials are not persisted; standard NBT credentials are bundled. Output capped at 64 KiB; command timeout 15 seconds. |
| AW006 | Partial | Read-only HU report JSON and redacted session-log export implemented. Report JSON excludes VIN, MAC, SSH endpoint, credentials, profile/log contents and firmware binaries. Session logs may include addresses and remote text, with recognized sensitive values redacted. Private phone persistence is bounded and best effort. Debugger attachment remains pending. |
| AW007 | Unsupported | vLinker BM Bluetooth diagnostic adapters do not have a documented transparent IP/SSH transport. Require a proven transport implementation before enabling this option. |
| AW008 | Pending | APK build and Android Lint are configured with SDK 35/JDK 17. Phone tests remain: lifecycle, Ethernet loss, authentication failure, host-key changes, and output limits. |
| AW009 | Removed | CarPlay Wi-Fi vehicle transport, discovery and wireless survey/export tools were removed in 0.14. SSH authentication and operations require a verified Ethernet network. Internet routing for the relay remains separate. |
| AW010 | Experimental | Automatic SSH uses one standard credential set from the inspected APK, with custom overrides in Advanced settings. First-use key confirmation removes manual fingerprint entry; it does not independently identify a vehicle. Changed passwords, nonstandard servers and Android UI/reconnect behavior need physical validation. No password guessing or reset. |
| AW011 | Experimental | Report collection falls back to fixed SSH shell reads if SFTP cannot start. A supplied HU log confirmed routing but exposed missing printf; 0.12.1 uses echo for text frames. Numeric ls metadata is compared before/after, with limited timestamp precision. Hashes do not prove a coherent snapshot or ABI compatibility. Full collection needs another physical check; installation still requires SFTP. |
| AW012 | Experimental | Foreground live ENET checks separate adapter visibility, vehicle identity and addressed HU diagnostic replies. Checks are bounded, cancellable and paused during operations. The Settings shortcut cannot enable tethering or expose hidden downstream networks. ENET snapshots and optional HU network reads can be exported. Real-phone lifecycle and HU response validation remain pending. |
| AW013 | Experimental | Plugin ZIP export reads four known Plugins/PluginsCoded roots over ENET, preserving bytes and hashes. It records gaps, rejects unsafe paths and stops on changed/failed reads or session changes. Limits: 128 MiB/file, 1 GiB total, 15 minutes and bounded inventory/depth. No external dependencies or link targets are followed. The snapshot is not atomic or a restore package; target completeness and performance remain unverified. See [PLUGIN_EXPORT.md](PLUGIN_EXPORT.md). |

## SSH activation

The relay implementation uses the inspected APK and captured protocol notes, not authoritative provider source. It validates TLS, separates Internet and Ethernet sockets, rechecks vehicle identity after confirmation, and stops on cancellation, timeout, unknown messages, or rejected commands. There are no automatic retries or redirects.

The HSFZ filter accepts complete frames only: control 0x0001, source 0xF4, non-0xFF target. Allowed UDS services are default/extended session (0x10), read-DID (0x22), security access (0x27), tester-present (0x3E), and start routines 0x100E / 0xFDAC without extra arguments. Other services and routines are refused. The target is not pinned to a qualified HU address; security-access levels and read identifiers are not restricted further. These are outstanding qualification limits, not safety guarantees. Security access and routine execution can change vehicle state.

Frames, queues, and received WebSocket messages have size limits. The 128 KiB WebSocket check runs after OkHttp assembles the message, so it does not prevent allocation for an oversized incoming message. Provider logs are replaced with kind/length progress text. Log kinds are informational unsigned bytes, not completion status; only 0x83/1 confirms success.

Before sole-HU use, qualify the exact firmware, diagnostic targets, routine effects, provider sequence, cancellation, network loss, and Android lifecycle on a recoverable test setup. Offline tests and a successful APK build cannot establish hardware safety. Provider success does not prove SSH access; the subsequent banner check does not authenticate the server.

## Adapter support

USB-C Ethernet + ENET is the initial target. Keep vehicle-network routing separate from Internet routing for the unlock provider. Do not bind the entire process to Ethernet.

Vgate describes vLinker BM as a Bluetooth OBD diagnostic adapter, not an Ethernet bridge: https://www.vgatemall.com/products-detail/i-16/
A separate diagnostic transport may be possible, but package upload and SSH require an independently demonstrated IP path.

## Installation delivery

Version 0.14.4 fixes setup/plugin staging-policy drift exposed by the supplied log. Both upload paths share an exact directory/file validator, use private staging, and retain bounded readback checks. Missing SFTP is cached per SSH session. Java-side cleanup covers errors before the final script and reports unconfirmed read-only restoration. Plugin publication retains an operation journal/lock and does not restart HMI. A successful file installation is not a working menu or hardware/recovery qualification. See [INITIAL_SETUP.md](INITIAL_SETUP.md).
