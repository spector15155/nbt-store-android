# Installed Bluetooth agent and stock SSH

APK 0.17.2-dev bundles store 0.1.9-dev and agent 0.2.2-dev. If an older Bluetooth agent is already installed on the HU, use **Remove Bluetooth agent** over ENET, then **Install / connect agent** and enable agent autostart again. The existing 20-minute RAM agent is still available separately.

## First setup

1. Connect over ENET and enable SSH through the existing service if access is not already available.
2. Install the store bundled with this APK.
3. Open **Bluetooth > Install / connect agent**. The app installs the agent and enrolls this phone over the authenticated ENET SSH connection.
4. Open **Agent autostart > Enable with store**. This also enables store autostart. The store must keep autostart enabled for the agent to start after HU boot.

The store installer supports a fresh installation and upgrades from the exact bundled 0.1.4, 0.1.7 and 0.1.8 kits. It checks all nine files as one version and retains the previous installation history and backups. The new store starts with autostart off; the previous version?s grant and attempt are archived together. **Enable with store** creates a grant for the new version. The displayed APK bundle version is separate from the version installed on the HU. Agent installation itself does not update the store.

The installed agent is under `/fs/sda1/opt/nbtpm-bt`. Its binary, enrolled phone certificate, HU certificate/private key and configuration are kept across HU shutdown. The phone's private key stays in AndroidKeyStore. Installed enrollment has no 20-minute lease; its certificates last ten years. Existing short-lived phone certificates are replaced during explicit installed-agent enrollment.

The store starts the agent in its own process, with a 15-second startup delay. A volatile marker allows one automatic start attempt per HU boot; an HMI restart does not retry it. An explicit stop is retained until the next HU boot or an explicit ENET start. Open the app and allow Nearby devices so it can publish its Bluetooth service. If the HU's service list omits the app and exactly one phone is connected, the agent tries the registered NBT Store service directly, at most once every 30 seconds. Android background listening is not guaranteed.

## Start SSH without the external service

Open the app, wait for the authenticated Bluetooth connection, then press **Start stock SSH**. The agent checks and starts the existing `sshd` on hu-jacinto and hu-omap using its existing configuration and credentials. An already running server is left running. This command contacts no external activation service, changes no SSH passwords or keys and installs no SSH autostart hook.

The result reports each node separately. A running daemon does not prove that port 22 is reachable through every network stack or firewall. SSH client traffic still needs its normal network connection, such as ENET; this feature sends the start command over Bluetooth and does not tunnel SSH traffic over Bluetooth. In the ENET connection dialog, choose **Use existing access** after starting SSH.

The start command does not shut SSH down on a timer. The server stays running until it is stopped separately or the HU shuts down.

## Autostart, stop and removal

**Agent autostart** can be enabled or disabled over Bluetooth, or through an existing ENET SSH connection. Disabling it leaves the current agent running. **Stop Bluetooth agent** stops the current process and retains installed enrollment; with autostart enabled it returns after the next HU boot. **Install / connect agent** can start an already installed matching agent over ENET.

**Remove Bluetooth agent** disables its startup grant, removes the installed binary and enrollment files, and disconnects Bluetooth. The store, store autostart setting and stock SSH are retained. Removal is available over Bluetooth or ENET. Reinstallation requires ENET SSH access again. A different installed binary or phone enrollment must be removed before replacement.

## Validation

Host tests cover enrollment persistence, installation beside a running agent, boot/stop markers, removal, correlated management commands and stock-SSH script behavior using inert tools. Android tests cover Bluetooth/ENET framing, persistent listening and the controls' callbacks and enabled states. QNX compilation and Android lint pass. Physical HU boot, Bluetooth and stock-SSH behavior remain unverified; the supported firmware restriction remains in place.
