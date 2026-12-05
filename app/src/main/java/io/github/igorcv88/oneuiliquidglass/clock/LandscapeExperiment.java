package io.github.igorcv88.oneuiliquidglass.clock;

import io.github.igorcv88.oneuiliquidglass.config.ClockSettings;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;

/** Temporary physical comparison. B is the exact R29 reference. Never affects subjects or editor. */
enum LandscapeExperiment {
    B_REFERENCE(0), A_MATTE(1), C_UNCUT_BLUR_PATH(2), D_SUBJECT_CLIP(3), E_REFINED(4), F_FOREGROUND(5);

    final int code;
    LandscapeExperiment(int code) { this.code = code; }

    static LandscapeExperiment parse(String raw) {
        if (raw != null) {
            try {
                int value = Integer.parseInt(ClockSettings.validate(ClockSettings.LANDSCAPE_EXPERIMENT, raw));
                for (LandscapeExperiment mode : values()) if (mode.code == value) return mode;
            } catch (IllegalArgumentException ignored) {}
        }
        return B_REFERENCE;
    }

    static LandscapeExperiment current() {
        return parse(ConfigClient.override(ClockSettings.LANDSCAPE_EXPERIMENT));
    }

    boolean contact() { return this == B_REFERENCE; }
    boolean nativeClip() { return this == D_SUBJECT_CLIP; }
    boolean uncutBlur() { return this == C_UNCUT_BLUR_PATH; }
    boolean optical() { return this == F_FOREGROUND; }
    boolean refined() { return this == E_REFINED || optical(); }
}
