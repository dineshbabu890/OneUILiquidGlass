package io.github.igorcv88.oneuiliquidglass.hooks.keyboard;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * Glass keycap and popup drawable for Samsung Keyboard using AGSL {@link RuntimeShader} on
 * Android 13+ with layered gradient fallback on Android 12 or software canvases.
 *
 * <p>Adapted from vortexnode/GboardSamsung ({@code GboardLiquidGlassKeyDrawable}).</p>
 */
public final class KeyboardGlassKeyDrawable extends Drawable {
    private final View keyView;
    private boolean dark;
    private boolean actionKey;
    private boolean popupPanel;
    private boolean round;
    private boolean hasCustomPill;
    private final RectF customPill = new RectF();
    private float customPillRadius = -1f;
    private boolean popupOpacityEnabled;
    private int popupOpacityPct = 95;
    private final float dp;

    private final RectF cap = new RectF();
    private final RectF innerEdge = new RectF();
    private final RectF outerEdge = new RectF();

    private final Paint glassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lipPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fringePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int accentColor;
    private float edgeFactor;
    private float tintFactor;
    private float dispersionFactor;
    private float thicknessFactor = 1f;
    private float depthFactor = 1f;
    private float refractionFactor = 1f;
    private float reflectionFactor = 0.43f;
    private float cornerRadiusOverride = -1f;
    private boolean lensEnabled = true;
    private boolean jellyEnabled = true;

    private Object runtimeShader;
    private float lastWidth = -1f;
    private float lastHeight = -1f;
    private float lastRadius = -1f;
    private float lastLightX = Float.NaN;
    private float lastLightY = Float.NaN;
    private float lastPress = -1f;
    private float lastTint = -1f;
    private float lastEdge = -1f;
    private float lastDisp = -1f;
    private float lastThickness = -1f;
    private float lastDepth = -1f;
    private float lastDark = -1f;
    private boolean paintsDirty = true;

    private boolean pressed;
    private float pressAmount;
    private ValueAnimator animator;

    public KeyboardGlassKeyDrawable(
            View keyView,
            boolean dark,
            boolean actionKey,
            int edgePct,
            int tintPct,
            int dispersionPct,
            int thicknessPct,
            int depthPct,
            int refractionPct,
            int reflectionPct,
            boolean lensEnabled,
            boolean jellyEnabled) {
        this.keyView = keyView;
        this.dark = dark;
        this.actionKey = actionKey;
        this.dp = keyView.getResources().getDisplayMetrics().density;
        this.rimPaint.setStyle(Paint.Style.STROKE);
        this.rimPaint.setStrokeWidth(dp);
        this.lipPaint.setStyle(Paint.Style.STROKE);
        this.lipPaint.setStrokeWidth(1.4f * dp);
        this.fringePaint.setStyle(Paint.Style.STROKE);
        this.fringePaint.setStrokeWidth(dp);
        this.accentColor = actionKey ? resolveAccentTint(keyView.getContext(), dark) : 0;
        updateConfig(dark, actionKey, edgePct, tintPct, dispersionPct, thicknessPct, depthPct,
                refractionPct, reflectionPct, lensEnabled, jellyEnabled);
    }

    public void setPopupPanelMode(boolean popupOpacityEnabled, int popupOpacityPct, float cornerRadiusPx) {
        this.popupPanel = true;
        this.round = false;
        this.hasCustomPill = false;
        this.popupOpacityEnabled = popupOpacityEnabled;
        this.popupOpacityPct = Math.max(0, Math.min(100, popupOpacityPct));
        this.cornerRadiusOverride = cornerRadiusPx;
        syncCapFromBounds(getBounds());
        paintsDirty = true;
        invalidateSelf();
    }

    /** Renders as a floating circular glass button (for toolbar icons like grid/emoji/mic/more). */
    public void setRoundMode(boolean enabled) {
        if (this.round == enabled && !this.hasCustomPill) return;
        this.round = enabled;
        this.hasCustomPill = false;
        this.popupPanel = false;
        syncCapFromBounds(getBounds());
        paintsDirty = true;
        invalidateSelf();
    }

    /** Renders as a floating capsule pill matching GboardSamsung's suggestion word pills. */
    public void setCustomPillRect(RectF rect, float cornerRadiusPx) {
        this.round = false;
        this.popupPanel = false;
        if (rect == null || rect.isEmpty()) {
            if (hasCustomPill && customPill.isEmpty()) return;
            hasCustomPill = true;
            customPillRadius = -1f;
            customPill.setEmpty();
            cap.setEmpty();
            invalidateSelf();
            return;
        }
        if (hasCustomPill && customPill.equals(rect) && Math.abs(customPillRadius - cornerRadiusPx) < 0.25f) return;
        hasCustomPill = true;
        customPillRadius = cornerRadiusPx;
        customPill.set(rect);
        cap.set(rect);
        paintsDirty = true;
        invalidateSelf();
    }

    /** Pure calculation returning [left, top, right, bottom] for a centered suggestion pill, or null. */
    public static float[] computePillBounds(float viewW, float viewH, float textW, float inkH, float density) {
        if (viewW <= 0f || viewH <= 0f) return null;
        float d = density > 0f ? density : 3.5f;
        float pillW = Math.max(0f, Math.min(viewW - 2f * d, Math.max(textW + 28f * d, 54f * d)));
        float pillH = Math.max(28f * d, Math.min(viewH - 4f * d, Math.min(36f * d, inkH + 18f * d)));
        if (pillW <= 0f || pillH <= 0f) return null;
        float cx = viewW * 0.5f;
        float cy = viewH * 0.5f;
        return new float[] { cx - pillW * 0.5f, cy - pillH * 0.5f, cx + pillW * 0.5f, cy + pillH * 0.5f };
    }

    /** Pure calculation for a suggestion word capsule pill rect centered inside a cell (matches GboardSamsung). */
    public static RectF computePillRect(float viewW, float viewH, float textW, float inkH, float density) {
        float[] b = computePillBounds(viewW, viewH, textW, inkH, density);
        return b == null ? null : new RectF(b[0], b[1], b[2], b[3]);
    }

    /** Measures the visible suggestion word and wraps it in a glass capsule pill. */
    public void reconcileSuggestionPill(android.widget.TextView label) {
        if (label == null || label.getText() == null) {
            setCustomPillRect(null, -1f);
            return;
        }
        String word = label.getText().toString().trim();
        if (word.isEmpty()) {
            setCustomPillRect(null, -1f);
            return;
        }
        float w = keyView.getWidth();
        float h = keyView.getHeight();
        if (w <= 0f || h <= 0f) return;
        float textW = label.getPaint().measureText(word);
        Rect wordBounds = new Rect();
        label.getPaint().getTextBounds(word, 0, word.length(), wordBounds);
        float inkH = !wordBounds.isEmpty() ? wordBounds.height() : label.getTextSize();
        RectF pill = computePillRect(w, h, textW, inkH, dp);
        if (pill == null) {
            setCustomPillRect(null, -1f);
            return;
        }
        setCustomPillRect(pill, pill.height() * 0.5f);
    }

    public void setCornerRadiusOverride(float radiusPx) {
        if (Math.abs(this.cornerRadiusOverride - radiusPx) < 0.25f) return;
        this.cornerRadiusOverride = radiusPx;
        paintsDirty = true;
        invalidateSelf();
    }

    public void updateConfig(
            boolean dark,
            boolean actionKey,
            int edgePct,
            int tintPct,
            int dispersionPct,
            int thicknessPct,
            int depthPct,
            int refractionPct,
            int reflectionPct,
            boolean lensEnabled,
            boolean jellyEnabled) {
        float nextEdge = Math.max(0, Math.min(100, edgePct)) / 100f;
        float nextTint = Math.max(0, Math.min(100, tintPct)) / 100f;
        float nextDisp = Math.max(0, Math.min(100, dispersionPct)) / 100f;
        float nextThickness = KeyboardGlassShader.thicknessFactor(thicknessPct);
        float nextDepth = KeyboardGlassShader.depthFactor(depthPct);
        float nextRefr = KeyboardGlassShader.refractionFactor(refractionPct);
        float nextRefl = Math.max(0, Math.min(100, reflectionPct)) / 100f;
        int nextAccent = actionKey ? resolveAccentTint(keyView.getContext(), dark) : 0;

        boolean changed = this.dark != dark
                || this.actionKey != actionKey
                || this.accentColor != nextAccent
                || this.edgeFactor != nextEdge
                || this.tintFactor != nextTint
                || this.dispersionFactor != nextDisp
                || Math.abs(this.thicknessFactor - nextThickness) > 0.001f
                || Math.abs(this.depthFactor - nextDepth) > 0.001f
                || Math.abs(this.refractionFactor - nextRefr) > 0.001f
                || Math.abs(this.reflectionFactor - nextRefl) > 0.001f
                || this.lensEnabled != lensEnabled
                || this.jellyEnabled != jellyEnabled;

        this.dark = dark;
        this.actionKey = actionKey;
        this.accentColor = nextAccent;
        this.edgeFactor = nextEdge;
        this.tintFactor = nextTint;
        this.dispersionFactor = nextDisp;
        this.thicknessFactor = nextThickness;
        this.depthFactor = nextDepth;
        this.refractionFactor = nextRefr;
        this.reflectionFactor = nextRefl;
        this.lensEnabled = lensEnabled;
        this.jellyEnabled = jellyEnabled;

        if (!jellyEnabled) {
            KeyboardGlassSpring.restoreTransform(keyView);
        }
        if (!lensEnabled) {
            KeyboardGlassShader.clearPressLens(keyView);
        }
        if (changed) {
            paintsDirty = true;
            invalidateSelf();
        }
    }

    public void detach() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        pressAmount = 0f;
        pressed = false;
        KeyboardGlassSpring.restoreTransform(keyView);
        KeyboardGlassShader.clearPressLens(keyView);
    }

    @Override protected void onBoundsChange(Rect bounds) {
        syncCapFromBounds(bounds);
    }

    private void syncCapFromBounds(Rect bounds) {
        if (bounds == null || bounds.isEmpty()) {
            cap.setEmpty();
            return;
        }
        if (hasCustomPill) {
            cap.set(customPill);
            paintsDirty = true;
            return;
        }
        if (round) {
            float d = Math.max(4f * dp, Math.min(bounds.width(), bounds.height()) - 6f * dp);
            float cx = bounds.exactCenterX();
            float cy = bounds.exactCenterY();
            cap.set(cx - d * 0.5f, cy - d * 0.5f, cx + d * 0.5f, cy + d * 0.5f);
        } else if (popupPanel) {
            cap.set(bounds);
        } else {
            float ix = Math.min(3.0f * dp, bounds.width() * 0.08f);
            float iy = Math.min(4.5f * dp, bounds.height() * 0.10f);
            cap.set(bounds.left + ix, bounds.top + iy, bounds.right - ix, bounds.bottom - iy);
        }
        paintsDirty = true;
    }

    private float resolveCornerRadius() {
        if (cap.isEmpty()) return 0f;
        if (hasCustomPill) {
            if (customPillRadius > 0f) {
                return Math.min(customPillRadius, Math.min(cap.width(), cap.height()) * 0.5f);
            }
            return cap.height() * 0.5f;
        }
        if (round) {
            return Math.min(cap.width(), cap.height()) * 0.5f;
        }
        if (cornerRadiusOverride > 0f) {
            return Math.min(cornerRadiusOverride, Math.min(cap.width(), cap.height()) * 0.5f);
        }
        float cornerDp = popupPanel ? 16f : 11.5f;
        return Math.min(cornerDp * dp, Math.min(cap.width(), cap.height()) * 0.34f);
    }

    @Override public void getOutline(Outline outline) {
        if (cap.isEmpty()) {
            outline.setEmpty();
            return;
        }
        outline.setRoundRect(
                (int) cap.left, (int) cap.top, (int) cap.right, (int) cap.bottom,
                resolveCornerRadius());
        outline.setAlpha(0f);
    }

    @Override public void draw(Canvas canvas) {
        if (cap.isEmpty()) {
            if (hasCustomPill) return;
            Rect b = getBounds();
            if (b != null && !b.isEmpty()) syncCapFromBounds(b);
            if (cap.isEmpty()) return;
        }
        float radius = resolveCornerRadius();
        if (popupPanel && accentColor == 0) {
            int alpha = KeyboardGlassShader.popupAlpha(dark, popupOpacityEnabled, popupOpacityPct);
            int rgb = dark ? 0x001D232D : 0x00F4F6FA;
            accentPaint.setColor((alpha << 24) | rgb);
            canvas.drawRoundRect(cap, radius, radius, accentPaint);
        } else if (accentColor != 0) {
            accentPaint.setColor(accentColor);
            canvas.drawRoundRect(cap, radius, radius, accentPaint);
        } else if (dark) {
            int bodyA = Math.min(220, Math.round(0x6E * tintFactor));
            accentPaint.setColor((bodyA << 24) | 0x000E1118);
            canvas.drawRoundRect(cap, radius, radius, accentPaint);
        } else {
            int bodyA = Math.min(235, Math.round(0x88 * tintFactor));
            accentPaint.setColor((bodyA << 24) | 0x00FFFFFF);
            canvas.drawRoundRect(cap, radius, radius, accentPaint);
        }

        if (Build.VERSION.SDK_INT >= 33
                && KeyboardGlassShader.isShaderAvailable()
                && canvas.isHardwareAccelerated()) {
            if (drawShaderApi33(canvas, radius)) {
                KeyboardGlassShader.consecutiveFailures = 0;
                return;
            }
        }
        drawFallbackPaints(canvas, radius);
    }

    private boolean drawShaderApi33(Canvas canvas, float radius) {
        int saved = -1;
        try {
            RuntimeShader shader = (RuntimeShader) runtimeShader;
            if (shader == null) {
                shader = new RuntimeShader(KeyboardGlassShader.CAP_AGSL);
                runtimeShader = shader;
                glassPaint.setShader(shader);
                shader.setFloatUniform("dp", dp);
                shader.setFloatUniform("density", popupPanel ? 1.8f : 1.0f);
                shader.setFloatUniform("merge", 0f);
                shader.setFloatUniform("rectB", 0f, 0f, 0f, 0f);
                shader.setFloatUniform("radiusB", 0f);
                shader.setFloatUniform("k", 0f);
            }
            float w = cap.width();
            float h = cap.height();
            float darkF = dark ? 1f : 0f;
            if (lastDark != darkF) {
                shader.setFloatUniform("dark", darkF);
                lastDark = darkF;
            }
            if (lastWidth != w || lastHeight != h) {
                shader.setFloatUniform("size", w, h);
                lastWidth = w;
                lastHeight = h;
            }
            if (lastRadius != radius) {
                shader.setFloatUniform("radius", radius);
                lastRadius = radius;
            }
            float lx = KeyboardGlassShader.lightX;
            float ly = KeyboardGlassShader.lightY;
            if (lastLightX != lx || lastLightY != ly) {
                shader.setFloatUniform("light", lx, ly);
                lastLightX = lx;
                lastLightY = ly;
            }
            float effectivePress = Math.min(1f, Math.max(pressAmount, KeyboardGlassSpring.pressOf(keyView)));
            if (lastPress != effectivePress) {
                shader.setFloatUniform("press", effectivePress);
                lastPress = effectivePress;
            }
            if (lastTint != tintFactor) {
                shader.setFloatUniform("tintK", tintFactor);
                lastTint = tintFactor;
            }
            // Combine edge glare & rim slider with reflection subtly so legacy sliders keep effect.
            float effEdge = edgeFactor * (0.75f + 0.25f * reflectionFactor);
            if (lastEdge != effEdge) {
                shader.setFloatUniform("edgeK", effEdge);
                lastEdge = effEdge;
            }
            if (lastDisp != dispersionFactor) {
                shader.setFloatUniform("dispK", dispersionFactor);
                lastDisp = dispersionFactor;
            }
            if (lastThickness != thicknessFactor) {
                shader.setFloatUniform("thicknessK", thicknessFactor);
                lastThickness = thicknessFactor;
            }
            if (lastDepth != depthFactor) {
                shader.setFloatUniform("depthK", depthFactor);
                lastDepth = depthFactor;
            }
            saved = canvas.save();
            canvas.translate(cap.left, cap.top);
            canvas.drawRect(0f, 0f, w, h, glassPaint);
            canvas.restore();
            return true;
        } catch (Throwable ignored) {
            if (saved >= 0) {
                try { canvas.restoreToCount(saved); } catch (Throwable ignoredRestore) {}
            }
            if (++KeyboardGlassShader.consecutiveFailures >= 3) {
                KeyboardGlassShader.shaderBroken = true;
            }
            return false;
        }
    }

    private void drawFallbackPaints(Canvas canvas, float radius) {
        if (paintsDirty) {
            updateFallbackPaints();
            paintsDirty = false;
        }
        float effectivePress = Math.min(1f, Math.max(pressAmount, KeyboardGlassSpring.pressOf(keyView)));
        canvas.drawRoundRect(cap, radius, radius, fillPaint);
        canvas.drawRoundRect(cap, radius, radius, specPaint);
        if (effectivePress > 0.01f) {
            glowPaint.setAlpha((int) (255 * Math.min(1f, effectivePress)));
            canvas.drawRoundRect(cap, radius, radius, glowPaint);
        }
        float innerRadius = Math.max(0f, radius - 1.5f * dp);
        canvas.drawRoundRect(innerEdge, innerRadius, innerRadius, lipPaint);
        canvas.drawRoundRect(outerEdge, radius, radius, rimPaint);
        if (dispersionFactor > 0.01f) {
            canvas.drawRoundRect(outerEdge, radius, radius, fringePaint);
        }
    }

    private void updateFallbackPaints() {
        innerEdge.set(cap);
        innerEdge.inset(1.5f * dp * Math.max(0.4f, thicknessFactor), 1.5f * dp * Math.max(0.4f, thicknessFactor));
        outerEdge.set(cap);
        outerEdge.inset(0.5f * dp, 0.5f * dp);
        rimPaint.setStrokeWidth(Math.max(0.75f * dp, dp * thicknessFactor));
        fillPaint.setShader(new LinearGradient(
                0f, cap.top, 0f, cap.bottom,
                white(dark ? 46 : 140, tintFactor),
                white(dark ? 18 : 89, tintFactor),
                Shader.TileMode.CLAMP));
        rimPaint.setShader(new LinearGradient(
                cap.left, cap.top, cap.right, cap.bottom,
                new int[]{
                        white(dark ? 140 : 255, edgeFactor),
                        white(dark ? 26 : 102, edgeFactor),
                        white(dark ? 64 : 179, edgeFactor)
                },
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP));
        lipPaint.setShader(new LinearGradient(
                0f, cap.bottom - 8f * dp, 0f, cap.bottom,
                0x00ffffff,
                white(dark ? 51 : 128, edgeFactor * Math.max(0.2f, depthFactor)),
                Shader.TileMode.CLAMP));
        float specRadius = Math.max(1f, Math.max(cap.width(), cap.height()) * 0.7f);
        specPaint.setShader(new RadialGradient(
                cap.left + cap.width() * 0.3f, cap.top, specRadius,
                white(dark ? 48 : 115, edgeFactor), 0x00ffffff, Shader.TileMode.CLAMP));
        float glowRadius = Math.max(1f, Math.max(cap.width(), cap.height()) * 0.8f);
        glowPaint.setShader(new RadialGradient(
                cap.centerX(), cap.centerY(), glowRadius,
                dark ? 0x40ffffff : 0x66ffffff, 0x00ffffff, Shader.TileMode.CLAMP));
        fringePaint.setShader(new LinearGradient(
                cap.left, cap.top, cap.right, cap.bottom,
                new int[]{0x284ecbff, 0x00ffffff, 0x28ff78b5},
                null,
                Shader.TileMode.CLAMP));
        fringePaint.setAlpha(Math.min(255, Math.round(48 * dispersionFactor)));
    }

    private static int white(int alpha, float factor) {
        return (Math.min(255, Math.round(alpha * factor)) << 24) | 0x00ffffff;
    }

    @Override public boolean isStateful() {
        return true;
    }

    @Override protected boolean onStateChange(int[] state) {
        boolean nextPressed = false;
        for (int s : state) {
            if (s == android.R.attr.state_pressed) {
                nextPressed = true;
                break;
            }
        }
        if (nextPressed == pressed) return false;
        pressed = nextPressed;
        if (KeyboardGlassSpring.owns(keyView)) return true;
        animatePress(nextPressed);
        return true;
    }

    private void animatePress(boolean down) {
        if (animator != null) animator.cancel();
        animator = ValueAnimator.ofFloat(pressAmount, down ? 1f : 0f);
        animator.setDuration(down ? 90L : 460L);
        animator.setInterpolator(down
                ? new PathInterpolator(0.2f, 0f, 0f, 1f)
                : new PathInterpolator(0.3f, 1.35f, 0.6f, 1f));
        animator.addUpdateListener(anim -> {
            if (KeyboardGlassSpring.recentlyTouched(keyView)) {
                anim.cancel();
                return;
            }
            pressAmount = (Float) anim.getAnimatedValue();
            if (jellyEnabled) {
                float swell = 1f + 0.10f * pressAmount;
                keyView.setScaleX(swell);
                keyView.setScaleY(swell);
            }
            if (lensEnabled && !popupPanel) {
                KeyboardGlassShader.applyPressLens(
                        keyView,
                        pressAmount * refractionFactor,
                        keyView.getWidth() * 0.5f,
                        keyView.getHeight() * 0.5f,
                        dispersionFactor);
            }
            invalidateSelf();
        });
        animator.start();
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter colorFilter) {}
    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    static int resolveAccentTint(Context context, boolean dark) {
        if (context == null) return 0x483b82f6;
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                int colorRes = dark
                        ? android.R.color.system_accent1_300
                        : android.R.color.system_accent1_400;
                int c = context.getColor(colorRes);
                return (0x48 << 24) | (c & 0x00ffffff);
            }
            TypedArray a = context.obtainStyledAttributes(new int[]{android.R.attr.colorAccent});
            try {
                int c = a.getColor(0, 0x3b82f6);
                return (0x48 << 24) | (c & 0x00ffffff);
            } finally {
                a.recycle();
            }
        } catch (Throwable ignored) {
            return 0x483b82f6;
        }
    }
}
