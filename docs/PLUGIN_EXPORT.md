# Plugin export

APK 0.14.29 adds **Install > Export all plugins ZIP**. Connect SSH over ENET, press the button, and choose a phone document named `nbt-plugins-<UTC timestamp>.zip`. Keep the app open and the connection active until completion.

The supplied 16:28 export captured 43 files from four plugins with zero skips; all declared sizes, CRCs and SHA-256 hashes verified locally. See [the review](PLUGIN_EXPORT_REVIEW.md). This confirms this export, not every firmware layout or snapshot consistency.

The collector reads these physical paths on `hu-omap`, routing through `hu-jacinto` when needed:

- `/fs/sda0/opt/hmi/ID5/data/ro/Plugins`
- `/fs/sda0/opt/hmi/ID5/data/ro/PluginsCoded`
- `/fs/sda1/opt/hmi/data/ID5/Plugins`
- `/fs/sda1/opt/hmi/data/ID5/PluginsCoded`

The latter two correspond to the user trees under `/var/opt/hmi/data/ID5` on the supplied HU. Missing roots are recorded; no full-disk search or manifest-reference traversal is performed.

Each regular file is streamed directly to the phone with its original bytes. ZIP entries use `files` followed by the physical path, preserving directories. Hidden files are included. Manifests, libraries, XML and nested resource archives remain unchanged; resource ZIPs are not extracted. No ELF compatibility check is imposed on an offline export.

`review.json` is written last and contains:

- Schema `NBTPM-PLUGIN-EXPORT-1`, app version, UTC start time and route.
- The four roots, directory inventories, absent roots and explicit skipped-item statuses.
- Source paths, archive entry names, sizes, UID/GID, modes and SHA-256 for captured files.
- `archive_complete` for a completed archive and `all_files_captured` for an export without gaps.
- `hu_writes_requested=false`, `snapshot_atomic=false`, `restore_supported=false` and `external_dependencies_collected=false`.

The operation sends only directory, metadata and file-read commands. It does not upload a helper, create a HU archive, remount, activate plugins or restart HMI. Binary contents are omitted from the session log. The ZIP itself is not redacted; review its contents before sharing.

## Limits and failures

Each file is limited to 128 MiB; total input is limited to 1 GiB. The shared deadline is 15 minutes. At most 8,192 inventory items, 1,024 directory visits, 12 nested directory levels and 512 children per directory are considered. Directory output has a 60,000-byte budget. Names must be printable ASCII, at most 128 characters, without slash, backslash or `|`; paths are limited to 1,024 characters. Names are validated and shell-quoted before use; `.` and `..` components are forbidden.

Links and special files are recorded without following them. Non-root-owned, world-writable or special-mode files are skipped. Metadata refused by the size/type policy is also recorded as a gap. Other files continue to export. A directory depth/listing limit sets `all_files_captured=false`; global item/directory/byte limits stop the export.

File size and numeric `ls` metadata are compared before and after reading. A short/oversized stream, changed metadata, nonzero read exit, lost ENET/SSH session, expired deadline or phone write error stops export without retry. No completion report is written after those failures. A phone document may remain partial; use it only after the app reports success and the ZIP opens with a valid `review.json`.

The snapshot is not atomic: timestamp precision and privileged path-replacement races remain limitations. Dependencies outside the four trees, including external processes and shared framework libraries, are not included. This archive supplies material for offline inspection, not a verified full-HU backup or automatic restore.

## Local verification

```sh
python tests/test_plugin_archive.py
python tests/test_startup_review_archive.py
python tests/test_firmware_review_archive.py
python tests/test_hu_collector.py
python tests/test_qnx_read_scripts.py
```

Tests use synthetic SSH endpoints and temporary local trees. They verify hashes and original bytes, direct/Qnet routing, hidden and quoted names, path boundaries, symlink/special-file gaps, metadata changes, stream bounds, connection changes and incomplete exports. They never access a vehicle. Target performance and completeness still need a real export.
