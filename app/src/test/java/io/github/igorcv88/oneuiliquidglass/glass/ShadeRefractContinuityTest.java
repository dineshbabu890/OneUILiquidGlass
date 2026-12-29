package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Stage A2: the drawable path's refracting shade card through the lifecycle of the first physical round
 * (A1 logs): an opening whose rows start at scale 0.73 before their first pre-draw, the panel's blur
 * ramping to panelblurcap, the stack scaling back to 1, a fade, the collapse. What it must never do
 * again: admit a first frame before its scale is known, untag on a fade, send a tag Skia would clamp,
 * or ramp the region radius through the 1-9 px RenderEngine crossfade.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ShadeRefractContinuityTest {
    private static final float[] PILL = {108, 108, 108, 108, 108, 108, 108, 108};
    private static final Rect CARD = new Rect(0, 0, 1340, 216);

    /** Records what the bridge sends, as BackgroundBlurDrawable's setters would receive it. */
    public static final class FakeBlur extends Drawable {
        final List<Integer> radii = new ArrayList<>();
        final List<float[]> corners = new ArrayList<>();
        public void setBlurRadius(int r) { radii.add(r); }
        public void setColor(int c) { }
        public void setCornerRadius(float tl, float tr, float bl, float br) { corners.add(new float[] {tl, tr, bl, br}); }
        @Override public void draw(Canvas canvas) { }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        int radius() { return radii.isEmpty() ? -1 : radii.get(radii.size() - 1); }
        float corner() { return corners.get(corners.size() - 1)[0]; }
    }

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

    @Before public void setUp() throws Exception {
        previousConfig = field(ConfigClient.class, "current").get(null);
        for (int i = 0; i < NAMES.length; i++) saved[i] = field(Tuning.class, NAMES[i]).get(null);
        ShadePanelState.SHADE.reset();
        config("sfrefract", "1", "shaderefract", "1", "semradius", "0", "kgblurpath", "1", "shadeblurpath", "1",
                "sf.clear", "hu:0,kg:0,hl:0.300,kl:0.000,o:27,t:3,sr:1");
    }

    @After public void tearDown() throws Exception {
        field(ConfigClient.class, "current").set(null, previousConfig);
        for (int i = 0; i < NAMES.length; i++) field(Tuning.class, NAMES[i]).set(null, saved[i]);
        ShadePanelState.SHADE.reset();
    }

    private static BackgroundBlurBridge lensModeBridge(FakeBlur d) throws Exception {
        Constructor<BackgroundBlurBridge> c = BackgroundBlurBridge.class.getDeclaredConstructor(Drawable.class, boolean.class);
        c.setAccessible(true);
        return c.newInstance(d, true);
    }

    /** A shade row: unlocked shade, not a lens, not the lock screen; built once as GlassDrawable does. */
    private static BackgroundBlurBridge shadeRow(FakeBlur d, int[] redraws) throws Exception {
        BackgroundBlurBridge b = lensModeBridge(d);
        b.setInvalidator(() -> redraws[0]++);
        b.setUnlockedShade(true);
        b.setOptics(false, false);
        b.update(0, 0, PILL);
        return b;
    }

    private static void panel(int radius, float dim, long now, BackgroundBlurBridge... bridges) throws Exception {
        if (ShadePanelState.SHADE.update(radius, 40, dim, true, now))
            for (BackgroundBlurBridge b : bridges) b.refreshShadePanel();
    }

    private static int level(float tag) {
        float f = tag - (float) Math.floor(tag);
        return Math.abs(f - 0.0625f) < 1e-4f ? 0 : Math.abs(f - 0.125f) < 1e-4f ? 1 : Math.abs(f - 0.1875f) < 1e-4f ? 2 : -1;
    }

    @Test public void theOpeningWaitsForScaleAndPanelThenSwitchesInOneStep() throws Exception {
        assertTrue(Tuning.get().sfShadeRefract);
        FakeBlur d = new FakeBlur();
        int[] redraws = {0};
        BackgroundBlurBridge b = shadeRow(d, redraws);
        // First build: before the first pre-draw (A1's admitted-then-scaled flip).
        assertEquals("pending", b.shadeRefractReason());
        assertEquals(0, d.radius());
        assertEquals(108f, d.corner(), 0f);
        // Pre-draw: scale 0.73, size still unknown.
        b.setAncestorScale(0.73f);
        assertEquals("pending", b.shadeRefractReason());
        // Draw learns the size; the panel has not started its blur.
        b.draw(new Canvas(), CARD);
        assertEquals("panel", b.shadeRefractReason());
        assertEquals(0, d.radius());
        // The panel's ramp under panelblurcap 40, dimmed over a bright backdrop.
        long t = 1000;
        for (int r : new int[] {1, 6, 14, 24, 33}) {
            panel(r, 0.08f, t += 13, b);
            assertEquals("panel", b.shadeRefractReason());
        }
        int before = d.radii.size();
        panel(38, 0.08f, t += 13, b);
        assertEquals("on", b.shadeRefractReason());
        // Straight from 0 to 12: never through the 1-9 px crossfade.
        assertEquals(12, d.radius());
        for (int i = before; i < d.radii.size(); i++) assertTrue(d.radii.get(i) == 0 || d.radii.get(i) >= 10);
        assertEquals(1, level(d.corner()));
        assertTrue("tag fits the scaled rectangle", d.corner() <= BackgroundBlurBridge.tagCap(216, 0.73f));
    }

    @Test public void scaleAndFadeKeepTheRefractionAndTheTagStaysWhole() throws Exception {
        FakeBlur d = new FakeBlur();
        int[] redraws = {0};
        BackgroundBlurBridge b = shadeRow(d, redraws);
        b.setAncestorScale(0.73f);
        b.draw(new Canvas(), CARD);
        panel(40, 0f, 1000, b);
        assertEquals("on", b.shadeRefractReason());
        // The stack scales back to 1 (opening) and down again (collapse), with HeadsUpHooks' motion untag.
        float[] path = {0.73f, 0.78f, 0.85f, 0.91f, 0.96f, 0.99f, 0.999f, 1f, 0.999f, 0.97f, 0.9f, 0.8f, 0.7f, 0.6f};
        for (float s : path) {
            b.setAncestorScale(s);
            b.setScaled(Math.abs(s - 1f) > 0.001f);
            assertEquals("scale " + s, "on", b.shadeRefractReason());
            float tag = d.corner();
            assertTrue("whole at " + s + ": " + tag, tag <= Math.min(108f, BackgroundBlurBridge.tagCap(216, s)));
            assertTrue(tag > 42f);
            assertEquals("plain level, panel not dimmed", 0, level(tag));
            assertEquals(12, d.radius());
        }
        // A fade (alpha < 1) is not a reason to untag: the region is whole or gone (shadefadecut).
        b.setRegionFade(0.4f);
        b.setScaled(true);
        assertEquals("on", b.shadeRefractReason());
        assertEquals(12, d.radius());
    }

    /**
     * Optics 28, native filter (rf:0) with the automatic region radius: the card takes 10 px over
     * the panel's blur, keeps it while the panel moves inside the settled share, and never passes
     * through the 1-9 px crossfade.
     */
    @Test public void theNativePathKeepsTheLeastRadiusOverThePanel() throws Exception {
        // The A2 collapse (shaderegionfade 0); R4's departure hold is ShadeRegionFadeTest.
        config("sfrefract", "1", "shaderefract", "1", "semradius", "0", "kgblurpath", "1", "shadeblurpath", "1",
                "shaderegionfade", "0", "sf.clear", "hu:0,kg:0,hl:0.300,kl:0.000,o:28,t:3,sr:1,rf:0");
        assertEquals(0, Tuning.get().sfShadeFilter);
        assertEquals(0, Tuning.get().shadeRefractRadius);
        FakeBlur d = new FakeBlur();
        int[] redraws = {0};
        BackgroundBlurBridge b = shadeRow(d, redraws);
        b.setAncestorScale(0.73f);
        b.draw(new Canvas(), CARD);
        long t = 1000;
        for (int r : new int[] {1, 6, 14, 24, 33}) {
            panel(r, 0f, t += 13, b);
            assertEquals("panel", b.shadeRefractReason());
            assertEquals(0, d.radius());
        }
        panel(37, 0f, t += 13, b);
        assertEquals("on", b.shadeRefractReason());
        assertEquals("10 px, not the panel's radius again", 10, d.radius());
        panel(40, 0f, t += 13, b);
        assertEquals("the panel moving to its cap changes nothing", 10, d.radius());
        assertEquals(0, level(d.corner()));
        int sent = d.radii.size();
        panel(40, 0f, t += 13, b);
        assertEquals("no change, no rebuild", sent, d.radii.size());
        // Collapse: held inside the settled share, then handed back at once.
        panel(37, 0f, t += 13, b);
        assertEquals(10, d.radius());
        panel(30, 0f, t += 13, b);
        assertEquals("panel", b.shadeRefractReason());
        assertEquals(0, d.radius());
        for (int r : d.radii) assertTrue(r == 0 || r >= 10);
    }

    /** An explicit shaderefractradius wins over the automatic one on both filters; disc keeps 12. */
    @Test public void anExplicitRadiusWinsAndTheDiscKeepsTwelve() throws Exception {
        config("sfrefract", "1", "shaderefract", "1", "semradius", "0", "kgblurpath", "1", "shadeblurpath", "1",
                "shaderefractradius", "20", "sf.clear", "hu:0,kg:0,hl:0.300,kl:0.000,o:28,t:3,sr:1,rf:0");
        FakeBlur d = new FakeBlur();
        int[] redraws = {0};
        BackgroundBlurBridge b = shadeRow(d, redraws);
        b.setAncestorScale(1f);
        b.draw(new Canvas(), CARD);
        panel(40, 0f, 1000, b);
        assertEquals(20, d.radius());
        // Live: back to automatic; the next panel refresh re-reads the radius.
        config("sfrefract", "1", "shaderefract", "1", "semradius", "0", "kgblurpath", "1", "shadeblurpath", "1",
                "sf.clear", "hu:0,kg:0,hl:0.300,kl:0.000,o:28,t:3,sr:1,rf:0");
        assertTrue(b.refreshShadePanel());
        assertEquals(10, d.radius());
        config("sfrefract", "1", "shaderefract", "1", "semradius", "0", "kgblurpath", "1", "shadeblurpath", "1",
                "sf.clear", "hu:0,kg:0,hl:0.300,kl:0.000,o:28,t:3,sr:1,rf:1");
        assertTrue(b.refreshShadePanel());
        assertEquals(12, d.radius());
    }

    @Test public void theCollapseHandsTheCardBackToThePanelAtOnce() throws Exception {
        // Legacy (shaderegionfade 0): R4 holds the card through the departure instead (ShadeRegionFadeTest).
        config("sfrefract", "1", "shaderefract", "1", "semradius", "0", "kgblurpath", "1", "shadeblurpath", "1",
                "shaderegionfade", "0", "sf.clear", "hu:0,kg:0,hl:0.300,kl:0.000,o:27,t:3,sr:1");
        FakeBlur d = new FakeBlur();
        int[] redraws = {0};
        BackgroundBlurBridge b = shadeRow(d, redraws);
        b.setAncestorScale(1f);
        b.draw(new Canvas(), CARD);
        panel(40, 0.08f, 1000, b);
        assertEquals("on", b.shadeRefractReason());
        int before = d.radii.size();
        panel(30, 0.08f, 1100, b);
        assertEquals("panel", b.shadeRefractReason());
        assertEquals(0, d.radius());
        for (int i = before; i < d.radii.size(); i++) assertTrue(d.radii.get(i) == 0 || d.radii.get(i) >= 10);
        assertEquals("untagged fallback", 108f, d.corner(), 0f);
    }

    @Test public void theDimLevelFollowsThePanelWithoutARebuildStorm() throws Exception {
        FakeBlur d = new FakeBlur();
        int[] redraws = {0};
        BackgroundBlurBridge b = shadeRow(d, redraws);
        b.setAncestorScale(1f);
        b.draw(new Canvas(), CARD);
        panel(40, 0.08f, 1000, b);
        assertEquals(1, level(d.corner()));
        panel(40, 0f, 1100, b);
        assertEquals(0, level(d.corner()));
        int sent = d.corners.size();
        assertFalse("no change, no rebuild", b.refreshShadePanel());
        assertEquals(sent, d.corners.size());
    }

    @Test public void theDiagnosticLevelIsReversible() throws Exception {
        FakeBlur d = new FakeBlur();
        int[] redraws = {0};
        BackgroundBlurBridge b = shadeRow(d, redraws);
        b.setAncestorScale(1f);
        b.draw(new Canvas(), CARD);
        panel(40, 0.08f, 1000, b);
        config("sfrefract", "1", "shaderefract", "1", "semradius", "0", "shaderefractdiag", "1",
                "sf.clear", "hu:0,kg:0,hl:0.300,kl:0.000,o:27,t:3,sr:1");
        assertTrue(b.refreshShadePanel());
        assertEquals(2, level(d.corner()));
        config("sfrefract", "1", "shaderefract", "1", "semradius", "0",
                "sf.clear", "hu:0,kg:0,hl:0.300,kl:0.000,o:27,t:3,sr:1");
        assertTrue(b.refreshShadePanel());
        assertEquals(1, level(d.corner()));
    }

    @Test public void protectedSurfacesNeverCarryProfileTwo() throws Exception {
        config("sfrefract", "1", "shaderefract", "1", "semradius", "0", "shaderefractdiag", "1",
                "sf.clear", "hu:0,kg:0,hl:0.300,kl:0.000,o:27,t:3,sr:1");
        ShadePanelState.SHADE.update(40, 40, 0.08f, true, 0);
        boolean[][] surfaces = {{true, true}, {true, false}, {false, true}};  // keyguard lens, keyguard, heads-up lens
        for (boolean[] s : surfaces) {
            FakeBlur d = new FakeBlur();
            BackgroundBlurBridge b = lensModeBridge(d);
            b.setUnlockedShade(true);
            b.setOptics(s[0], s[1]);
            b.update(0, 0, PILL);
            b.setAncestorScale(1f);
            b.draw(new Canvas(), CARD);
            assertFalse(b.refreshShadePanel());
            assertNotEquals(2, b.tagSent);
            assertNotEquals("on", b.shadeRefractReason());
        }
        // The lock screen's overflow pill and a row of the locked shade.
        FakeBlur d = new FakeBlur();
        BackgroundBlurBridge pill = lensModeBridge(d);
        pill.setPill(true);
        pill.setUnlockedShade(true);
        pill.setOptics(false, false);
        pill.update(0, 0, PILL);
        assertEquals("pill", pill.shadeRefractReason());
        FakeBlur e = new FakeBlur();
        BackgroundBlurBridge locked = lensModeBridge(e);
        locked.setOptics(false, false);
        locked.update(0, 0, PILL);
        locked.setAncestorScale(1f);
        assertEquals("surface", locked.shadeRefractReason());
        assertNotEquals(2, locked.tagSent);
    }

    @Test public void offTheRouteIsAsBefore() throws Exception {
        config("sfrefract", "1", "semradius", "0", "sf.clear", "hu:0,kg:0,hl:0.300,kl:0.000,o:27,t:3,sr:1");
        ShadePanelState.SHADE.update(40, 40, 0.08f, true, 0);
        FakeBlur d = new FakeBlur();
        int[] redraws = {0};
        BackgroundBlurBridge b = shadeRow(d, redraws);
        b.setAncestorScale(0.8f);
        b.draw(new Canvas(), CARD);
        assertEquals("off", b.shadeRefractReason());
        assertEquals(0, d.radius());
        assertEquals(108f, d.corner(), 0f);
        assertFalse(b.refreshShadePanel());
    }
}
