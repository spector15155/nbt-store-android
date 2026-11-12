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

The repository's captured protocol notes specify server data tag 0x81, log tag 0x82 with an extra kind byte, and completion tag 0x83 with a single status byte. The offline codec tests cover these formats. No connection to the relay service or vehicle was made.

A relay client is now implemented behind per-session vehicle confirmation, with separate network routing, cancellation, and command filtering. Validation remains offline; no live provider or HU test has been performed. APK findings establish client behavior, not the safety or availability of the remote service.

The inspected UI exposes car search, SSH activation, bundled/downloaded version selection and Install now. Our UI follows that sequence with a bundled store snapshot and optional local manager ZIP. It does not copy the APK code, fetch remote store releases, or bypass native startup checks.
