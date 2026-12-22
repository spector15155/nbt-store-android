# NBT Store for Android

NBT Store lets you browse plugins on your phone and manage them on an NBT Evo head unit running iDrive 5 or 6. The app reads the [plugin catalog](https://github.com/spector15155/nbt-store-plugins/releases) over the phone's internet connection. It reads installed versions directly from the car.

**First setup requires ENET and SSH access to the head unit.** Once the Bluetooth agent is installed and running, you can leave the cable unplugged for everyday use.

> [!CAUTION]
> Park the car and turn off CarPlay and Android Auto before installing or starting the Store for the first time. A head unit froze during an earlier installation while CarPlay was active. The cause was not confirmed.

## Connect your car

1. Pair the phone in iDrive using the car's Bluetooth menu.
2. Connect the phone to the head unit over ENET. Open **Connect**, select the vehicle and verify its identity.
3. Open **Manage HU** and install the Store. Start it when you are ready to check the iDrive screen.
4. Install the Bluetooth agent from **Manage HU** and select the paired head unit. If you want it available after a reboot, check the Store and agent autostart settings.
5. Disconnect ENET and check the Bluetooth connection in **Connect**. Open **Manage HU** to read the installed versions and startup settings.

See the [Bluetooth setup guide](docs/BLUETOOTH_AGENT.md) for agent requirements and access restrictions.

## Install a plugin

Connect an owner phone over Bluetooth, open **Store** and select **Install** or **Update**. The app verifies the download and shows the destination files before transfer. Confirm the installation after the head unit verifies the package. For a local `.nbtpkg`, tap **+** in **Store** and choose the file.

Android Auto includes the matching `kombi-player` for cluster graphics. Choose **Reinstall** to add it to an existing 1.9.133 installation. The original 1.9.133 ZIP requires a separate download of the player on first use. The tile package installs the `aa-tile` executable only and leaves boot scripts unchanged.

A catalog entry can appear even when the head unit cannot install that package. If the install action is unavailable, check the Bluetooth connection and refresh the installed plugin list before downloading the file again.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| The phone plays music, but the Store cannot connect | Audio pairing alone does not start the agent. Check that the agent is running and that the app has Bluetooth permission. |
| The connection worked until the car restarted | Check autostart in **Manage HU**. Keep ENET available if you need to reinstall the agent. |
| An installation stopped midway | Save the session log in **Tools** and check the last operation before trying again. |
| The saved SSH identity changed | Verify the vehicle and its host key before accepting the change. |

For a bug report, include the app, Store and agent versions, the connection type and the last action you took. Review logs for vehicle and phone identifiers before sharing them. See [known limitations](docs/LIMITATIONS.md).

## Download components before driving

Open **Tools → Download for offline use** while online. The app verifies the signed manifest and downloads the matching Store, agent and helpers from [NBT Plugin Manager releases](https://github.com/spector15155/nbt-plugin-manager/releases). No GitHub account is required. The first ENET inventory or installation can also fetch a missing kit.

**Manage HU** checks for a newer release once per session. A download changes the files available on the phone. Installing them on the head unit is a separate action. **Tools → Use previous download** switches the phone's cached release and leaves the head unit untouched. Keep the current download if a head unit operation is still pending.

## Try a pre-release

By default the app downloads the latest stable kit. Enable **Tools → Include unstable releases** to include public GitHub pre-releases. Open **Manage HU** to check for an update or use **Download for offline use**. The app marks test builds as **Pre-release**. Private drafts never appear here.

Turning the option off leaves the saved kit and the car unchanged. Use **Download stable release** in Tools to replace a saved pre-release. The head unit can still refuse a downgrade. If the tested build was promoted, the existing signed files can be reused.

## Test an unpublished release

Copy the signed .nbtkit file from the manager build to the phone. Choose **Tools → Import test kit (.nbtkit)**. The app checks the signature and archive before changing the offline selection. Open **Manage HU** to install. Importing alone makes no changes to the car and requires no GitHub credentials.

## Build a debug APK

Use JDK 17 or 21, the Android SDK (API 35) and the included Gradle wrapper. The Android build requires no QNX checkout. Native components are excluded from the APK.

```powershell
./gradlew.bat :app:assembleDebug :app:lintDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. A new signing key or incompatible manifest format requires an Android client update.

## Related projects

The [NBT Store catalog](https://github.com/spector15155/nbt-store-plugins) publishes the plugin archives used by the app. [tom-pryor/nbtapps](https://github.com/tom-pryor/nbtapps) served as a reference for the Bluetooth connection flow.
