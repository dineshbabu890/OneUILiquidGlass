#!/bin/sh
# Host check for Optics 30 consolidated paths (WP2 qsxfade, WP3 regional tone, QS structural tag):
# 1. Byte-for-byte identity when srtonemap=0, qsstruct=0, qsxfade=0 against Optics 29 defaults.
# 2. glslangValidator ESSL 300 compile + link across synthetic_dump.txt and dzif_dump.txt.
set -eu
cd "$(dirname "$0")"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

cc -DOULG_NOWBAR_MOTION=1 -std=c99 -Wall -Wextra -Werror -Wno-unused-parameter -I.. -o "$OUT/rc" refract_check.c

mkdir -p "$OUT/base" "$OUT/off" "$OUT/o30" "$OUT/o30dz"
BASE="shaderefract=1,srfilter=0,srrim=0.5,srstruct=0.6"
"$OUT/rc" testdata/synthetic_dump.txt "$OUT/base" 0 "$BASE" >/dev/null
"$OUT/rc" testdata/synthetic_dump.txt "$OUT/off" 0 "$BASE,srtonemap=0,qsstruct=0,qsxfade=0" >/dev/null
diff -r "$OUT/base" "$OUT/off"
echo "optics30: inactive byte-identity PASS"

ALL="$BASE,srtonemap=1,qsstruct=1,qsxfade=0.6"
"$OUT/rc" testdata/synthetic_dump.txt "$OUT/o30" 0 "$ALL" >/dev/null
grep -q "oulg_regional_expo" "$OUT/o30/mod_002.frag"
grep -q "46.25" "$OUT/o30/mod_002.frag"
grep -q "0.6000" "$OUT/o30/mod_002.frag"
# PR239 WP2: the crossfade state of profile 3 is exactly c * k (no glow, bevel body or shift).
grep -q "  return c \* 0.6000;" "$OUT/o30/mod_002.frag"
awk '/^mediump vec4 oulg_edge\(/{e=1} e&&/^}/{e=0} e&&/= oulg_glow\(/{bad=1} END{exit bad}' "$OUT/o30/mod_002.frag"
echo "optics30: crossfade emulation equation PASS"
# PR240 R4 (tm:4, R5 tm:5): whole-card exposure 2^(0.1 (k+1) + 0.022 k^2) decoded in the vertex stage; no
# tm:2 gain, no tm:3 toe, no depth weight (oulg_bw) on the tone; the rim is taken after the exposure.
grep -q "oulg_rl2 = 0.1 \* (oulg_rk + 1.0) + 0.022 \* oulg_rk \* oulg_rk;" "$OUT"/o30/mod_*.vert
# PR240 R5 (tm:5): the direction is floor(TR) - floor(TL): 0 lift, -1 reduction, +1 field slots 0/1 only.
grep -q "voulg_rgain = oulg_gok && oulg_rdir < 0.5 ? exp2(oulg_rdir < -0.5 ? -oulg_rl2 : oulg_rl2) : 1.0;" "$OUT"/o30/mod_*.vert
grep -q "if (g == 1.0 || c.a < 1e-3) return c;" "$OUT/o30/mod_002.frag"
grep -q "if (g < 1.0) return vec4(oulg_lin_to_srgb(src \* g) \* c.a, c.a);" "$OUT/o30/mod_002.frag"
! grep -q "exp2(-0.5 + 1.0" "$OUT"/o30/mod_*.vert
! grep -q "exp2(-2.0 + 3.5" "$OUT"/o30/mod_*.vert
! grep -q "oulg_regional_toe\|oulg_regional_tone" "$OUT/o30/mod_002.frag"
grep -q "c = oulg_regional_expo(c, oulg_rgain);" "$OUT/o30/mod_002.frag"
! grep -q "oulg_regional_expo(c, oulg_rgain, oulg_bw)" "$OUT/o30/mod_002.frag"
if grep -q "oulg_rw" "$OUT/o30/mod_002.frag"; then
  awk '/mediump float rk = /{rk=NR} /c = oulg_regional_expo\(c, oulg_rgain\)/{tone=NR} END{exit !(tone>0 && rk>tone)}' "$OUT/o30/mod_002.frag"
fi
grep -q 'voulg_rgain = -1.0 - oulg_rk' "$OUT"/o30/mod_*.vert
echo "optics30: tm:6 bidirectional exposure transport + whole-card tone + rim order PASS"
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
