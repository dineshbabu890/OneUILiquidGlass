package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import static org.junit.Assert.*;

import android.graphics.drawable.Drawable;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import io.github.igorcv88.oneuiliquidglass.config.SettingsRegistry;
import io.github.igorcv88.oneuiliquidglass.glass.BackgroundBlurBridge;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * debug.oulg.hublurpath (docs/clear-glass/HU_RESIDUAL.md): an opt-in comparison route. Off by
 * default; on it, the heads-up's drawable region takes the Samsung path's lens radius, not the
 * lockscreen's, and its alpha at rest is the module's 255.
 */
@RunWith(RobolectricTestRunner.class) @Config(sdk = 34)
public class HeadsUpBlurPathTest {
    private static BackgroundBlurBridge lensBridge(Drawable d) throws Exception {
        Constructor<BackgroundBlurBridge> c = BackgroundBlurBridge.class.getDeclaredConstructor(Drawable.class, boolean.class);
        c.setAccessible(true);
        return c.newInstance(d, true);
    }

    @Test public void offByDefaultAndRegistered() {
        assertEquals(0, Tuning.get().huBlurPath);
        assertNotNull(SettingsRegistry.get("hublurpath"));
        assertEquals("0", SettingsRegistry.get("hublurpath").defaultValue);
    }

    @Test public void lensRadiusSelection() {
        // Existing lens drawables (lockscreen, heads-up over it): kgblurradius when set.
        assertEquals(12, BackgroundBlurBridge.lensPx(12, 14, false));
        assertEquals(14, BackgroundBlurBridge.lensPx(-1, 14, false));
        // The heads-up route keeps the Samsung path's semradiuslens, so a comparison isolates the route.
        assertEquals(14, BackgroundBlurBridge.lensPx(12, 14, true));
        assertEquals(20, BackgroundBlurBridge.lensPx(-1, 20, true));
    }

    @Test public void onlyLiveDrawsTheMeasuredPopupVeil() throws Exception {
        Field current = ConfigClient.class.getDeclaredField("current");
        current.setAccessible(true);
        Method refresh = Tuning.class.getDeclaredMethod("refresh");
        refresh.setAccessible(true);
        Object original = current.get(null);
        try {
            checkPopupVeil(current, refresh, true);
            checkPopupVeil(current, refresh, false);
        } finally {
            current.set(null, original);
            refresh.invoke(null);
        }
    }

    private static void checkPopupVeil(Field current, Method refresh, boolean live) throws Exception {
        current.set(null, Map.of("backdrop", "auto", "sfrefract", live ? "0" : "1", "liveblur", "1",
                "popuptone", "1", "semalpha", "32"));
        refresh.invoke(null);
        assertEquals(live, Tuning.get().live);
        FakeBlurDrawable d = new FakeBlurDrawable();
        BackgroundBlurBridge b = lensBridge(d);
        if (!live) b.useLensRadius();
        b.setOptics(false, true);
        int nativeTint = 0x20102030;
        int measuredVeil = 0x40b8c2ce;
        b.update(40, nativeTint, new float[8]);
        assertEquals(nativeTint, d.color);
        b.setPopupVeil(measuredVeil);
        assertEquals(live ? measuredVeil : nativeTint, d.color);
        b.setPopupVeil(0);
        assertEquals(nativeTint, d.color);
    }

    @Test public void headsUpRouteRegionIsWholeAtRest() throws Exception {
        FakeBlurDrawable d = new FakeBlurDrawable();
        BackgroundBlurBridge b = lensBridge(d);
        b.setOptics(false, true);
        b.update(40, 0, new float[8]);
        assertFalse(b.isHeadsUpLensRoute());
        b.useLensRadius();
        assertTrue(b.isHeadsUpLensRoute());
        // Samsung's 204 translucency never reaches the region: no share of the sharp backdrop.
        b.setAlpha(204);
        assertEquals(255, d.alpha);
        assertTrue(b.setRegionFade(0.5f));
        assertEquals(128, d.alpha);
        assertTrue(b.setRegionFade(1f));
        assertEquals(255, d.alpha);
    }

    @Test public void wakeParkingWithdrawsRegionAndRestoresLatestParametersWithoutRamp() throws Exception {
        FakeBlurDrawable d = new FakeBlurDrawable();
        BackgroundBlurBridge b = BackgroundBlurBridge.of(d);
        b.update(40, 0x20102030, new float[8]);
        assertEquals(40, d.radius);
        b.parkForWake();
        assertEquals(0, d.radius);
        assertEquals(0, d.alpha);
        assertFalse(d.isVisible());
        b.update(62, 0x30112233, new float[8]);
        b.setRegionFade(1f);
        b.setAlpha(255);
        b.draw(new android.graphics.Canvas(), new android.graphics.Rect(0, 0, 200, 60));
        assertEquals(0, d.draws);
        assertEquals(0, d.radius);
        assertEquals(0, d.alpha);
        assertFalse(d.isVisible());
        b.resumeFromWake(.5f);
        assertTrue(d.isVisible());
        assertEquals(62, d.radius);
        assertEquals(0x30112233, d.color);
        assertEquals(128, d.alpha);
        b.parkForWake();
        b.release();
        b.resumeFromWake(1f);
        assertEquals(0, d.radius);
        assertFalse(d.isVisible());
    }

    @Test public void wakeFrameTraceReportsTheRegionAsSent() throws Exception {
        FakeBlurDrawable d = new FakeBlurDrawable();
        BackgroundBlurBridge b = BackgroundBlurBridge.of(d);
        b.update(40, 0x20102030, new float[8]);
        b.parkForWake();
        assertTrue(b.regionState(), b.regionState().startsWith("parked=true regionAlpha=0 px=-1/"));
        b.resumeFromWake(.5f);
        // The alpha the region carries is the fade alone (base 255), the radius the one requested.
        assertTrue(b.regionState(), b.regionState().startsWith("parked=false regionAlpha=128 px=40/40 "));
        // Round 8: the scale the card is drawn at and whether the tag fits it are in the trace.
        assertTrue(b.regionState(), b.regionState().contains(" ancestorScale=1.0000 short=0 "));
        assertTrue(b.regionState(), b.regionState().endsWith(" tagCapped=false tagSafe=true"));
    }

    /** Round 8: the wake trace reads uptime (the compositor's clock) and the scale reaches the bridge first. */
    @Test public void wakeFrameUsesUptimeAndScaleReachesTheBridgeBeforeTheUntag() throws Exception {
        java.nio.file.Path p = java.nio.file.Paths.get("").toAbsolutePath();
        while (p != null && !java.nio.file.Files.isRegularFile(p.resolve("sfhook/oulg_sf.c"))) p = p.getParent();
        assertNotNull(p);
        String h = new String(java.nio.file.Files.readAllBytes(p.resolve(
                "app/src/main/java/io/github/igorcv88/oneuiliquidglass/hooks/HeadsUpHooks.java")), java.nio.charset.StandardCharsets.UTF_8);
        int scale = h.indexOf("compBridge.setAncestorScale(Math.min(sx, sy))");
        int untag = h.indexOf("compBridge.setScaled(untag);");
        assertTrue(scale > 0 && untag > scale && untag - scale < 400);
        assertTrue(h.contains("\" frame=\" + wakeFrames + \" uptime=\" + now"));
        assertFalse(h.contains("\" frame=\" + wakeFrames + \" t=\""));
        assertTrue(h.contains("\"state=\" + next + \" uptime=\" + android.os.SystemClock.uptimeMillis()"));
    }
}
