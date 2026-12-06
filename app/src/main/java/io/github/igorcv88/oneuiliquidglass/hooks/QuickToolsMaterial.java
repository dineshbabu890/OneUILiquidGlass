package io.github.igorcv88.oneuiliquidglass.hooks;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;

import java.lang.reflect.Field;
import java.util.Arrays;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.GlassDrawable;
import io.github.igorcv88.oneuiliquidglass.glass.GlassSpec;

/** Keeps Samsung's drawable identities while rendering the shared optical edge above the panel. */
final class QuickToolsMaterial implements View.OnLayoutChangeListener, View.OnAttachStateChangeListener {
    private static final String STROKE_OWNER = QuickToolsMaterial.class.getName() + ".strokeOwner";
    private static boolean strokeHookInstalled;
    private final View host;
    private final View stroke;
    private final View media;
    private final Edge edge;
    private final Fill outerFill = new Fill(46, true);
    private final Fill nativeStroke = new Fill(0, false);
    private final Fill mediaFill = new Fill(109, true);

    static void installStrokeHook() {
        try {
            Field strokePaint = GradientDrawable.class.getDeclaredField("mStrokePaint");
            if (strokePaint.getType() != Paint.class) return;
            strokePaint.setAccessible(true);
            XposedBridge.hookMethod(GradientDrawable.class.getDeclaredMethod("draw", Canvas.class),
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) throws IllegalAccessException {
                    if (XposedHelpers.getAdditionalInstanceField(p.thisObject, STROKE_OWNER) == null) return;
                    Paint original = (Paint) strokePaint.get(p.thisObject);
                    if (original == null) return;
                    p.setObjectExtra(STROKE_OWNER, original.getAlpha());
                    // Keep the stroke geometry and suppress only its color in this draw.
                    original.setAlpha(0);
                }

                @Override protected void afterHookedMethod(MethodHookParam p) throws IllegalAccessException {
                    Object original = p.getObjectExtra(STROKE_OWNER);
                    if (original instanceof Integer) {
                        Paint paint = (Paint) strokePaint.get(p.thisObject);
                        if (paint != null) paint.setAlpha((Integer) original);
                    }
                }
            });
            strokeHookInstalled = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Probe.error("QUICK_TOOLS_STROKE_HOOK_FAILED", e);
        }
    }

    QuickToolsMaterial(View host, View stroke, View media, float corner) {
        this.host = host;
        this.stroke = stroke;
        this.media = media;
        edge = new Edge(host.getResources().getDisplayMetrics().density, corner);
        host.getOverlay().add(edge);
        host.addOnLayoutChangeListener(this);
        host.addOnAttachStateChangeListener(this);
        update(corner);
        Probe.log("QUICK_TOOLS_FILLS", "outer=" + outerFill.summary()
                + " stroke=" + nativeStroke.summary() + " media=" + mediaFill.summary()
                + " embeddedStrokeSuppression=" + strokeHookInstalled);
    }

    void update(float corner) {
        edge.setCorner(corner);
        edge.setBounds(0, 0, host.getWidth(), host.getHeight());
        outerFill.apply(host);
        nativeStroke.apply(stroke);
        mediaFill.apply(media);
    }

    boolean owns(View view, View outline, View controls) {
        return host == view && stroke == outline && media == controls;
    }

    void release() {
        host.removeOnLayoutChangeListener(this);
        host.removeOnAttachStateChangeListener(this);
        host.getOverlay().remove(edge);
        outerFill.restore();
        nativeStroke.restore();
        mediaFill.restore();
    }

    @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                          int oldL, int oldT, int oldR, int oldB) {
        edge.setBounds(0, 0, r - l, b - t);
    }

    @Override public void onViewAttachedToWindow(View v) {}

    @Override public void onViewDetachedFromWindow(View v) {
        release();
        QuickToolsHooks.clearMaterial(v, this);
    }

    static int materialAlpha(int nativeAlpha, int cap) {
        return Math.min(nativeAlpha, cap);
    }

    private static final class Fill {
        private final int cap;
        private final boolean suppressStroke;
        private GradientDrawable drawable;
        private int originalAlpha;
        private int appliedAlpha;

        Fill(int cap, boolean suppressStroke) {
            this.cap = cap;
            this.suppressStroke = suppressStroke;
        }

        void apply(View view) {
            Drawable background = view == null ? null : view.getBackground();
            if (background != drawable) {
                restore();
                if (background instanceof GradientDrawable) {
                    drawable = (GradientDrawable) background.mutate();
                    originalAlpha = drawable.getAlpha();
                    if (suppressStroke && strokeHookInstalled)
                        XposedHelpers.setAdditionalInstanceField(drawable, STROKE_OWNER, this);
                }
            }
            if (drawable == null) return;
            if (drawable.getAlpha() != appliedAlpha) originalAlpha = drawable.getAlpha();
            appliedAlpha = materialAlpha(originalAlpha, cap);
            drawable.setAlpha(appliedAlpha);
        }

        String summary() {
            return drawable == null ? "unmodified" : originalAlpha + "->" + appliedAlpha;
        }

        void restore() {
            if (drawable == null) return;
            if (XposedHelpers.getAdditionalInstanceField(drawable, STROKE_OWNER) == this)
                XposedHelpers.removeAdditionalInstanceField(drawable, STROKE_OWNER);
            if (drawable.getAlpha() == appliedAlpha) drawable.setAlpha(originalAlpha);
            drawable = null;
        }
    }

    private static final class Edge extends Drawable {
        private final GlassDrawable optics;
        private final float[] corners = new float[8];
        private final Paint fallback = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF strokeBox = new RectF();
        private final float density;
        private boolean reported;
        private int alpha = 255;

        Edge(float density, float corner) {
            this.density = density;
            optics = new GlassDrawable(null, density, new GlassSpec());
            setCorner(corner);
            fallback.setStyle(Paint.Style.STROKE);
            fallback.setStrokeWidth(Math.max(1f, .8f * density));
        }

        void setCorner(float corner) {
            if (corners[0] == corner) return;
            Arrays.fill(corners, corner);
            invalidateSelf();
        }

        @Override protected void onBoundsChange(Rect b) {
            if (b.isEmpty()) return;
            strokeBox.set(b);
            strokeBox.inset(fallback.getStrokeWidth() * .5f, fallback.getStrokeWidth() * .5f);
            fallback.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom,
                    new int[] {0xc4ffffff, 0x30eeeeee, 0x7affffff},
                    new float[] {0f, .54f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override public void draw(Canvas canvas) {
            if (getBounds().isEmpty()) return;
            boolean optical = canvas.isHardwareAccelerated()
                    && optics.drawOptics(canvas, getBounds(), corners, alpha, true);
            if (!optical) {
                fallback.setAlpha(alpha);
                canvas.drawRoundRect(strokeBox, corners[0], corners[0], fallback);
            }
            if (!reported) {
                reported = true;
                Probe.log("QUICK_TOOLS_EDGE_DRAW", "optical=" + optical
                        + " hardware=" + canvas.isHardwareAccelerated()
                        + " bounds=" + getBounds().toShortString() + " density=" + density);
            }
        }

        @Override public void setAlpha(int alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
