# NBT Store user guide

## Set up Store and Bluetooth together (0.3 beta)

**Remove Store + Bluetooth** works over ENET without a selected release or Internet access. Park, return to a standard iDrive screen, connect ENET and confirm removal. The app checks files on the HU, unloads Store if needed, verifies removal and then asks the installed agent to revoke its startup entry and remove itself. If Store is already absent, the agent can be removed alone. Plugins and operation history remain.

The removal tools accept a partial Store when its library and all remaining files match a known build. Unknown files, unresolved volume changes or an unconfirmed unload stop removal. If the HU disconnected, reconnect to the same vehicle and tap Remove again. Do not disconnect while files are being changed.

**Manage Store + Bluetooth → Reinstall** clears verified Store files before applying the selected release. Bluetooth enrollment is retained. If the new installation fails after removal, run setup again. Separate controls are under **Component controls**.

To switch versions, open **Store and agent releases** and tap the release you want, including a saved download. You can do this after an interrupted transfer. The app keeps your selection while checking the previous install. If the HU may already have applied an update, reconnect to the same vehicle for verification. A newer enrolled agent stays installed.

With the vehicle parked, connect the owner phone over ENET. Open the HU management screen and select the top setup action. Choose a signed Store and agent release, grant Nearby devices access and review the versions. Turn on **Start both when the HU boots** if desired, then tap **Apply**. Existing mixed settings stay separate until you change the switch.

Keep the cable connected. The app checks each change before continuing. It skips current components and pauses for unverified builds or uncertain results. If interrupted, reconnect to the same HU, review any pending operation and run setup again. Check the Store menu in iDrive and confirm Bluetooth connectivity separately. After a normal HU reboot, check both components again.

On an owner Bluetooth connection, **Store + Bluetooth autostart** changes both settings without reinstalling anything. The changes are sequential. If the connection drops, refresh the HU details to check each setting. Disabling agent autostart may require ENET on the next boot. Individual component controls remain available.

[First setup](../README.md#first-setup) · [Updates](#choose-an-update-channel) · [Owner backup](#move-owner-access-to-another-phone) · [Troubleshooting](#troubleshooting)

## Connect to a vehicle

**Connect** uses ENET while your phone detects Ethernet. To use Bluetooth, unplug the adapter. If you have more than one paired car, tap the vehicle name or **Select vehicle** and choose the one connected in iDrive.

A **Connected** status tells you the link is open. Open **Manage HU** to read the Store and agent versions and their **Autostart** settings. Pull down to refresh them. Use **Store** to see plugin versions.

| Task | Connection |
| --- | --- |
| Browse releases and download files | Internet on the phone |
| Set up the Store and enroll the first owner phone | ENET with SSH |
| Install a plugin or update the agent wirelessly | Bluetooth with owner access |
| Start the installed Store when it is stopped | ENET |
| Change agent autostart or remove the agent | ENET |

### SSH and proxy settings

If SSH does not respond, **Find another address** checks for an existing server. **Enable SSH** requests activation through an online service. Confirm the vehicle before using it. If the SSH host key changes unexpectedly, verify the key before accepting it.

Once the agent is running, the owner phone can use **Start SSH** over Bluetooth to start the head unit’s existing SSH server. Connect ENET to use that server.

**Tools → Proxy settings** applies to internet requests from the app, including GitHub downloads and online activation. Enter a host without a URL scheme and a port from 1 to 65535. Direct connections to the car bypass this proxy. Turning it off keeps the saved address.

## Choose an update channel

Each channel has its own **Include unstable releases** switch. To receive both Android and head unit betas, enable it in both places.

| What you want to update | Where to look |
| --- | --- |
| Phone app | **Tools → NBT Store for Android → Check for updates** |
| Store and Bluetooth agent | **Manage HU → Store and agent releases**. The channel switch is on **Manage HU**. |
| Plugins | **Tools → Repositories**, then open the source you want to change |

For Android, tap **Update** and confirm in the system installer. Android may ask you to allow installs from NBT Store. If Android rejects the signature, keep the current app installed until you have backed up owner access.

For the car, download the release, then open the component you want to update in **Manage HU**. Tap **Update** for that component. When updating everything, start with the phone app, then the agent, then the Store. An agent update can interrupt Bluetooth while the new agent starts.

Turning off pre-releases changes what you see next time you check. It leaves installed versions in place. GitHub drafts are private and do not appear in the app.

## Prepare for offline use

1. While online, open **Manage HU → Store and agent releases → Choose version**.
2. Select a release and let the download finish. A saved kit includes the Store, agent and installation tools.
3. For plugins, open each plugin in **Store**, tap **Version** and choose **Download** next to the release you want.

To use a signed kit you already have, select **Import .nbtkit** in the version picker. The app verifies the kit before selecting it. Downloading, importing or switching kits only changes files on the phone. Online SSH activation still requires internet access.

Use **Tools → Manage downloads** to delete local copies. If a download is locked, finish the active operation first.

## Install plugins

- **From the catalog** — Open a plugin in **Store** to read its release notes and choose a source and version. Tap **Install** or **Update** and confirm the file list.
- **From a file** — Tap the import icon in the **Store** search field or open a `.nbtpkg` in your Android file manager. A `.nbtkit` belongs in the head unit version picker.
- **From another repository** — Open **Tools → Repositories → Add repository**. Enter a name and a public GitHub repository such as `owner/repo`, a GitHub repository URL or a GitHub-hosted `index.json` URL. Refresh **Store** to see its packages.

Only install software from publishers you trust. A checksum can confirm that a download matches the published file. It cannot tell you whether the publisher is trustworthy.

Some packages install standalone programs. These can appear in **Installed** without the start, stop or autostart controls available for HMI plugins.

### Android Auto tile

Install [Android Auto](https://github.com/Sq00ky/Supra-iDrive6-Android-Auto/releases) and [Android Auto tile](https://github.com/spector15155/nbt-store-plugins/releases) separately. With tile 5.0.0 and agent 0.2.35-dev or later, the agent waits for Android Auto to report its state, then waits another 20 seconds before launching the tile. Enable agent autostart if you want this to work after a reboot.

The tile uses the car’s built-in CarLife entry. Depending on the firmware and language, iDrive may show **CarLife** or **n. t. a. (ASIA)**. This label alone does not mean installation failed.

## Move owner access to another phone

1. Connect the original owner phone to the car over Bluetooth. Open **Tools → Owner key → Export key**.
2. Choose a password of 12 to 256 characters and save the encrypted backup. Keep the password separate. Creating a new backup replaces the previous unused one.
3. Pair the second phone in iDrive, connect it to the same car in NBT Store and select **Tools → Owner key → Import key**. Choose the backup and enter the password.

Each backup works once. Both phones keep owner access, including permission to start SSH. Create a fresh backup after importing.

## Remove software

| What to remove | Action |
| --- | --- |
| A plugin | Open **Store → Installed**, select the plugin and tap **Uninstall** if available. |
| Store on the car | Switch to a standard iDrive screen. Open **Manage HU → NBT Store → Remove**. The agent and plugins stay installed. If an older agent shares the Store’s startup entry, update the agent first. |
| Bluetooth agent | Connect over ENET and open **Manage HU → Bluetooth agent → Remove**. You will need ENET to install it again. |
| A catalog source | Open **Tools → Repositories**, select the source and remove it. Installed plugins stay on the car. |

## Troubleshooting

| Symptom | What to do |
| --- | --- |
| The app offers ENET when you want Bluetooth | Unplug the Ethernet adapter and check the selected vehicle. |
| Music plays but the app waits for the car | Check Nearby devices permission and confirm the phone is connected in iDrive. Keep the app open and tap **Check Bluetooth connection** on the **Connect** tab. If the agent is stopped, reconnect over ENET and start it in **Manage HU**. |
| Bluetooth stops working after the car restarts | Connect over ENET and check **Bluetooth agent → Autostart**. Enabling Store autostart alone will not start a recent agent. |
| The catalog is empty or GitHub returns 403 | Check the internet connection and repository settings. If GitHub reports a rate limit, wait until the indicated retry time before refreshing. |
| An installation was interrupted | Reconnect to the same car and select the same package and version. Tap **Install** or **Update** again. If the result is still unknown, check the installed version and save the log before making further changes. |
| Store cannot stop or unload | Leave the Store screen in iDrive, return to a standard menu and retry the action. |

## Share a session log

Open **Tools → Session log**. Choose **Save last session** for a single attempt or **Save full log** if the issue spans several connections. Save it soon after the problem occurs because older entries can roll out of the log. You can export after disconnecting.

Review the file before sharing it. It may contain network addresses and text returned by the car. Include the phone app, Store and agent versions, the connection type, what you tapped and the approximate time of the failure. Keep owner backups and passwords private.
