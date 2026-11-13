# CarPlay Wi-Fi access

This preview adds read-only SSH over the Wi-Fi connection already used by wireless Android Auto. Initial installation and relay SSH activation remain ENET-only. Wireless access has not been validated on a phone or HU.

## Connect

1. Keep the phone on the existing CarPlay Wi-Fi. No Internet connection is required for diagnostics.
2. In Connect, choose **CarPlay Wi-Fi · read-only access**.
3. Press **Check CarPlay Wi-Fi SSH**. A single SSH candidate fills the address; multiple candidates require selection.
4. Enter the username, password and a host fingerprint verified through an existing trusted connection. A banner is not vehicle identification. There is no automatic host-key acceptance.
5. Connect, then collect/save the HU report or read inventory, status and logs in Activity.

Discovery checks TCP 22 on at most four addresses: `172.16.224.1` when on-link, plus private IPv4 gateway candidates. It reads the SSH banner without logging in. Each probe has a 500 ms deadline within a five-second operation budget. There is no subnet sweep or vehicle diagnostic broadcast. Custom ports require manual entry.

Manual targets must be private IPv4 addresses on the current Wi-Fi subnet. The phone's own addresses, subnet/broadcast addresses, public/off-link targets and ambiguous IPv4 notation are refused. The ENET address is not assumed to be reachable over Wi-Fi.

## Connection boundaries

- Existing Wi-Fi only: no pairing, password extraction, automatic join, coding or network reconfiguration. Open Android Wi-Fi settings is available separately.
- The app requires one accessible non-VPN Wi-Fi network. Multiple networks are refused rather than selected by SSID guesswork. No SSID or location access is requested.
- SSH sockets bind to the selected Wi-Fi network, even if mobile data is the Internet default. No process-wide network binding or Internet forwarding is enabled.
- Loss of the selected network closes SSH and invalidates the session. There is no automatic reconnect, activation or retry. Destroying the activity also closes access.
- If Android refuses network-monitor registration, Wi-Fi login is blocked. ENET retains SSH timeout handling.
- Changing connection mode clears the address, fingerprint, password, gateway and prepared install plan. Mode changes are disabled while connected or busy.
- Wi-Fi SSH accepts only exact built-in diagnostic commands/scripts. Upload and initial installation are also rejected below the UI. The native firmware/startup gates are unchanged.

An active Android Auto session proves its own network path, not SSH availability. The SSH server may listen on another interface, the firewall may block TCP 22, or Android may not expose the network to this app. Failure does not trigger firewall changes, SSH activation or fallback to another network. Use ENET for investigation.

## Future package management

Catalog downloads, wireless package transfer and plugin mutations are not implemented. The intended flow is phone download/cache, authenticated transfer, complete HU-side validation, then a local transaction with a persistent operation ID. Losing Wi-Fi must not cause a blind reapplication.

Stopping Android Auto or restarting HMI may disrupt the Wi-Fi connection. Future installation must not depend on the phone remaining connected during commit or recovery. This preview does not keep the Wi-Fi network alive or claim independent recovery.

## Verification

`python tests/test_wifi_access.py` checks local address boundaries, candidate limits, exact diagnostic requests, and write refusal in the real SSH client using a fake session. No test opens a network socket. Physical checks remain: Android 16 visibility of the CarPlay network, SSH/SFTP reachability, host-key rejection, connection loss and UI lifecycle.
