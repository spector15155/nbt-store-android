"""Host-side manager bundle regression cases; requires Python 3 and JDK 17+ only."""
import hashlib
import io
from pathlib import Path
import struct
import subprocess
import tempfile
import warnings
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PAYLOAD = [
    "nbtpm-inspect", "nbtpm", "nbtpm-boot-guard", "libNpmManager.so",
    "NpmManager.manifest", "NpmManager.xml", "NpmManager_ALL_Texts.zip",
    "NpmManager_ALL_Images.zip",
]


def elf(kind):
    data = bytearray(52)
    data[:7] = b"\x7fELF\x01\x01\x01"
    data[16:20] = struct.pack("<HH", kind, 40)
    return bytes(data)


def fixture(wrong_elf=False):
    files = {name: (elf(3 if name.endswith(".so") else 2) if name in PAYLOAD[:4]
                    else (b"broken ELF" if wrong_elf and name == "nbtpm" else (b"sample-" + name.encode())))
             for name in PAYLOAD}
    # The wrong-ELF case is deliberately hash-consistent, so the ELF guard is exercised.
    if wrong_elf:
        files["nbtpm"] = b"broken ELF"
    lines = ["NBTPM-BOOTSTRAP-1"]
    lines += [f"file {name} {len(files[name])} {hashlib.sha256(files[name]).hexdigest()}" for name in PAYLOAD]
    return {"bootstrap.npm": ("\n".join(lines) + "\n").encode("ascii"), **files}


def archive(files, duplicate=False):
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", compression=zipfile.ZIP_STORED) as z:
        for name, data in files.items():
            z.writestr(name, data)
        if duplicate:
            with warnings.catch_warnings():
                warnings.simplefilter("ignore")
                z.writestr("bootstrap.npm", files["bootstrap.npm"])
    return out.getvalue()


def run_java(class_dir, data, accepted, label):
    with tempfile.TemporaryDirectory(prefix="nbt-manager-case-") as temp:
        temp = Path(temp)
        zip_path = temp / "bundle.zip"
        destination = temp / "stage"
        zip_path.write_bytes(data)
        subprocess.run(["java", "-cp", str(class_dir), "ManagerBundleTest", str(zip_path),
                        str(destination), "accept" if accepted else "reject"], check=True)
    print("PASS", label)


def main():
    cases = [("valid", archive(fixture()), True)]
    changed = fixture()
    changed["NpmManager.xml"] = b"tampered"
    cases.append(("bad-hash", archive(changed), False))
    good = fixture()
    cases.append(("extra-entry", archive({**good, "extra": b"no"}), False))
    cases.append(("duplicate-entry", archive(good, duplicate=True), False))
    cases.append(("traversal-entry", archive({**good, "../escape": b"no"}), False))
    cases.append(("wrong-elf", archive(fixture(wrong_elf=True)), False))
    truncated = archive(fixture())
    with zipfile.ZipFile(io.BytesIO(truncated)) as z:
        last = z.infolist()[-1]
        header = last.header_offset
        name_len, extra_len = struct.unpack_from("<HH", truncated, header + 26)
        payload_start = header + 30 + name_len + extra_len
        cut_at = payload_start + last.file_size - 1
    truncated = truncated[:cut_at] + truncated[cut_at + 1:]
    cases.append(("truncated", truncated, False))

    with tempfile.TemporaryDirectory(prefix="nbt-manager-classes-") as class_dir:
        subprocess.run(["javac", "--release", "17", "-d", class_dir,
                        str(ROOT / "app/src/main/java/dev/nbt/workbench/ManagerBundle.java"),
                        str(ROOT / "tests/ManagerBundleTest.java")], check=True)
        for label, data, accepted in cases:
            run_java(class_dir, data, accepted, label)

        # Exercise the requested builder input mapping and ensure its output imports cleanly.
        with tempfile.TemporaryDirectory(prefix="nbt-manager-builder-") as temp:
            temp = Path(temp)
            import sys
            sys.path.insert(0, str(ROOT / "tools"))
            try:
                import build_manager_bundle
                manager_root = temp / "manager"
                sample = fixture()
                for name, relative in build_manager_bundle.PAYLOAD_PATHS:
                    data = sample[name]
                    target = manager_root / relative
                    target.parent.mkdir(parents=True, exist_ok=True)
                    target.write_bytes(data)
                output = temp / "built.zip"
                build_manager_bundle.build(manager_root, output)
                with zipfile.ZipFile(output) as z:
                    if z.namelist() != ["bootstrap.npm", *PAYLOAD]:
                        raise AssertionError("Builder emitted unexpected entry names/order")
                run_java(class_dir, output.read_bytes(), True, "builder-output")
            finally:
                sys.path.remove(str(ROOT / "tools"))
    print(f"{len(cases) + 1} manager bundle cases passed")


if __name__ == "__main__":
    main()
