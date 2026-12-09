package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;

import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

/**
 * Stage A2 (PR #233) regressions on the physical values of the first round (OULG_SHADE_REFRACT_A,
 * 08/12): the admission's order and its continuity under scale, the strength channel's three levels
 * through an fp16 radius, the panel state that gates the card, the provisional body weight
 * (heldPalette then grid) and the legibility policy's relevance.
 */
public class ShadeRefractA2Test {
    /** The device's shade card: 1340 x 216 px, corner radius 108 (a pill). */
    private static final float[] PILL = {108, 108, 108, 108, 108, 108, 108, 108};
    private static final int SHORT = 216;

    private static Tuning tuning(String... kv) throws Exception {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        Field current = ConfigClient.class.getDeclaredField("current");
        current.setAccessible(true);
        Object previous = current.get(null);
        try {
            current.set(null, m);
            Constructor<Tuning> c = Tuning.class.getDeclaredConstructor();
            c.setAccessible(true);
            return c.newInstance();
        } finally {
            current.set(null, previous);
        }
    }

    private static Tuning on(String... extra) throws Exception {
        String[] base = {"sfrefract", "1", "shaderefract", "1", "sf.clear", "hu:0,kg:0,hl:0.300,kl:0.000,o:27,t:3,sr:1"};
        String[] all = new String[base.length + extra.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(extra, 0, all, base.length, extra.length);
        return tuning(all);
    }

    private static String reason(Tuning t, boolean pending, boolean settled, float scale) {
        return SemBlurBridge.shadeRefractReason(t, false, false, true, pending, settled, false,
                BackgroundBlurBridge.tagCap(SHORT, scale), PILL);
    }

    // --- Admission and continuity -------------------------------------------------------------

    @Test public void anOpeningRowWaitsForItsScaleAndForThePanel() throws Exception {
        Tuning t = on();
        // A1: the row's first frame was admitted at s = 0.73 before setScaled ran (on, scaled, on).
        assertEquals("pending", reason(t, true, true, 0.73f));
        // The panel's blur ramps 1 -> 40 px over ~80 ms: the card shows the panel until it settles.
        assertEquals("panel", reason(t, false, false, 1f));
        assertEquals("on", reason(t, false, true, 1f));
        // Protected surfaces precede both.
        assertEquals("lens", SemBlurBridge.shadeRefractReason(t, true, false, true, true, false, false, Float.POSITIVE_INFINITY, PILL));
        assertEquals("keyguard", SemBlurBridge.shadeRefractReason(t, false, true, true, true, false, false, Float.POSITIVE_INFINITY, PILL));
        assertEquals("surface", SemBlurBridge.shadeRefractReason(t, false, false, false, true, false, false, Float.POSITIVE_INFINITY, PILL));
    }

    @Test public void aScaledPillKeepsItsTagOnARadiusThatFitsTheScaledRectangle() throws Exception {
        Tuning t = on();
        // The opening's and the collapse's scales: the tag rides on min(108, cap) and stays decodable.
        for (float s = 0.40f; s <= 1.0001f; s += 0.01f) {
            float cap = BackgroundBlurBridge.tagCap(SHORT, s);
            assertEquals("scale " + s, "on", reason(t, false, true, s));
            float r = Math.min(108f, cap);
            for (int level = 0; level < 3; level++) {
                float tag = SemBlurBridge.shadeTag(r, level);
                assertTrue("tag inside the scaled rectangle at " + s, tag <= r && tag <= Math.floor(SHORT * Math.min(1f, s)) * 0.5f);
                assertTrue("above the decoder's floor at " + s, tag > 42f);
                assertEquals("level survives fp16 at " + s, level, decodeLevel(fp16(tag)));
                assertEquals("level survives highp at " + s, level, decodeLevel(tag));
            }
        }
        // Only a scale that leaves no radius above the 42 px floor gives the tag up.
        assertEquals("scaled", reason(t, false, true, 0.39f));
    }

    @Test public void theSamsungPathStillUntagsOnMotion() throws Exception {
        Tuning t = on();
        assertEquals("scaled", SemBlurBridge.shadeRefractReason(t, false, false, true, false, true, true, Float.POSITIVE_INFINITY, PILL));
    }

    // --- Strength channel ---------------------------------------------------------------------

    @Test public void theLevelFollowsThePanelDimAndTheDiagnosticSwitch() throws Exception {
        Tuning t = on();
        assertEquals(SemBlurBridge.SHADE_LEVEL_PLAIN, SemBlurBridge.shadeLevel(t, false));
        assertEquals(SemBlurBridge.SHADE_LEVEL_DIM, SemBlurBridge.shadeLevel(t, true));
        Tuning diag = on("shaderefractdiag", "1");
        assertTrue(diag.shadeRefractDiag);
        assertEquals(SemBlurBridge.SHADE_LEVEL_DIAG, SemBlurBridge.shadeLevel(diag, false));
        assertEquals(SemBlurBridge.SHADE_LEVEL_DIAG, SemBlurBridge.shadeLevel(diag, true));
        assertFalse(on().shadeRefractDiag);
    }

    @Test public void theDeviceRadiusCarriesEachLevelExactly() {
        // 108 px: floor 108 + fraction is above r, so the tag is 107 + fraction.
        assertEquals(107.0625f, SemBlurBridge.shadeTag(108f, 0), 0f);
        assertEquals(107.125f, SemBlurBridge.shadeTag(108f, 1), 0f);
        assertEquals(107.1875f, SemBlurBridge.shadeTag(108f, 2), 0f);
        for (int level = 0; level < 3; level++) {
            float tag = SemBlurBridge.shadeTag(108f, level);
            assertEquals(tag, fp16(tag), 0f);
        }
        // Radii the decoder ignores stay untagged.
        assertEquals(40f, SemBlurBridge.shadeTag(40f, 1), 0f);
    }

    /** The vertex shader's profile-2 decode: band [0.04, 0.21], s = (f - 0.05) / 0.15, splits 0.3 / 0.7. */
    private static int decodeLevel(float radius) {
        float f = radius - (float) Math.floor(radius);
        if (f < 0.04f || f > 0.21f) return -1;
        float s = Math.max(0f, Math.min(1f, (f - 0.05f) / 0.15f));
        float k = 0.1f + 1.1f * s;
        float sk = Math.max(0f, Math.min(1f, (k - 0.1f) / 1.1f));
        return sk >= 0.7f ? 2 : sk >= 0.3f ? 1 : 0;
    }

    /** Round to the nearest IEEE half (normal range), as an fp16 radius uniform holds it. */
    private static float fp16(float v) {
        int e = Math.getExponent(v);
        float ulp = (float) Math.scalb(1.0, e - 10);
        return Math.round(v / ulp) * ulp;
    }

    // --- Panel state ----------------------------------------------------------------------------

    @Test public void thePanelSettlesNearItsCapOrOnceStill() {
        ShadePanelState p = new ShadePanelState();
        // Opening ramp of A1: 1 -> 40 px in ~80 ms under panelblurcap 40, dimmed (0x14000000).
        int[] ramp = {1, 6, 14, 24, 33, 38, 40};
        long t = 1000;
        for (int r : ramp) {
            p.update(r, 40, 0.08f, true, t);
            assertEquals("radius " + r, r >= 36, p.settled());
            t += 13;
        }
        assertTrue(p.dimmed());
        assertEquals(0.08f, p.dimAlpha(), 0f);
        // Collapse 40 -> 0: unsettled at the first step down past 36.
        p.update(35, 40, 0.08f, true, t);
        assertFalse(p.settled());
        // A firmware whose own radius stays under the cap settles once still.
        ShadePanelState q = new ShadePanelState();
        q.update(30, 40, 0f, true, 0);
        assertFalse(q.settled());
        assertTrue(q.pending());
        assertFalse(q.poll(ShadePanelState.STABLE_MS - 1));
        assertTrue(q.poll(ShadePanelState.STABLE_MS));
        assertTrue(q.settled());
        assertFalse(q.dimmed());
        // Not the expanded unlocked shade: nothing to match.
        ShadePanelState r = new ShadePanelState();
        r.update(40, 40, 0.08f, false, 0);
        assertFalse(r.settled());
        assertFalse(r.dimmed());
    }

    @Test public void theDimFollowsTheAppliedColourOnly() {
        // A1: appliedColor 14000000 over bright backdrops, 0 over dynamic and dark ones.
        ShadePanelState p = new ShadePanelState();
        int g = p.generation();
        assertTrue(p.update(40, 40, 0.08f, true, 0));
        assertTrue(p.dimmed());
        assertTrue(p.generation() != g);
        g = p.generation();
        assertTrue(p.update(40, 40, 0f, true, 10));
        assertFalse(p.dimmed());
        assertEquals(0f, p.dimAlpha(), 0f);
        assertTrue(p.generation() != g);
        g = p.generation();
        assertFalse("nothing changed: no rebuild", p.update(40, 40, 0f, true, 20));
        assertEquals(g, p.generation());
    }

    @Test public void theCardGainMatchesThePanelDimOnlyWhenDimmed() throws Exception {
        // The compositor applies 1 - srdim only at level 1; srdim's default equals paneldim's.
        Tuning t = on();
        assertEquals(t.panelDim, t.sfShadeDim, 0f);
        int plain = decodeLevel(SemBlurBridge.shadeTag(108f, SemBlurBridge.shadeLevel(t, false)));
        int dim = decodeLevel(SemBlurBridge.shadeTag(108f, SemBlurBridge.shadeLevel(t, true)));
        assertEquals(0, plain);
        assertEquals(1, dim);
    }

    // --- Body lift: heldPalette then grid --------------------------------------------------------

    @Test public void generation13ProvisionalWeightNoLongerJumpsToTheWholeLift() {
        // Held palette: whole mean 0.786, p90 0.885, swapped light glass. The legacy weight gave it the
        // whole lift (weight 1.0, lift 0.10); the policy's definitive weight 25 ms later was 0.
        float mean = 0.786f, p90 = 0.885f;
        assertEquals(1f, BodyLift.weightFor(mean, p90, true), 0f);
        float definitive = BodyLift.adaptiveWeight(mean, p90);
        assertEquals(0f, definitive, 0f);
        assertEquals(definitive, BodyLift.provisionalWeight(mean, p90), 0f);
        // Without the held p90 (a palette from before A2): no lift rather than a guess.
        assertEquals(0f, BodyLift.provisionalWeight(mean, Float.NaN), 0f);
    }

    @Test public void generation15ProvisionalWeightStaysNearTheDefinitiveOne() {
        // Held from generation 14's last commit: mean 0.428, p90 0.683. A1 read it on the mean alone
        // (0.803), then the grid's definitive weight was 0.320 (mean 0.461, p90 0.699).
        assertEquals(0.803f, BodyLift.adaptiveWeight(0.428f, Float.NaN), 0.002f);
        float definitive = BodyLift.adaptiveWeight(0.461f, 0.699f);
        assertEquals(0.320f, definitive, 0.002f);
        float provisional = BodyLift.provisionalWeight(0.428f, 0.683f);
        assertEquals(0.40f, provisional, 0.01f);
        // Lift difference at shadebodylift 0.10: under 0.01, and eased (BodyRamp), not stepped.
        assertTrue(Math.abs(provisional - definitive) * 0.10f < 0.01f);
        assertTrue(Math.abs(0.803f - definitive) > 4f * Math.abs(provisional - definitive));
    }

    @Test public void aLiftThatFallsToZeroEasesInsteadOfVanishing() {
        BodyRamp r = new BodyRamp();
        float[] back = {0.765f, 0.789f, 0.818f};
        assertEquals(0f, r.set(true, back, 0.10f, 0.885f, true, true, 1000), 0f);
        assertTrue(BodyRamp.known(true, 0f, r.known()));
        float ms = r.set(BodyRamp.known(true, 0f, r.known()), back, 0f, 0.885f, true, true, 1025);
        assertEquals(BodyRamp.OPENING_MS, ms, 0f);
        float mid = r.lift(1025 + (long) (BodyRamp.OPENING_MS / 2));
        assertTrue(mid > 0f && mid < 0.10f);
        assertEquals(0f, r.lift(1025 + (long) BodyRamp.OPENING_MS), 0f);
        // An unmeasured card (native) still drops at once; a lift 0 never starts a ramp.
        assertFalse(BodyRamp.known(false, 0.1f, true));
        assertFalse(BodyRamp.known(true, 0f, false));
    }

    // --- Legibility policy ----------------------------------------------------------------------

    /**
     * The device's light-ink model in the dynamic round (shadeModel): Samsung's dark tint at semalpha 0,
     * GlassSpec.shadeDarkFill 0x14ffffff, shadecap 0.55, shadelift 0.45, veilmax 0.25, shadebodylift 0.10.
     */
    private static final ShadePerceptualPolicy.Model DEVICE =
            new ShadePerceptualPolicy.Model(true, 0x00ffffff, 0x14ffffff, .55f, .45f, .25f, .10f);
    private static final Material NATIVE = new Material(0, false, false);
    private static final Material LIGHT = new Material(0x33ffffff, true, true);

    private static ShadePerceptualPolicy.Sample s(long at, float mean, float p90, float r, float g, float b) {
        return new ShadePerceptualPolicy.Sample(at, mean, p90, r, g, b);
    }

    @Test public void generation14DarkeningBackdropIsNotALegibilityRepair() {
        ShadePerceptualPolicy.Sample first = s(0, .459f, .703f, .477f, .457f, .421f);
        ShadePerceptualPolicy.Sample darker = s(0, .428f, .683f, .446f, .426f, .394f);
        float before = ShadePerceptualPolicy.deficit(first, NATIVE, DEVICE, BodyLift.adaptiveWeight(first.mean(), first.bright()));
        float after = ShadePerceptualPolicy.deficit(darker, NATIVE, DEVICE, BodyLift.adaptiveWeight(first.mean(), first.bright()));
        assertTrue("the darker backdrop lowers the deficit", after < before);
        // Predicted body luma 0.614 -> 0.590 against shadecap 0.55: deficit 0.064 -> 0.040.
        assertEquals(0.064f, before, 0.002f);
        assertEquals(0.040f, after, 0.002f);
        // A1's controller (no baseline) repaired it.
        assertNotNull(replay(null, first, darker));
        // A2: the deficit the opening was accepted with is the baseline.
        assertNull(replay(DEVICE, first, darker));
    }

    @Test public void generation15MarginalChangeIsNotALegibilityRepair() {
        ShadePerceptualPolicy.Sample first = s(0, .461f, .699f, .489f, .457f, .423f);
        ShadePerceptualPolicy.Sample next = s(0, .450f, .698f, .469f, .448f, .414f);
        assertNotNull(replay(null, first, next));
        assertNull(replay(DEVICE, first, next));
    }

    @Test public void aRelevantWorseningStillRepairs() {
        ShadePerceptualPolicy.Sample first = s(0, .459f, .703f, .477f, .457f, .421f);
        ShadePerceptualPolicy.Sample brighter = s(0, .62f, .86f, .64f, .62f, .58f);
        Material repaired = replay(DEVICE, first, brighter);
        assertNotNull(repaired);
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.start(first, NATIVE, DEVICE);
        float w = policy.bodyWeight();
        assertTrue(ShadePerceptualPolicy.deficit(brighter, repaired, DEVICE, w)
                < ShadePerceptualPolicy.deficit(brighter, NATIVE, DEVICE, w));
    }

    @Test public void theBaselineIsTheStartingDeficitAndNeverNegative() {
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        ShadePerceptualPolicy.Sample dark = s(0, .05f, .08f, .05f, .05f, .05f);
        policy.start(dark, NATIVE, DEVICE);
        assertEquals(0f, policy.baseline(), 0f);
        ShadePerceptualPolicy.Sample first = s(0, .459f, .703f, .477f, .457f, .421f);
        policy.start(first, NATIVE, DEVICE);
        assertEquals(Math.max(0f, ShadePerceptualPolicy.deficit(first, NATIVE, DEVICE, policy.bodyWeight())), policy.baseline(), 0f);
    }

    /** The A1 cadence: start, then the next sample every 900 ms for four offers. */
    private static Material replay(ShadePerceptualPolicy.Model startModel, ShadePerceptualPolicy.Sample first,
                                   ShadePerceptualPolicy.Sample next) {
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.start(first, NATIVE, startModel);
        Material accepted = null;
        for (int i = 1; i <= 4 && accepted == null; i++) {
            ShadePerceptualPolicy.Sample at = s(i * 900L, next.mean(), next.bright(), next.r(), next.g(), next.b());
            accepted = policy.offer(at, LIGHT, DEVICE);
        }
        return accepted;
    }
}
