#!/bin/sh
# Host check for Optics 30 consolidated paths (WP2 qsxfade, WP3 regional tone, QS structural tag):
# 1. Byte-for-byte identity when srtonemap=0, qsstruct=0, qsxfade=0 against Optics 29 defaults.
# 2. glslangValidator ESSL 300 compile + link across synthetic_dump.txt and dzif_dump.txt.
set -eu
cd "$(dirname "$0")"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

cc -DOULG_NOWBAR_MOTION=1 -std=c99 -Wall -Wextra -Werror -Wno-unused-parameter -I.. -o "$OUT/rc" refract_check.c

mkdir -p "$OUT/grid" "$OUT/base" "$OUT/off" "$OUT/o30" "$OUT/o30dz"
BASE="shaderefract=1,srfilter=0,srrim=0.5,srstruct=0.6"
"$OUT/rc" testdata/synthetic_dump.txt "$OUT/base" 0 "$BASE" >/dev/null
"$OUT/rc" testdata/synthetic_dump.txt "$OUT/off" 0 "$BASE,srtonemap=0,qsstruct=0,qsxfade=0" >/dev/null
diff -r "$OUT/base" "$OUT/off"
echo "optics30: inactive byte-identity PASS"

"$OUT/rc" testdata/synthetic_dump.txt "$OUT/grid" 0 "$BASE,srtonemap=6,qsstruct=1,grid6=1" >/dev/null
grid="$OUT/grid/mod_002.frag"
test "$(grep -c 'abs(voulg_tag.y - 143.875)' "$grid")" = 2
grep -Fq 'voulg_tag.w >= 500.0) return vec2(0.0);' "$grid"
grep -Fq 'voulg_tag.w >= 500.0) return c * 0.6000;' "$grid"
grep -Fq 'mediump vec4 g = oulg_glow(' "$grid"
glslangValidator -S frag "$grid"

ALL="$BASE,srtonemap=1,qsstruct=1,qsxfade=0.6"
"$OUT/rc" testdata/synthetic_dump.txt "$OUT/o30" 0 "$ALL" >/dev/null
grep -q "oulg_regional_expo" "$OUT/o30/mod_002.frag"
grep -q "46.25" "$OUT/o30/mod_002.frag"
grep -q "0.6000" "$OUT/o30/mod_002.frag"
# PR239 WP2: the crossfade state of profile 3 is exactly c * k (no glow, bevel body or shift).
grep -q "  return c \* 0.6000;" "$OUT/o30/mod_002.frag"
awk '/^mediump vec4 oulg_edge\(/{e=1} e&&/^}/{e=0} e&&/= oulg_glow\(/{bad=1} END{exit bad}' "$OUT/o30/mod_002.frag"
echo "optics30: crossfade emulation equation PASS"
grep -Fq "if (oulg_gok && oulg_rdir > 0.5 && oulg_rk < 1.5)" "$OUT"/o30/mod_*.vert
! grep -q "oulg_rl2" "$OUT"/o30/mod_*.vert
grep -q "if (g == 1.0 || c.a < 1e-3) return c;" "$OUT/o30/mod_002.frag"
! grep -q "exp2(-0.5 + 1.0" "$OUT"/o30/mod_*.vert
! grep -q "exp2(-2.0 + 3.5" "$OUT"/o30/mod_*.vert
! grep -q "oulg_regional_toe\|oulg_regional_tone" "$OUT/o30/mod_002.frag"
grep -q "c = oulg_regional_expo(c, oulg_rgain);" "$OUT/o30/mod_002.frag"
! grep -q "oulg_regional_expo(c, oulg_rgain, oulg_bw)" "$OUT/o30/mod_002.frag"
if grep -q "oulg_rw" "$OUT/o30/mod_002.frag"; then
  awk '/mediump float rk = /{rk=NR} /c = oulg_regional_expo\(c, oulg_rgain\)/{tone=NR} END{exit !(tone>0 && rk>tone)}' "$OUT/o30/mod_002.frag"
fi
grep -q 'voulg_rgain = -1.0 - oulg_rk' "$OUT"/o30/mod_*.vert
echo "optics30: tm:6 field and rim order PASS"
for f in "$OUT"/o30/mod_*.vert "$OUT"/o30/mod_*.frag "$OUT"/o30/min_*.vert; do
  [ -e "$f" ] || continue
  glslangValidator -S "${f##*.}" "$f"
done
for f in "$OUT"/o30/mod_*.frag; do
  [ -e "$f" ] || continue
  if grep -q voulg_tag "$f"; then
    for v in "$OUT"/o30/mod_*.vert "$OUT"/o30/min_*.vert; do
      [ -e "$v" ] || continue
      glslangValidator -l "$v" "$f"
    done
  fi
done
echo "optics30: synthetic_dump compile+link PASS"

"$OUT/rc" testdata/dzif_dump.txt "$OUT/o30dz" 0 "$ALL" >/dev/null
for f in "$OUT"/o30dz/mod_*.vert "$OUT"/o30dz/mod_*.frag "$OUT"/o30dz/min_*.vert; do
  [ -e "$f" ] || continue
  glslangValidator -S "${f##*.}" "$f"
done
for f in "$OUT"/o30dz/mod_*.frag; do
  [ -e "$f" ] || continue
  if grep -q voulg_tag "$f"; then
    for v in "$OUT"/o30dz/mod_*.vert "$OUT"/o30dz/min_*.vert; do
      [ -e "$v" ] || continue
      glslangValidator -l "$v" "$f"
    done
  fi
done
echo "optics30: dzif_dump compile+link PASS"
