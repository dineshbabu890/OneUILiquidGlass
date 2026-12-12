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
 * Round R3 of PR 235, contrast choice at intermediate luminance: generation 5 of the R2 run
 * (pr235_r3_gen5.csv) replayed on the validated configuration (ShadeR2ReplayTest's model). The same
 * 0.49/0.55 backdrop was reached from a dark one (the device kept white ink, deficit +0.007, at its
 * limit) and from a light one (dark ink, margin 0.108). Rows are the collector's selection; between two
 * rows the backdrop is held and re-offered every 250 ms (the shade's idle cadence), a reconstruction.
 */
public final class ShadeR3ContrastReplayTest {
    private static final ShadePerceptualPolicy.Model MODEL = ShadeR2ReplayTest.MODEL_FOR_TESTS;

    record Row(long captured, float luma, float p90, String decision) {
        ShadePerceptualPolicy.Sample sample(long at) {
            return new ShadePerceptualPolicy.Sample(at, luma, p90, luma, luma, luma);
        }
    }

    record Step(long at, Row row, Material material, boolean accepted, String reason) { }

    static List<Row> rows() throws Exception {
        List<Row> out = new ArrayList<>();
        try (InputStream in = ShadeR3ContrastReplayTest.class.getClassLoader().getResourceAsStream("pr235_r3_gen5.csv")) {
            assertNotNull("pr235_r3_gen5.csv", in);
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith("#") || line.isBlank()) continue;
                String[] f = line.split(",");
                out.add(new Row(Long.parseLong(f[0]), Float.parseFloat(f[1]), Float.parseFloat(f[2]), f[3]));
            }
        }
        return out;
    }

    /** The device's opening material of gen 5 (from=native/0 on its first logged sample). */
    private static Material nativeInk(ShadePerceptualPolicy.Sample s) {
        Material light = ShadeR2ReplayTest.proposal(s, null);
        return light.swap ? ShadeR2ReplayTest.opposite(s, light) : light;
    }

    static List<Step> replay(List<Row> rows, boolean prefer) {
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.reweighOnRevision(true);
        policy.trackOptics(true);
        policy.preferInk(prefer);
        ShadePerceptualPolicy.Sample first = rows.get(0).sample(rows.get(0).captured() - 400);
        Material current = nativeInk(first);
        policy.start(first, current, MODEL);
        List<Step> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            long end = i + 1 < rows.size() ? rows.get(i + 1).captured() : row.captured() + 3000;
            for (long at = row.captured(); at < end; at += 250) {
                ShadePerceptualPolicy.Sample s = row.sample(at);
                Material accepted = policy.offer(s, ShadeR2ReplayTest.proposal(s, current.light),
                        ShadeR2ReplayTest.opposite(s, current), MODEL);
                if (accepted != null) current = accepted;
                ShadePerceptualPolicy.Trace t = policy.lastTrace();
                out.add(new Step(at, row, current, accepted != null, t == null ? "" : t.reason()));
            }
        }
        return out;
    }

    private static Material inkAtEndOfVisit(List<Step> steps, long rowCaptured) {
        Material m = null;
        for (Step s : steps) if (s.row().captured() == rowCaptured) m = s.material();
        assertNotNull(m);
        return m;
    }

    private static final long FROM_DARK = 229193668L, FROM_LIGHT = 229217599L;

    /** prefer off is R2: the polarity at 0.49 depends on the history, as on the device. */
    @Test public void withoutPreferenceThePolarityFollowsTheHistory() throws Exception {
        List<Step> steps = replay(rows(), false);
        assertFalse("white ink kept arriving from dark", inkAtEndOfVisit(steps, FROM_DARK).swap);
        assertTrue("dark ink kept arriving from light", inkAtEndOfVisit(steps, FROM_LIGHT).swap);
    }

    /** prefer on: both visits of the 0.49 backdrop end on the ink with the margin, whatever the history. */
    @Test public void withPreferenceBothVisitsEndOnTheLegibleInk() throws Exception {
        List<Step> steps = replay(rows(), true);
        Material fromDark = inkAtEndOfVisit(steps, FROM_DARK), fromLight = inkAtEndOfVisit(steps, FROM_LIGHT);
        assertEquals(fromLight.swap, fromDark.swap);
        assertTrue(fromDark.swap);
        // The change is the preference, confirmed over the persistent confirmation (not before 900 ms).
        long acceptedAt = -1;
        for (Step s : steps) if (s.row().captured() == FROM_DARK && s.accepted()) acceptedAt = s.at();
        assertTrue("accepted", acceptedAt > 0);
        assertTrue(acceptedAt - FROM_DARK >= ShadePerceptualPolicy.SHADE.persistentMs());
        for (Step s : steps) if (s.accepted() && s.row().captured() == FROM_DARK) assertEquals("prefer", s.reason());
    }

    /** The margins behind the decision: the current ink at its limit, the other clearly legible. */
    @Test public void gen5MarginsMatchTheDevice() throws Exception {
        Row row = null;
        for (Row r : rows()) if (r.captured() == FROM_DARK) row = r;
        ShadePerceptualPolicy.Sample s = row.sample(row.captured());
        float w = BodyLift.adaptiveWeight(s.mean(), s.bright());
        Material white = nativeInk(s), dark = ShadeR2ReplayTest.opposite(s, white);
        assertTrue(dark.swap);
        float whiteDeficit = ShadePerceptualPolicy.deficit(s, white, MODEL, w);
        float darkDeficit = ShadePerceptualPolicy.deficit(s, dark, MODEL, w);
        assertEquals("device deficit 0.0073", .0073f, whiteDeficit, .02f);
        assertTrue("dark ink margin " + -darkDeficit, -darkDeficit >= ShadePerceptualPolicy.RELEVANT);
        assertTrue(-darkDeficit - -whiteDeficit >= ShadePerceptualPolicy.PREFER_GAIN);
    }

    /** The 0.51/0.47 oscillation of gen 5 never changes the ink once the preference has taken it. */
    @Test public void oscillationStaysOnOneInk() throws Exception {
        List<Step> steps = replay(rows(), true);
        Boolean ink = null;
        for (Step s : steps) {
            if (s.at() < 229221762L || s.at() >= 229225316L) continue;
            if (ink == null) ink = s.material().swap;
            assertEquals("ink at " + s.at(), ink, s.material().swap);
            assertFalse(s.accepted());
        }
        assertNotNull(ink);
    }

    /**
     * Away from the intermediate region nothing changes: every clearly light or dark backdrop (0.66, 0.11,
     * 0.67, 0.87, 0.12) ends on the R2 ink, and the worsening accepts with the preference are R2's own
     * (the one at 0.67 is not needed any more: the dark ink was already taken at 0.49).
     */
    @Test public void clearBackdropsEndOnTheR2Ink() throws Exception {
        List<Step> off = replay(rows(), false), on = replay(rows(), true);
        for (Row r : rows()) {
            // The intermediate region is the preference's own; a "pending" row is a transient whose R2
            // worsening the preference made unnecessary.
            if (r.luma() > .4f && r.luma() < .6f || "pending".equals(r.decision())) continue;
            assertEquals("ink at the end of " + r.captured(), inkAtEndOfVisit(off, r.captured()).swap,
                    inkAtEndOfVisit(on, r.captured()).swap);
        }
        List<Long> worseOff = new ArrayList<>();
        for (Step s : off) if (s.accepted()) worseOff.add(s.at());
        for (Step s : on) if (s.accepted() && !"prefer".equals(s.reason())) assertTrue(s.at() + "", worseOff.contains(s.at()));
    }

    /** The opening's own choice (the approved acquisition) is never replaced by a preference. */
    @Test public void openingChoiceIsNeverReplaced() {
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.reweighOnRevision(true);
        policy.trackOptics(true);
        policy.preferInk(true);
        ShadePerceptualPolicy.Sample first = new ShadePerceptualPolicy.Sample(1000, .4919f, .5473f, .4919f, .4919f, .4919f);
        Material white = nativeInk(first);
        policy.start(first, white, MODEL);
        for (long at = 1250; at < 8000; at += 250) {
            ShadePerceptualPolicy.Sample s = new ShadePerceptualPolicy.Sample(at, .4919f, .5473f, .4919f, .4919f, .4919f);
            assertNull(policy.offer(s, ShadeR2ReplayTest.proposal(s, white.light), ShadeR2ReplayTest.opposite(s, white), MODEL));
        }
    }

    /** A contrary sample cancels a pending preference: a short dip does not flip the ink. */
    @Test public void contrarySampleCancelsThePreference() throws Exception {
        List<Row> rows = rows();
        List<Row> cut = new ArrayList<>();
        for (Row r : rows) {
            if (r.captured() == FROM_DARK) {
                // 0.49 for 500 ms, back to 0.36 (white ink comfortable) for one sample, then 0.49 for 500 ms.
                cut.add(new Row(r.captured(), r.luma(), r.p90(), "hold"));
                cut.add(new Row(r.captured() + 500, .3555f, .4001f, "hold"));
                cut.add(new Row(r.captured() + 750, r.luma(), r.p90(), "hold"));
                cut.add(new Row(r.captured() + 1250, .3555f, .4001f, "hold"));
                break;
            }
            cut.add(r);
        }
        for (Step s : replay(cut, true)) assertNotEquals("prefer", s.accepted() ? s.reason() : "");
    }
}
