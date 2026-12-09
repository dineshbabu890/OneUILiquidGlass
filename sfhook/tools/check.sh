#!/bin/sh
# Host check of refract.h against a shader dump (default: the synthetic Skia-style programs in
# testdata/): every rewrite must compile with glslangValidator, every fragment rewrite must link with
# the vertex rewrite (FillRRect) or alone (clip), and the expected number of programs must match.
# Usage: sfhook/tools/check.sh [dump] [expected "vertex fragment" counts]
set -e
cd "$(dirname "$0")"
python3 property_check.py
sh material_controls_check.sh
sh inactive_identity_check.sh
python3 shade_field_check.py
DUMP="${1:-testdata/synthetic_dump.txt}"
EXPECT="${2:-1 5}"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
cc -std=c99 -Wall -Wextra -Werror -Wno-unused-parameter -I.. -o "$OUT/rc" refract_check.c
cc -std=c99 -Wall -Wextra -Werror -O2 -o "$OUT/fc" field_check.c -lm
"$OUT/fc"
cc -std=c99 -Wall -Wextra -Werror -O2 -o "$OUT/hc" health_check.c
"$OUT/hc"
# Image reads the rewrite leaves untouched (RenderEngine's small-radius crossfade): detection, the
# positive control and the device dump's rewritten programs.
cc -std=c99 -Wall -Wextra -Werror -Wno-unused-function -Wno-unused-parameter -I.. -o "$OUT/ic" image_check.c
"$OUT/ic" testdata/dzif_dump.txt
LINE="$("$OUT/rc" "$DUMP" "$OUT")"
echo "$LINE"
set -- $EXPECT
[ "$LINE" = "${LINE%vertex=$1 fragment=$2}vertex=$1 fragment=$2" ] || { echo "FAIL: expected vertex=$1 fragment=$2"; exit 1; }
# Check the production-only Now Bar tag branch on both shader families.
cc -DOULG_NOWBAR_MOTION=1 -std=c99 -Wall -Wextra -Werror -Wno-unused-parameter -I.. -o "$OUT/nowbar" refract_check.c
mkdir -p "$OUT/nb" "$OUT/nb-dzif"
"$OUT/nowbar" "$DUMP" "$OUT/nb" >/dev/null
for source in "$OUT"/nb/mod_*.vert "$OUT"/nb/mod_*.frag; do
  glslangValidator -S "${source##*.}" "$source"
done
for source in "$OUT"/nb/mod_*.frag; do
  if grep -q voulg_tag "$source"; then
    for vertex in "$OUT"/nb/mod_*.vert; do
      glslangValidator -l "$vertex" "$source"
    done
  fi
done
"$OUT/nowbar" testdata/dzif_dump.txt "$OUT/nb-dzif" 0 >/dev/null
python3 nowbar_render_check.py "$OUT/nb" "$OUT/nb-dzif"
fail=0
for f in "$OUT"/orig_* "$OUT"/mod_* "$OUT"/min_*; do
  [ -e "$f" ] || continue
  glslangValidator -S "${f##*.}" "$f" >"$OUT/log" 2>&1 || { echo "FAIL compile $(basename "$f")"; cat "$OUT/log"; fail=1; }
done
for f in "$OUT"/mod_*.frag; do
  [ -e "$f" ] || continue
  if grep -q voulg_tag "$f"; then
    for v in "$OUT"/mod_*.vert "$OUT"/min_*.vert; do
      glslangValidator -l "$v" "$f" >"$OUT/log" 2>&1 || { echo "FAIL link $(basename "$v") + $(basename "$f")"; cat "$OUT/log"; fail=1; }
    done
  fi
done
[ $fail -eq 0 ] && echo "glsl: all rewrites compile and link"
# The KG source-luminance probe is an opt-in shader path absent from production. Compile and link
# its real generated GLSL too, so the diagnostic APK cannot ship a probe that fails at runtime.
mkdir -p "$OUT/probe"
"$OUT/rc" "$DUMP" "$OUT/probe" 2 >/dev/null
for f in "$OUT/probe"/mod_*.frag; do
  [ -e "$f" ] || continue
  glslangValidator -S frag "$f" >"$OUT/log" 2>&1 || { echo "FAIL probe compile $(basename "$f")"; cat "$OUT/log"; fail=1; }
  if grep -q voulg_tag "$f"; then
    for v in "$OUT"/mod_*.vert "$OUT"/min_*.vert; do
      glslangValidator -l "$v" "$f" >"$OUT/log" 2>&1 || { echo "FAIL probe link $(basename "$v") + $(basename "$f")"; cat "$OUT/log"; fail=1; }
    done
  fi
done
[ $fail -eq 0 ] && echo "glsl: source-luminance probe compiles and links"
# Edge diffusion (optics 22) on every profile at once: oulg_glowd compiles and links too.
mkdir -p "$OUT/diffuse"
"$OUT/rc" "$DUMP" "$OUT/diffuse" 0 "hudiffuse=0.5,hudiffreach=24,kgdiffuse=0.5,shadediffuse=0.25,shadediffreach=8" >/dev/null
for f in "$OUT/diffuse"/mod_*.frag; do
  [ -e "$f" ] || continue
  glslangValidator -S frag "$f" >"$OUT/log" 2>&1 || { echo "FAIL diffusion compile $(basename "$f")"; cat "$OUT/log"; fail=1; }
  if grep -q voulg_tag "$f"; then
    for v in "$OUT"/mod_*.vert "$OUT"/min_*.vert; do
      glslangValidator -l "$v" "$f" >"$OUT/log" 2>&1 || { echo "FAIL diffusion link $(basename "$v") + $(basename "$f")"; cat "$OUT/log"; fail=1; }
    done
  fi
done
grep -q oulg_glowd "$OUT/diffuse/mod_002.frag" || { echo "FAIL diffusion: oulg_glowd not emitted"; fail=1; }
[ $fail -eq 0 ] && echo "glsl: edge diffusion compiles and links"
# Composition probe (debug 5): production text outside its block, on this dump and the DZIF dump;
# every probe rewrite compiles, and links with the vertex rewrites where it reads voulg_tag.
cc -std=c99 -Wall -Wextra -Werror -Wno-unused-function -Wno-unused-parameter -I.. -o "$OUT/pc" probe_check.c
mkdir -p "$OUT/cprobe"
"$OUT/pc" testdata/dzif_dump.txt "$OUT/cprobe" || fail=1
"$OUT/pc" "$DUMP" >/dev/null || fail=1
for f in "$OUT/cprobe"/probe_*.frag; do
  [ -e "$f" ] || continue
  glslangValidator -S frag "$f" >"$OUT/log" 2>&1 || { echo "FAIL composition probe compile $(basename "$f")"; cat "$OUT/log"; fail=1; }
done
mkdir -p "$OUT/dz"
"$OUT/rc" testdata/dzif_dump.txt "$OUT/dz" 0 >/dev/null
for f in "$OUT/cprobe"/probe_*.frag; do
  [ -e "$f" ] || continue
  if grep -q voulg_tag "$f"; then
    for v in "$OUT"/dz/mod_*.vert; do
      glslangValidator -l "$v" "$f" >"$OUT/log" 2>&1 || { echo "FAIL composition probe link $(basename "$v") + $(basename "$f")"; cat "$OUT/log"; fail=1; }
    done
  fi
done
[ $fail -eq 0 ] && echo "glsl: composition probe compiles and links"
# Clear Glass: the field twin and bounds (U1-U8), parameter ranges, library sizes and text invariance;
# then the generated GLSL: byte identity with optics 11 while off, and every mode/debug pair.
cc -std=c99 -Wall -Wextra -Werror -Wno-unused-function -O2 -I.. -o "$OUT/cc" clear_check.c -lm
"$OUT/cc" || fail=1
python3 clear_shader_check.py "$OUT/rc" "$DUMP" "$OUT/clear" || fail=1
python3 hl_neutral_check.py "$OUT/rc" "$DUMP" || fail=1
# Opaque taps must give alpha 1 through every body kernel (sum and normaliser at one precision).
python3 alpha_precision_check.py "$OUT/rc" "$DUMP" || fail=1
exit $fail
