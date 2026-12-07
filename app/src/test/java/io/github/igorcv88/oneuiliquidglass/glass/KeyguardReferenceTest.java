package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Round 10: the locked shade keeps the optical result of the lock screen card (its body colour at
 * the origin), not only profile 1's function. Optical checks over distinct backdrops: the card's
 * body is computed as the compositor presents it (KeyguardReference.body, profile 1 with optics 25
 * and the compiled kclift 0.350) plus the reference veil, at the origin and at the destination.
 */
public class KeyguardReferenceTest {
    private static final KeyguardReference.Model M = KeyguardReference.Model.optics25(0.350f, 0.04f);
    private static final float EPS = 1.5f / 255f;

    private static float[] body(float[] c) { float[] o = new float[3]; KeyguardReference.body(M, c, o); return o; }
    private static float[] grey(float v) { return new float[] {v, v, v}; }

    /** The tone map reproduces refract.h on a neutral input, step by step. */
    @Test public void theModelIsProfileOneClear() {
        float c = 0.469f; // R9 Mar: source p50
        float y = c, yt = y + 0.04f * (0.85f - y), d = yt - y;
        float[] expected = new float[3];
        float[] scatter = {0.86f / 0.92744f, 0.94f / 0.92744f, 1.06f / 0.92744f};
        for (int i = 0; i < 3; i++) {
            float v = c + d * scatter[i];
            expected[i] = (1f - (float) Math.pow(1f - v, 1.35f)) * (1f - 0.04f);
        }
        float[] got = body(grey(c));
        for (int i = 0; i < 3; i++) assertEquals(expected[i], got[i], 1e-5f);
        // The lift brightens: the presented body is above the backdrop (R9: 0.449 presented on 0.469
        // was below the model, the evidence of a covered region, not of the model).
        assertTrue(KeyguardReference.luma(got) > c);
    }

    @Test public void theModelIsMonotonic() {
        float prev = -1f;
        for (int i = 0; i <= 100; i++) {
            float l = KeyguardReference.luma(body(grey(i / 100f)));
            assertTrue(l >= prev - 1e-6f);
            prev = l;
        }
    }

    @Test public void theModelNeedsTheAnnouncedLockScreenClear() {
        KeyguardReference.Model m = KeyguardReference.Model.fromAnnouncement("hu:1,kg:1,hl:0.300,kl:0.350,o:25,t:2", 0f);
        assertNotNull(m);
        assertEquals(0.350f, m.lift(), 0f);
        assertNull(KeyguardReference.Model.fromAnnouncement("hu:1,kg:0,kl:0.350", 0f));
        assertNull(KeyguardReference.Model.fromAnnouncement("hu:1,kg:1", 0f));
        assertNull(KeyguardReference.Model.fromAnnouncement("unknown", 0f));
        assertNull(KeyguardReference.Model.fromAnnouncement(null, 0f));
    }

    /**
     * The same card, the same origin, three destinations (dark, bright, coloured): the body presented
     * with the veil equals the origin's body; without it, it follows the destination. The veil's
     * opacity is the smallest that does it, so the backdrop stays visible through the body.
     */
    @Test public void theBodyKeepsTheOriginOverDistinctBackdrops() {
        float[][] origins = {{0.30f, 0.45f, 0.62f}, {0.69f, 0.70f, 0.72f}, {0.47f, 0.47f, 0.47f}};
        float[][] destinations = {{0.08f, 0.10f, 0.14f}, {0.92f, 0.90f, 0.86f}, {0.70f, 0.25f, 0.20f}, {0.20f, 0.55f, 0.30f}};
        float[] color = new float[3], shown = new float[3];
        for (float[] origin : origins) {
            float[] target = body(origin);
            // At the origin the reference is the card itself: nothing is drawn (the lock screen is untouched).
            assertEquals(0f, KeyguardReference.veil(target, body(origin), KeyguardReference.MAX_ALPHA, color), 0f);
            for (float[] dest : destinations) {
                float[] now = body(dest);
                float a = KeyguardReference.veil(target, now, 1f, color);
                KeyguardReference.over(now, a, color, shown);
                for (int i = 0; i < 3; i++) assertEquals(target[i], shown[i], 1e-4f);
                for (int i = 0; i < 3; i++) assertTrue(color[i] >= 0f && color[i] <= 1f);
                // Minimal: any smaller opacity leaves a channel off its target.
                float less = a * 0.9f;
                float[] col2 = new float[3];
                boolean reachable = true;
                for (int i = 0; i < 3; i++) {
                    float c = now[i] + (target[i] - now[i]) / less;
                    if (c < -1e-4f || c > 1f + 1e-4f) reachable = false;
                    col2[i] = c;
                }
                assertTrue("opacity " + a + " is not minimal", !reachable || a < 1e-3f);
            }
        }
    }

    /**
     * R9's two scenes: the card's body over the destination region of the wallpaper differs from the
     * origin by more than a just-noticeable step without the reference, and by less than 1/255 with it
     * (within the opacity cap).
     */
    @Test public void uncompensatedVersusCompensatedAcrossTheOpening() {
        float[][][] scenes = {
            // Mar: card over a bright band at the origin, moved up over the darker sea at the destination.
            {{0.62f, 0.66f, 0.70f}, {0.42f, 0.47f, 0.52f}},
            // Obelisco: the sky at the destination, the stone at the origin.
            {{0.58f, 0.55f, 0.50f}, {0.71f, 0.74f, 0.80f}},
        };
        float[] color = new float[3], shown = new float[3];
        for (float[][] s : scenes) {
            float[] target = body(s[0]), now = body(s[1]);
            float raw = Math.abs(KeyguardReference.luma(now) - KeyguardReference.luma(target));
            assertTrue("the scene must move the body: " + raw, raw > 0.05f);
            float a = KeyguardReference.veil(target, now, KeyguardReference.MAX_ALPHA, color);
            assertTrue(a > 0f && a <= KeyguardReference.MAX_ALPHA);
            KeyguardReference.over(now, a, color, shown);
            for (int i = 0; i < 3; i++) assertEquals(target[i], shown[i], EPS);
            // Transparency: the backdrop's own structure (a +-0.05 ripple) still shows through the body.
            float[] rippled = body(new float[] {s[1][0] + .05f, s[1][1] + .05f, s[1][2] + .05f});
            float[] shownRipple = new float[3];
            KeyguardReference.over(rippled, a, color, shownRipple);
            float kept = (KeyguardReference.luma(shownRipple) - KeyguardReference.luma(shown))
                    / (KeyguardReference.luma(rippled) - KeyguardReference.luma(now));
            assertEquals(1f - a, kept, 1e-3f);
            assertTrue(kept >= 1f - KeyguardReference.MAX_ALPHA - 1e-6f);
        }
    }

    /** Past the cap the correction is partial, never overshoots, and always reduces the error. */
    @Test public void theCapLimitsTheCorrectionWithoutOvershoot() {
        float[] target = body(grey(0.95f)), now = body(grey(0.02f)), color = new float[3], shown = new float[3];
        float a = KeyguardReference.veil(target, now, KeyguardReference.MAX_ALPHA, color);
        assertEquals(KeyguardReference.MAX_ALPHA, a, 0f);
        KeyguardReference.over(now, a, color, shown);
        float before = Math.abs(KeyguardReference.luma(now) - KeyguardReference.luma(target));
        float after = Math.abs(KeyguardReference.luma(shown) - KeyguardReference.luma(target));
        assertTrue(after < before);
        assertTrue(KeyguardReference.luma(shown) <= KeyguardReference.luma(target) + 1e-6f);
    }

    /** End to end on the lock wallpaper's grid: the origin is read at the rest rows, the destination elsewhere. */
    @Test public void theGridGivesOriginAndDestinationFromTheSameWallpaper() {
        int cols = 12, rows = 26, h = 2600;
        float[] cells = new float[cols * rows], rgb = new float[3 * rows];
        for (int r = 0; r < rows; r++) {
            float v = r < 13 ? 0.72f : 0.30f; // bright sky above, dark sea below
            for (int c = 0; c < cols; c++) cells[r * cols + c] = v;
            rgb[3 * r] = v * 0.95f; rgb[3 * r + 1] = v; rgb[3 * r + 2] = Math.min(1f, v * 1.08f);
        }
        ToneGrid grid = LockWallpaperTone.build(cells, rgb, cols, rows, h, 7, 0L);
        float[] origin = new float[3], dest = new float[3];
        assertTrue(grid.color(1800, 2000, origin)); // card at rest, low on the lock screen
        assertTrue(grid.color(400, 600, dest));     // card in the locked shade, near the top
        float[] target = body(origin), now = body(dest), color = new float[3], shown = new float[3];
        float a = KeyguardReference.veil(target, now, KeyguardReference.MAX_ALPHA, color);
        KeyguardReference.over(now, a, color, shown);
        assertEquals(KeyguardReference.luma(target), KeyguardReference.luma(shown), EPS);
        assertTrue(Math.abs(KeyguardReference.luma(now) - KeyguardReference.luma(target)) > 0.2f);
        assertTrue(KeyguardReference.argb(a, color) != 0);
        assertEquals(0, KeyguardReference.argb(0f, color));
    }
}
