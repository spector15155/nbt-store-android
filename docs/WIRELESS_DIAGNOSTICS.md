# Wireless investigation

Use **Activity**. No manager installation or relay activation is needed.

1. Keep the phone on the car's existing Wi-Fi. Press **Collect Wi-Fi diagnostics** and select whether Android Auto is running. No SSH login is required.
2. Optionally stop Android Auto yourself and collect another snapshot. If Wi-Fi disappears, that absence is useful evidence too. The app never stops Android Auto or changes the connection.
3. Connect ENET and existing SSH using **Find already enabled SSH**. In Activity press **Collect HU network via SSH**.
4. Press **Save wireless report** and choose a file. Share that text file and the session log when investigating access.

The order is flexible. The report keeps the latest three phone snapshots and one snapshot for each HU target, with individual UTC times and app versions. They survive disconnect, transport changes and app restarts in private phone storage where possible. Uninstalling or clearing app data removes them. Failed private saves are indicated in the export. Previous snapshots are historical, not proof of current network state.

## Phone snapshot

- Android/app/target SDK versions and device manufacturer/model; permission status without requesting runtime permissions.
- Visible network transports, default network, Internet/validation/VPN/restriction flags.
- Interface names, IPv4/IPv6 addresses and prefixes, routes, gateways, DHCP/DNS addresses, MTU and proxy/private-DNS presence where the API supports them.
- Available Wi-Fi frequency, RSSI, standard and link speeds. Android may withhold these; SSID/BSSID and Wi-Fi passwords are not requested.
- Phone interface metadata without hardware addresses.
- A separate diagnostic survey of TCP 22: at most 256 private on-link IPv4 hosts, eight workers, a 25-second budget and 500 ms per probe. Wide prefixes are narrowed to local /24 slices plus known on-link CarPlay/gateway/DHCP candidates. Self, public, off-link and subnet/broadcast targets are excluded. No DNS lookup, login, credential attempt or vehicle diagnostic payload is sent.
- Per-probe connection stage/error, banner outcome and duration. Raw banners are omitted. Incomplete work and network/address/route changes are reported. Ordinary automatic connection still checks at most four Wi-Fi candidates; the wider survey runs only through this diagnostic button.

A refusal, timeout or local network error is evidence, not a definitive firewall diagnosis. No response does not prove that all services or IPv6 access are unavailable. No traffic capture, multicast service discovery, IPv6 scan or arbitrary port scan is performed.

## HU snapshot

Existing authenticated SSH is required. Node identification is checked first. The collector queries the entry node and, when it is hu-jacinto, hu-omap through the established QNX route. Direct hu-omap access does not trigger a guessed reverse route to hu-jacinto.

Fixed read-only requests collect identity and SOCK context, interfaces, numeric routes, sockets, interface statistics, PF filter/NAT rules, forwarding values and availability of network/SSH/SFTP utilities. Every request records exit code, stdout/stderr and duration. SFTP is not used. Missing tools, unsupported options, permission failures and output/deadline limits remain visible.

The requests use documented QNX display options: [ifconfig -a](https://www.qnx.com/developers/docs/6.5.0SP1.update/com.qnx.doc.neutrino_utilities/i/ifconfig.html), [netstat -rn/-an/-in](https://www.qnx.com/developers/docs/6.5.0SP1.update/com.qnx.doc.neutrino_utilities/n/netstat.html), and [pfctl -sr/-sn](https://www.qnx.com/developers/docs/6.5.0SP1.update/com.qnx.doc.neutrino_utilities/p/pfctl.html). No filter reload/flush/enable, sysctl assignment, interface change, mount, upload, process control or boot modification is allowed. Wi-Fi SSH retains the exact-command allowlist.

Collection has a 70-second budget after node identification, with up to four seconds per request. Only the selected existing socket stack and main PF rules are queried. Alternate stacks, nested PF anchors and missing utilities can leave gaps. A network snapshot is not an atomic system snapshot or installation/recovery qualification.

## Export and privacy

Schema label: `NBTPM-WIRELESS-REPORT-1`, UTF-8 text. It contains network addresses, remote socket endpoints, rules, interface names and public SSH fingerprints. Recognizable VIN/MAC/password/token fields and Wi-Fi identifier/key lines are redacted before private persistence. Unrecognized sensitive text may remain; review before public sharing. No private-key, wireless-credential or arbitrary configuration files are read. Nothing is sent automatically.

Each retained snapshot is capped at 64 Ki characters with explicit truncation. The five snapshots fit a two MiB export limit. Source command output and errors have additional per-command limits. This report is separate from the general session log, so an older HU snapshot is not evicted by repeated button logging.

Offline checks: `python tests/test_wireless_diagnostics.py`, `python tests/test_wifi_access.py`, `python tests/test_session_log.py`. Android API access, picker behavior and actual HU utility output still require a physical run.
