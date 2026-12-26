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

    /**
     * Full-stack iOS 27.3 Liquid Glass profile (includes {@code sf.*}, {@code qs.*}, and {@code clock.*};
     * {@code sf.*} keys take effect after one helper restart/recompile).
     */
    public static final Preset IOS27_3_FULL = new Preset("ios27_3_full", mapOf(
            "sf.huclear", "1",
            "sf.hcband", "0.54",
            "sf.hcfold", "1.55",
            "sf.hcamp", "0.4",
            "sf.hcbody", "0.05",
            "sf.hcbody2", "0.01",
            "sf.hcedge", "14",
            "sf.hccore", "24",
            "sf.hcblurexp", "1.8",
            "sf.hcadapt", "1",
            "sf.hckernel", "2",
            "sf.hcsat", "1.14",
            "sf.hcscrim", "0.06",
            "sf.hcscrimmax", "0.16",
            "sf.hclift", "0.18",
            "sf.hchlneutral", "0.35",
            "sf.hcneutral", "0.65",
            "sf.hulight", "0.36",
            "sf.hudiffuse", "0.22",
            "sf.hudiffreach", "36",
            "sflens", "0.68",
            "sf.kgclear", "1",
            "kgsharedoptics", "0",
            "sf.kcband", "0.54",
            "sf.kcfold", "1.55",
            "sf.kcamp", "0.4",
            "sf.kcbody", "0.05",
            "sf.kcbody2", "0.01",
            "sf.kcedge", "14",
            "sf.kccore", "24",
            "sf.kcblurexp", "1.8",
            "sf.kcsat", "1.12",
            "sf.kcdim", "0.07",
            "sf.kcknee", "0.22",
            "sf.kcveil", "0.05",
            "sf.kclevel", "0.72",
            "sf.kclift", "0.12",
            "sf.kccool", "0.32",
            "sf.kgrim", "0.85",
            "sf.kgspec", "0.28",
            "sf.kgline", "0.72",
            "sf.kgglow", "0.55",
            "sf.kgtilt", "1.57",
            "sf.kgfixedrim", "1",
            "sf.kglight", "0.42",
            "sf.kgdiffuse", "0.16",
            "sf.kgdepth", "18",
            "kglens", "0.62",
            "sat", "1.22",
            "disp", "0.08",
            "semradius", "18",
            "semradiuslens", "18",
            "kgblurradius", "18",
            "pillblur", "48",
            "panelblurcap", "42",
            "paneldim", "0.12",
            "panelcolor", "0a0e1440",
            "panelnativegray", "0",
            "lighttone", "f5f8ffff",
            "lightglass", "0.36",
            "lightoutline", "0.95",
            "lightedge", "1.2",
            "shadelightglass", "0.12",
            "shadedarkglass", "0.16",
            "shadelinegain", "1.05",
            "shadelinebase", "0.06",
            "shadediffuse", "0.12",
            "shadediffreach", "36",
            "shadebodylift", "0.1",
            "popuplinegain", "1.15",
            "popuplinebase", "0.05",
            "kglinegain", "0.9",
            "kglinebase", "0.04",
            "veilmax", "0.24",
            "liveradius", "56",
            "liveshaderadius", "44",
            "liveoptics", "1.28",
            "livesheen", "0.04",
            "liveglint", "0.18",
            "shadeglint", "0.22",
            "liverim", "1.6",
            "kgrim", "1.5",
            "kgglint", "0.16",
            "livedarkalpha", "22",
            "livedarkfill", "12",
            "kgdarkalpha", "22",
            "kgdarkfill", "14",
            "qs.darkrim", "0.34",
            "qs.lightrim", "0.22",
            "qs.lightoptics", "0.42",
            "qs.glint", "0.08",
            "qs.edgeblur", "16",
            "qs.lightcolor", "ffffff24",
            "clock.refract.amplitude", "10.0",
            "clock.refract.ior", "1.65",
            "clock.refract.dispersion", "0.09",
            "clock.light.intensity", "1.05",
            "clock.rim.width", "1.1",
            "clock.rim.key", "0.58",
            "clock.rim.back", "0.16",
            "clock.rim.fresnel", "0.045",
            "clock.rim.inner", "0.28",
            "clock.body.shade", "1.25",
            "clock.body.lift", "0.08",
            "clock.body.saturation", "1.16",
            "clock.body.sheen", "0.08",
            "clock.body.blur", "4.8"
    ));

    /**
     * Smoked obsidian OLED dark edition of iOS 27.3 Liquid Glass: deep translucent tint with
     * zero muddy grey veil, richer color transmission, and razor-crisp cool-silver rims.
     */
    public static final Preset IOS27_3_DARK_FULL = new Preset("ios27_3_dark_full", mapOf(
            "sf.huclear", "1",
            "sf.hcband", "0.58",
            "sf.hcfold", "1.65",
            "sf.hcamp", "0.4",
            "sf.hcbody", "0.05",
            "sf.hcbody2", "0.01",
            "sf.hcedge", "16",
            "sf.hccore", "28",
            "sf.hcblurexp", "1.7",
            "sf.hcadapt", "1",
            "sf.hckernel", "2",
            "sf.hcsat", "1.2",
            "sf.hcscrim", "0.12",
            "sf.hcscrimmax", "0.24",
            "sf.hclift", "0.06",
            "sf.hchlneutral", "0.4",
            "sf.hcneutral", "0.65",
            "sf.hulight", "0.42",
            "sf.hudiffuse", "0.24",
            "sf.hudiffreach", "38",
            "sflens", "0.72",
            "sf.kgclear", "1",
            "kgsharedoptics", "0",
            "sf.kcband", "0.58",
            "sf.kcfold", "1.65",
            "sf.kcamp", "0.4",
            "sf.kcbody", "0.05",
            "sf.kcbody2", "0.01",
            "sf.kcedge", "16",
            "sf.kccore", "28",
            "sf.kcblurexp", "1.7",
            "sf.kcsat", "1.18",
            "sf.kcdim", "0.14",
            "sf.kcknee", "0.26",
            "sf.kcveil", "0.02",
            "sf.kclevel", "0.52",
            "sf.kclift", "0.04",
            "sf.kccool", "0.42",
            "sf.kgrim", "1.05",
            "sf.kgspec", "0.34",
            "sf.kgline", "0.82",
            "sf.kgglow", "0.62",
            "sf.kgtilt", "1.57",
            "sf.kgfixedrim", "1",
            "sf.kglight", "0.48",
            "sf.kgdiffuse", "0.18",
            "sf.kgdepth", "20",
            "kglens", "0.66",
            "sat", "1.28",
            "disp", "0.09",
            "semradius", "22",
            "semradiuslens", "22",
            "kgblurradius", "22",
            "pillblur", "54",
            "panelblurcap", "54",
            "paneldim", "0.2",
            "panelcolor", "06090f5c",
            "panelnativegray", "0",
            "lighttone", "dce8faff",
            "lightglass", "0.28",
            "lightoutline", "1.05",
            "lightedge", "1.35",
            "shadelightglass", "0.14",
            "shadedarkglass", "0.26",
            "shadelinegain", "1.15",
            "shadelinebase", "0.08",
            "shadediffuse", "0.14",
            "shadediffreach", "38",
            "shadebodylift", "0.04",
            "popuplinegain", "1.22",
            "popuplinebase", "0.06",
            "kglinegain", "0.98",
            "kglinebase", "0.05",
            "veilmax", "0.28",
            "liveradius", "68",
            "liveshaderadius", "56",
            "liveoptics", "1.38",
            "livesheen", "0.05",
            "liveglint", "0.22",
            "shadeglint", "0.26",
            "liverim", "1.8",
            "kgrim", "1.7",
            "kgglint", "0.2",
            "livedarkalpha", "18",
            "livedarkfill", "22",
            "kgdarkalpha", "18",
            "kgdarkfill", "24",
            "qs.darkrim", "0.4",
            "qs.lightrim", "0.24",
            "qs.lightoptics", "0.46",
            "qs.glint", "0.12",
            "qs.edgeblur", "18",
            "qs.lightcolor", "e6eefc26",
            "clock.refract.amplitude", "11.5",
            "clock.refract.ior", "1.72",
            "clock.refract.dispersion", "0.10",
            "clock.light.intensity", "1.18",
            "clock.rim.width", "1.2",
            "clock.rim.key", "0.68",
            "clock.rim.back", "0.22",
            "clock.rim.fresnel", "0.055",
            "clock.rim.inner", "0.22",
            "clock.body.shade", "1.45",
            "clock.body.lift", "0.04",
            "clock.body.saturation", "1.24",
            "clock.body.sheen", "0.10",
            "clock.body.blur", "5.2"
    ));

    private static final List<Preset> ALL = Collections.unmodifiableList(Arrays.asList(
            IOS27_CLEAR,
            IOS27_DARK,
            CRYSTAL_CLEAR,
            SMOKED_GRAPHITE,
            FROSTED_ONEUI,
            BATTERY_FRIENDLY
    ));

    private static final List<Preset> FULL_PROFILES = Collections.unmodifiableList(Arrays.asList(
            IOS27_3_DARK_FULL,
            IOS27_3_FULL
    ));

    public static List<Preset> all() {
        return ALL;
    }

    /** Full-stack profiles including {@code sf.*}, {@code qs.*}, and {@code clock.*} keys. */
    public static List<Preset> fullProfiles() {
        return FULL_PROFILES;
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
