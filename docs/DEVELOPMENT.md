# Android development

[README](../README.md) · [User guide](USER_GUIDE.md)

## Build a debug APK

Install JDK 17 or 21 and Android SDK Platform 35. Point `ANDROID_HOME` or `sdk.dir` in your local `local.properties` to the SDK. Use the Gradle wrapper from the repository root.

```powershell
.\gradlew.bat :app:assembleDebug :app:lintDebug
```

On macOS or Linux, use `./gradlew` with the same tasks. The output is `app/build/outputs/apk/debug/app-debug.apk`. The app targets API 35 and runs on API 26 or later.

Debug and release builds use the same application ID, `dev.nbt.workbench`. Use an emulator or a separate device for debug builds. Uninstalling the release app to change signing keys removes its local owner credentials. [Back up owner access](USER_GUIDE.md#move-owner-access-to-another-phone) first.

## How the components fit together

| Component | Source and delivery |
| --- | --- |
| Android client | Built here. Android verifies the APK signature during installation. In-app updates also check the release digest, package identity, version and signing certificate. |
| Store, agent and helpers | Published together by [NBT Plugin Manager](https://github.com/spector15155/nbt-plugin-manager/releases). The phone checks the signed manifest and archive before selecting a kit. Building the APK requires no QNX checkout. |
| Plugins | Distributed as individual `.nbtpkg` files through GitHub Releases. See the [package repository](https://github.com/spector15155/nbt-store-plugins). |

The launcher is [CompanionActivity](../app/src/main/java/dev/nbt/workbench/CompanionActivity.java). [CompanionScreen](../app/src/main/java/dev/nbt/workbench/CompanionScreen.java) controls which actions appear for each connection and access level. Older reports describe a different activity and may refer to screens that the current launcher does not expose.

### Connections and recovery

- [InlineHu](../app/src/main/java/dev/nbt/workbench/InlineHu.java) manages ENET setup and Store operations over SSH. A reachable SSH server bypasses online activation. Activation requires user confirmation and can change vehicle state.
- [BluetoothCompanion](../app/src/main/java/dev/nbt/workbench/BluetoothCompanion.java) publishes the phone’s RFCOMM service and accepts a return connection from the selected car. Bluetooth pairing, an authenticated session and owner access are separate states.
- [CompanionClient](../app/src/main/java/dev/nbt/workbench/CompanionClient.java) handles transfers and replies. A transfer can continue from an offset the agent confirms. If the phone sent an install command and lost the reply, check the operation result before sending another command.
- [StoreOperationJournal](../app/src/main/java/dev/nbt/workbench/StoreOperationJournal.java) records Store operations. A saved download describes the phone’s selection. Only a fresh read from the head unit establishes what is installed.

## Publish a plugin source

Attach one or more `.nbtpkg` files to a public GitHub release. Put `manifest.json` first in each archive. The client checks the GitHub asset digest and package contents. Keep each package at or below 32 MiB. A plain `.zip` will not appear as a plugin.

For a curated catalog, publish a GitHub-hosted [index.json](https://github.com/spector15155/nbt-store-plugins/releases/download/aa-tile/v5.0.0/index.json). Format 1 has a `packages` array. Each entry supplies `id`, `name`, `version`, `size`, `sha256` and a GitHub release asset `url`. Optional fields include `tag`, `summary`, `huId`, `prerelease` and `icon`. Use a PNG data URI for the icon, at most 256 × 256 pixels and 64 KiB encoded.

Check the source in **Tools → Repositories**. Open a plugin and verify the source, version list and download before installing. [CatalogRepository](../app/src/main/java/dev/nbt/workbench/CatalogRepository.java) handles release discovery and caching.

## Run focused checks

Run these from the repository root with Python 3 and the JDK on your path.

```powershell
python tests/test_enet_status.py
python tests/test_enet_activation_discovery.py
python tests/test_ssh_onboarding.py
python tests/test_bluetooth_listener.py
python tests/test_installed_agent.py
python tests/test_session_log.py
```

Host checks cannot confirm how a car handles Bluetooth callbacks or HMI startup. On a parked car, verify a second connection after manual disconnect, then check Store and agent startup independently after a full power cycle. Record the firmware and all three component versions with the result.

## Investigate a failure

Use [the session log](USER_GUIDE.md#share-a-session-log) to correlate timestamps, operation IDs, transfer progress and the last confirmed head unit reply. [SessionLog](../app/src/main/java/dev/nbt/workbench/SessionLog.java) keeps bounded history and filters recognized secrets. Network addresses and excerpts from remote output may remain. Keep firmware exports, owner backups and raw logs out of Git.

The [earlier engineering notes](https://github.com/spector15155/nbt-store-android/tree/d3efb5402a0e7f7a1b67890ddfca3048a3d31fba/docs) preserve the original firmware observations, diagnostic formats, startup experiments, log reviews and UX audit for historical reference.
