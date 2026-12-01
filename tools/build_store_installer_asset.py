#!/usr/bin/env python3
"""Embed the paired store kit and its fixed native installer. No vehicle access."""
from pathlib import Path
import hashlib, re, struct, zipfile

ROOT=Path(__file__).resolve().parents[1]

def build(manager):
    native=(manager/'src/store_baseline.hpp').read_text(encoding='utf-8')
    java=(ROOT/'app/src/main/java/dev/nbt/workbench/StoreBaseline.java').read_text(encoding='utf-8')
    old=re.findall(r'"([0-9a-f]{64})"',native.split('previousStoreHashes[]=')[1].split(';')[0])
    phone=re.findall(r'm.put\("[^\"]+","([0-9a-f]{64})"\)',java)
    if len(old)!=9 or old!=phone:raise ValueError('Phone/native predecessor pins differ')
    recent=re.findall(r'"([0-9a-f]{64})"',native.split('recentStoreHashes[]=')[1].split(';')[0])
    phone_recent=re.findall(r'r.put\("[^\"]+","([0-9a-f]{64})"\)',java)
    if len(recent)!=9 or recent!=phone_recent:raise ValueError('Phone/native recent predecessor pins differ')
    release018=re.findall(r'"([0-9a-f]{64})"',native.split('release018StoreHashes[]=')[1].split(';')[0])
    phone_release018=re.findall(r'p.put\("[^"]+","([0-9a-f]{64})"\)',java)
    if len(release018)!=9 or release018!=phone_release018:raise ValueError('Phone/native 0.1.8 predecessor pins differ')
    release019=re.findall(r'"([0-9a-f]{64})"',native.split('release019StoreHashes[]=')[1].split(';')[0])
    phone_release019=re.findall(r'q.put\("[^"]+","([0-9a-f]{64})"\)',java)
    if len(release019)!=9 or release019!=phone_release019:raise ValueError('Phone/native 0.1.9 predecessor pins differ')
    release0110=re.findall(r'"([0-9a-f]{64})"',native.split('release0110StoreHashes[]=')[1].split(';')[0])
    phone_release0110=re.findall(r't.put\("[^"]+","([0-9a-f]{64})"\)',java)
    if len(release0110)!=9 or release0110!=phone_release0110:raise ValueError('Phone/native 0.1.10 predecessor pins differ')
    release0111=re.findall(r'"([0-9a-f]{64})"',native.split('release0111StoreHashes[]=')[1].split(';')[0])
    phone_release0111=re.findall(r'u.put\("[^"]+","([0-9a-f]{64})"\)',java)
    if len(release0111)!=9 or release0111!=phone_release0111:raise ValueError('Phone/native 0.1.11 predecessor pins differ')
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
    for marker in [digest.encode(),b'NBTPM-STORE-INSTALL-1',b'NBTPM-STORE-REVIEW-1',b'review-store\0',b'install-store\0',b'store-install-attempt\0',b'load-intent\0',b'/proc/%u/as']:
        if marker not in binary:raise ValueError('Installer and store kit do not match: '+repr(marker))
    assets=ROOT/'app/src/main/assets';store=assets/'store';output=assets/'store-install';output.mkdir(exist_ok=True)
    (store/'manager.zip').write_bytes(archive)
    (store/'metadata.properties').write_text(f'version=0.1.12-dev\narchive.sha256={hashlib.sha256(archive).hexdigest()}\nmanifest.sha256={digest}\n',newline='\n')
    (output/'installer.bin').write_bytes(binary)
    (output/'metadata.properties').write_text(f'NBTPM-TRANSPORT-ASSET-1\nsha256={hashlib.sha256(binary).hexdigest()}\nsize={len(binary)}\n',newline='\n')
    (output/'kit.sha256').write_text(digest+'\n',newline='\n')
    print('Bundled store 0.1.12-dev:',digest,'installer bytes:',len(binary))

if __name__=='__main__':build(ROOT.parent/'nbt-plugin-manager')
