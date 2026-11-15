# Supplied HU plugin export: 2026-11-15

Inputs: `nbt-plugins-20261115-162800.zip` and `nbt-session-20261115-163032.log.txt`, APK 0.14.29. Reviewed locally without executing exported software or connecting to the HU.

## Archive verification

The ZIP opens, has no duplicate or unreported entries, and passes CRC validation. All 43 captured files match their declared size and SHA-256. `review.json` is the last entry and reports `archive_complete=true`, `all_files_captured=true`, zero skipped items and 4,681,356 source bytes. Both user plugin roots under `/fs/sda1/opt/hmi/data/ID5` were absent. This confirms the supplied export, not an atomic or full-HU backup.

| Plugin | Root | Files | Bytes | autoStart |
| --- | --- | ---: | ---: | --- |
| NbtAad | Plugins | 10 | 300,672 | yes |
| NpmManager | Plugins | 5 | 56,278 | no |
| ActiveSeating | PluginsCoded | 19 | 2,793,329 | yes |
| SecurityMenu | PluginsCoded | 9 | 1,531,077 | yes |

NbtAad includes five `.old` files. ActiveSeating includes its bitmap directory. The stock plugins include `.p12` and `.p7b` files; keep the source archive private rather than publishing it as a distributable package.

All five NpmManager files match the APK's bundled store 0.1.1-dev byte for byte. Its library SHA-256 is `4d37427d55d0787cc80a1dc57e0fa47c90851c673d02f2cccb25561293b5f40b`. This does not confirm initialization or UI health.

The manifest connector IDs are 210 for NbtAad and NpmManager, 17 for ActiveSeating, and 200 for SecurityMenu. These are observations, not evidence of a conflict or permission to change IDs. The exported XML, resources and stock libraries are available for later ABI/UI review.

## Current startup blocker

At 16:30:24 the installed guard returned:

```text
trial=0 attempt=0 disabled=0 manifest=1 usb_stop=0 hmi_arm=0
```

The earlier RAM inspection reached `/fs/sda1/opt/nbtpm/hmi-arm` without PM025 and reported that no bounded regular arm file was available. The installed guard status confirms the arm was absent. The counted-NUL resolver fix is therefore working on this path.

Allow one start then failed locally with `Timeout must be between 1 and 120000 ms`. Its controller requested 300,000 ms for `arm`; `SshClient` rejected this before opening an SSH channel. No arm command or PluginLoad was sent by that attempt. The same invalid timeout was present in the following `gate` call.

APK 0.14.30 changes both calls to 120,000 ms, preserving the SSH limit. Tests run the real controller and SSH validator with synthetic channels: new/prepared trials, existing arms, stop markers, command failure and unknown completion. No automatic retry or startup is added. Native kit files are unchanged; another HU file installation is not needed for this Android fix.

Next target check: update the APK, connect ENET SSH, choose Allow one start and, only after confirmed permission, Start store once within the 60-second arm window. Save the session log. A failure should stop the sequence; do not clear native state or repeat an uncertain load automatically. Native startup and recovery are still unconfirmed.
