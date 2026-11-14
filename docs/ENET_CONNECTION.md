# ENET connection

1. Connect USB-C Ethernet → ENET → vehicle OBD port.
2. Open Connect and watch the live Ethernet, car and HU rows.
3. Use **Open Ethernet tethering settings** if your phone/setup needs Ethernet tethering. The app opens the system page; you change the switch yourself. The page and availability depend on the manufacturer and connected adapter. Return to the app to check actual access.
4. For an existing server, choose **Find already enabled SSH**. Otherwise **Find car & enable SSH** performs separate vehicle identification and asks for activation confirmation.

## What the live rows mean

- **Ethernet:** one non-VPN Ethernet Network visible to this app. IPv4 is needed for ENET probes. An adapter alone is not proof of a usable IP path.
- **Car:** a complete BMW identity reply on UDP 6811. Gateway and HU SSH addresses can differ. Multiple/conflicting replies are not automatically selected.
- **HU:** a reply from diagnostic target 0x63 to tester 0xF4 after the fixed ReadDataByIdentifier F190 request on TCP 6801. ACKs, request echoes and replies from other ECUs do not confirm the HU. A final negative reply proves an addressed ECU responded but does not mean the identifier was readable. Timeouts, malformed replies and unreachable-target indications stay unconfirmed.
- **SSH:** shown separately after a live check. An enabled server and trusted login are not prerequisites for vehicle/HU visibility. A diagnostic reply does not authenticate SSH or prove native firmware compatibility.

Monitoring starts when the activity is visible. Network callbacks invalidate old results; polling repeats after a five-second idle interval. UDP reception is bounded to 1.8 seconds, with short bind retries for the existing Android EPERM case. The HU connect timeout is 600 ms and its response has a 1.4-second total read deadline, a 64 KiB frame cap and a 32-frame limit.

Monitoring shares the application's operation worker. Starting an operation closes pending monitor sockets before that operation runs. It is paused during relay activation, transfers, installation and other explicit operations, and stopped when the activity is not visible. Late results from cancelled checks, replaced networks or changed addresses/routes are discarded. Monitoring never authenticates SSH, enables it, changes sessions/security, writes identifiers, reboots or uploads files.

If Android exposes no Ethernet Network, the app may report possible wired interface names/addresses as a hint. This does not establish adapter ownership or car reachability. Some tethering implementations hide downstream Ethernet from ordinary apps; opening Settings does not remove this limitation. No fallback to another vehicle transport occurs.

The shortcut tries Android's tethering Settings actions, then general network/Settings pages. AOSP's [tethering page](https://android.googlesource.com/platform/packages/apps/Settings/+/main/src/com/android/settings/network/tether/TetherSettings.java) includes the Ethernet tethering preference. The app does not request privileged tethering permissions or toggle networking automatically.

## Reports

**Activity → Collect HU network via SSH** uses existing authenticated ENET SSH to query fixed interface, route, socket, PF and forwarding information on the entry node and, where applicable, hu-omap. Missing tools, errors and exit codes remain visible; SFTP is not needed for this collection.

**Save ENET report** writes UTF-8 text labelled `NBTPM-ENET-REPORT-1`. It includes the latest live status and optional last HU snapshots. Capture times can differ and paused/unconfirmed checks are labelled. Snapshots persist privately across restarts; no report is sent automatically. Addresses and public SSH fingerprints remain; recognizable secrets/VIN/MAC fields are redacted. Review remote output before sharing. Each snapshot is capped at 64 Ki characters with explicit truncation, and the export limit is two MiB.

CarPlay Wi-Fi transport and its scans/reports are removed. The relay can still use separate mobile data or an Internet network; vehicle sockets always use verified Ethernet.

Host checks: `python tests/test_enet_status.py`, `python tests/test_enet_activation_discovery.py`, `python tests/test_ssh_onboarding.py`. Actual tethering Settings behavior, adapter changes and HU replies need a physical run.
