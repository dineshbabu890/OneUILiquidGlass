package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;

import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import java.lang.reflect.Field;
import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

/**
 * Unlocked-shade refraction (debug.oulg.shaderefract, optics 27): the module tags a shade card with
 * profile 2 only when the compositor reports the material compiled (sr:1 in debug.oulg.sf.clear), on
 * the unlocked shade only, for an unscaled non-lens card of one reliable corner radius; the tone
 * tag is withheld once profile 2 means refraction, so no other surface refracts by accident.
 */
public class ShadeRefractRouteTest {
    private static final float[] PILL = {108, 108, 108, 108, 108, 108, 108, 108};

    private static Field field(Class<?> c, String name) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /**
     * A Tuning built from {@code config} alone. The constructor is used directly: Tuning.get() and
     * refresh() read SystemClock, which the plain JVM test runtime does not provide.
     */
    private static Tuning tuning(Map<String, String> config) throws Exception {
        Field current = field(ConfigClient.class, "current");
        Object previous = current.get(null);
        try {
            current.set(null, config);
            Constructor<Tuning> c = Tuning.class.getDeclaredConstructor();
            c.setAccessible(true);
            return c.newInstance();
        } finally {
            current.set(null, previous);
        }
    }

    private static Map<String, String> config(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    @Test public void compiledStateIsReadFromTheClearMarkerOnly() {
        assertTrue(Tuning.compiledShadeRefract("hu:0,kg:0,hl:0.300,kl:0.000,o:27,t:3,sr:1"));
        assertFalse(Tuning.compiledShadeRefract("hu:0,kg:0,hl:0.300,kl:0.000,o:27,t:3,sr:0"));
        assertFalse("a library before optics 26 has no sr field", Tuning.compiledShadeRefract("hu:0,kg:0,hl:0.300,kl:0.000,o:25,t:2"));
        assertFalse(Tuning.compiledShadeRefract("hu:0,kg:0"));
        assertFalse(Tuning.compiledShadeRefract(""));
        assertFalse(Tuning.compiledShadeRefract(null));
        assertFalse(Tuning.compiledShadeRefract("sr:10"));
        assertFalse("optics 26 ignores the strength channel", Tuning.compiledShadeRefract("hu:0,kg:0,hl:0.300,kl:0.000,o:26,t:2,sr:1"));
        assertFalse("sr without an optics field", Tuning.compiledShadeRefract("sr:1"));
        assertTrue(Tuning.compiledShadeRefract("o:28,sr:1"));
    }

    @Test public void offByDefaultAndTheRouteIsUnchanged() throws Exception {
        Tuning t = tuning(config("sfrefract", "1"));
        assertFalse(t.shadeRefract);
        assertEquals("automatic", 0, t.shadeRefractRadius);
        assertFalse(t.sfShadeRefract);
        assertEquals("off", SemBlurBridge.shadeRefractReason(t, false, false, true, false, PILL));
        assertEquals(-1, SemBlurBridge.toneProfile(t, false));
    }

    @Test public void requestedButNotCompiledKeepsTheUntaggedRegion() throws Exception {
        assertEquals("notCompiled", SemBlurBridge.shadeRefractReason(
                tuning(config("sfrefract", "1", "shaderefract", "1", "sf.clear", "hu:0,kg:0,hl:0.300,kl:0.000,o:25,t:2")),
                false, false, true, false, PILL));
        assertEquals("noCompositor", SemBlurBridge.shadeRefractReason(
                tuning(config("shaderefract", "1", "sf.clear", "hu:0,kg:0,o:27,t:3,sr:1")), false, false, true, false, PILL));
    }

    @Test public void onlyTheUnlockedShadeAdmitsIt() throws Exception {
        Tuning t = tuning(config("sfrefract", "1", "shaderefract", "1", "sf.clear", "hu:0,kg:0,o:27,t:3,sr:1"));
        {
            assertEquals("on", SemBlurBridge.shadeRefractReason(t, false, false, true, false, PILL));
            assertEquals("lens", SemBlurBridge.shadeRefractReason(t, true, false, true, false, PILL));
            assertEquals("keyguard", SemBlurBridge.shadeRefractReason(t, false, true, true, false, PILL));
            // The expanded locked shade reports keyguard=false (round 11): the surface flag excludes it.
            assertEquals("surface", SemBlurBridge.shadeRefractReason(t, false, false, false, false, PILL));
            assertEquals("scaled", SemBlurBridge.shadeRefractReason(t, false, false, true, true, PILL));
            assertEquals("shape", SemBlurBridge.shadeRefractReason(t, false, false, true, false,
                    new float[] {108, 108, 108, 108, 20, 20, 20, 20}));
            assertEquals("radius", SemBlurBridge.shadeRefractReason(t, false, false, true, false,
                    new float[] {40, 40, 40, 40, 40, 40, 40, 40}));
            assertEquals("radius", SemBlurBridge.shadeRefractReason(t, false, false, true, false,
                    new float[] {130, 130, 130, 130, 130, 130, 130, 130}));
        }
    }

    @Test public void aSamsungRegionThatCannotCarryTheTagKeepsItsBlur() {
        assertEquals("on", SemBlurBridge.samsungAdmission("on", true));
        assertEquals("untaggable", SemBlurBridge.samsungAdmission("on", false));
        assertEquals("surface", SemBlurBridge.samsungAdmission("surface", false));
        assertEquals("off", SemBlurBridge.samsungAdmission("off", true));
    }

    @Test public void theTagCarriesProfileTwoWithinItsBand() {
        float tag = SemBlurBridge.sfTag(108f, 1.0f, 2);
        float f = tag - (float) Math.floor(tag);
        assertTrue(tag <= 108f && tag > 106.8f);
        assertTrue(f > 0.04f && f < 0.21f);
    }

    @Test public void theToneTagIsWithheldOnceProfileTwoMeansRefraction() throws Exception {
        assertEquals(2, SemBlurBridge.toneProfile(tuning(config("sfrefract", "1", "shadetone", "1")), false));
        Tuning t = tuning(config("sfrefract", "1", "shadetone", "1", "sf.clear", "hu:0,kg:0,o:27,t:3,sr:1"));
        assertEquals(-1, SemBlurBridge.toneProfile(t, false));
        assertEquals(-1, SemBlurBridge.toneProfile(t, true));
    }

    @Test public void radiusStaysWhereRenderEngineDrawsOneBlurredTexture() throws Exception {
        assertEquals(10, tuning(config("shaderefractradius", "4")).shadeRefractRadius);
        assertEquals(40, tuning(config("shaderefractradius", "99")).shadeRefractRadius);
        assertEquals(0, tuning(config("shaderefractradius", "NaN")).shadeRefractRadius);
        assertEquals(0, tuning(config("shaderefractradius", "-3")).shadeRefractRadius);
        assertEquals(16, tuning(config("shaderefractradius", "16")).shadeRefractRadius);
    }

    @Test public void theFilterIsReadFromTheCompiledState() throws Exception {
        assertEquals(0, Tuning.compiledShadeFilter("hu:0,kg:0,hl:0.300,kl:0.000,o:28,t:3,sr:1,rf:0"));
        assertEquals(1, Tuning.compiledShadeFilter("hu:0,kg:0,hl:0.300,kl:0.000,o:28,t:3,sr:1,rf:1"));
        assertEquals("optics 27 has only the disc", 1, Tuning.compiledShadeFilter("hu:0,kg:0,o:27,t:3,sr:1"));
        assertEquals(1, Tuning.compiledShadeFilter(null));
        assertTrue(Tuning.compiledShadeRefract("hu:0,kg:0,o:28,t:3,sr:1,rf:0"));
    }

    @Test public void theRimIsReadFromTheCompiledState() {
        assertTrue(Tuning.compiledShadeRim("hu:0,kg:0,hl:0.300,kl:0.000,o:29,t:3,sr:1,rf:0,rm:1"));
        assertFalse(Tuning.compiledShadeRim("hu:0,kg:0,hl:0.300,kl:0.000,o:29,t:3,sr:1,rf:0,rm:0"));
        assertFalse("optics 28 has no rim", Tuning.compiledShadeRim("hu:0,kg:0,hl:0.300,kl:0.000,o:28,t:3,sr:1,rf:0"));
        assertFalse(Tuning.compiledShadeRim(null));
        assertFalse(Tuning.compiledShadeRim("rm:10"));
    }

    @Test public void theAutomaticRegionIsTheLeastOverThePanelsBlurOnTheNativePath() throws Exception {
        Tuning nat = tuning(config("sf.clear", "o:28,sr:1,rf:0"));
        assertEquals("not the panel's radius: the card blurs the panel's image again", 10, SemBlurBridge.shadeRegionRadius(nat, 40));
        assertEquals("never into the crossfade", 10, SemBlurBridge.shadeRegionRadius(nat, 6));
        assertEquals("no settled panel", 12, SemBlurBridge.shadeRegionRadius(nat, -1));
        Tuning disc = tuning(config("sf.clear", "o:28,sr:1,rf:1"));
        assertEquals(12, SemBlurBridge.shadeRegionRadius(disc, 40));
        Tuning fixed = tuning(config("sf.clear", "o:28,sr:1,rf:0", "shaderefractradius", "24"));
        assertEquals(24, SemBlurBridge.shadeRegionRadius(fixed, 40));
    }

    /** R5d: the R5c collection (panel 50, manual 20) is reported as a mismatch; automatic is 10 at any panel. */
    @Test public void theRadiiStateReportsTheR5cMismatch() throws Exception {
        Tuning manual = tuning(config("sf.clear", "o:29,sr:1,rf:0", "shaderefractradius", "20", "panelblurcap", "50"));
        assertEquals(20, SemBlurBridge.shadeRegionRadius(manual, 50));
        assertEquals("manual", SemBlurBridge.radiiState(manual, 20, 50));
        Tuning auto = tuning(config("sf.clear", "o:29,sr:1,rf:0", "panelblurcap", "50"));
        assertEquals(10, SemBlurBridge.shadeRegionRadius(auto, 50));
        assertEquals("automatic", SemBlurBridge.radiiState(auto, 10, 50));
        assertEquals("matched", SemBlurBridge.radiiState(auto, 46, 46));
        assertEquals("unsettled", SemBlurBridge.radiiState(auto, 12, -1));
        assertEquals("a manual value equal to the panel matches", "matched", SemBlurBridge.radiiState(manual, 20, 20));
        assertEquals("disc", SemBlurBridge.radiiState(tuning(config("sf.clear", "o:29,sr:1,rf:1")), 12, 50));
    }

    /**
     * PR 235 R5e: the R5d device ran the app's saved 20 px under a 50 px panel again. With the structure
     * operator compiled (st:1) and shadecardradius -1 the card takes the settled panel's radius whatever the saved manual value,
     * which stays saved and applies again without the operator; disc and an unsettled panel are unchanged.
     */
    @Test public void theStructureOperatorMatchesTheCardToThePanel() throws Exception {
        String st = "o:29,t:3,sr:1,rf:0,rm:1,st:1";
        Tuning saved20 = tuning(config("sf.clear", st, "shaderefractradius", "20", "panelblurcap", "50", "shadecardradius", "-1"));
        assertEquals(20, saved20.shadeRefractRadius);
        assertEquals(50, SemBlurBridge.shadeRegionRadius(saved20, 50));
        assertEquals("matched-structure", SemBlurBridge.radiiState(saved20, 50, 50));
        Tuning auto = tuning(config("sf.clear", st, "panelblurcap", "50", "shadecardradius", "-1"));
        assertEquals(50, SemBlurBridge.shadeRegionRadius(auto, 50));
        assertEquals("matched", SemBlurBridge.radiiState(auto, 50, 50));
        assertEquals("unsettled panel: the saved value", 20, SemBlurBridge.shadeRegionRadius(saved20, -1));
        Tuning noStruct = tuning(config("sf.clear", "o:29,t:3,sr:1,rf:0,rm:1,st:0", "shaderefractradius", "20"));
        assertEquals(20, SemBlurBridge.shadeRegionRadius(noStruct, 50));
        assertEquals("manual", SemBlurBridge.radiiState(noStruct, 20, 50));
        Tuning disc = tuning(config("sf.clear", "o:29,t:3,sr:1,rf:1,st:1", "shaderefractradius", "20"));
        assertEquals(20, SemBlurBridge.shadeRegionRadius(disc, 50));
    }

    /**
     * PR 236 follow-up: under the structure operator shadecardradius sets the card's own radius (the
     * card blurs the panel's image again); 10 is the default, -1 the matched rule. Without the operator or
     * on the disc it changes nothing. Out-of-range values are clamped to 10-60.
     */
    @Test public void theCardRadiusIsTheCardsOwnUnderTheStructureOperator() throws Exception {
        String st = "o:29,t:3,sr:1,rf:0,rm:1,st:1";
        Tuning def = tuning(config("sf.clear", st, "panelblurcap", "50"));
        assertEquals(10, def.shadeCardRadius);
        assertEquals(10, SemBlurBridge.shadeRegionRadius(def, 50));
        assertEquals(1.02, SemBlurBridge.cascadeSigmaRatio(50, 10), .005);
        Tuning ten = tuning(config("sf.clear", st, "panelblurcap", "50", "shadecardradius", "10", "shaderefractradius", "20"));
        assertEquals(10, SemBlurBridge.shadeRegionRadius(ten, 50));
        assertEquals("card", SemBlurBridge.radiiState(ten, 10, 50));
        assertEquals("unsettled panel: the saved manual value", 20, SemBlurBridge.shadeRegionRadius(ten, -1));
        Tuning same = tuning(config("sf.clear", st, "shadecardradius", "50"));
        assertEquals("matched", SemBlurBridge.radiiState(same, 50, 50));
        assertEquals(10, tuning(config("shadecardradius", "0")).shadeCardRadius);
        assertEquals(10, tuning(config("shadecardradius", "4")).shadeCardRadius);
        assertEquals(60, tuning(config("shadecardradius", "99")).shadeCardRadius);
        assertEquals(0, tuning(config("shadecardradius", "-1")).shadeCardRadius);
        assertEquals(0, tuning(config("shadecardradius", "NaN")).shadeCardRadius);
        Tuning noStruct = tuning(config("sf.clear", "o:29,t:3,sr:1,rf:0,rm:1,st:0", "shadecardradius", "30"));
        assertEquals(10, SemBlurBridge.shadeRegionRadius(noStruct, 50));
        Tuning disc = tuning(config("sf.clear", "o:29,t:3,sr:1,rf:1,st:1", "shadecardradius", "10"));
        assertEquals(SemBlurBridge.SHADE_DISC_REGION, SemBlurBridge.shadeRegionRadius(disc, 50));
    }

    /** A3's device fit: the card's region blurs the panel's image again (matched 1.41x, 10 px against 50 px ~1.02x). */
    @Test public void theCascadeRatioFollowsA3() {
        assertEquals(Math.sqrt(2), SemBlurBridge.cascadeSigmaRatio(50, 50), 1e-9);
        double ten = SemBlurBridge.cascadeSigmaRatio(50, 10);
        assertTrue(String.valueOf(ten), ten > 1.0 && ten < 1.03);
        assertTrue(Double.isNaN(SemBlurBridge.cascadeSigmaRatio(-1, 10)));
    }

    /**
     * PR 233 final round: with shaderefractdiag off the module never sends the diagnostic level, in any
     * panel state; the two levels it does send keep their fraction under 1/16-exact radii (fp16) and
     * stay under the shader's 0.7 split. A tag that a scaled region distorts is the compositor's to
     * refuse (refract.h compiles no diagnostic without debug.oulg.sf.srdiag=1, shade_field_check.py).
     */
    @Test public void theDiagnosticLevelIsNeverSentWithTheDiagnosticOff() throws Exception {
        Tuning off = tuning(config("shaderefractdiag", "0"));
        Tuning on = tuning(config("shaderefractdiag", "1"));
        for (boolean dimmed : new boolean[]{false, true}) {
            assertTrue(SemBlurBridge.shadeLevel(off, dimmed) != SemBlurBridge.SHADE_LEVEL_DIAG);
            assertEquals(SemBlurBridge.SHADE_LEVEL_DIAG, SemBlurBridge.shadeLevel(on, dimmed));
        }
        for (int level : new int[]{SemBlurBridge.SHADE_LEVEL_PLAIN, SemBlurBridge.SHADE_LEVEL_DIM}) {
            for (float r = 43f; r < 128f; r += 0.37f) {
                float tag = SemBlurBridge.shadeTag(r, level);
                float frac = tag - (float) Math.floor(tag);
                float s = (frac - 0.05f) / 0.15f;
                assertTrue(r + " " + level + " " + s, s < 0.7f);
                assertTrue(tag <= r && r - tag < 1f);
            }
        }
    }
}
