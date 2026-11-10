# NBT Workbench for Android

Independent Android project for phone-based NBT Evo development over USB-C Ethernet and ENET.

**Status: experimental SSH activation and diagnostics, not an installer release.** Implemented: Ethernet-bound SSH, mandatory host-key fingerprint verification, bounded inventory/status/log reads, local ZIP package inspection, disconnect, and opt-in legacy SSH algorithms. Credentials remain in memory and are not saved.

SSH activation identifies the vehicle at a manually entered gateway and uses a confirmed relay session. Automatic address discovery, package installation, log export, and debugger attachment are not implemented. Offline protocol tests are included. See [reference inspection](docs/REFERENCE.md). A debug APK can be built locally. Phone and HU testing is still pending.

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

Output: `app/build/outputs/apk/debug/app-debug.apk`. This APK uses a development signing key and has package installation disabled. SSH activation sends diagnostic commands after confirmation.

The project uses the maintained JSch fork. Dependency source: https://github.com/mwiede/jsch
Build compatibility: https://developer.android.com/build/releases/about-agp

## Screens

- **Connect:** SSH credentials and host-key verification; optional vehicle identification and confirmed SSH activation. Port and legacy algorithms are under Advanced settings.
- **Diagnostics:** inventory, manager logs, and operation status. Available after an SSH connection.
- **Packages:** inspect a local ZIP. Installation remains disabled.
- **Activity:** latest operation output, selectable for inspection. The status strip opens this screen from any tab.

Navigation stays available during an operation. Conflicting actions are disabled; activation can be cancelled. Fields and output are not persisted across activity recreation.

## Connection

The current preview requires an Android Ethernet `Network`, an enabled SSH server (or the experimental activation below), its address, username/password, and a host-key fingerprint verified through an existing trusted connection. The diagnostic gateway and SSH host can be different machines. Ethernet tethering is not yet supported by the network binding implementation.

All project text is English. No parent repository source or build output is required.

See [docs/LIMITATIONS.md](docs/LIMITATIONS.md) for remaining work.

## Enable SSH

1. Connect USB-C Ethernet + ENET. Keep a separate Wi-Fi or mobile Internet connection available.
2. Enter the diagnostic gateway IPv4 address and press **Identify vehicle…**. The app queries that address for vehicle identity.
3. Check the VIN and confirm ownership, parked vehicle, stable power, and data transfer. Confirmation expires after 60 seconds; identity is checked again before activation.
4. The app connects to `wss://pretzel.bavarian-aa.uk:8443`. This third-party service receives VIN, MAC, diagnostic address, and diagnostic traffic. Its commands pass through a restrictive filter before reaching TCP port 6801 on the vehicle.
5. Provider success and SSH availability are separate results. Enter the HU SSH address to check its banner, then connect with a verified host-key fingerprint.

Activation has a 120-second deadline and no automatic retry. Cancel, disconnect, or activity destruction closes the session; commands already sent cannot be undone. Vehicle sockets use Ethernet; provider sockets and DNS use the selected Internet network with normal TLS validation.

This implementation has not been tested on a phone or HU. The filter can reject a legitimate provider workflow and does not prove that allowed commands are safe for your firmware. Do not remove it to force activation. See [limitations](docs/LIMITATIONS.md).

## Inspect a build

Create an NBTPM package directory with `package.npm` and its declared plugin files, then ZIP the contents directly (no enclosing folder). On Windows:

```powershell
Compress-Archive -Path ./my-package/* -DestinationPath ./my-package.zip
```

Open **Packages → Choose ZIP file** and select the archive using Android's file picker. The report shows ID, version, target firmware fingerprint, file count, and payload size. Inspection is local and streams the ZIP without extracting files or requesting storage permissions.

Checks: fixed file list, reserved IDs, numeric version, no dependencies, SHA-256, sizes, ZIP CRC, and basic ELF architecture/type. Limits: 32 MiB per file, 128 MiB payload, 16 KiB manifest. Paths, directory entries, duplicates, and extra files are rejected.

This is transport integrity validation. Nested resource ZIP contents, XML semantics, firmware ABI, and publisher identity are not validated yet. A passing report does not authorize installation. The app does not retain the package; installation must revalidate its own staged copy.

Host regression tests (JDK 17+ and Python):

```sh
python tests/test_packages.py
```
