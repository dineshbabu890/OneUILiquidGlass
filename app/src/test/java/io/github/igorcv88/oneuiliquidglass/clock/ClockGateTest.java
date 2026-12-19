package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.app.Activity;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Admission during native animations, per-reason gating and the geometry continuity contract. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ClockGateTest {
    @Test public void lockClockAlignsBeforeDozeFlagsCatchUpWithoutChangingMaterial() {
        String stale = ClockGate.phase(true, 1f, android.view.Display.STATE_ON);
        assertEquals(ClockGate.AOD, stale);
        assertTrue(ClockGate.alignDuringWake(stale, false, true));
        assertTrue(ClockGate.alignDuringWake(stale, true, true));
        assertFalse(ClockGate.alignDuringWake(stale, true, false));
        assertFalse(ClockGate.alignDuringWake(stale, false, false));
        assertTrue(ClockGate.alignDuringWake(ClockGate.TRANSITION, true, false));
        assertTrue(ClockGate.alignDuringWake(ClockGate.TRANSITION, false, true));
        assertFalse(ClockGate.alignDuringWake(ClockGate.TRANSITION, false, false));
        assertEquals(152f, 245.5f + LockLayout.visualShift(245.5f, 152f, 160f, 1f), .01f);
    }

    private TextView attached(FrameLayout[] parentOut) {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout parent = new FrameLayout(activity);
        TextView text = new TextView(activity);
        parent.addView(text);
        activity.setContentView(parent);
        parentOut[0] = parent;
        return text;
    }

    @Test public void partialAlphaOnTheSlotOrAnAncestorIsAdmitted() {
        FrameLayout[] parent = new FrameLayout[1];
        TextView text = attached(parent);
        assertNull(ClockGate.view(text));
        // Gesture / notification / shortcut animations: the RenderNode applies this alpha to the glass.
        parent[0].setAlpha(.35f);
        text.setAlpha(.6f);
        assertNull("alpha must not reject glass", ClockGate.view(text));
        parent[0].setAlpha(0f);
        assertNull("fully transparent is still the native contract (RenderNode alpha)", ClockGate.view(text));
    }

    @Test public void eachCauseHasItsOwnReason() {
        FrameLayout[] parent = new FrameLayout[1];
        TextView text = attached(parent);
        parent[0].setVisibility(View.INVISIBLE);
        assertEquals("visibility", ClockGate.view(text));
        parent[0].removeView(text);
        assertEquals("detached", ClockGate.view(text));
        // Round 12: doze and the collapse/expand animation are phases, not rejections.
        assertNull(ClockGate.owner(true, 0f, false, "LOCK_SCREEN"));
        assertNull(ClockGate.owner(false, .3f, false, "LOCK_SCREEN"));
        assertEquals("mediaExpanded", ClockGate.owner(false, 0f, true, "LOCK_SCREEN"));
        assertEquals("AOD category only while dozing", "category", ClockGate.owner(false, 0f, false, "AOD"));
        assertNull(ClockGate.owner(true, 1f, false, "AOD"));
        assertEquals("category", ClockGate.owner(false, 0f, false, "SUB_UI"));
        assertNull(ClockGate.owner(false, 0f, false, "LOCK_SCREEN"));
        assertTrue(ClockGate.transientReason("visibility"));
        assertTrue(ClockGate.transientReason("keyguard"));
        assertFalse(ClockGate.transientReason("category"));
    }

    @Test public void lifecyclePhasesFollowDozeAndDisplayState() {
        int on = android.view.Display.STATE_ON, doze = android.view.Display.STATE_DOZE,
                suspend = android.view.Display.STATE_DOZE_SUSPEND;
        assertEquals(ClockGate.AWAKE, ClockGate.phase(false, 0f, on));
        assertEquals("collapsing on screen-off", ClockGate.TRANSITION, ClockGate.phase(false, .4f, on));
        assertEquals("expanding on wake", ClockGate.TRANSITION, ClockGate.phase(true, .6f, on));
        assertEquals(ClockGate.AOD, ClockGate.phase(true, 1f, on));
        assertEquals(ClockGate.AOD, ClockGate.phase(true, 1f, doze));
        assertEquals("static AOD frame", ClockGate.AOD, ClockGate.phase(false, 0f, suspend));
    }

    @Test public void repositionTriggersOnTranslationAndScaleOnly() {
        float[] a = {1, 0, 100, 0, 1, 200, 0, 0, 1};
        assertFalse(ClockHooks.moved(a, a.clone()));
        float[] subpixel = a.clone();
        subpixel[2] += .1f;
        assertFalse("sub-quarter-pixel jitter is not a re-record", ClockHooks.moved(a, subpixel));
        float[] slid = a.clone();
        slid[5] += 3f;
        assertTrue(ClockHooks.moved(a, slid));
        float[] scaled = a.clone();
        scaled[0] = scaled[4] = .97f;
        assertTrue(ClockHooks.moved(a, scaled));
    }

    @Test public void minuteChangeHitsTheCacheAndTheBudgetEvictsLeastRecent() {
        ClockHooks.GeometryCache cache = new ClockHooks.GeometryCache(3 * 2 * 16 * 16 * 4);
        for (int digit = 0; digit < 3; digit++) cache.put(digit, geometry());
        assertNotNull("next minute's digit is ready", cache.get(1));
        cache.get(0);
        cache.put(3, geometry());
        assertEquals(3, cache.size());
        assertTrue(cache.bytes() <= 3 * 2 * 16 * 16 * 4);
        assertNull("least recently used is evicted", cache.get(2));
        assertNotNull(cache.get(0));
        assertNotNull(cache.get(3));
    }

    @Test public void flatGeometryNeverDisplacesNorLights() {
        GlyphGlass.Geometry flat = GlyphGlass.flat();
        int distance = flat.distance().getPixel(0, 0), thickness = flat.thickness().getPixel(0, 0);
        float depth = (distance >> 16 & 0xff) * ContourDistance.RANGE / 255f;
        float half = (thickness >> 16 & 0xff) * ContourDistance.RANGE / 255f;
        float bevel = Math.max(GlyphGlass.BEVEL_MIN, Math.min(GlyphGlass.BEVEL_MAX, half * GlyphGlass.BEVEL_RATIO));
        assertTrue("deeper than its bevel: no shift, no rim band", depth >= bevel);
        assertEquals(0f, GlyphGlass.shift(depth, bevel), 0f);
    }

    private static GlyphGlass.Geometry geometry() {
        Bitmap a = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        Bitmap b = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        return new GlyphGlass.Geometry(a, b, 0, 0, 1, 4);
    }
}
