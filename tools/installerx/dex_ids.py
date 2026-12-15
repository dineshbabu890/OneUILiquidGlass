#!/usr/bin/env python3
"""Print every identifier a dex file declares or references, one per line, sorted.

Usage: dex_ids.py classes.dex [classes2.dex ...]

Covers type, field and method ids (with prototypes) plus the classes each file defines.
Two builds whose outputs are equal declare the same obfuscated names with the same
signatures, which is exactly what a name mapping depends on, even when code bytes or
constants differ. Code and constants are not compared here: the byte comparison does that.
"""
import struct
import sys


def uleb(buf, off):
    result = shift = 0
    while True:
        b = buf[off]; off += 1
        result |= (b & 0x7f) << shift
        if b < 0x80:
            return result, off
        shift += 7


def read(path):
    with open(path, 'rb') as fh:
        d = fh.read()
    if d[:4] != b'dex\n':
        raise SystemExit(path + ': not a dex file')
    (string_size, string_off, type_size, type_off, proto_size, proto_off, field_size, field_off,
     method_size, method_off, class_size, class_off) = struct.unpack_from('<12I', d, 0x38)

    def string(i):
        off = struct.unpack_from('<I', d, string_off + 4 * i)[0]
        _, off = uleb(d, off)
        end = d.index(b'\0', off)
        return d[off:end].decode('utf-8', 'surrogateescape')

    def typ(i):
        return string(struct.unpack_from('<I', d, type_off + 4 * i)[0])

    def proto(i):
        _shorty, ret, params = struct.unpack_from('<III', d, proto_off + 12 * i)
        args = []
        if params:
            n = struct.unpack_from('<I', d, params)[0]
            args = [typ(struct.unpack_from('<H', d, params + 4 + 2 * k)[0]) for k in range(n)]
        return '(' + ''.join(args) + ')' + typ(ret)

    out = set()
    for i in range(type_size):
        out.add('T ' + typ(i))
    for i in range(field_size):
        c, t, n = struct.unpack_from('<HHI', d, field_off + 8 * i)
        out.add(f'F {typ(c)}->{string(n)}:{typ(t)}')
    for i in range(method_size):
        c, p, n = struct.unpack_from('<HHI', d, method_off + 8 * i)
        out.add(f'M {typ(c)}->{string(n)}{proto(p)}')
    for i in range(class_size):
        out.add('C ' + typ(struct.unpack_from('<I', d, class_off + 32 * i)[0]))
    return out


def main(paths):
    if not paths:
        sys.stderr.write(__doc__); return 2
    ids = set()
    for p in paths:
        ids |= read(p)
    sys.stdout.write('\n'.join(sorted(ids)) + '\n')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
