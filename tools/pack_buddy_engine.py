"""Append an explicitly staged local Buddy Engine to an unsigned developer APK."""
import argparse
import hashlib
from pathlib import Path
import struct
import zipfile


def checked(root, basename, checksum):
    expected = {}
    for line in (root / checksum).read_text().splitlines():
        digest, name = line.split(maxsplit=1)
        expected[name.lstrip('*')] = digest
    data = (root / basename).read_bytes()
    if hashlib.sha256(data).hexdigest() != expected.get(basename):
        raise ValueError(f'Checksum missing or mismatched for {basename}')
    return data


def elf(data, machine, elf_class):
    if (len(data) < 52 or data[:6] != b'\x7fELF' + bytes([elf_class, 1]) or
            struct.unpack_from('<HH', data, 16) != (3, machine)):
        raise ValueError('Wrong ELF class, byte order, type or machine')
    if machine == 164 and struct.unpack_from('<I', data, 36)[0] != 0x75:
        raise ValueError('Expected Hexagon v75')
    return data


def payload(engine, source, dsp=None):
    host = elf(checked(engine, 'buddy-engine', 'SHA256SUMS'), 183, 2)
    runtime = elf(checked(engine, 'lib/libc++_shared.so', 'SHA256SUMS'), 183, 2)
    if b'/v1/chat/completions' not in host or b'libc++_shared.so' not in host:
        raise ValueError('Expected an Android SERVER=1 build with the shared C++ runtime')
    native = 'lib/arm64-v8a/'
    notices = 'assets/buddy-engine/licenses/'
    entries = {native + 'libbuddyengine.so': host, native + 'libc++_shared.so': runtime,
               notices + 'engine.txt': (source / 'LICENSE').read_bytes()}
    for name in ['json-MIT.txt', 'httplib-MIT.txt', 'ggml-MIT.txt', 'hexagon-qwen4-MIT.txt']:
        entries[notices + name] = (source / 'licenses' / name).read_bytes()
    for name in ['LICENSE-libcxx-LLVM.TXT', 'libc++-termux-copyright']:
        entries[notices + name] = (engine / 'licenses' / name).read_bytes()
    if dsp:
        module = elf(checked(dsp, 'build/libbuddy_q8_skel.so', 'build/SHA256SUMS'), 164, 1)
        symbol = b'buddy_q8_skel_handle_invoke'
        if symbol not in host or symbol not in module or b'npu-probe' not in host:
            raise ValueError('Expected the matching Buddy Q8 host and DSP module')
        entries[native + 'libbuddy_q8_skel.so'] = module
    return entries


def pack(apk, engine, source, dsp=None):
    entries = payload(engine, source, dsp)
    with zipfile.ZipFile(apk, 'a', compression=zipfile.ZIP_DEFLATED) as z:
        if 'AndroidManifest.xml' not in z.namelist():
            raise ValueError('Missing Android manifest')
        if set(entries).intersection(z.namelist()):
            raise ValueError('Duplicate Buddy Engine libraries or notices')
        for path, data in entries.items():
            z.writestr(path, data)
    with zipfile.ZipFile(apk) as z:
        for path, data in entries.items():
            if z.read(path) != data:
                raise ValueError(f'Failed to verify {path}')
    print(f'Verified {len(entries)} Buddy Engine entries in {apk.name}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('engine', type=Path)
    parser.add_argument('source', type=Path)
    parser.add_argument('--dsp', type=Path)
    args = parser.parse_args()
    pack(args.apk, args.engine, args.source, args.dsp)
