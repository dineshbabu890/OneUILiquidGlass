package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;

import android.graphics.Canvas;
import android.graphics.HardwareRenderer;
import android.graphics.PixelFormat;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.drawable.ColorDrawable;
import android.media.Image;
import android.media.ImageReader;
import java.util.concurrent.FutureTask;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Cards that share the compiled edge programs draw the pixels each drew with a program of its own. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class EdgeProgramsTest {
    private static final int W = 160, H = 90;

    /** Cards that differ in size, corners, light, exposure and gains. */
    private static GlassDrawable card(int kind) throws ReflectiveOperationException {
        GlassDrawable d = new GlassDrawable(new SharedBackdrop(), 1f + kind * .7f, new GlassSpec());
        float r = 8 + 9 * kind;
        d.configure(new ColorDrawable(0xffffffff), new float[]{r, r, r, r, r / 2, r / 2, r / 2, r / 2}, 0x40102030 + kind * 0x20304050, 0, Float.NaN);
        d.setNotificationLineGain(.4f + .3f * kind);
        d.setEdgeDiffusion(.2f * kind, 6 + 5 * kind);
        d.setLightStyle(kind == 1, 1.4f);
        d.setCardContour(kind != 2);
        d.setP3EdgeCompatibility(kind == 2);
        d.setHdrEdgeRatio(kind == 0 ? 1f : 2.5f * kind);
        d.setBounds(3 * kind, 2 * kind, W - 9 * kind, H - 11 * kind);
        return d;
    }

    /** Records the card as SystemUI does; the pixels are only rendered later, by {@link #render}. */
    private static RenderNode record(GlassDrawable d) {
        RenderNode node = new RenderNode("card");
        node.setPosition(0, 0, W, H);
        Canvas canvas = node.beginRecording(W, H);
        canvas.drawColor(0xff506070);
        d.draw(canvas);
        node.endRecording();
        assertFalse(d.failed());
        return node;
    }

    private static int[] render(RenderNode node) {
        try (ImageReader reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 1)) {
            HardwareRenderer renderer = new HardwareRenderer();
            renderer.setSurface(reader.getSurface());
            renderer.setContentRoot(node);
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw();
            int[] out = new int[W * H];
            try (Image image = reader.acquireNextImage()) {
                Image.Plane plane = image.getPlanes()[0];
                for (int y = 0; y < H; y++) for (int x = 0; x < W; x++)
                    out[y * W + x] = plane.getBuffer().getInt(y * plane.getRowStride() + x * plane.getPixelStride());
            }
            renderer.destroy();
            return out;
        }
    }

    /** The card drawn with programs of its own: another thread never gets the shared ones. */
    private static int[] own(int kind) throws Exception {
        return render(elsewhere(() -> record(card(kind))));
    }

    private static <T> T elsewhere(java.util.concurrent.Callable<T> work) throws Exception {
        FutureTask<T> task = new FutureTask<>(work);
        new Thread(task).start();
        return task.get();
    }

    @Test public void oneProgramServesEveryCardOnTheMainThreadOnly() throws Exception {
        assertSame(EdgePrograms.source(), EdgePrograms.source());
        assertSame(EdgePrograms.hdr(), EdgePrograms.hdr());
        assertNotSame(EdgePrograms.source(), EdgePrograms.hdr());
        assertNotSame(EdgePrograms.source(), elsewhere(EdgePrograms::source));
        assertNotSame(EdgePrograms.hdr(), elsewhere(EdgePrograms::hdr));
    }

    @Test public void cardsRecordedInOneFrameMatchCardsWithTheirOwnProgram() throws Exception {
        int[][] own = {own(0), own(1), own(2)};
        GlassDrawable[] cards = {card(0), card(1), card(2)};
        int[] order = {0, 1, 2, 1, 0, 2, 2, 0};
        // All recorded before any is rendered: a later card must not reach an earlier recording.
        RenderNode[] nodes = new RenderNode[order.length];
        for (int i = 0; i < order.length; i++) nodes[i] = record(cards[order[i]]);
        for (int i = 0; i < order.length; i++) assertArrayEquals("card " + order[i], own[order[i]], render(nodes[i]));
        assertFalse(java.util.Arrays.equals(own[0], own[1]));
        assertFalse(java.util.Arrays.equals(own[1], own[2]));
    }

    /** The comparison above is about something: the edge program does draw, on both routes. */
    @Test public void theEdgeProgramIsInThePixels() throws Exception {
        assertTrue(card(0).materialState(), card(0).materialState().startsWith("gain=0.00"));
        for (int k = 1; k < 3; k++) assertFalse(card(k).materialState().startsWith("gain=0.00"));
        for (int k = 0; k < 3; k++) {
            int kind = k;
            int[] bare = render(elsewhere(() -> { GlassDrawable d = card(kind); d.setCompositorLit(true); return record(d); }));
            assertFalse("card " + k, java.util.Arrays.equals(bare, own(k)));
        }
    }

    /** Nothing another card left in the program survives into a draw: every uniform is set first. */
    @Test public void leftoverUniformsNeverReachADraw() throws Exception {
        for (int k = 0; k < 3; k++) {
            GlassDrawable d = card(k);
            assertTrue(spoil(EdgePrograms.source(), LiquidGlassShader.SOURCE) > 25);
            assertTrue(spoil(EdgePrograms.hdr(), LiquidGlassShader.HDR_EDGE_SOURCE) > 25);
            assertArrayEquals("card " + k, own(k), render(record(d)));
        }
    }

    private static int spoil(RuntimeShader s, String source) {
        Matcher m = Pattern.compile("uniform float([234]?) (\\w+);").matcher(source);
        int n = 0;
        for (; m.find(); n++) {
            float[] junk = new float[m.group(1).isEmpty() ? 1 : Integer.parseInt(m.group(1))];
            java.util.Arrays.fill(junk, 7.5f);
            s.setFloatUniform(m.group(2), junk);
        }
        return n;
    }
}
