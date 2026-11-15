#!/usr/bin/env python3
"""Pin the subscription-only QNX discovery build. Never takes a store ZIP."""
import argparse
import hashlib
from pathlib import Path
import struct


def build(binary, output):
    if binary.name != "nbtpm-manual-discovery" or not 52 <= binary.stat().st_size <= 1024*1024:
        raise ValueError("Expected bounded nbtpm-manual-discovery executable")
    raw=binary.read_bytes()
    if raw[:7] != b"\x7fELF\x01\x01\x01" or struct.unpack_from("<HH",raw,16)!=(2,40):
        raise ValueError("Expected ARM ELF32 executable")
    offset=struct.unpack_from("<I",raw,28)[0];size,count=struct.unpack_from("<HH",raw,42)
    if size!=32 or not 0<count<=64 or offset<52 or offset+count*size>len(raw):raise ValueError("Invalid ELF headers")
    dynamic=False;interpreter=False;executable=False;entry=struct.unpack_from("<I",raw,24)[0]
    for i in range(count):
        kind,file,address,_,length,memory,flags,_=struct.unpack_from("<8I",raw,offset+i*size)
        if kind==2:dynamic=True
        if kind==3:
            if raw[file:file+length]!=b"/usr/lib/ldqnx.so.2\0":raise ValueError("Unexpected interpreter")
            interpreter=True
        if kind==1:
            if length>memory or file+length>len(raw) or address+memory>0x100000000:raise ValueError("Invalid load range")
            executable|=bool(flags&1 and address<=entry<address+length)
    if not dynamic or not interpreter or not executable:raise ValueError("Expected dynamic QNX executable")
    if b"NBTPM-MANUAL-DISCOVERY-2\n" not in raw or b"load_requests=0\n" not in raw:
        raise ValueError("Discovery output markers missing")
    # The helper resolves only connection/client/notification symbols, never an output stream or loader.
    for forbidden in (b"_ZN11CDSIOStream",b"requestProcessMessage",b"registerMOSTClient",b"TRIAL_ALLOWED"):
        if forbidden in raw:raise ValueError("Forbidden sender/activation symbol in discovery build")
    output.mkdir(parents=True,exist_ok=True)
    (output/"discovery.bin").write_bytes(raw)
    sha=hashlib.sha256(raw).hexdigest()
    (output/"metadata.properties").write_bytes(f"NBTPM-TRANSPORT-ASSET-1\nsha256={sha}\nsize={len(raw)}\n".encode("ascii"))
    print("Pinned subscription-only probe:",len(raw),"bytes; SHA-256",sha)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument("binary",type=Path)
    parser.add_argument("--output",type=Path,default=Path(__file__).resolve().parents[1]/"app/src/main/assets/manual")
    args=parser.parse_args();build(args.binary,args.output)
