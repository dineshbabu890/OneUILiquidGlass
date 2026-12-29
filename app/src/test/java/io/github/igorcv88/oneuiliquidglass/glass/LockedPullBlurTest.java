package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import android.graphics.drawable.Drawable;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The pull of the shade over the lock screen never leaves a card without blur (LockedPullBlur). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LockedPullBlurTest {
    private static final float[] CARD = {81, 81, 81, 81, 81, 81, 81, 81};
    private static final String[] NAMES = {"cached", "lastLogged", "generation", "readAt", "configRevision"};
    private Object previousConfig;
    private final Object[] saved = new Object[NAMES.length];

    private static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @Before public void setUp() throws Exception {
        previousConfig = field(ConfigClient.class, "current").get(null);
        for (int i = 0; i < NAMES.length; i++) saved[i] = field(Tuning.class, NAMES[i]).get(null);
        ShadePanelState.SHADE.reset();
        config("1");
    }

    private static void config(String kgBlur) throws Exception {
        Map<String, String> m = new HashMap<>();
        m.put("sfrefract", "1"); m.put("sf.optics", "31"); m.put("semradius", "0"); m.put("kgblurradius", "12");
        m.put("sf.kgblur", kgBlur);
        field(ConfigClient.class, "current").set(null, m);
        Method refresh = Tuning.class.getDeclaredMethod("refresh");
        refresh.setAccessible(true);
        refresh.invoke(null);
    }

    @After public void tearDown() throws Exception {
        field(ConfigClient.class, "current").set(null, previousConfig);
        for (int i = 0; i < NAMES.length; i++) field(Tuning.class, NAMES[i]).set(null, saved[i]);
        ShadePanelState.SHADE.reset();
    }

    /** The panel as captured: a share radius / full of its blur over the sharp backdrop. */
    private static double total(double lock, int panel, int full) {
        double p = LockedPullBlur.sigma(panel);
        return Math.sqrt(p * p * panel / full + Math.pow(LockedPullBlur.sigma(LockedPullBlur.regionPx(lock, panel, full)), 2));
    }

    @Test public void theTotalBlurNeverFallsBelowBothEnds() {
        for (int region : new int[] {0, 12, 40}) for (float disc : new float[] {0, 24, 48, 96}) for (int full : new int[] {34, 52, 70}) {
            double lock = LockedPullBlur.lockSigma(region, disc), open = LockedPullBlur.sigma(full);
            for (int p = 0; p <= full; p++) {
                int own = LockedPullBlur.regionPx(lock, p, full);
                assertTrue("never RenderEngine's crossfade", own == 0 || own >= 10);
                String at = "p=" + p + " lock=" + lock + " full=" + full;
                assertTrue(at, total(lock, p, full) >= 0.95 * Math.min(lock, open));
                assertTrue("no bump: " + at, total(lock, p, full) <= 1.2 * Math.max(Math.max(lock, open), LockedPullBlur.sigma(10)));
            }
            assertEquals("the open shade keeps its look", 0, LockedPullBlur.regionPx(lock, full, full));
        }
    }

    /** Capture of 28/12, 19:07: panel at 37 of 50 px with 27 % of the sharp wallpaper through it. */
    @Test public void theSharpRemainderOfThePanelIsBlurredByTheRegion() {
        for (float disc : new float[] {0, 24, 48}) {
            double lock = LockedPullBlur.lockSigma(12, disc);
            double own = LockedPullBlur.sigma(LockedPullBlur.regionPx(lock, 37, 50));
            assertTrue("disc=" + disc + " own=" + own, own >= 0.7 * lock);
        }
    }

    @Test public void theDiscFollowsWhatTheCompositorDraws() {
        assertEquals(48f, LockedPullBlur.disc(true, false, 24, 80, 48, 1), 0f);
        assertEquals(24f, LockedPullBlur.disc(true, true, 24, 80, 48, 1), 0f);
        assertEquals(0f, LockedPullBlur.disc(true, false, 24, 80, 48, 0), 0f);
        assertEquals("lens not loaded", 0f, LockedPullBlur.disc(false, false, 24, 80, 48, 1), 0f);
        assertEquals(48f, Tuning.get().kgDisc, 0f);
    }

    @Test public void clearGlassModeTwoIsChosenByTheTagsStrength() {
        assertFalse(LockedPullBlur.clear(0, 1.2f));
        assertTrue(LockedPullBlur.clear(1, 0.4f));
        assertFalse(LockedPullBlur.clear(2, 0.4f));
        assertTrue(LockedPullBlur.clear(2, 1.1f));
    }

    @Test public void aPanelWithoutBlurLeavesNoRegionOnTheOpenShade() {
        assertEquals(0, LockedPullBlur.regionPx(LockedPullBlur.lockSigma(12, 48), 0, 0));
    }

    private static BackgroundBlurBridge lockCard(ShadeRefractContinuityTest.FakeBlur d) throws Exception {
        Constructor<BackgroundBlurBridge> c = BackgroundBlurBridge.class.getDeclaredConstructor(Drawable.class, boolean.class);
        c.setAccessible(true);
        BackgroundBlurBridge b = c.newInstance(d, true);
        b.setInvalidator(() -> { });
        b.update(0, 0, CARD);
        return b;
    }

    @Test public void aSlowPullAndItsReleaseKeepTheCardBlurred() throws Exception {
        ShadeRefractContinuityTest.FakeBlur d = new ShadeRefractContinuityTest.FakeBlur();
        BackgroundBlurBridge b = lockCard(d);
        assertEquals(12, d.radius());
        // Engaged at a panel radius of 5: the lens goes, the blur stays, with no 0 in between.
        ShadePanelState.SHADE.update(5, 70, 0, false, 1000);
        b.setLockedPull(true, 52);
        b.setOptics(false, false);
        assertTrue(d.radius() >= 40);
        assertEquals("no lens tag on a shade card", -1, b.tagSent);
        int last = d.radius();
        long now = 1000;
        for (int p : new int[] {9, 16, 28, 36}) {
            ShadePanelState.SHADE.update(p, 70, 0, false, now += 16);
            b.followLockedPull(52);
            assertTrue(d.radius() >= 10 && d.radius() <= last);
            last = d.radius();
        }
        ShadePanelState.SHADE.update(52, 70, 0, false, now += 16);
        assertTrue(b.followLockedPull(52));
        assertEquals("the open shade shows the panel's blur alone", 0, d.radius());
        ShadePanelState.SHADE.update(9, 70, 0, false, now += 16);
        b.followLockedPull(52);
        assertTrue(d.radius() >= 40);
        // Let go: back to the lock screen's lens in one step.
        b.setLockedPull(false, 52);
        b.setOptics(true, true);
        assertEquals(12, d.radius());
        assertEquals(1, b.tagSent);
    }

    @Test public void withoutThePullAShadeCardHasNoRegion() throws Exception {
        ShadeRefractContinuityTest.FakeBlur d = new ShadeRefractContinuityTest.FakeBlur();
        BackgroundBlurBridge b = lockCard(d);
        b.setLockedPull(false, 52);
        b.setOptics(false, false);
        assertFalse(b.followLockedPull(52));
        assertEquals(0, b.requestedPx());
    }
}
