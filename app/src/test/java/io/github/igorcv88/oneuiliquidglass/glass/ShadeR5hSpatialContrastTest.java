package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;


import org.junit.Test;

/**
 * PR 235 R5h: the unlocked shade's legibility decided where the text sits.
 *
 * <p>Fixture: the SoundCloud screen of the device report (162257, 17:19), reduced to the prefetch's
 * 180 x 390 (1/8 of 1440 x 3120) and passed through the worker's own reduction (ToneGrid.reduce). It
 * is the same scene as the reproduction's gens 48/49 (whole 0.459/0.731 here, 0.4566/0.7397 logged),
 * not the capture itself: it serves as a spatial fixture, the logged numbers as the replay. The card
 * geometry is that of the shade screenshot (162255) of the same report, in screenshot coordinates
 * (709 x 1536) scaled to the screen.</p>
 */
public final class ShadeR5hSpatialContrastTest {
    private static final ShadePerceptualPolicy.Model M = ShadeR2ReplayTest.MODEL_FOR_TESTS;
    /** swapGain logged at gens 48/49 (1 - sf.srdim). */
    private static final float GAIN = .92f;
    private static final float SX = 1440f / 709f, SY = 3120f / 1536f;

    // ---- fixture ----

    /** Binary PPM (P6, 8 bit): the unit-test classpath is android.jar, without java.awt/javax.imageio. */
    private static int[] argb(String name, boolean mirror) throws Exception {
        try (InputStream in = ShadeR5hSpatialContrastTest.class.getClassLoader().getResourceAsStream(name)) {
            assertNotNull(name, in);
            byte[] all = in.readAllBytes();
            int[] pos = {0};
            if (!"P6".equals(token(all, pos))) throw new IllegalStateException("not P6: " + name);
            int w = Integer.parseInt(token(all, pos)), h = Integer.parseInt(token(all, pos));
            if (Integer.parseInt(token(all, pos)) != 255) throw new IllegalStateException("not 8 bit: " + name);
            int o = pos[0] + 1;
            int[] px = new int[w * h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int i = o + 3 * (y * w + (mirror ? w - 1 - x : x));
                px[y * w + x] = 0xff000000 | (all[i] & 0xff) << 16 | (all[i + 1] & 0xff) << 8 | (all[i + 2] & 0xff);
            }
            return px;
        }
    }
    private static String token(byte[] b, int[] pos) {
        int i = pos[0];
        while (Character.isWhitespace(b[i])) i++;
        int start = i;
        while (!Character.isWhitespace(b[i])) i++;
        pos[0] = i;
        return new String(b, start, i - start, java.nio.charset.StandardCharsets.US_ASCII);
    }
    /** The capture as the device reduces it, the cells' quantiles on the glass's 40 px blur (panelPx=40 logged). */
    static final float BLUR = 40f;
    private static ToneGrid grid(int[] px, int w, int h, long at) { return grid(px, w, h, at, BLUR); }
    private static ToneGrid grid(int[] px, int w, int h, long at, float blur) {
        return ToneGrid.reduce((y, row) -> System.arraycopy(px, y * w, row, 0, w), w, h, 1, 32, 0, 0, .125f, blur, 48, at);
    }
    static ToneGrid soundcloud(boolean mirror) throws Exception {
        return grid(argb("pr235_r5h_soundcloud_180x390.ppm", mirror), 180, 390, 1000);
    }
    private static ToneGrid uniform(int rgb) {
        int[] px = new int[180 * 390];
        java.util.Arrays.fill(px, 0xff000000 | rgb);
        return grid(px, 180, 390, 1000);
    }
    /** Screenshot rectangles (left, top, right, bottom in 709 x 1536) to screen pixels. */
    static int[] s(int... r) {
        int[] o = new int[r.length];
        for (int i = 0; i < r.length; i += 4) {
            o[i] = Math.round(r[i] * SX); o[i + 1] = Math.round(r[i + 1] * SY);
            o[i + 2] = Math.round(r[i + 2] * SX); o[i + 3] = Math.round(r[i + 3] * SY);
        }
        return o;
    }
    /** The text and icons of the four ordinary cards and the shelf of screenshot 162255. */
    static final int[][] CARDS = {
            s(60, 478, 95, 512, 130, 478, 285, 515),                                   // Descanso finalizado
            s(57, 595, 97, 633, 130, 596, 570, 633, 580, 604, 616, 614),               // GitHub review
            s(60, 714, 97, 750, 130, 714, 352, 752, 578, 711, 622, 753),               // Screenshot saved
            s(70, 838, 95, 862, 130, 840, 283, 858),                                   // 3 more (shelf)
    };
    static final String[] NAMES = {"descanso", "github", "screenshot", "shelf"};

    static List<ShadeSpatialContrast.Reading> readings(ToneGrid g, int[][] cards) {
        List<ShadeSpatialContrast.Reading> out = new ArrayList<>();
        for (int i = 0; i < cards.length; i++) out.add(ShadeSpatialContrast.Reading.of(NAMES[i], NAMES[i], g.region(cards[i])));
        return out;
    }
    static ShadePerceptualPolicy.Sample whole(ToneGrid g, long at) {
        float[] rgb = new float[3];
        assertTrue(g.wholeColor(rgb));
        return new ShadePerceptualPolicy.Sample(at, g.whole(), g.wholeBright(), rgb[0], rgb[1], rgb[2]);
    }
    static ShadePerceptualPolicy.Choice acquire(ShadePerceptualPolicy.Sample s) {
        Material p = ShadeR2ReplayTest.proposal(s, null);
        return ShadePerceptualPolicy.acquire(s, p, ShadeR2ReplayTest.opposite(s, p), M, GAIN);
    }
    static boolean lightInk(Material m) { return M.nativeLightInk() != m.swap; }
    static float wcagWhite(float body) { return SurfaceInk.whiteContrast(body); }
    static float wcagBlack(float body) { return SurfaceInk.blackContrast(body); }

    // ---- replay: the logged decision ----

    /** The model reproduces the device's gens 48/49 on the whole viewport: dark ink, logged margins. */
    @Test public void gens48And49ReplayTheLoggedWholeViewportChoice() {
        float[][] gens = {{.4566115f, .7397384f, -.0797f, .0217f}, {.45659086f, .73962545f, -.0796f, .0217f}};
        for (float[] g : gens) {
            ShadePerceptualPolicy.Sample s = new ShadePerceptualPolicy.Sample(1000, g[0], g[1], g[0], g[0], g[0]);
            ShadePerceptualPolicy.Choice c = acquire(s);
            assertTrue(c.describe(), c.material().swap);
            assertEquals(c.describe(), g[2], c.proposalMargin(), .004f);
            assertEquals(c.describe(), g[3], c.otherMargin(), .004f);
            assertEquals("weight", .265f, c.weight(), .002f);
        }
    }

    /** The fixture is the logged scene: its whole viewport takes the same (wrong) dark ink. */
    @Test public void fixtureWholeViewportReproducesTheDarkChoice() throws Exception {
        ToneGrid g = soundcloud(false);
        assertEquals(.4566f, g.whole(), .01f);
        assertEquals(.7397f, g.wholeBright(), .015f);
        ShadePerceptualPolicy.Choice c = acquire(whole(g, 1000));
        assertTrue(c.describe(), c.material().swap);
    }

    // ---- the spatial decision ----

    /**
     * Under the cards' text the fixture is dark: the light (native) ink is the common palette, with
     * margin, and the dark ink would be short there. The shelf ("3 more notifications") sits over the
     * bright swirl under the logo: it departs to the dark ink at the opening. Reported per area: basis,
     * margins and the WCAG contrast of the ink it takes on its predicted body (a check, not a promise:
     * the configured target is shadecap/shadelift in luma).
     */
    @Test public void soundcloudTakesTheLightInkUnderTheTextAndTheShelfDeparts() throws Exception {
        ToneGrid g = soundcloud(false);
        List<ShadeSpatialContrast.Reading> rs = readings(g, CARDS);
        ShadePerceptualPolicy.Sample s = whole(g, 1000).with(ShadeSpatialContrast.aggregate(rs));
        ShadePerceptualPolicy.Choice c = acquire(s);
        assertFalse(c.describe(), c.material().swap);
        assertTrue(c.describe(), c.proposalMargin() > .03f);
        assertTrue(c.describe(), c.otherMargin() < 0f);
        float w = c.weight();
        ShadeSpatialContrast.Local local = new ShadeSpatialContrast.Local();
        local.decide(rs, s, c.material(), M, w, GAIN, (r, m) -> other(r, m, s), true, ShadePerceptualPolicy.SHADE);
        Map<Object, Material> departures = local.overrides();
        local.trace().forEach(l -> System.out.println("R5h soundcloud " + l));
        assertEquals(departures.toString(), java.util.Set.of("shelf"), departures.keySet());
        for (ShadeSpatialContrast.Reading r : rs) {
            ShadePerceptualPolicy.Sample there = whole(g, 1000).with(r.legibility());
            Material m = departures.getOrDefault(r.key(), c.material());
            float margin = ShadePerceptualPolicy.marginUnder(there, m, M, w, c.material().swap, GAIN);
            float body = ShadePerceptualPolicy.bodyLuma(there, m, M, w) * (m.swap || c.material().swap ? GAIN : 1f);
            float wcag = lightInk(m) ? wcagWhite(body) : wcagBlack(body);
            System.out.println(String.format(Locale.ROOT, "R5h %s ink=%s margin=%.4f body=%.3f wcag=%.2f",
                    r.key(), lightInk(m) ? "light" : "dark", margin, body, wcag));
            assertTrue(r.describe() + " margin " + margin, margin >= 0f);
        }
        // The whole viewport alone (the device's decision) left every text area short under black.
        Material dark = acquire(whole(g, 1000)).material();
        assertTrue(dark.swap);
        int shortUnderBlack = 0;
        for (ShadeSpatialContrast.Reading r : rs)
            if (ShadePerceptualPolicy.marginUnder(whole(g, 1000).with(r.legibility()), dark, M, w, true, GAIN) < 0f) shortUnderBlack++;
        assertEquals(3, shortUnderBlack);
    }

    /**
     * Same whole viewport, text over the other half: the fixture mirrored (identical bands, means and
     * p90s) puts the bright strokes under the text and the decision follows the text, not the bands.
     */
    @Test public void sameBandsDifferentPositionsDecideDifferently() throws Exception {
        ToneGrid a = soundcloud(false), b = soundcloud(true);
        assertEquals(a.whole(), b.whole(), 1e-4f);
        assertEquals(a.wholeBright(), b.wholeBright(), 1e-4f);
        ShadePerceptualPolicy.Choice ca = acquire(whole(a, 1000).with(ShadeSpatialContrast.aggregate(readings(a, CARDS))));
        ShadePerceptualPolicy.Choice cb = acquire(whole(b, 1000).with(ShadeSpatialContrast.aggregate(readings(b, CARDS))));
        System.out.println("R5h mirror: " + ca.describe() + " | " + cb.describe());
        float la = ShadeSpatialContrast.aggregate(readings(a, CARDS)).lightLuma();
        float lb = ShadeSpatialContrast.aggregate(readings(b, CARDS)).lightLuma();
        assertTrue("the mirrored text area is brighter: " + la + " vs " + lb, lb > la + .05f);
        assertTrue(ca.proposalMargin() > cb.proposalMargin() + .03f);
    }

    /** Uniform backdrops: the text area is the whole viewport, so nothing approved changes (choice and margins). */
    @Test public void uniformBackdropsKeepTheWholeViewportDecision() {
        for (int grey : new int[] {0x10, 0x30, 0x55, 0x70, 0x76, 0x7c, 0x90, 0xb0, 0xd8, 0xf4}) {
            ToneGrid g = uniform(grey << 16 | grey << 8 | grey);
            ShadePerceptualPolicy.Sample w = whole(g, 1000);
            ShadePerceptualPolicy.Choice before = acquire(w);
            ShadePerceptualPolicy.Choice after = acquire(w.with(ShadeSpatialContrast.aggregate(readings(g, CARDS))));
            String at = "grey " + grey + ": " + before.describe() + " | " + after.describe();
            assertEquals(at, before.material().swap, after.material().swap);
            assertEquals(at, before.material().veil, after.material().veil);
            assertEquals(at, before.proposalMargin(), after.proposalMargin(), .003f);
            assertEquals(at, before.otherMargin(), after.otherMargin(), .003f);
        }
    }

    /**
     * A legibility basis equal to the whole viewport's own sides predicts exactly what the whole viewport
     * did, for both inks, with and without HDR (identity of the new path where nothing is local).
     */
    @Test public void wholeEqualBasisIsIdenticalIncludingHdr() {
        for (float dim : new float[] {1f, 1f / 1.6f}) {
            ShadePerceptualPolicy.Model m = new ShadePerceptualPolicy.Model(true, 0x00ffffff, 0x14ffffff, .55f, .45f, .25f, .15f,
                    true, 1f, 1f, dim);
            for (float mean = .05f; mean <= .95f; mean += .05f) {
                float p90 = Math.min(1f, mean + .2f);
                ShadePerceptualPolicy.Sample s = new ShadePerceptualPolicy.Sample(1000, mean, p90, mean, mean, mean);
                float light = BodyLift.effectiveLuma(mean, p90);
                ShadePerceptualPolicy.Sample same = s.with(new ShadePerceptualPolicy.Legibility(light, light, light, mean, mean, mean));
                for (Material mat : new Material[] {new Material(0, false, false), new Material(0x0dffffff, true, true)}) {
                    for (float w : new float[] {0f, .4f, 1f}) {
                        assertEquals(ShadePerceptualPolicy.predictedLuma(s, mat, m, w),
                                ShadePerceptualPolicy.predictedLuma(same, mat, m, w), 1e-6f);
                    }
                }
            }
        }
    }

    /** One card's corner cannot choose for the stack; a fifth of the text area can. */
    @Test public void aggregateWeighsTheTextAreaByRisk() {
        ShadeSpatialContrast.Reading dark = new ShadeSpatialContrast.Reading("d", "d", 90_000, .25f, .18f, .32f, .25f, .25f, .25f);
        ShadeSpatialContrast.Reading small = new ShadeSpatialContrast.Reading("s", "s", 10_000, .80f, .70f, .90f, .8f, .8f, .8f);
        ShadeSpatialContrast.Reading big = new ShadeSpatialContrast.Reading("b", "b", 30_000, .80f, .70f, .90f, .8f, .8f, .8f);
        ShadeSpatialContrast.Reading tiny = new ShadeSpatialContrast.Reading("t", "t", 900, .95f, .95f, .95f, .95f, .95f, .95f);
        assertEquals(dark.lightLuma(), ShadeSpatialContrast.aggregate(List.of(dark, small)).lightLuma(), 1e-6f);
        assertEquals(big.lightLuma(), ShadeSpatialContrast.aggregate(List.of(dark, big)).lightLuma(), 1e-6f);
        assertEquals("below MIN_AREA", dark.lightLuma(), ShadeSpatialContrast.aggregate(List.of(dark, tiny)).lightLuma(), 1e-6f);
        assertNull(ShadeSpatialContrast.aggregate(List.of(tiny)));
        // The dark side: the darkest fifth decides.
        assertEquals(dark.darkLuma(), ShadeSpatialContrast.aggregate(List.of(dark, big)).darkLuma(), 1e-6f);
        // Quantile sides.
        assertEquals(.25f + .5f * (.32f - .25f), dark.lightLuma(), 1e-6f);
        assertEquals(.25f - .5f * (.25f - .18f), dark.darkLuma(), 1e-6f);
    }

    // ---- per-card departures ----

    private static ShadeSpatialContrast.Reading grey(Object key, float mean, float spread) {
        return new ShadeSpatialContrast.Reading(key, String.valueOf(key), 60_000, mean, Math.max(0f, mean - spread),
                Math.min(1f, mean + spread), mean, mean, mean);
    }
    private static Material other(ShadeSpatialContrast.Reading r, Material common, ShadePerceptualPolicy.Sample whole) {
        return ShadeR2ReplayTest.opposite(whole.with(r.legibility()), common);
    }

    /**
     * Three dark cards and one over a bright patch: the common palette is the light ink, the bright
     * card departs to the dark ink at the opening (before the first draw), the others do not.
     */
    @Test public void aBrightCardDepartsAtTheOpening() {
        List<ShadeSpatialContrast.Reading> rs = List.of(grey("a", .22f, .05f), grey("b", .25f, .05f), grey("c", .20f, .05f), grey("bright", .86f, .06f));
        ShadePerceptualPolicy.Sample w = new ShadePerceptualPolicy.Sample(1000, .40f, .70f, .4f, .4f, .4f);
        ShadePerceptualPolicy.Sample s = w.with(ShadeSpatialContrast.aggregate(rs));
        ShadePerceptualPolicy.Choice c = acquire(s);
        assertTrue(c.describe(), lightInk(c.material()));
        ShadeSpatialContrast.Local local = new ShadeSpatialContrast.Local();
        assertTrue(local.decide(rs, s, c.material(), M, c.weight(), GAIN, (r, m) -> other(r, m, s), true, ShadePerceptualPolicy.SHADE));
        Map<Object, Material> o = local.overrides();
        local.trace().forEach(l -> System.out.println("R5h departure " + l));
        assertEquals(o.toString(), 1, o.size());
        Material d = o.get("bright");
        assertNotNull(d);
        assertFalse(lightInk(d));
        ShadePerceptualPolicy.Sample there = w.with(rs.get(3).legibility());
        assertTrue(ShadePerceptualPolicy.marginUnder(there, d, M, c.weight(), c.material().swap, GAIN) >= 0f);
    }

    /** Uniform backdrops never depart (the common palette serves every card). */
    @Test public void uniformBackdropsNeverDepart() {
        for (float mean = .05f; mean <= .96f; mean += .03f) {
            List<ShadeSpatialContrast.Reading> rs = List.of(grey("a", mean, 0f), grey("b", mean, 0f), grey("c", mean, 0f));
            ShadePerceptualPolicy.Sample w = new ShadePerceptualPolicy.Sample(1000, mean, mean, mean, mean, mean);
            ShadePerceptualPolicy.Sample s = w.with(ShadeSpatialContrast.aggregate(rs));
            ShadePerceptualPolicy.Choice c = acquire(s);
            ShadeSpatialContrast.Local local = new ShadeSpatialContrast.Local();
            local.decide(rs, s, c.material(), M, c.weight(), GAIN, (r, m) -> other(r, m, s), true, ShadePerceptualPolicy.SHADE);
            assertTrue("mean " + mean + " " + local.trace(), local.overrides().isEmpty());
        }
    }

    /**
     * In a session a departure waits for its confirmation on the captures' timestamps; a single flash
     * (one bright sample, then the dark backdrop back) never departs; a departure is removed only after
     * the common palette has been comfortable for relaxMs; a card without a reading (moving) keeps it.
     */
    @Test public void sessionDeparturesAreConfirmedAndRelaxed() {
        ShadePerceptualPolicy.Timing t = ShadePerceptualPolicy.SHADE;
        ShadePerceptualPolicy.Sample w0 = new ShadePerceptualPolicy.Sample(1000, .25f, .35f, .25f, .25f, .25f);
        List<ShadeSpatialContrast.Reading> dark = List.of(grey("a", .22f, .05f), grey("b", .22f, .05f));
        ShadePerceptualPolicy.Sample s0 = w0.with(ShadeSpatialContrast.aggregate(dark));
        Material common = acquire(s0).material();
        float weight = acquire(s0).weight();
        assertTrue(lightInk(common));
        ShadeSpatialContrast.Local local = new ShadeSpatialContrast.Local();
        local.decide(dark, s0, common, M, weight, GAIN, (r, m) -> other(r, m, s0), true, t);
        assertTrue(local.overrides().isEmpty());
        List<ShadeSpatialContrast.Reading> flash = List.of(grey("a", .22f, .05f), grey("b", .88f, .05f));
        // One flash sample, then the dark backdrop: no departure.
        ShadePerceptualPolicy.Sample f = w0.with(null);
        assertFalse(local.decide(flash, sample(1250), common, M, weight, GAIN, (r, m) -> other(r, m, f), false, t));
        assertFalse(local.decide(dark, sample(1500), common, M, weight, GAIN, (r, m) -> other(r, m, f), false, t));
        assertTrue(local.overrides().isEmpty());
        // Sustained: departs once the severity's confirmation has elapsed, not before.
        long start = 2000;
        boolean departed = false;
        long at = start;
        for (; at <= start + 2000 && !departed; at += 100) {
            departed = local.decide(flash, sample(at), common, M, weight, GAIN, (r, m) -> other(r, m, f), false, t);
        }
        assertTrue(departed);
        long took = at - 100 - start;
        assertTrue("confirmed after " + took, took >= t.extremeMs() && took <= t.persistentMs());
        assertNotNull(local.overrides().get("b"));
        // Moving: no reading for b, it keeps its departure.
        assertFalse(local.decide(List.of(grey("a", .22f, .05f)), sample(at + 100), common, M, weight, GAIN, (r, m) -> other(r, m, f), false, t));
        assertNotNull(local.overrides().get("b"));
        // Back over dark: removed only after relaxMs.
        long back = at + 200;
        assertFalse(local.decide(dark, sample(back), common, M, weight, GAIN, (r, m) -> other(r, m, f), false, t));
        assertFalse(local.decide(dark, sample(back + t.relaxMs() - 1), common, M, weight, GAIN, (r, m) -> other(r, m, f), false, t));
        assertNotNull(local.overrides().get("b"));
        assertTrue(local.decide(dark, sample(back + t.relaxMs()), common, M, weight, GAIN, (r, m) -> other(r, m, f), false, t));
        assertNull(local.overrides().get("b"));
    }
    private static ShadePerceptualPolicy.Sample sample(long at) {
        return new ShadePerceptualPolicy.Sample(at, .25f, .35f, .25f, .25f, .25f);
    }

    /** A revision of the opening's own backdrop holds (the legibility basis takes part in nearReference). */
    @Test public void revisionsOfTheSameTextAreaHold() throws Exception {
        ToneGrid g = soundcloud(false);
        List<ShadeSpatialContrast.Reading> rs = readings(g, CARDS);
        ShadePerceptualPolicy.Sample s = whole(g, 1000).with(ShadeSpatialContrast.aggregate(rs));
        Material m = acquire(s).material();
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.reweighOnRevision(true); policy.trackOptics(true); policy.preferInk(true);
        policy.panelDim(false, GAIN);
        policy.start(s, m, M);
        policy.panelDim(m.swap, GAIN);
        for (long t = 1250; t <= 6000; t += 250) {
            ShadePerceptualPolicy.Sample n = new ShadePerceptualPolicy.Sample(t, s.mean(), s.bright(), s.r(), s.g(), s.b(), s.legibility());
            assertNull("at " + t, policy.offer(n, ShadeR2ReplayTest.proposal(n, m.light), ShadeR2ReplayTest.opposite(n, m), M));
        }
        // The same whole viewport with the text over the bright strokes is not "near" any more.
        ToneGrid b = soundcloud(true);
        ShadePerceptualPolicy.Sample moved = new ShadePerceptualPolicy.Sample(7000, s.mean(), s.bright(), s.r(), s.g(), s.b(),
                ShadeSpatialContrast.aggregate(readings(b, CARDS)));
        policy.offer(moved, ShadeR2ReplayTest.proposal(moved, m.light), ShadeR2ReplayTest.opposite(moved, m), M);
        assertFalse(policy.lastTrace().reason(), "nearReference".equals(policy.lastTrace().reason()));
    }

    // ---- regions ----

    @Test public void regionReadsCellsByOverlap() {
        // Left half black, right half white.
        int w = 180, h = 390;
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px[y * w + x] = x < 90 ? 0xff000000 : 0xffffffff;
        ToneGrid g = grid(px, w, h, 1000, 0f);
        assertTrue(g.spatial());
        ToneGrid.Region left = g.region(new int[] {0, 0, 700, 3120});
        assertEquals(0f, left.mean, 1e-4f);
        ToneGrid.Region right = g.region(new int[] {740, 0, 1440, 3120});
        assertEquals(1f, right.mean, 1e-4f);
        ToneGrid.Region both = g.region(new int[] {0, 0, 1440, 3120});
        assertEquals(.5f, both.mean, .01f);
        assertTrue(both.quantile(.1f) < .05f);
        assertTrue(both.quantile(.9f) > .95f);
        // Whole-viewport bands are unchanged by the cells (same reduction as before).
        assertEquals(.5f, g.whole(), .01f);
        assertNull(g.region(new int[] {2000, 0, 2100, 10}));
        assertNull(new ToneGrid(0, 100, new float[] {.5f}, new float[] {.5f}, 1, 1).region(new int[] {0, 0, 10, 10}));
    }

    @Test public void preOpenCaptureKeepsItsCells() throws Exception {
        ToneGrid g = soundcloud(false).forGeneration(49);
        assertTrue(g.spatial());
        assertEquals(49, g.generation);
    }

    // ---- media and footer areas ----

    /**
     * Device gen 48: art mean 0.498 at 70% over a 0.420 glass chose black (SurfaceInk.media). The title
     * area of the shown crop is dark (the art's teal), its controls light: the worst-area contrast
     * takes the light ink; an art that is light under the title takes the dark one; the art's whole
     * mean no longer decides.
     */
    @Test public void mediaAreasFollowTheCropUnderTheTitle() {
        assertEquals(SurfaceInk.Decision.DARK, SurfaceInk.media(.498f, .7f, .42f, null));
        float glass = .42f;
        float titleLow = SurfaceInk.composite(.12f, .7f, glass), titleHigh = SurfaceInk.composite(.30f, .7f, glass);
        float appLow = SurfaceInk.composite(.16f, .7f, glass), appHigh = SurfaceInk.composite(.35f, .7f, glass);
        assertEquals(SurfaceInk.Decision.LIGHT, SurfaceInk.onAreas(new float[] {titleLow, appLow}, new float[] {titleHigh, appHigh}, null));
        float lightLow = SurfaceInk.composite(.70f, .7f, glass), lightHigh = SurfaceInk.composite(.92f, .7f, glass);
        assertEquals(SurfaceInk.Decision.DARK, SurfaceInk.onAreas(new float[] {lightLow}, new float[] {lightHigh}, null));
        // Hysteresis near the crossing.
        assertEquals(SurfaceInk.Decision.DARK, SurfaceInk.onAreas(new float[] {.44f}, new float[] {.48f}, SurfaceInk.Decision.DARK));
        assertEquals(SurfaceInk.Decision.LIGHT, SurfaceInk.onAreas(new float[] {.44f}, new float[] {.48f}, SurfaceInk.Decision.LIGHT));
        assertEquals(SurfaceInk.Decision.SCENE, SurfaceInk.onAreas(new float[0], new float[0], null));
    }

    @Test public void mediaArtAreaReadsTheShownCells() {
        // 4 x 2 map: dark left column pair, bright right; one uncovered cell.
        float[] map = {.1f, .1f, .9f, Float.NaN, .1f, .2f, .8f, .9f};
        float[] left = SurfaceInk.mapArea(map, 4, 2, 400, 200, 0, 0, 200, 200);
        assertEquals(.125f, left[0], 1e-5f);
        assertEquals(1f, left[3], 0f);
        float[] right = SurfaceInk.mapArea(map, 4, 2, 400, 200, 200, 0, 400, 200);
        assertEquals(.75f, right[3], 1e-6f);
        assertTrue(right[1] >= .8f);
        assertNull(SurfaceInk.mapArea(map, 4, 2, 400, 200, 500, 0, 600, 10));
    }

    /**
     * Footer labels: a dark pill of their own (device R5c 40/40/40) takes white over a light scene; with
     * no fill of their own, a dark area under them takes white and a light one black.
     */
    @Test public void footerLabelsTakeTheirOwnBody() throws Exception {
        assertEquals(SurfaceInk.Decision.LIGHT, SurfaceInk.onFill(0xff282828, .8f, null));
        assertEquals(SurfaceInk.Decision.SCENE, SurfaceInk.onFill(0x20ffffff, .8f, null));
        ToneGrid g = soundcloud(false);
        ToneGrid.Region bottom = g.region(s(57, 1489, 195, 1505));
        float keep = 1f - .17f;
        float low = bottom.quantile(ShadeSpatialContrast.LOW_Q) * keep, high = bottom.quantile(ShadeSpatialContrast.HIGH_Q) * keep;
        System.out.println(String.format(Locale.ROOT, "R5h footer area %.3f/%.3f", low, high));
        assertEquals(SurfaceInk.Decision.LIGHT, SurfaceInk.onAreas(new float[] {low}, new float[] {high}, null));
        assertEquals(SurfaceInk.Decision.DARK, SurfaceInk.onAreas(new float[] {.8f}, new float[] {.9f}, null));
    }
}
