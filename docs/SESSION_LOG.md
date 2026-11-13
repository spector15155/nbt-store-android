# Session log

1. Use the app normally and reproduce the errors.
2. Open **Activity → Save session log**. SSH does not need to remain connected.
3. Choose a destination in Android's document picker. Export is a UTF-8 `.log` file; nothing is sent automatically.

The log records button actions, navigation, connection mode/address, operation duration, exceptions and SSH exit codes. SSH stdout and stderr are separate. Command labels describe the built-in operation; script input, firmware bytes and relay diagnostic frames are omitted.

Wi-Fi checks record the chosen interface, phone addresses, bounded target list and each probe's outcome/duration. Connection refusal, timeout, local routing errors and a non-SSH response can then be distinguished. These results do not independently establish the cause of a firewall or network restriction. Provider updates record only the log-kind byte and payload length; their text is omitted.

Known passwords, private-key blocks and recognizable password/token fields, VINs and MAC addresses are redacted before entering history or private storage. Addresses and snippets from remote logs remain. Review the exported file before sharing.

History is bounded to 256 Ki characters, individual entries to 16 Ki characters, and exports to 1 MiB. Truncation and discarded-entry counts are shown. The app asynchronously replaces its private `session.log` on the phone; previous process history is restored where possible. This is best-effort persistence, not crash-proof storage. Failure to save privately is recorded in the export header; the current in-memory log can still be exported. App data removal deletes the private history.

The export is a snapshot taken when Save is pressed. Export cancellation is recorded in subsequent history. Activity recreation while the document picker is open requires pressing Save again.

Logging does not enable additional vehicle operations. SSH activation and installation still require their existing confirmations. Those dialogs can be cancelled while collecting a diagnostic session.

Host checks: `python tests/test_session_log.py`. Android's picker/write flow and real-HU errors still need physical validation.
