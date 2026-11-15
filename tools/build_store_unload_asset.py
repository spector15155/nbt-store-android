#!/usr/bin/env python3
"""Pin the experimental NpmManager unload-only helper. No vehicle access."""
from pathlib import Path
import hashlib, struct

ROOT=Path(__file__).resolve().parents[1]
def build(binary,output):
    raw=binary.read_bytes()
    if binary.name!='nbtpm-store-unload' or not 52<=len(raw)<=1024*1024 or raw[:7]!=b'\x7fELF\x01\x01\x01' or struct.unpack_from('<HH',raw,16)!=(2,40):raise ValueError('Expected bounded ARM ELF32 unload helper')
    offset=struct.unpack_from('<I',raw,28)[0];size,count=struct.unpack_from('<HH',raw,42)
    if size!=32 or not 0<count<=64 or offset<52 or offset+size*count>len(raw):raise ValueError('Invalid ELF headers')
    for marker in [b'NBTPM-STORE-UNLOAD-1',b'unload-store\0',b'store-unload-attempt\0',b'store-unload-result\0',b'/proc/%u/as',b'observation_seconds=']:
        if marker not in raw:raise ValueError('Missing unload marker: '+repr(marker))
    for marker in [b'install-store\0',b'registered-start\0',b'TRIAL_ALLOWED',b'remount,rw',b'NBTPM-HMI-1 ']:
        if marker in raw:raise ValueError('Unexpected installation/permission marker: '+repr(marker))
    output.mkdir(exist_ok=True,parents=True);(output/'unload.bin').write_bytes(raw)
    digest=hashlib.sha256(raw).hexdigest();(output/'metadata.properties').write_text(f'NBTPM-TRANSPORT-ASSET-1\nsha256={digest}\nsize={len(raw)}\n',newline='\n')
    print('Pinned unload-only helper:',len(raw),digest)

if __name__=='__main__':build(ROOT.parent/'nbt-plugin-manager/build/lab/nbtpm-store-unload',ROOT/'app/src/main/assets/store-unload')
