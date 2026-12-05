package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import org.junit.Test;

/**
 * Round 13, P0-A: Depth is the collection's preference. Collection A/B/C/D with only A saved:
 * every scene shown with another layout is measured again, once, in both directions; the solver's
 * scene argument and the scene token share one namespace.
 */
public class DepthPolicyTest {
    static String scene(String id) {
        return "s" + Integer.toHexString(id.hashCode());
    }

    @Test public void solverSceneAndSceneTokenShareTheNamespace() {
        // Physical log: token sa79e9f36 and solver scene#a79e9f36 for the same photo.
        assertEquals(scene("photo-A"), DepthPolicy.token("photo-A"));
        assertNull(DepthPolicy.token(null));
    }

    @Test public void onlySavedSceneMeasuredOthersAreMeasuredWhenShown() {
        DepthPolicy p = new DepthPolicy();
        String a = scene("A"), b = scene("B"), c = scene("C"), d = scene("D");
        // Save in the editor: SystemUI measured only A, with Depth.
        p.solved(a, DepthPolicy.DEPTH);
        assertFalse("A already has the Depth layout", p.needsMeasure(a, true));
        for (String s : new String[] {b, c, d}) {
            assertTrue("shown with Samsung's heights: measured again", p.needsMeasure(s, true));
            p.solved(s, DepthPolicy.DEPTH);
        }
        // Second lap A->B->C->D->A: nothing more to do (no remeasure per wake).
        for (String s : new String[] {a, b, c, d, a}) assertFalse(p.needsMeasure(s, true));
    }

    @Test public void depthOffRestoresSamsungPerScene() {
        DepthPolicy p = new DepthPolicy();
        String a = scene("A"), b = scene("B");
        p.solved(a, DepthPolicy.DEPTH);
        p.solved(b, DepthPolicy.DEPTH);
        // Toggle off measures the scene on screen (A) natively.
        p.solved(a, DepthPolicy.SAMSUNG);
        assertFalse(p.needsMeasure(a, false));
        assertTrue("B still has Depth heights: Samsung's come back when shown", p.needsMeasure(b, false));
    }

    @Test public void staleSceneMeasuredAgainEvenIfManagerSkippedIt() {
        DepthPolicy p = new DepthPolicy();
        String b = scene("B");
        p.solved(b, DepthPolicy.SAMSUNG);   // measured before the policy (editor on defaults)
        assertTrue(p.needsMeasure(b, true));
    }

    @Test public void attemptsAreBoundedWhenTheSolverDoesNotAnswer() {
        DepthPolicy p = new DepthPolicy();
        String c = scene("C");
        int asked = 0;
        for (int i = 0; i < 10; i++) if (p.needsMeasure(c, true)) asked++;
        assertEquals(DepthPolicy.MAX_ATTEMPTS, asked);
        // An answer resets the budget for the other layout.
        p.solved(c, DepthPolicy.DEPTH);
        assertFalse(p.needsMeasure(c, true));
        assertTrue(p.needsMeasure(c, false));
    }

    @Test public void neverUsedDepthLeavesSamsungUntouched() {
        DepthPolicy p = new DepthPolicy();
        assertFalse(p.needsMeasure(scene("A"), false, false));
        assertTrue("Depth used before a restart: unknown scenes get Samsung's heights back",
                p.needsMeasure(scene("A"), false, true));
        assertTrue("Depth on: always", p.needsMeasure(scene("B"), true, false));
    }

    /** Round 14: 35f9364f logged heights=null and was taken as measured. */
    @Test public void answerWithoutHeightsLeavesTheSceneUnconfirmed() {
        DepthPolicy p = new DepthPolicy();
        String s = scene("35f9364f");
        p.solved(s, DepthPolicy.DEPTH);
        p.unconfirmed(s);
        assertNull(p.measured(s));
        assertTrue("asked again", p.needsMeasure(s, true));
    }

    @Test public void exhaustedAttemptsRearmAfterAPauseBoundedAndOnANewOwner() {
        DepthPolicy p = new DepthPolicy();
        long[] now = {0};
        p.clock(() -> now[0]);
        String s = scene("C");
        assertTrue(p.needsMeasure(s, true));
        assertTrue(p.needsMeasure(s, true));
        assertFalse("bounded", p.needsMeasure(s, true));
        now[0] += DepthPolicy.REARM_MS - 1;
        assertFalse(p.needsMeasure(s, true));
        int rearmed = 0;
        for (int i = 0; i < 10; i++) {
            now[0] += DepthPolicy.REARM_MS;
            if (p.needsMeasure(s, true)) rearmed++;
            p.needsMeasure(s, true); // the exhausted call that starts the next pause
        }
        assertEquals("never a loop: a few re-arms, then wait for an owner or an answer",
                DepthPolicy.MAX_REARMS, rearmed);
        p.ownerChanged();
        assertTrue("recreated owner: attempts start over", p.needsMeasure(s, true));
        p.solved(s, DepthPolicy.DEPTH);
        assertFalse(p.needsMeasure(s, true));
    }

    @Test public void wakeEpochTokensAreLeftToTheToggle() {
        DepthPolicy p = new DepthPolicy();
        assertFalse(p.needsMeasure("w34", true));
        assertFalse(p.needsMeasure(null, true));
    }

    @Test public void staticWallpaperKeepsItsEpochAcrossQuickWakes() {
        assertTrue("unknown type: every wake", WallpaperScene.advanceEpoch(WallpaperScene.TYPE_UNKNOWN, 0));
        assertTrue("rotating collection: every wake", WallpaperScene.advanceEpoch(3, 0));
        assertFalse("static/layered: cache kept", WallpaperScene.advanceEpoch(7, 5_000));
        assertFalse(WallpaperScene.advanceEpoch(0, 60_000));
        assertFalse("expiry revalidates, it does not invalidate", WallpaperScene.advanceEpoch(7, WallpaperScene.STATIC_REFRESH_MS));
        assertEquals(WallpaperScene.WakeAction.REVALIDATE, WallpaperScene.wakeAction(7, WallpaperScene.STATIC_REFRESH_MS));
        assertEquals(WallpaperScene.WakeAction.KEEP, WallpaperScene.wakeAction(7, 5_000));
        assertEquals(WallpaperScene.WakeAction.ADVANCE, WallpaperScene.wakeAction(3, WallpaperScene.STATIC_REFRESH_MS));
    }

    /** R19: a native edit rewrote the scene's heights under the same scene id. */
    @Test public void appliedHeightsThatDifferFromTheConfirmedOnesMeasureTheSceneAgain() {
        DepthPolicy p = new DepthPolicy();
        java.util.List<Float> depth = java.util.List.of(1.3233f, 1.3233f, 1.3233f, 1.3233f, 1.3233f);
        p.solved("sa30cf2ff", DepthPolicy.DEPTH, depth);
        assertEquals(DepthPolicy.Applied.MATCH, p.applied("sa30cf2ff", depth));
        assertFalse(p.needsMeasure("sa30cf2ff", true));
        assertEquals(DepthPolicy.Applied.MISMATCH, p.applied("sa30cf2ff", java.util.List.of(1.0f, 1.6f, 1.6f, 1.2f, 1.0f)));
        assertTrue("measured again", p.needsMeasure("sa30cf2ff", true));
        assertEquals("nothing to compare", DepthPolicy.Applied.UNKNOWN, p.applied("sNone", depth));
        p.solved("sX", DepthPolicy.DEPTH, depth);
        assertEquals("not height factors", DepthPolicy.Applied.UNKNOWN, p.applied("sX", java.util.List.of(300f, 300f, 300f, 300f, 300f)));
        assertEquals("other count", DepthPolicy.Applied.UNKNOWN, p.applied("sX", java.util.List.of(1.3f)));
    }

    /**
     * R20 (E3: MISMATCH on sf548b774 with [1.58,1,1,1,1.58] during the editor's scene changes):
     * heights that are another scene's confirmed heights belong to a transition, not to a native
     * rewrite of this scene; the scene keeps its state and is not measured again.
     */
    @Test public void anotherScenesHeightsAreATransitionNotAMismatch() {
        DepthPolicy p = new DepthPolicy();
        java.util.List<Float> a = java.util.List.of(1.32f, 1.32f, 1.32f, 1.32f, 1.32f);
        java.util.List<Float> b = java.util.List.of(1.83f, 1.83f, 1.83f, 1.83f, 1.83f);
        p.solved("sA", DepthPolicy.DEPTH, a);
        p.solved("sB", DepthPolicy.DEPTH, b);
        assertEquals(DepthPolicy.Applied.OTHER_SCENE, p.applied("sA", b));
        assertFalse("sA keeps its measurement", p.needsMeasure("sA", true));
        assertEquals(DepthPolicy.Applied.MATCH, p.applied("sA", a));
        assertEquals("a real native rewrite still measures again",
                DepthPolicy.Applied.MISMATCH, p.applied("sA", java.util.List.of(1.58f, 1f, 1f, 1f, 1.58f)));
    }

    /** The scene seen when Samsung applied the heights must still be on screen when they are compared. */
    @Test public void comparisonNeedsTheSameSceneOnBothSides() {
        assertTrue(DepthPolicy.sameScene("sA", "sA"));
        assertFalse("changed between the spring and the check", DepthPolicy.sameScene("sA", "sB"));
        assertFalse(DepthPolicy.sameScene(null, "sA"));
    }

    @Test public void nativeSaveInvalidatesPreviousHeightEvidence() {
        DepthPolicy p = new DepthPolicy();
        java.util.List<Float> h = java.util.List.of(2f, 2f, 2f, 2f, 2f);
        p.solved("sA", DepthPolicy.DEPTH, h);
        p.wallpaperSaved();
        assertEquals(DepthPolicy.Applied.UNKNOWN, p.applied("sA", h));
        assertTrue(p.needsMeasure("sA", true));
    }
}
