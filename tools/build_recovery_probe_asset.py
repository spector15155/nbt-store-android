#!/usr/bin/env python3
"""Pin a previously built static read-only probe. Does not build or bundle the mutating guard."""
import argparse
import hashlib
from pathlib import Path
import struct


def build(binary, output):
    if binary.name != "nbtpm-recovery-probe" or not 52 <= binary.stat().st_size <= 1024*1024:
        raise ValueError("Expected bounded nbtpm-recovery-probe executable")
    raw = binary.read_bytes()
    if raw[:7] != b"\x7fELF\x01\x01\x01" or struct.unpack_from("<HH", raw, 16) != (2, 40):
        raise ValueError("Expected ARM ELF32 executable")
    offset = struct.unpack_from("<I", raw, 28)[0]
    size, count = struct.unpack_from("<HH", raw, 42)
    if size != 32 or not 0 < count <= 64 or offset < 52 or offset + count*size > len(raw):
        raise ValueError("Invalid ELF headers")
    if any(struct.unpack_from("<I", raw, offset+i*size)[0] in (2,3) for i in range(count)):
        raise ValueError("Probe has dynamic-library dependencies")
    if b"NBTPM-RECOVERY-PROBE-1\0" not in raw or b"TRIAL_ALLOWED" in raw:
        raise ValueError("Not the diagnostic-only probe")
    output.mkdir(parents=True, exist_ok=True)
    (output/"probe.bin").write_bytes(raw)
    (output/"metadata.properties").write_bytes(("NBTPM-PROBE-ASSET-1\nsha256="+hashlib.sha256(raw).hexdigest()+"\nsize="+str(len(raw))+"\n").encode("ascii"))
    print("Pinned diagnostic probe:", len(raw), "bytes; SHA-256", hashlib.sha256(raw).hexdigest())


if __name__ == "__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("binary", type=Path)
    parser.add_argument("--output", type=Path, default=Path(__file__).resolve().parents[1]/"app/src/main/assets/recovery")
    args=parser.parse_args()
    build(args.binary,args.output)
