# Installed Bluetooth agent and stock SSH

APK 0.17.4-dev bundles store 0.1.9-dev and agent 0.2.4-dev. Use **Connect** for ENET, SSH and Bluetooth. **Manage HU** shows the installed and bundled Manager versions, the installed agent version, autostart settings and the last installation result.

## First setup

1. Connect over ENET and enable SSH through the existing service if access is not already available.
2. Install the store bundled with this APK.
3. Open **Manage HU > Install / connect agent**. The app installs the agent and enrolls this phone over the authenticated ENET SSH connection. Select your paired head unit when prompted. **Check Bluetooth connection** retries the saved head unit. **Choose paired HU** changes it.
4. Open **Agent autostart > Enable with store**. This also enables store autostart. The store must keep autostart enabled for the agent to start after HU boot.

The store installer supports a fresh installation and upgrades from the exact bundled 0.1.4, 0.1.7 and 0.1.8 kits. It checks all nine files as one version and retains the previous installation history and backups. The new store starts with autostart off; the previous version?s grant and attempt are archived together. **Enable with store** creates a grant for the new version. The displayed APK bundle version is separate from the version installed on the HU. Agent installation itself does not update the store.

The installed agent is under `/fs/sda1/opt/nbtpm-bt`. Its binary, enrolled phone certificate, HU certificate/private key and configuration are kept across HU shutdown. The phone's private key stays in AndroidKeyStore. Installed enrollment has no 20-minute lease; its certificates last ten years. Existing short-lived phone certificates are replaced during explicit installed-agent enrollment.

The store starts the agent in its own process with a 15-second delay. An explicit stop is retained until the next HU boot or an explicit ENET start. Open the app and allow Nearby devices. The phone publishes its service, then sends a readiness signal to the selected paired HU. The agent verifies that the phone is connected and paired, dials it back and starts mutual TLS. The phone can also make a dial-up probe that sends no data if the serial channel is busy. Android background listening is not guaranteed.

When upgrading for the same phone, the installer prepares the new agent alongside the current one and preserves the TLS enrollment and autostart grant. It retains the previous version until the new process registers its Bluetooth service. If that check fails, it restores and starts the previous version. If power or ENET is lost during the switch, reconnect over ENET and select **Install / connect agent** to recover and check the result.

The cold-start status is based on a volatile confirmation written after the store boot hook starts the agent and Bluetooth registers successfully. It describes the current HU boot. A manual agent launch or a saved autostart setting alone leaves that status unconfirmed.

## Start SSH without the external service

Open the app, wait for the authenticated Bluetooth connection, then press **Start stock SSH**. The agent checks and starts the existing `sshd` on hu-jacinto and hu-omap using its existing configuration and credentials. An already running server is left running. This command contacts no external activation service, changes no SSH passwords or keys and installs no SSH autostart hook.

The result reports each node separately. A running daemon does not prove that port 22 is reachable through every network stack or firewall. SSH client traffic still needs its normal network connection, such as ENET; this feature sends the start command over Bluetooth and does not tunnel SSH traffic over Bluetooth. In the ENET connection dialog, choose **Use existing access** after starting SSH.

The start command does not shut SSH down on a timer. The server stays running until it is stopped separately or the HU shuts down.

## Autostart, stop and removal

**Agent autostart** can be enabled or disabled over Bluetooth, or through an existing ENET SSH connection. Disabling it leaves the current agent running. **Stop Bluetooth agent** stops the current process and retains installed enrollment; with autostart enabled it returns after the next HU boot. **Install / connect agent** can start an already installed matching agent over ENET.

**Remove Bluetooth agent** disables its startup grant, removes the installed binary and enrollment files, and disconnects Bluetooth. The store, store autostart setting and stock SSH are retained. Removal is available over Bluetooth or ENET. Reinstallation requires ENET SSH access again. An enrollment belonging to a different phone must be removed explicitly before replacement.

## Validation

Host tests cover enrollment persistence, installation beside a running agent, boot/stop markers, removal, correlated management commands and stock-SSH script behavior using inert tools. Android tests cover Bluetooth/ENET framing, persistent listening and the controls' callbacks and enabled states. QNX compilation and Android lint pass. Physical HU boot, Bluetooth and stock-SSH behavior remain unverified; the supported firmware restriction remains in place.
