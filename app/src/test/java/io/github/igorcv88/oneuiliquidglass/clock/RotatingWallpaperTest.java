package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import io.github.igorcv88.oneuiliquidglass.glass.LayerCapture;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Rotating collection (custompack, same wallpaper ids, the photo changes per scene): the texture
 * is never the previous photo. Photos A/B/C have the same size; only their content differs.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class RotatingWallpaperTest {
    static final int A = Color.rgb(200, 40, 40), B = Color.rgb(40, 200, 40), C = Color.rgb(40, 40, 200);

    /** Each capture shows the next photo of the list (the last repeats). */
    static final class Photos implements CaptureBackdrop.Capturer {
        final int[] shown;
        int calls;
        Photos(int... shown) { this.shown = shown; }
        @Override public LayerCapture.Result capture(int displayId, android.graphics.Rect crop, float scale) {
            int color = shown[Math.min(calls++, shown.length - 1)];
            int w = Math.max(1, Math.round(crop.width() * scale)), h = Math.max(1, Math.round(crop.height() * scale));
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            b.eraseColor(color);
            return new LayerCapture.Result(b, null, 3);
        }
    }

    static CaptureBackdrop capture(Photos photos, boolean rotating, String... scenes) {
        Context context = RuntimeEnvironment.getApplication();
        CaptureBackdrop c = new CaptureBackdrop(context, () -> true, photos);
        c.sleeper = ms -> { };
        int[] read = {0};
        c.scene = () -> scenes[Math.min(read[0]++, scenes.length - 1)];
        c.rotating = () -> rotating;
        return c;
    }

    static int drawn(CaptureBackdrop c, String[] route) {
        Bitmap target = Bitmap.createBitmap(36, 78, Bitmap.Config.ARGB_8888);
        route[0] = c.drawNative(target);
        return target.getPixel(18, 39);
    }

    @Test public void theFirstCaptureAfterWakeIsNotTakenWhileThePreviousPhotoIsStillPresented() {
        String[] route = new String[1];
        // Wake: the old photo A is still on screen for the first capture, then B is presented.
        int color = drawn(capture(new Photos(A, B, B), true, "s2"), route);
        assertEquals("capture:belowSystemUi", route[0]);
        assertEquals("the new photo, never the previous one", B, color);
    }

    @Test public void aSceneChangeDuringAcquisitionStartsOver() {
        String[] route = new String[1];
        // sceneBefore s1, after capture 1 s1, after capture 2 s2 (changed), then s2.
        int color = drawn(capture(new Photos(A, A, C, C), true, "s1", "s1", "s2", "s2", "s2"), route);
        assertEquals("capture:belowSystemUi", route[0]);
        assertEquals("settled on the new scene's photo", C, color);
    }

    @Test public void boundDepthCaptureAbortsOnSceneChangeBeforeOrDuringShot() {
        Bitmap target = Bitmap.createBitmap(36, 78, Bitmap.Config.ARGB_8888);
        Photos before = new Photos(A, B);
        assertEquals("!capture:sceneChanged",
                capture(before, true, "s1", "s2").drawNative(target, "s1"));
        assertEquals(0, before.calls);
        Photos during = new Photos(A, B);
        assertEquals("!capture:sceneChanged",
                capture(during, true, "s1", "s1", "s2").drawNative(target, "s1"));
        assertEquals(1, during.calls);
        assertEquals(0, target.getPixel(18, 39));
        target.recycle();
    }

    @Test public void boundDepthCaptureAcceptsOnlySettledExpectedScene() {
        Bitmap target = Bitmap.createBitmap(36, 78, Bitmap.Config.ARGB_8888);
        assertEquals("capture:belowSystemUi",
                capture(new Photos(A, B, B), true, "s1").drawNative(target, "s1"));
        assertEquals(B, target.getPixel(18, 39));
        target.recycle();
    }

    @Test public void aRotatingCollectionNeverAcceptsAnUnsettledFrame() {
        String[] route = new String[1];
        drawn(capture(new Photos(A, B, C, A, B), true, "s1"), route);
        assertEquals("!capture:unsettled", route[0]);
        // A non-rotating wallpaper (subtle animation) still gets a frame.
        drawn(capture(new Photos(A, B, C, A, B), false, "s1"), route);
        assertEquals("capture:belowSystemUi", route[0]);
    }

    @Test public void aResultProducedForThePreviousSceneIsNeverPublished() {
        LockBackdropSourceTest.FakeEngine engine = new LockBackdropSourceTest.FakeEngine();
        engine.wallpaper = "mgr:61:37:t3:sA";
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        Executor direct = Runnable::run;
        LockBackdropSourceTest.Events events = new LockBackdropSourceTest.Events();
        LockBackdropSource source = new LockBackdropSource(queue::add, direct, null, events);
        source.attach(engine);
        source.setEnabled(true);
        assertNull(source.current());
        // Same wallpaper ids, another scene, while the first acquisition runs (no callback fired).
        engine.wallpaper = "mgr:61:37:t3:sB";
        queue.poll().run();
        assertNull("the previous photo is not served under the new scene", source.current());
        assertTrue(events.reasons.contains("publish:superseded"));
        while (!queue.isEmpty()) queue.poll().run();
        LockBackdropSource.Frame frame = source.current();
        assertNotNull("re-acquired for the new scene", frame);
        assertTrue(frame.identity().contains(":sB"));
        // Repeated lock/unlock with the same scene reuses it; a new scene invalidates it.
        engine.wallpaper = "mgr:61:37:t3:sC";
        LockBackdropSource.Admission verdict = LockBackdropSource.admission(frame, engine, true, true,
                engine.width, engine.height, 0, 0, engine.width, engine.height);
        assertFalse(verdict.admitted());
    }

    @Test public void sceneTokenFallsBackToTheWakeEpochAndCustompackIsRotating() {
        Context context = RuntimeEnvironment.getApplication();
        WallpaperScene.forget();
        String token = WallpaperScene.token(context);
        assertTrue("no scene API on the host: wake epoch", token.startsWith("w"));
        assertTrue(WallpaperScene.rotating(3));
        assertFalse(WallpaperScene.rotating(0));
        assertFalse(WallpaperScene.rotating(7));
    }

    /**
     * Round 16f: a settled capture must still read the wallpaper type. Otherwise, with Depth off,
     * a static layered wallpaper (type 7, no scene id) stays "unknown" and the wake epoch advances on
     * every screen-on, so no texture is ever reused.
     */
    @Test public void aSettledCaptureStillReadsTheWallpaperType() {
        String[] route = new String[1];
        Context context = RuntimeEnvironment.getApplication();
        CaptureBackdrop c = new CaptureBackdrop(context, () -> true, new Photos(A, A));
        c.sleeper = ms -> { };
        c.scene = () -> "w1";
        int[] reads = {0};
        c.rotating = () -> { reads[0]++; return false; };
        drawn(c, route);
        assertEquals("capture:belowSystemUi", route[0]);
        assertEquals("type read on the settled path", 1, reads[0]);
    }

    @Test public void aKnownStaticTypeKeepsItsEpochAcrossQuickWakes() {
        assertFalse(WallpaperScene.advanceEpoch(7, 3_000L));
        assertTrue(WallpaperScene.advanceEpoch(WallpaperScene.TYPE_UNKNOWN, 3_000L));
        assertTrue(WallpaperScene.advanceEpoch(3, 3_000L));
        assertFalse(WallpaperScene.advanceEpoch(7, WallpaperScene.STATIC_REFRESH_MS));
    }
}
