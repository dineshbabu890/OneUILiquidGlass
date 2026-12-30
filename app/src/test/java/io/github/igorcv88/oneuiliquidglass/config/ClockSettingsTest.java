package io.github.igorcv88.oneuiliquidglass.config;

import static org.junit.Assert.*;

import android.content.Context;
import io.github.igorcv88.oneuiliquidglass.Config;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33)
public class ClockSettingsTest {
    @Test public void levelsAreValidatedPercentSteps() {
        assertEquals("120", ClockSettings.validate(ClockSettings.REFRACTION, " 120"));
        assertThrows(IllegalArgumentException.class, () -> ClockSettings.validate(ClockSettings.BLUR, "105"));
        assertThrows(IllegalArgumentException.class, () -> ClockSettings.validate(ClockSettings.LIGHT, "210"));
        assertThrows(IllegalArgumentException.class, () -> ClockSettings.validate("clock.other", "100"));
        assertEquals(1f, ClockSettings.factor(null), 0f);
        assertEquals(1.5f, ClockSettings.factor("150"), 0f);
        assertEquals(0f, ClockSettings.factor("0"), 0f);
        assertEquals(1f, ClockSettings.factor("garbage"), 0f);
    }

    @Test public void levelsReachTheSnapshotAndSurviveReplaceAndClear() {
        Context context = RuntimeEnvironment.getApplication();
        Config.open(context).edit().clear().commit();
        ConfigRepository repo = new ConfigRepository(context);
        repo.clockLevel(ClockSettings.REFRACTION, "150");
        repo.clockLevel(ClockSettings.BLUR, "50");
        assertEquals("150", repo.snapshotValues().overrides.get(ClockSettings.REFRACTION));
        assertEquals("50", repo.overrides().get(ClockSettings.BLUR));
        // Undo, styles and imports pass overrides back through replace(): clock keys must be accepted.
        Map<String, String> back = new HashMap<>(repo.overrides());
        back.put(ClockSettings.LIGHT, "70");
        repo.replace(back, false, null, ConfigRepository.Source.STYLE);
        // Passing through replace() folds the legacy levels into their physical parameters.
        Map<String, String> folded = repo.overrides();
        assertNull(folded.get(ClockSettings.LIGHT));
        assertNull(folded.get(ClockSettings.REFRACTION));
        assertEquals("0.70", folded.get(ClockSettings.INTENSITY));
        assertEquals("round 16: 150% of the 3 px default", "4.5", folded.get(ClockSettings.AMPLITUDE));
        assertEquals("round 16: 50% of the 10 px default", "5.0", folded.get(ClockSettings.BLUR_SIGMA));
        repo.replace(new HashMap<>(), true, null, ConfigRepository.Source.STYLE);
        assertNull(repo.overrides().get(ClockSettings.AMPLITUDE));
        // Corrupt storage never reaches SystemUI.
        Config.open(context).edit().putString(ClockSettings.BLUR, "333").commit();
        assertNull(repo.snapshotValues().overrides.get(ClockSettings.BLUR));
    }

    @Test public void physicalParametersAreExactAndCanonical() {
        assertEquals("5.0", ClockSettings.validate(ClockSettings.AMPLITUDE, "5"));
        assertEquals("7.3", ClockSettings.validate(ClockSettings.AMPLITUDE, " 7.30 "));
        assertEquals("0.045", ClockSettings.validate(ClockSettings.FRESNEL, ".045"));
        assertEquals("236", ClockSettings.validate(ClockSettings.ANGLE, "236"));
        assertThrows("off the step grid", IllegalArgumentException.class,
                () -> ClockSettings.validate(ClockSettings.AMPLITUDE, "5.05"));
        assertThrows("out of range", IllegalArgumentException.class,
                () -> ClockSettings.validate(ClockSettings.BEVEL_RATIO, "1.2"));
        assertThrows(IllegalArgumentException.class, () -> ClockSettings.validate(ClockSettings.IOR, "abc"));
        ClockSettings.Param ratio = ClockSettings.param(ClockSettings.BEVEL_RATIO);
        assertEquals(.30, ratio.snap(.304), 1e-9);
        assertEquals("round 16c: narrow step edge, flat body", .3, ratio.def(), 1e-9);
        assertEquals(1.0, ratio.snap(9), 1e-9);
        assertEquals("0.30", ratio.defaultText());
        for (ClockSettings.Param p : ClockSettings.params()) {
            assertEquals(p.key(), p.defaultText(), ClockSettings.validate(p.key(), p.defaultText()));
            assertTrue(p.key(), ClockSettings.GROUPS.contains(p.group()) || ClockSettings.GROUP_LAYOUT.equals(p.group()));
        }
    }

    @Test public void valuesFallBackToDefaultsAndLegacyLevels() {
        Map<String, String> stored = new HashMap<>();
        assertEquals(3.0, ClockSettings.value(ClockSettings.AMPLITUDE, stored::get), 1e-9);
        // An older backup with the round-6 levels: scales the default while the parameter is unset.
        stored.put(ClockSettings.REFRACTION, "150");
        stored.put(ClockSettings.BLUR, "50");
        assertEquals(4.5, ClockSettings.value(ClockSettings.AMPLITUDE, stored::get), 1e-6);
        assertEquals(5.0, ClockSettings.value(ClockSettings.BLUR_SIGMA, stored::get), 1e-6);
        stored.put(ClockSettings.AMPLITUDE, "3.2");
        assertEquals("explicit value wins", 3.2, ClockSettings.value(ClockSettings.AMPLITUDE, stored::get), 1e-9);
        stored.put(ClockSettings.IOR, "9");
        assertEquals("corrupt -> default", 1.5, ClockSettings.value(ClockSettings.IOR, stored::get), 1e-9);
    }

    /** Basic controls: percent of the default on the canonical parameter, custom values shown, not rewritten. */
    @Test public void simpleControlsEditTheCanonicalParameters() {
        assertEquals(java.util.List.of(ClockSettings.AMPLITUDE, ClockSettings.BLUR_SIGMA, ClockSettings.INTENSITY),
                ClockSettings.SIMPLE);
        for (String key : ClockSettings.SIMPLE) {
            ClockSettings.Param p = ClockSettings.param(key);
            assertEquals("100% is the default", p.defaultText(), ClockSettings.fromPercent(key, 100));
            assertEquals(100.0, ClockSettings.percent(key, p.def()), 1e-9);
            for (int pct = ClockSettings.SIMPLE_MIN; pct <= ClockSettings.SIMPLE_MAX; pct += ClockSettings.SIMPLE_STEP) {
                String v = ClockSettings.fromPercent(key, pct);
                assertEquals("valid canonical value", v, ClockSettings.validate(key, v));
                assertTrue(ClockSettings.onSimpleGrid(key, Double.parseDouble(v)));
            }
        }
        assertEquals("4.5", ClockSettings.fromPercent(ClockSettings.AMPLITUDE, 150));
        assertEquals("13.0", ClockSettings.fromPercent(ClockSettings.BLUR_SIGMA, 130));
        assertEquals("1.35", ClockSettings.fromPercent(ClockSettings.INTENSITY, 135));
        // 125% of the 10 px blur (round 16 default) writes 12.5; 130% writes 13.0.
        assertEquals(Integer.valueOf(125), ClockSettings.simplePercent(ClockSettings.BLUR_SIGMA, 12.5));
        // An advanced value no slider step writes is custom: 12.6 = 126%.
        assertNull(ClockSettings.simplePercent(ClockSettings.BLUR_SIGMA, 12.6));
        assertEquals(126.0, ClockSettings.percent(ClockSettings.BLUR_SIGMA, 12.6), 1e-9);
        // Beyond 200% (advanced range up to 20 px) is also custom.
        assertFalse(ClockSettings.onSimpleGrid(ClockSettings.AMPLITUDE, 17.0));
    }

    @Test public void storedLegacyLevelsMigrateOnceWithTheSameResolvedValue() {
        Context context = RuntimeEnvironment.getApplication();
        Config.open(context).edit().clear().commit();
        ConfigRepository repo = new ConfigRepository(context);
        Config.open(context).edit().putString(ClockSettings.REFRACTION, "150").putString(ClockSettings.BLUR, "50")
                .putString(ClockSettings.LIGHT, "70").putString(ClockSettings.BLUR_SIGMA, "3.0").commit();
        Map<String, Double> before = ClockSettings.values(k -> Config.open(context).getString(k, null));
        assertTrue(repo.migrateClockLegacy());
        Map<String, Double> after = ClockSettings.values(k -> Config.open(context).getString(k, null));
        for (String k : before.keySet())
            assertEquals("SystemUI sees the same material: " + k, before.get(k), after.get(k), 1e-6);
        for (String legacy : ClockSettings.LEGACY) assertFalse(legacy, Config.open(context).contains(legacy));
        assertEquals("explicit physical value kept", "3.0", Config.open(context).getString(ClockSettings.BLUR_SIGMA, null));
        assertEquals("4.5", Config.open(context).getString(ClockSettings.AMPLITUDE, null));
        assertFalse("idempotent", repo.migrateClockLegacy());
    }

    @Test public void simpleEditAndResetAreAtomicUndoSteps() {
        Context context = RuntimeEnvironment.getApplication();
        Config.open(context).edit().clear().commit();
        ConfigRepository repo = new ConfigRepository(context);
        repo.clockLevel(ClockSettings.AMPLITUDE, ClockSettings.fromPercent(ClockSettings.AMPLITUDE, 160));
        repo.clockLevel(ClockSettings.INTENSITY, ClockSettings.fromPercent(ClockSettings.INTENSITY, 50));
        Map<String, String> defaults = new HashMap<>();
        for (String k : ClockSettings.SIMPLE) defaults.put(k, ClockSettings.param(k).defaultText());
        repo.clockValues(defaults);
        assertEquals("3.0", repo.overrides().get(ClockSettings.AMPLITUDE));
        assertTrue(repo.undo());
        assertEquals("one undo restores both edits", "4.8", repo.overrides().get(ClockSettings.AMPLITUDE));
        assertEquals("0.50", repo.overrides().get(ClockSettings.INTENSITY));
    }

    @Test public void parametersReachTheSnapshotAsOneUndoStep() {
        Context context = RuntimeEnvironment.getApplication();
        Config.open(context).edit().clear().commit();
        ConfigRepository repo = new ConfigRepository(context);
        repo.clockLevel(ClockSettings.AMPLITUDE, "6.4");
        Map<String, String> group = new HashMap<>();
        group.put(ClockSettings.RIM_KEY, "0.25");
        group.put(ClockSettings.ANGLE, "200");
        repo.clockValues(group);
        Map<String, String> published = repo.snapshotValues().overrides;
        assertEquals("6.4", published.get(ClockSettings.AMPLITUDE));
        assertEquals("0.25", published.get(ClockSettings.RIM_KEY));
        assertEquals("200", published.get(ClockSettings.ANGLE));
        Config.open(context).edit().putString(ClockSettings.RIM_WIDTH, "99").commit();
        assertNull("corrupt storage never reaches SystemUI", repo.snapshotValues().overrides.get(ClockSettings.RIM_WIDTH));
    }

    /**
     * R22: R21 changed the contour defaults, yet the device kept 0.60/0.60/1.20: an earlier
     * "Restore" had written the old defaults as values. Exactly those are offered for migration;
     * a value the owner chose is not.
     */
    @Test public void onlyFormerContourDefaultsAreOfferedForMigration() {
        Map<String, String> stored = new HashMap<>();
        stored.put(ClockSettings.RIM_KEY, "0.60");
        stored.put(ClockSettings.INNER, "0.6");
        stored.put(ClockSettings.RIM_WIDTH, "1.5");
        stored.put(ClockSettings.INTENSITY, "1.00");
        assertEquals(java.util.List.of(ClockSettings.RIM_KEY, ClockSettings.INNER), ClockSettings.formerDefaults(stored::get));
        assertTrue(ClockSettings.formerDefaults(k -> null).isEmpty());
        assertEquals(.45, ClockSettings.value(ClockSettings.RIM_KEY, k -> null), 1e-9);
    }

    /** R22: restoring removes the stored value, so later default changes reach SystemUI. */
    @Test public void unsetLetsTheCodeDefaultApply() {
        Context c = RuntimeEnvironment.getApplication();
        ConfigRepository repo = new ConfigRepository(c);
        repo.clockValues(Map.of(ClockSettings.RIM_KEY, "0.60"));
        assertEquals("0.60", repo.preferences().getString(ClockSettings.RIM_KEY, null));
        long before = repo.generation();
        repo.clockUnset(java.util.List.of(ClockSettings.RIM_KEY));
        assertFalse(repo.preferences().contains(ClockSettings.RIM_KEY));
        assertTrue(repo.generation() > before);
    }

    @Test public void landscapeExperimentAloneDoesNotRequireFullConfigurationDispatch() {
        String key = ClockSettings.LANDSCAPE_EXPERIMENT;
        assertEquals("0", ClockSettings.param(key).defaultText());
        assertEquals("3", ClockSettings.validate(key, "3"));
        assertEquals("4", ClockSettings.validate(key, "4"));
        assertEquals("5", ClockSettings.validate(key, "5"));
        assertThrows(IllegalArgumentException.class, () -> ClockSettings.validate(key, "6"));
        Map<String, String> before = Map.of("enabled", "1", "generation", "5", key, "0");
        Map<String, String> after = Map.of("enabled", "1", "generation", "6", key, "1");
        assertTrue(ConfigClient.landscapeOnly(before, after));
        assertFalse(ConfigClient.landscapeOnly(before, Map.of("enabled", "0", "generation", "6", key, "1")));
        assertFalse(ConfigClient.landscapeOnly(before, Map.of("enabled", "1", "generation", "6", key, "0")));
        assertFalse(ConfigClient.landscapeOnly(before, Map.of("enabled", "1", "generation", "6", key, "1",
                ClockSettings.DEPTH_EXPANSION, "50")));
    }

    @org.junit.Test public void aRepeatedReadFollowsEveryChangeOfTheText() {
        String key = ClockSettings.CLOCK_TOP;
        double unset = ClockSettings.value(key, k -> null);
        String a = ClockSettings.validate(key, "10"), b = ClockSettings.validate(key, "20");
        for (int round = 0; round < 2; round++) {
            for (String raw : new String[] {a, a, b, a}) org.junit.Assert.assertEquals(
                    Double.parseDouble(raw), ClockSettings.value(key, k -> k.equals(key) ? raw : null), 0);
            for (int i = 0; i < 2; i++) org.junit.Assert.assertEquals(unset, ClockSettings.value(key, k -> k.equals(key) ? "broken" : null), 0);
            org.junit.Assert.assertEquals(unset, ClockSettings.value(key, k -> null), 0);
        }
    }
}
