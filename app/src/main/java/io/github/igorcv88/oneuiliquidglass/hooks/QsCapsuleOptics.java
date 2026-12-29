package io.github.igorcv88.oneuiliquidglass.hooks;

import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RuntimeShader;
import java.util.Map;
import java.util.WeakHashMap;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.GlassSpec;
import io.github.igorcv88.oneuiliquidglass.glass.LiquidGlassShader;
import io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver;
import io.github.igorcv88.oneuiliquidglass.glass.QsCentralChroma;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;

/**
 * The notifications' glass optics on the Quick Settings capsules. The cards over a live blur draw
 * {@link LiquidGlassShader#SOURCE} in its live model: a contour bright on the side facing the light
 * and nearly gone opposite, a Fresnel lift that grows toward the outline, a specular glint where
 * the outline faces the light, and a soft absorption ring inside the far side (the slab's
 * thickness). Unlike notification cards, the opposed internal reflection is disabled here: it
 * formed a conspicuous second arc at the bottom-right of every QS pill. The same program, with
 * the same GlassSpec and the shade's tuning, is drawn here inside each glass
 * container between the native background and the content where the drawContent boundary is
 * available. Without that boundary it is drawn after the node, clipped to the inner bevel ring
 * so it cannot wash over the content in the middle of the capsule, in the inner box
 * Samsung pads by its outline: Compose-drawn, so it fades with the controls (a slider drag) and
 * needs no compositor. Over a light scene the light style applies, as on light notification glass:
 * a bright bent contour and a stronger thickness shadow. One shader per node (uniforms are
 * snapshotted per draw). A shader that cannot be built leaves the uniform rim (QS_OPTICS_FAILED).
 *
 * <p>For the central grid container (whose SF Profile 3 region is suppressed by PR #252), an
 * optional {@link QsCentralChroma} route selects {@link LiquidGlassShader#HDR_EDGE_SOURCE} in
 * Display P3 SDR (exposure 1.0) and HDR (linear-light exposure via {@link LiquidGlassShader#hdrEdgeGain}),
 * preserving bit-identical {@link LiquidGlassShader#SOURCE} mode 0 in sRGB SDR and on all other
 * QS surfaces.</p>
 */
public final class QsCapsuleOptics {
    private static volatile boolean broken;
    private static volatile boolean hdrProgramFailed;
    /** Runs once, on the main thread, when the optics stop: the full rim comes back. */
    private volatile Runnable failed = () -> {};
    void onFailure(Runnable r) { failed = r == null ? () -> {} : r; }
    private final GlassSpec spec = new GlassSpec();
    private final Map<Object, ShaderState> paints = new WeakHashMap<>();

    private final Map<Object, ShaderState> diagnosticPaints = new WeakHashMap<>();

    static String diagnosticSource(int mode) {
        String source = LiquidGlassShader.SOURCE;
        if (mode == QsLayerIsolation.AGSL_LEGACY) {
            // Optics 25 SOURCE differs only by the unlocked-shade uniforms and this branch.
            String branch = "    if (brightShade > 0.0) {\n";
            int start = source.indexOf(branch);
            int end = start < 0 ? -1 : source.indexOf("\n    }\n", start);
            if (end < 0) throw new IllegalStateException("Missing Optics 25 comparison anchor");
            return (source.substring(0, start) + source.substring(end + 7))
                    .replace("uniform float brightShade;\n", "")
                    .replace("uniform float3 brightShadeUnder;\n", "");
        }
        if (mode != QsLayerIsolation.AGSL_PROOF) return source;
        return source.replace("half4 main(float2 coord)", "half4 qsMaterial(float2 coord)") + """
                half4 main(float2 coord) {
                    half4 material = qsMaterial(coord);
                    float2 p = coord - origin - size * 0.5;
                    float depth = field(p, size * 0.5);
                    if (depth < -3.0 && depth > -10.0 && abs(p.x) < size.x * 0.2)
                        return half4(0.95, 0.0, 0.8, 1.0);
                    return material;
                }
                """;
    }

    private static final class ShaderState {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RuntimeShader sourceShader;
        RuntimeShader hdrShader;
        Tuning tuning;
        float width, height, radius, density, lightGain, hairGain;
        boolean light, media;
        QsCentralChroma lastChroma;
        boolean usedHdrProgram;

        final int diagnostic;
        ShaderState(int diagnostic) {
            this.diagnostic = diagnostic;
            this.sourceShader = diagnostic == 0 ? new RuntimeShader(LiquidGlassShader.SOURCE)
                    : new RuntimeShader(diagnosticSource(diagnostic));
            paint.setShader(sourceShader);
        }

        private RuntimeShader ensureHdrShader() {
            if (hdrProgramFailed) return null;
            if (hdrShader != null) return hdrShader;
            try {
                hdrShader = new RuntimeShader(LiquidGlassShader.HDR_EDGE_SOURCE);
                return hdrShader;
            } catch (RuntimeException | LinkageError e) {
                hdrProgramFailed = true;
                Probe.error("QS_CENTRAL_HDR_SHADER_FAILED", e);
                return null;
            }
        }

        void apply(GlassSpec spec, Tuning next, float w, float h, float r, float d,
                boolean lit, boolean artwork, float gain, float hair, QsCentralChroma chroma) {
            boolean wantProgram = diagnostic == 0 && chroma != null && chroma.edge.program();
            RuntimeShader activeHdr = wantProgram ? ensureHdrShader() : null;
            boolean useHdr = activeHdr != null;
            QsCentralChroma effectiveChroma = chroma;
            if (wantProgram && !useHdr) {
                // HDR_EDGE_SOURCE failed to compile: fall back to SOURCE with MaterialResolver SDR route.
                effectiveChroma = QsCentralChroma.resolve(next.edgePremulMode, chroma.p3Compat,
                        chroma.colorMode, chroma.displayHdrRatio,
                        chroma.measuredUnder ? new float[]{chroma.underR, chroma.underG, chroma.underB} : null,
                        0, false);
            }
            boolean sameChroma = effectiveChroma == null
                    ? lastChroma == null
                    : effectiveChroma.sameRenderingAs(lastChroma);
            if (diagnostic != QsLayerIsolation.AGSL_LEGACY && tuning == next && width == w && height == h
                    && radius == r && density == d && light == lit && media == artwork
                    && lightGain == gain && hairGain == hair && sameChroma && usedHdrProgram == useHdr) {
                return;
            }
            RuntimeShader shader = useHdr ? activeHdr : sourceShader;
            paint.setShader(shader);
            uniforms(shader, spec, next, w, h, r, d, lit, artwork, gain);
            if (hair != 1f) shader.setFloatUniform("hairGain", hair);
            if (diagnostic == 0) {
                if (useHdr) {
                    paint.setBlendMode(BlendMode.SRC_OVER);
                    shader.setFloatUniform("hdrLightGain", effectiveChroma.programGain);
                    shader.setFloatUniform("bodyLight", 0f, 0f, 0f);
                    shader.setFloatUniform("bodyUnder", effectiveChroma.underR, effectiveChroma.underG, effectiveChroma.underB);
                } else if (effectiveChroma != null) {
                    MaterialResolver.Edge route = effectiveChroma.edge;
                    paint.setBlendMode(route.plus ? BlendMode.PLUS : BlendMode.SRC_OVER);
                    shader.setFloatUniform("edgePremulSafe", route.premulSafe ? 1f : 0f);
                    shader.setFloatUniform("edgeBrightness", route.brightness);
                    shader.setFloatUniform("brightShade", 0f);
                    shader.setFloatUniform("brightShadeUnder", 0f, 0f, 0f);
                    shader.setFloatUniform("bodyLight", 0f, 0f, 0f);
                    shader.setFloatUniform("bodyUnder", effectiveChroma.underR, effectiveChroma.underG, effectiveChroma.underB);
                } else {
                    paint.setBlendMode(BlendMode.SRC_OVER);
                }
            }
            tuning = next;
            width = w;
            height = h;
            radius = r;
            density = d;
            light = lit;
            media = artwork;
            lightGain = gain;
            hairGain = hair;
            lastChroma = effectiveChroma;
            usedHdrProgram = useHdr;
        }
    }


    /** Whether the optics draw (otherwise the Compose rim alone marks the capsule). */
    static boolean available() { return !broken; }

    /** Whether the shared premultiplied HDR_EDGE_SOURCE program is available on this device. */
    static boolean hdrProgramAvailable() { return !hdrProgramFailed; }

    /**
     * {@code w x h}: the inner box (px), {@code radius} its corner radius, {@code light}: the
     * backdrop is a light scene. Main/render thread of the draw; never throws.
     */
    public boolean draw(Object node, Canvas canvas, float x, float y, float w, float h, float radius, float density, boolean light) {
        return draw(node, canvas, x, y, w, h, radius, density, light, false);
    }

    /**
     * If the Compose drawContent boundary is absent/inlined, the only reliable visible fallback is
     * after BackgroundNode.draw. Clip that overlay to the inside bevel: never cover the labels or
     * artwork in the capsule centre with a late shader draw.
     */
    boolean draw(Object node, Canvas canvas, float x, float y, float w, float h, float radius,
            float density, boolean light, boolean rimOnlyOverlay) {
        return draw(node, canvas, x, y, w, h, radius, density, light, rimOnlyOverlay, false);
    }

    /** Media receives a narrow, subdued perimeter immediately adjacent to the native artwork. */
    boolean draw(Object node, Canvas canvas, float x, float y, float w, float h, float radius,
            float density, boolean light, boolean rimOnlyOverlay, boolean media) {
        return draw(node, canvas, x, y, w, h, radius, density, light, rimOnlyOverlay, media, 1f);
    }

    boolean draw(Object node, Canvas canvas, float x, float y, float w, float h, float radius,
            float density, boolean light, boolean rimOnlyOverlay, boolean media, float lightGain) {
        return draw(node, canvas, x, y, w, h, radius, density, light, rimOnlyOverlay, media, lightGain, 1f);
    }

    boolean draw(Object node, Canvas canvas, float x, float y, float w, float h, float radius,
            float density, boolean light, boolean rimOnlyOverlay, boolean media, float lightGain, float hairGain) {
        return draw(node, canvas, x, y, w, h, radius, density, light, rimOnlyOverlay, media, lightGain, hairGain, 0);
    }

    boolean draw(Object node, Canvas canvas, float x, float y, float w, float h, float radius,
            float density, boolean light, boolean rimOnlyOverlay, boolean media, float lightGain,
            float hairGain, int diagnostic) {
        return draw(node, canvas, x, y, w, h, radius, density, light, rimOnlyOverlay, media,
                lightGain, hairGain, diagnostic, null);
    }

    boolean draw(Object node, Canvas canvas, float x, float y, float w, float h, float radius,
            float density, boolean light, boolean rimOnlyOverlay, boolean media, float lightGain,
            float hairGain, int diagnostic, QsCentralChroma chroma) {
        if (broken || !canvas.isHardwareAccelerated() || !(w > 2f) || !(h > 2f)) return false;
        try {
            ShaderState state;
            synchronized (paints) {
                if (diagnostic == 0) {
                    state = paints.computeIfAbsent(node, unused -> new ShaderState(0));
                } else {
                    state = diagnosticPaints.get(node);
                    if (state == null || state.diagnostic != diagnostic) {
                        state = new ShaderState(diagnostic);
                        diagnosticPaints.put(node, state);
                    }
                }
            }
            state.apply(spec, Tuning.get(), w, h, radius, density, light, media, lightGain, hairGain, chroma);
            int save = canvas.save();
            try {
                canvas.translate(x, y);
                if (rimOnlyOverlay) {
                    float band = overlayBand(w, h, density, media ? 3f : spec.rimDp);
                    if (!(band > 0f) || !(w > 2f * band) || !(h > 2f * band)) return false;
                    Path centre = new Path();
                    centre.addRoundRect(band, band, w - band, h - band,
                            Math.max(0f, radius - band), Math.max(0f, radius - band), Path.Direction.CW);
                    canvas.clipOutPath(centre);
                }
                canvas.drawRect(0f, 0f, w, h, state.paint);
            }
            finally { canvas.restoreToCount(save); }
            return true;
        } catch (RuntimeException | LinkageError e) {
            if (diagnostic == 0) fail("shader", e);
            else Probe.error("QS_DIAGNOSTIC_SHADER_FAILED", e);
            return false;
        }
    }

    /** Leave at least half the short axis clear while showing the whole lit bevel near the rim. */
    static float overlayBand(float w, float h, float density, float rimDp) {
        if (!Float.isFinite(w) || !Float.isFinite(h) || !Float.isFinite(density)
                || !Float.isFinite(rimDp) || w <= 0f || h <= 0f || density <= 0f || rimDp <= 0f)
            return 0f;
        return Math.min(GlassSpec.bevelPx(rimDp, density, w, h), Math.min(w, h) * 0.24f);
    }

    /**
     * Stops the optics for this process (any capsule) and hands the outline back: the attenuated
     * rim brushes are dropped and the containers recomposed by {@link #failed}.
     */
    void fail(String step, Throwable e) {
        if (broken) return;
        broken = true;
        Probe.error("QS_OPTICS_FAILED", step, e);
        Runnable r = failed;
        try {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                try { r.run(); } catch (RuntimeException | LinkageError ex) { Probe.error("QS_OPTICS_RESTORE_FAILED", ex); }
            });
        } catch (RuntimeException | LinkageError ex) { Probe.error("QS_OPTICS_RESTORE_FAILED", ex); }
    }

    /** The live edge model's uniforms, as GlassDrawable sets them for a shade card. */
    static void uniforms(RuntimeShader s, GlassSpec spec, Tuning t, float w, float h, float radius, float density, boolean light) {
        uniforms(s, spec, t, w, h, radius, density, light, false);
    }

    static void uniforms(RuntimeShader s, GlassSpec spec, Tuning t, float w, float h, float radius,
            float density, boolean light, boolean media) {
        uniforms(s, spec, t, w, h, radius, density, light, media, 1f);
    }

    static void uniforms(RuntimeShader s, GlassSpec spec, Tuning t, float w, float h, float radius,
            float density, boolean light, boolean media, float lightGain) {
        float illumination = light ? Math.max(0f, Math.min(2f, lightGain)) : 1f;
        float r = Math.max(0f, Math.min(radius, Math.min(w, h) / 2f));
        s.setFloatUniform("size", w, h);
        s.setFloatUniform("origin", 0f, 0f);
        s.setFloatUniform("corners", r, r, r, r);
        s.setFloatUniform("smoothExtent", 0f, 0f, 0f, 0f);
        s.setFloatUniform("smoothExponent", 2f, 2f, 2f, 2f);
        s.setFloatUniform("bevel", GlassSpec.bevelPx(media ? 3f : spec.rimDp, density, w, h));
        s.setFloatUniform("hair", GlassSpec.hairPx(spec.hairDp, density));
        s.setFloatUniform("fringe", spec.fringe);
        s.setFloatUniform("light", spec.lightX, spec.lightY);
        s.setFloatUniform("specular", spec.specular * (media ? .65f : 1f) * illumination);
        s.setFloatUniform("shadow", spec.innerShadow * (light ? t.lightEdge : 1f));
        s.setFloatUniform("hairGain", 1f);
        // This shader is shared with notifications; QS/Media must keep the neutral outer-line gain.
        s.setFloatUniform("notificationLineGain", 1f);
        s.setFloatUniform("notificationLineBase", 0f);
        s.setFloatUniform("edgeLineOuter", 0f);
        s.setFloatUniform("diffuseGain", 0f);
        s.setFloatUniform("diffuseReach", 16f);
        s.setFloatUniform("decor", t.liveOptics);
        s.setFloatUniform("live", 1f);
        s.setFloatUniform("sheen", media ? 0f : t.liveSheen);
        // Independent from notification cards: a second bright spot at top-left was visually
        // stacked over the compositor/AGSL optical rim. Default 0 keeps a single lit contour.
        s.setFloatUniform("glintGain", media ? 0f : t.qsGlint);
        // Lower-right opposed highlight is the visible second arc on QS capsules; notification
        // cards keep innerGain=1 in GlassDrawable. Fresnel and the actual lit rim remain.
        s.setFloatUniform("innerGain", 0f);
        // Fixed directional light wraps around QS corners; does not alter SF backdrop light.
        s.setFloatUniform("qsDirectionalWrap", 1f);
        s.setFloatUniform("rimGain", (media ? .55f : 1f) * illumination);
        s.setFloatUniform("outline", light ? t.lightOutline * (media ? .5f : 1f) * illumination : 0f);
    }

    String diagnosticUniforms(float w, float h, float radius, float density, boolean light, float gain) {
        Tuning t = Tuning.get();
        float illumination = light ? Math.max(0f, Math.min(2f, gain)) : 1f;
        return "agslSize=" + w + "x" + h + " corners=" + radius
                + " bevel=" + GlassSpec.bevelPx(spec.rimDp, density, w, h)
                + " hair=" + GlassSpec.hairPx(spec.hairDp, density) + " hairGain=1.0"
                + " sceneGain=" + gain + " rimGain=" + illumination
                + " specular=" + spec.specular * illumination
                + " shadow=" + spec.innerShadow * (light ? t.lightEdge : 1f)
                + " sheen=" + t.liveSheen + " glint=" + t.qsGlint
                + " outline=" + (light ? t.lightOutline * illumination : 0f)
                + " decor=" + t.liveOptics + " directionalWrap=1.0 diffuseGain=0.0";
    }

    void clear() { synchronized (paints) { paints.clear(); diagnosticPaints.clear(); } }
}
