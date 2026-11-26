#!/usr/bin/env python3
"""Embed the bounded store autostart/removal helper and its exact digest."""
from pathlib import Path
import hashlib
import struct

ROOT = Path(__file__).resolve().parents[1]
binary = (ROOT.parent / 'nbt-plugin-manager/build/lab/nbtpm-store-lifecycle').read_bytes()
assert 52 <= len(binary) <= 1024 * 1024
assert binary[:7] == b'\x7fELF\x01\x01\x01' and struct.unpack_from('<HH', binary, 16) == (2, 40)
for marker in (b'NBTPM-STORE-LIFECYCLE-1', b'enable-store-autostart', b'disable-store-autostart', b'remove-store'):
    assert marker in binary, marker
output = ROOT / 'app/src/main/assets/store-lifecycle'
output.mkdir(parents=True, exist_ok=True)
(output / 'lifecycle.bin').write_bytes(binary)
(output / 'metadata.properties').write_text(
    'NBTPM-TRANSPORT-ASSET-1\nsha256=' + hashlib.sha256(binary).hexdigest() + '\nsize=' + str(len(binary)) + '\n',
    encoding='ascii', newline='\n')
print('Store lifecycle helper:', len(binary), hashlib.sha256(binary).hexdigest())
