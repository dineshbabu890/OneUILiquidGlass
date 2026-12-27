package io.github.igorcv88.oneuiliquidglass.hooks;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.util.Half;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.Arrays;

/**
 * Clean-room 2D shallow-water heightfield simulation for refractive unlock and charging ripples.
 *
 * <p>Uses a 9-point isotropic Laplacian wave equation on a coarse aspect-preserving grid with an
 * absorbing sponge border, fixed-timestep integration, light diffusion smoothing, and separable
 * Catmull-Rom 2x upsampling into an {@code RGBA_F16} gradient/height texture ({@code gx, gy, h, 1}).</p>
 */
final class WaterWaveField {
    static final int LONG_CELLS = 96;
    static final int BORDER_CELLS = 8;
    private static final float WAVE_GAIN = 0.48f;
    private static final float VELOCITY_DAMPING = 0.993f;
    private static final float BORDER_DAMPING = 0.36f;
    private static final float DIFFUSION = 0.09f;
    private static final float HEIGHT_LIMIT = 100f;
    private static final float IMPULSE_RADIUS = 7f;
    private static final float TROUGH_OUTER = 1.85f;
    private static final float TROUGH_DEPTH = 0.24f;
    private static final float IMPULSE_STRENGTH = 42f;
    private static final float TICKS_PER_SECOND = 240f;
    private static final float MAX_DT_SECONDS = 0.036f;
    private static final float FALLBACK_DT_SECONDS = 1f / 60f;
    private static final int MAX_TICKS_PER_FRAME = 16;
    private static final short HALF_ONE = (short) 0x3C00; // 1.0 in IEEE-754 binary16

    int visibleCols, visibleRows, cols, rows, fineCols, fineRows;
    float cellPx;
    float[] height = new float[0];
    float[] velocity = new float[0];
    private float[] scratch = new float[0];
    private float[] sponge = new float[0];
    private float[] rowsUp = new float[0];
    float[] fine = new float[0];
    private ByteBuffer bytes;
    private ShortBuffer pixels;
    private Bitmap bitmap;
    private float pendingTicks;

    Bitmap getBitmap() { return bitmap; }

    void reset(int widthPx, int heightPx) {
        if (widthPx <= 0 || heightPx <= 0) return;
        float longSide = Math.max(widthPx, heightPx);
        float shortSide = Math.min(widthPx, heightPx);
        int longCells = LONG_CELLS;
        int shortCells = makeOdd((longCells - 1) * shortSide / longSide + 1f);
        boolean portrait = heightPx >= widthPx;
        int nextCols = portrait ? shortCells : longCells;
        int nextRows = portrait ? longCells : shortCells;
        cellPx = longSide / (longCells - 1);

        if (nextCols != visibleCols || nextRows != visibleRows) {
            visibleCols = nextCols;
            visibleRows = nextRows;
            cols = visibleCols + BORDER_CELLS * 2;
            rows = visibleRows + BORDER_CELLS * 2;
            int total = cols * rows;
            height = new float[total];
            velocity = new float[total];
            scratch = new float[total];
            sponge = new float[total];
            fineCols = visibleCols * 2 - 1;
            fineRows = visibleRows * 2 - 1;
            rowsUp = new float[rows * fineCols];
            fine = new float[fineCols * fineRows];
            buildSponge();
            allocateGpuBuffers();
        } else {
            Arrays.fill(height, 0f);
            Arrays.fill(velocity, 0f);
            Arrays.fill(fine, 0f);
        }
        pendingTicks = 0f;
    }

    /** Host-testable variant that skips Android {@link Bitmap} allocation. */
    void resetForTest(int widthPx, int heightPx) {
        if (widthPx <= 0 || heightPx <= 0) return;
        float longSide = Math.max(widthPx, heightPx);
        float shortSide = Math.min(widthPx, heightPx);
        int longCells = LONG_CELLS;
        int shortCells = makeOdd((longCells - 1) * shortSide / longSide + 1f);
        boolean portrait = heightPx >= widthPx;
        visibleCols = portrait ? shortCells : longCells;
        visibleRows = portrait ? longCells : shortCells;
        cellPx = longSide / (longCells - 1);
        cols = visibleCols + BORDER_CELLS * 2;
        rows = visibleRows + BORDER_CELLS * 2;
        int total = cols * rows;
        height = new float[total];
        velocity = new float[total];
        scratch = new float[total];
        sponge = new float[total];
        fineCols = visibleCols * 2 - 1;
        fineRows = visibleRows * 2 - 1;
        rowsUp = new float[rows * fineCols];
        fine = new float[fineCols * fineRows];
        buildSponge();
        pendingTicks = 0f;
    }

    private void allocateGpuBuffers() {
        int byteCount = fineCols * fineRows * 4 * 2;
        bytes = ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder());
        pixels = bytes.asShortBuffer();
        if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        bitmap = Bitmap.createBitmap(fineCols, fineRows, Bitmap.Config.RGBA_F16);
    }

    void impulse(float xPx, float yPx) {
        impulse(xPx, yPx, 1f);
    }

    void impulse(float xPx, float yPx, float strengthScale) {
        if (cols <= 2 || rows <= 2 || cellPx <= 0f) return;
        float cx = xPx / cellPx + BORDER_CELLS;
        float cy = yPx / cellPx + BORDER_CELLS;
        float reach = IMPULSE_RADIUS * TROUGH_OUTER;
        int minX = Math.max(1, (int) Math.floor(cx - reach));
        int maxX = Math.min(cols - 2, (int) Math.ceil(cx + reach));
        int minY = Math.max(1, (int) Math.floor(cy - reach));
        int maxY = Math.min(rows - 2, (int) Math.ceil(cy + reach));
        float amp = IMPULSE_STRENGTH * strengthScale;
        for (int y = minY; y <= maxY; y++) {
            int rowBase = y * cols;
            float dy = y - cy;
            for (int x = minX; x <= maxX; x++) {
                float dx = x - cx;
                float d = (float) Math.sqrt(dx * dx + dy * dy) / IMPULSE_RADIUS;
                float p = dropProfile(d);
                if (p != 0f) velocity[rowBase + x] += amp * p;
            }
        }
    }

    void advance(float deltaSeconds, float speedScale) {
        if (cols <= 2 || rows <= 2) return;
        float dt = deltaSeconds > MAX_DT_SECONDS || deltaSeconds <= 0f ? FALLBACK_DT_SECONDS : deltaSeconds;
        pendingTicks += dt * TICKS_PER_SECOND * speedScale;
        int ticks = Math.min(MAX_TICKS_PER_FRAME, (int) pendingTicks);
        pendingTicks -= ticks;
        if (pendingTicks > 1f) pendingTicks = 0f;
        for (int i = 0; i < ticks; i++) step();
    }

    void upsample() {
        final float[] h = height;
        for (int y = 0; y < rows; y++) {
            int srcBase = y * cols;
            int dstBase = y * fineCols;
            for (int fx = 0; fx < fineCols; fx++) {
                float sx = fx * 0.5f + BORDER_CELLS;
                int i = (int) sx;
                float t = sx - i;
                rowsUp[dstBase + fx] = catmullRom(
                        h[srcBase + clamp(i - 1, 0, cols - 1)],
                        h[srcBase + clamp(i, 0, cols - 1)],
                        h[srcBase + clamp(i + 1, 0, cols - 1)],
                        h[srcBase + clamp(i + 2, 0, cols - 1)],
                        t);
            }
        }
        for (int fy = 0; fy < fineRows; fy++) {
            float sy = fy * 0.5f + BORDER_CELLS;
            int j = (int) sy;
            float t = sy - j;
            int r0 = clamp(j - 1, 0, rows - 1) * fineCols;
            int r1 = clamp(j, 0, rows - 1) * fineCols;
            int r2 = clamp(j + 1, 0, rows - 1) * fineCols;
            int r3 = clamp(j + 2, 0, rows - 1) * fineCols;
            int dstBase = fy * fineCols;
            for (int fx = 0; fx < fineCols; fx++) {
                fine[dstBase + fx] = catmullRom(
                        rowsUp[r0 + fx], rowsUp[r1 + fx], rowsUp[r2 + fx], rowsUp[r3 + fx], t) / HEIGHT_LIMIT;
            }
        }
    }

    void upload() {
        if (bitmap == null || bitmap.isRecycled() || pixels == null || bytes == null) return;
        upsample();
        pixels.position(0);
        for (int y = 0; y < fineRows; y++) {
            int up = y > 0 ? y - 1 : y;
            int down = y < fineRows - 1 ? y + 1 : y;
            float invY = 1f / Math.max(1, down - up);
            int rowBase = y * fineCols;
            int upBase = up * fineCols;
            int downBase = down * fineCols;
            for (int x = 0; x < fineCols; x++) {
                int left = x > 0 ? x - 1 : x;
                int right = x < fineCols - 1 ? x + 1 : x;
                float gx = (fine[rowBase + right] - fine[rowBase + left]) / Math.max(1, right - left);
                float gy = (fine[downBase + x] - fine[upBase + x]) * invY;
                pixels.put(Half.toHalf(gx));
                pixels.put(Half.toHalf(gy));
                pixels.put(Half.toHalf(fine[rowBase + x]));
                pixels.put(HALF_ONE);
            }
        }
        pixels.position(0);
        bytes.position(0);
        bitmap.copyPixelsFromBuffer(bytes);
    }

    void fieldMatrix(Matrix out) {
        float halfCell = cellPx * 0.5f;
        out.setScale(halfCell, halfCell);
        out.preTranslate(-0.5f, -0.5f);
    }

    void release() {
        if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        bitmap = null;
        pixels = null;
        bytes = null;
    }

    float maxAbsHeight() {
        float best = 0f;
        for (float v : height) {
            float a = Math.abs(v);
            if (a > best) best = a;
        }
        return best;
    }

    private void step() {
        final float[] h = height;
        final float[] v = velocity;
        final float[] sp = sponge;
        final int w = cols;
        final int hh = rows;

        // Neumann edge mirror keeps the outer stencil well-behaved before sponge damping.
        for (int y = 0; y < hh; y++) {
            int row = y * w;
            h[row] = h[row + 1];
            h[row + w - 1] = h[row + w - 2];
        }
        for (int x = 0; x < w; x++) {
            h[x] = h[w + x];
            h[(hh - 1) * w + x] = h[(hh - 2) * w + x];
        }

        for (int y = 1; y < hh - 1; y++) {
            int idx = y * w + 1;
            for (int x = 1; x < w - 1; x++, idx++) {
                float orth = h[idx - 1] + h[idx + 1] + h[idx - w] + h[idx + w];
                float diag = h[idx - w - 1] + h[idx - w + 1] + h[idx + w - 1] + h[idx + w + 1];
                float laplacian = (4f * orth + diag - 20f * h[idx]) * (1f / 6f);
                v[idx] = (v[idx] + laplacian * WAVE_GAIN) * VELOCITY_DAMPING * sp[idx];
            }
        }
        for (int i = 0; i < h.length; i++) {
            float next = (h[i] + v[i]) * sp[i];
            h[i] = next < -HEIGHT_LIMIT ? -HEIGHT_LIMIT : (next > HEIGHT_LIMIT ? HEIGHT_LIMIT : next);
        }

        // Light diffusion pass suppresses high-frequency checkerboard ringing.
        final float[] s = scratch;
        for (int y = 1; y < hh - 1; y++) {
            int idx = y * w + 1;
            for (int x = 1; x < w - 1; x++, idx++) {
                float avg = (h[idx - 1] + h[idx + 1] + h[idx - w] + h[idx + w]) * 0.25f;
                s[idx] = h[idx] + (avg - h[idx]) * DIFFUSION;
            }
        }
        for (int y = 1; y < hh - 1; y++) {
            System.arraycopy(s, y * w + 1, h, y * w + 1, w - 2);
        }
    }

    private void buildSponge() {
        for (int y = 0; y < rows; y++) {
            int outY = Math.max(0, Math.max(BORDER_CELLS - y, y - (rows - 1 - BORDER_CELLS)));
            for (int x = 0; x < cols; x++) {
                int outX = Math.max(0, Math.max(BORDER_CELLS - x, x - (cols - 1 - BORDER_CELLS)));
                float depth = Math.max(outX, outY) / (float) BORDER_CELLS;
                sponge[y * cols + x] = 1f - BORDER_DAMPING * depth * depth;
            }
        }
    }

    static float dropProfile(float d) {
        if (d < 1f) return 0.5f + 0.5f * (float) Math.cos(Math.PI * d);
        if (d < TROUGH_OUTER) {
            float s = (float) Math.sin(Math.PI * (d - 1f) / (TROUGH_OUTER - 1f));
            return -TROUGH_DEPTH * s * s;
        }
        return 0f;
    }

    private static float catmullRom(float p0, float p1, float p2, float p3, float t) {
        float t2 = t * t;
        float t3 = t2 * t;
        return 0.5f * (2f * p1
                + (p2 - p0) * t
                + (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2
                + (3f * p1 - p0 - 3f * p2 + p3) * t3);
    }

    private static int makeOdd(float value) {
        int rounded = Math.max(3, Math.round(value));
        return (rounded & 1) == 0 ? rounded + 1 : rounded;
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
