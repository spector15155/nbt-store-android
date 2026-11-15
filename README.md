# NBT Store Installer for Android

Independent Android installer for NBT Plugin Manager over USB-C Ethernet and ENET. Dark theme only.

Planned companion mode: the phone hosts the plugin catalog, downloads and install/update controls; HU shows installed plugins with Enabled and gated Autostart controls. Bluetooth transport is not implemented. A separate SPP service, safe link ownership alongside NBT-AAD and an authenticated HU agent must be qualified first. ENET remains the bootstrap path. See [the shared plan](../nbt-plugin-manager/docs/PLAN.md).

## Current registered-store trial

APK **0.14.32-dev** adds **Install > Start registered store once** for the state captured in the 18:14 UTC check. Update the APK, connect SSH over ENET, select that action and confirm once. Do not reinstall HU files or issue another arm first. The installed store remains `0.1.2-dev`.

The APK-pinned RAM launcher requires the exact reviewed firmware, all five store files and the initialization helper, a matching expired arm/checkpoint and no native-attempt, stop or transaction markers. It preserves the old trial in `registered-start-attempt`, retires the expired arm, requests only NpmManager/RO PluginUnload and waits for a correlated ResultAck(0). Only then does it replace the checkpoint atomically, issue a new 60-second arm and submit one PluginLoad. The settings operation lock is released before loading, so the store's initialization helper can run. Autostart stays off.

Any refusal, unknown completion or disconnect stops the sequence. The permanent journal blocks replay, including the advanced load-only route. It is not a general reset or unload tool. No other plugin is targeted, no manifest is moved, no volume is remounted and HMI is not restarted. If both requests are acknowledged, the app automatically saves a read-only post-start snapshot. Export **Save check report** and **Activity > Save session log**. Successful replies do not establish UI health or recovery; the new sequence still needs target verification.

Already installed? Connect over ENET, open **Install > Check store**, then **Save check report**. The app compares nine installed files with the selected kit and collects HMI process/mapping evidence, startup markers, manager logs, path metadata and firmware comparisons. Reading firmware can take a few minutes. It saves a redacted snapshot privately on the phone for later export. The check does not restart HMI or change the HU. Matching files and a running HMI do not confirm store initialization.

For offline ABI review, use **Install > Export firmware review ZIP**. Choose a local destination on the phone. The ZIP contains three fixed regular firmware files and `review.json` with hashes and metadata. Nothing is executed on the HU or sent automatically. Failed exports can leave a partial phone file. Use the archive only after the app reports success; it must open as a valid ZIP containing a complete `review.json`.

**Status: experimental SSH activation, diagnostics and initial manager installation.** Implemented: Ethernet-bound SSH, automatic standard NBT Evo credentials, remembered SSH host keys, a verified bundled store snapshot, optional local manager ZIP, bounded diagnostics and disconnect. Custom credentials remain in memory and are not saved.

## Export all plugins

Connect SSH over ENET, select **Install > Export all plugins ZIP**, and choose a document on the phone. The ZIP contains unchanged files from the four known `Plugins`/`PluginsCoded` roots, including user plugins, plus paths, sizes, ownership, modes and SHA-256 in `review.json`. No installation or HMI restart is needed. The export does not upload or execute software, remount volumes or change plugin files.

Keep the app open and ENET connected until it reports a saved ZIP. Skipped files and inventory limits are explicit; require `all_files_captured=true` to treat the discovered trees as fully captured. Dependencies outside the four roots are not collected, and this is not an automatic restore package. See [PLUGIN_EXPORT.md](docs/PLUGIN_EXPORT.md).

Ethernet discovery finds the vehicle without requiring SSH or a known HU IP. After vehicle confirmation, relay activation runs before SSH discovery and automatic connection. Install diagnostics deploys tools under /opt/nbtpm. The separate Install plugin files action verifies and publishes the five PluginApp files next to NbtAad. Neither action enables the native menu or restarts HMI. Native HMI startup remains gated by qualified firmware and a one-shot arm; it is not unlocked by installation. General plugin installation and debugger attachment remain unavailable; see [INITIAL_SETUP.md](docs/INITIAL_SETUP.md). A supplied phone log confirms ENET discovery, existing SSH login, node routing and state prechecks. Completed activation, full report collection, installation and recovery remain unqualified. See [reference inspection](docs/REFERENCE.md).

## Review stock HMI startup

The 17:12 trial issued permission successfully but PluginLoad returned ErrorAck matching an already registered plugin. The 18:14 report confirms matching files and a reserved trial without an HMI-attempt marker. Use **Current registered-store trial** above. The older notes below describe earlier stages; do not use them to reinstall or reset this trial. See [REGISTERED_PLUGIN_START.md](../nbt-plugin-manager/docs/REGISTERED_PLUGIN_START.md).

APK 0.14.31 and bundled store 0.1.2-dev replace the unsupported `/dev/shmem` record lock with one shared lock file in the checked settings directory. Both the native manager and guard use it. **Allow one start** checks the installed guard protocol before requesting an arm. An older guard is refused with an update message. The HMI library is unchanged, but both native tools need replacement; an APK update alone does not replace them.

For the supplied trial with no arm or attempt markers, select **Version > Use bundled version**, then **Install > Remove diagnostics**, **Install diagnostics**, and **Install plugin files**. The old installation is kept aside. Keep that copy and stop on any installation error. Use **Check start permission** next: `permission_missing` is expected before Allow and sends no DSI request. The report also includes settings mount flags and lock metadata; read-only settings or genuine guard failures remain blocked. Only after confirmed permission use **Start store once** within 60 seconds. Do not reset an unknown trial or automatically retry an uncertain load. See [the current startup review](docs/STARTUP_REVIEW.md).

APK 0.14.28 and bundled store 0.1.1-dev fix the alias rejection observed in the 13:22 log: this HU returns `/fs/sda1` with one counted trailing NUL (`readlink_result=9`, bytes `2f66732f7364613100`). Both that representation and the exact eight-byte path are accepted. No other target or trailing data is accepted. The RAM permission check, recovery probe and all bundled native tools use the fix.

Updating the APK does not replace the installed guard or plugin library. To replace the existing trial build through the current installer, choose **Version > Use bundled version**, then **Install > Remove diagnostics** (keeps an aside copy), **Install diagnostics**, and **Install plugin files**. Stop on any error; keep the aside copy. Restart the HU before testing the new plugin so an older mapped library is not reused. **Check store** verifies the installed files against the selected kit. **Allow one start** and **Start store once** remain separate explicit actions; no permission is issued during installation. Native UI health and recovery remain unverified.

**Install > Check start permission** runs a pinned helper in temporary RAM to inspect the native settings path, arm and installed files. Save the result through **Activity > Save session log**. It sends no DSI or PluginLoad request and does not write or consume an arm. It works independently of the installed guard.

**Start store once** stops before uploading its helper if the installed guard fails or reports no permission. The native sender rechecks the expiring arm, checkpoint, firmware and installed-file identity immediately before PluginLoad. An ErrorAck is reported as an HMI error with its code, never as successful startup. The November 15 12:45 attempt did not confirm store startup.

Already exported the startup libraries? Connect ENET SSH and choose **Install > Check manual-start service**, then **Activity > Save session log**. This runs an APK-pinned temporary RAM process that subscribes to three DSI attributes. It sends no plugin-load command and does not start the store. Native startup remains unavailable. See [STARTUP_REVIEW.md](docs/STARTUP_REVIEW.md) for the execution limits.

Discovery succeeded on the supplied HU. APK 0.14.17 adds **Install > Check DSI request/reply** for the next transport check: one temporary MOST client registration via DSI, a matching reply and an unregister request. This changes temporary service state; it sends no MOST messages to HMI and does not start plugins. The unregister request has no removal acknowledgement. There is no automatic retry after uncertainty. Save the result using **Activity > Save session log**.

APK 0.14.21 **Install > Check HMI version route** registers, subscribes once, then sends one HMIVersionInfo Get with payload `01 00`. It accepts the Status information only when its DSI type is `0x200` and the address, function and payload match. Other messages on that information are not logged. There is no automatic retry. A Status does not start the store. Save the session log after one attempt.

For the next recovery review, connect SSH over ENET and choose **Install > Export startup review ZIP**. The app saves process/mapping evidence, directory inventories and fixed loader/watchdog/startup file candidates. Missing files are recorded. No software is uploaded or executed, and no HU settings are changed. Share only after a successful export and review the text for identifiers. See [STARTUP_REVIEW.md](docs/STARTUP_REVIEW.md).

## Check recovery diagnostics

Connect SSH over ENET, then use **Install > Check recovery diagnostics > Save recovery report**. This runs the APK-pinned static probe in temporary HU RAM and reads actual volume flags and fixed state metadata. It does not remount flash, install files, change startup settings or restart HMI. A completed diagnostic is not proof of automatic recovery and does not enable store startup. Failed checks remain exportable. See [RECOVERY_DIAGNOSTICS.md](docs/RECOVERY_DIAGNOSTICS.md).

## Save a diagnostic session

Reproduce the errors, then choose **Activity → Save session log**. The log includes actions, timings, errors and separate SSH stdout/stderr. It remains available after disconnecting and is kept privately on the phone where possible. Known credentials and recognizable VIN/MAC fields are redacted; addresses may remain. Firmware bytes, script input and relay diagnostic traffic are not logged. See [SESSION_LOG.md](docs/SESSION_LOG.md).

## Diagnose before installing

Connect using existing SSH, then choose **Collect HU report** in Activity (also linked from SSH and Install). Save the result with **Save report JSON**. The collector uses existing OS utilities without uploading a helper, installing the store, remounting a volume, clearing recovery markers or enabling SSH. An incomplete report remains exportable and is labelled as incomplete. See [DIAGNOSTIC_REPORT.md](docs/DIAGNOSTIC_REPORT.md).

SFTP is optional for report collection: if the subsystem cannot start, fixed read-only shell commands stream the three firmware files into hashes on the phone. Text frames use `echo`, so missing `printf` does not block collection. The report records transport and metadata limits. The installer also has a bounded shell-transfer fallback with readback verification. State prechecks alone do not establish transfer success or native compatibility.

## Live ENET connection

The Connect page updates Ethernet, car and HU status while the app is visible. Link callbacks clear stale status when the adapter or addresses change. Read-only checks repeat after a five-second idle interval and pause during other operations or when the app goes into the background.

Vehicle identity comes from UDP 6811. HU visibility requires an addressed response to a fixed read-only F190 query through diagnostic TCP 6801. A closed SSH port does not mean the HU is absent. No automatic SSH login, activation, coding or installation runs as part of monitoring. A visible HU is not firmware qualification.

**Open Ethernet tethering settings** opens the phone's tethering page, with a general Settings fallback on unsupported phones. Enable the switch manually if your setup requires it. Some phones expose a tethered adapter without an Android Ethernet Network; the app reports unavailable access in that case. It does not silently use another transport.

**Activity / Collect HU network via SSH** collects optional interface, route, socket and filter details through existing ENET SSH. **Save ENET report** combines these with the latest link status. See [ENET_CONNECTION.md](docs/ENET_CONNECTION.md). CarPlay Wi-Fi vehicle access and its survey/export tools have been removed.

## Build

Use JDK 17 and Android SDK 35. The included wrapper pins Gradle 8.11.1 with a distribution checksum; the project uses Android Gradle Plugin 8.9.2. On Windows:

```powershell
./build.ps1 -Sdk C:/Users/<user>/AppData/Local/Android/Sdk -Jdk C:/path/to/jdk-17
```

The helper runs APK assembly and Android Lint. It uses `JAVA_HOME` when `-Jdk` is omitted, or a local JDK 17 in `build/toolchain/`. The SDK defaults to `%LOCALAPPDATA%/Android/Sdk`. HTTP CONNECT proxy settings are read from `https_proxy` when present.

For Android Studio, open this directory and select JDK 17 as the Gradle JDK. For a configured shell:

```sh
./gradlew :app:assembleDebug :app:lintDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`. This APK uses a development signing key. General third-party plugin installation is unavailable. SSH activation sends diagnostic commands after confirmation.

Android controls permission to install APKs from each source and Play Protect checks. The app cannot suppress these prompts; signing an APK does not make it a verified download. See [Google's warning guidance](https://developers.google.com/android/play-protect/warning-dev-guidance).

The project uses the maintained JSch fork. Dependency source: https://github.com/mwiede/jsch
Build compatibility: https://developer.android.com/build/releases/about-agp

## Steps

1. **Connect:** attach USB-C Ethernet and ENET, check the live Ethernet/car/HU status and open tethering settings if needed.
2. **SSH:** choose **Connect automatically**. Over ENET with no address set, the app identifies the vehicle, asks for activation confirmation, then finds SSH and connects. Confirm a new HU key once. Use **Find already enabled SSH** to connect without activation.
3. **Version:** the bundled snapshot is selected automatically. Use **Choose local store ZIP** to select another trusted manager bootstrap kit, or **Use bundled version** to switch back.
4. **Install:** **Install now** checks the HU and opens the final confirmation. **Run checks only** is available separately.

Use Back, Skip step, the numbered rail or the step menu at any time. Navigation does not run commands or bypass prerequisites. Activity contains progress, results, previous-operation checks and read-only diagnostics.

The app uses its dark palette regardless of Android light/dark mode. Android's document picker and keyboard are separate system surfaces and follow device settings.

No release lookup or download runs when selecting the bundled version. The snapshot is under `app/src/main/assets/store/`, with pinned archive and manifest digests. A normal APK build uses these committed inputs and does not require the native checkout. To intentionally refresh the bundled snapshot from a trusted native build:

```powershell
python tools/embed_manager_bundle.py --manager-root ../nbt-plugin-manager --version 0.1.0-dev
```

Native startup is still restricted; bundling does not qualify a firmware profile. Fields and output are not persisted across activity recreation. Custom credentials are not saved. Public server-key fingerprints and ENET diagnostic snapshots are saved privately in the app. An old connection-mode preference is discarded; no login starts when restoring the app.

## Automatic discovery

ENET vehicle search uses UDP 6811 identification and a TCP 6801 reachability check. It fills VIN, MAC, diagnostic address and gateway without scanning SSH. It sends limited/link broadcasts and unicast queries to known on-link ENET addresses and route gateways. Replies with control 0x0011 or 0x0012 are accepted only with complete, valid identity fields. UDP collection lasts up to five seconds, followed by bounded diagnostic checks. Multiple vehicles require selection.

After provider success, the app checks the diagnostic gateway and known on-link HU addresses for SSH, then falls back to a bounded subnet search. That search takes up to 20 seconds with eight workers and at most 256 addresses. Wider links use the phone's local /24 plus 169.254.199.99 and 169.254.199.119 when on-link. **Find already enabled SSH** runs the read-only SSH search without activation. No activation is repeated automatically.

A diagnostic gateway is not necessarily the SSH host. A banner does not prove that a server is the HU or authenticate it. Automatic connection uses the standard credentials found in the reference APK. First-use trust is a user decision, not independent vehicle identification. Saved keys are enforced on later connections; the same known key may be recognized at a different ENET address. Changing the discovered address clears only the optional manual fingerprint. Discovery can miss hosts; manual entry remains available.

## Connection

The current preview requires one accessible, non-VPN Android Ethernet `Network` with IPv4. **Connect automatically** starts vehicle identification and confirmed activation over ENET when no SSH address is set. Automatic login tries one credential set. Standard credentials are built into the APK as in the reference installer; this does not reset or discover a changed password. Custom credentials are under Advanced settings.

Unknown SSH keys are rejected before password authentication. A first-use dialog can remember a new key and resume that connection within 60 seconds on the same network. A remembered endpoint's changed key is blocked, including when another address trusts the new key. An optional manual pin cannot silently replace a saved key. **Forget saved key for this address** is a separate confirmed action. Only public fingerprints are stored, with a limit of 64 addresses.

NBT Evo compatibility is enabled by default: RSA/SHA-1 host signatures, HMAC-SHA1 and DH group14-SHA1 are appended to modern SSH defaults. It can be disabled in Advanced settings. No CBC/3DES ciphers or DH group1 are added. Initial installation and activation require Ethernet. A Settings shortcut is provided for Ethernet tethering; downstream adapters without an app-accessible Android Network remain unsupported.

All project text is English. No parent repository source or build output is required.

See [docs/LIMITATIONS.md](docs/LIMITATIONS.md) for remaining work.

## Enable SSH

1. Connect USB-C Ethernet + ENET. Keep a separate Wi-Fi or mobile Internet connection available.
2. Press **Find car & enable SSH**. The app finds the diagnostic gateway automatically; no HU IP is required. A manual diagnostic gateway is an opt-in option under **Advanced activation settings**.
3. Check the VIN and confirm ownership, parked vehicle, stable power, and data transfer. Confirmation expires after 60 seconds; identity is checked again before activation.
4. The app connects to `wss://pretzel.bavarian-aa.uk:8443`. This third-party service receives VIN, MAC, diagnostic address, and diagnostic traffic. Its commands pass through a restrictive filter before reaching TCP port 6801 on the vehicle.
5. After provider success, the app finds SSH and connects automatically. Confirm a new HU key if prompted. If no SSH banner appears, use **Find already enabled SSH** to check again without repeating activation.

Activation has a 120-second deadline and no automatic retry. Cancel, disconnect, or activity destruction closes the session; commands already sent cannot be undone. Vehicle sockets use Ethernet; provider sockets and DNS use the selected Internet network with normal TLS validation.

End-to-end activation on the supplied HU remains unconfirmed. The filter can reject a legitimate provider workflow and does not prove that allowed commands are safe for your firmware. Do not remove it to force activation. See [limitations](docs/LIMITATIONS.md).

## Local store ZIPs

Choose a bootstrap archive built with `tools/build_manager_bundle.py`. The fixed nine-file schema, bounds, CRC, SHA-256 and ARM ELF headers are checked. Generic plugin packages and installer scripts are refused. These checks do not authenticate the publisher or prove firmware compatibility. See [INITIAL_SETUP.md](docs/INITIAL_SETUP.md).

## Verification

With JDK 17+ and Python:

```sh
python tests/test_bundled_store.py
python tests/test_manager_bundle.py
python tests/test_hu_report.py
python tests/test_hu_collector.py
python tests/test_ssh_onboarding.py
python tests/test_session_log.py
python tests/test_enet_activation_discovery.py
python tests/test_unlock_session.py
python tests/test_enet_status.py
python tests/test_staging_transfer.py
python tests/test_plugin_install.py
python tests/test_qnx_read_scripts.py
python tests/test_startup_review_archive.py
python tests/test_recovery_probe_asset.py
python tests/test_recovery_probe.py
python tests/test_recovery_ram_scripts.py
```

The native transaction tests require a POSIX host and mock QNX-specific commands. No test connects to a real HU.
