package io.github.igorcv88.oneuiliquidglass.hooks;

import org.junit.Test;
import static org.junit.Assert.*;

public final class EligibilityTest {
    @Test public void onlyLockscreenCardsTakeTheLockscreenOptics() {
        assertTrue(Eligibility.keyguardOptics(Eligibility.BAR_KEYGUARD, false));
        assertTrue(Eligibility.keyguardOptics(Eligibility.BAR_SHADE_LOCKED, null));
        // A card arriving on the idle lockscreen is born with the lockscreen material, even while
        // it is still in its heads-up state; elsewhere a heads-up keeps the established one.
        assertTrue(Eligibility.keyguardOptics(Eligibility.BAR_KEYGUARD, true));
        assertFalse(Eligibility.keyguardOptics(Eligibility.BAR_SHADE_LOCKED, true));
        assertFalse(Eligibility.keyguardOptics(0, true));
        assertFalse(Eligibility.keyguardOptics(0, false));
        assertFalse(Eligibility.keyguardOptics(null, false));
    }
    @Test public void attachedHardwareIdleRowCanRender() {
        assertTrue(Eligibility.glass(true, true, true));
        assertNull(Eligibility.reason(true, true, true));
    }
    @Test public void probeNeverChangesRendering() {
        assertFalse(Eligibility.glass(false, true, true));
        assertEquals("disabled", Eligibility.reason(false, false, false));
    }
    @Test public void detachAndSoftwareKeepNativeBackground() {
        assertEquals("detached", Eligibility.reason(true, false, true));
        assertEquals("software", Eligibility.reason(true, true, false));
    }
    @Test public void surfaceLabelPrefersHeadsUpThenLockscreenThenShade() {
        assertEquals("headsup", Eligibility.surface(true, true, true));
        assertEquals("lockscreen", Eligibility.surface(false, true, false));
        assertEquals("shade", Eligibility.surface(false, false, true));
        assertEquals("unknown", Eligibility.surface(null, null, null));
    }
    /** Regression: a heads-up arriving while the shade is open sampled the home screen behind the shade. */
    @Test public void headsUpInsideTheOpenShadeSharesTheShadeBackdrop() {
        assertTrue(Eligibility.sharedBackdrop(true, false));
        assertFalse(Eligibility.captureSurface(true, false, true));
        assertFalse(Eligibility.captureSurface(true, null, true));
    }
    @Test public void pinnedHeadsUpOverAnAppAndLockscreenRowsCapture() {
        assertTrue(Eligibility.captureSurface(true, false, false));
        assertTrue(Eligibility.captureSurface(true, null, null));
        assertTrue(Eligibility.captureSurface(false, true, true));
        assertTrue(Eligibility.captureSurface(null, true, false));
    }
    @Test public void plainShadeRowsNeverCapture() {
        assertFalse(Eligibility.captureSurface(false, false, true));
        assertFalse(Eligibility.captureSurface(false, false, false));
        assertFalse(Eligibility.captureSurface(null, null, null));
    }
    @Test public void unknownKeyguardStateDoesNotShare() {
        assertFalse(Eligibility.sharedBackdrop(true, null));
        assertFalse(Eligibility.sharedBackdrop(false, false));
        assertFalse(Eligibility.sharedBackdrop(null, false));
    }
    /** Regression: a partial pull-down on the lockscreen marked rows off the keyguard and dropped their lens. */
    @Test public void lockscreenKeepsTheLensWhateverTheRowSays() {
        assertTrue(Eligibility.lens(Eligibility.BAR_KEYGUARD, true, false));
        assertFalse(Eligibility.lens(2, true, false));
        assertFalse(Eligibility.lens(0, true, false));
        assertTrue(Eligibility.lens(0, false, false));
        assertTrue(Eligibility.lens(null, true, true));
        assertFalse(Eligibility.lens(null, true, false));
    }
    @Test public void expandedLockedShadeDoesNotKeepLockscreenOptics() {
        assertTrue(Eligibility.sharedBackdrop(true, true, Eligibility.BAR_SHADE_LOCKED));
        assertFalse(Eligibility.lens(Eligibility.BAR_SHADE_LOCKED, true, true));
        assertFalse(Eligibility.keyguardOptics(Eligibility.BAR_SHADE_LOCKED, false, true));
        assertFalse(Eligibility.sharedBackdrop(false, true, Eligibility.BAR_SHADE_LOCKED));
        assertTrue(Eligibility.lens(Eligibility.BAR_SHADE_LOCKED, false, true));
        // Previous regression fix: a partial pull-down in KEYGUARD keeps its lens.
        assertTrue(Eligibility.lens(Eligibility.BAR_KEYGUARD, true, false));
        assertTrue(Eligibility.keyguardOptics(Eligibility.BAR_KEYGUARD, false, true));
    }
    @Test public void nowBarSharedEdgeExperimentIsScopedToTaggedKeyguardNotifications() {
        // The existing compositor edge remains the owner unless the user explicitly asks for A/B.
        assertTrue(Eligibility.compositorOwnsEdge(true, true, true, true, false));
        // Now Bar optical overlay replaces that edge only on a confirmed, tagged KG lens card.
        assertFalse(Eligibility.compositorOwnsEdge(true, true, true, true, true));
        // The shade and pop-ups must keep their previous hand-off, including the expanded shade.
        assertTrue(Eligibility.compositorOwnsEdge(true, true, false, true, true));
        assertTrue(Eligibility.compositorOwnsEdge(true, true, true, false, true));
        // Missing SF shader/tag confirmation never suppresses Java optics.
        assertFalse(Eligibility.compositorOwnsEdge(false, true, true, true, false));
        assertFalse(Eligibility.compositorOwnsEdge(true, false, true, true, false));
    }
    @Test public void textToneOnlyWhileGlassIsDrawn() {
        assertTrue(Eligibility.textTone(true, true, false, true));
        // Module disabled with the hooks installed: native text.
        assertFalse(Eligibility.textTone(false, true, false, true));
        // Glass to native background: the material is still held for this frame but the card is
        // no longer eligible (hidden, empty, failed) - no tone, the halo is removed.
        assertFalse(Eligibility.textTone(true, true, false, false));
        // The material failed to draw or compose (GlassDrawable.failed): it draws the native background.
        assertFalse(Eligibility.textTone(true, true, true, true));
        // No material yet: the tone is applied when it is built (material()).
        assertFalse(Eligibility.textTone(true, false, false, true));
    }
    @Test public void preOpenCaptureBelongsToItsGesture() {
        // The pull-down that started at the top edge, finger still down.
        assertTrue(Eligibility.preOpenValid(100, 100, false, 0, 120, 250, 1500));
        // A fling: lifted 150 ms before the opening.
        assertTrue(Eligibility.preOpenValid(100, 100, true, 150, 300, 250, 1500));
        // A tap at the top, lifted long ago, then a launcher pull-down: stale.
        assertFalse(Eligibility.preOpenValid(100, 100, true, 900, 1000, 250, 1500));
        // A new touch went down since (cancelled pull, then another): not this capture.
        assertFalse(Eligibility.preOpenValid(100, 250, false, 0, 200, 250, 1500));
        // Too old, or a clock oddity.
        assertFalse(Eligibility.preOpenValid(100, 100, false, 0, 1600, 250, 1500));
        assertFalse(Eligibility.preOpenValid(100, 100, false, 0, -5, 250, 1500));
    }

    @org.junit.Test public void p3NotificationIncludesBothKeyguardStatesButNotPillOrUnknown() {
        for (int state : new int[] {0, 1, 2}) {
            org.junit.Assert.assertTrue(Eligibility.p3Notification(state, false));
            org.junit.Assert.assertFalse(Eligibility.p3Notification(state, true));
        }
        org.junit.Assert.assertFalse(Eligibility.p3Notification(null, false));
        org.junit.Assert.assertFalse(Eligibility.p3Notification(3, false));
    }

    @org.junit.Test public void wakeParkingRequiresLiveSameWindowAndRealSleepOrExistingLease() {
        org.junit.Assert.assertTrue(Eligibility.parkWake(true,true,true,true,true,false,true,false));
        org.junit.Assert.assertTrue(Eligibility.parkWake(true,true,true,true,true,false,false,true));
        org.junit.Assert.assertFalse(Eligibility.parkWake(true,true,true,true,true,false,false,false));
        org.junit.Assert.assertFalse(Eligibility.parkWake(false,true,true,true,true,false,true,false));
        org.junit.Assert.assertFalse(Eligibility.parkWake(true,false,true,true,true,false,true,false));
        org.junit.Assert.assertFalse(Eligibility.parkWake(true,true,false,true,true,false,true,false));
        org.junit.Assert.assertFalse(Eligibility.parkWake(true,true,true,false,true,false,true,false));
        org.junit.Assert.assertFalse(Eligibility.parkWake(true,true,true,true,false,false,true,false));
        org.junit.Assert.assertFalse(Eligibility.parkWake(true,true,true,true,true,true,true,true));
    }

    /** R18: a lock-screen card fading in at wake keeps its refraction tag; scale always drops it. */
    @Test public void wakeFadeKeepsTheRefractionTagOnlyOnTheLockScreen() {
        assertFalse(Eligibility.untagMotion(false, true, true, true));
        assertTrue("scaled region", Eligibility.untagMotion(true, false, true, true));
        assertTrue("unlocked shade fade", Eligibility.untagMotion(false, true, false, true));
        assertTrue("pull-up fade long after wake", Eligibility.untagMotion(false, true, true, false));
        assertFalse("still", Eligibility.untagMotion(false, false, false, false));
    }

    /** 28/12/2026: a touched lock-screen card (0.99 on both axes) lost its whole compositor lens. */
    @Test public void touchedCardKeepsItsRegion() {
        for (Integer bar : new Integer[]{Eligibility.BAR_KEYGUARD, Eligibility.BAR_SHADE_LOCKED, Eligibility.BAR_SHADE})
            for (float s = 1f; s > 0.9f; s -= 0.001f) assertFalse(bar + " " + s, Eligibility.suspendScaled(false, bar, s, s));
        assertTrue("group sliver", Eligibility.suspendScaled(true, Eligibility.BAR_KEYGUARD, 0.92f, 1f));
        assertFalse("a group's touched card", Eligibility.suspendScaled(true, Eligibility.BAR_KEYGUARD, 0.98f, 0.98f));
        assertTrue("scaled group child", Eligibility.suspendScaled(true, Eligibility.BAR_SHADE, 0.92f, 0.92f));
        assertTrue("squeezed row", Eligibility.suspendScaled(false, Eligibility.BAR_KEYGUARD, 0.92f, 1f));
        assertFalse("shade closing", Eligibility.suspendScaled(false, Eligibility.BAR_SHADE, 0.92f, 1f));
        assertFalse("child at rest", Eligibility.suspendScaled(true, Eligibility.BAR_KEYGUARD, 1f, 1f));
    }

    /** Rows of the 28/12/2026 recording's log: the glass grows with the child, with no step at the release. */
    @Test public void groupChildLensGrowsAsItComesOut() {
        assertEquals("sliver at rest", 0f, Eligibility.childExposure(15, 240, 0, 240), 0f);
        assertEquals("front card", 1f, Eligibility.childExposure(0, 240, 0, Float.NEGATIVE_INFINITY), 0f);
        float before = Eligibility.childExposure(97, 240, 0, 263), after = Eligibility.childExposure(99, 240, 0, 264);
        assertEquals(before, after, 0.02f);
        assertTrue(before > 0.4f && before < 0.6f);
        assertTrue("cut by the group", Eligibility.childExposure(359, 240, 202, 337) < 0.1f);
        assertEquals("open", 1f, Eligibility.childExposure(355, 240, 0, 337), 0f);
    }

    @Test public void arrivingCardKeepsItsBlurPathThroughThePull() {
        assertTrue(Eligibility.shadeDrawable(Eligibility.BAR_SHADE, true, true, true));
        assertFalse("over an app", Eligibility.shadeDrawable(Eligibility.BAR_SHADE, true, true, false));
        assertTrue(Eligibility.shadeDrawable(Eligibility.BAR_SHADE, true, false, false));
        assertFalse("closed", Eligibility.shadeDrawable(Eligibility.BAR_SHADE, false, false, false));
        assertFalse(Eligibility.shadeDrawable(Eligibility.BAR_KEYGUARD, true, false, false));
    }
}
