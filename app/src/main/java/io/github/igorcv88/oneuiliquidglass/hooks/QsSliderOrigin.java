package io.github.igorcv88.oneuiliquidglass.hooks;

import java.util.Locale;

/** Identifies a slider by Samsung's caller frames, without reading UI labels or user text. */
final class QsSliderOrigin {
    static final String UNKNOWN = "unknown", BRIGHTNESS = "brightness", VOLUME = "volume",
            BRIGHTNESS_DETAIL = "brightness-detail", VOLUME_DETAIL = "volume-detail", DETAIL = "detail";
    private static final String DETAILS_PREFIX = "com.android.systemui.samsung.quicksetting.ui.details.";

    private QsSliderOrigin() {}

    static StackTraceElement[] currentStack() {
        try { return Thread.currentThread().getStackTrace(); }
        catch (RuntimeException | LinkageError ignored) { return new StackTraceElement[0]; }
    }

    static String identify(StackTraceElement[] stack) {
        boolean brightness = false, volume = false, detail = false;
        if (stack == null) return UNKNOWN;
        for (StackTraceElement frame : stack) {
            String cls = frame.getClassName();
            String name = (cls + "." + frame.getMethodName()).toLowerCase(Locale.ROOT);
            if (isDetailName(cls, name)) detail = true;
            if (name.contains("brightness")) brightness = true;
            if (name.contains("volume") || name.contains("sound")) volume = true;
        }
        if (detail) {
            if (brightness && !volume) return BRIGHTNESS_DETAIL;
            if (volume && !brightness) return VOLUME_DETAIL;
            return DETAIL;
        }
        if (brightness == volume) return UNKNOWN;
        return brightness ? BRIGHTNESS : VOLUME;
    }

    /**
     * DZIF inlines the owner out of the draw stack, but its BidirectionalBar composable still
     * receives a callback built by BrightBarKt, VolumeBarKt, or a detail scene.
     * Inspect only the callback's class, never its captured values or accessibility labels.
     */
    static String identifyArguments(Object[] arguments) {
        if (arguments == null) return UNKNOWN;
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        for (Object argument : arguments) if (argument != null) names.add(argument.getClass().getName());
        return identifyClassNames(names);
    }

    static String identifyClassNames(Iterable<String> names) {
        boolean brightness = false, volume = false;
        boolean detail = false, detailBrightness = false, detailVolume = false;
        for (String name : names) {
            if (name == null) continue;
            if (name.startsWith("com.android.systemui.samsung.quicksetting.ui.tiles.BrightBarKt$")) {
                brightness = true;
                continue;
            }
            if (name.startsWith("com.android.systemui.samsung.quicksetting.ui.tiles.VolumeBarKt$")) {
                volume = true;
                continue;
            }
            String lower = name.toLowerCase(Locale.ROOT);
            if (isDetailName(name, lower)) {
                detail = true;
                if (lower.contains("brightness")) detailBrightness = true;
                if (lower.contains("volume") || lower.contains("sound")) detailVolume = true;
            }
        }
        if (detail) {
            if (brightness || volume) return UNKNOWN;
            if (detailBrightness && !detailVolume) return BRIGHTNESS_DETAIL;
            if (detailVolume && !detailBrightness) return VOLUME_DETAIL;
            return DETAIL;
        }
        if (brightness == volume) return UNKNOWN;
        return brightness ? BRIGHTNESS : VOLUME;
    }

    private static boolean isDetailName(String raw, String lower) {
        return raw.startsWith(DETAILS_PREFIX)
                || lower.contains("soundcraft")
                || lower.contains("brightnessdetail")
                || lower.contains("volumedetail")
                || lower.contains("sounddetail");
    }

    static boolean detail(String role) {
        return DETAIL.equals(role) || BRIGHTNESS_DETAIL.equals(role) || VOLUME_DETAIL.equals(role);
    }

    /**
     * Only the verified grid brightness slider fades sibling capsules on Samsung.
     * Fail closed for UNKNOWN and detail roles so opening/dragging a detail slider never
     * suppresses active detail glass or unrelated tiles.
     */
    static boolean suppress(String role) { return BRIGHTNESS.equals(role); }

    static String stackHint(StackTraceElement[] stack) {
        if (stack == null) return "none";
        StringBuilder out = new StringBuilder();
        int count = 0;
        for (StackTraceElement frame : stack) {
            String name = frame.getClassName();
            if (name.startsWith("java.") || name.startsWith("androidx.compose.")
                    || name.startsWith("kotlin.") || name.startsWith("de.robv.android.xposed.")
                    || name.contains("QsSliderHooks") || name.contains("QsSliderOrigin")) continue;
            if (count++ == 8) break;
            if (out.length() > 0) out.append('|');
            out.append(name).append('#').append(frame.getMethodName());
        }
        return out.toString();
    }
}
