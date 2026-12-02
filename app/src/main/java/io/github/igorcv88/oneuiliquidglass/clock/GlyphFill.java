package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;

/**
 * Pass routing for the DZIF digital glyph. Decompiled AOD 8.9.67.3 bodies:
 *
 * <pre>
 * ClockNonePaddingTextView.onDraw(c):
 *   S = paint.getShader()
 *   if (S != null) {                      // OEM palette LinearGradient (cj1.r0/q0), paint color -1
 *     paint.setShadowLayer(textView shadow); paint.setShader(null);
 *     super.onDraw(c)                     // pass A: shadow + solid body under the gradient
 *     paint.clearShadowLayer(); paint.setShader(S);
 *   }
 *   super.onDraw(c)                       // pass B: visible body, gradient, no shadow layer
 * NonePaddingTextView.onDraw(c):
 *   if (paint.getShader() == null) paint.setColor(currentTextColor)
 *   save; [rotate when vertical]; translate(O, P)
 *   stroked ? drawPath(U, paint FILL_AND_STROKE) : drawText(String, 0, 0, paint); restore
 * </pre>
 *
 * Only the pass that composes the visible body receives the material: pass B when the OEM
 * shader is present, the single pass otherwise. Pass A keeps its native shadow untouched.
 */
final class GlyphFill {
    enum Role {
        /** No OEM shader: the only pass draws body and, when configured, the TextView shadow. */
        SINGLE,
        /** OEM shadow pass, shader temporarily removed. Native output, never replaced. */
        SHADOW,
        /** OEM body pass with the palette shader restored and the shadow cleared. */
        BODY,
        /** No widget entry was captured for this view: the pass cannot be classified. */
        UNTRACKED,
        /** The paint carries a shader other than the one captured at the widget entry. */
        FOREIGN_SHADER
    }

    /** Captured at ClockNonePaddingTextView.onDraw entry; previous restores reentrant draws. */
    record Scope(Object view, Shader shader, Scope previous) {}

    static Role role(Scope scope, Object view, Shader paintShader, boolean shadowLayer) {
        if (scope == null || scope.view() != view) return Role.UNTRACKED;
        Shader nativeShader = scope.shader();
        if (nativeShader == null) return paintShader == null ? Role.SINGLE : Role.FOREIGN_SHADER;
        if (paintShader == null) return Role.SHADOW;
        return paintShader == nativeShader && !shadowLayer ? Role.BODY : Role.FOREIGN_SHADER;
    }

    /** Shader the target primitive must carry: the OEM palette shader for BODY, none for SINGLE. */
    static Shader expectedShader(Role role, Scope scope) {
        return role == Role.BODY ? scope.shader() : null;
    }

    static String drawRejection(int mode, boolean recorder, boolean noPadding, boolean nativeBlur, Role role) {
        if (!recorder) return "recordingCanvas";
        if (!noPadding) return "textLayout";
        if (role == Role.UNTRACKED) return "untrackedWidget";
        if (role == Role.FOREIGN_SHADER) return "foreignShader";
        // Samsung clock blur (ClockBlurManager/cq0): the body is drawn at alpha 127 over a SemBlurInfo
        // host that blurs the wallpaper through the same glyph paths. Glass replaces that material by
        // drawing the body opaque (see Pass#opaque); nothing in the Samsung state is changed.
        return null;
    }

    /** Pass A is the OEM shadow. It is preserved, not rejected. */
    static boolean owned(Role role) {
        return role == Role.SINGLE || role == Role.BODY;
    }

    static boolean matches(Object canvas, Object actualCanvas, Paint paint, Paint actualPaint) {
        return canvas == actualCanvas && paint == actualPaint;
    }

    /**
     * The primitive that draws the body inside NonePaddingTextView.onDraw: drawPath(U) in stroked
     * mode, otherwise drawText(text, 0, 0) on the widget Paint carrying the expected shader.
     */
    static boolean target(Object drawCanvas, Object canvas, Paint widgetPaint, Paint paint, Shader expected,
            boolean pathCall, boolean nativeStroked, Object pathArg, Path nativeOutline, float x, float y) {
        if (!matches(drawCanvas, canvas, widgetPaint, paint) || paint.getShader() != expected) return false;
        if (pathCall != nativeStroked) return false;
        return pathCall ? pathArg == nativeOutline : x == 0f && y == 0f;
    }

    static String paintRejection(Paint paint, boolean path, Shader expected) {
        if (paint.getShader() != expected) return "existingShader";
        if (paint.getAlpha() == 0) return "transparent";
        if (paint.getColorFilter() != null) return "colorFilter";
        Paint.Style style = paint.getStyle();
        if (style != Paint.Style.FILL && !(path && style == Paint.Style.FILL_AND_STROKE)) return "paintStyle";
        return null;
    }

    /** Native shader-free paint. Kept for the existing single-pass callers. */
    static String paintRejection(Paint paint, boolean path) {
        return paintRejection(paint, path, null);
    }

    /**
     * Copy for the material. A shadow layer on the single pass would be tinted by the replacement
     * shader (hwui copies the shader into the looper paint), so the body copy drops it; the caller
     * then draws the untouched native primitive first, exactly like the OEM shadow pass.
     */
    static Paint withShader(Paint nativePaint, Shader shader) {
        return withShader(nativePaint, shader, false);
    }

    /** {@code opaque}: the material replaces the Samsung blur, so the blur's alpha 127 is not inherited. */
    static Paint withShader(Paint nativePaint, Shader shader, boolean opaque) {
        Paint replacement = new Paint(nativePaint);
        replacement.setShader(shader);
        if (shadowLayer(replacement)) replacement.clearShadowLayer();
        if (opaque) replacement.setAlpha(255);
        return replacement;
    }

    /**
     * The glyph's own coverage for the shadow-only clip: the stroked/path primitive's outline, or
     * the text outline at the primitive's origin with the primitive's paint.
     */
    static Path coverage(Paint paint, boolean pathCall, Object pathArg, String text, float x, float y) {
        if (pathCall) return pathArg instanceof Path p ? p : null;
        if (text == null || text.isEmpty()) return null;
        Path out = new Path();
        paint.getTextPath(text, 0, text.length(), x, y, out);
        return out.isEmpty() ? null : out;
    }

    /** Native primitive with the glyph interior clipped out: shadow outside the glyph only. */
    static void drawShadowOnly(Canvas canvas, Path coverage, Runnable nativeDraw) {
        int save = canvas.save();
        try {
            if (coverage != null) canvas.clipOutPath(coverage);
            nativeDraw.run();
        } finally {
            canvas.restoreToCount(save);
        }
    }

    /** Diagnostic fill: visibly distinct from any OEM palette, in the glyph's baseline space. */
    static Shader diagnosticFill(float textSize) {
        return new android.graphics.LinearGradient(0, -textSize, 0, 0, FILL_TOP, FILL_BOTTOM,
                Shader.TileMode.CLAMP);
    }

    /** Saturated magenta: outside every Samsung palette and adaptive wallpaper colour. */
    static final int FILL_TOP = 0xffff00e6;
    static final int FILL_BOTTOM = 0xffc800ff;

    static boolean needsNativeShadowPass(Paint nativePaint) {
        return shadowLayer(nativePaint);
    }

    /** Paint.setShadowLayer with a zero radius removes the layer, so the radius is the state. */
    static boolean shadowLayer(Paint paint) {
        return paint.getShadowLayerRadius() > 0f;
    }

    private GlyphFill() {}
}
