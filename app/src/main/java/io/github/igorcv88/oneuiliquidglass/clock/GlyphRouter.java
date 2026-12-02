package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;

/**
 * Per-thread transaction for one digit widget draw. Hooks call it at the OEM widget entry, the
 * NonePaddingTextView.onDraw boundaries and the recorder primitive; the regression fixture calls
 * it at the same points, so the decision code is exercised without the device.
 */
final class GlyphRouter {
    interface Material {
        /** Returns the shader for the target body, or null to keep the native body. */
        Shader prepare(Pass pass, Paint nativePaint, Path outline) throws ReflectiveOperationException;
    }

    interface NativeCall {
        /** Draws the untouched native primitive with its original arguments. */
        void draw() throws Throwable;
    }

    static final class Pass {
        final Object view;
        final Object canvas;
        final Paint widgetPaint;
        final GlyphFill.Role role;
        final Shader expected;
        final int mode;
        final Pass previous;
        boolean reached;
        boolean replaced;
        boolean nativeShadowDrawn;
        /** Glass over the Samsung clock blur: the body copy is drawn opaque. */
        boolean opaque;
        /**
         * OEM shadow pass (A) of a slot whose body is glass: the native primitive keeps its shadow
         * but is clipped out of the glyph, so no solid body stays under the material.
         */
        boolean shadowOnly;
        String primitive;
        String outcome;
        /** Caller-owned transaction state, e.g. the hook's trace context. */
        Object tag;

        Pass(Object view, Object canvas, Paint widgetPaint, GlyphFill.Role role, Shader expected, int mode,
                Pass previous) {
            this.view = view;
            this.canvas = canvas;
            this.widgetPaint = widgetPaint;
            this.role = role;
            this.expected = expected;
            this.mode = mode;
            this.previous = previous;
        }
    }

    private final ThreadLocal<GlyphFill.Scope> scope = new ThreadLocal<>();
    private final ThreadLocal<Pass> current = new ThreadLocal<>();

    /** ClockNonePaddingTextView.onDraw entry: remembers the OEM shader before pass A removes it. */
    GlyphFill.Scope enterWidget(Object view, Paint paint) {
        GlyphFill.Scope previous = scope.get();
        scope.set(new GlyphFill.Scope(view, paint.getShader(), previous));
        return previous;
    }

    void exitWidget(GlyphFill.Scope previous) {
        if (previous == null) scope.remove();
        else scope.set(previous);
    }

    GlyphFill.Role role(Object view, Paint paint) {
        return GlyphFill.role(scope.get(), view, paint.getShader(), GlyphFill.shadowLayer(paint));
    }

    /** NonePaddingTextView.onDraw entry. A mode of 0 records the pass without touching it. */
    Pass begin(Object view, Object canvas, Paint widgetPaint, GlyphFill.Role role, int mode) {
        GlyphFill.Scope captured = scope.get();
        Shader expected = role == GlyphFill.Role.BODY ? GlyphFill.expectedShader(role, captured) : null;
        int effective = GlyphFill.owned(role) ? mode : 0;
        Pass pass = new Pass(view, canvas, widgetPaint, role, expected, effective, current.get());
        current.set(pass);
        return pass;
    }

    void end(Pass pass) {
        if (current.get() != pass) return;
        if (pass.previous == null) current.remove();
        else current.set(pass.previous);
    }

    Pass active() {
        return current.get();
    }

    /**
     * Recorder primitive. Returns the replacement Paint for the single target body primitive, or
     * null when the call is outside the transaction and must run unchanged.
     */
    Paint primitive(Object canvas, Paint paint, boolean pathCall, Object pathArg, float x, float y,
            boolean nativeStroked, Path nativeOutline, Material material, NativeCall nativeShadow)
            throws ReflectiveOperationException {
        Pass pass = current.get();
        if (pass == null || pass.mode == 0 || pass.reached) return null;
        if (!GlyphFill.target(pass.canvas, canvas, pass.widgetPaint, paint, pass.expected, pathCall,
                nativeStroked, pathArg, nativeOutline, x, y)) return null;
        pass.reached = true;
        pass.primitive = pathCall ? "path" : "text";
        String rejection = GlyphFill.paintRejection(paint, pathCall, pass.expected);
        if (rejection != null) {
            pass.outcome = rejection;
            return null;
        }
        Shader shader = material.prepare(pass, paint, pathCall ? (Path) pathArg : null);
        if (shader == null) return null;
        if (GlyphFill.needsNativeShadowPass(paint)) {
            try {
                nativeShadow.draw();
            } catch (Throwable t) {
                // The native primitive still runs unchanged after this return.
                pass.outcome = "nativeShadow";
                return null;
            }
            pass.nativeShadowDrawn = true;
        }
        pass.replaced = true;
        pass.outcome = "shader";
        return GlyphFill.withShader(paint, shader, pass.opaque);
    }
}
