package io.github.igorcv88.oneuiliquidglass.hooks.keyboard;

import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Finger-tracked 120 Hz spring physics and pressed-key refraction lens driver for Samsung Keyboard
 * Liquid Glass keys.
 *
 * <p>Adapted from vortexnode/GboardSamsung ({@code GboardLiquidGlassGoo}): 4 ms fixed substeps,
 * volume-preserving stretch toward the fingertip, wide-key clamping, and safe transform restore.</p>
 */
public final class KeyboardGlassSpring {
    private static final Map<View, KeyboardGlassSpring> INSTANCES = new WeakHashMap<>();
    private static final ArrayList<KeyboardGlassSpring> ACTIVE = new ArrayList<>();

    private static boolean ticking;
    private static long lastFrameNs;

    private final View key;
    private final Spring press = new Spring();
    private final Spring ox = new Spring();
    private final Spring oy = new Spring();

    private boolean down;
    private float lx;
    private float ly;
    private float downLx;
    private float downLy;
    private float maxMoved;
    private long downAt;
    private long lastTouchAt;
    private View root;

    private boolean lensEnabled = true;
    private float dispersionFactor = 0.64f;
    private float refractionFactor = 1.6f;
    private float squishFactor = 1f;

    private KeyboardGlassSpring(View key) {
        this.key = key;
    }

    private static KeyboardGlassSpring of(View key) {
        KeyboardGlassSpring s = INSTANCES.get(key);
        if (s == null) {
            s = new KeyboardGlassSpring(key);
            INSTANCES.put(key, s);
        }
        return s;
    }

    private static KeyboardGlassSpring peek(View key) {
        return key != null ? INSTANCES.get(key) : null;
    }

    public static float pressOf(View key) {
        KeyboardGlassSpring s = peek(key);
        return s == null ? 0f : Math.max(0f, Math.min(1.2f, s.press.value));
    }

    public static boolean owns(View key) {
        return peek(key) != null;
    }

    public static boolean recentlyTouched(View key) {
        KeyboardGlassSpring s = peek(key);
        return s != null && (SystemClock.uptimeMillis() - s.downAt) < 2000L;
    }

    public static void down(
            View root,
            View key,
            float rx,
            float ry,
            boolean lensEnabled,
            float dispersionFactor,
            float refractionFactor,
            float squishFactor) {
        if (root == null || key == null) return;
        KeyboardGlassSpring s = of(key);
        s.lensEnabled = lensEnabled;
        s.dispersionFactor = dispersionFactor;
        s.refractionFactor = refractionFactor;
        s.squishFactor = squishFactor;
        float[] p = local(root, key, rx, ry);
        long now = SystemClock.uptimeMillis();
        s.downAt = now;
        s.lastTouchAt = now;
        s.down = true;
        s.root = root;
        s.lx = p[0];
        s.ly = p[1];
        s.downLx = p[0];
        s.downLy = p[1];
        s.maxMoved = 0f;
        s.press.target = 1f;
        s.press.velocity += 7.5f;
        s.setOffsetTarget();
        unclip(key, root);
        s.start();
    }

    public static void move(
            View root,
            View key,
            float rx,
            float ry,
            boolean lensEnabled,
            float dispersionFactor,
            float refractionFactor,
            float squishFactor) {
        KeyboardGlassSpring s = peek(key);
        if (s == null || !s.down || root == null) return;
        s.lensEnabled = lensEnabled;
        s.dispersionFactor = dispersionFactor;
        s.refractionFactor = refractionFactor;
        s.squishFactor = squishFactor;
        float[] p = local(root, key, rx, ry);
        s.lx = p[0];
        s.ly = p[1];
        s.maxMoved = Math.max(s.maxMoved, (float) Math.hypot(p[0] - s.downLx, p[1] - s.downLy));
        s.setOffsetTarget();
        s.lastTouchAt = SystemClock.uptimeMillis();
        s.start();
    }

    public static void up(View key) {
        KeyboardGlassSpring s = peek(key);
        if (s == null || !s.down) return;
        s.down = false;
        float dp = key.getResources().getDisplayMetrics().density;
        if ((SystemClock.uptimeMillis() - s.downAt) < 120L
                && s.maxMoved < 6f * dp
                && s.press.value < 0.72f) {
            s.press.value = Math.max(s.press.value, 0.58f);
            s.press.velocity = Math.max(s.press.velocity, 3.2f);
        }
        s.press.target = 0f;
        s.ox.target = 0f;
        s.oy.target = 0f;
        s.start();
    }

    public static void releaseAllDown() {
        for (int i = ACTIVE.size() - 1; i >= 0; i--) {
            KeyboardGlassSpring s = ACTIVE.get(i);
            if (s != null && s.down) up(s.key);
        }
    }

    public static void cancel(View root) {
        for (int i = ACTIVE.size() - 1; i >= 0; i--) {
            KeyboardGlassSpring s = ACTIVE.get(i);
            if (root != null && s.root != root) continue;
            ACTIVE.remove(i);
            try { s.reset(); } catch (Throwable ignored) {}
        }
        if (ACTIVE.isEmpty() && ticking) {
            Choreographer.getInstance().removeFrameCallback(FRAME);
            ticking = false;
        }
    }

    public static void restoreTransform(View key) {
        if (key == null) return;
        key.setScaleX(1f);
        key.setScaleY(1f);
        key.setTranslationX(0f);
        key.setTranslationY(0f);
        key.setTranslationZ(0f);
    }

    private void setOffsetTarget() {
        float w = Math.max(1f, key.getWidth());
        float h = Math.max(1f, key.getHeight());
        float nx = (lx - w * 0.5f) / (w * 0.5f);
        float ny = (ly - h * 0.5f) / (h * 0.5f);
        ox.target = band(nx);
        oy.target = band(ny);
    }

    private static float band(float v) {
        return v / (1f + Math.abs(v) * 0.6f);
    }

    private void reset() {
        down = false;
        downAt = 0L;
        press.target = 0f;
        ox.target = 0f;
        oy.target = 0f;
        press.reset();
        ox.reset();
        oy.reset();
        restoreTransform(key);
        KeyboardGlassShader.clearPressLens(key);
        key.invalidate();
        root = null;
    }

    private void start() {
        if (!ACTIVE.contains(this)) ACTIVE.add(this);
        if (!ticking) {
            ticking = true;
            lastFrameNs = 0L;
            Choreographer.getInstance().postFrameCallback(FRAME);
        }
    }

    private static final Choreographer.FrameCallback FRAME = new Choreographer.FrameCallback() {
        @Override public void doFrame(long ns) {
            float dt = lastFrameNs == 0L ? (1f / 120f) : Math.min(0.05f, (ns - lastFrameNs) / 1e9f);
            lastFrameNs = ns;
            long now = SystemClock.uptimeMillis();
            for (int i = ACTIVE.size() - 1; i >= 0; i--) {
                KeyboardGlassSpring s = ACTIVE.get(i);
                try {
                    if (s.down && (now - s.lastTouchAt) > 1200L) up(s.key);
                    if (!s.step(dt)) ACTIVE.remove(i);
                } catch (Throwable ignored) {
                    try {
                        restoreTransform(s.key);
                        KeyboardGlassShader.clearPressLens(s.key);
                    } catch (Throwable ignoredInner) {}
                    ACTIVE.remove(i);
                }
            }
            if (ACTIVE.isEmpty()) {
                ticking = false;
            } else {
                Choreographer.getInstance().postFrameCallback(this);
            }
        }
    };

    private boolean step(float dt) {
        if (!key.isAttachedToWindow()) {
            reset();
            return false;
        }
        float kP = down ? 680f : 420f;
        float zP = down ? 0.60f : 0.44f;
        float kO = down ? 520f : 320f;
        float zO = down ? 0.72f : 0.50f;
        float rem = dt;
        while (rem > 0f) {
            float h = Math.min(0.004f, rem);
            press.step(kP, zP, h);
            ox.step(kO, zO, h);
            oy.step(kO, zO, h);
            rem -= h;
        }
        applyTransform();
        boolean settled = !down && press.settled() && ox.settled() && oy.settled();
        if (settled) {
            press.reset();
            ox.reset();
            oy.reset();
            restoreTransform(key);
            KeyboardGlassShader.clearPressLens(key);
            if (key.getBackground() != null) key.getBackground().invalidateSelf();
            return false;
        }
        return true;
    }

    private void applyTransform() {
        float w = key.getWidth();
        float h = key.getHeight();
        if (w <= 0f || h <= 0f) return;
        float p = press.value;
        if (key.getBackground() != null) key.getBackground().invalidateSelf();
        float dp = key.getResources().getDisplayMetrics().density;
        boolean wideKey = w > h * 2.2f;
        if (lensEnabled && !wideKey) {
            float fx = Math.max(0f, Math.min(w, lx));
            float fy = Math.max(0f, Math.min(h, ly));
            KeyboardGlassShader.applyPressLens(
                    key, Math.max(0f, Math.min(1f, p)) * refractionFactor, fx, fy, dispersionFactor);
        } else {
            KeyboardGlassShader.clearPressLens(key);
        }
        float ax = Math.abs(ox.value);
        float ay = Math.abs(oy.value);
        float swell = 1f + 0.14f * p * squishFactor;
        float sx = swell * (1f + (0.16f * ax - 0.07f * ay) * squishFactor);
        float sy = swell * (1f + (0.16f * ay - 0.07f * ax) * squishFactor);
        float tx = ox.value * w * 0.16f * squishFactor;
        float ty = (oy.value * h * 0.12f - p * h * 0.04f) * squishFactor;
        if (wideKey) {
            float maxScaleX = 1f + Math.min(0.06f, (8f * dp) / Math.max(1f, w));
            float maxScaleY = 1f + Math.min(0.08f, (6f * dp) / Math.max(1f, h));
            sx = Math.min(sx, maxScaleX);
            sy = Math.min(sy, maxScaleY);
            float maxTx = 8f * dp;
            tx = Math.max(-maxTx, Math.min(maxTx, tx));
            ty = Math.max(-4f * dp, Math.min(4f * dp, ty));
        }
        key.setPivotX(w * 0.5f);
        key.setPivotY(h * 0.5f);
        key.setScaleX(sx);
        key.setScaleY(sy);
        key.setTranslationX(tx);
        key.setTranslationY(ty);
        key.setTranslationZ((wideKey ? 2f : 4f) * dp * Math.max(0f, Math.min(1.2f, p)));
    }

    static float[] local(View root, View key, float rx, float ry) {
        float ox = 0f;
        float oy = 0f;
        View v = key;
        while (v != null && v != root) {
            ViewParent p = v.getParent();
            int scrollX = p instanceof View ? ((View) p).getScrollX() : 0;
            int scrollY = p instanceof View ? ((View) p).getScrollY() : 0;
            ox += v.getLeft() - scrollX;
            oy += v.getTop() - scrollY;
            if (v != key) {
                ox += v.getTranslationX();
                oy += v.getTranslationY();
            }
            v = p instanceof View ? (View) p : null;
        }
        return new float[]{rx - ox, ry - oy};
    }

    private static void unclip(View key, View root) {
        ViewParent p = key.getParent();
        while (p instanceof ViewGroup && p != root) {
            ViewGroup g = (ViewGroup) p;
            if (g.getClipChildren()) g.setClipChildren(false);
            if (g.getClipToPadding()) g.setClipToPadding(false);
            p = g.getParent();
        }
    }

    /** Pure damped harmonic oscillator exposed for unit testing. */
    public static final class Spring {
        public float value;
        public float velocity;
        public float target;

        public void step(float k, float zeta, float h) {
            float c = 2f * zeta * (float) Math.sqrt(k);
            float a = k * (target - value) - c * velocity;
            velocity += a * h;
            value += velocity * h;
        }

        public boolean settled() {
            return Math.abs(target - value) < 0.002f && Math.abs(velocity) < 0.02f;
        }

        public void reset() {
            value = target;
            velocity = 0f;
        }
    }
}
