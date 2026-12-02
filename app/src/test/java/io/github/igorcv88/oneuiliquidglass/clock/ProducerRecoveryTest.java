package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import io.github.igorcv88.oneuiliquidglass.clock.fakesdk.FakeSdk;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Ninth physical run: depth "capture:NoSuchMethodException" x3; backdrop producer without frames. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ProducerRecoveryTest {
    private static final Executor DIRECT = Runnable::run;
    private static final String PROVIDER = FakeSdk.Provider.class.getName(), CAPTURE = FakeSdk.Capture.class.getName();

    @Before public void reset() {
        FakeSdk.supported = true;
        FakeSdk.initThrows = false;
        FakeSdk.captured = true;
        FakeSdk.withOutput = true;
        FakeSdk.releases = 0;
        FakeSdk.cutout = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888);
        new Canvas(FakeSdk.cutout).drawCircle(20, 30, 18, paint(Color.WHITE));
        FakeSdk.bounds = new Rect(100, 50, 140, 110);
        FakeSdk.Impl.reset(false);
        OWNER.busy = false;
        OWNER.epoch = 0;
        OWNER.initDuringCapture = false;
    }

    /** Simulated Dressroom: editor/native session flag and native init() counter. */
    static final class Owner implements ObjectCaptureContract.Ownership {
        boolean busy, initDuringCapture;
        long epoch;
        @Override public boolean nativeBusy() { return busy; }
        @Override public long nativeEpoch() {
            if (initDuringCapture && FakeSdk.Impl.initialized()) epoch++;
            return epoch;
        }
        @Override public void module(boolean on) {}
    }

    private static final Owner OWNER = new Owner();

    private static Paint paint(int c) {
        Paint p = new Paint();
        p.setColor(c);
        return p;
    }

    private static ObjectCaptureContract contract() {
        return new ObjectCaptureContract(ProducerRecoveryTest.class.getClassLoader(), PROVIDER, CAPTURE, OWNER);
    }

    private static Context context() {
        return RuntimeEnvironment.getApplication();
    }

    @Test public void kotlinGetterIsResolvedWhereTheOldNameThrewNoSuchMethod() throws Exception {
        // The round-7/9 code asked for getIsCaptured(): it does not exist on the real result class.
        assertThrows(NoSuchMethodException.class, () -> FakeSdk.Result.class.getMethod("getIsCaptured"));
        List<ObjectCaptureContract.Subject> subjects = contract().segment(context(), Bitmap.createBitmap(200, 200,
                Bitmap.Config.ARGB_8888));
        assertEquals(1, subjects.size());
        assertEquals(FakeSdk.bounds, subjects.get(0).bounds());
        assertEquals("released after use", 1, FakeSdk.releases);
    }

    @Test public void eachFailureNamesItsStage() {
        Bitmap image = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888);
        FakeSdk.supported = false;
        assertStage("sdk", image);
        FakeSdk.supported = true;
        FakeSdk.initThrows = true;
        ObjectCaptureContract.Failure init = assertStage("init", image);
        assertTrue(init.getMessage(), init.getMessage().contains("IllegalStateException"));
        assertEquals("a failed init owns nothing, so nothing is released", 0, FakeSdk.releases);
        assertFalse(FakeSdk.Impl.initialized());
        FakeSdk.initThrows = false;
        FakeSdk.captured = false;
        assertStage("noSubject", image);
        FakeSdk.captured = true;
        FakeSdk.bounds = new Rect();
        assertStage("invalidMask", image);
        ObjectCaptureContract.Failure missing = assertThrows(ObjectCaptureContract.Failure.class,
                () -> ObjectCaptureContract.method(FakeSdk.OldResult.class, new Class<?>[0], "getOutput"));
        assertEquals("method", missing.stage);
        assertTrue(missing.getMessage(), missing.getMessage().contains("FakeSdk$OldResult#getOutput()"));
        ObjectCaptureContract.Failure sdk = assertThrows(ObjectCaptureContract.Failure.class,
                () -> new ObjectCaptureContract(getClass().getClassLoader(), "no.Such", CAPTURE, OWNER).segment(context(), image));
        assertEquals("sdk", sdk.stage);
    }

    private ObjectCaptureContract.Failure assertStage(String stage, Bitmap image) {
        ObjectCaptureContract.Failure f = assertThrows(ObjectCaptureContract.Failure.class,
                () -> contract().segment(context(), image));
        assertEquals(f.getMessage(), stage, f.stage);
        return f;
    }

    @Test public void anEngineSamsungInitializedIsNeitherInitializedNorReleased() {
        FakeSdk.Impl.reset(true);
        ObjectCaptureContract.Failure f = assertStage("busy", Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888));
        assertTrue(f.getMessage(), f.getMessage().contains("engineInUse"));
        assertTrue("Samsung's engine stays initialized", FakeSdk.Impl.initialized());
        assertEquals(0, FakeSdk.releases);
    }

    @Test public void anOpenEditorRefusesBeforeTouchingTheEngine() {
        OWNER.busy = true;
        assertStage("busy", Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888));
        assertFalse(FakeSdk.Impl.initialized());
        assertEquals(0, FakeSdk.releases);
    }

    @Test public void aNativeCallAfterModuleInitAbandonsTheCaptureAndKeepsTheEngineForSamsung() {
        OWNER.initDuringCapture = true;
        ObjectCaptureContract.Failure f = assertStage("busy", Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888));
        assertTrue(f.getMessage(), f.getMessage().contains("nativeArrived"));
        assertTrue("not released under Samsung", FakeSdk.Impl.initialized());
        assertEquals(0, FakeSdk.releases);
    }

    @Test public void aModuleSessionReleasesOnlyWhatItInitialized() throws Exception {
        contract().segment(context(), Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888));
        assertFalse(FakeSdk.Impl.initialized());
        assertEquals(1, FakeSdk.releases);
    }

    /** SDK cut-out → producer mask → SystemUI region: the subject lands where the SDK placed it. */
    @Test public void segmentationReachesTheOcclusionRegion() throws Exception {
        int w = 200, h = 200;
        List<ObjectCaptureContract.Subject> subjects = contract().segment(context(), Bitmap.createBitmap(w, h,
                Bitmap.Config.ARGB_8888));
        byte[] mask = SubjectMask.fromCutout(subjects.get(0).cutout(), subjects.get(0).bounds(), w, h);
        Bundle reply = new Bundle();
        reply.putInt("width", w);
        reply.putInt("height", h);
        reply.putInt("displayWidth", 400);
        reply.putInt("displayHeight", 400);
        reply.putByteArray("mask", SubjectMask.deflate(mask));
        DepthSource.Mask m = DepthSource.decode(reply, "id", "scene", 400, 400);
        assertNotNull(m);
        assertTrue("subject centre (120,80) mask -> display (240,160)", m.subject().contains(240, 160));
        assertFalse(m.subject().contains(40, 40));
    }

    @Test public void anExceptionDuringAcquisitionStillCompletesTheRequest() {
        LockBackdropSourceTest.FakeEngine engine = new LockBackdropSourceTest.FakeEngine() {
            int calls;
            @Override public String drawNative(Bitmap target) {
                if (calls++ == 0) throw new IllegalStateException("route bug");
                return super.drawNative(target);
            }
        };
        LockBackdropSourceTest.Events events = new LockBackdropSourceTest.Events();
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, events);
        source.attach(engine);
        source.setEnabled(true);
        assertNull(source.current());
        assertTrue(source.status(), source.status().contains("working=false"));
        assertTrue(source.status(), source.status().contains("lastFailure=exception:IllegalStateException"));
        assertNotNull("the next request is not blocked", source.current());
    }

    @Test public void aProducerStuckInWorkingIsFreed() {
        ArrayDeque<Runnable> never = new ArrayDeque<>();
        LockBackdropSource source = new LockBackdropSource(never::add, DIRECT, null, new LockBackdropSourceTest.Events());
        long[] now = {1000};
        source.clock = () -> now[0];
        source.attach(new LockBackdropSourceTest.FakeEngine());
        source.setEnabled(true);
        assertNull(source.current());
        assertTrue(source.status().contains("working=true"));
        now[0] += LockBackdropSource.STUCK_MS + 1;
        source.request();
        assertTrue("a second production started", never.size() >= 2);
        // The stuck task finally completes late: it is dropped, the fresh one publishes.
        Runnable late = never.poll();
        while (!never.isEmpty()) never.poll().run();
        late.run();
        assertNotNull(source.current());
    }

    @Test public void exhaustedAttemptsAreRetriedAfterBackoffAndOnReenable() {
        LockBackdropSourceTest.FakeEngine engine = new LockBackdropSourceTest.FakeEngine();
        engine.nativeResult = "!transient";
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new LockBackdropSourceTest.Events());
        long[] now = {1000};
        source.clock = () -> now[0];
        source.attach(engine);
        source.setEnabled(true);
        for (int i = 0; i < 6; i++) assertNull(source.current());
        assertEquals(LockBackdropSource.MAX_ATTEMPTS, engine.nativeDraws);
        assertTrue(source.status(), source.status().contains("attempts=3/3"));
        engine.nativeResult = "engine:test";
        now[0] += LockBackdropSource.backoff(0) - 1;
        assertNull("still pausing", source.current());
        now[0] += 2;
        assertNotNull("retried after the backoff", source.current());
        // Off and on again: a clean slate even mid-backoff.
        engine.nativeResult = "!transient";
        source.setEnabled(false);
        source.setEnabled(true);
        source.wallpaperChanged();
        for (int i = 0; i < 4; i++) source.current();
        int draws = engine.nativeDraws;
        source.setEnabled(false);
        source.setEnabled(true);
        source.current();
        assertTrue("re-enable resets the attempts", engine.nativeDraws > draws);
    }

    @Test public void routesTransitionDirectToCaptureAndBack() {
        BackdropRoutesTest.Capturer capturer = new BackdropRoutesTest.Capturer();
        CaptureBackdrop capture = new CaptureBackdrop(context(), () -> true, capturer);
        LockBackdropSourceTest.FakeEngine manager = BackdropRoutesTest.failing("mgr:1:1:t0", "manager:noImage");
        manager.nativeResult = "manager:cropped";
        FallbackBackdrop fallback = new FallbackBackdrop(BackdropRoutesTest.failing("live", "live:x"), manager, capture,
                () -> false);
        LockBackdropSource source = new LockBackdropSource(DIRECT, DIRECT, null, new LockBackdropSourceTest.Events());
        source.setFallback(fallback);
        source.setEnabled(true);
        assertEquals("1. direct", "manager:cropped", source.current().route());
        // Wallpaper changed to one no direct source can read: the old texture is not served.
        manager.nativeResult = "!manager:animatedType7";
        manager.wallpaper = "mgr:2:1:t7";
        fallback.forgetIdentity();
        source.wallpaperChanged();
        LockBackdropSource.Frame d = null;
        for (int i = 0; i < 3 && d == null; i++) d = source.current();
        assertNotNull(d);
        assertEquals("2. capture", "capture:belowSystemUi", d.route());
        // Same wallpaper, capture now refused (secure content shown): the texture already taken stays
        // valid. A new wallpaper while capture is refused: nothing is served (hooks: route B or native).
        capturer.error = "secure";
        source.wallpaperChanged();
        assertEquals("capture:belowSystemUi", source.current().route());
        manager.wallpaper = "mgr:4:1:t7";
        fallback.forgetIdentity();
        source.wallpaperChanged();
        for (int i = 0; i < 3; i++) assertNull(source.current());
        // Back to a readable still wallpaper: direct again.
        capturer.error = null;
        manager.nativeResult = "manager:cropped";
        manager.wallpaper = "mgr:3:1:t0";
        fallback.forgetIdentity();
        source.wallpaperChanged();
        LockBackdropSource.Frame a = null;
        for (int i = 0; i < 3 && a == null; i++) a = source.current();
        assertEquals("manager:cropped", a.route());
    }
}
