package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.Region;
import java.io.ByteArrayOutputStream;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Subject mask transport between the Dressroom producer and SystemUI: 8-bit coverage in display
 * space (the wallpaper as the lock screen shows it, projected exactly like the glass backdrop),
 * deflated for the binder reply. Never logged; only its size, bounds and coverage are.
 */
final class SubjectMask {
    static final int THRESHOLD = 128;

    /** Coverage of a cut-out (alpha) placed at {@code bounds} inside a width x height mask. */
    static byte[] fromCutout(Bitmap cutout, Rect bounds, int width, int height) {
        byte[] mask = new byte[width * height];
        if (cutout == null || bounds == null) return mask;
        int cw = cutout.getWidth(), ch = cutout.getHeight();
        int[] row = new int[cw];
        for (int y = 0; y < ch; y++) {
            int ty = bounds.top + Math.round(y * bounds.height() / (float) ch);
            if (ty < 0 || ty >= height) continue;
            cutout.getPixels(row, 0, cw, 0, y, cw, 1);
            for (int x = 0; x < cw; x++) {
                int tx = bounds.left + Math.round(x * bounds.width() / (float) cw);
                if (tx < 0 || tx >= width) continue;
                int a = row[x] >>> 24;
                int i = ty * width + tx;
                if (a > (mask[i] & 0xff)) mask[i] = (byte) a;
            }
        }
        return mask;
    }

    static byte[] deflate(byte[] data) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
        deflater.setInput(data);
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, data.length / 16));
        byte[] buffer = new byte[8192];
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer));
        deflater.end();
        return out.toByteArray();
    }

    /** Null when the payload does not inflate to exactly {@code length} bytes. */
    static byte[] inflate(byte[] data, int length) {
        if (data == null || length <= 0 || length > 16 << 20) return null;
        Inflater inflater = new Inflater();
        inflater.setInput(data);
        byte[] out = new byte[length];
        try {
            int n = 0;
            while (n < length && !inflater.finished()) {
                int r = inflater.inflate(out, n, length - n);
                if (r == 0 && (inflater.needsInput() || inflater.needsDictionary())) break;
                n += r;
            }
            return n == length && inflater.finished() ? out : null;
        } catch (DataFormatException e) {
            return null;
        } finally {
            inflater.end();
        }
    }

    /**
     * Display-space region of the subject: horizontal runs of covered mask pixels, scaled to the
     * display. Runs are exact at mask resolution (no block coarsening).
     */
    static Region region(byte[] mask, int width, int height, int displayWidth, int displayHeight) {
        Region region = new Region();
        float sx = displayWidth / (float) width, sy = displayHeight / (float) height;
        for (int y = 0; y < height; y++) {
            int top = Math.round(y * sy), bottom = Math.round((y + 1) * sy);
            int start = -1;
            for (int x = 0; x <= width; x++) {
                boolean on = x < width && (mask[y * width + x] & 0xff) >= THRESHOLD;
                if (on && start < 0) start = x;
                if (!on && start >= 0) {
                    region.op(Math.round(start * sx), top, Math.round(x * sx), bottom, Region.Op.UNION);
                    start = -1;
                }
            }
        }
        return region;
    }

    /** Fraction of the mask covered (log and plausibility only). */
    static float coverage(byte[] mask) {
        long on = 0;
        for (byte b : mask) if ((b & 0xff) >= THRESHOLD) on++;
        return mask.length == 0 ? 0f : on / (float) mask.length;
    }

    private SubjectMask() {}
}
