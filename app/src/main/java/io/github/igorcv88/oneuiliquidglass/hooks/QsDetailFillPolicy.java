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

    /**
     * WP1 §2.1: controlled translucent scrim for the unified {@code DetailBG} modal sheet so it
     * retains visual separation over the QS grid behind it without a hollow interior or a
     * duplicate 4 px outline. {@code debug.oulg.qspopupcoherent=0} falls back to {@link #clearFill()}.
     */
    static final int MODAL_DARK_SCRIM_ARGB = 0x28182233;
    static final int MODAL_LIGHT_SCRIM_ARGB = 0x24ffffff;
    static final String POPUP_COHERENT_PROP = "debug.oulg.qspopupcoherent";

    static boolean popupCoherent() {
        try {
            Class<?> props = Class.forName("android.os.SystemProperties");
            String v = (String) props.getMethod("get", String.class, String.class)
                    .invoke(null, POPUP_COHERENT_PROP, "");
            return !"0".equals(v);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return true;
        }
    }

    static long modalScrimColor(boolean lightScene) {
        return QuickSettingsGlass.color(lightScene ? MODAL_LIGHT_SCRIM_ARGB : MODAL_DARK_SCRIM_ARGB);
    }

    /** Keep the nullable native-ink sentinel boxed when the shade has no decision. */
    static Float headerInk(Float own, float shade) {
        if (Float.isNaN(shade)) return own;
        return Float.valueOf(shade);
    }
}
