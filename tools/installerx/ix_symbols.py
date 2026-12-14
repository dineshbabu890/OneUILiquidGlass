#!/usr/bin/env python3
"""Resolve the InstallerX symbols OULG needs against an R8 mapping.

Usage: ix_symbols.py MAPPING SYMBOLS [--apk APK] [--label TEXT] [--ids DEX_IDS] > table

With --apk every classes*.dex is listed as "dex NAME CRC32 SIZE SHA256". The runtime matches the
installed build by CRC32 and size from the zip central directory (no hashing on the device).

With --ids (the output of dex_ids.py for the target APK) every kept symbol is also checked
against the dex itself; one the dex does not declare becomes "missing-in-dex".

Each symbol gets one status:
  kept     the original survives under an obfuscated name (class, field or residual method)
  inlined  R8 removed the body; it only appears as an inline frame of other methods
  absent   the mapping never mentions it (removed, or this build does not contain it)
  merged   a class R8 folded into another (it only appears inside other classes' frames)
A method counts as kept only when it is the outermost frame of a residual range, so a
name that survives purely as inlined frames is never offered as a hook target.
"""
import hashlib
import re
import sys
import zipfile

CLASS = re.compile(r'^(\S+) -> (\S+):$')
MEMBER = re.compile(r'^\s+(?:(\d+):(\d+):)?(\S+) ([^\s(]+)(\([^)]*\))?(?::\d+(?::\d+)?)? -> (\S+)$')


def parse(path):
    classes, fields, residual, frames = {}, {}, {}, set()
    obf = orig = None
    group, key = [], None

    def flush():
        if not group:
            return
        name, args = group[-1]  # R8 lists inline frames innermost first: the last line is the residual method
        full = name if '.' in name else orig + '.' + name
        if not obf.startswith('$$'):  # $$compose is R8's Compose stack-trace table, not a dex class
            residual.setdefault(full, set()).add(f'{obf}.{group_obf}')
        for n, _ in group[:-1]:
            frames.add(n if '.' in n else orig + '.' + n)

    group_obf = None
    with open(path, encoding='utf-8') as fh:
        for line in fh:
            if line.startswith('#') or not line.strip() or line.lstrip().startswith('#'):
                continue
            if not line.startswith(' '):
                flush(); group, key = [], None
                m = CLASS.match(line.strip())
                orig, obf = m.groups() if m else (None, None)
                if m and not obf.startswith('$$'):
                    classes[orig] = obf
                continue
            if orig is None:
                continue
            m = MEMBER.match(line.rstrip('\n'))
            if not m:
                continue
            a, b, _ret, name, args, target = m.groups()
            if args is None:  # field
                flush(); group, key = [], None
                if not obf.startswith('$$'):
                    fields[orig + '#' + name] = f'{obf}.{target}'
                continue
            k = (a, b, target) if a is not None else None
            if k is None or k != key:
                flush(); group = []
            key = k
            group_obf = target
            group.append((name, args))
            if k is None:
                flush(); group, key = [], None
        flush()
    return classes, fields, residual, frames


def resolve(kind, sym, classes, fields, residual, frames):
    if kind == 'class':
        if sym in classes:
            return 'kept', classes[sym]
        prefix = sym + '.'
        return ('merged', '-') if any(f.startswith(prefix) for f in frames | set(residual)) else ('absent', '-')
    if kind == 'field':
        return ('kept', fields[sym]) if sym in fields else ('absent', '-')
    hits = residual.get(sym)
    if hits:
        return ('kept', ','.join(sorted(hits))) if len(hits) == 1 else ('ambiguous', ','.join(sorted(hits)))
    return ('inlined', '-') if sym in frames else ('absent', '-')


def desc(name):
    return 'L' + name.replace('.', '/') + ';'


def verify(kind, target, ids):
    """True when the dex declares the obfuscated symbol the mapping promises."""
    if kind == 'class':
        return 'C ' + desc(target) in ids
    cls, member = target.rsplit('.', 1)
    tag = 'F ' if kind == 'field' else 'M '
    prefix = tag + desc(cls) + '->' + member + (':' if kind == 'field' else '(')
    return any(i.startswith(prefix) for i in ids)


def main(argv):
    if len(argv) < 3:
        sys.stderr.write(__doc__)
        return 2
    mapping, symbols = argv[1], argv[2]
    dex, label, ids, i = [], '', None, 3
    while i < len(argv):
        if argv[i] == '--apk':
            with zipfile.ZipFile(argv[i + 1]) as z:
                for info in sorted(z.infolist(), key=lambda x: x.filename):
                    if re.fullmatch(r'classes\d*\.dex', info.filename):
                        sha = hashlib.sha256(z.read(info)).hexdigest()
                        dex.append(f'{info.filename} {info.CRC:08x} {info.file_size} {sha}')
            i += 2
        elif argv[i] == '--ids':
            with open(argv[i + 1], encoding='utf-8') as fh:
                ids = set(line.rstrip('\n') for line in fh)
            i += 2
        elif argv[i] == '--label':
            label = argv[i + 1]; i += 2
        else:
            sys.stderr.write('unknown argument ' + argv[i] + '\n'); return 2
    tables = parse(mapping)
    out = ['# OULG InstallerX symbol table', 'format 1']
    if label:
        out.append('build ' + label)
    out += ['dex ' + d for d in dex]
    with open(symbols, encoding='utf-8') as fh:
        for line in fh:
            line = line.strip()  # '#' also separates class and field, so only whole-line comments exist
            if not line or line.startswith('#'):
                continue
            kind, sym = line.split(None, 1)
            status, target = resolve(kind, sym.strip(), *tables)
            if ids is not None and status == 'kept' and not all(verify(kind, t, ids) for t in target.split(',')):
                status = 'missing-in-dex'
            out.append(f'{kind} {status} {sym.strip()} {target}')
    sys.stdout.write('\n'.join(out) + '\n')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
