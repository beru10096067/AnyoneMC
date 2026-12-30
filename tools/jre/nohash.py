"""module-info.class から ModuleHashes だけを取り除く。
ほかのモジュールの指紋が入っていて、モジュールを減らして組み直すと一致しなくなるため。
使い方: python3 nohash.py module-info.class …"""
import struct
import sys

SIZE = {3: 4, 4: 4, 5: 8, 6: 8, 7: 2, 8: 2, 9: 4, 10: 4, 11: 4, 12: 4, 15: 3, 16: 2, 17: 4, 18: 4, 19: 2, 20: 2}

for path in sys.argv[1:]:
    data = open(path, 'rb').read()
    count, = struct.unpack_from('>H', data, 8)
    pos, i, utf8 = 10, 1, {}
    while i < count:
        tag = data[pos]
        if tag == 1:
            n, = struct.unpack_from('>H', data, pos + 1)
            utf8[i] = data[pos + 3:pos + 3 + n]
            pos += 3 + n
        else:
            pos += 1 + SIZE[tag]
            i += tag in (5, 6)
        i += 1
    pos += 6
    if data[pos:pos + 6] != b'\0' * 6:
        sys.exit(f'{path}: module-info ではない')
    pos += 6
    total, = struct.unpack_from('>H', data, pos)
    head, pos, kept = data[:pos], pos + 2, []
    for _ in range(total):
        name, size = struct.unpack_from('>HI', data, pos)
        if utf8[name] != b'ModuleHashes':
            kept.append(data[pos:pos + 6 + size])
        pos += 6 + size
    if pos != len(data):
        sys.exit(f'{path}: 読み終わりの位置が合わない')
    open(path, 'wb').write(head + struct.pack('>H', len(kept)) + b''.join(kept))
