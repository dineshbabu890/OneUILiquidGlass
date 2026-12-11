package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import org.junit.Test;

/**
 * PR 235 R5i: one material per generation, the stack's region as the decision's legibility basis, and
 * a stateless text plate where the common material still leaves a card short.
 *
 * <p>Replays: R5g's SoundCloud (gens 48/49, logged whole sample) and the R5h device collection
 * (OULG_PR235_R5h_20261210_184350: gens 19, 21, 23, 26, 28, 31 with the per-card areas logged at rest,
 * SHADE_SPATIAL_REGION, mean/p10/p90 and area). The colour is taken as grey (the trace has none). The
 * fixture is the SoundCloud screen of the R5h handoff (162257) at the prefetch's 180 x 390, through
 * the worker's own reduction with the glass blur.</p>
 *
 * <p>Margins are the model's (shadecap 0.55 for light ink, shadelift 0.45 for dark ink, luma on sRGB
 * codes). WCAG is reported on linearised luminance for white/black text as a check: at the model's
 * thresholds white text reaches about 3.4:1 and black text about 4.4:1; 4.5:1 for white needs
 * shadecap near 0.47 (an existing setting), not a change of this mechanism.</p>
 */
public final class ShadeR5iSpatialContrastTest {
    private static final ShadePerceptualPolicy.Model M = ShadeR2ReplayTest.MODEL_FOR_TESTS;
    /** swapGain logged (1 - sf.srdim). */
    private static final float GAIN = .92f;
    private static final float SX = 1440f / 709f, SY = 3120f / 1536f;
    private static final float EPS = 1e-3f;

    // ---- fixture ----

    /** Binary PPM (P6, 8 bit): the unit-test classpath is android.jar, without java.awt/javax.imageio. */
    private static int[] argb(String name, boolean mirror) throws Exception {
        try (InputStream in = ShadeR5iSpatialContrastTest.class.getClassLoader().getResourceAsStream(name)) {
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
    /** The glass blur of the R5h collection (effective panelPx 50). */
    static final float BLUR = 50f;
    private static ToneGrid grid(int[] px, int w, int h) {
        return ToneGrid.reduce((y, row) -> System.arraycopy(px, y * w, row, 0, w), w, h, 1, 32, 0, 0, .125f, BLUR, 48, 1000);
    }
    static ToneGrid soundcloud(boolean mirror) throws Exception { return grid(argb("pr235_r5h_soundcloud_180x390.ppm", mirror), 180, 390); }
    private static ToneGrid uniform(int rgb) {
        int[] px = new int[180 * 390];
        java.util.Arrays.fill(px, 0xff000000 | rgb);
        return grid(px, 180, 390);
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
    /** The stack's text column of screenshot 162255 (12-88% of the stack's width, from below the media card). */
    static final int[] STACK = s(85, 455, 624, 880);
    /** The text lines of the four ordinary cards and the shelf of screenshot 162255. */
    static final int[][] TEXT = {
            s(130, 478, 285, 515),                       // Descanso finalizado
            s(130, 596, 570, 633),                       // GitHub review
            s(130, 714, 352, 752),                       // Screenshot saved
            s(130, 840, 283, 858),                       // 3 more (shelf)
    };

    static ShadePerceptualPolicy.Sample whole(ToneGrid g) {
        float[] rgb = new float[3];
        assertTrue(g.wholeColor(rgb));
        return new ShadePerceptualPolicy.Sample(1000, g.whole(), g.wholeBright(), rgb[0], rgb[1], rgb[2]);
    }
    static ShadePerceptualPolicy.Choice acquire(ShadePerceptualPolicy.Sample s) {
        Material p = ShadeR2ReplayTest.proposal(s, null);
        return ShadePerceptualPolicy.acquire(s, p, ShadeR2ReplayTest.opposite(s, p), M, GAIN);
    }
    static boolean lightInk(Material m) { return M.nativeLightInk() != m.swap; }
    static ShadeSpatialContrast.Reading grey(float area, float mean, float p10, float p90) {
        return new ShadeSpatialContrast.Reading(null, "card", area, mean, p10, p90, mean, mean, mean);
    }

    /** One card evaluated under the common material: margin, plate, body before/after, WCAG before/after. */
    record Card(float margin, float plate, float body, float after, float wcagBefore, float wcagAfter) {
        boolean legibleAfter(boolean light) { return light ? after <= M.cap() + EPS : after >= M.lift() - EPS; }
    }
    static Card card(ShadePerceptualPolicy.Sample whole, ShadeSpatialContrast.Reading r, Material m, float weight) {
        boolean light = lightInk(m);
        float margin = ShadeSpatialContrast.margin(whole, r, m, M, weight, false, GAIN);
        float plate = ShadeSpatialContrast.plate(whole, r, m, M, weight, false, GAIN);
        float body = light ? M.cap() - margin : M.lift() + margin;
        float after = ShadeSpatialContrast.underPlate(body, plate, !light);
        return new Card(margin, plate, body, after,
                light ? SurfaceInk.whiteContrast(body) : SurfaceInk.blackContrast(body),
                light ? SurfaceInk.whiteContrast(after) : SurfaceInk.blackContrast(after));
    }

    // ---- R5g replay ----

    /** The model reproduces R5g's gens 48/49 on the whole viewport: dark ink, logged margins. */
    @Test public void gens48And49ReplayTheLoggedWholeViewportChoice() {
        float[][] gens = {{.4566115f, .7397384f, -.0797f, .0217f}, {.45659086f, .73962545f, -.0796f, .0217f}};
        for (float[] g : gens) {
            ShadePerceptualPolicy.Choice c = acquire(new ShadePerceptualPolicy.Sample(1000, g[0], g[1], g[0], g[0], g[0]));
            assertTrue(c.describe(), c.material().swap);
            assertEquals(c.describe(), g[2], c.proposalMargin(), .004f);
            assertEquals(c.describe(), g[3], c.otherMargin(), .004f);
        }
    }

    /**
     * The SoundCloud fixture: on the stack's region the common choice is the light (native) ink, one
     * material for every card; the cards' text lines then need at most a light plate, and every line
     * ends at the model's threshold or better. On the whole viewport (R5g) the same scene takes the
     * dark ink, and the text over the cover's dark left side is short by 0.1 or more.
     */
    @Test public void soundcloudStackRegionTakesTheLightInkWithLightPlates() throws Exception {
        ToneGrid g = soundcloud(false);
        ShadePerceptualPolicy.Sample whole = whole(g);
        assertTrue("R5g whole-viewport choice is the dark ink", acquire(whole).material().swap);

        List<ShadeSpatialContrast.Reading> region = ShadeSpatialContrast.stack(g, STACK);
        assertFalse(region.isEmpty());
        ShadePerceptualPolicy.Sample stack = whole.with(ShadeSpatialContrast.aggregate(region));
        ShadePerceptualPolicy.Choice c = acquire(stack);
        Material m = c.material();
        assertTrue(c.describe(), lightInk(m));
        assertTrue("veil within veilmax", (m.veil >>> 24) / 255f <= M.maxVeil() + .01f);
        float maxPlate = 0f;
        for (int[] text : TEXT) {
            Card k = card(whole, ShadeSpatialContrast.Reading.of(null, "text", g.region(text)), m, c.weight());
            assertTrue(k.toString(), k.legibleAfter(true));
            maxPlate = Math.max(maxPlate, k.plate());
        }
        assertTrue("plates stay light: " + maxPlate, maxPlate <= .20f);

        // The R5g choice on the same lines: dark text over the dark cover.
        Material dark = acquire(whole).material();
        float worst = Float.MAX_VALUE;
        for (int[] text : TEXT)
            worst = Math.min(worst, card(whole, ShadeSpatialContrast.Reading.of(null, "text", g.region(text)), dark, c.weight()).margin());
        assertTrue("whole-viewport dark ink short over the dark side: " + worst, worst < -.10f);
    }

    // ---- R5h device collection replay ----

    /** gen, whole luma, whole p90, then per card: area, mean, p10, p90 (SHADE_SPATIAL_REGION, at rest). */
    static final float[][][] R5H = {
            {{19, .4628f, .7436f}, {60380, .333f, .206f, .433f}, {25319, .758f, .604f, .852f}, {90020, .421f, .262f, .684f},
                    {43518, .755f, .68f, .822f}, {65103, .622f, .416f, .823f}, {30272, .262f, .083f, .34f},
                    {50399, .283f, .179f, .472f}, {33770, .594f, .408f, .745f}},
            {{21, .4622f, .7440f}, {60380, .339f, .206f, .436f}, {25319, .753f, .591f, .848f}, {90020, .421f, .261f, .684f},
                    {43518, .758f, .69f, .824f}, {63896, .465f, .239f, .813f}, {30272, .477f, .127f, .646f},
                    {50399, .282f, .178f, .473f}, {33770, .549f, .35f, .781f}},
            {{23, .4621f, .7437f}, {60380, .342f, .205f, .436f}, {25319, .433f, .266f, .693f}, {90020, .173f, .078f, .572f},
                    {43518, .755f, .595f, .852f}, {63896, .616f, .486f, .744f}, {100058, .286f, .179f, .455f},
                    {30272, .508f, .303f, .752f}, {50399, .443f, .212f, .758f}, {33770, .747f, .719f, .832f}},
            {{26, .7105f, .8356f}, {60380, .983f, .94f, .996f}, {25319, .389f, .212f, .494f}, {90020, .134f, .046f, .248f},
                    {43518, .207f, .075f, .313f}, {63896, .968f, .892f, .995f}, {100058, .825f, .567f, .992f},
                    {30272, .995f, .971f, .997f}, {33770, .538f, .205f, .957f}},
            {{28, .4617f, .7448f}, {25319, .735f, .376f, .834f}, {90020, .711f, .48f, .835f}, {43518, .574f, .391f, .78f},
                    {63896, .259f, .186f, .37f}, {100058, .41f, .274f, .519f}, {30272, .263f, .079f, .341f}, {33770, .602f, .41f, .746f}},
            {{31, .4614f, .7438f}, {25319, .736f, .386f, .832f}, {90020, .708f, .475f, .835f}, {43518, .575f, .39f, .781f},
                    {63896, .259f, .187f, .372f}, {100058, .411f, .276f, .519f}, {30272, .263f, .079f, .34f}, {33770, .602f, .41f, .746f}},
    };

    /**
     * Every R5h generation: one common material (R5h logged up to five different ones per stack), its
     * veil within veilmax, and every card legible at the model's threshold after a plate of at most
     * 0.18 (most cards none). The SoundCloud gens keep the light ink R5h's opening chose (native, veil
     * 0x40); gen 26 (light backdrop, dark parts) keeps the dark ink with white plates.
     */
    @Test public void r5hGenerationsOneMaterialAndLegibleCardsWithLightPlates() {
        StringBuilder report = new StringBuilder();
        for (float[][] gen : R5H) {
            ShadePerceptualPolicy.Sample whole = new ShadePerceptualPolicy.Sample(1000, gen[0][1], gen[0][2], gen[0][1], gen[0][1], gen[0][1]);
            List<ShadeSpatialContrast.Reading> cards = new ArrayList<>();
            for (int k = 1; k < gen.length; k++) cards.add(grey(gen[k][0], gen[k][1], gen[k][2], gen[k][3]));
            ShadePerceptualPolicy.Choice c = acquire(whole.with(ShadeSpatialContrast.aggregate(cards)));
            Material m = c.material();
            boolean light = lightInk(m);
            assertEquals("gen " + (int) gen[0][0], gen[0][0] != 26, light);
            assertTrue(c.describe(), (m.veil >>> 24) / 255f <= M.maxVeil() + .01f);
            int plated = 0;
            float maxPlate = 0f, worstWcag = Float.MAX_VALUE;
            for (ShadeSpatialContrast.Reading r : cards) {
                Card k = card(whole, r, m, c.weight());
                assertTrue("gen " + (int) gen[0][0] + " " + r.describe() + " " + k, k.legibleAfter(light));
                // A plate of one or two steps (1/64) is below a visible tone; count the ones above.
                if (k.plate() > .05f) plated++;
                maxPlate = Math.max(maxPlate, k.plate());
                worstWcag = Math.min(worstWcag, k.wcagAfter());
            }
            assertTrue("gen " + (int) gen[0][0] + " plate " + maxPlate, maxPlate <= .18f + EPS);
            assertTrue("gen " + (int) gen[0][0] + " plated " + plated, plated <= cards.size() / 2);
            assertTrue("gen " + (int) gen[0][0] + " wcag " + worstWcag, worstWcag >= (light ? 3.3f : 4.3f));
            report.append(String.format(Locale.ROOT, "gen%d %s plated=%d/%d maxPlate=%.3f worstWcag=%.2f%n",
                    (int) gen[0][0], m.style() + "/" + Integer.toHexString(m.veil), plated, cards.size(), maxPlate, worstWcag));
        }
        System.out.print(report);
    }

    /**
     * The same R5h generations judged on the whole viewport (R5g): the dark ink for the SoundCloud gens
     * and, against it, plates of up to 0.36 on more cards. The stack basis is the smaller correction.
     */
    @Test public void stackBasisNeedsLessProtectionThanTheWholeViewport() {
        for (float[][] gen : R5H) {
            ShadePerceptualPolicy.Sample whole = new ShadePerceptualPolicy.Sample(1000, gen[0][1], gen[0][2], gen[0][1], gen[0][1], gen[0][1]);
            List<ShadeSpatialContrast.Reading> cards = new ArrayList<>();
            for (int k = 1; k < gen.length; k++) cards.add(grey(gen[k][0], gen[k][1], gen[k][2], gen[k][3]));
            ShadePerceptualPolicy.Choice onStack = acquire(whole.with(ShadeSpatialContrast.aggregate(cards)));
            ShadePerceptualPolicy.Choice onWhole = acquire(whole);
            double stackCost = 0, wholeCost = 0;
            for (ShadeSpatialContrast.Reading r : cards) {
                stackCost += r.area() * card(whole, r, onStack.material(), onStack.weight()).plate();
                wholeCost += r.area() * card(whole, r, onWhole.material(), onWhole.weight()).plate();
            }
            assertTrue("gen " + (int) gen[0][0] + " stack " + stackCost + " whole " + wholeCost, stackCost <= wholeCost);
        }
    }

    // ---- homogeneous backdrops: R5g identity ----

    /**
     * White, black and greys: the stack basis gives the same decision as the whole viewport (R5g) and no
     * text line gets a plate. Nothing changes where the backdrop is uniform.
     */
    @Test public void uniformBackdropsKeepTheR5gDecisionAndNoPlate() {
        for (int rgb : new int[] {0xffffff, 0x000000, 0x808080, 0x606060, 0xa0a0a0, 0xc0c0c0, 0x404040, 0x2a3f5a}) {
            ToneGrid g = uniform(rgb);
            ShadePerceptualPolicy.Sample whole = whole(g);
            ShadePerceptualPolicy.Sample stack = whole.with(ShadeSpatialContrast.aggregate(ShadeSpatialContrast.stack(g, STACK)));
            ShadePerceptualPolicy.Choice a = acquire(whole), b = acquire(stack);
            String id = Integer.toHexString(rgb);
            assertEquals(id, a.material().veil, b.material().veil);
            assertEquals(id, a.material().swap, b.material().swap);
            assertEquals(id, a.material().light, b.material().light);
            for (int[] text : TEXT) {
                float plate = card(whole, ShadeSpatialContrast.Reading.of(null, "text", g.region(text)), b.material(), b.weight()).plate();
                assertEquals(id, 0f, plate, 0f);
            }
        }
    }

    // ---- lifecycle: nothing carried between evaluations ----

    /**
     * The plate is a function of where the text is now: moved over the bright part and back, it takes
     * the value of each place at once, both ways (no hysteresis, no confirmation, no memory), and the
     * same inputs always give the same plate.
     */
    @Test public void plateFollowsThePositionWithoutMemory() throws Exception {
        ToneGrid g = soundcloud(false);
        ShadePerceptualPolicy.Sample whole = whole(g);
        ShadePerceptualPolicy.Choice c = acquire(whole.with(ShadeSpatialContrast.aggregate(ShadeSpatialContrast.stack(g, STACK))));
        // A one-line text block slid across the stack: the darkest and the brightest place it can be.
        int[] darkSide = null, brightSide = null;
        float atDark = Float.MAX_VALUE, atBright = -1f;
        for (int y = STACK[1]; y + 80 <= STACK[3]; y += 40) for (int x = STACK[0]; x + 400 <= STACK[2]; x += 100) {
            int[] r = {x, y, x + 400, y + 80};
            float p = plateAt(g, whole, c, r);
            if (p < atDark) { atDark = p; darkSide = r; }
            if (p > atBright) { atBright = p; brightSide = r; }
        }
        assertEquals("over the dark side none", 0f, atDark, 0f);
        assertTrue("over the bright side a light plate: " + atBright, atBright > 0f && atBright <= .25f);
        for (int i = 0; i < 3; i++) {
            assertEquals(atDark, plateAt(g, whole, c, darkSide), 0f);
            assertEquals(atBright, plateAt(g, whole, c, brightSide), 0f);
        }
    }
    private static float plateAt(ToneGrid g, ShadePerceptualPolicy.Sample whole, ShadePerceptualPolicy.Choice c, int[] rect) {
        return ShadeSpatialContrast.plate(whole, ShadeSpatialContrast.Reading.of(null, "text", g.region(rect)), c.material(), M, c.weight(), false, GAIN);
    }

    /**
     * A list reordered, or the same content height reached through another order, gives the same
     * common decision: the basis is the set of areas, not their order or the identity of the cards.
     */
    @Test public void reorderedStackGivesTheSameDecision() {
        float[][] gen = R5H[1];
        ShadePerceptualPolicy.Sample whole = new ShadePerceptualPolicy.Sample(1000, gen[0][1], gen[0][2], gen[0][1], gen[0][1], gen[0][1]);
        List<ShadeSpatialContrast.Reading> cards = new ArrayList<>();
        for (int k = 1; k < gen.length; k++) cards.add(grey(gen[k][0], gen[k][1], gen[k][2], gen[k][3]));
        Material first = acquire(whole.with(ShadeSpatialContrast.aggregate(cards))).material();
        for (long seed = 1; seed <= 5; seed++) {
            List<ShadeSpatialContrast.Reading> shuffled = new ArrayList<>(cards);
            Collections.shuffle(shuffled, new java.util.Random(seed));
            Material m = acquire(whole.with(ShadeSpatialContrast.aggregate(shuffled))).material();
            assertEquals(first.veil, m.veil);
            assertEquals(first.swap, m.swap);
        }
    }

    /** The stack's region of the fixture mirrored: the same areas on the other side give the mirrored basis. */
    @Test public void regionIsReadFromTheCapturedCells() throws Exception {
        ToneGrid g = soundcloud(false), mirror = soundcloud(true);
        int[] mirrored = {1440 - STACK[2], STACK[1], 1440 - STACK[0], STACK[3]};
        ShadePerceptualPolicy.Legibility a = ShadeSpatialContrast.aggregate(ShadeSpatialContrast.stack(g, STACK));
        ShadePerceptualPolicy.Legibility b = ShadeSpatialContrast.aggregate(ShadeSpatialContrast.stack(mirror, mirrored));
        assertEquals(a.lightLuma(), b.lightLuma(), .03f);
        assertEquals(a.darkLuma(), b.darkLuma(), .03f);
        assertTrue(ShadeSpatialContrast.stack(g, null).isEmpty());
        assertNull(ShadeSpatialContrast.aggregate(Collections.emptyList()));
    }

    // ---- plate arithmetic ----

    /** The alpha closes the margin exactly (to one step), for both inks, and never passes PLATE_MAX. */
    @Test public void plateClosesTheMarginWithinItsSteps() {
        for (float margin = -.30f; margin <= .05f; margin += .005f) {
            for (boolean light : new boolean[] {true, false}) {
                float a = ShadeSpatialContrast.alphaFor(margin, M, light);
                if (margin >= -1e-4f) { assertEquals(0f, a, 0f); continue; }
                assertTrue(a > 0f && a <= ShadeSpatialContrast.PLATE_MAX);
                float body = light ? M.cap() - margin : M.lift() + margin;
                float after = ShadeSpatialContrast.underPlate(body, a, !light);
                if (a < ShadeSpatialContrast.PLATE_MAX) {
                    assertTrue(margin + " " + a, light ? after <= M.cap() + 1e-4f : after >= M.lift() - 1e-4f);
                    float less = ShadeSpatialContrast.underPlate(body, a - ShadeSpatialContrast.PLATE_STEP, !light);
                    assertTrue("smallest step " + margin, light ? less > M.cap() - 1e-4f : less < M.lift() + 1e-4f);
                }
            }
        }
    }

    /** Under HDR (display dim) the plate is computed on the dimmed body: finite and closing the margin. */
    @Test public void hdrBodyIsJudgedDimmed() {
        ShadePerceptualPolicy.Model hdr = new ShadePerceptualPolicy.Model(true, 0x00ffffff, 0x14ffffff, .55f, .45f, .25f, .15f,
                true, 1f, 1f, ShadePerceptualPolicy.displayDim(2f));
        ShadePerceptualPolicy.Sample whole = new ShadePerceptualPolicy.Sample(1000, .46f, .74f, .46f, .46f, .46f);
        ShadeSpatialContrast.Reading bright = grey(40000, .75f, .60f, .85f);
        Material m = new Material(0x40000000, false, false);
        float sdr = ShadeSpatialContrast.margin(whole, bright, m, M, .25f, false, GAIN);
        float dim = ShadeSpatialContrast.margin(whole, bright, m, hdr, .25f, false, GAIN);
        assertTrue("HDR dims the body: " + sdr + " " + dim, dim > sdr);
        float a = ShadeSpatialContrast.plate(whole, bright, m, hdr, .25f, false, GAIN);
        assertTrue(Float.isFinite(a) && a <= ShadeSpatialContrast.plate(whole, bright, m, M, .25f, false, GAIN));
    }
}
