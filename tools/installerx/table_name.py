#!/usr/bin/env python3
"""Table file name for one official APK: table_name.py TAG APK_BASENAME -> official-TAG-FLAVOR.txt

The upstream asset "InstallerX-Revived-online-26.09.apk" with tag 26.09 gives
"official-26.09-online.txt". Any other naming keeps the whole base, sanitised.
"""
import re
import sys


def name(tag, base):
    base = re.sub(r'\.apk$', '', base)
    flavor = base
    m = re.fullmatch(r'InstallerX-Revived-([A-Za-z0-9]+)-' + re.escape(tag), base)
    if m:
        flavor = m.group(1)
    flavor = re.sub(r'[^A-Za-z0-9._-]', '_', flavor)
    if not re.fullmatch(r'v?[0-9]+(\.[0-9]+){1,3}', tag):
        sys.exit('unexpected tag')
    return f'official-{tag}-{flavor}.txt'


if __name__ == '__main__':
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    print(name(sys.argv[1], sys.argv[2]))
