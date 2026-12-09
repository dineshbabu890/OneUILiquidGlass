package io.github.igorcv88.oneuiliquidglass.glass;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongToDoubleFunction;

import static org.junit.Assert.*;

/**
 * Final round of PR 233: the unlocked shade's in-session adaptation, replayed on the device's validated
 * configuration (dark theme, shadecap 0.55, shadelift 0.45, veilmax 0.25, stylelo 0.48, stylehi 0.62,
 * shadelightglass 0.05, shadedarkglass 0.14, shadebodylift 0.15, semalpha 0). Samples are taken on the
 * policy's own clock (nextSampleMs), with a 50 ms capture latency, as HeadsUpHooks schedules them.
 */
public final class ShadeAdaptationReplayTest {
    private static final float CAP = .55f, LIFT = .45f, MAX = .25f, LO = .48f, HI = .62f;
    private static final int LIGHT_GLASS = Math.round(255f * .05f) << 24 | 0xffffff;
    private static final int DARK_GLASS = MaterialMath.shadeDarkOpacity(0x1cffffff, .14f);
    private static final ShadePerceptualPolicy.Model MODEL =
            new ShadePerceptualPolicy.Model(true, 0x00ffffff, 0x14ffffff, CAP, LIFT, MAX, .15f);

    private static ShadePerceptualPolicy.Sample sample(long at, float v) {
        return new ShadePerceptualPolicy.Sample(at, v, Math.min(1f, v + .04f), v, v, v);
    }

    /** What the opening (and HeadsUpHooks.updateShadeGrid) proposes for a sample in a scene. */
    private static Material proposal(ShadePerceptualPolicy.Sample s, boolean scene) {
        Material m = VeilMath.material(s.mean(), scene, true, CAP, LIFT, MAX, LO, HI, LIGHT_GLASS, DARK_GLASS);
        return ShadePerceptualPolicy.initial(s, m, MODEL);
    }

    /** The other ink's material for a sample (ShadeTone.oppositeFor), without the style hysteresis. */
    private static Material opposite(ShadePerceptualPolicy.Sample s, Material current) {
        Material m = VeilMath.side(VeilMath.oppositeSide(current.swap, true), s.mean(), true, CAP, LIFT, MAX,
                LIGHT_GLASS, DARK_GLASS);
        return ShadePerceptualPolicy.initial(s, m, MODEL);
    }

    private record Change(long at, Material material, ShadePerceptualPolicy.Trace trace) {}

    private static final class Run {
        final ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        Material current;
        final List<Change> changes = new ArrayList<>();
        final List<ShadePerceptualPolicy.Trace> traces = new ArrayList<>();

        Run(float openLuma) { this(openLuma, null); }

        Run(float openLuma, Boolean scene) {
            ShadePerceptualPolicy.Sample s = sample(0, openLuma);
            current = proposal(s, VeilMath.classify(openLuma, scene, LO, HI));
            policy.start(s, current, MODEL);
        }

        /** Samples {@code luma(t)} from {@code from} to {@code to} ms on the policy's clock. */
        Run play(long from, long to, LongToDoubleFunction luma) {
            long t = from;
            while (t <= to) {
                ShadePerceptualPolicy.Sample s = sample(t, (float) luma.applyAsDouble(t));
                Material accepted = policy.offer(s, proposal(s, current.light), opposite(s, current), MODEL);
                traces.add(policy.lastTrace());
                if (accepted != null) {
                    ShadePerceptualPolicy.Trace trace = policy.lastTrace();
                    assertTrue(trace.describe(), trace.pendingMs() >= trace.confirmMs());
                    current = accepted;
                    changes.add(new Change(t, accepted, trace));
                }
                t += policy.nextSampleMs() + 50;
            }
            return this;
        }
    }

    private static float noise(long t, float amplitude) {
        return (float) (amplitude * Math.sin(t * 0.0137) * Math.cos(t * 0.0071));
    }

    @Test public void stableDarkBackdropNeverIntervenes() {
        Run r = new Run(.14f).play(900, 30_000, t -> .14f + noise(t, .004f));
        assertEquals("native", r.current.style());
        assertTrue(r.changes.isEmpty());
        for (ShadePerceptualPolicy.Trace trace : r.traces) assertEquals("hold", trace.decision());
    }

    @Test public void stableLightBackdropNeverIntervenes() {
        Run r = new Run(.64f).play(900, 30_000, t -> .64f + noise(t, .004f));
        assertEquals("light", r.current.style());
        assertTrue(r.changes.isEmpty());
    }

    @Test public void darkToLightWithTheShadeOpenSwapsInkWithinTheExtremeLatency() {
        Run r = new Run(.14f).play(900, 10_000, t -> t < 2_000 ? .14f : .64f);
        assertEquals(1, r.changes.size());
        Change c = r.changes.get(0);
        assertEquals("light", c.material.style());
        assertTrue("latency " + (c.at - 2_000), c.at - 2_000 <= 900 + ShadePerceptualPolicy.EXTREME_CONFIRM_MS + 200);
        assertEquals("worse", c.trace.reason());
    }

    @Test public void lightToDarkWithTheShadeOpenRestoresTheNativeInk() {
        Run r = new Run(.64f).play(900, 10_000, t -> t < 2_000 ? .64f : .07f);
        assertEquals(1, r.changes.size());
        assertEquals("native", r.changes.get(0).material.style());
        assertFalse("never a brighter veil over a dark backdrop", r.changes.get(0).material.swap);
    }

    /**
     * Device gen 94 (video 03_contrast.mp4, 1 frame per 200 ms): light 0.64 for 2.6 s, dark for 1.2 s,
     * light for 1.2 s, dark for 0.6 s, then light. Before this round the two-sample SAMPLE_MS
     * confirmation never fit inside a dark phase and dark ink stayed on the dark backdrop.
     */
    @Test public void generation94AlternationIsFollowedBothWays() {
        LongToDoubleFunction scene = t -> t < 2_600 ? .64f : t < 3_800 ? .07f : t < 5_000 ? .61f : t < 5_600 ? .07f : .61f;
        for (long phase = 0; phase < 900; phase += 75) {
            Run r = new Run(.64f).play(900 + phase, 8_000, scene);
            assertTrue("phase " + phase + ": " + r.changes.size(), r.changes.size() >= 2);
            assertEquals("native", r.changes.get(0).material.style());
            assertTrue(r.changes.get(0).at >= 2_600 && r.changes.get(0).at < 3_800);
            assertEquals("light", r.changes.get(1).material.style());
            assertTrue(r.changes.get(1).at >= 3_800);
            assertEquals("ends readable on the light backdrop", "light", r.current.style());
        }
    }

    @Test public void extremeSustainedChangeConfirmsFasterThanARelevantOne() {
        assertEquals(ShadePerceptualPolicy.SAMPLE_MS, ShadePerceptualPolicy.confirmMs(.05f));
        assertEquals(ShadePerceptualPolicy.SAMPLE_MS, ShadePerceptualPolicy.confirmMs(ShadePerceptualPolicy.PERSISTENT));
        assertEquals(ShadePerceptualPolicy.EXTREME_CONFIRM_MS, ShadePerceptualPolicy.confirmMs(.40f));
        long mid = ShadePerceptualPolicy.confirmMs(.085f);
        assertTrue(mid < ShadePerceptualPolicy.SAMPLE_MS && mid > ShadePerceptualPolicy.EXTREME_CONFIRM_MS);
        Run r = new Run(.64f).play(900, 6_000, t -> t < 2_000 ? .64f : .03f);
        ShadePerceptualPolicy.Trace accepted = r.changes.get(0).trace;
        assertEquals(ShadePerceptualPolicy.EXTREME_CONFIRM_MS, accepted.confirmMs());
        assertTrue(accepted.pendingMs() >= ShadePerceptualPolicy.EXTREME_CONFIRM_MS);
        assertTrue(r.changes.get(0).at - 2_000 <= 900 + 450);
    }

    @Test public void transientChangesWaitForConfirmation() {
        // Light glass over 0.64; a dark flash shorter than the extreme confirmation (300 ms) is seen,
        // waited on and dropped when the next sample is light again.
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        ShadePerceptualPolicy.Sample open = sample(0, .64f);
        Material light = proposal(open, true);
        policy.start(open, light, MODEL);
        ShadePerceptualPolicy.Sample flash = sample(900, .05f);
        assertNull(policy.offer(flash, proposal(flash, true), opposite(flash, light), MODEL));
        assertEquals("pending", policy.lastTrace().decision());
        assertEquals(ShadePerceptualPolicy.EXTREME_CONFIRM_MS, policy.nextSampleMs() * 3);
        ShadePerceptualPolicy.Sample flash2 = sample(1_100, .05f);
        assertNull(policy.offer(flash2, proposal(flash2, true), opposite(flash2, light), MODEL));
        ShadePerceptualPolicy.Sample back = sample(1_200, .64f);
        assertNull(policy.offer(back, proposal(back, true), opposite(back, light), MODEL));
        assertEquals("hold", policy.lastTrace().decision());
        assertEquals("cancelled", policy.lastTrace().confirm());
        assertFalse(policy.pending());
        // Repeated 250 ms flashes over 12 s never change the material.
        Run r = new Run(.64f).play(900, 12_000, t -> (t % 1_000) < 250 ? .05f : .64f);
        assertTrue(r.changes.isEmpty());
    }

    @Test public void relevantButLegibleChangeKeepsTheSampleInterval() {
        // Native ink opened over 0.50; the backdrop settles at 0.545: past RELEVANT, under PERSISTENT.
        Run r = new Run(.50f, false).play(900, 12_000, t -> t < 2_000 ? .50f : .545f);
        for (ShadePerceptualPolicy.Trace trace : r.traces)
            if ("pending".equals(trace.decision()) || "accept".equals(trace.decision()))
                assertEquals(trace.describe(), ShadePerceptualPolicy.SAMPLE_MS, trace.confirmMs());
        for (Change c : r.changes) assertTrue(c.trace.pendingMs() >= ShadePerceptualPolicy.SAMPLE_MS);
    }

    @Test public void oscillationsNearTheThresholdsNeverIntervene() {
        for (float centre : new float[]{LO, HI, CAP, LIFT}) {
            Run dark = new Run(centre - .02f).play(900, 30_000, t -> centre + ((t / 450) % 2 == 0 ? .008f : -.008f));
            Run light = new Run(centre + .02f).play(900, 30_000, t -> centre + ((t / 450) % 2 == 0 ? .008f : -.008f));
            assertTrue("centre " + centre + " " + dark.changes.size(), dark.changes.size() <= 1);
            assertTrue("centre " + centre + " " + light.changes.size(), light.changes.size() <= 1);
        }
    }

    @Test public void aCorrectionNoLongerNeededIsRemovedAfterItsConfirmation() {
        // Native ink over 0.60 opens with a black veil; the backdrop then darkens to 0.30 for good.
        Run r = new Run(.60f, false);
        int opened = r.current.veil >>> 24;
        assertTrue("opening veil " + opened, opened > ShadePerceptualPolicy.RELAX_VEIL_STEP);
        r.play(900, 12_000, t -> t < 2_000 ? .60f : .30f);
        assertEquals(1, r.changes.size());
        Change c = r.changes.get(0);
        assertEquals("relax", c.trace.reason());
        assertTrue(c.at - 2_000 >= ShadePerceptualPolicy.RELAX_CONFIRM_MS);
        assertEquals("native", c.material.style());
        assertTrue((c.material.veil >>> 24) < opened);
    }

    @Test public void aBriefDarkeningDoesNotRemoveTheCorrection() {
        Run r = new Run(.60f, false).play(900, 12_000, t -> (t / 1_000) % 2 == 0 ? .60f : .30f);
        assertTrue(r.changes.isEmpty());
    }

    @Test public void everyOfferedSampleIsTraced() {
        Run r = new Run(.64f).play(900, 5_000, t -> t < 2_000 ? .64f : .07f);
        for (ShadePerceptualPolicy.Trace trace : r.traces) {
            assertNotNull(trace);
            String line = trace.describe();
            for (String key : new String[]{"luma=", "p90=", "ref=", "deficit=", "baseline=", "decision=", "reason=", "confirm="})
                assertTrue(line, line.contains(key));
        }
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.start(sample(1_000, .5f), new Material(0, false, false), MODEL);
        assertNull(policy.offer(sample(900, .5f), new Material(0, false, false), MODEL));
        assertEquals("stale", policy.lastTrace().reason());
    }

    @Test public void idleCadenceStaysAtSampleMs() {
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.start(sample(0, .14f), new Material(0, false, false), MODEL);
        assertEquals(ShadePerceptualPolicy.SAMPLE_MS, policy.nextSampleMs());
        policy.offer(sample(900, .14f), new Material(0, false, false), MODEL);
        assertEquals(ShadePerceptualPolicy.SAMPLE_MS, policy.nextSampleMs());
        assertEquals(.01f, ShadePerceptualPolicy.DEAD_BAND, 0f);
        assertEquals(.03f, ShadePerceptualPolicy.RELEVANT, 0f);
        assertEquals(900L, ShadePerceptualPolicy.SAMPLE_MS);
    }
}
