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

## Connection and proxy settings

On **Connect**, tap the vehicle name to change the paired head unit. With no saved selection, tap **Select vehicle**. The app remembers your choice. The primary button uses ENET when Ethernet is present and Bluetooth otherwise.

Open **Tools → Proxy settings** to set an HTTP proxy for catalog and release requests, downloads, Android updates and the external activation service. Enter the host without a URL scheme and a port from 1 to 65535. Turn the switch off to retain the address for later. The setting does not affect direct Bluetooth, ENET or SSH connections to the car, other apps or links opened in a browser.

## Update the Android app

Open **Tools → NBT Store for Android → Check for updates**. Stable releases are selected by default. Turn on **Include unstable releases** in this section to include public GitHub pre-releases. The head unit kit and plugin subscriptions have separate settings.

Tap **Update** and confirm in the Android installer. Android may ask you to allow installs from this app first. The app checks the GitHub SHA-256, application ID, version, build number and signing certificate. Beta 1 users need to install Beta 2 manually once.

## Install a plugin

Connect an owner phone over Bluetooth, open **Store** and select **Install** or **Update**. The app verifies the download and shows the destination files before transfer. Confirm the installation after the head unit verifies the package. For a local `.nbtpkg`, tap the file icon in the **Store** search field or open the file from an Android file manager.

### Repositories and versions

Open **Tools → Repositories → Add repository**. Enter a name and a public GitHub repository such as `owner/repo`, its GitHub URL, or a GitHub-hosted `index.json` URL. Enable pre-releases separately for each source. Tap an existing source to refresh, disable, edit or remove it. Removing a source leaves installed plugins on the car.

In **Store**, tap an app and then **Version** to choose a source and version, read the release notes, download for offline use or install. Pull down to refresh the catalog and connected head unit. Open an installed app to change **Autostart** when the head unit reports its state. The phone compares the selected version with the latest inventory reported by the head unit. Changing a trusted plugin source requires confirmation. A matching SHA-256 verifies file integrity. Only install packages from publishers you trust.

Android Auto comes from [Sq00ky](https://github.com/Sq00ky/Supra-iDrive6-Android-Auto/releases). Select **Reinstall** to add the bundled `kombi-player` to an existing 1.9.133 installation. The [tile](https://github.com/spector15155/nbt-store-plugins/releases) installs only the executable and leaves boot scripts unchanged.

### Publish a source

Attach a `.nbtpkg` with `manifest.json` as its first member to a public GitHub release. Multiple packages per release are supported. The phone checks the release digest and validates the package contents before transfer. ZIP catalog packages are no longer supported.

For a fixed catalog, use the [example index](https://github.com/spector15155/nbt-store-plugins/releases/download/aa-tile/v5.0.0/index.json). Format 1 contains a `packages` array with `id`, `name`, `version`, `size`, `sha256` and a GitHub release asset `url` per entry. Optional fields include `tag`, `summary`, `huId`, `prerelease` and `icon` (PNG data URI, up to 256 × 256 pixels and 64 KiB encoded).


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

**Manage HU** checks for a newer release once per session. Pull down to refresh the component versions and the connected head unit. Use the menu beside the saved release to import a kit or switch downloads. A download changes the files available on the phone. Installing them on the head unit is a separate action. **Manage HU → ⋮ → Use previous download** switches the phone's cached release and leaves the head unit untouched. Keep the current download if a head unit operation is still pending.

## Try a pre-release

By default the app downloads the latest stable kit. Enable **Manage HU → Include unstable releases** to include public GitHub pre-releases. Open **Manage HU** to check for an update or use **Download for offline use**. The app marks test builds as **Pre-release**. Private drafts never appear here.

Turning the option off leaves the saved kit and the car unchanged. Use **Download stable release** in Manage HU to replace a saved pre-release. The head unit can still refuse a downgrade. If the tested build was promoted, the existing signed files can be reused.

## Test an unpublished release

Copy the signed .nbtkit file from the manager build to the phone. Choose **Manage HU → ⋮ → Import .nbtkit**. The app checks the signature and archive before changing the offline selection. Open **Manage HU** to install. Importing alone makes no changes to the car and requires no GitHub credentials.

## Build a debug APK

Use JDK 17 or 21, the Android SDK (API 35) and the included Gradle wrapper. The Android build requires no QNX checkout. Native components are excluded from the APK.

```powershell
./gradlew.bat :app:assembleDebug :app:lintDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. A new signing key or incompatible manifest format requires an Android client update.

## Related projects

The [NBT Store catalog](https://github.com/spector15155/nbt-store-plugins) publishes the plugin archives used by the app. [tom-pryor/nbtapps](https://github.com/tom-pryor/nbtapps) served as a reference for the Bluetooth connection flow.
