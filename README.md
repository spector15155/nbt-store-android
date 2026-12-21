# NBT Store for Android

NBT Store lets you browse plugins on your phone and manage them on an NBT Evo head unit running iDrive 5 or 6. The app reads the [plugin catalog](https://github.com/spector15155/nbt-store-plugins/releases) over the phone's internet connection. It reads installed versions directly from the car.

**First setup requires ENET and SSH access to the head unit.** Once the Bluetooth agent is installed and running, you can leave the cable unplugged for everyday use.

> [!CAUTION]
> Park the car and turn off CarPlay and Android Auto before installing or starting the Store for the first time. A head unit froze during an earlier installation while CarPlay was active. The cause was not confirmed.

## Connect your car

1. Pair the phone in iDrive using the car's Bluetooth menu.
2. Connect the phone to the head unit over ENET. Open **Connect**, select the vehicle and verify its identity.
3. Open **Manage HU** and install the bundled Store. Start it when you are ready to check the iDrive screen.
4. Install the Bluetooth agent from **Manage HU** and select the paired head unit. If you want it available after a reboot, check the Store and agent autostart settings.
5. Disconnect ENET and check the Bluetooth connection in **Connect**. Open **Manage HU** to read the installed versions and startup settings.

See the [Bluetooth setup guide](docs/BLUETOOTH_AGENT.md) for agent requirements and access restrictions.

## Install a plugin

Open **Store**, select a plugin and download its release. The app checks the archive before offering installation. For a local `.nbtpkg`, tap **+** in **Store** and choose the file.

A catalog entry can appear even when the head unit cannot install that package. If the install action is unavailable, check the Bluetooth connection and refresh the installed plugin list before downloading the file again.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| The phone plays music, but the Store cannot connect | Audio pairing alone does not start the agent. Check that the agent is running and that the app has Bluetooth permission. |
| The connection worked until the car restarted | Check autostart in **Manage HU**. Keep ENET available if you need to reinstall the agent. |
| An installation stopped midway | Save the session log in **Tools** and check the last operation before trying again. |
| The saved SSH identity changed | Verify the vehicle and its host key before accepting the change. |

For a bug report, include the app, Store and agent versions, the connection type and the last action you took. Review logs for vehicle and phone identifiers before sharing them. See [known limitations](docs/LIMITATIONS.md).

## Build a debug APK

Use JDK 17, the Android SDK and the included Gradle wrapper. A fresh clone excludes the native payloads under `app/src/main/assets/`. Gradle alone cannot recreate them.

To prepare a build with installation support, use a matching checkout of **NBT Plugin Manager**.

1. Build the HMI and helper together. Run `tools/store_install_kit.py` in the manager repository to generate the kit and its expected hashes.
2. Build `nbtpm-store-install` and `nbtpm-store-lifecycle` against those hashes. Rebuild the companion agent whenever the pinned installer changes.
3. Restore the remaining matching native assets, including the agent binary and signature. From the Android repository root, generate the installer and lifecycle assets and run Gradle.

```powershell
python tools/build_store_installer_asset.py
python tools/build_store_lifecycle_asset.py
./gradlew.bat :app:assembleDebug :app:lintDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Keep the kit, installer and agent together when distributing a build.

## Related projects

The [NBT Store catalog](https://github.com/spector15155/nbt-store-plugins) publishes the plugin archives used by the app. [tom-pryor/nbtapps](https://github.com/tom-pryor/nbtapps) served as a reference for the Bluetooth connection flow.
