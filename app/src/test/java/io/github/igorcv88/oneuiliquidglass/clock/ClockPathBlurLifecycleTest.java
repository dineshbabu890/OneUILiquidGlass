package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.app.Activity;
import android.graphics.Path;
import android.view.View;
import android.widget.FrameLayout;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ClockPathBlurLifecycleTest {
    private static final class Native implements ClockPathBlur.NativeAccess {
        Object info;
        boolean failClear;
        boolean failInstall;
        int clears;
        @Override public Object build(Path path, int radius) { return new Object(); }
        @Override public void set(View host, Object value) throws ReflectiveOperationException {
            if (value == null && failClear) throw new ReflectiveOperationException("clear");
            info = value;
            if (value == null) clears++;
            else if (failInstall) throw new ReflectiveOperationException("partial install");
        }
        @Override public Object held(View host) { return info; }
    }
    private Native nativeApi;
    private ClockPathBlur body;
    private FrameLayout root, host;
    private View owner;
    private Path path;

    @Before public void setup() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        root = new FrameLayout(activity);
        host = new FrameLayout(activity);
        host.setTag(ClockPathBlur.CONTAINER_TAG);
        host.setVisibility(View.GONE);
        owner = new View(activity);
        root.addView(host);
        root.addView(owner);
        activity.setContentView(root);
        nativeApi = new Native();
        body = new ClockPathBlur(nativeApi);
        path = new Path();
        path.addRect(100, 100, 400, 500, Path.Direction.CW);
        assertTrue(host.isAttachedToWindow());
    }

    @Test public void unlockReleaseClearsTheRegionAndInvalidatesDeferredWork() {
        assertNull(body.install(owner, path, 30));
        assertTrue(body.owns(owner));
        assertNotNull(nativeApi.info);
        assertEquals(View.VISIBLE, host.getVisibility());
        long pending = body.generation();
        body.clear();
        assertFalse(body.installed());
        assertNull(nativeApi.info);
        assertEquals(View.GONE, host.getVisibility());
        assertNotEquals(pending, body.generation());
        body.clear();
        assertEquals(1, nativeApi.clears);
    }

    @Test public void failedClearKeepsTheHostForRetry() {
        assertNull(body.install(owner, path, 30));
        nativeApi.failClear = true;
        body.clear();
        assertTrue(body.installed());
        assertFalse(body.owns(owner));
        assertSame(owner, body.owner());
        assertNotNull(nativeApi.info);
        nativeApi.failClear = false;
        body.clear();
        assertFalse(body.installed());
        assertNull(nativeApi.info);
        assertEquals(View.GONE, host.getVisibility());
    }

    @Test public void partialInstallFailureIsCleaned() {
        nativeApi.failInstall = true;
        assertNotNull(body.install(owner, path, 30));
        assertFalse(body.installed());
        assertNull(nativeApi.info);
        assertEquals(View.GONE, host.getVisibility());
    }

    @Test public void nativeReplacementIsNotErased() {
        assertNull(body.install(owner, path, 30));
        Object replacement = new Object();
        nativeApi.info = replacement;
        body.clear();
        assertSame(replacement, nativeApi.info);
        assertEquals(0, nativeApi.clears);
        assertEquals(View.VISIBLE, host.getVisibility());
        assertFalse(body.installed());
    }

    @Test public void emptyOutlineReleasesAnExistingBody() {
        assertNull(body.install(owner, path, 30));
        assertEquals("emptyPath", body.install(owner, new Path(), 30));
        assertFalse(body.installed());
        assertNull(nativeApi.info);
    }

    @Test public void ownerReplacementClearsOldLease() {
        assertNull(body.install(owner, path, 30));
        View next = new View(root.getContext());
        root.addView(next);
        assertNull(body.install(next, path, 30));
        assertFalse(body.owns(owner));
        assertTrue(body.owns(next));
        assertEquals(1, nativeApi.clears);
        assertNotNull(nativeApi.info);
    }

    @Test public void releaseBeforeFirstInstallAlsoInvalidatesPendingWork() {
        long pending = body.generation();
        body.clear();
        assertNotEquals(pending, body.generation());
        assertFalse(body.installed());
        assertEquals(0, nativeApi.clears);
    }
}
