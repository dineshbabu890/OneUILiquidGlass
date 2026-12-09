package io.github.igorcv88.oneuiliquidglass.hooks;

import io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass;

/** Narrow admission for the duplicate popup-detail tint observed on DZIF.
 * Not a generic rule for rounded Compose backgrounds or SoundCraft/Brightness.
 */
final class QsDetailFillPolicy {
    static final String OWNER = "com.android.systemui.samsung.quicksetting.ui.details.PopupDetailSceneKt";
    static final String METHOD = "DetailBG-J5j9r9c";
    static final String SHAPE = "androidx.compose.foundation.shape.RoundedCornerShape";
    private QsDetailFillPolicy() {}

    static boolean candidate(long color, Object brush, float alpha, String shape) {
        return brush == null && alpha == 1f && SHAPE.equals(shape)
                && QuickSettingsGlass.srgb(color)
                && (QuickSettingsGlass.argb(color) >>> 24) == 0x3d;
    }

    /** A nested Samsung composable is not the owner, even if DetailBG occurs further down the stack. */
    static boolean directOwner(StackTraceElement[] frames) {
        for (StackTraceElement f : frames) {
            if (!f.getClassName().startsWith("com.android.systemui.")) continue;
            return OWNER.equals(f.getClassName()) && METHOD.equals(f.getMethodName());
        }
        return false;
    }

    /** The existing BoxWithOutline retains the scene-dependent veil. Remove only its duplicate. */
    static long clearFill() { return QuickSettingsGlass.color(QuickSettingsGlass.CLEAR); }

    /** Keep the nullable native-ink sentinel boxed when the shade has no decision. */
    static Float headerInk(Float own, float shade) {
        if (Float.isNaN(shade)) return own;
        return Float.valueOf(shade);
    }
}
