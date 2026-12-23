# NBT Store for Android

Browse plugins on your phone, install them on an NBT Evo head unit running iDrive 5 or 6, and see which updates are available for your car.

**[Download the Android APK](https://github.com/spector15155/nbt-store-android/releases)** · [User guide](docs/USER_GUIDE.md) · [Troubleshooting](docs/USER_GUIDE.md#troubleshooting) · [Build from source](docs/DEVELOPMENT.md)

For the first setup, connect your phone to the car with an ENET cable. Once the Bluetooth agent is running, you can install plugins and update the Store and agent wirelessly.

## Before you start

- Use a phone running Android 8.0 or later with Bluetooth and a compatible USB Ethernet adapter.
- Have an ENET cable ready. Setup uses SSH to connect to the head unit (HU). If SSH is off, the app can offer to enable it through an online service.
- Download the `.apk` from **Assets** on the release page and open it on your phone. If only pre-releases are listed, choose the newest one.

The app downloads the head unit software separately. If you have limited reception in the car, [save the files on your phone](docs/USER_GUIDE.md#prepare-for-offline-use) before you go.

## First setup

Park the car and disconnect CarPlay and Android Auto before installing or starting the Store for the first time.

1. **Pair your phone** in iDrive. Allow Bluetooth or Nearby devices access when Android asks.
2. **Connect the cable** from the car’s OBD port to your phone through the Ethernet adapter. In **Connect**, tap **Connect ENET**. Check the vehicle and SSH identity before accepting them.
3. **Choose a release** in **Manage HU**. If no stable release is available, enable **Include unstable releases** to see public betas.
4. **Install the Store.** Open **NBT Store → Install**. When installation finishes, tap **Start** and check the iDrive screen.
5. **Install the agent.** Open **Manage HU → Bluetooth agent → Install**. Select the paired vehicle when asked. Enable **Autostart** here for Bluetooth access after the car restarts. The Store has its own switch.
6. **Try Bluetooth.** Tap **Disconnect ENET** and unplug the adapter. On the **Connect** tab, check the vehicle name and tap **Connect**. Open **Manage HU** to see the versions reported by the car.

The phone that installs the agent gets owner access. [Save an owner backup](docs/USER_GUIDE.md#move-owner-access-to-another-phone) before replacing the phone or clearing app data.

## Install your first plugin

With the owner phone connected over Bluetooth, open **Store** and tap **Install** next to a plugin. Review the files and confirm once. When the installation finishes, check **Installed** for the version on the car.

Tap a plugin to choose a version or change its startup settings. Pull down to refresh the list. **Updates** shows plugins with a newer version available.

## Where to go next

- [Add a repository or install a local package](docs/USER_GUIDE.md#install-plugins)
- [Update the Android app, Store or agent](docs/USER_GUIDE.md#choose-an-update-channel)
- [Remove a plugin or head unit component](docs/USER_GUIDE.md#remove-software)
- [Save a log for a bug report](docs/USER_GUIDE.md#share-a-session-log)

## Related projects

The [Plugin Manager](https://github.com/spector15155/nbt-plugin-manager) provides the Store and Bluetooth agent. [Store Plugins](https://github.com/spector15155/nbt-store-plugins) publishes plugin packages. [NBT-AAD](https://github.com/Sq00ky/Supra-iDrive6-Android-Auto) supplies Android Auto.

The Bluetooth connection flow draws on [nbtapps](https://github.com/tom-pryor/nbtapps). See [project notices](NOTICE.md) for additional references and dependencies.
