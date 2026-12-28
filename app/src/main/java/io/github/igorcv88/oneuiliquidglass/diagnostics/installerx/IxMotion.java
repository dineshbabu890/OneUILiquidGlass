package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.provider.Settings;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * InstallerX's own animations at their designed speed. Compose scales every animation of a process by
 * the system's animator_duration_scale (WindowRecomposer reads it with Settings.Global.getFloat, on
 * start and on change), so at 0.33x the Miuix sheet's 380 ms spring opens in about 125 ms. Only the
 * value this process reads is changed: the setting itself, and every other app, keep the user's.
 */
final class IxMotion {
    private IxMotion() {}

    private static float reported = Float.NaN;

    /** A shortened scale reads as 1; off (0, an accessibility choice), 1 and longer scales stand. */
    static float scale(float system) { return system > 0f && system < 1f ? 1f : system; }

    static void install() {
        try {
            XposedBridge.hookMethod(Settings.Global.class.getMethod("getFloat",
                    android.content.ContentResolver.class, String.class, float.class), new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || !Settings.Global.ANIMATOR_DURATION_SCALE.equals(p.args[1])
                            || !(p.getResult() instanceof Float)) return;
                    float system = (Float) p.getResult(), used = scale(system);
                    if (used != system) p.setResult(used);
                    if (system != reported) {
                        reported = system;
                        IxLog.line("IX_MOTION", "system=" + IxFormat.f(system) + " used=" + IxFormat.f(used));
                    }
                }
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { IxLog.error("IX_MOTION_FAILED", e); }
    }
}
