package io.github.igorcv88.oneuiliquidglass.config;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONException;

/**
 * Built-in curated glass presets encoded as schema-2 JSON for the existing
 * {@link PresetCodec} / {@code ImportReview} diff-and-undo flow.
 *
 * <p>All presets modify live SystemUI/APK parameters only; none touch {@code sf.*}
 * shader-compilation keys, so applying one never forces a SurfaceFlinger restart.</p>
 */
public final class CuratedPresets {
    public static final class Preset {
        public final String id;
        public final Map<String, String> values;

        Preset(String id, Map<String, String> values) {
            this.id = id;
            this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
        }

        /** Encodes this preset as a schema-2 payload ready for {@code ImportReview}. */
        public String encodeV2(String device, int versionCode, long createdAt) throws JSONException {
            return PresetCodec.encodeV2(values, true, device, versionCode, createdAt, null, null);
        }
    }

    public static final Preset CRYSTAL_CLEAR = new Preset("crystal_clear", mapOf(
            "liveradius", "64",
            "liveshaderadius", "48",
            "liveoptics", "1.25",
            "liveglint", "0.18",
            "shadeglint", "0.28",
            "veilmax", "0.14",
            "lightglass", "0.55",
            "shadelightglass", "0.12",
            "shadedarkglass", "0.1"
    ));

    public static final Preset SMOKED_GRAPHITE = new Preset("smoked_graphite", mapOf(
            "liveradius", "96",
            "liveshaderadius", "84",
            "liveoptics", "0.85",
            "liveglint", "0.08",
            "shadeglint", "0.16",
            "veilmax", "0.4",
            "lightglass", "0.82",
            "shadelightglass", "0.32",
            "shadedarkglass", "0.28"
    ));

    public static final Preset FROSTED_ONEUI = new Preset("frosted_oneui", mapOf(
            "liveradius", "80",
            "liveshaderadius", "60",
            "liveoptics", "1",
            "liveglint", "0.1",
            "shadeglint", "0.22",
            "veilmax", "0.25",
            "lightglass", "0.75",
            "shadelightglass", "0.18",
            "shadedarkglass", "0.14"
    ));

    public static final Preset BATTERY_FRIENDLY = new Preset("battery_friendly", mapOf(
            "liveradius", "40",
            "liveshaderadius", "32",
            "liveoptics", "0.6",
            "liveglint", "0.04",
            "shadeglint", "0.08",
            "veilmax", "0.28",
            "lightglass", "0.7",
            "shadelightglass", "0.2",
            "shadedarkglass", "0.18",
            "energymode", "1",
            "energythreshold", "20"
    ));

    public static final Preset IOS27_CLEAR = new Preset("ios27_clear", mapOf(
            "liveradius", "52",
            "liveshaderadius", "40",
            "liveoptics", "1.45",
            "liveglint", "0.26",
            "shadeglint", "0.34",
            "veilmax", "0.1",
            "lightglass", "0.4",
            "shadelightglass", "0.08",
            "shadedarkglass", "0.06"
    ));

    public static final Preset IOS27_DARK = new Preset("ios27_dark", mapOf(
            "liveradius", "104",
            "liveshaderadius", "92",
            "liveoptics", "1.35",
            "liveglint", "0.24",
            "shadeglint", "0.3",
            "veilmax", "0.48",
            "lightglass", "0.88",
            "shadelightglass", "0.38",
            "shadedarkglass", "0.34"
    ));

    private static final List<Preset> ALL = Collections.unmodifiableList(Arrays.asList(
            IOS27_CLEAR,
            IOS27_DARK,
            CRYSTAL_CLEAR,
            SMOKED_GRAPHITE,
            FROSTED_ONEUI,
            BATTERY_FRIENDLY
    ));

    public static List<Preset> all() {
        return ALL;
    }

    private static Map<String, String> mapOf(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private CuratedPresets() {}
}
