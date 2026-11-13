# Limits and next steps

| ID | Status | Requirement |
| --- | --- | --- |
| AW001 | Experimental | Confirmed relay SSH activation implemented. Offline protocol checks only; provider compatibility and HU behavior remain untested. |
| AW002 | Partial | Bounded Ethernet vehicle identification and SSH candidate discovery implemented, with manual fallback. Replies are unauthenticated; SSH banners do not identify a trusted HU. Ethernet tethering and real-car discovery qualification remain pending. |
| AW003 | Partial | Bundled snapshot and optional local manager ZIP use the fixed bootstrap schema and integrity checks. Publisher signatures, resource semantics and firmware ABI qualification remain pending. General third-party plugin installation is unavailable. |
| AW004 | Experimental | Initial manager installation writes final helper/plugin directories with a journal, verified copies, initial-only refusal, failure quarantine and RO verification. No HMI restart, boot hook or native firmware-gate bypass. Real HU installation and independent recovery remain unqualified. |
| AW005 | Implemented | SSH host fingerprint required; credentials are not persisted; output capped at 64 KiB; command timeout 15 seconds. |
| AW006 | Partial | Read-only HU report collection and JSON export implemented. No VIN, MAC, SSH endpoint, credentials, profile/log contents or firmware binaries are exported. Log export and debugger attachment remain pending. |
| AW007 | Unsupported | vLinker BM Bluetooth diagnostic adapters do not have a documented transparent IP/SSH transport. Require a proven transport implementation before enabling this option. |
| AW008 | Pending | APK build and Android Lint are configured with SDK 35/JDK 17. Phone tests remain: lifecycle, Ethernet loss, authentication failure, host-key changes, and output limits. |
| AW009 | Experimental | Existing CarPlay Wi-Fi supports read-only SSH diagnostics. Discovery probes at most four on-link gateway/CarPlay candidates; manual targets must be private and on-link. SSH commands are allowlisted and uploads/install are refused. Android 16 network visibility, SSH reachability and connection-loss behavior need physical validation. No wireless activation, catalog or package installation yet. |

## SSH activation

The relay implementation uses the inspected APK and captured protocol notes, not authoritative provider source. It validates TLS, separates Internet and Ethernet sockets, rechecks vehicle identity after confirmation, and stops on cancellation, timeout, unknown messages, or rejected commands. There are no automatic retries or redirects.

The HSFZ filter accepts complete frames only: control 0x0001, source 0xF4, non-0xFF target. Allowed UDS services are default/extended session (0x10), read-DID (0x22), security access (0x27), tester-present (0x3E), and start routines 0x100E / 0xFDAC without extra arguments. Other services and routines are refused. The target is not pinned to a qualified HU address; security-access levels and read identifiers are not restricted further. These are outstanding qualification limits, not safety guarantees. Security access and routine execution can change vehicle state.

Frames, queues, and received WebSocket messages have size limits. The 128 KiB WebSocket check runs after OkHttp assembles the message, so it does not prevent allocation for an oversized incoming message. Provider logs are replaced with generic progress text.

Before sole-HU use, qualify the exact firmware, diagnostic targets, routine effects, provider sequence, cancellation, network loss, and Android lifecycle on a recoverable test setup. Offline tests and a successful APK build cannot establish hardware safety. Provider success does not prove SSH access; the optional banner check does not authenticate the server.

## Adapter support

USB-C Ethernet + ENET is the initial target. Keep vehicle-network routing separate from Internet routing for the unlock provider. Do not bind the entire process to Ethernet.

Vgate describes vLinker BM as a Bluetooth OBD diagnostic adapter, not an Ethernet bridge: https://www.vgatemall.com/products-detail/i-16/
A separate diagnostic transport may be possible, but package upload and SSH require an independently demonstrated IP path.
