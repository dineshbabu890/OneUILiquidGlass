package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.HardwareRenderer;
import android.graphics.PixelFormat;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.hardware.HardwareBuffer;
import android.media.Image;
import android.media.ImageReader;
import java.nio.ByteBuffer;
import java.util.function.Consumer;

/** hwui rendering on the host (Robolectric native graphics): RuntimeShader needs it. */
final class HardwareRender {
    /** Byte order of the reader's plane, detected once from a pure red frame (host readers differ). */
    private static Boolean bgra;

    static Bitmap render(int w, int h, Consumer<RecordingCanvas> content) {
        if (bgra == null) {
            bgra = false;
            int probe = raw(2, 2, c -> c.drawColor(Color.RED)).getPixel(0, 0);
            bgra = Color.blue(probe) > 200 && Color.red(probe) < 50;
        }
        return raw(w, h, content);
    }

    private static Bitmap raw(int w, int h, Consumer<RecordingCanvas> content) {
        RenderNode node = new RenderNode("oulg-test");
        node.setPosition(0, 0, w, h);
        RecordingCanvas canvas = node.beginRecording();
        try {
            content.accept(canvas);
        } finally {
            node.endRecording();
        }
        ImageReader reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 1,
                HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE | HardwareBuffer.USAGE_GPU_COLOR_OUTPUT);
        HardwareRenderer renderer = new HardwareRenderer();
        try {
            renderer.setSurface(reader.getSurface());
            renderer.setContentRoot(node);
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw();
            Image image = reader.acquireNextImage();
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer rgba = plane.getBuffer();
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            int stride = plane.getRowStride(), step = plane.getPixelStride();
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int i = y * stride + x * step;
                    int first = rgba.get(i) & 255, third = rgba.get(i + 2) & 255;
                    out.setPixel(x, y, Color.argb(rgba.get(i + 3) & 255, bgra ? third : first,
                            rgba.get(i + 1) & 255, bgra ? first : third));
                }
            }
            image.close();
            return out;
        } finally {
            renderer.destroy();
            reader.close();
        }
    }

    private HardwareRender() {}
}
