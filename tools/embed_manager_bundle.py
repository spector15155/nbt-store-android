#!/usr/bin/env python3
"""Embed a native manager build and its immutable digest metadata in the APK assets."""
import argparse
import hashlib
import re
import shutil
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import build_manager_bundle


def embed(manager_root: Path, assets_dir: Path, version: str) -> tuple[str, str]:
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._+-]{0,63}", version):
        raise ValueError("Version must match [A-Za-z0-9][A-Za-z0-9._+-]{0,63}")
    assets_dir.mkdir(parents=True, exist_ok=True)
    archive = assets_dir / "manager.zip"
    metadata = assets_dir / "metadata.properties"
    build_manager_bundle.build(manager_root.resolve(), archive)
    archive_digest = hashlib.sha256(archive.read_bytes()).hexdigest()
    with __import__("zipfile").ZipFile(archive) as bundle:
        manifest_digest = hashlib.sha256(bundle.read("bootstrap.npm")).hexdigest()
    metadata.write_text(
        f"version={version}\narchive.sha256={archive_digest}\nmanifest.sha256={manifest_digest}\n",
        encoding="ascii",
        newline="\n",
    )
    for name in ("LICENSE.md", "NOTICE.md"):
        shutil.copyfile(manager_root / name, assets_dir / name)
    return archive_digest, manifest_digest


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manager-root", required=True, type=Path,
                        help="Adjacent nbt-plugin-manager checkout")
    parser.add_argument("--assets-dir", type=Path,
                        default=ROOT / "app/src/main/assets/store",
                        help="APK asset destination")
    parser.add_argument("--version", default="0.1.0-dev", help="Pinned store label")
    args = parser.parse_args()
    archive_digest, manifest_digest = embed(args.manager_root, args.assets_dir, args.version)
    print(f"Embedded {args.version}; archive.sha256={archive_digest}; manifest.sha256={manifest_digest}")


if __name__ == "__main__":
    main()
