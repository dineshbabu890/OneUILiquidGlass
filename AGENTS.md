# OneUILiquidGlass — agent instructions

LSPosed module that applies glass materials to Samsung SystemUI surfaces (`app/`), with an optional SurfaceFlinger live lens (`sfhook/`). Target device: Galaxy S25 Ultra `SM-S938B`, One UI 9 / Android 17, DZIF firmware, ephemeral managerless KernelSU root (RMG Labs or DFReroot + `ksud`) with LSPosed. The live lens runs only on fingerprints listed in `sfhook/live/allowed_fingerprints`, read from the device, never derived from a firmware name.

## Root and reboots

- Every full reboot ends the current root session and returns to the stock SurfaceFlinger. Root may then come back without user action: DFReroot's Early Root can reacquire it during the boot animation when the owner armed it for that boot, and RMG Labs has its own auto root. Neither is guaranteed. Check the current boot (`su -c id`, `boot_id`) instead of assuming root is present or absent.
- Reacquired root does not reload the live lens: nothing in this app loads it at boot. Read `sf_loaded` from the helper's `status`; an armed Early Root can also trigger a KernelSU soft reboot right after root.
- `ksud soft-reboot` restarts userspace, not the kernel, and does not inject the SurfaceFlinger library.

## Maintainer preferences

- Reply in Portuguese: clinical, direct, brutally honest, no cheerleading.
- Do not trigger or re-run GitHub Actions manually (minutes are limited). Test locally first. `controls.yml` already runs on every pull request and signs a temporary APK for the owner's PRs.
- Open PRs ready for review, not draft; do not merge them.
- A release happens only on explicit request: `release.yml` by manual dispatch, or a change to `.github/release-trigger` on `main`.
- Report device status precisely: ✅ confirmed on the Galaxy, 🔧 implemented/tested locally, ☐ no physical proof. Passing tests or a ready PR is not device approval.
- Investigation and implementation are not assigned to different agents. Whoever has the task does whichever the evidence calls for; older logs that reserve diagnosis for another conversation are superseded.
- Prefer APK-only solutions. Avoid broad hooks, global mutations and speculative aesthetic fixes: establish the cause from evidence first. Do not ask for more blind property trials; investigate the code and validate with screenshots or traces.
- Keep the official backlog (`docs/qs-backlog-20261028.md`) current.

## Visual preferences

Transparent glass with refraction, a delicate lit contour and real blur, with no grey veil or darkening on cards. Avoid milkiness, double borders, halos and colour changes in a single frame. Lowering alpha must not desaturate RGB. Preserve text and control contrast. The QS sliders and the active media player are approved: do not change their geometry or material without new evidence.

## Device commands

- Give one copyable, idempotent Termux block with phase markers, saving and restoring prior state where it applies, collecting only what is needed into `/sdcard/Download/` (large logs go to a file there, not the 5 MB logcat buffer). Do not add Termux protocol files to the repository.
- Root commands use `su -c '...'` with single quotes; no `adb`. Restart SystemUI with `su -c 'kill $(pidof com.android.systemui)'`; `pkill -f com.android.systemui` kills the `su` shell itself.
- Confirm which APK, native library and `debug.oulg.*` properties are active before attributing a visual result to a version.

## Safety

- Do not modify root, boot, AVB, KernelSU, integrity configuration or device security policy.
- Never restart SurfaceFlinger or userspace automatically. Installs, injection, payload delivery and recompilation need the user's explicit confirmation and a recovery path.
- Do not claim physical validation from host tests or simulations.

## Build and checks

JDK 17, Android SDK 36, NDK r29 (`29.0.14206865`).

```sh
ANDROID_NDK=<ndk> sh sfhook/build.sh      # before Gradle, so the APK carries assets/sfhook/
./gradlew testDebugUnitTest lintDebug assembleDebug
sh sfhook/tools/live_check.sh
sh sfhook/tools/check.sh                  # shaders; needs glslangValidator and numpy
python3 tools/test-distribution.py
python3 tools/test-wake-timeline.py
```

- `SettingsRegistry.java`, `ProductLayout.java`, `Control{Reasons,Options,Descriptions,Titles}.java`, the `control_*.xml` and `product_copy.xml` resources are generated: edit the `tools/generate-*.py` sources, regenerate and commit the output (CI fails on a diff).
- Bump `sfhook/live/version.prop` when anything under `sfhook/` that ends up in the bundle changes.

## Where to look

- Skills `oulg-optics` and `oulg-android-integration`: identical copies in `.claude/skills` and `.agents/skills`; edit both.
- Clear Glass: `docs/clear-glass/`. Live lens: `docs/sf-live-app.md`. Architecture: `docs/architecture.md`.
- `docs/handoff.md` is a dated log, newest block first. Its older sections record superseded states (firmware, procedures, release behaviour); check them against the code before acting.
