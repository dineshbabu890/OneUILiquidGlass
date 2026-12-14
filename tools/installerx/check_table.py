#!/usr/bin/env python3
"""Validate one OULG InstallerX symbol table before it is committed.

Usage: check_table.py TABLE

Fails on any line outside the format, on a symbol reported missing-in-dex, and when a symbol
the runtime cannot work without does not resolve. Prints the build label on success.
"""
import re
import sys

LINE = re.compile(
    r'#.*'
    r'|format 1'
    r'|build [A-Za-z0-9._+=: -]{1,200}'
    r'|dex classes\d*\.dex [0-9a-f]{8} \d{1,10} [0-9a-f]{64}'
    r'|(class|field|method) (kept|inlined|merged|absent|ambiguous) [A-Za-z0-9_.$#-]+ [A-Za-z0-9_.$,-]+')

# Mirrors IxNamesTest.theShippedTablesParseAndCoverEveryRequiredSymbol.
REQUIRED = [
    ('class', 'androidx.compose.foundation.BackgroundNode'),
    ('class', 'androidx.compose.foundation.ClickableNode'),
    ('method', 'androidx.compose.foundation.BackgroundNode.draw'),
    ('field', 'androidx.compose.foundation.AbstractClickableNode#enabled'),
    ('field', 'androidx.compose.ui.node.LayoutNodeDrawScope#drawNode'),
    ('method', 'androidx.compose.ui.node.NodeCoordinator.getSize-YbymL2g'),
]
ANY_OF = [[
    ('method', 'com.rosan.installer.ui.page.main.installer.components.PositionDialogKt.PositionDialog-LYo5umU'),
    ('method', 'com.rosan.installer.ui.family.md3.installer.components.PositionDialogKt.PositionDialog-LYo5umU'),
]]


def main(path):
    kept, label, fmt, dex = set(), None, False, 0
    with open(path, encoding='utf-8') as fh:
        for n, raw in enumerate(fh, 1):
            line = raw.rstrip('\n')
            if not line:
                continue
            if not LINE.fullmatch(line):
                sys.exit(f'{path}:{n}: invalid line')
            f = line.split(' ')
            if f[0] == 'format':
                fmt = True
            elif f[0] == 'build':
                label = line[6:]
            elif f[0] == 'dex':
                dex += 1
            elif f[0] in ('class', 'field', 'method') and f[1] == 'kept':
                kept.add((f[0], f[2]))
    if not fmt or not label or dex == 0:
        sys.exit(f'{path}: format, build or dex lines missing')
    missing = [s for s in REQUIRED if s not in kept]
    missing += [' | '.join(x[1] for x in group) for group in ANY_OF if not any(x in kept for x in group)]
    if missing:
        sys.exit(f'{path}: required symbols do not resolve: {missing}')
    print(label)


if __name__ == '__main__':
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
