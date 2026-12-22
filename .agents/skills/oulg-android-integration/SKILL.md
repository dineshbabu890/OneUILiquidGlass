---
name: oulg-android-integration
description: Use when integrating OneUILiquidGlass Android materials, notification hooks, preferences, compositor capabilities, applied-state reporting, fallback, or restoration behavior.
---

# OULG Android integration

Use for Android integration and regression review, including future optical features. Do not redesign the compositor field without evidence of a defect and a separately agreed scope.

Read [the integration procedure](references/integration-procedure.md) for code ownership, state handling and validation. For Clear Glass, the compositor contract is `docs/clear-glass/INTEGRATION_CONTRACT.md` (later dated sections amend earlier ones); `UI_HANDOFF.md` and `MATERIAL_UI.md` beside it cover the controls and the app flow. Check them against `sfhook/refract.h`; do not invent properties, version support or compiled-state acknowledgments.

## Behavior to preserve

- Never announce a preference change as applied to the compositor before real confirmation. Saved, property-written, compiled, effective and pending-recompilation states are distinct. Unknown confirmation stays unknown/pending.
- Clear Glass stays opt-in (`huclear`/`kgclear` default 0); preserve existing materials when off. Unsupported or absent compositor capabilities must keep the existing safe backend and native restoration paths.
- Establish one owner each for refraction and illumination per surface. Do not layer an AGSL capture lens or duplicate structural edge over confirmed compositor ownership.
- Preserve ordinary and custom notification content, color/contrast handling, transitions, P3/HDR and existing unrelated surfaces.

Do not ship a change with a missing or mismatched contract, uncertain capability, false applied-state reporting, ambiguous ownership, a restoration failure or a regression: find the cause, report what stays unresolved with its evidence, and leave unsupported activation unavailable instead of pretending success.

Do not modify root, boot, AVB, KernelSU, integrity settings or device security policies. Never restart SurfaceFlinger automatically. Device installs, payload delivery and any controlled recompilation/restart require explicit user scope and a recovery plan; this skill grants none.
