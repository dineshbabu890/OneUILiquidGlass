package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.view.View;
import android.widget.FrameLayout;
import io.github.igorcv88.oneuiliquidglass.glass.LayerCapture;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Route order: (1) direct wallpaper acquisition (ImageEngine, manager, Wallpaper Live), (2) capture
 * below every SystemUI window with full refraction, (3) Samsung path-blur body with light only,
 * (4) native.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class BackdropRoutesTest {
    private static final Executor DIRECT = Runnable::run;

    private static Context context() {
        return RuntimeEnvironment.getApplication();
    }

    /** A display-sized frame whose columns encode the display x (what SurfaceFlinger composes). */
    static final class Capturer implements CaptureBackdrop.Capturer {
        int calls;
        String error;
        int tint = 60;

        @Override public LayerCapture.Result capture(int displayId, android.graphics.Rect crop, float scale) {
            calls++;
            if (error != null) return new LayerCapture.Result(null, error, 3);
            int w = Math.round(crop.width() * scale), h = Math.round(crop.height() * scale);
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) b.setPixel(x, y, Color.rgb((int) (x / scale) % 256, tint, 90));
            return new LayerCapture.Result(b, null, 3);
        }
    }

    static LockBackdropSourceTest.FakeEngine failing(String id, String reason) {
        LockBackdropSourceTest.FakeEngine e = new LockBackdropSourceTest.FakeEngine();
        e.visible = false;
        e.wallpaper = id;
        e.nativeResult = "!" + reason;
        return e;
    }

    @Test public void timerWakeCannotSupplyLayersUntilKeyguardReturns() {
        ClockHooks.onStatusBarStateChanged(true);
        try {
            assertFalse(ClockHooks.layerCaptureAllowed());
        } finally {
            ClockHooks.onStatusBarStateChanged(false);
        }
        assertTrue(ClockHooks.layerCaptureAllowed());
    }

    @Test public void captureServesOnlyWhenEveryDirectSourceFails() {
        Capturer capturer = new Capturer();
        boolean[] ready = {true};
        CaptureBackdrop capture = new CaptureBackdrop(context(), () -> ready[0], capturer);
        capture.sleeper = ms -> { };
        LockBackdropSourceTest.FakeEngine live = failing("live:5:5", "live:dressroom:surface:noFrame");
        LockBackdropSourceTest.FakeEngine manager = failing("mgr:5:5:t7", "manager:animatedType7");
        FallbackBackdrop fallback = new FallbackBackdrop(live, manager, capture, () -> true);
        LockBackdropSourceTest.Events events = new LockBackdropSourceTest.Events();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, events);
        source.setFallback(fallback);
        source.setEnabled(true);
        // The direct sources were sized for another surface: the switch to the capture costs no capture,
        // the next draw captures once at display size.
        assertNull(source.current());
        assertEquals(0, capturer.calls);
        LockBackdropSource.Frame frame = source.current();
        assertNotNull(events.reasons.toString(), frame);
        assertEquals("capture:belowSystemUi", frame.route());
        assertSame(capture, fallback.chosen());
        assertArrayEquals("display space: no surface offset", new float[] {0f, 0f}, fallback.wallpaperOffsets(), 0f);
        // Reused while the identity holds: no capture per frame.
        for (int i = 0; i < 5; i++) assertSame(frame, source.current());
        assertEquals("one settled acquisition: two agreeing captures", 2, capturer.calls);
        // A direct source recovers (e.g. the live provider answers): it takes over on the next generation.
        live.nativeResult = "live:direct:surface";
        source.wallpaperChanged();
        assertEquals("live:direct:surface", source.current().route());
        // And a registered ImageEngine always wins.
        source.attach(new LockBackdropSourceTest.FakeEngine());
        assertEquals("engine:test", source.current().route());
    }

    @Test public void genericCaptureLosingReadinessOnSecondShotDoesNotPaintAndCanRecover() {
        Capturer shots = new Capturer();
        boolean[] ready = {true};
        CaptureBackdrop capture = new CaptureBackdrop(context(), () -> ready[0], (display, crop, scale) -> {
            LayerCapture.Result result = shots.capture(display, crop, scale);
            if (shots.calls == 2) ready[0] = false;
            return result;
        });
        capture.sleeper = ms -> { };
        capture.scene = () -> "same";
        Bitmap target = Bitmap.createBitmap(20, 40, Bitmap.Config.ARGB_8888);
        target.eraseColor(Color.RED);
        assertEquals("!capture:notOnLockScreen", capture.drawNative(target));
        assertEquals(Color.RED, target.getPixel(0, 0));
        ready[0] = true;
        assertEquals("capture:belowSystemUi", capture.drawNative(target));
    }

    @Test public void finalShotAcrossTwoScenesCannotBecomeTheStaticFallback() {
        Capturer shots = new Capturer();
        CaptureBackdrop capture = new CaptureBackdrop(context(), () -> true, (display, crop, scale) -> {
            shots.tint = shots.calls % 2 == 0 ? 20 : 220;
            return shots.capture(display, crop, scale);
        });
        capture.sleeper = ms -> { };
        capture.scene = () -> shots.calls < CaptureBackdrop.SETTLE_TRIES ? "before" : "after";
        Bitmap target = Bitmap.createBitmap(20, 40, Bitmap.Config.ARGB_8888);
        target.eraseColor(Color.RED);
        assertEquals("!capture:sceneChanged", capture.drawNative(target));
        assertEquals(Color.RED, target.getPixel(0, 0));
    }

    @Test public void captureRefusesOffTheLockScreenAndSecureFramesThenRecovers() {
        Capturer capturer = new Capturer();
        boolean[] ready = {false};
        CaptureBackdrop capture = new CaptureBackdrop(context(), () -> ready[0], capturer);
        capture.sleeper = ms -> { };
        Bitmap target = Bitmap.createBitmap(20, 40, Bitmap.Config.ARGB_8888);
        assertEquals("!capture:notOnLockScreen", capture.drawNative(target));
        assertEquals("nothing captured off the lock screen", 0, capturer.calls);
        ready[0] = true;
        capturer.error = "secure";
        assertEquals("!capture:secure", capture.drawNative(target));
        capturer.error = null;
        assertEquals("capture:belowSystemUi", capture.drawNative(target));
    }

    @Test public void captureIsAlignedWithTheDisplayInTheFullComposition() {
        Capturer capturer = new Capturer();
        CaptureBackdrop capture = new CaptureBackdrop(context(), () -> true, capturer);
        capture.sleeper = ms -> { };
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new LockBackdropSourceTest.Events());
        source.setFallback(new FallbackBackdrop(failing("l", "live:x"), failing("m", "manager:x"), capture, () -> false));
        source.setEnabled(true);
        source.current();
        LockBackdropSource.Frame frame = source.current();
        int[] display = capture.surfaceSize();
        LockBackdropSource.Admission verdict = LockBackdropSource.admission(frame, source.engine(), true, true,
                display[0], display[1], 0, 0, display[0], display[1]);
        assertTrue(verdict.reason(), verdict.admitted());
        assertEquals(0, verdict.surfaceLeft());
        Path square = new Path();
        square.addRect(0, 0, 40, 40, Path.Direction.CW);
        RuntimeShader shader = GlyphGlass.create(GlyphGlass.rasterize(square), frame.bitmap(), frame.width(),
                frame.height(), 0f, 0f);
        Matrix m = new Matrix();
        m.setTranslate(100, 100);
        assertTrue(GlyphGlass.position(shader, m, 0, 0, new float[9]));
        Bitmap out = HardwareRender.render(display[0], display[1], c -> {
            c.translate(100, 100);
            Paint p = new Paint();
            p.setShader(shader);
            c.drawPath(square, p);
        });
        assertEquals("display x 120 shows captured x 120", 120, Color.red(out.getPixel(120, 120)), 6);
        assertEquals(60, Color.green(out.getPixel(120, 120)), 4);
    }

    @Test public void rimOnlyDrawsLightWithoutFillOrRefraction() {
        Path ring = new Path();
        ring.addCircle(60, 60, 50, Path.Direction.CW);
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(ring);
        RuntimeShader rim = GlyphGlass.rimOnly(GlyphGlass.CLOCK, geometry);
        Matrix m = new Matrix();
        assertTrue(GlyphGlass.position(rim, m, 0, 0, new float[9]));
        Bitmap out = HardwareRender.render(140, 140, c -> {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(rim);
            c.drawPath(ring, p);
        });
        // The rim's peak across its width (round 16: 1.2 px, narrower than the old 1.6 px sample).
        int centre = out.getPixel(60, 60), edge = out.getPixel(60 - 49, 60);
        for (int x = 60 - 50; x <= 60 - 47; x++)
            if (Color.alpha(out.getPixel(x, 60)) > Color.alpha(edge)) edge = out.getPixel(x, 60);
        // Body: only the profile's milky lift as a faint white veil, never an opaque fill.
        // Round 12 default lift 0.22 (calibrated visible body): still a translucent veil.
        assertTrue("translucent body " + Integer.toHexString(centre), Color.alpha(centre) < 64);
        assertTrue("lit rim " + Integer.toHexString(edge), Color.alpha(edge) > Color.alpha(centre) + 30);
        // Light 0: nothing at all (the Samsung body alone).
        GlyphGlass.Profile dark = GlyphGlass.Profile.of(java.util.Map.of("clock.light.intensity", 0.0));
        RuntimeShader off = GlyphGlass.rimOnly(dark, geometry);
        assertTrue(GlyphGlass.position(off, m, 0, 0, new float[9]));
        Bitmap none = HardwareRender.render(140, 140, c -> {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(off);
            c.drawPath(ring, p);
        });
        assertEquals(0, Color.alpha(none.getPixel(60 - 49, 60)));
    }

    @Test public void pathBlurBodyFollowsTheGlyphOutlinesInContainerSpace() {
        Path a = new Path();
        a.addRect(0, 0, 50, 100, Path.Direction.CW);
        Path b = new Path();
        b.addRect(0, 0, 50, 100, Path.Direction.CW);
        Matrix ma = new Matrix();
        ma.setTranslate(200, 300);
        Matrix mb = new Matrix();
        mb.setTranslate(270, 300);
        Path union = ClockPathBlur.union(List.of(a, b), List.of(ma, mb), 100, 250);
        RectF bounds = new RectF();
        union.computeBounds(bounds, true);
        assertEquals(new RectF(100, 50, 220, 150), bounds);
        assertEquals(ClockPathBlur.key(union, 7), ClockPathBlur.key(union, 7));
        assertNotEquals(ClockPathBlur.key(union, 7), ClockPathBlur.key(union, 9));
        assertEquals(7, ClockPathBlur.radius(2.2f));
        assertEquals("minimum radius", 4, ClockPathBlur.radius(0f));
    }

    @Test public void withoutABodyTheClockStaysNative() {
        FrameLayout root = new FrameLayout(context());
        View owner = new View(context());
        root.addView(owner);
        ClockPathBlur blur = new ClockPathBlur();
        assertEquals("no Samsung blur container: native route", "noContainer", blur.install(owner, new Path(), 7));
        assertFalse(blur.installed());
        View container = new View(context());
        container.setTag(ClockPathBlur.CONTAINER_TAG);
        container.setVisibility(View.GONE);
        root.addView(container);
        String failure = blur.install(owner, new Path(), 7);
        // Host JVM has no SemBlurInfo: refused, and the container is left exactly as Samsung set it.
        assertNotNull(failure);
        assertFalse(blur.installed());
        assertEquals(View.GONE, container.getVisibility());
        blur.clear();
        assertEquals(View.GONE, container.getVisibility());
    }
}
