# Limits and next steps

| ID | Status | Requirement |
| --- | --- | --- |
| AW001 | Experimental | Confirmed relay SSH activation implemented. Offline protocol checks only; provider compatibility and HU behavior remain untested. |
| AW002 | Partial | Identity query at a manually entered gateway and optional SSH banner check implemented. Automatic address discovery and Ethernet tethering remain unsupported. |
| AW003 | Partial | Local ZIP picker and streaming file-list/size/hash/ELF checks implemented. XML and nested ZIP semantics, staging upload, backend plan, explicit confirmation, apply-once handling, and reconnect reconciliation remain pending. |
| AW004 | Pending | Qualify the transactional HU backend before enabling writes. No direct overwrite, bootstrap, remount, reboot, or automatic retry from the Android UI. |
| AW005 | Implemented | SSH host fingerprint required; credentials are not persisted; output capped at 64 KiB; command timeout 15 seconds. |
| AW006 | Pending | Export redacted logs, build identity, process inspection, and optional QNX debugger attachment. Refresh logs is currently a manual snapshot. |
| AW007 | Unsupported | vLinker BM Bluetooth diagnostic adapters do not have a documented transparent IP/SSH transport. Require a proven transport implementation before enabling this option. |
| AW008 | Pending | APK build and Android Lint are configured with SDK 35/JDK 17. Phone tests remain: lifecycle, Ethernet loss, authentication failure, host-key changes, and output limits. |

## SSH activation

The relay implementation uses the inspected APK and captured protocol notes, not authoritative provider source. It validates TLS, separates Internet and Ethernet sockets, rechecks vehicle identity after confirmation, and stops on cancellation, timeout, unknown messages, or rejected commands. There are no automatic retries or redirects.

The HSFZ filter accepts complete frames only: control 0x0001, source 0xF4, non-0xFF target. Allowed UDS services are default/extended session (0x10), read-DID (0x22), security access (0x27), tester-present (0x3E), and start routines 0x100E / 0xFDAC without extra arguments. Other services and routines are refused. The target is not pinned to a qualified HU address; security-access levels and read identifiers are not restricted further. These are outstanding qualification limits, not safety guarantees. Security access and routine execution can change vehicle state.

Frames, queues, and received WebSocket messages have size limits. The 128 KiB WebSocket check runs after OkHttp assembles the message, so it does not prevent allocation for an oversized incoming message. Provider logs are replaced with generic progress text.

Before sole-HU use, qualify the exact firmware, diagnostic targets, routine effects, provider sequence, cancellation, network loss, and Android lifecycle on a recoverable test setup. Offline tests and a successful APK build cannot establish hardware safety. Provider success does not prove SSH access; the optional banner check does not authenticate the server.

## Adapter support

USB-C Ethernet + ENET is the initial target. Keep vehicle-network routing separate from Internet routing for the unlock provider. Do not bind the entire process to Ethernet.

Vgate describes vLinker BM as a Bluetooth OBD diagnostic adapter, not an Ethernet bridge: https://www.vgatemall.com/products-detail/i-16/
A separate diagnostic transport may be possible, but package upload and SSH require an independently demonstrated IP path.
