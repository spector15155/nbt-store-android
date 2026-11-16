# NBT Store Installer for Android

Install and update NBT Plugin Manager over USB-C Ethernet and ENET. Dark theme only. Independent project; no commits are required by the build.

The installer also checks a retained preparation directory from an earlier failed installation. It must contain the complete pinned new kit and old helper copies, with an unchanged installed version and only the matching initial journal phase. The app restores and verifies read-only mode, preserves the old preparation, and starts a separate transaction. Incomplete, changed or advanced state stays blocked. See [installation details](../nbt-plugin-manager/docs/UI_UPGRADE.md).

## Install or update

1. Connect the phone to the car with USB-C Ethernet and ENET. The app shows live Ethernet, car and HU status. Ethernet tethering settings are linked on Connect.
2. Connect SSH. Vehicle identification and SSH activation are automatic after vehicle confirmation. A new SSH host key needs confirmation once.
3. Open Install and press **Install / update store**. The bundled store is selected automatically. Version also offers a local manager ZIP.
4. Wait for the result. The app checks compatibility and inactive state, preserves the previous files and trial records, installs the paired kit and requests one trial launch. Autostart stays off. No automatic HU restart or repeated launch.

The current APK is **0.14.44-dev**, with store **0.1.4-dev**. The inventory reader uses a clean QNX spawn environment, logs actual launch failures, accepts only a fresh request-bound response and ends waiting after a timeout. System plugins and the store itself are hidden. Enabled and Autostart settings remain read-only.

If the store was opened since the last HU restart, restart the HU normally and leave the store unopened before updating. The app checks this automatically; no separate diagnostic/report step is required.

The installer supports the reviewed firmware and either a fresh installation or the exact installed 0.1.3 baseline. Local ZIP selection remains available, but installation currently accepts only the same qualified 0.1.4 kit bundled with this APK. A changed ZIP needs a matching installer build. The new transaction and UI still need HU verification. See [installation details](../nbt-plugin-manager/docs/UI_UPGRADE.md).

## Old versions

Activity > Show advanced diagnostics > **Clean up old versions** lists legacy `nbtpm-removed-*` copies and asks before deleting them. Current store files, Android Auto and `nbtpm-store-*` backups from the new updater are excluded. No cleanup runs during installation.

## Experimental live unload

Activity > Show advanced diagnostics > **Test live unload of store** sends one NpmManager/RO unload after confirmation. The store must already be loaded; switch iDrive to a stock screen before testing. HMI may crash or restart. This test is optional and is never part of installation or cleanup.

The helper pins firmware and store files, journals the attempt, then records the stock reply and 20 seconds of HMI PID/start-time/module observations. It sends no load, restart, remount or permission reset. The journal blocks repeats, including after HU restart; this build has no re-enable action. Save the session log after the test. See [the test and its limits](../nbt-plugin-manager/docs/LIVE_UNLOAD.md).

## Logs and diagnostics

Activity records progress, SSH results and errors privately on the phone. **Save session log** exports a file; nothing is sent automatically. Advanced diagnostics are collapsed there, including Check store, firmware/startup exports and Export all plugins ZIP. Exports can contain identifiers and proprietary files; review before sharing. Plugin exports are not automatic restore packages.

Stop on an installation error or unknown completion. Backups, transaction markers and trial history are retained. Do not delete them or remove/reinstall to force a retry. Only the validated preparation failures described above can be archived by a later explicit installation action. A successful launch acknowledgement does not certify UI health or recovery.

## Build

Android SDK and JDK 17 are required. Use the local Gradle wrapper:

```powershell
./gradlew.bat :app:assembleDebug :app:lintDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

To update native assets, build the manager UI pair, run its `tools/store_install_kit.py`, build `build/lab/nbtpm-store-install`, then run `python tools/build_store_installer_asset.py` here. Exact kit hashes are compiled into the native installer. Never mix independently built UI and helper files.

Bluetooth companion mode is designed but not enabled. See [Bluetooth update design](../nbt-plugin-manager/docs/BLUETOOTH_UPDATES.md). Read manager logs now includes non-consuming Bluetooth node metadata alongside helper diagnostics. The planned main screen is a catalog of plugin packages from one GitHub repository's releases; the phone verifies an asset and sends those bytes to the HU over Bluetooth. Installing or updating the store is the same Bluetooth transfer from Settings. ENET remains first-time enrollment and diagnostics. CarPlay Wi-Fi updating is not supported. General plugin installation and editable HU settings remain future work. See [the shared plan](../nbt-plugin-manager/docs/PLAN.md) and [limitations](docs/LIMITATIONS.md).
