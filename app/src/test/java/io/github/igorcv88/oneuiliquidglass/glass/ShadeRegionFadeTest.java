package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Round R4: a refracting card keeps its region, radius, tag and level through the panel's departure
 * (FIELD 15:01:36.983: nine regions had dropped to the panel together at panelRadius 21 under cap 34),
 * and gives it up at alpha 0 when the panel's blur ends; the opening's admission is unchanged, and
 * shaderegionfade 0 restores the one-frame drop.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ShadeRegionFadeTest {
    private static final float[] PILL = {108, 108, 108, 108, 108, 108, 108, 108};
    private static final Rect CARD = new Rect(0, 0, 1340, 216);
    private static final String CLEAR = "hu:0,kg:0,hl:0.300,kl:0.000,o:29,t:3,sr:1,rf:0";

    private Object previousConfig;
    private final Object[] saved = new Object[5];
    private static final String[] NAMES = {"cached", "lastLogged", "generation", "readAt", "configRevision"};

    private static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static void config(String... kv) throws Exception {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        field(ConfigClient.class, "current").set(null, m);
        Method refresh = Tuning.class.getDeclaredMethod("refresh");
        refresh.setAccessible(true);
        refresh.invoke(null);
    }

    private static void route(String regionFade) throws Exception {
        config("sfrefract", "1", "shaderefract", "1", "semradius", "0", "kgblurpath", "1", "shadeblurpath", "1",
                "panelblurcap", "34", "shaderefractradius", "34", "shaderegionfade", regionFade, "sf.clear", CLEAR);
    }

    @Before public void setUp() throws Exception {
        previousConfig = field(ConfigClient.class, "current").get(null);
        for (int i = 0; i < NAMES.length; i++) saved[i] = field(Tuning.class, NAMES[i]).get(null);
        ShadePanelState.SHADE.reset();
        route("1");
    }

    @After public void tearDown() throws Exception {
        field(ConfigClient.class, "current").set(null, previousConfig);
        for (int i = 0; i < NAMES.length; i++) field(Tuning.class, NAMES[i]).set(null, saved[i]);
        ShadePanelState.SHADE.reset();
    }

    private static BackgroundBlurBridge row(Drawable d) throws Exception {
        Constructor<BackgroundBlurBridge> c = BackgroundBlurBridge.class.getDeclaredConstructor(Drawable.class, boolean.class);
        c.setAccessible(true);
        BackgroundBlurBridge b = c.newInstance(d, true);
        b.setInvalidator(() -> { });
        b.setUnlockedShade(true);
        b.setOptics(false, false);
        b.update(0, 0, PILL);
        b.setAncestorScale(1f);
        b.draw(new Canvas(), CARD);
        return b;
    }

    private static void panel(int radius, long now, BackgroundBlurBridge b) throws Exception {
        if (ShadePanelState.SHADE.update(radius, 34, 0f, true, now)) b.refreshShadePanel();
    }

    @Test public void theRefractionIsHeldThroughTheDepartureAndEndsWithThePanel() throws Exception {
        assertTrue(Tuning.get().shadeRegionFade);
        ShadeRefractContinuityTest.FakeBlur d = new ShadeRefractContinuityTest.FakeBlur();
        BackgroundBlurBridge b = row(d);
        // The opening: no hold before the first settle.
        long t = 1000;
        for (int r : new int[] {10, 25}) {
            panel(r, t += 13, b);
            assertEquals("panel", b.shadeRefractReason());
            assertFalse(b.departHeld());
            assertFalse(b.continuousFade());
        }
        panel(34, t += 13, b);
        assertEquals("on", b.shadeRefractReason());
        assertEquals(34, d.radius());
        assertTrue(b.continuousFade());
        assertEquals(1f, b.regionDeparture(), 0f);
        float tag = d.corner();
        int sent = d.radii.size();
        // .983: the panel falls to 21. Held: same tag (level), alpha share 21/34; R5g: the region's radius
        // follows the panel's (21), so both sample the same blurred image.
        panel(21, t += 13, b);
        assertEquals("on", b.shadeRefractReason());
        assertTrue(b.departHeld());
        assertEquals(21, d.radius());
        assertEquals(tag, d.corner(), 0f);
        assertEquals(21f / 34f, b.regionDeparture(), 1e-6f);
        for (int i = sent; i < d.radii.size(); i++) assertTrue(d.radii.get(i) <= 34 && d.radii.get(i) >= 21);
        panel(6, t += 11, b);
        assertEquals(6f / 34f, b.regionDeparture(), 1e-6f);
        // Each departure frame (HeadsUpHooks.shadeDepartureFrame): the panel's radius, floored at 10.
        assertTrue(b.followDeparture(6));
        assertEquals(10, d.radius());
        assertFalse("same radius: nothing sent", b.followDeparture(8));
        assertEquals(tag, d.corner(), 0f);
        // The panel's blur ends: the card hands back (its alpha share is already 0).
        panel(0, t += 9, b);
        assertEquals("panel", b.shadeRefractReason());
        assertFalse(b.departHeld());
        assertEquals(0, d.radius());
        for (int r : d.radii) assertTrue("never the 1-9 px crossfade: " + r, r == 0 || r >= 10);
    }

    @Test public void aReversalKeepsTheCardAndResettles() throws Exception {
        ShadeRefractContinuityTest.FakeBlur d = new ShadeRefractContinuityTest.FakeBlur();
        BackgroundBlurBridge b = row(d);
        panel(34, 1000, b);
        panel(18, 1013, b);
        assertTrue(b.departHeld());
        panel(26, 1026, b);
        assertTrue(b.departHeld());
        assertEquals(26f / 34f, b.regionDeparture(), 1e-6f);
        panel(34, 1039, b);
        assertEquals("on", b.shadeRefractReason());
        assertFalse(b.departHeld());
        assertEquals(1f, b.regionDeparture(), 0f);
        assertEquals(34, d.radius());
    }

    @Test public void offRestoresTheOneFrameDrop() throws Exception {
        route("0");
        ShadeRefractContinuityTest.FakeBlur d = new ShadeRefractContinuityTest.FakeBlur();
        BackgroundBlurBridge b = row(d);
        panel(34, 1000, b);
        assertEquals("on", b.shadeRefractReason());
        assertFalse(b.continuousFade());
        panel(21, 1013, b);
        assertEquals("panel", b.shadeRefractReason());
        assertFalse(b.departHeld());
        assertEquals(0, d.radius());
        assertEquals(1f, b.regionDeparture(), 0f);
    }

    /** A card admitted only after the departure began (never refracting) is not held. */
    @Test public void onlyAnAdmittedCardIsHeld() throws Exception {
        ShadePanelState.SHADE.update(34, 34, 0f, true, 1000);
        ShadePanelState.SHADE.update(21, 34, 0f, true, 1013);
        assertTrue(ShadePanelState.SHADE.departing());
        ShadeRefractContinuityTest.FakeBlur d = new ShadeRefractContinuityTest.FakeBlur();
        BackgroundBlurBridge b = row(d);
        assertEquals("panel", b.shadeRefractReason());
        assertFalse(b.departHeld());
        assertFalse(b.continuousFade());
    }

    /** R5f: counts the draws that record the region, and the alpha it carries. */
    public static final class CountingBlur extends Drawable {
        final java.util.List<Integer> radii = new java.util.ArrayList<>();
        int draws, alpha = 255;
        public void setBlurRadius(int r) { radii.add(r); }
        public void setColor(int c) { }
        public void setCornerRadius(float tl, float tr, float bl, float br) { }
        @Override public void draw(Canvas canvas) { draws++; }
        @Override public void setAlpha(int a) { alpha = a; }
        @Override public int getAlpha() { return alpha; }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        int radius() { return radii.isEmpty() ? -1 : radii.get(radii.size() - 1); }
    }

    @Test public void aZeroFadeWithdrawsTheRegionAndAReversalRestoresIt() throws Exception {
        CountingBlur d = new CountingBlur();
        BackgroundBlurBridge b = row(d);
        panel(34, 1000, b);
        assertTrue(b.continuousFade());
        int built = d.radii.size();
        int draws = d.draws;
        // The closing: the fade reaches exactly 0 (ShadeExitDim below .02), even from a residue under the step.
        assertTrue(b.setRegionFade(0.5f));
        assertTrue(b.setRegionFade(0.003f));
        assertTrue("an exact zero is always written", b.setRegionFade(0f));
        assertEquals(0, d.alpha);
        assertEquals(0, b.submittedAlpha());
        assertFalse(b.recorded());
        b.draw(new Canvas(), CARD);
        assertEquals("not recorded at zero: the compositor drops the region on this frame", draws, d.draws);
        // Scale and geometry updates while withdrawn do not bring it back.
        b.setAncestorScale(0.95f);
        b.draw(new Canvas(), CARD);
        assertEquals(draws, d.draws);
        // A reversal: drawn again, nothing rebuilt for it, same radius.
        assertTrue(b.setRegionFade(0.3f));
        assertTrue(b.recorded());
        b.draw(new Canvas(), CARD);
        assertEquals(draws + 1, d.draws);
        assertEquals(34, d.radius());
        assertTrue(d.radii.size() >= built);
        assertTrue("a whole card is always written", b.setRegionFade(1f));
        assertEquals(255, d.alpha);
    }
}
