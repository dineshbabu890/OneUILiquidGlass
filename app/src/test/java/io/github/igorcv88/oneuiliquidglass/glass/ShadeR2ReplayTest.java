package io.github.igorcv88.oneuiliquidglass.glass;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Round R2 of PR 235: the device's own samples (pr235_r2_policy.csv, SHADE_POLICY_SAMPLE of the
 * 09/12/2026 A/B run) replayed through the policy on the validated configuration (dark theme,
 * shadecap 0.55, shadelift 0.45, veilmax 0.25, stylelo 0.48, stylehi 0.62, shadelightglass 0.05,
 * shadebodylift 0.15). The samples carry mean and p90; the colour is taken as grey (the trace has
 * no RGB). Each generation opens on its first sample, as the device did.
 */
public final class ShadeR2ReplayTest {
    private static final float CAP = .55f, LIFT = .45f, MAX = .25f, LO = .48f, HI = .62f, GAIN = .15f;
    private static final int LIGHT_GLASS = Math.round(255f * .05f) << 24 | 0xffffff;
    private static final int DARK_GLASS = MaterialMath.shadeDarkOpacity(0x1cffffff, .14f);
    private static final ShadePerceptualPolicy.Model MODEL =
            new ShadePerceptualPolicy.Model(true, 0x00ffffff, 0x14ffffff, CAP, LIFT, MAX, GAIN);
    static final ShadePerceptualPolicy.Model MODEL_FOR_TESTS = MODEL;

    record Row(int generation, long captured, float luma, float p90, String decision) {
        ShadePerceptualPolicy.Sample sample() {
            return new ShadePerceptualPolicy.Sample(captured, luma, p90, luma, luma, luma);
        }
    }

    static List<Row> rows(int generation) throws Exception {
        List<Row> out = new ArrayList<>();
        try (InputStream in = ShadeR2ReplayTest.class.getClassLoader().getResourceAsStream("pr235_r2_policy.csv")) {
            assertNotNull("pr235_r2_policy.csv", in);
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith("#") || line.isBlank()) continue;
                String[] f = line.split(",");
                if (Integer.parseInt(f[0]) != generation) continue;
                out.add(new Row(generation, Long.parseLong(f[1]), Float.parseFloat(f[2]), Float.parseFloat(f[3]), f[4]));
            }
        }
        return out;
    }

    static Material proposal(ShadePerceptualPolicy.Sample s, Boolean scene) {
        boolean light = VeilMath.classify(s.mean(), scene, LO, HI);
        Material m = VeilMath.material(s.mean(), light, true, CAP, LIFT, MAX, LO, HI, LIGHT_GLASS, DARK_GLASS);
        return ShadePerceptualPolicy.initial(s, m, MODEL);
    }

    static Material opposite(ShadePerceptualPolicy.Sample s, Material current) {
        Material m = VeilMath.side(VeilMath.oppositeSide(current.swap, true), s.mean(), true, CAP, LIFT, MAX,
                LIGHT_GLASS, DARK_GLASS);
        return ShadePerceptualPolicy.initial(s, m, MODEL);
    }

    /** One replayed step: the weight drawn after the sample and the material in use. */
    record Step(Row row, float weight, Material material, boolean accepted, String optics) { }

    /** Replays {@code rows}; adapt: shadelightadapt (re-weigh on accept and track optics). */
    static List<Step> replay(List<Row> rows, boolean adapt) {
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.reweighOnRevision(adapt);
        policy.trackOptics(adapt);
        List<Step> out = new ArrayList<>();
        ShadePerceptualPolicy.Sample first = rows.get(0).sample();
        Material current = proposal(first, null);
        policy.start(first, current, MODEL);
        out.add(new Step(rows.get(0), policy.bodyWeight(), current, false, policy.opticsNote()));
        for (Row row : rows.subList(1, rows.size())) {
            ShadePerceptualPolicy.Sample s = row.sample();
            Material accepted = policy.offer(s, proposal(s, current.light), opposite(s, current), MODEL);
            if (accepted != null) current = accepted;
            out.add(new Step(row, policy.bodyWeight(), current, accepted != null, policy.opticsNote()));
        }
        return out;
    }

    private static float opening(Row row) { return BodyLift.adaptiveWeight(row.luma(), row.p90()); }

    /** Every sustained backdrop (two or more consecutive samples alike) ends at the weight an opening over it takes. */
    private static void assertConverges(List<Step> steps) {
        for (int i = 1; i < steps.size(); i++) {
            Step a = steps.get(i - 1), b = steps.get(i);
            boolean sustained = Math.abs(a.row().luma() - b.row().luma()) <= .01f
                    && Math.abs(a.row().p90() - b.row().p90()) <= .01f
                    && b.row().captured() - a.row().captured() >= ShadePerceptualPolicy.OPTICAL_CONFIRM_MS;
            if (!sustained) continue;
            float want = opening(b.row());
            assertFalse("gen " + b.row().generation() + " at " + b.row().captured() + ": weight " + b.weight()
                            + " for a backdrop whose opening weight is " + want,
                    ShadePerceptualPolicy.weightDiffers(want, b.weight()));
        }
    }

    @Test public void deviceGenerationsConvergeToTheOpeningWeightWhateverTheirHistory() throws Exception {
        for (int g : new int[] {91, 92, 95, 97, 99}) {
            List<Row> rows = rows(g);
            assertFalse("gen " + g, rows.isEmpty());
            assertConverges(replay(rows, true));
        }
    }

    /** Gen 92: the same 0.4902/0.5282 backdrop, reached from dark and from light, is lit alike. */
    @Test public void gen92SameBackdropOneOpticalHistory() throws Exception {
        List<Step> steps = replay(rows(92), true);
        List<Float> weights = new ArrayList<>();
        for (int i = 1; i < steps.size(); i++) {
            Step prev = steps.get(i - 1), s = steps.get(i);
            if (Math.abs(s.row().luma() - .4902f) < .002f && Math.abs(prev.row().luma() - .4902f) < .002f)
                weights.add(s.weight());
        }
        assertTrue("both visits replayed", weights.size() >= 4);
        float last = weights.get(weights.size() - 1);
        assertEquals(.553f, last, .05f);
        // The device kept 1.000 on the first visit and 0.035 on the second.
        boolean firstVisitConverged = false;
        for (float w : weights) if (Math.abs(w - .553f) < .05f) firstVisitConverged = true;
        assertTrue(firstVisitConverged);
    }

    /** Light 0.88 after a light accept at 0.67: zero lift on the very light backdrop (the device kept 0.035). */
    @Test public void gen92VeryLightBackdropTakesNoLift() throws Exception {
        List<Step> steps = replay(rows(92), true);
        Step lastVeryLight = null;
        for (Step s : steps) if (s.row().luma() > .85f) lastVeryLight = s;
        assertNotNull(lastVeryLight);
        assertEquals(0f, lastVeryLight.weight(), 1e-6f);
    }

    /** Polarity: the replay accepts the same four revisions the device did in gen 92, in the same direction. */
    @Test public void gen92PolarityRevisionsMatchTheDevice() throws Exception {
        List<Row> rows = rows(92);
        for (boolean adapt : new boolean[] {false, true}) {
            List<Step> steps = replay(rows, adapt);
            List<String> replayed = new ArrayList<>(), device = new ArrayList<>();
            for (Step s : steps) {
                if (s.accepted()) replayed.add(s.row().captured() + ":" + (s.material().swap ? "light" : "native"));
                if ("accept".equals(s.row().decision())) device.add(s.row().captured() + ":" + (s.row().luma() > .5f ? "light" : "native"));
            }
            assertEquals("adapt=" + adapt, device, replayed);
        }
    }

    /** The 0.51/0.47 oscillation of gen 92 changes neither the ink nor, beyond one tracked step, the light. */
    @Test public void gen92OscillationIsStable() throws Exception {
        List<Step> steps = replay(rows(92), true);
        int opticalChanges = 0;
        Material ink = null;
        for (Step s : steps) {
            long c = s.row().captured();
            if (c < 225534252L || c > 225537029L) continue;
            if (ink == null) ink = s.material();
            assertEquals("ink at " + c, ink.swap, s.material().swap);
            if (s.optics().startsWith("applied")) opticalChanges++;
        }
        assertTrue("optical changes " + opticalChanges, opticalChanges <= 1);
    }

    /** shadelightadapt=0 is the #233 path: the opening's weight for the whole session. */
    @Test public void adaptOffKeepsTheOpeningWeight() throws Exception {
        for (int g : new int[] {91, 92}) {
            List<Step> steps = replay(rows(g), false);
            float w = steps.get(0).weight();
            for (Step s : steps) assertEquals("gen " + g, w, s.weight(), 0f);
        }
    }
}
