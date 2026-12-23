<p align="center">
  <img src=".github/assets/oneui-liquid-glass-banner.png" alt="One UI Liquid Glass" width="100%" />
</p>

<p align="center">
  <img alt="Status: Beta" src="https://img.shields.io/badge/status-beta-8b8cff" />
  <img alt="Android 17" src="https://img.shields.io/badge/Android-17-3DDC84?logo=android&amp;logoColor=white" />
  <img alt="One UI 9" src="https://img.shields.io/badge/One%20UI-9-78baff" />
  <img alt="LSPosed API 93+" src="https://img.shields.io/badge/LSPosed-API%2093%2B-6C63FF" />
  <a href="https://github.com/igorcv88/OneUILiquidGlass/actions/workflows/release.yml"><img alt="Release build" src="https://img.shields.io/github/actions/workflow/status/igorcv88/OneUILiquidGlass/release.yml?branch=main&amp;label=release%20build" /></a>
  <a href="https://github.com/igorcv88/OneUILiquidGlass/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/igorcv88/OneUILiquidGlass?label=release" /></a>
  <a href="https://github.com/igorcv88/OneUILiquidGlass/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/igorcv88/OneUILiquidGlass/total" /></a>
  <a href="https://github.com/igorcv88/OneUILiquidGlass/stargazers"><img alt="Stars" src="https://img.shields.io/github/stars/igorcv88/OneUILiquidGlass?style=flat&amp;logo=github&amp;label=stars" /></a>
  <a href="https://github.com/igorcv88/OneUILiquidGlass/network/members"><img alt="Forks" src="https://img.shields.io/github/forks/igorcv88/OneUILiquidGlass?style=flat&amp;label=forks" /></a>
  <a href="LICENSE"><img alt="MIT license" src="https://img.shields.io/badge/license-MIT-blue" /></a>
</p>

<p align="center">
  <strong>Glass material, optical edges and optional compositor refraction for Samsung SystemUI notifications.</strong>
</p>

One UI Liquid Glass is an independent **LSPosed module** for Samsung's notification surfaces: detailed heads-up pop-ups, lockscreen notification cards and the expanded notification shade. It preserves SystemUI's native content and interaction while changing the cards' backdrop and glass material. Brief/Edge Lighting pop-ups and playback-control redesigns are outside the current scope.

An **experimental, opt-in Quick Settings surface** recolours One UI 9's Compose Quick Settings (tiles, circles, tile group, sliders, empty media card) with a translucent veil and a basal light rim on the outer containers, over Samsung's own panel blur. It keeps Samsung's layout and interactions and is **off by default** pending physical validation on One UI 9. See [Quick Settings implementation and validation](docs/quick-settings-glass.md).

Media artwork opacity is implemented for eligible glass-backed players in the notification shade and media cards in the Live Updates stack. The app offers native artwork or 50%–100% opacity, with 50% as the default; existing lower property values remain readable. Native artwork restores its original presentation without disabling glass. The Now Bar opt-in includes the compact lockscreen media capsule; expanded lockscreen media and AOD remain native. These paths require further validation on the Galaxy S25 Ultra DZIF. A separate experimental hook handles Quick Settings artwork and is not controlled by this app setting; its visible result still needs device validation.

The release is a single APK:

- **LSPosed module:** hooks SystemUI, composes the glass material and edge lighting, and draws live backdrop blur. It works without the SurfaceFlinger add-on.
- **Optional SurfaceFlinger live lens:** the APK carries an injector and a compositor library (`assets/sfhook/`) that load into a freshly restarted SurfaceFlinger with `ptrace`, without a mount, a patched binary or a change to `/system`, for live edge refraction on the supported firmware. Root (KernelSU) is required for it; nothing persists past a reboot. See [docs/sf-live-app.md](docs/sf-live-app.md).

> [!IMPORTANT]
> This is an experimental module for a specific Samsung firmware family, **not a general-purpose Android theme**. It is not affiliated with Samsung or Google. Back up before enabling the optional SurfaceFlinger component, and follow the firmware and recovery requirements below.

## Project status

**Beta.** The app has three destinations: **Início** (state, master switch, the three surfaces, test
notification, styles), **Superfícies** (Pop-up / Bloqueio / Central with a comparable sample, the main controls
for the active mode, effect layers and grouped advanced settings) and **Ajustes** (theme, optional dynamic lens,
test options, backup, diagnostics and recovery). Every one of the 99 `debug.oulg.*` parameters is reachable
and documented in the generated [control matrix](docs/CONTROL_MATRIX.md); decisions, audit and validation are
in [UI refactor 27/10](docs/UI_REFACTOR_2026-10-27.md). Compositor parameters are applied only through an
explicit, confirmed restart and are reported as pending until then.

## Features

| Surface | Current rendering |
| --- | --- |
| **Detailed heads-up** | Live blur, edge lighting and a motion-gated captured lens band in APK-only mode; optional compositor lens and layered blur with the KernelSU add-on |
| **Lockscreen** | Blur attached to the card geometry, independent light/dark material, compositor profile when installed; optional glass treatment for the notification overflow pill |
| **Expanded shade** | Independent card blur, backdrop-dependent tone and text/icon adaptation, with controls to keep cards legible over light and dark content |
| **Quick Settings (experimental)** | Translucent veil and basal rim on Samsung's Compose containers (not on the circles inside them), inset slider track, active state kept, applied and removed live; separate off-by-default toggle |
| **Now Bar & Live Updates** | Glass material and optics on eligible ongoing activity pills/cards, compact lockscreen media capsule, and toast messages |
| **Additional surfaces & apps** | Lockscreen Clock (glass, Apple-style adaptive/date, depth effect), Volume panel, system dialogs, Settings, Keyboard, One Hand Operation+ / Quick Tools, and InstallerX dialogs |
| **Dynamic Lens QS tile** | Read-only Quick Settings tile reporting whether `debug.oulg.sf.optics` is announced in the current boot and opening the confirmed Dynamic Lens sheet (never restarts SurfaceFlinger automatically) |
| **Diagnostics** | SystemUI lifecycle and material logs (`OULG`), optional performance/trace logging, compositor logs (`OULG_SF`) and safe fallbacks |

The optical material and the real refraction path are different. APK-only edge highlights simulate the look of a lens; only an eligible compositor shader or a captured sampled backdrop can actually displace content behind a card. The sampled band is motion-gated because capture latency can make moving content appear to trail the card.

## Requirements and compatibility

- Tested/developed for **Galaxy S25 Ultra SM-S938B** (`pa3q`) and **Galaxy Z Fold 8 SM-F971B** (`h8q`), Android 17 / **One UI 9**. Development was based on `S938BXXUCZZIC`; `S938BXXUCDZIF` (OXM/OWO) and `F971BXXS4AZK5` / `F971BXXS5AZL5` (OXM) are on the optional live-lens allowlist, but matching framework files do **not** substitute for physical APK validation.
- **LSPosed API 93+**, with scope limited to **System UI** (`com.android.systemui`) plus any optional target app packages you enable.
- **Detailed** notification pop-up style. Brief pop-ups/Edge Lighting are not hooked.
- **Optional compositor lens only:** root (KernelSU); the firmware fingerprint must be on [the live allowlist](sfhook/live/allowed_fingerprints). It injects code into SurfaceFlinger and restarts the userspace; it can affect system stability and integrity-sensitive configurations.

The legacy KernelSU module (`sfhook/module/`, a patched SurfaceFlinger mounted through an overlay metamodule) is no longer published.

## Installation

Download the binaries only from [GitHub Releases](https://github.com/igorcv88/OneUILiquidGlass/releases):

1. Install `OneUILiquidGlass-<version>.apk`.
2. Enable the module in LSPosed and scope it **only** to System UI.
3. Open the app, enable **Experimental glass**, then restart SystemUI:

   ```sh
   su -c 'kill $(pidof com.android.systemui)'
   ```

4. Use the app's test-notification button to inspect the visual result. The current button schedules a BigText notification after five seconds; the proposed larger test with action buttons is described in the handoff.

To test the new Quick Settings material, also enable **Início → Ambientes → Controles rápidos**. The toggle does not change the existing notification surface flags.

For the **optional compositor refraction**, the app installs the bundled binaries, runs a self-test in a throwaway process and then restarts the userspace with the library loaded into SurfaceFlinger (root helper `oulg-live.sh`, [docs/sf-live-app.md](docs/sf-live-app.md)). It is redone after every reboot.

You can verify that the native library loaded with:

```sh
su -c 'logcat -d -s OULG_SF | head'
```

`LOADED` means the library was injected; shader rewrite activity is logged after an eligible pop-up or lockscreen card is drawn. A loaded library alone does not prove that the specific card's shader was rewritten.

## Tuning and previews

Everything below is editable in the app. Values saved there reach SystemUI through the module's read-only
provider and take precedence over a property; a property changed by a terminal after the app saved the key is
shown as "Alterado fora do app" and never overwritten silently. From a terminal, most controls are **live
SystemUI properties** refreshed about once per second:

```sh
su -c 'setprop debug.oulg.liveoptics 0.5'
su -c 'setprop debug.oulg.liverim 2'
su -c 'setprop debug.oulg.lensgate directional'
```

`debug.*` overrides reset at reboot unless restored separately. Most `debug.oulg.sf.*` shader parameters are read **only when a shader compiles**: changing their property does not change already compiled shaders. Clearing the shader cache or restarting SurfaceFlinger is a separate, higher-risk operation. The app must never present a value as applied when the compositor is still running the previous shader.

Some examples from the **current code defaults** (not necessarily the effective overrides on a running phone):

| Property | Default | Effect |
| --- | --- | --- |
| `liveblur` / `sfrefract` | 1 / 0 | APK-only live material vs optional compositor lens |
| `liveradius` / `liveshaderadius` | 80 / 120 px | Blur for pop-up/lockscreen vs expanded shade |
| `liveoptics` / `liverim` | 1 / 2 | APK-only optical gain vs heads-up outer contour |
| `liveglint` / `shadeglint` | 0.10 / 0.10 | Internal corner glint on pop-up/shade |
| `lensgate` / `lenssettle` | directional / 100 ms | Motion gate for captured lens |
| `sflens` / `kglens` | 0.45 / 0.40 | Lens strength per compositor profile |
| `shadetone` / `veilmax` | 3 / 0.25 | Adaptive shade tone and veil limit |
| `lightglass` / `shadelightglass` | 0.75 / 0.27 | Light material opacity on pop-up vs shade |
| `sf.core` / `sf.kgcore` | 48 / 80 px | Shader body blur profile parameters; compilation-time |

The lockscreen compositor now uses a continuous glass-to-core blur gradient (live bundle v0.22), with a 52 px effective core and unchanged outer contour. See [tuning and reference comparison](docs/lockscreen-gradient.md). Live bundle v0.23 replaces the bevel-only refraction with one continuous field: refraction and blur rise together across a transition band (`sf.kgband`, `sf.kgblurexp`), plus a weak body lens (`sf.kgbodylens`); `sf.kgband=0` restores v0.22. Live bundle v0.24 adds `sf.edgeblur` to the heads-up: one continuous blur curve from the outline to the core, without the sharp rim band (default 0, the previous curve; see [heads-up edge blur](docs/headsup-edge-blur.md)). Live bundle v0.26 adds profile 3 (optics 10): a Quick Settings edge light that follows the luma right behind each stretch of a container's outline, transparent elsewhere (see [Quick Settings](docs/quick-settings-glass.md)). Live bundle v0.27 (optics 11) turns that light into a continuous field that enters from the outline and reaches deeper the brighter the backdrop is there (`sf.qsdepth`), adds a subtle refraction of the backdrop near Quick Settings outlines (`sf.qslens`, `sf.qsbody`), and applies the same edge light, weaker, to the heads-up, lockscreen and shade profiles (`sf.hulight`, `sf.kglight`, `sf.shadelight`; 0 restores v0.26 exactly).

The [property catalog](docs/PROPERTY_CATALOG_2026-10-26.md) enumerates every currently parsed setting, its default, domain and application phase. For engineering details, see [architecture](docs/architecture.md), [validation](docs/validation.md), [physical tests](docs/physical-test.md) and [optics handoff](docs/handoff.md).

## Troubleshooting and recovery

- **Disable the look:** Ajustes → Desligar todo o vidro (or the switch on Início), or disable the APK in LSPosed.
- **No heads-up:** verify Detailed pop-up mode, channel importance, notification permission and Do Not Disturb before treating it as a hook failure.
- **Blur fallback:** find `BLUR_DRAWABLE_FALLBACK`, `DECISION`, `TUNING` in `logcat -s OULG`.
- **Diagnostics:** set `debug.oulg.trace=1` for extra traces; `debug.oulg.perf=1` enables hook timings. Turn them off after testing.
- **Compositor failure:** a reboot always returns to the stock SurfaceFlinger; the live lens is never loaded at boot.
- **Uninstall:** run the helper's `uninstall` (from the app) and reboot before uninstalling the APK.

## Build and release

**APK:** JDK 17, Android SDK 36.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```

**UI screenshots and preview perceptibility:** a separate Paparazzi build in [tools/screenshots](tools/screenshots/README.md); not part of the APK build or CI.

**SurfaceFlinger live bundle:** Android NDK r29 (`29.0.14206865`). Run before Gradle so the APK carries `assets/sfhook/`; a build without it works, with the feature unavailable.

```sh
ANDROID_NDK=/path/to/ndk sfhook/build.sh
sh sfhook/tools/live_check.sh
```

For a shader rewrite check, compile `sfhook/tools/refract_check.c` and validate generated `mod_*` shader files with `glslangValidator`.

The [release workflow](.github/workflows/release.yml) is dispatched manually on `main`; a change to `.github/release-trigger` on `main` can dispatch it through the [trigger workflow](.github/workflows/trigger-release.yml). It tags `v0.1.N`, builds the SurfaceFlinger live bundle, builds/tests/lints the APK (checking that it carries the bundle), signs it using repository secrets and publishes the APK as the only asset; its SHA-256 is in the release notes.

## Repository layout

- `app/`: LSPosed module, `MainActivity`, config provider, notification hooks, optics and live property parser (`glass/Tuning.java`).
- `sfhook/`: compositor library and shader rewrite, the `ptrace` injector (`inject.c`), the live bundle's root helper and version (`live/`), and the legacy KernelSU module (`module/`, unpublished).
- `docs/`: architecture, design handoff, property catalog, validation and previous investigations.
- `.github/assets/`: project icon and banner.

## License and attribution

MIT License. See [LICENSE](LICENSE) and [NOTICE](NOTICE). Independent SystemUI project; the WaEnhancer Community design and README organization informed this project's documentation, but the projects do not share a runtime or settings storage.

### Controles rápidos na One UI 9

Em **Central → Controles rápidos**, o módulo pode selecionar vidro grafite sobre fundo claro e
preservar o véu colorido sobre fundo escuro. A seção reúne cores, círculos, bordas e três espessuras
independentes dos sliders, mantendo a célula e os gestos da Samsung. Os ajustes de Compose aplicam
ao vivo; luz/refração da lente usam o fluxo de aplicação pendente do compositor. O recurso continua
opt-in. A comparação visual no Galaxy e os limites do firmware estão em
[docs/quick-settings-glass.md](docs/quick-settings-glass.md).
