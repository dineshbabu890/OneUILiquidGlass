package io.github.igorcv88.oneuiliquidglass.hooks;

import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.hooks.volume.Gate;
import io.github.igorcv88.oneuiliquidglass.hooks.volume.OneUiVolumeHook;
import io.github.igorcv88.oneuiliquidglass.hooks.volume.SemBlurBlocker;

/**
 * Integrates One UI Volume Glass (50-step liquid meniscus slider, Material 3 Expressive icons,
 * spring presets, and borderless dark-clear profile sync) into OneUILiquidGlass.
 */
public final class VolumeHooks {
    public static final String KEY_ENABLED = "vol.enabled";
    private static volatile boolean installed;

    private VolumeHooks() {}

    public static void install(ClassLoader cl) {
        synchronized (VolumeHooks.class) {
            if (installed) return;
            installed = true;
        }
        SemBlurBlocker.install();
        OneUiVolumeHook.install(cl);
        Gate.watch();
        Probe.log("VOLUME_HOOKS", "ready engine=oneui-volume-glass");
    }

    static boolean isEnabled() {
        return Gate.volume();
    }
}
