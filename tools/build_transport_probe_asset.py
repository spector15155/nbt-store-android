#!/usr/bin/env python3
"""Pin the subscription-only QNX discovery build. Never takes a store ZIP."""
import argparse
import hashlib
from pathlib import Path
import struct


def build(binary, output, registration=False, version=False, load=False):
    if sum(bool(item) for item in (registration,version,load))>1:raise ValueError("Choose one probe variant")
    name="nbtpm-manual-load" if load else "nbtpm-manual-version" if version else "nbtpm-manual-registration" if registration else "nbtpm-manual-discovery"
    if binary.name != name or not 52 <= binary.stat().st_size <= 1024*1024:
        raise ValueError("Expected bounded "+name+" executable")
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
    marker=b"NBTPM-MANUAL-LOAD-1\n" if load else b"NBTPM-MANUAL-VERSION-1\n" if version else b"NBTPM-MANUAL-REGISTRATION-1\n" if registration else b"NBTPM-MANUAL-DISCOVERY-2\n"
    if marker not in raw or (not load and b"load_requests=0\n" not in raw) or (load and b"load_requests=%u\n" not in raw):
        raise ValueError("Discovery output markers missing")
    # Discovery has no output stream. Registration sends two DSI requests.
    # The version variant sends one fixed HMIVersionInfo Get. None names a
    # processMessage/controller symbol or a plugin loader.
    forbidden_symbols=(b"requestProcessMessage",b"registerDevCtrls",b"registerMOSTClient",b"TRIAL_ALLOWED")
    if not registration and not version and not load:forbidden_symbols+=(b"_ZN11CDSIOStream",)
    if registration and b"most_messages_requested=0\n" not in raw:raise ValueError("Registration action marker missing")
    if registration and (b"register-check\0" not in raw or b"NbtPmTransportCheck\0" not in raw):raise ValueError("Fixed registration identity missing")
    if version and (b"most_messages_requested=%u\n" not in raw or b"most_messages_requested=0\n" in raw):raise ValueError("Version action marker missing")
    if version and (b"version-check\0" not in raw or b"NbtPmTransportCheck\0" not in raw):raise ValueError("Fixed version identity missing")
    if load and (b"most_messages_requested=%u\n" not in raw or b"most_messages_requested=0\n" in raw):raise ValueError("Load action marker missing")
    if load and (b"load-check\0" not in raw or b"NpmManager\0" not in raw or b"startup_approved=0\n" not in raw):raise ValueError("Fixed load identity missing")
    for forbidden in forbidden_symbols:
        if forbidden in raw:raise ValueError("Forbidden sender/activation symbol in discovery build")
    output.mkdir(parents=True,exist_ok=True)
    filename="load.bin" if load else "version.bin" if version else "registration.bin" if registration else "discovery.bin"
    properties="load.properties" if load else "version.properties" if version else "registration.properties" if registration else "metadata.properties"
    (output/filename).write_bytes(raw)
    sha=hashlib.sha256(raw).hexdigest()
    (output/properties).write_bytes(f"NBTPM-TRANSPORT-ASSET-1\nsha256={sha}\nsize={len(raw)}\n".encode("ascii"))
    print("Pinned load probe:" if load else "Pinned version probe:" if version else "Pinned registration probe:" if registration else "Pinned subscription-only probe:",len(raw),"bytes; SHA-256",sha)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument("binary",type=Path)
    parser.add_argument("--output",type=Path,default=Path(__file__).resolve().parents[1]/"app/src/main/assets/manual")
    parser.add_argument("--registration",action="store_true",help="Pin the separate DSI registration-only build")
    parser.add_argument("--version",action="store_true",help="Pin the one-shot HMIVersionInfo route build")
    parser.add_argument("--load",action="store_true",help="Pin the one-shot NpmManager load build")
    args=parser.parse_args();build(args.binary,args.output,args.registration,args.version,args.load)
