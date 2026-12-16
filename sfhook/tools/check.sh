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
# Integration regression check for oulg_sf.c hook initialization, recursion guards and stale-PID health reset.
cc -std=c99 -Wall -Wextra -Werror -Wno-unused-function -Ihook_stubs -I.. -o "$OUT/hic" hook_init_check.c -lm
"$OUT/hic"
sh optics30_check.sh
# PR239 WP2: crossfade emulation equivalence and the dynamic SF_XFADE uniform tracking.
cc -std=c99 -Wall -Wextra -Werror -I.. -o "$OUT/xd" xfade_diag_check.c -lm
"$OUT/xd"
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
# PR 235 R5 (struct.h): the shade structure operator. Every rewrite with it (largest variant, both
# builds, both dumps) compiles and links; then the generated programs run in Mesa against the model,
# the panel tag's specificity, srstruct 0, panel/card continuity and the diagnostic.
for build in rc nowbar; do
  for dump in "$DUMP" testdata/dzif_dump.txt; do
    d="$OUT/st-$build-$(basename "$dump" .txt)"
    mkdir -p "$d"
    "$OUT/$build" "$dump" "$d" 0 "shaderefract=1,srstruct=0.85,srstructtaps=12,srstructdiag=1" >/dev/null
    for f in "$d"/mod_*.frag; do
      [ -e "$f" ] || continue
      glslangValidator -S frag "$f" >"$OUT/log" 2>&1 || { echo "FAIL struct compile $build $(basename "$f")"; cat "$OUT/log"; fail=1; }
      if grep -q voulg_tag "$f"; then
        for v in "$d"/mod_*.vert "$d"/min_*.vert; do
          glslangValidator -l "$v" "$f" >"$OUT/log" 2>&1 || { echo "FAIL struct link $build $(basename "$v") + $(basename "$f")"; cat "$OUT/log"; fail=1; }
        done
      fi
    done
  done
done
[ $fail -eq 0 ] && echo "glsl: structure operator compiles and links (12 taps + diagnostic, both builds, both dumps)"
for v in "on:shaderefract=1,srstruct=0.85" "off:shaderefract=1" "zero:shaderefract=1,srstruct=0.85,sramp=0,srbody=0,srlong=1,srrim=0" \
         "diag:shaderefract=1,srstruct=0.85,srstructdiag=1" "dev:shaderefract=1,srstruct=0.6,srstructreach=96,srstructtaps=12" \
         "devdiag:shaderefract=1,srstruct=0.6,srstructreach=96,srstructtaps=12,srstructdiag=1"; do
  mkdir -p "$OUT/sr-${v%%:*}"
  "$OUT/nowbar" "$DUMP" "$OUT/sr-${v%%:*}" 0 "${v#*:}" >/dev/null
done
python3 struct_render_check.py "$OUT/sr-on" "$OUT/sr-off" "$OUT/sr-zero" "$OUT/sr-diag" || fail=1
# R5e: the configuration of the next physical round (strength 0.6, reach 96, 12 taps) through the same checks.
python3 struct_render_check.py "$OUT/sr-dev" "$OUT/sr-off" "$OUT/sr-zero" "$OUT/sr-devdiag" || fail=1
# tm:6 field and identity checks through generated GLES (headless Mesa).
for v in "tm:shaderefract=1,srfilter=0,srtonemap=1,srrim=0" "tmrim:shaderefract=1,srfilter=0,srtonemap=1" \
         "tmoff:shaderefract=1,srfilter=0,srtonemap=0,srrim=0" "tmoffrim:shaderefract=1,srfilter=0,srtonemap=0"; do
  mkdir -p "$OUT/tn-${v%%:*}"
  "$OUT/nowbar" "$DUMP" "$OUT/tn-${v%%:*}" 0 "${v#*:}" >/dev/null
done
python3 tone_render_check.py "$OUT/tn-tm" "$OUT/tn-tmrim" "$OUT/tn-tmoff" "$OUT/tn-tmoffrim" || fail=1
# R5c-R5e: a card crossing a large clock under the approved field, radii, scrolling, single objects (host model).
python3 ../../tools/shade_card_struct_sim.py --check || fail=1
# InstallerX dialog lens (ixmode 1): alone and with every other opt-in family, both builds, both dumps.
for build in rc nowbar; do
  for dump in "$DUMP" testdata/dzif_dump.txt; do
    for v in "ix:ix=1" "ixall:ix=1,huclear=1,kgclear=1,shaderefract=1,srstruct=0.85,ixlens=0.6,ixamp=0.5,ixdisp=0.3,ixbody=0.6,ixprism=4,ixveil=0.6,ixundim=0.9,ixabsorb=0.5,ixcorner=1"; do
      d="$OUT/ix-$build-${v%%:*}-$(basename "$dump" .txt)"
      mkdir -p "$d"
      "$OUT/$build" "$dump" "$d" 0 "${v#*:}" >/dev/null
      for f in "$d"/mod_*.frag; do
        [ -e "$f" ] || continue
        glslangValidator -S frag "$f" >"$OUT/log" 2>&1 || { echo "FAIL ix compile $build $(basename "$f")"; cat "$OUT/log"; fail=1; }
        if grep -q voulg_tag "$f"; then
          for vx in "$d"/mod_*.vert "$d"/min_*.vert; do
            [ -e "$vx" ] || continue
            glslangValidator -l "$vx" "$f" >"$OUT/log" 2>&1 || { echo "FAIL ix link $build $(basename "$vx") + $(basename "$f")"; cat "$OUT/log"; fail=1; }
          done
        fi
      done
    done
  done
done
python3 ix_check.py "$OUT/rc" "$DUMP" || fail=1
[ $fail -eq 0 ] && echo "glsl: InstallerX dialog lens compiles and links (both builds, both dumps)"
exit $fail
