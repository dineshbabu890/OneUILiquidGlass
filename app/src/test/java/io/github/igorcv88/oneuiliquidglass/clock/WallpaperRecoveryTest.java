package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RuntimeShader;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Seventh physical run: glass worked, then after a wallpaper change every draw was rejected
 * "wallpaper"; after a SystemUI restart the log showed noEngine with no CLOCK_BACKDROP_READY.
 * Samsung only creates an ImageEngine for wallpaper type 0, and current() returned before any other
 * route when no engine was registered.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class WallpaperRecoveryTest {
    private static final Executor DIRECT = Runnable::run;

    static LockBackdropSourceTest.FakeEngine manager(String id) {
        LockBackdropSourceTest.FakeEngine m = new LockBackdropSourceTest.FakeEngine();
        m.visible = false;
        m.wallpaper = id;
        m.nativeResult = "manager:cropped";
        return m;
    }

    @Test public void startupWithoutAnyRegisteredEngineUsesTheManagerRoute() {
        LockBackdropSourceTest.Events events = new LockBackdropSourceTest.Events();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, events);
        source.setEnabled(true);
        assertNull("before the fallback exists: noEngine", source.current());
        source.setFallback(manager("mgr:1:1:t3"));
        LockBackdropSource.Frame frame = source.current();
        assertNotNull(frame);
        assertEquals("manager:cropped", frame.route());
        assertEquals(1, events.ready);
    }

    @Test public void engineReplacedOrAbsentAfterAWallpaperChangeRecoversWithoutRestart() {
        LockBackdropSourceTest.FakeEngine image = new LockBackdropSourceTest.FakeEngine();
        LockBackdropSourceTest.FakeEngine fallback = manager("mgr:5:5:t0");
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new LockBackdropSourceTest.Events());
        source.setFallback(fallback);
        source.attach(image);
        source.setEnabled(true);
        LockBackdropSource.Frame first = source.current();
        assertEquals("the ImageEngine route is preferred (engine:fullQuality on device)", "engine:test", first.route());
        // New wallpaper of another type: IntegratedEngine destroys the ImageEngine and builds a
        // Multipack/Video engine that never registers.
        source.invalidate(image, true);
        fallback.wallpaper = "mgr:6:5:t3";
        source.wallpaperChanged();
        LockBackdropSource.Frame second = source.current();
        assertNotNull(second);
        assertEquals("manager:cropped", second.route());
        assertSame(fallback, second.engine());
        assertEquals("mgr:6:5:t3|none", second.identity());
        // Back to a still image: a new ImageEngine registers and replaces the fallback.
        LockBackdropSourceTest.FakeEngine again = new LockBackdropSourceTest.FakeEngine();
        again.wallpaper = "7:5:0";
        source.attach(again);
        LockBackdropSource.Frame third = source.current();
        assertEquals("engine:test", third.route());
        assertSame(again, third.engine());
    }

    @Test public void consecutiveWallpaperChangesNeverServeTheOldImage() {
        LockBackdropSourceTest.FakeEngine fallback = manager("mgr:1:1:t0");
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new LockBackdropSourceTest.Events());
        source.setFallback(fallback);
        source.setEnabled(true);
        String previous = null;
        for (int i = 2; i < 6; i++) {
            LockBackdropSource.Frame frame = source.current();
            assertNotNull(frame);
            assertNotEquals(previous, frame.identity());
            previous = frame.identity();
            fallback.wallpaper = "mgr:" + i + ":1:t0";
            source.wallpaperChanged();
        }
        // One render per wallpaper; the change itself starts the next render, before any draw asks.
        assertEquals("one render per wallpaper", 5, fallback.nativeDraws);
    }

    @Test public void failedProducerRetriesAgainForTheNextWallpaper() {
        LockBackdropSourceTest.FakeEngine fallback = manager("mgr:1:1:t8");
        fallback.nativeResult = "!manager:animatedType8";
        fallback.surfaceResult = "!manager:noSurface";
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new LockBackdropSourceTest.Events());
        source.setFallback(fallback);
        source.setEnabled(true);
        for (int i = 0; i < 5; i++) assertNull(source.current());
        assertEquals(LockBackdropSource.MAX_ATTEMPTS, fallback.nativeDraws);
        fallback.nativeResult = "manager:cropped";
        fallback.wallpaper = "mgr:2:1:t0";
        source.wallpaperChanged();
        assertNotNull("attempts reset for the new identity", source.current());
    }

    @Test public void nativeProjectionOfTheManagerImageMatchesTheCropHint() {
        // 400x400 image: left half red, right half blue. Hint = right half (a 200x400 portrait crop).
        Bitmap image = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(image);
        c.drawColor(Color.RED);
        Paint blue = new Paint();
        blue.setColor(Color.BLUE);
        c.drawRect(200, 0, 400, 400, blue);
        ManagerBackdrop.Image source = new ManagerBackdrop.Image(image,
                List.of(new Rect(0, 0, 400, 400), new Rect(200, 0, 400, 400)), 1f, "manager:intelligent");
        Bitmap target = Bitmap.createBitmap(50, 100, Bitmap.Config.ARGB_8888);
        assertTrue(ManagerBackdrop.draw(source, target, 100, 200));
        assertEquals("nearest-aspect hint (portrait) is the right half", Color.BLUE, target.getPixel(5, 50));
        assertEquals(Color.BLUE, target.getPixel(45, 50));
        // Same image with only the full hint: cover fit centred on the square, both halves visible.
        Bitmap centred = Bitmap.createBitmap(50, 100, Bitmap.Config.ARGB_8888);
        ManagerBackdrop.draw(new ManagerBackdrop.Image(image, List.of(new Rect(0, 0, 400, 400)), 1f, "x"),
                centred, 100, 200);
        assertEquals(Color.RED, centred.getPixel(5, 50));
        assertEquals(Color.BLUE, centred.getPixel(45, 50));
    }

    @Test public void cropHintsSampleSizeAndTypes() {
        List<Rect> hints = ManagerBackdrop.parseCropHints(
                "[{\"left\":10,\"top\":20,\"right\":110,\"bottom\":220},{\"left\":0,\"top\":0,\"right\":0,\"bottom\":0}]");
        assertEquals(List.of(new Rect(10, 20, 110, 220)), hints);
        assertNull(ManagerBackdrop.parseCropHints("not json"));
        assertNull(ManagerBackdrop.parseCropHints(null));
        assertEquals(1, ManagerBackdrop.sampleSize(1440, 3120, 1440, 3120));
        assertEquals(2, ManagerBackdrop.sampleSize(3000, 6500, 1440, 3120));
        assertTrue(ManagerBackdrop.stillType(0));
        assertTrue(ManagerBackdrop.stillType(3));
        assertFalse("video", ManagerBackdrop.stillType(8));
        assertFalse("motion", ManagerBackdrop.stillType(1));
    }

    /** Full chain after recovery: manager frame -> admission -> GlyphGlass -> pixels. */
    @Test public void fullOpticalCompositionAfterRecovery() {
        LockBackdropSourceTest.FakeEngine fallback = manager("mgr:9:9:t0");
        fallback.width = 200;
        fallback.height = 140;
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new LockBackdropSourceTest.Events());
        source.setFallback(fallback);
        source.setEnabled(true);
        LockBackdropSource.Frame frame = source.current();
        assertNotNull(frame);
        LockBackdropSource.Admission verdict = LockBackdropSource.admission(frame, source.engine(), true, true,
                200, 140, 0, 0, 200, 140);
        assertTrue(verdict.reason(), verdict.admitted());
        Path ring = new Path();
        ring.addCircle(0, 0, 40, Path.Direction.CW);
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(ring);
        RuntimeShader shader = GlyphGlass.create(geometry, frame.bitmap(), frame.width(), frame.height(), 0f, 0f);
        Matrix m = new Matrix();
        m.setTranslate(150, 70);
        assertTrue(GlyphGlass.position(shader, m, verdict.surfaceLeft(), verdict.surfaceTop(), new float[9]));
        Bitmap out = HardwareRender.render(200, 140, cv -> {
            cv.translate(150, 70);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(shader);
            cv.drawPath(ring, p);
        });
        int glass = out.getPixel(150, 70);
        // Fake wallpaper: right half blue-ish (30,120,200); the glyph at x=150 transmits it.
        assertTrue(Integer.toHexString(glass), Color.blue(glass) > 150 && Color.red(glass) < 90);
        assertEquals(0, Color.alpha(out.getPixel(10, 10)));
    }
}
