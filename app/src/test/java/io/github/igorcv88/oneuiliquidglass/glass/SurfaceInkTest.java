package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * PR 235 R5d: the ink of surfaces that own their body (SurfaceInk), on the R5c CONTRAST frame
 * (t=33.5 s, gen 28, dark ink for the scene, dark theme: the native ink is light). Patches measured on
 * the recording, rough medians: media body 46/41/43, ordinary card 163/158/153, footer pill 40/40/40.
 */
public final class SurfaceInkTest {
    private static final boolean NATIVE_LIGHT = true;
    private static final float SCENE = .4909f;
    /** The refracting card body under the media art at gen 28: backdrop 0.49 x dim gain 0.92. */
    private static final float GLASS = .4909f * .92f;

    private static float grey(int v) { return v / 255f; }

    /** The recorded patches: white wins on the media body and the footer, black on the ordinary card. */
    @Test public void recordedPatchesTakeTheReadableInk() {
        float media = SurfaceInk.luma(grey(46), grey(41), grey(43));
        float card = SurfaceInk.luma(grey(163), grey(158), grey(153));
        assertEquals(SurfaceInk.Decision.LIGHT, SurfaceInk.onBody(media, null));
        assertEquals(SurfaceInk.Decision.DARK, SurfaceInk.onBody(card, null));
        assertTrue(SurfaceInk.whiteContrast(media) > 9f && SurfaceInk.blackContrast(media) < 2f);
        assertTrue(SurfaceInk.blackContrast(card) > 6f && SurfaceInk.whiteContrast(card) < 3f);
    }

    /** A dark art at the configured 70% over the gen-28 glass keeps light text (black was 1.5:1 on device). */
    @Test public void darkArtAtSeventyPercentKeepsLightInk() {
        SurfaceInk.Decision d = SurfaceInk.media(.10f, .70f, GLASS, null);
        assertEquals(SurfaceInk.Decision.LIGHT, d);
        assertFalse("no swap of the native light text", SurfaceInk.swap(d, NATIVE_LIGHT, true));
    }

    /** A light art at 70% takes dark ink, whatever the scene says. */
    @Test public void lightArtTakesDarkInk() {
        SurfaceInk.Decision d = SurfaceInk.media(.85f, .70f, GLASS, null);
        assertEquals(SurfaceInk.Decision.DARK, d);
        assertTrue(SurfaceInk.swap(d, NATIVE_LIGHT, false));
    }

    /** Opacity: an opaque art is Samsung's own (native ink); below OWNED the glass dominates (scene). */
    @Test public void opacityDecidesWhoOwnsTheBody() {
        assertEquals(SurfaceInk.Decision.NATIVE, SurfaceInk.media(.85f, 1f, GLASS, null));
        assertEquals(SurfaceInk.Decision.SCENE, SurfaceInk.media(.10f, .40f, GLASS, null));
        assertEquals(SurfaceInk.Decision.SCENE, SurfaceInk.media(.85f, .25f, GLASS, null));
        assertTrue(SurfaceInk.swap(SurfaceInk.Decision.SCENE, NATIVE_LIGHT, true));
        assertFalse(SurfaceInk.swap(SurfaceInk.Decision.NATIVE, NATIVE_LIGHT, true));
    }

    /** An art whose image could not be read keeps Samsung's ink once it owns the body. */
    @Test public void unreadArtKeepsNativeInk() {
        assertEquals(SurfaceInk.Decision.NATIVE, SurfaceInk.media(Float.NaN, .70f, GLASS, null));
        assertEquals(SurfaceInk.Decision.LIGHT, SurfaceInk.media(.10f, .70f, Float.NaN, null));
    }

    /** Rebinding through art luminances: one change of side, held near the crossing (no flicker). */
    @Test public void artRebindsChangeSideOnceAndHoldNearTheCrossing() {
        SurfaceInk.Decision d = null;
        int flips = 0;
        for (float art = .05f; art <= .95f; art += .01f) {
            SurfaceInk.Decision next = SurfaceInk.media(art, .70f, GLASS, d);
            if (d != null && next != d) flips++;
            d = next;
        }
        assertEquals(1, flips);
        // Back and forth across the crossing by a little: the first side holds.
        SurfaceInk.Decision held = SurfaceInk.media(.40f, .70f, GLASS, null);
        for (float art : new float[] {.42f, .38f, .44f, .36f, .43f}) assertEquals(held, SurfaceInk.media(art, .70f, GLASS, held));
    }

    /** The footer's actions on their own 40/40/40 pill keep light labels at every intermediate scene. */
    @Test public void footerPillKeepsItsOwnInk() {
        int pill = 0xff282828;
        for (float back = .30f; back <= .70f; back += .02f) {
            SurfaceInk.Decision d = SurfaceInk.onFill(pill, back, null);
            assertEquals(back + "", SurfaceInk.Decision.LIGHT, d);
            assertFalse(SurfaceInk.swap(d, NATIVE_LIGHT, true));
        }
        assertEquals(SurfaceInk.Decision.LIGHT, SurfaceInk.onFill(pill, Float.NaN, null));
    }

    /** A light pill takes dark labels; a thin or absent fill leaves the scene's decision (ordinary text). */
    @Test public void lightPillAndThinFills() {
        assertEquals(SurfaceInk.Decision.DARK, SurfaceInk.onFill(0xffe4e4e4, SCENE, null));
        assertEquals(SurfaceInk.Decision.SCENE, SurfaceInk.onFill(0x30ffffff, SCENE, null));
        assertEquals(SurfaceInk.Decision.SCENE, SurfaceInk.onFill(0, SCENE, null));
        // An ordinary card's text (no fill) keeps the scene's dark ink: black on the light card stays.
        assertTrue(SurfaceInk.swap(SurfaceInk.onFill(0, SCENE, null), NATIVE_LIGHT, true));
        // Translucent fill over an unknown back: not owned.
        assertEquals(SurfaceInk.Decision.SCENE, SurfaceInk.onFill(0xa0282828, Float.NaN, null));
    }

    /** Light theme (native dark ink): the same bodies map to the mirrored swaps. */
    @Test public void lightThemeMapping() {
        assertTrue(SurfaceInk.swap(SurfaceInk.Decision.LIGHT, false, false));
        assertFalse(SurfaceInk.swap(SurfaceInk.Decision.DARK, false, true));
    }
}
