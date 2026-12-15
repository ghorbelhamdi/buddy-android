"""Small synthetic APK and ELF fixtures for the opt-in Android packer."""
import hashlib
from pathlib import Path
import struct
import tempfile
import zipfile

from pack_buddy_engine import pack


def binary(machine=183):
    header = bytearray(64)
    header[:6] = b'\x7fELF' + bytes([1 if machine == 164 else 2, 1])
    struct.pack_into('<HH', header, 16, 3, machine)
    if machine == 164:
        struct.pack_into('<I', header, 36, 0x75)
    return bytes(header)


def fixture(root, names, checksum):
    entries = []
    for name, data in names.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        entries.append(f'{hashlib.sha256(data).hexdigest()}  {name}\n')
    (root / checksum).write_text(''.join(entries))


with tempfile.TemporaryDirectory() as temp:
    root = Path(temp)
    host = root / 'host'
    dsp = root / 'dsp'
    source = root / 'source'
    symbol = b'buddy_q8_skel_handle_invoke'
    h = binary() + b'/v1/chat/completions\0libc++_shared.so\0npu-probe\0' + symbol
    d = binary(164) + symbol
    fixture(host, {'buddy-engine': h, 'lib/libc++_shared.so': binary()}, 'SHA256SUMS')
    module = 'build/libbuddy_q8_skel.so'
    manifest = 'build/SHA256SUMS'
    fixture(dsp, {module: d}, manifest)
    for folder, files in [(source, ['json-MIT.txt', 'httplib-MIT.txt', 'ggml-MIT.txt', 'hexagon-qwen4-MIT.txt']),
                          (host, ['LICENSE-libcxx-LLVM.TXT', 'libc++-termux-copyright'])]:
        (folder / 'licenses').mkdir(parents=True)
        for name in files:
            (folder / 'licenses' / name).write_text('license')
    (source / 'LICENSE').write_text('license')
    apk = root / 'app.apk'
    with zipfile.ZipFile(apk, 'w') as archive:
        archive.writestr('AndroidManifest.xml', b'test')

    def refuse(message):
        before = apk.read_bytes()
        try:
            pack(apk, host, source, dsp)
        except ValueError as ex:
            assert message in str(ex), ex
        else:
            raise AssertionError('unsafe package accepted')
        assert apk.read_bytes() == before

    (dsp / module).write_bytes(d[:-1])
    refuse('Checksum')
    fixture(dsp, {module: binary() + symbol}, manifest)
    refuse('Wrong ELF')
    wrong = bytearray(d)
    wrong[36] = 0x79
    fixture(dsp, {module: wrong}, manifest)
    refuse('v75')
    fixture(dsp, {module: d}, manifest)
    pack(apk, host, source, dsp)
    refuse('Duplicate')
    with zipfile.ZipFile(apk) as archive:
        assert archive.read('lib/arm64-v8a/libbuddyengine.so') == h
        assert archive.read('lib/arm64-v8a/libbuddy_q8_skel.so') == d
        assert archive.read('lib/arm64-v8a/libc++_shared.so') == binary()
    print('Package architecture, checksum, duplicate and notice checks passed')
