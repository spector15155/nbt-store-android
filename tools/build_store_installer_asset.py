#!/usr/bin/env python3
"""Embed the paired store kit and its fixed native installer. No vehicle access."""
from pathlib import Path
import hashlib, struct, zipfile

ROOT=Path(__file__).resolve().parents[1]

def build(manager):
    archive=(manager/'build/ui-preview/manager.zip').read_bytes()
    with zipfile.ZipFile(manager/'build/ui-preview/manager.zip') as z:
        manifest=z.read('bootstrap.npm');digest=hashlib.sha256(manifest).hexdigest()
        if b'<autoStart>no</autoStart>' not in z.read('NpmManager.manifest'):raise ValueError('Autostart must be off')
    binary=(manager/'build/lab/nbtpm-store-install').read_bytes()
    if not 52<=len(binary)<=1024*1024 or binary[:7]!=b'\x7fELF\x01\x01\x01' or struct.unpack_from('<HH',binary,16)!=(2,40):raise ValueError('Expected bounded ARM ELF32 installer')
    offset=struct.unpack_from('<I',binary,28)[0];size,count=struct.unpack_from('<HH',binary,42)
    if size!=32 or not 0<count<=64 or offset<52 or offset+count*size>len(binary):raise ValueError('Invalid ELF headers')
    interpreter=False;dynamic=False
    for i in range(count):
        kind,file,_,_,length,_,_,_=struct.unpack_from('<8I',binary,offset+i*size)
        if kind==2:dynamic=True
        if kind==3:
            if binary[file:file+length]!=b'/usr/lib/ldqnx.so.2\0':raise ValueError('Unexpected QNX interpreter')
            interpreter=True
    if not dynamic or not interpreter:raise ValueError('Expected dynamic QNX installer')
    for marker in [digest.encode(),b'NBTPM-STORE-INSTALL-1',b'install-store\0',b'store-install-attempt\0',b'load-intent\0',b'/proc/%u/as']:
        if marker not in binary:raise ValueError('Installer and store kit do not match: '+repr(marker))
    assets=ROOT/'app/src/main/assets';store=assets/'store';output=assets/'store-install';output.mkdir(exist_ok=True)
    (store/'manager.zip').write_bytes(archive)
    (store/'metadata.properties').write_text(f'version=0.1.3-dev\narchive.sha256={hashlib.sha256(archive).hexdigest()}\nmanifest.sha256={digest}\n',newline='\n')
    (output/'installer.bin').write_bytes(binary)
    (output/'metadata.properties').write_text(f'NBTPM-TRANSPORT-ASSET-1\nsha256={hashlib.sha256(binary).hexdigest()}\nsize={len(binary)}\n',newline='\n')
    (output/'kit.sha256').write_text(digest+'\n',newline='\n')
    print('Bundled store 0.1.3-dev:',digest,'installer bytes:',len(binary))

if __name__=='__main__':build(ROOT.parent/'nbt-plugin-manager')
