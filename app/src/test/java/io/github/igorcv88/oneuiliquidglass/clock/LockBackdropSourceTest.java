package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Reproduces the third physical run: glass requested 20 times over an already drawn static wallpaper,
 * no backdrop ever published. The producer must not wait for a native redraw.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LockBackdropSourceTest {
    private static final Executor DIRECT = Runnable::run;

    @Test public void glassEnabledAfterTheWallpaperWasDrawnPublishesWithoutANativeRedraw() {
        FakeEngine engine = new FakeEngine();
        Events events = new Events();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, events);
        // The engine drew long before glass was switched on; only its registration was seen.
        source.attach(engine);
        source.setEnabled(true);
        // The request runs (synchronously here) and the texture is served by the same call.
        LockBackdropSource.Frame frame = source.current();
        assertNotNull(frame);
        assertEquals("engine:test", frame.route());
        assertEquals(1, engine.nativeDraws);
        assertEquals(engine.width, frame.width());
        assertEquals(Math.round(engine.width * LockBackdropSource.TEXTURE_SCALE), frame.bitmap().getWidth());
        assertEquals(1, events.ready);
        // Cached: further draws reuse the texture.
        assertSame(frame, source.current());
        assertEquals(1, engine.nativeDraws);
    }

    @Test public void stateChangesInvalidateAndRecover() {
        FakeEngine engine = new FakeEngine();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new Events());
        source.attach(engine);
        source.setEnabled(true);
        source.current();
        LockBackdropSource.Frame first = source.current();
        assertNotNull(first);
        source.invalidate(engine, false);           // which / surface / dim change
        LockBackdropSource.Frame second = source.current();
        assertNotNull(second);
        assertNotSame(first, second);
        assertTrue(second.revision() > first.revision());
        engine.dim = "dark";                         // native dim changes the key itself
        source.current();
        assertTrue(source.current().revision() > second.revision());
        source.invalidate(engine, true);            // engine destroyed
        assertNull(source.current());
        source.setEnabled(false);
        assertNull(source.current());
    }

    @Test public void aCompletionForAnOlderRevisionIsDropped() {
        FakeEngine engine = new FakeEngine();
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        Events events = new Events();
        LockBackdropSource source = new LockBackdropSource(queue::add, DIRECT, null, events);
        source.attach(engine);
        source.setEnabled(true);
        assertNull(source.current());
        source.nativeDrawn(engine, null);           // new wallpaper while the first render runs
        queue.poll().run();
        assertNull("stale texture never published", source.current());
        assertTrue(events.reasons.contains("publish:superseded"));
        while (!queue.isEmpty()) queue.poll().run();
        assertNotNull(source.current());
    }

    /**
     * Round 17b, owner's long-idle wake log: the static refresh bound made the first wake lose its
     * texture (noFrame, native body, refraction after ~1 s). Revalidation keeps serving the frame
     * of the same identity while the re-render runs, then publishes the fresh one.
     */
    @Test public void revalidationKeepsTheTextureOnScreenWhileItIsRerendered() {
        FakeEngine engine = new FakeEngine();
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        LockBackdropSource source = new LockBackdropSource(queue::add, DIRECT, null, new Events());
        source.attach(engine);
        source.setEnabled(true);
        source.current();
        while (!queue.isEmpty()) queue.poll().run();
        LockBackdropSource.Frame first = source.current();
        assertNotNull(first);
        assertEquals("rerender", source.revalidate());
        assertSame("no gap at wake: the valid frame is served", first, source.current());
        assertEquals("one background render, not one per draw", 1, queue.size());
        assertSame(first, source.current());
        queue.poll().run();
        LockBackdropSource.Frame fresh = source.current();
        assertNotSame(first, fresh);
        assertTrue(fresh.revision() > first.revision());
        assertTrue("nothing more is produced afterwards", queue.isEmpty());
        assertSame(fresh, source.current());
    }

    @Test public void aChangedWallpaperIsNeverServedTheOldTextureDuringRevalidation() {
        FakeEngine engine = new FakeEngine();
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        LockBackdropSource source = new LockBackdropSource(queue::add, DIRECT, null, new Events());
        source.attach(engine);
        source.setEnabled(true);
        source.current();
        while (!queue.isEmpty()) queue.poll().run();
        assertNotNull(source.current());
        source.revalidate();
        engine.wallpaper = engine.wallpaper + "-new";
        assertNull("another identity: the old photo is not reused", source.current());
    }

    @Test public void routesFallBackAndNeverAssumeACentreCrop() {
        FakeEngine engine = new FakeEngine();
        engine.nativeResult = "!engine:IllegalStateException";
        engine.surfaceResult = "!surface:invalid";
        Events events = new Events();
        List<LockBackdropSource.Observation> replays = new ArrayList<>();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, (canvas, seen) -> {
            replays.add(seen);
            canvas.drawColor(Color.BLUE);
            return "wallpaperManager";
        }, events);
        source.attach(engine);
        source.setEnabled(true);
        source.current();
        assertNull("no observed projection: unavailable", source.current());
        assertTrue(events.reasons.stream().anyMatch(r -> r.contains("wallpaperManager:noProjection")));
        assertTrue(replays.isEmpty());

        LockBackdropSource.Observation seen = new LockBackdropSource.Observation(
                List.of(new Rect(0, 0, 100, 200)), .5f, 50, 100, engine.width, engine.height);
        source.nativeDrawn(engine, seen);
        LockBackdropSource.Frame frame = source.current();
        assertNotNull(frame);
        assertEquals("wallpaperManager", frame.route());
        assertSame(seen, replays.get(0));
    }

    @Test public void anEmptyNativeDrawIsNotAWallpaper() {
        FakeEngine engine = new FakeEngine();
        engine.paint = false;                        // e.g. a recycled source bitmap: nothing drawn
        engine.surfaceResult = null;
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new Events());
        source.attach(engine);
        source.setEnabled(true);
        for (int i = 0; i < 5; i++) assertNull(source.current());
        assertEquals("bounded retries", LockBackdropSource.MAX_ATTEMPTS, engine.nativeDraws);
    }

    @Test public void onlyTheMainLockEngineIsAttached() {
        FakeEngine home = new FakeEngine();
        home.main = false;
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new Events());
        source.attach(home);
        source.setEnabled(true);
        assertNull(source.current());
        assertNull(source.engine());
    }

    @Test public void keyguardZoomStartsUntransformed() {
        assertFalse(ClockBackdrop.zooming(false, 0f));
        assertFalse(ClockBackdrop.zooming(false, 1f));
        assertTrue(ClockBackdrop.zooming(false, 1.025f));
        assertTrue(ClockBackdrop.zooming(true, 1f));
    }

    @Test public void projectionMatchesTheNativeCoverFitWithScaledCropHints() {
        // No hint: cover fit centred, exactly the native rounded offsets.
        Matrix plain = NativeProjection.matrix(2000, 1000, null, 1f, 1080, 2340);
        RectF mapped = new RectF(0, 0, 2000, 1000);
        plain.mapRect(mapped);
        assertEquals(2340f, mapped.height(), .01f);
        assertEquals(Math.round((1080 - 2000 * 2.34f) * .5f), mapped.left, .01f);
        // A portrait hint on a half-scale bitmap: the crop is scaled before fitting.
        List<Rect> hints = List.of(new Rect(0, 0, 4000, 2000), new Rect(1000, 0, 2080, 2340));
        assertEquals(hints.get(1), NativeProjection.nearestHint(1080, 2340, hints));
        Matrix hinted = NativeProjection.matrix(2000, 1170, hints, .5f, 1080, 2340);
        RectF crop = new RectF(500, 0, 1040, 1170);
        hinted.mapRect(crop);
        assertEquals(0f, crop.left, .01f);
        assertEquals(1080f, crop.right, .01f);
        assertEquals(2340f, crop.bottom, .01f);
    }

    @Test public void blurIsContinuousToTheBorderAndPreservesFlatColour() {
        int w = 40, h = 10;
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px[y * w + x] = x < 20 ? 0xff000000 : 0xffffffff;
        BackdropBlur.gaussian(px, w, h, 3f);
        assertEquals(0xff000000, px[5 * w]);               // flat field reaches the border unchanged
        assertEquals(0xffffffff, px[5 * w + w - 1]);
        int last = -1;
        for (int x = 0; x < w; x++) {                      // monotone ramp across the step
            int v = px[5 * w + x] & 255;
            assertTrue(v >= last);
            last = v;
        }
        int mid = px[5 * w + 20] & 255;
        assertTrue(mid > 60 && mid < 200);
    }


    private static LockBackdropSource.Frame publish(LockBackdropSource source, FakeEngine engine) {
        source.attach(engine);
        source.setEnabled(true);
        source.current();
        LockBackdropSource.Frame frame = source.current();
        assertNotNull(frame);
        return frame;
    }

    @Test public void aPublishedTextureStaysValidWhileTheEngineIsHidden() {
        // Fourth physical run: READY gen 9/11/13, then forView rejected every draw with engineHidden.
        FakeEngine engine = new FakeEngine();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new Events());
        LockBackdropSource.Frame frame = publish(source, engine);
        engine.visible = false;
        assertSame(frame, source.current());
        assertNull(LockBackdropSourceTest.admit(frame, source.engine(), true, true, engine.width, engine.height));
        engine.zoom = true;  // a hidden engine's animator does not transform the displayed wallpaper
        assertNull(LockBackdropSourceTest.admit(frame, source.engine(), true, true, engine.width, engine.height));
        engine.visible = true;
        assertEquals("zoom", LockBackdropSourceTest.admit(frame, source.engine(), true, true, engine.width, engine.height));
    }

    @Test public void anInactiveOrPreviewEngineNeverDisplacesTheSelectedOne() {
        FakeEngine lock = new FakeEngine();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new Events());
        LockBackdropSource.Frame frame = publish(source, lock);
        FakeEngine preview = new FakeEngine();
        preview.preview = true;
        FakeEngine hidden = new FakeEngine();
        hidden.visible = false;
        FakeEngine dead = new FakeEngine();
        dead.alive = false;
        for (FakeEngine e : new FakeEngine[] {preview, hidden, dead}) source.attach(e);  // onVisibilityChanged / redraw hooks
        assertSame(lock, source.engine());
        assertSame(frame, source.current());
        // The selected engine is destroyed: the remaining live lock engine takes over.
        source.invalidate(lock, true);
        assertSame(hidden, source.engine());
        // A visible engine outranks a hidden one.
        FakeEngine shown = new FakeEngine();
        source.attach(shown);
        assertSame(shown, source.engine());
    }

    @Test public void aWallpaperChangeInvalidatesThePreviousTexture() {
        FakeEngine engine = new FakeEngine();
        LockBackdropSource source = new LockBackdropSource(new ArrayDeque<Runnable>()::add, DIRECT, null, new Events());
        // Render synchronously first.
        LockBackdropSource direct = new LockBackdropSource(DIRECT, DIRECT, null, new Events());
        LockBackdropSource.Frame frame = publish(direct, engine);
        engine.wallpaper = "6:13:3";
        assertEquals("wallpaperChanged",
                LockBackdropSourceTest.admit(frame, direct.engine(), true, true, engine.width, engine.height));
        LockBackdropSource.Frame next = direct.current();
        assertNotNull("re-rendered for the new wallpaper", next);
        assertNotSame(frame, next);
        assertNull(LockBackdropSourceTest.admit(next, direct.engine(), true, true, engine.width, engine.height));
        assertNull(source.current());
    }

    @Test public void admissionChecksSceneAndSize() {
        FakeEngine engine = new FakeEngine();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new Events());
        LockBackdropSource.Frame frame = publish(source, engine);
        assertEquals("display", LockBackdropSourceTest.admit(frame, engine, false, true, engine.width, engine.height));
        assertEquals("rotation", LockBackdropSourceTest.admit(frame, engine, true, false, engine.width, engine.height));
        assertEquals("coverage", LockBackdropSourceTest.admit(frame, engine, true, true, engine.width, engine.height + 1));
        assertEquals("noFrame", LockBackdropSourceTest.admit(null, engine, true, true, 1, 1));
        engine.alive = false;
        assertEquals("engineDestroyed", LockBackdropSourceTest.admit(frame, engine, true, true, engine.width, engine.height));
    }


    /** Root at the display origin with the display's size. */
    static String admit(LockBackdropSource.Frame frame, LockBackdropSource.Engine engine, boolean primary,
            boolean rotation0, int width, int height) {
        return LockBackdropSource.admission(frame, engine, primary, rotation0, width, height, 0, 0, width, height)
                .reason();
    }

    @Test public void theRealDzifSurfaceIsWiderThanTheWindowAndIsPlacedByTheWallpaperOffset() {
        // Fifth physical run: surface 1442x3120, window 1440x3120 -> rejected "rootSize" every draw.
        FakeEngine engine = new FakeEngine();
        engine.width = 1442;
        engine.height = 3120;
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new Events());
        LockBackdropSource.Frame frame = publish(source, engine);
        assertEquals(721, frame.bitmap().getWidth());
        // WMS LTR default offset 0: the surface starts at the display's left edge.
        LockBackdropSource.Admission a = LockBackdropSource.admission(frame, engine, true, true, 1440, 3120, 0, 0, 1440, 3120);
        assertNull(a.reason());
        assertEquals(0, a.surfaceLeft());
        engine.offsets = new float[] {.5f, .5f};
        assertEquals(-1, LockBackdropSource.admission(frame, engine, true, true, 1440, 3120, 0, 0, 1440, 3120).surfaceLeft());
        engine.offsets = new float[] {1f, 0f};
        assertEquals(-2, LockBackdropSource.admission(frame, engine, true, true, 1440, 3120, 0, 0, 1440, 3120).surfaceLeft());
        engine.offsets = null;
        assertEquals("placementUnknown", LockBackdropSource.admission(frame, engine, true, true, 1440, 3120, 0, 0, 1440, 3120).reason());
    }

    @Test public void placementFollowsTheFrameworkFormulaForLargeAndAsymmetricSurfaces() {
        // AOSP WallpaperController: -(int)(avail * offset + .5f) per axis.
        assertArrayEquals(new int[] {-360, 0}, LockBackdropSource.surfaceOrigin(2880, 3120, 1440, 3120, new float[] {.25f, .5f}));
        assertArrayEquals(new int[] {-1440, -40}, LockBackdropSource.surfaceOrigin(2880, 3200, 1440, 3120, new float[] {1f, .5f}));
        assertArrayEquals(new int[] {0, 0}, LockBackdropSource.surfaceOrigin(1400, 3000, 1440, 3120, new float[] {.5f, .5f}));
        assertNull(LockBackdropSource.surfaceOrigin(1442, 3120, 1440, 3120, new float[] {Float.NaN, 0f}));
    }

    @Test public void coverageRejectsOnlyARealGap() {
        FakeEngine engine = new FakeEngine();
        engine.width = 1400;                                  // narrower than the display: a real gap
        engine.height = 3120;
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new Events());
        LockBackdropSource.Frame frame = publish(source, engine);
        assertEquals("coverage", LockBackdropSource.admission(frame, engine, true, true, 1440, 3120, 0, 0, 1440, 3120).reason());
        // A window inset inside the display (status-bar-less root) is still covered.
        assertNull(LockBackdropSource.admission(frame, engine, true, true, 1440, 3120, 0, 100, 1400, 3020).reason());
        // Large mismatch with offset: 2880-wide surface scrolled to the far right still covers.
        engine.width = 2880;
        LockBackdropSource.Frame wide = publish(new LockBackdropSource(DIRECT, DIRECT, null, new Events()), engine);
        engine.offsets = new float[] {1f, 0f};
        LockBackdropSource.Admission a = LockBackdropSource.admission(wide, engine, true, true, 1440, 3120, 0, 0, 1440, 3120);
        assertNull(a.reason());
        assertEquals(-1440, a.surfaceLeft());
    }

    /**
     * Round 14: a rotating collection shows the same scene again on the next lap. Its own earlier
     * texture is served at once; another scene's is never served, and a real wallpaper change or a
     * blur change drops them.
     */
    @Test public void aSceneShownAgainGetsItsOwnTextureNeverAnotherScenes() {
        FakeEngine engine = new FakeEngine();
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        Events events = new Events();
        LockBackdropSource source = new LockBackdropSource(queue::add, DIRECT, null, events);
        source.attach(engine);
        source.setEnabled(true);
        engine.wallpaper = "6:12:3:sA";
        assertNull(source.current());
        while (!queue.isEmpty()) queue.poll().run();
        LockBackdropSource.Frame a = source.current();
        assertNotNull(a);
        // Scene B: its capture is still running; A's texture is never served for it.
        engine.wallpaper = "6:12:3:sB";
        assertNull("no texture of the previous photo", source.current());
        while (!queue.isEmpty()) queue.poll().run();
        LockBackdropSource.Frame b = source.current();
        assertNotNull(b);
        assertNotSame(a, b);
        // Back to A: served at once (same identity), while a fresh capture runs.
        engine.wallpaper = "6:12:3:sA";
        assertSame("A's own texture", a, source.current());
        assertEquals(1, events.reused);
        while (!queue.isEmpty()) queue.poll().run();
        // A new scene C never takes A or B.
        engine.wallpaper = "6:12:3:sC";
        assertNull(source.current());
        while (!queue.isEmpty()) queue.poll().run();
        // Blur change: kept textures no longer match the processing.
        source.setBlur(9f);
        engine.wallpaper = "6:12:3:sA";
        assertNull("blur changed: nothing kept", source.current());
        while (!queue.isEmpty()) queue.poll().run();
        engine.wallpaper = "6:12:3:sB";
        assertNull(source.current());
        while (!queue.isEmpty()) queue.poll().run();
        // A real wallpaper change (new collection or crop): every kept texture goes.
        source.wallpaperChanged();
        engine.wallpaper = "6:12:3:sA";
        assertNull("wallpaper changed: nothing kept", source.current());
        assertTrue(source.recentScenes() <= LockBackdropSource.RECENT_SCENES);
    }

    @Test public void keptTexturesAreBounded() {
        FakeEngine engine = new FakeEngine();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new Events());
        source.attach(engine);
        source.setEnabled(true);
        for (String s : new String[] {"a", "b", "c", "d", "e"}) {
            engine.wallpaper = "6:12:3:s" + s;
            assertNotNull(source.current());
        }
        assertEquals(LockBackdropSource.RECENT_SCENES, source.recentScenes());
        source.setEnabled(false);
        assertEquals(0, source.recentScenes());
    }

    /**
     * Round 15: a capture with the wrong content (taken while the wallpaper looked different) kept
     * the same identity at every wake and stayed until the editor forced a change. The wake check
     * re-captures in the background and replaces only a texture whose content differs.
     */
    @Test public void wakeCheckReplacesACaptureWhoseContentDiffersAndKeepsAGoodOne() {
        FakeEngine engine = new FakeEngine();
        engine.nativeResult = "capture:belowSystemUi";
        engine.base = Color.rgb(200, 200, 205);          // the wrong, washed-out capture
        Events events = new Events();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, events);
        source.attach(engine);
        source.setEnabled(true);
        LockBackdropSource.Frame wrong = source.current();
        assertNotNull(wrong);
        // Next wake: the wallpaper as it really is.
        engine.base = Color.rgb(30, 90, 40);
        source.verify("wake");
        LockBackdropSource.Frame fixed = source.current();
        assertNotSame("content differed: replaced", wrong, fixed);
        assertEquals(1, events.replaced);
        // Same content at the next wake: kept, no new texture.
        source.verify("wake");
        assertSame(fixed, source.current());
        assertEquals(1, events.replaced);
        assertEquals(2, events.verified);
        // Engine routes draw the wallpaper themselves: not checked.
        FakeEngine direct = new FakeEngine();
        LockBackdropSource other = new LockBackdropSource(DIRECT, DIRECT, null, events);
        other.attach(direct);
        other.setEnabled(true);
        assertNotNull(other.current());
        int draws = direct.nativeDraws;
        other.verify("wake");
        assertEquals(draws, direct.nativeDraws);
    }

    /** The check never waits behind production nor blocks it: it runs on its own executor. */
    @Test public void wakeCheckRunsBesideProduction() {
        FakeEngine engine = new FakeEngine();
        engine.nativeResult = "capture:belowSystemUi";
        ArrayDeque<Runnable> production = new ArrayDeque<>(), checks = new ArrayDeque<>();
        LockBackdropSource source = new LockBackdropSource(production::add, DIRECT, null, new Events());
        source.verifier(checks::add);
        source.attach(engine);
        source.setEnabled(true);
        source.current();
        while (!production.isEmpty()) production.poll().run();
        LockBackdropSource.Frame a = source.current();
        assertNotNull(a);
        source.verify("wake");
        assertEquals("check queued on its own executor", 1, checks.size());
        assertTrue(production.isEmpty());
        // A new scene while the check is pending: its production starts at once.
        engine.wallpaper = "6:12:3:sNext";
        engine.base = Color.rgb(200, 40, 40); // another photo (the same pixels would be refused: R18)
        assertNull(source.current());
        assertEquals(1, production.size());
        production.poll().run();
        LockBackdropSource.Frame next = source.current();
        assertNotNull(next);
        // The stale check completes afterwards and is dropped.
        checks.poll().run();
        assertSame(next, source.current());
    }

    @Test public void signatureSeesContentNotNoise() {
        int w = 72, h = 156;
        int[] a = new int[w * h], b = new int[w * h];
        java.util.Arrays.fill(a, Color.rgb(200, 200, 205));
        for (int i = 0; i < b.length; i++) b[i] = (i / w) < h / 2 ? Color.rgb(200, 200, 205) : Color.rgb(30, 90, 40);
        assertEquals(0f, LockBackdropSource.difference(LockBackdropSource.signature(a, w, h),
                LockBackdropSource.signature(a, w, h)), 1e-6f);
        assertTrue(LockBackdropSource.difference(LockBackdropSource.signature(a, w, h),
                LockBackdropSource.signature(b, w, h)) > LockBackdropSource.VERIFY_DIFF);
    }

    static final class Events implements LockBackdropSource.Listener {
        int ready, reused, verified, replaced;
        @Override public void backdropVerified(LockBackdropSource.Frame frame, String why, float diff, boolean r) {
            verified++;
            if (r) replaced++;
        }
        @Override public void backdropReused(LockBackdropSource.Frame frame) { reused++; }
        final List<String> reasons = new ArrayList<>();
        @Override public void backdropChanged(LockBackdropSource.Frame frame) { ready++; }
        @Override public void backdropRejected(String stage, String reason, long revision, String route) {
            reasons.add(stage + ":" + reason);
        }
    }

    static class FakeEngine implements LockBackdropSource.Engine {
        int width = 108, height = 234;
        boolean main = true, paint = true, visible = true, alive = true, preview = false, zoom = false;
        String wallpaper = "6:12:3";
        float[] offsets = {0f, 0f};
        String dim = "none", nativeResult = "engine:test", surfaceResult = "!surface:none";
        int nativeDraws;
        int base = Color.rgb(30, 120, 200);

        @Override public boolean mainLock() { return main; }
        @Override public boolean visible() { return visible; }
        @Override public boolean alive() { return alive; }
        @Override public boolean preview() { return preview; }
        @Override public String wallpaperIdentity() { return wallpaper; }
        @Override public float[] wallpaperOffsets() { return offsets; }
        @Override public int[] surfaceSize() { return new int[] {width, height}; }
        @Override public boolean transforming() { return zoom; }
        @Override public String stateKey() { return dim; }
        @Override public String drawNative(Bitmap target) {
            nativeDraws++;
            if (nativeResult.startsWith("!")) return nativeResult;
            if (paint) {
                Canvas c = new Canvas(target);
                c.drawColor(base);
                Paint p = new Paint();
                p.setColor(Color.YELLOW);
                c.drawRect(0, 0, target.getWidth() / 2f, target.getHeight(), p);
            }
            return nativeResult;
        }
        @Override public String copySurface(Bitmap target) { return surfaceResult; }
        @Override public String checkNative(Bitmap target) { return drawNative(target); }
    }

    private static float[] sig(float base) {
        float[] s = new float[LockBackdropSource.SIG_W * LockBackdropSource.SIG_H];
        for (int i = 0; i < s.length; i++) s[i] = base + (i % 7) * .05f;
        return s;
    }

    /** R18: the previous photo, or a black undrawn wallpaper, is never stored under a new scene. */
    @Test public void aCaptureOfAnotherScenesPixelsOrABlankWallpaperIsRefused() {
        java.util.Map<String, float[]> others = new java.util.HashMap<>();
        others.put("live:157:37:sA", sig(.2f));
        assertEquals("foreignScene", LockBackdropSource.admission(sig(.2f), "live:157:37:sB", others));
        assertEquals("blank", LockBackdropSource.admission(new float[others.get("live:157:37:sA").length],
                "live:157:37:sB", others));
        assertNull("its own scene re-captured", LockBackdropSource.admission(sig(.2f), "live:157:37:sA", others));
        assertNull("another photo", LockBackdropSource.admission(sig(.5f), "live:157:37:sB", others));
        assertNull(LockBackdropSource.admission(null, "x", others));
    }

    /**
     * R22 (G5): after a wallpaper save the first capture still showed the previous photo and was
     * refused, yet the epoch was completed as ready. No texture for the new photo, and request()
     * never asked again: tier B at every wake until another edit. Ready now means published.
     */
    @Test public void aRefusedCaptureAfterASaveIsAskedAgainAndTheWakeRearmsIt() {
        FakeEngine engine = new FakeEngine();
        engine.nativeResult = "capture:belowSystemUi";
        engine.wallpaper = "6:12:3:sOld";
        engine.base = Color.rgb(30, 90, 40);
        Events events = new Events();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, events);
        source.attach(engine);
        source.setEnabled(true);
        assertNotNull(source.current());
        // Saved: new identity, but the capture still shows the old photo (same pixels).
        engine.wallpaper = "6:13:3:sNew";
        assertNull(source.current());
        assertTrue(events.reasons.toString(), events.reasons.contains("publish:foreignScene"));
        assertFalse("refused is not ready", source.status().contains("ready=true"));
        // Every attempt of this round refused: exhausted, backing off.
        assertNull(source.current());
        assertNull(source.current());
        int draws = engine.nativeDraws;
        assertNull(source.current());
        assertEquals("backoff: no fourth attempt on a draw", draws, engine.nativeDraws);
        // The new photo is now on screen; back on the lock screen the wake rearms one round.
        engine.base = Color.rgb(230, 230, 240); // a brighter photo (equal luma would read as the old one)
        source.verify("wake");
        assertTrue(events.reasons.stream().anyMatch(r -> r.startsWith("reacquire:wake")));
        LockBackdropSource.Frame fresh = source.current();
        assertNotNull("the new photo's texture, without another edit " + events.reasons + " " + source.status(), fresh);
        assertEquals("6:13:3:sNew", engine.wallpaper);
        assertTrue(source.status().contains("ready=true"));
        // A served texture is not reacquired again.
        int ready = events.ready;
        source.verify("wake");
        assertSame(fresh, source.current());
        assertEquals(ready, events.ready);
    }
}
