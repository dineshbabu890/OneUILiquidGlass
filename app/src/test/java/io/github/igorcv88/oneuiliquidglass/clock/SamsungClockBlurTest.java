package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.app.Activity;
import android.graphics.Path;
import android.view.View;
import android.widget.FrameLayout;
import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Round 12 (PR 231): Samsung's clock blur effect blurred the wallpaper through the native glyph and
 * date outlines under the module's glass (a dark patch where Depth cut the glass, a second large
 * date). While the module's clock glass owns SystemUI's clock, that request reaches the setter as
 * null; the editor, the glass switched off or an unbound plugin keep Samsung's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SamsungClockBlurTest {
    private static final String ROOT = "src/main/java/io/github/igorcv88/oneuiliquidglass/";

    @Test public void theModuleOwnsTheBodyOnlyInSystemUiWithTheGlassOn() {
        assertTrue(SamsungClockBlur.suppress(false, true, true, true));
        assertFalse("editor keeps Samsung's", SamsungClockBlur.suppress(true, true, true, true));
        assertFalse("no plugin bound", SamsungClockBlur.suppress(false, false, false, true));
        assertFalse("plugin disconnected", SamsungClockBlur.suppress(false, true, false, true));
        assertFalse("glass off", SamsungClockBlur.suppress(false, true, true, false));
    }

    @Test public void samsungsRequestIsNulledButTheModulesOwnPassesAndAClearAlwaysPasses() {
        Object info = new Object();
        assertNull(SamsungClockBlur.filtered(info, false, true));
        assertSame(info, SamsungClockBlur.filtered(info, false, false));
        assertSame("module body", info, SamsungClockBlur.filtered(info, true, true));
        assertNull(SamsungClockBlur.filtered(null, false, true));
        assertNull(SamsungClockBlur.filtered(null, false, false));
    }

    @Test public void theHostIsTheClockBlurContainer() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        View host = new FrameLayout(activity);
        host.setTag(ClockPathBlur.CONTAINER_TAG);
        assertTrue(SamsungClockBlur.host(host));
        assertFalse(SamsungClockBlur.host(new FrameLayout(activity)));
    }

    @Test public void theModulesOwnSetterCallsAreMarked() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(activity);
        FrameLayout host = new FrameLayout(activity);
        host.setTag(ClockPathBlur.CONTAINER_TAG);
        View owner = new View(activity);
        root.addView(host);
        root.addView(owner);
        activity.setContentView(root);
        boolean[] seen = new boolean[2];
        ClockPathBlur body = new ClockPathBlur(new ClockPathBlur.NativeAccess() {
            Object held;
            @Override public Object build(Path union, int radius) { return new Object(); }
            @Override public void set(View h, Object info) {
                if (info != null) seen[0] = ClockPathBlur.applying; else seen[1] = ClockPathBlur.applying;
                held = info;
            }
            @Override public Object held(View h) { return held; }
        });
        Path path = new Path();
        path.addRect(0, 0, 100, 200, Path.Direction.CW);
        assertNull(body.install(owner, path, 30));
        assertTrue(body.installedOn(host));
        body.clear();
        assertFalse(body.installedOn(host));
        assertTrue("install marked", seen[0]);
        assertTrue("clear marked", seen[1]);
        assertFalse(ClockPathBlur.applying);
    }

    @Test public void routesAndGuardFollowThePolicy() throws Exception {
        String hooks = new String(Files.readAllBytes(Paths.get(ROOT + "clock/ClockHooks.java")));
        assertTrue(hooks.contains("boolean samsungBody = glyph.nativeBlur && !SamsungClockBlur.suppressing();"));
        assertTrue(hooks.contains("(!Boolean.TRUE.equals(blur.get(owner)) || SamsungClockBlur.suppressing())"));
        assertTrue(hooks.contains("SamsungClockBlur.reconcile("));
        String guard = new String(Files.readAllBytes(Paths.get(ROOT + "hooks/HeadsUpHooks.java")));
        int at = guard.indexOf("SamsungClockBlur.host(v)");
        assertTrue(at > 0);
        assertTrue("before any other branch can record or block it",
                at < guard.indexOf("SemBlurBridge.recordNative(v, p.args[0]);"));
    }
}
