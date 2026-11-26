# NBT Store for Android

APK **0.17.0-dev** adds an installed Bluetooth agent, agent installation/removal and an autostart switch. **Bluetooth > Start stock SSH** starts the HU's existing SSH server through the authenticated agent, without contacting the external activation service. First-time enrollment still uses ENET SSH. Agent autostart uses store startup and also enables store autostart. See [setup, controls and current limits](docs/BLUETOOTH_AGENT.md).

Phone catalog and experimental Bluetooth companion for NBT Plugin Manager. Dark theme only. ENET remains initial setup and diagnostics. Independent project; the build does not commit files.

The bottom tabs are **Store**, **Install**, **Bluetooth**, and **Tools**. **Store** lists apps with Details and Download. Install and Update appear only for an explicitly supported app with a fresh, complete Bluetooth inventory; ENET alone does not enable them. **Install** groups the ENET connection, store installation, startup and file removal. **Bluetooth** starts and stops the agent, checks the connection, updates the store over Bluetooth, and installs a local `.nbtpkg`. **Tools** shows the session log, the installed-store check, one trial unload, and the last operation status. Changing tabs does not open another screen, disconnect Bluetooth, or start a vehicle operation. The ENET workspace stays shared while the app owns it.

The installer also checks a retained preparation directory from an earlier failed installation. It must contain the complete pinned new kit and old helper copies, with an unchanged installed version and only the matching initial journal phase. The app restores and verifies read-only mode, preserves the old preparation, and starts a separate transaction. Incomplete, changed or advanced state stays blocked. See [installation details](../nbt-plugin-manager/docs/UI_UPGRADE.md).

## Initial ENET installation

Open **Install**. Everything needed for ENET store installation is one step away:

1. Connect ENET. **Connect to continue** identifies the vehicle and signs into SSH. The screen keeps the original installation task. Vehicle, first-use key and activation confirmations remain explicit.
2. The bundled store is selected automatically. **Change package** offers a supported local ZIP or the bundled version; this is the only package-selection UI.
3. Press **Install / update store**, confirm phone projection is off and wait for the result. The button keeps its installation label. If an older operation is unresolved, it first checks that operation's artifacts and the installed predecessor, then continues to the installation confirmation when the proof succeeds.
4. **Done** returns to the app. The result is associated with the same SSH connection; reconnecting does not reuse an old success as a fresh result.

**Install** shows the Ethernet status, **Ethernet settings**, **Connect to HU**, **Install / update store**, **Start installed store once**, **Enable store autostart**, and **Delete store files**. **Advanced settings** holds the optional HTTP proxy used while enabling SSH.

The displayed HU kit reference comes from a bounded read of `bootstrap.npm`. It does not verify the other installed files or approve startup. Full file checks and native installation guards remain authoritative.

The current APK is **0.17.0-dev**, with store **0.1.8-dev**. The Android UI uses grouped actions, 48 dp buttons, separate removal styling and a compact layout for short screens or large fonts. Inventory freshness is reported separately from available updates. The in-car store keeps a pending plugin request bound to its original row, locks settings while it runs and displays failures on the detail page. Long status messages use both existing text lines; pagination shows the current and total pages. The two-page resource layout is unchanged. Installation still checks the exact predecessor, current HMI mappings and retained history. Android catalog settings for other plugins remain read-only. Native host tests, Android lint and emulator checks cover these changes; vehicle behavior still needs verification.

## Enable or disable store autostart

Install the store bundled with this APK first, then open **Install > Enable store autostart** and choose **Enable autostart**. It takes effect at the next HU boot. The same dialog offers **Disable autostart**.

The permission is bound to the reviewed firmware, installed library and canonical manifest. The manifest's `autoStart` field is the only mutable kit field; other changes still fail file verification. A private volatile boot identity permits one automatic initialization attempt per HU boot. An HMI crash or restart in that same boot does not repeat the attempt. USB safe mode, disable markers and unresolved transactions continue to block automatic initialization. A separate one-time start requires disabling autostart first.

## Delete store files

Disable store autostart, restart the HU normally and leave the store closed. Open **Install > Delete store files**, review the confirmation and delete. The native helper requires an exact supported kit and a stable HMI with complete module coverage showing the store library absent.

The action deletes the five NpmManager UI files and four paired helpers: `nbtpm`, `nbtpm-inspect`, `nbtpm-boot-guard`, and `bootstrap.npm`. Android Auto and other plugin files stay installed. Store startup/operation records are archived under the private `store-lifecycle-OPERATION` directory. Other helper metadata is retained under `/fs/sda0/opt/nbtpm-removed-OPERATION-helper`. A later explicit installation can create a fresh store. A lost reply or incomplete removal is recorded for review; the action is not retried automatically.

Connection and worker state survive Android configuration recreation. Keep the app visible during vehicle operations; background execution is not guaranteed. After process death or an unknown reply, the saved operation blocks a new installation. **Install / update store** performs the required read-only check before installation. Matching files do not prove that a prior HMI launch succeeded. An exact current-file check can expose the separate native-guarded one-time start. A strictly identified predecessor, matching prior trial/unload records and absent operation-specific artifacts can permit a new explicit native precheck. Neither path clears HU journals or certifies a previous launch.

The phone checks a ZIP against the APK's supported manifest before enabling installation. Repeated selections reuse private checked files. A rejected ZIP either leaves the previous selection explicitly identified or requires choosing a package again. Downloads can be cancelled before any vehicle operation. Installed inventory is independent of Internet catalog loading. See [UX audit and fix status](docs/UX_AUDIT.md).

If the store was opened since the last HU restart, restart the HU normally and leave the store unopened before updating. The app checks this automatically; no separate diagnostic/report step is required.

The installer supports the reviewed firmware and either a fresh installation or the exact installed 0.1.4 baseline. Local ZIP selection remains available, but installation currently accepts only the same qualified 0.1.8 kit bundled with this APK. A changed ZIP needs a matching installer build. The new transaction and UI still need HU verification. See [installation details](../nbt-plugin-manager/docs/UI_UPGRADE.md).

## Upgrade from a blocked older attempt

If the previous APK shows an unknown result, connect to the same HU and press **Install / update store**. The original package does not need to remain bundled: the checker uses its saved operation ID and kit digest. It hashes the installed predecessor and reads the original operation's artifacts. A complete history belonging to a different operation is distinguished from the unresolved operation's own history. Missing, partial or conflicting evidence stays unresolved. A current-file completion claim still requires the original kit to match.

Installation first uploads only the native checker to RAM. Its `review-store` command reads the pinned firmware, installed kit, process mappings and retained markers without locks, remounts, persistent writes or runtime requests. A blocked check sends no store payloads. Definitive read-only refusal permits a later explicit check; missing/invalid installation replies stay unresolved, even with zero protocol counters, because preparation can archive records.

A prior unload experiment is historical only when its trusted journal identifies the reviewed firmware/store and the current positively unmapped HMI started strictly later. All original markers remain; the live-unload test cannot be repeated. Same/newer recorded HMI, malformed files, orphan acknowledgements/results or unknown kit identity stay blocked. Do not delete markers to continue. A normal HMI restart and a closed store may be required; the app does not restart HMI.

## Old versions

Cleanup of old versions stays in the workbench code and has no button. It lists legacy `nbtpm-removed-*` copies and asks before deleting them. Current store files, Android Auto and `nbtpm-store-*` backups from the new updater are excluded. No cleanup runs during installation.

## Experimental live unload

**Tools > Unload store once** sends one NpmManager/RO unload after confirmation. The store must already be loaded; switch iDrive to a stock screen before testing. HMI may crash or restart. This test is optional and is never part of installation or cleanup.

The helper pins firmware and store files, journals the attempt, then records the stock reply and 20 seconds of HMI PID/start-time/module observations. It sends no load, restart, remount or permission reset. The journal blocks repeats, including after HU restart; this build has no re-enable action. Save the session log after the test. See [the test and its limits](../nbt-plugin-manager/docs/LIVE_UNLOAD.md).

## Logs and diagnostics

Activity records progress, SSH results and errors privately on the phone. **Tools > Session log** collects and saves that file; nothing is sent automatically. **Check installed store** and **Last operation status** are on the same tab. Older reports, firmware and plugin exports, HMI comparison, inventory, and manager logs remain in code without buttons. Exports can contain identifiers and proprietary files; review before sharing. Plugin exports are not automatic restore packages.

Stop on an installation error or unknown completion. Backups, transaction markers and trial history are retained. Do not delete them or remove/reinstall to force a retry. Only the validated preparation failures described above can be archived by a later explicit installation action. A successful launch acknowledgement does not certify UI health or recovery.

## Build

Android SDK and JDK 17 are required. Use the local Gradle wrapper:

```powershell
./gradlew.bat :app:assembleDebug :app:lintDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

To update native assets, build the manager UI pair, run its `tools/store_install_kit.py`, build `build/lab/nbtpm-store-install`, then run `python tools/build_store_installer_asset.py` here. Exact kit hashes are compiled into the native installer. Never mix independently built UI and helper files.

The lifecycle helper is a separate bounded RAM asset. After generating the kit pins, build `build/lab/nbtpm-store-lifecycle` and run `python tools/build_store_lifecycle_asset.py` from this Android project. Rebuild the companion agent after updating the pinned installer.

## Bluetooth debug session

The phone publishes `NbtStoreDebug` before starting the HU agent and retains that service until the lease expires or the app closes. Waiting runs separately from app operations. **Bluetooth > Check Bluetooth connection** requests a bounded authenticated status reply; Nearby devices permission is requested before agent startup.

1. Open **Install** and press **Connect to HU**. Android Auto may stay connected. Turn it off only for a store install if the HU has been low on memory.
2. Open **Bluetooth** and press **Start Bluetooth agent**. The agent runs from RAM for 20 minutes without autostart. A serial link that is already held does not block startup.
3. Leave the phone connected to the head unit in Android Bluetooth settings. After the agent starts, the car dials this phone. The phone listens as NbtStoreDebug and does not choose a device. The agent opens `/dev/nbtstore`. Read status in Store; save the session log from **Tools**.
4. **Install / update store** stays on **Install**. **Bluetooth > Update store over Bluetooth** retains verified transfer, explicit commit and operation-result query. **Bluetooth** also chooses and installs a local `.nbtpkg` after the session is up. Only the exact APK-pinned store build is installable over Bluetooth store update; unknown completion is never replayed.

The private phone key stays in AndroidKeyStore. HU identity is enrolled over authenticated ENET. The Bluetooth service uses mutual TLS; pairing alone does not authorize installation. HU restart loses the temporary debug agent and requires another ENET start. The installed-agent mode is described above; no automatic HU restart is sent.

Physical Bluetooth behavior is unverified. The first car test is registration, status/inventory and stopping the agent, with Android Auto left connected. Stock Bluetooth readers on the shared phone-opened node remain unqualified. See [Bluetooth limits and test](../nbt-plugin-manager/docs/BLUETOOTH_UPDATES.md).

The catalog reads stable releases from [spector15155/nbt-store-plugins](https://github.com/spector15155/nbt-store-plugins). Downloads use phone Internet and verify the original archive. The catalog reports total release records and format/asset rejection counts, distinguishing unpublished entries from rejected releases. App installation/update/removal and editable HU settings remain disabled pending supported transaction adapters. The device profile still denies local unsigned packages. CarPlay Wi-Fi updating is not supported.

To rebuild the temporary agent, run `python tools/build_companion_tls.py` and `python tools/build_companion.py` from the manager project after building its pinned store installer. That rebuild is what puts the `/dev/btspp0` gate and the car dial onto `/dev/nbtstore` into the HU binary. The gate refuses `NBTMediaMainApp` before `NbtStoreDebug` is registered. Android Auto may keep the phone-opened node. The APK asset includes the Mbed TLS license. See [the shared plan](../nbt-plugin-manager/docs/PLAN.md) and [limitations](docs/LIMITATIONS.md).

## Low-memory incident and manual start

Turn CarPlay and Android Auto off before installation or a manual trial. A supplied HU hung immediately after 0.1.4 installation with a scanner low-memory fault while CarPlay was active. The session log alone does not establish the cause. Store 0.1.5 reduces the UI to two pages and 32 models, and stops idle inventory polling. Memory snapshots now enter the session log. Hardware verification is still needed.

After a normal HMI restart, **Install > Start installed store once** can start this APK's exact installed version. It requires the exact installed kit, a newer inactive HMI process and expired prior permission. It preserves trial evidence and permits one explicit attempt in that HMI session. It does not reinstall files or enable autostart. An already-installed response is not a failed installation and does not repeat a prior start automatically.

Bluetooth startup now accepts the exact QNX pidin header recorded in the supplied log. A retained previous agent payload blocks another RAM upload until a normal HU restart; failed attempts cannot accumulate more agent binaries.

## Review after an SSH entry changes

A saved store operation does not disable temporary Bluetooth setup or read-only diagnostics. Store commits still require reconciliation. On the same verified SSH key, an IP change does not prevent review. When the key/node differs or a legacy receipt omitted the key, the app asks whether this is the same vehicle before associating the read-only evidence. The old phone state is archived; HU markers remain untouched. Confirmation alone does not unlock installation: the exact predecessor/trial/artifact proof or full current-file check is still required. Read report only is always available.

More store actions keeps Install / update selected build accessible. A blocked operation routes that action through review. An exact current build is not overwritten to replay its trial launch; use the separate guarded start where permitted.
