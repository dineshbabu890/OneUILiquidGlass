package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RuntimeShader;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Eighth physical run: lock wallpaper served by Samsung's LayeredWallpaperService (type 7,
 * contentType "layered", which 6). No ImageEngine; ManagerBackdrop "animatedType7"; surface copy
 * unavailable; replay without projection. Frames here are real PNG files passed as file
 * descriptors, the way the provider answers; SystemUI's direct call is refused like on the device
 * (its manifest lacks the provider's signature permission) and the frame comes through Dressroom.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LayeredWallpaperTest {
    private static final Executor DIRECT = Runnable::run;

    /** Surface 2 px wider than the display, like 1442 vs 1440: columns encode the surface x. */
    static Bitmap surface(int w, int h, int tint) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) b.setPixel(x, y, Color.rgb(x % 256, tint, (y * 3) % 256));
        return b;
    }

    static Bundle reply(Bitmap frame) throws Exception {
        File f = File.createTempFile("layered", ".png");
        try (FileOutputStream out = new FileOutputStream(f)) {
            frame.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        Bundle b = new Bundle();
        b.putParcelable(LiveWallpaperShot.RESULT, ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY));
        return b;
    }

    /** The three routes that failed on the device, failing together. */
    static LockBackdropSourceTest.FakeEngine managerType7() {
        LockBackdropSourceTest.FakeEngine m = new LockBackdropSourceTest.FakeEngine();
        m.visible = false;
        m.wallpaper = "mgr:49:37:t7";
        m.nativeResult = "!manager:animatedType7";
        m.surfaceResult = "!manager:noSurface";
        return m;
    }

    static final class Broker implements LiveWallpaperShot.Caller {
        Bitmap frame;
        int calls, failuresLeft;
        final List<String> purposes = new ArrayList<>();

        @Override public Bundle call(String authority, String method, Bundle extras) {
            calls++;
            assertEquals(LiveWallpaperShot.AUTHORITY, authority);
            assertEquals(LiveWallpaperShot.METHOD, method);
            assertEquals("lock on the main display", 6, extras.getInt("which"));
            purposes.add(extras.getString("purpose"));
            if (failuresLeft > 0) {
                failuresLeft--;
                return DepthProducer.error("noFrame");
            }
            try {
                return reply(frame);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    static final LiveWallpaperShot.Caller REFUSED = (a, m, e) -> {
        throw new SecurityException("Permission Denial: READ_SEPWALLPAPER_PROVIDER");
    };

    private static Context context() {
        return RuntimeEnvironment.getApplication();
    }

    @Test public void type7WithoutImageEngineIsServedByTheLiveEngineThroughDressroom() {
        Broker broker = new Broker();
        int[] display = new LiveBackdrop(context(), REFUSED, broker).surfaceSize();
        broker.frame = surface(display[0] + 2, display[1], 40);
        LiveBackdrop live = new LiveBackdrop(context(), REFUSED, broker);
        LockBackdropSourceTest.Events events = new LockBackdropSourceTest.Events();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, (c, seen) -> "!wallpaperManager:noProjection",
                events);
        source.setFallback(new FallbackBackdrop(live, managerType7(), () -> true));
        source.setEnabled(true);
        // First render at display size learns the engine's surface size (2 px wider): that frame is
        // never published (its key is no longer the engine's, round 12), the surface-size render is.
        LockBackdropSource.Frame first = source.current();
        assertTrue(events.reasons.toString(), events.reasons.contains("publish:superseded")
                || events.reasons.contains("forView:stale"));
        assertEquals("displayed surface first", LiveWallpaperShot.PURPOSE_SURFACE, broker.purposes.get(0));
        if (first != null) assertEquals("never the display-sized frame", display[0] + 2, first.width());
        LockBackdropSource.Frame frame = source.current();
        assertNotNull(events.reasons.toString(), frame);
        assertEquals("live:dressroom:surface", frame.route());
        assertEquals(display[0] + 2, frame.width());
        assertEquals(display[1], frame.height());
    }

    @Test public void surfaceMapsToTheDisplayLikeTheNativePlacement() {
        Broker broker = new Broker();
        int[] display = new LiveBackdrop(context(), REFUSED, broker).surfaceSize();
        int w = display[0] + 2, h = display[1];
        broker.frame = surface(w, h, 40);
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new LockBackdropSourceTest.Events());
        source.setFallback(new FallbackBackdrop(new LiveBackdrop(context(), REFUSED, broker), managerType7(), () -> true));
        source.setEnabled(true);
        source.current();
        LockBackdropSource.Frame frame = source.current();
        LockBackdropSource.Admission verdict = LockBackdropSource.admission(frame, source.engine(), true, true,
                display[0], display[1], 0, 0, display[0], display[1]);
        assertTrue(verdict.reason(), verdict.admitted());
        assertEquals("centred 1442-on-1440 placement: surface at -1", -1, verdict.surfaceLeft());
        // Full composition: transmitted only (no lens, no light), the glyph at display x=100 shows surface x=101.
        Path square = new Path();
        square.addRect(0, 0, 40, 40, Path.Direction.CW);
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(square);
        RuntimeShader shader = GlyphGlass.create(geometry, frame.bitmap(), frame.width(), frame.height(), 0f, 0f);
        Matrix m = new Matrix();
        m.setTranslate(100, 100);
        assertTrue(GlyphGlass.position(shader, m, verdict.surfaceLeft(), verdict.surfaceTop(), new float[9]));
        Bitmap out = HardwareRender.render(display[0], display[1], c -> {
            c.translate(100, 100);
            Paint p = new Paint();
            p.setShader(shader);
            c.drawPath(square, p);
        });
        int shown = Color.red(out.getPixel(120, 120));
        // Texture is half resolution and blurred: compare to the surface column within the blur.
        assertEquals(121, shown, 6);
        assertEquals(40, Color.green(out.getPixel(120, 120)), 6);
    }

    @Test public void wallpaperChangeAndTransientFailuresRecoverWithoutRestart() {
        Broker broker = new Broker();
        int[] display = new LiveBackdrop(context(), REFUSED, broker).surfaceSize();
        broker.frame = surface(display[0], display[1], 40);
        LiveBackdrop live = new LiveBackdrop(context(), REFUSED, broker);
        FallbackBackdrop fallback = new FallbackBackdrop(live, managerType7(), () -> true);
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new LockBackdropSourceTest.Events());
        source.setFallback(fallback);
        source.setEnabled(true);
        assertEquals(40, Color.green(source.current().bitmap().copy(Bitmap.Config.ARGB_8888, false).getPixel(5, 5)), 3);
        // New layered wallpaper; the first two frame requests fail (service recreated), then it answers.
        broker.frame = surface(display[0], display[1], 200);
        broker.failuresLeft = 2;
        fallback.forgetIdentity();
        source.wallpaperChanged();
        LockBackdropSource.Frame next = null;
        for (int i = 0; i < 4 && next == null; i++) {
            LockBackdropSource.Frame f = source.current();
            if (f != null && Color.green(f.bitmap().copy(Bitmap.Config.ARGB_8888, false).getPixel(5, 5)) > 150) next = f;
        }
        assertNotNull("recovered within the bounded attempts", next);
    }

    @Test public void allRoutesFailingIsReportedPerRoute() {
        Broker broker = new Broker();
        broker.failuresLeft = 100;
        LiveBackdrop live = new LiveBackdrop(context(), REFUSED, broker);
        FallbackBackdrop fallback = new FallbackBackdrop(live, managerType7(), () -> true);
        Bitmap target = Bitmap.createBitmap(10, 20, Bitmap.Config.ARGB_8888);
        String result = fallback.drawNative(target);
        assertTrue(result, result.startsWith("!"));
        assertTrue(result, result.contains("live:direct:surface:refused"));
        assertTrue(result, result.contains("live:dressroom:surface:noFrame"));
        assertTrue(result, result.contains("live:dressroom:render:noFrame"));
        assertTrue(result, result.contains("manager:animatedType7"));
    }

    @Test public void imageEngineAndManagerProvidersArePreserved() {
        // A still wallpaper (not Samsung Live): ManagerBackdrop goes first; the live route is not asked.
        Broker broker = new Broker();
        LockBackdropSourceTest.FakeEngine manager = WallpaperRecoveryTest.manager("mgr:1:1:t0");
        FallbackBackdrop fallback = new FallbackBackdrop(new LiveBackdrop(context(), REFUSED, broker), manager, () -> false);
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new LockBackdropSourceTest.Events());
        source.setFallback(fallback);
        source.setEnabled(true);
        assertEquals("manager:cropped", source.current().route());
        assertEquals(0, broker.calls);
        // A registered ImageEngine always wins over every fallback.
        LockBackdropSourceTest.FakeEngine image = new LockBackdropSourceTest.FakeEngine();
        source.attach(image);
        assertEquals("engine:test", source.current().route());
    }

    @Test public void dressroomPlacesTheLiveFrameOnTheDisplayForTheDepthMask() {
        Bitmap frame = surface(102, 50, 10);
        Bitmap image = Bitmap.createBitmap(50, 25, Bitmap.Config.ARGB_8888);
        DepthProducer.placeOnDisplay(frame, image, 100, 50, LiveBackdrop.OFFSET);
        // Display x=0 is surface x=1 (centred); image is half the display.
        assertEquals(2 * 10 + 1, Color.red(image.getPixel(10, 10)), 2);
    }
}
