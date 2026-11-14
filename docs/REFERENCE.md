# Reference APK inspection

Source: https://github.com/mhmm-ok/BMW-SUPRA-IDrive5-6-Android-Auto/releases/tag/AutoUpdating
Asset: `nbt-aa-installer-v0.5.apk`
SHA-256: `62e9c21cf3f536b967482807bbe6533344e46aa85b8804708466df6330beed3d`

Inspected offline with JADX 1.5.6. The APK was not installed or executed. JADX reported 92 decompilation errors, so this is not a complete reconstruction. Downloaded binaries and inspection output remain in ignored `build/reference/`.

Confirmed from decoded methods:

- The relay endpoint is `wss://pretzel.bavarian-aa.uk:8443`.
- Client version tag 6 carries `0.1.0`; operation tag 2 carries `ssh_enable`.
- Identity tag 1 carries three u32 big-endian length-prefixed strings in order: diagnostic address, MAC, VIN. There is no outer identity length.
- The APK includes a guard for byte sequence `31 01 FD EE 38`. A blacklist of one sequence is not proof that all other commands are safe.
- Discovery extracts BMWVIN, BMWMAC, and DIAGADR markers. Diagnostic gateway and SSH host are separate.
- `p047r1.C0510d` sends the six-byte identification request with control 0x0011 from UDP 7811 to UDP 6811, using limited/link broadcasts and unicast candidates. It checks diagnostic TCP 6801 before activation; SSH port 22 is a separate later check. Known ENET candidates include 169.254.199.99 and 169.254.199.119. Our implementation bounds discovery and omits the reference's wider TCP sweep fallback.
- The reference identity parser warns about a control other than 0x0012 but continues parsing. The adjacent PC relay explicitly accepts 0x0011 responses. Our parser accepts 0x0011 and 0x0012 with exact frame length and validated VIN/MAC/diagnostic fields.
- The reference client uses TCP no-delay, a 20-second WebSocket ping, a zero read timeout and a five-minute wait. On this head unit the provider does not answer pongs, so our client leaves ping disabled and uses the same five-minute wait with no read timeout.
- The reference treats a provider log containing `ssh` plus `enabled`, `done` or `success`, or a log whose whole text is `done`, as SSH enable success. Status tag 0x83 with byte 1 is also success. Our client now uses both. Log text is not shown.
- The reference forwards every tag 0x81 payload except the byte sequence `31 01 FD EE 38`. Our forward path now uses that same single refusal. Unknown relay tags are reported and do not close the session.
- `f2/p.java` uses port 22, username `root`, and the public standard password `ts&SK412`. It passes the password to JSch; there is no passwordless SSH mechanism. It also disables host-key checks and enables legacy SSH algorithms.

Our automatic connection uses the same standard credential set, with optional custom credentials. Host-key checking stays enabled: unknown keys are rejected before password authentication and require one explicit first-use decision. Public fingerprints are remembered; changed endpoint keys are refused. Passwords are not guessed or reset. Modern algorithms remain preferred; compatibility adds RSA/SHA-1, HMAC-SHA1 and DH group14-SHA1 without adding CBC/3DES or DH group1.

The repository's captured protocol notes specify server data tag 0x81, log tag 0x82 with an extra kind byte, and completion tag 0x83 with a single status byte. The offline codec tests cover these formats. No connection to the relay service or vehicle was made.

`o2/f.java` decodes the 0x82 kind as an unsigned byte without restricting its values. Version 0.12.0 incorrectly refused kinds other than 2 and 3; a user session reached the provider and stopped on this check. Version 0.12.1 treats every log kind as informational, records only kind/length, and does not forward log text or treat it as success. Unlike the reference's text-based success heuristic, our client still requires explicit completion status 0x83/1. Unknown message tags, malformed frames and rejected vehicle commands still stop the session. Memory-only listener tests cover all 256 log kinds and these boundaries.

A relay client is implemented behind per-session vehicle confirmation, with separate network routing, cancellation, and command filtering. Local verification is offline. The supplied 0.12.0 phone log confirms ENET discovery, provider connection/request, standard SSH login, hu-jacinto to hu-omap routing and read-only setup checks. It does not confirm completed activation, report hashes, file installation or recovery. The 0.12.1 fixes need another physical check. APK findings establish client behavior, not the safety or availability of the remote service.

The inspected UI exposes car search, SSH activation, bundled/downloaded version selection and Install now. Our UI follows that sequence with a bundled store snapshot and optional local manager ZIP. It does not copy the APK code, fetch remote store releases, or bypass native startup checks.

## Installation parity

Rechecked the local v0.5 APK for the 2026-11-14 failure. Its SHA-256 still matches the value above. `f2/p.r()` caches SFTP availability per session; `f2/p.s()` falls back to `cat > path`, with a 180-second transfer deadline. `B/X.java` selects the HU filesystem, tries remount forms, and uses a write test rather than assuming a successful remount exit means writable storage.

Our transport uses the same no-SFTP delivery mechanism through the verified hu-omap route. Version 0.14.4 shares one strict validator for diagnostic and plugin staging paths; the former setup-only validator rejected the new plugin path before transmitting its first file. Private staging, no-overwrite checks, bounded readback hashing, complete-directory publication and Java-side read-only cleanup remain additional controls. SFTP ownership/type failures do not fall through into a shell overwrite. Native startup checks and the empty firmware allowlist are unchanged.
