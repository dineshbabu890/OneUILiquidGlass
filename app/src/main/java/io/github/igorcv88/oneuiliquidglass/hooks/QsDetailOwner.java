package io.github.igorcv88.oneuiliquidglass.hooks;

final class QsDetailOwner {
    private static final String DETAILS = "com.android.systemui.samsung.quicksetting.ui.details.";
    private static final String BRIGHTNESS = DETAILS + "SecBrightnessDetailSceneKt";
    private static final String SOUND = DETAILS + "soundcraft.SoundCraftMainKt";
    static final String RECTANGLE = "androidx.compose.ui.graphics.RectangleShapeKt$RectangleShape$1";
    static final String BRIGHTNESS_ROLE = "brightness-detail";
    static final String SOUND_ROLE = "sound-detail";
    static final String POPUP_ROLE = "popup-detail";

    private QsDetailOwner() {}

    static boolean outer(String role) {
        return BRIGHTNESS_ROLE.equals(role) || SOUND_ROLE.equals(role) || POPUP_ROLE.equals(role);
    }

    static String outerOwner(StackTraceElement[] stack) {
        for (StackTraceElement frame : stack) {
            String owner = frame.getClassName();
            if (!owner.startsWith("com.android.systemui.")) continue;
            if (family(owner, BRIGHTNESS)) return BRIGHTNESS_ROLE;
            if (family(owner, SOUND)) return SOUND_ROLE;
            // The immediate SystemUI owner must be the scene itself, never a child control.
            return null;
        }
        return null;
    }

    private static boolean family(String owner, String facade) {
        return owner.equals(facade) || owner.startsWith(facade + "$$ExternalSyntheticLambda");
    }
}
