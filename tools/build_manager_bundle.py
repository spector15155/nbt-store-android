#!/usr/bin/env python3
"""Build a deterministic-shape NBTPM bootstrap ZIP from an adjacent manager build."""
import argparse
import hashlib
from pathlib import Path
import zipfile

PAYLOAD_PATHS = [
    ("nbtpm-inspect", Path("build/nbtpm-inspect")),
    ("nbtpm", Path("build/lab/nbtpm")),
    ("nbtpm-boot-guard", Path("build/lab/nbtpm-boot-guard")),
    ("libNpmManager.so", Path("build/lab/NpmManager/libNpmManager.so")),
    ("NpmManager.manifest", Path("build/lab/NpmManager/NpmManager.manifest")),
    ("NpmManager.xml", Path("build/lab/NpmManager/NpmManager.xml")),
    ("NpmManager_ALL_Texts.zip", Path("build/lab/NpmManager/NpmManager_ALL_Texts.zip")),
    ("NpmManager_ALL_Images.zip", Path("build/lab/NpmManager/NpmManager_ALL_Images.zip")),
]


def build(manager_root: Path, output: Path) -> None:
    contents = []
    rows = ["NBTPM-BOOTSTRAP-1"]
    for archive_name, relative_path in PAYLOAD_PATHS:
        source = manager_root / relative_path
        if not source.is_file():
            raise FileNotFoundError(f"Required manager build file is missing: {source}")
        data = source.read_bytes()
        contents.append((archive_name, data))
        rows.append(f"file {archive_name} {len(data)} {hashlib.sha256(data).hexdigest()}")
    manifest = ("\n".join(rows) + "\n").encode("ascii")
    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_STORED) as bundle:
        bundle.writestr("bootstrap.npm", manifest)
        for name, data in contents:
            bundle.writestr(name, data)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manager-root", required=True, type=Path, help="Adjacent nbt-plugin-manager checkout")
    parser.add_argument("--output", required=True, type=Path, help="Output .zip path")
    args = parser.parse_args()
    build(args.manager_root.resolve(), args.output.resolve())
    print(f"Wrote {args.output}")


if __name__ == "__main__":
    main()
