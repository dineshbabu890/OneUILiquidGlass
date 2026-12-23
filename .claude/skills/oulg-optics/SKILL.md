---
name: oulg-optics
description: Use when implementing, reviewing, or validating OneUILiquidGlass compositor optics, generated GLSL ES, refraction fields, material transmission, blur, or edge lighting.
---

# OULG optics

Use for OULG optical work, including future materials beyond Clear Glass. This skill does not authorize implementation, deployment, device changes, or broader baseline fixes by itself.

## Establish the actual baseline

Read [the optics procedure](references/optics-procedure.md) for architecture, evidence and tests. The current source (`sfhook/refract.h`, including its optics-version notes) is the baseline; record the base SHA you work from. For Clear Glass, `docs/clear-glass/INTEGRATION_CONTRACT.md` and the dated studies beside it describe what is implemented and why. Code comments also cite `ClearGlass_Handoff/OPTICS_SPEC.md`, an untracked folder on the maintainer's machine: consult it (and its `diagnostics/optics_spec_check.py`) read-only if present; it is not required, and the implemented contract supersedes it. External libraries are references, not overrides.

## Work and evidence

1. Trace the requested surface from radius tagging to shader rewrite and output composition. Identify the owner of refraction, structural edge and dynamic light separately.
2. Separate code observations, mathematical derivations, Python simulations and device hypotheses in every decision. Never turn numeric simulation or generated-shader success into physical acceptance.
3. Keep experiments isolated from existing profiles and knobs. A feature that is off, neutral or invalid must generate byte-identical GLSL to the previous optics (the goldens checked by `sfhook/tools/check.sh`); a golden mismatch is a regression unless changing that output is the intent. Values proposed in a study are not approved production defaults.
4. Validate generated source, field invariants, rendering and cost using the procedure. Report exact commands, baseline/new results, unsupported paths and remaining physical checks.

Do not ship a change with ambiguous layer ownership, unsafe tag decoding, unexpected baseline differences, a field that breaks its own invariants, insufficient shader-buffer headroom, or unverified capability requirements: find the cause, and report what stays unresolved. Each field has different invariants. σ ≥ 0.25 and det > 0 belong to the Clear Glass slab and would wrongly reject the meniscus, which folds by design; use the table in the procedure. Do not hide failures with fallback screenshots or fix unrelated baseline behavior.

Never modify root, boot, AVB, KernelSU, integrity configuration or device security policy. Never restart SurfaceFlinger automatically or deploy a payload as part of an optics check. Physical installation/recompilation requires the user's explicit scope and recovery plan.
