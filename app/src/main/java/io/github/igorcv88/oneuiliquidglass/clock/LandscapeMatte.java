package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;

import java.nio.ByteBuffer;

/** Immutable, scene-owned alpha texture, built on the Depth worker and drawn in display space. */
final class LandscapeMatte {
    private static final int MAX_PIXELS = 2 * 1024 * 1024;
    private final int width;
    private final int height;
    private final Paint erase, regularErase;
    private final Paint contact, foreground;
    // The paints already retain these textures; references add no duplicate pixel allocation.
    private final Bitmap coverageTexture, contactTexture, regularTexture;
    private final float[] ridge, refinedRidge;
    private final int cropTop;
    private final float scaleX, scaleY;
    private boolean exportQueued;
    private static final java.util.concurrent.ThreadPoolExecutor EXPORT =
            new java.util.concurrent.ThreadPoolExecutor(0, 1, 10L, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.ArrayBlockingQueue<>(1),
                    task -> new Thread(task, "oulg-landscape-diagnostic"));
    static final float FOREGROUND_RANGE_PX = 16f;
    static final float FOREGROUND_MAX_ALPHA = .20f;
    static final float CONTACT_RANGE_PX = 8f;
    static final float CONTACT_MAX_ALPHA = .18f;
    final float[] blurBorder;
    final String diagnostics;

    static LandscapeMatte create(float[] border, byte[] strip, int w, int h, int width, int height) {
        return create(border, strip, w, h, width, height, null);
    }

    static LandscapeMatte create(float[] border, byte[] strip, int w, int h, int width, int height, int[] colors) {
        long started = android.os.SystemClock.uptimeMillis();
        if (strip == null || strip.length != (long) w * SkyCoverage.ROWS) return null;
        int top = h - 1, bottom = 0;
        float sx = width / (float) w, sy = height / (float) h;
        for (float y : border) {
            int start = SkyCoverage.firstRow(y);
            top = Math.min(top, start);
            bottom = Math.max(bottom, start + SkyCoverage.ROWS);
        }
        // Allow the penumbra to extend above the first alpha texel, including on a slope.
        top = Math.max(0, top - (int) Math.ceil(3f * CONTACT_RANGE_PX / sy));
        bottom = Math.min(h, bottom);
        int rows = bottom - top;
        if (rows <= 0 || (long) rows * w > MAX_PIXELS) return null;

        Bitmap bitmap = Bitmap.createBitmap(w, rows, Bitmap.Config.ALPHA_8);
        int stride = bitmap.getRowBytes();
        byte[] pixels = new byte[stride * rows];
        byte[] shade = new byte[stride * rows];
        float[] edge = new float[w];
        float[] blurBorder = new float[w];
        int partial = 0;
        for (int x = 0; x < w; x++) {
            int start = SkyCoverage.firstRow(border[x]);
            int firstCovered = start + SkyCoverage.ROWS;
            edge[x] = border[x];
            boolean foundEdge = false;
            for (int y = Math.max(top, start); y < bottom; y++) {
                int i = y - start;
                byte coverage = i < SkyCoverage.ROWS ? strip[x * SkyCoverage.ROWS + i] : (byte) 255;
                pixels[(y - top) * stride + x] = coverage;
                if (coverage != 0 && coverage != (byte) 255) partial++;
                if (coverage != 0 && y < firstCovered) firstCovered = y;
                if (!foundEdge && (coverage & 255) >= 128 && i > 0 && i < SkyCoverage.ROWS) {
                    int previous = strip[x * SkyCoverage.ROWS + i - 1] & 255;
                    float crossing = (127.5f - previous) / Math.max(1, (coverage & 255) - previous);
                    edge[x] = y - .5f + Math.max(0f, Math.min(1f, crossing));
                    foundEdge = true;
                }
            }
            // Prevent the underlying hard native blur edge from showing through the matte.
            // A half texel accounts for linear reconstruction beyond the first covered sample.
            blurBorder[x] = Math.max(0f, firstCovered - .5f);
        }
        for (int x = 0; x < w; x++) {
            int left = Math.max(0, x - 2), right = Math.min(w - 1, x + 2);
            float slope = (edge[right] - edge[left]) * sy / Math.max(sx, (right - left) * sx);
            float normalScale = sy / Math.min(3f, (float) Math.hypot(1f, slope));
            int y0 = Math.max(top, (int) Math.floor(edge[x] - CONTACT_RANGE_PX / normalScale));
            int y1 = Math.min(bottom, (int) Math.ceil(edge[x] + 1));
            for (int y = y0; y < y1; y++) {
                int index = (y - top) * stride + x;
                shade[index] = (byte) Math.round(255f * contactAlpha((edge[x] - y - .5f) * normalScale));
            }
        }
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(pixels));
        var regular = LandscapeCoverage.refine(pixels, w, rows, stride);
        Bitmap refined = Bitmap.createBitmap(w, rows, Bitmap.Config.ALPHA_8);
        refined.copyPixelsFromBuffer(ByteBuffer.wrap(regular.alpha()));
        Bitmap contactMask = Bitmap.createBitmap(w, rows, Bitmap.Config.ALPHA_8);
        contactMask.copyPixelsFromBuffer(ByteBuffer.wrap(shade));
        Bitmap optical = colors == null || colors.length != w || (long) w * rows > 1024 * 1024 ? null
                : foregroundTexture(regular.edge(), colors, w, rows, sx, sy);
        return new LandscapeMatte(bitmap, refined, contactMask, optical, top, sx, sy,
                width, height, blurBorder, partial, edge, regular.edge(), android.os.SystemClock.uptimeMillis() - started);
    }

    private static Bitmap foregroundTexture(float[] edge, int[] colors, int w, int rows, float sx, float sy) {
        int[] texels = new int[w * rows];
        int reachX = Math.min(w, (int) Math.ceil(FOREGROUND_RANGE_PX / sx));
        int reachY = (int) Math.ceil(FOREGROUND_RANGE_PX * 3f / sy);
        for (int x = 0; x < w; x++) {
            int start = Math.max(0, (int) Math.floor(edge[x]) - reachY);
            int end = Math.min(rows, (int) Math.ceil(edge[x] + FOREGROUND_RANGE_PX / sy));
            int left = Math.max(0, x - reachX), right = Math.min(w - 1, x + reachX);
            for (int y = start; y < end; y++) {
                float nearest = FOREGROUND_RANGE_PX * FOREGROUND_RANGE_PX;
                int foregroundX = x;
                for (int candidate = left; candidate <= right; candidate++) {
                    float dx = (candidate - x) * sx, dy = (edge[candidate] - y - .5f) * sy;
                    float distance = dx * dx + dy * dy;
                    if (distance < nearest) {
                        nearest = distance;
                        foregroundX = candidate;
                    }
                }
                float t = 1f - (float) Math.sqrt(nearest) / FOREGROUND_RANGE_PX;
                // Mix the reflected foreground with the existing glass. The slight attenuation
                // is tied to the mixed colour, avoiding a separate black stripe at the skyline.
                int color = colors[foregroundX];
                int red = ((color >> 16) & 255) * 4 / 5;
                int green = ((color >> 8) & 255) * 4 / 5;
                int blue = (color & 255) * 4 / 5;
                texels[y * w + x] = Color.argb(Math.round(255f * FOREGROUND_MAX_ALPHA * t * t), red, green, blue);
            }
        }
        return Bitmap.createBitmap(texels, w, rows, Bitmap.Config.ARGB_8888);
    }

    static float contactAlpha(float distancePx) {
        float t = Math.max(0f, Math.min(1f, distancePx / CONTACT_RANGE_PX));
        return CONTACT_MAX_ALPHA * (1f - t * t * (3f - 2f * t));
    }

    private LandscapeMatte(Bitmap bitmap, Bitmap refined, Bitmap contactMask, Bitmap optical, int top, float sx, float sy, int width, int height, float[] blurBorder, int partial, float[] edge, float[] regularEdge, long buildMs) {
        this.width = width;
        this.height = height;
        this.blurBorder = blurBorder;
        coverageTexture = bitmap;
        regularTexture = refined;
        contactTexture = contactMask;
        ridge = edge;
        refinedRidge = regularEdge;
        cropTop = top;
        scaleX = sx;
        scaleY = sy;
        float maxStep = 0f;
        int stepsOverFour = 0;
        for (int x = 1; x < regularEdge.length; x++) {
            float step = Math.abs(regularEdge[x] - regularEdge[x - 1]) * sy;
            maxStep = Math.max(maxStep, step);
            if (step > 4f) stepsOverFour++;
        }
        diagnostics = "texture=" + bitmap.getWidth() + "x" + bitmap.getHeight()
                + " top=" + top + " projected=" + width + "x" + height + " scale=" + sx + "," + sy
                + " partialTexels=" + partial + " contactPx=" + CONTACT_RANGE_PX
                + " contactAlpha=" + CONTACT_MAX_ALPHA + " refinedMaxStepPx=" + maxStep
                + " refinedStepsOver4=" + stepsOverFour + " foregroundPx=" + FOREGROUND_RANGE_PX
                + " foregroundAlpha=" + FOREGROUND_MAX_ALPHA + " buildMs=" + buildMs
                + " atlasBytes=" + (bitmap.getAllocationByteCount() + refined.getAllocationByteCount()
                        + contactMask.getAllocationByteCount() + (optical == null ? 0 : optical.getAllocationByteCount()));
        Matrix display = new Matrix();
        display.setScale(sx, sy);
        display.postTranslate(0f, top * sy);
        erase = paint(bitmap, display, Shader.TileMode.CLAMP, BlendMode.DST_OUT);
        regularErase = paint(refined, display, Shader.TileMode.CLAMP, BlendMode.DST_OUT);
        // Decal outside the crop: a clamped penumbra could darken the entire sky.
        contact = paint(contactMask, display, Shader.TileMode.DECAL, BlendMode.SRC_ATOP);
        foreground = optical == null ? null : paint(optical, display, Shader.TileMode.DECAL, BlendMode.SRC_ATOP);
    }

    /**
     * One local, bounded diagnostic archive per explicit experimental matte. No RGB photograph,
     * notification data or wallpaper path. The collector copies it only with --matte.
     */
    void requestDiagnostic(android.content.Context context, String identity, String scene) {
        if (exportQueued) return;
        exportQueued = true;
        android.content.Context app = context.getApplicationContext();
        try {
            EXPORT.execute(() -> {
                try {
                    android.content.Context systemUi = (app == null ? context : app)
                            .createPackageContext("com.android.systemui", 0);
                    java.io.File target = new java.io.File(systemUi.getCacheDir(), "oulg-r31-matte.zip");
                    java.io.File temp = new java.io.File(systemUi.getCacheDir(), "oulg-r31-matte.tmp");
                    try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(
                            new java.io.BufferedOutputStream(new java.io.FileOutputStream(temp)))) {
                        pgm(out, "coverage.pgm", coverageTexture);
                        pgm(out, "coverage_refined.pgm", regularTexture);
                        pgm(out, "contact.pgm", contactTexture);
                        StringBuilder csv = new StringBuilder("x_display,y50_display,blur_cut_display,refined_y50_display\n");
                        for (int x = 0; x < ridge.length; x++) {
                            csv.append((x + .5f) * scaleX).append(',').append(ridge[x] * scaleY)
                                    .append(',').append(blurBorder[x] * scaleY).append(',')
                                    .append((cropTop + refinedRidge[x]) * scaleY).append('\n');
                        }
                        entry(out, "ridge.csv", csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        String meta = "scene=" + scene + "\nmaskKey=" + DepthSource.hash(identity)
                                + "\nmaskInstance=" + Integer.toHexString(System.identityHashCode(this))
                                + "\nprojection=" + width + "x" + height + "\noriginY=" + cropTop * scaleY
                                + "\nscaleX=" + scaleX + "\nscaleY=" + scaleY + "\n" + diagnostics + "\n";
                        entry(out, "projection.txt", meta.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    if (!temp.renameTo(target)) { temp.delete(); throw new java.io.IOException("rename"); }
                    ClockHooks.trace("CLOCK_LANDSCAPE_EXPORT", "scene=" + scene,
                            "maskKey=" + DepthSource.hash(identity) + " bytes=" + target.length());
                } catch (Exception | LinkageError failure) {
                    ClockHooks.event("CLOCK_LANDSCAPE_EXPORT", "unavailable=" + failure.getClass().getSimpleName());
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            exportQueued = false;
        }
    }

    private static void entry(java.util.zip.ZipOutputStream out, String name, byte[] data) throws java.io.IOException {
        out.putNextEntry(new java.util.zip.ZipEntry(name));
        out.write(data);
        out.closeEntry();
    }

    private static void pgm(java.util.zip.ZipOutputStream out, String name, Bitmap bitmap) throws java.io.IOException {
        int stride = bitmap.getRowBytes(), rows = bitmap.getHeight(), w = bitmap.getWidth();
        ByteBuffer bytes = ByteBuffer.allocate(stride * rows);
        bitmap.copyPixelsToBuffer(bytes);
        out.putNextEntry(new java.util.zip.ZipEntry(name));
        out.write(("P5\n" + w + " " + rows + "\n255\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        for (int y = 0; y < rows; y++) out.write(bytes.array(), y * stride, w);
        out.closeEntry();
    }

    private static Paint paint(Bitmap mask, Matrix display, Shader.TileMode vertical, BlendMode blend) {
        BitmapShader coverage = new BitmapShader(mask, Shader.TileMode.CLAMP, vertical);
        coverage.setLocalMatrix(display);
        coverage.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setColor(Color.BLACK);
        paint.setShader(coverage);
        paint.setBlendMode(blend);
        return paint;
    }

    boolean hasForeground() { return foreground != null; }

    void composite(Canvas canvas, Matrix displayToLocal) {
        composite(canvas, displayToLocal, true);
    }

    void composite(Canvas canvas, Matrix displayToLocal, boolean withContact) {
        composite(canvas, displayToLocal, withContact, false, false);
    }

    void composite(Canvas canvas, Matrix displayToLocal, boolean withContact, boolean refined, boolean optical) {
        canvas.concat(displayToLocal);
        // SRC_ATOP affects only the recorded clock. The subsequent occlusion removes
        // both the clock and its contact shade wherever the foreground is opaque.
        if (optical && foreground != null) canvas.drawRect(0, 0, width, height, foreground);
        else if (withContact) canvas.drawRect(0, 0, width, height, contact);
        canvas.drawRect(0, 0, width, height, refined ? regularErase : erase);
    }
}
