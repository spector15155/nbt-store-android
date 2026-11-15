# Recovery diagnostics

Connect SSH over ENET. Open **Install > Check recovery diagnostics**, wait for the result, then choose **Save recovery report**. Send the exported `nbt-recovery-check-*.txt` with the session log if the check fails. The last redacted report is saved privately on the phone and remains exportable after app restart.

The check runs a separate static diagnostic executable from the APK in HU RAM. It reads the QNX node, actual application/settings volume flags and fixed manager-state metadata. It does not run the installed boot guard or manager, read a selected ZIP, remount storage, install files, clear markers, enable a plugin or restart HMI.

A completed check confirms only that this diagnostic process ran and read its fixed state. It does not qualify native ABI compatibility, prove that a guard runs before HMI, demonstrate recovery from a crash, or enable store startup. Read-only application storage and clean markers are prerequisites, not recovery approval. Existing state may require review; the check leaves it intact.

## Temporary files and failure

The APK checks the executable's pinned size, SHA-256 and static ARM ELF layout. Transfer uses existing verified ENET SSH to `hu-omap`, directly or through `hu-jacinto`. The app reads back and hashes the bytes before execution.

The two private flat RAM names are `/dev/shmem/nbtpm-probe-<operation>` and its `.claim` receipt. Each operation uses a new random identifier. The executable is limited to 1 MiB. A claim, root ownership, type, mode and exact size must match before execution or cleanup. Generic installation destinations remain separate and strict.

QNX shared RAM objects can appear as type `n`, not regular files. This exception is limited to these exact diagnostic RAM names; firmware and installation file checks are unchanged. See the [QNX 6.5 filesystem guide](https://get.qnx.com/developers/docs/6.5.0SP1.update/com.qnx.doc.neutrino_user_guide/fsystems.html).

Cleanup removes only the two validated names after remote execution completion is known. A timeout, disconnect or changed SSH session can leave them in RAM. The report records cleanup as unconfirmed. The app does not reconnect, retry, kill a process or delete a possibly running executable. Do not repeat an incomplete check repeatedly; retain its report and log for review. Unknown execution completion is not success.

## Update the bundled diagnostic executable

In the native checkout, build `build/lab/nbtpm-recovery-probe` with the QNX 6.5 ARM toolchain. `build.ps1 -LabBuild` and `make lab` also build it. It is static, has no OpenSSL dependency and accepts only `probe`. Then, from this Android checkout:

```sh
python tools/build_recovery_probe_asset.py ../nbt-plugin-manager/build/lab/nbtpm-recovery-probe
python tests/test_recovery_probe_asset.py
python tests/test_recovery_probe.py
python tests/test_recovery_ram_scripts.py
```

This replaces only `assets/recovery/`. It does not refresh the store ZIP, install a boot hook or approve a firmware profile. Host tests use synthetic SSH channels or temporary files; target execution remains unqualified until the report is reviewed.
