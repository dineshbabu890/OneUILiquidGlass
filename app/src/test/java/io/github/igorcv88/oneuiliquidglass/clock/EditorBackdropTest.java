package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Lock-screen editor backdrop: only what the editor window draws below the clock (the scene being
 * edited) reaches the texture; the clock itself and anything above it (panels, buttons) never do.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class EditorBackdropTest {
    static final int W = 200, H = 400;

    static View solid(Context c, int color) {
        View v = new View(c);
        v.setBackground(new ColorDrawable(color));
        return v;
    }

    static void layout(View v, int l, int t, int r, int b) {
        v.measure(View.MeasureSpec.makeMeasureSpec(r - l, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(b - t, View.MeasureSpec.EXACTLY));
        v.layout(l, t, r, b);
    }

    /** root[wallpaper (left half red, right half blue), clockHost[clock], panel (green, bottom)]. */
    @Test public void onlyTheSceneBelowTheClockIsDrawn() {
        Context c = RuntimeEnvironment.getApplication();
        FrameLayout root = new FrameLayout(c);
        FrameLayout wallpaper = new FrameLayout(c);
        View red = solid(c, Color.RED), blue = solid(c, Color.BLUE);
        wallpaper.addView(red);
        wallpaper.addView(blue);
        FrameLayout host = new FrameLayout(c);
        View clock = solid(c, Color.WHITE);
        host.addView(clock);
        View panel = solid(c, Color.GREEN);
        root.addView(wallpaper);
        root.addView(host);
        root.addView(panel);
        layout(root, 0, 0, W, H);
        layout(wallpaper, 0, 0, W, H);
        layout(red, 0, 0, W / 2, H);
        layout(blue, W / 2, 0, W, H);
        layout(host, 0, 0, W, H);
        layout(clock, 40, 100, 160, 200);
        layout(panel, 0, 300, W, H);
        List<View> chain = EditorBackdrop.chain(root, clock);
        assertNotNull(chain);
        assertEquals(List.of(root, host, clock), chain);
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        boolean[] surface = {false};
        EditorBackdrop.drawBelow(new Canvas(out), chain, surface);
        assertEquals("scene under the clock, left", Color.RED, out.getPixel(50, 150));
        assertEquals("scene under the clock, right", Color.BLUE, out.getPixel(150, 150));
        assertEquals("panel above the clock is not part of the scene", Color.BLUE, out.getPixel(150, 350));
        assertFalse(surface[0]);
        // Not in this window: no chain.
        assertNull(EditorBackdrop.chain(root, new View(c)));
    }

    /** A scaled/translated editor canvas: the scene keeps the view's own transform. */
    @Test public void transformedSceneFollowsItsMatrix() {
        Context c = RuntimeEnvironment.getApplication();
        FrameLayout root = new FrameLayout(c);
        View scene = solid(c, Color.RED);
        FrameLayout host = new FrameLayout(c);
        View clock = solid(c, Color.WHITE);
        host.addView(clock);
        root.addView(scene);
        root.addView(host);
        layout(root, 0, 0, W, H);
        layout(scene, 0, 0, W, H);
        scene.setPivotX(0);
        scene.setPivotY(0);
        scene.setScaleX(.5f);
        scene.setScaleY(.5f);
        layout(host, 0, 0, W, H);
        layout(clock, 0, 0, 10, 10);
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        EditorBackdrop.drawBelow(new Canvas(out), EditorBackdrop.chain(root, clock), new boolean[1]);
        assertEquals(Color.RED, out.getPixel(W / 4, H / 4));
        assertEquals("outside the scaled scene: nothing", 0, Color.alpha(out.getPixel(3 * W / 4, 3 * H / 4)));
    }

    /** Live/video previews in a SurfaceView cannot be read: reported, never faked. */
    @Test public void surfaceScenesAreReported() {
        Context c = RuntimeEnvironment.getApplication();
        FrameLayout root = new FrameLayout(c);
        FrameLayout preview = new FrameLayout(c);
        preview.addView(new SurfaceView(c));
        FrameLayout host = new FrameLayout(c);
        View clock = new View(c);
        host.addView(clock);
        root.addView(preview);
        root.addView(host);
        layout(root, 0, 0, W, H);
        layout(preview, 0, 0, W, H);
        layout(preview.getChildAt(0), 0, 0, W, H);
        layout(host, 0, 0, W, H);
        layout(clock, 0, 0, 10, 10);
        boolean[] surface = {false};
        EditorBackdrop.drawBelow(new Canvas(Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)),
                EditorBackdrop.chain(root, clock), surface);
        assertTrue(surface[0]);
    }

    @Test public void drawingOrderIsStableByZ() {
        Context c = RuntimeEnvironment.getApplication();
        FrameLayout g = new FrameLayout(c);
        View a = new View(c), b = new View(c), d = new View(c);
        g.addView(a);
        g.addView(b);
        g.addView(d);
        b.setZ(-1f);
        assertEquals(List.of(b, a, d), EditorBackdrop.drawingOrder(g));
    }

    @Test public void ownershipIsStillRequiredOutsideThePluginApi() throws Exception {
        ClassLoader here = getClass().getClassLoader();
        String name = ClockContract.class.getName();
        assertSame(ClockContract.class, ClockContract.api(here, name));
        // A delegating child loader resolves the class but does not own it: refused.
        assertThrows(ClassNotFoundException.class, () -> ClockContract.api(new ClassLoader(here) {}, name));
    }
}
