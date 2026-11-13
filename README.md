# NBT Store Installer for Android

Independent Android installer for NBT Plugin Manager over USB-C Ethernet and ENET, with read-only access over existing CarPlay Wi-Fi. Dark theme only.

**Status: experimental SSH activation, diagnostics and initial manager installation.** Implemented: network-bound SSH over ENET or existing Wi-Fi, mandatory host-key fingerprint verification, a verified bundled store snapshot, optional local manager ZIP, bounded diagnostics, disconnect, and opt-in legacy SSH algorithms. Wi-Fi sessions allow diagnostics only. Credentials remain in memory and are not saved.

Ethernet discovery finds vehicle identity and SSH address candidates. SSH activation rechecks the selected gateway and uses a confirmed relay session. The initial installer places manager files in their final directories. Native HMI startup remains gated by qualified firmware and a one-shot arm; it is not unlocked by installation. General plugin installation, log export and debugger attachment remain unavailable; see [INITIAL_SETUP.md](docs/INITIAL_SETUP.md). Offline protocol tests are included. See [reference inspection](docs/REFERENCE.md). A debug APK can be built locally. Phone and HU testing is still pending.

## Diagnose before installing

Connect using existing SSH, then choose **Collect HU report** in Activity (also linked from SSH and Install). Save the result with **Save report JSON**. The collector does not upload or execute a program, install the store, remount a volume, clear recovery markers or enable SSH. An incomplete report remains exportable and is labelled as incomplete. See [DIAGNOSTIC_REPORT.md](docs/DIAGNOSTIC_REPORT.md).

## CarPlay Wi-Fi

Keep the phone connected to the car's existing CarPlay Wi-Fi. Select **CarPlay Wi-Fi · read-only access** in Connect, then **Check CarPlay Wi-Fi SSH**. Connect with the HU's Wi-Fi address, credentials and independently verified SSH fingerprint. The address used over ENET may not work over Wi-Fi.

Discovery checks only port 22 on at most four on-link CarPlay/gateway candidates. A manual on-link private IPv4 address and SSH port are supported. The app does not join a network, read Wi-Fi credentials, query vehicle identity over Wi-Fi, activate SSH or change the HU firewall. Initial installation stays ENET-only. Wireless Android Auto does not prove that SSH is reachable. See [WIRELESS_ACCESS.md](docs/WIRELESS_ACCESS.md).

## Build

Use JDK 17 and Android SDK 35. The included wrapper pins Gradle 8.11.1 with a distribution checksum; the project uses Android Gradle Plugin 8.9.2. On Windows:

```powershell
./build.ps1 -Sdk C:/Users/<user>/AppData/Local/Android/Sdk -Jdk C:/path/to/jdk-17
```

The helper runs APK assembly and Android Lint. It uses `JAVA_HOME` when `-Jdk` is omitted, or a local JDK 17 in `build/toolchain/`. The SDK defaults to `%LOCALAPPDATA%/Android/Sdk`. HTTP CONNECT proxy settings are read from `https_proxy` when present.

For Android Studio, open this directory and select JDK 17 as the Gradle JDK. For a configured shell:

```sh
./gradlew :app:assembleDebug :app:lintDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`. This APK uses a development signing key. General third-party plugin installation is unavailable. SSH activation sends diagnostic commands after confirmation.

Android controls permission to install APKs from each source and Play Protect checks. The app cannot suppress these prompts; signing an APK does not make it a verified download. See [Google's warning guidance](https://developers.google.com/android/play-protect/warning-dev-guidance).

The project uses the maintained JSch fork. Dependency source: https://github.com/mwiede/jsch
Build compatibility: https://developer.android.com/build/releases/about-agp

## Steps

1. **Connect:** choose ENET or existing CarPlay Wi-Fi, check access or enter addresses manually.
2. **SSH:** use existing SSH or confirm relay activation over ENET, then connect with a verified host key.
3. **Version:** the bundled snapshot is selected automatically. Use **Choose local store ZIP** to select another trusted manager bootstrap kit, or **Use bundled version** to switch back.
4. **Install:** **Install now** checks the HU and opens the final confirmation. **Run checks only** is available separately.

Use Back, Skip step, the numbered rail or the step menu at any time. Navigation does not run commands or bypass prerequisites. Activity contains progress, results, previous-operation checks and read-only diagnostics.

The app uses its dark palette regardless of Android light/dark mode. Android's document picker and keyboard are separate system surfaces and follow device settings.

No release lookup or download runs when selecting the bundled version. The snapshot is under `app/src/main/assets/store/`, with pinned archive and manifest digests. A normal APK build uses these committed inputs and does not require the native checkout. To intentionally refresh the bundled snapshot from a trusted native build:

```powershell
python tools/embed_manager_bundle.py --manager-root ../nbt-plugin-manager --version 0.1.0-dev
```

Native startup is still restricted; bundling does not qualify a firmware profile. Fields and output are not persisted across activity recreation. Credentials are not saved.

## Automatic discovery

In Access, choose **Detect vehicle & SSH hosts**. The app sends a bounded Ethernet identification query and checks SSH banners on a limited set of directly connected addresses. It fills VIN, MAC, diagnostic address, gateway and an SSH candidate when there is a single match. Identification takes up to 5 seconds; SSH probing takes up to 20 seconds with eight workers and at most 256 addresses. Wider networks are limited to the phone's local /24 plus the documented 169.254.199.99 candidate when on-link. Multiple matches require selection. It never logs in, enables SSH, or installs a package as part of discovery.

A diagnostic gateway is not necessarily the SSH host. A banner does not prove that a server is the HU or authenticate it. Username, password and independently verified host-key fingerprint remain manual. Changing the discovered SSH address clears the old fingerprint. Discovery can miss hosts, especially outside its bounded subnet search; manual entry remains available.

## Connection

The current preview requires an accessible Android Ethernet or Wi-Fi `Network`, an enabled SSH server (or the experimental ENET activation below), its address, username/password, and a host-key fingerprint verified through an existing trusted connection. The diagnostic gateway and SSH host can be different machines. Initial installation and activation require Ethernet. Ethernet tethering is not yet supported by the network binding implementation.

All project text is English. No parent repository source or build output is required.

See [docs/LIMITATIONS.md](docs/LIMITATIONS.md) for remaining work.

## Enable SSH

1. Connect USB-C Ethernet + ENET. Keep a separate Wi-Fi or mobile Internet connection available.
2. Use discovery or enter the diagnostic gateway IPv4 address, then press **Identify vehicle…**. The app queries that address for vehicle identity.
3. Check the VIN and confirm ownership, parked vehicle, stable power, and data transfer. Confirmation expires after 60 seconds; identity is checked again before activation.
4. The app connects to `wss://pretzel.bavarian-aa.uk:8443`. This third-party service receives VIN, MAC, diagnostic address, and diagnostic traffic. Its commands pass through a restrictive filter before reaching TCP port 6801 on the vehicle.
5. Provider success and SSH availability are separate results. Enter the HU SSH address to check its banner, then connect with a verified host-key fingerprint.

Activation has a 120-second deadline and no automatic retry. Cancel, disconnect, or activity destruction closes the session; commands already sent cannot be undone. Vehicle sockets use Ethernet; provider sockets and DNS use the selected Internet network with normal TLS validation.

This implementation has not been tested on a phone or HU. The filter can reject a legitimate provider workflow and does not prove that allowed commands are safe for your firmware. Do not remove it to force activation. See [limitations](docs/LIMITATIONS.md).

## Local store ZIPs

Choose a bootstrap archive built with `tools/build_manager_bundle.py`. The fixed nine-file schema, bounds, CRC, SHA-256 and ARM ELF headers are checked. Generic plugin packages and installer scripts are refused. These checks do not authenticate the publisher or prove firmware compatibility. See [INITIAL_SETUP.md](docs/INITIAL_SETUP.md).

## Verification

With JDK 17+ and Python:

```sh
python tests/test_bundled_store.py
python tests/test_manager_bundle.py
python tests/test_wifi_access.py
python tests/test_hu_report.py
python tests/test_hu_collector.py
```

The native transaction tests require a POSIX host and mock QNX-specific commands. No test connects to a real HU.
