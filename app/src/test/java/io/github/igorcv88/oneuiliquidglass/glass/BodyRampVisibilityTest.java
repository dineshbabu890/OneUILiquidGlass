package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;

import org.junit.Test;

/**
 * Round R2 of PR 235: the ramp's visibility comes from the owner's view, not from the drawable's
 * last draw. Gen 92 (device, 09/12/2026): 96 BODY_LIFT prepare/0 after the opening and no
 * later-ease, because a settled card in the open shade is not redrawn while nothing changes.
 */
public class BodyRampVisibilityTest {
    private static final float[] GREY = {.5f, .5f, .5f}, DARK = {.1f, .1f, .1f};

    @Test public void reasons() {
        assertNull(BodyRamp.hiddenReason(true, true, true, true, 1f, true));
        assertEquals("noView", BodyRamp.hiddenReason(false, true, true, true, 1f, true));
        assertEquals("detached", BodyRamp.hiddenReason(true, false, true, true, 1f, true));
        assertEquals("window", BodyRamp.hiddenReason(true, true, false, true, 1f, true));
        assertEquals("notShown", BodyRamp.hiddenReason(true, true, true, false, 1f, true));
        // An ancestor's alpha or clip hides a view isShown() still reports.
        assertEquals("alpha", BodyRamp.hiddenReason(true, true, true, true, 0f, true));
        assertEquals("alpha", BodyRamp.hiddenReason(true, true, true, true, Float.NaN, true));
        assertEquals("clipped", BodyRamp.hiddenReason(true, true, true, true, 1f, false));
    }

    @Test public void ownerVisibilityWinsOverTheLastDraw() {
        // Drawn 5 s ago, still on screen: visible (the old rule said hidden).
        assertTrue(BodyRamp.visible(Boolean.TRUE, 1000, 6000));
        // Drawn 10 ms ago but detached/reused: hidden.
        assertFalse(BodyRamp.visible(Boolean.FALSE, 5990, 6000));
        // Unknown owner: the drawable's own rule.
        assertTrue(BodyRamp.visible(null, 5950, 6000));
        assertFalse(BodyRamp.visible(null, 5000, 6000));
        assertFalse(BodyRamp.visible(null, 0, 6000));
    }

    @Test public void settledVisibleRevisionEasesOverLaterMs() {
        BodyRamp r = new BodyRamp();
        r.set(true, DARK, .15f, .14f, false, true, 1000);
        // Five seconds later, not redrawn since, but on screen: a revision eases over 360 ms.
        boolean visible = BodyRamp.visible(Boolean.TRUE, 1100, 6000);
        assertEquals(BodyRamp.LATER_MS, r.set(true, GREY, .005f, .73f, visible, false, 6000), 0f);
        assertTrue(r.easing(6100));
        assertEquals(.15f + (.005f - .15f) * (180f / 360f), r.lift(6180), 1e-4f);
        assertFalse("ends: no infinite ramp", r.easing(6360));
        assertEquals(.005f, r.lift(6400), 0f);
    }

    @Test public void retargetDuringEasingStartsFromWhatIsShown() {
        BodyRamp r = new BodyRamp();
        r.set(true, DARK, .15f, .14f, false, true, 0);
        r.set(true, GREY, 0f, .9f, true, false, 1000);
        float shown = r.lift(1180);
        assertEquals(BodyRamp.LATER_MS, r.set(true, GREY, .08f, .5f, true, false, 1180), 0f);
        assertEquals("no jump", shown, r.lift(1180), 1e-6f);
        assertEquals(.08f, r.lift(1180 + 360), 0f);
    }

    @Test public void hiddenRowIsPreparedAtOnce() {
        BodyRamp r = new BodyRamp();
        r.set(true, DARK, .15f, .14f, true, true, 0);
        assertEquals(0f, r.set(true, GREY, 0f, .9f, BodyRamp.visible(Boolean.FALSE, 0, 2000), false, 2000), 0f);
        assertFalse(r.easing(2000));
        assertEquals(0f, r.lift(2000), 0f);
    }

    @Test public void openingCorrectionKeeps120Ms() {
        BodyRamp r = new BodyRamp();
        r.set(true, DARK, .15f, .14f, true, true, 0);
        assertEquals(BodyRamp.OPENING_MS, r.set(true, GREY, .05f, .5f, true, true, 50), 0f);
    }

    @Test public void sameTargetDoesNotRestartTheRamp() {
        BodyRamp r = new BodyRamp();
        r.set(true, DARK, .15f, .14f, true, true, 0);
        r.set(true, GREY, .05f, .5f, true, false, 1000);
        assertEquals(-1f, r.set(true, GREY, .05f, .5f, true, false, 1100), 0f);
        assertEquals(1000, r.setAt());
    }
}
