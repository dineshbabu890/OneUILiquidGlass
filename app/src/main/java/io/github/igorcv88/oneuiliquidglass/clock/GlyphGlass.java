package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;

/**
 * Liquid glass over the OEM glyph. The OEM draw supplies coverage and antialiasing; this shader
 * supplies what is seen through it.
 *
 * <p>Optics adapted from the module's {@code LiquidGlassShader.REFRACT_SOURCE} to a glyph field:
 * the outline is a quarter-circle bevel whose width follows the glyph's own stroke (median ridge of
 * the distance field), the backdrop (already blurred once over the whole wallpaper, so body, bevel
 * and periphery share one field) is displaced by the Snell shift of that bevel along the local
 * inward normal, with a small per-channel dispersion. Light comes from the screen's upper left in
 * screen space, so it stays put when a vertical clock rotates its glyphs: a lit rim and Fresnel lift
 * on the facing side, a faint cool rim and thickness shadow opposite, scaled by the transmitted
 * luminance so dark and light wallpapers both read.</p>
 */
final class GlyphGlass {
    /**
     * Material profile. The refraction amplitude (local pixels at the bevel's steepest point) is
     * independent of the bevel width, and the specular rim has its own width: a wide bevel no longer
     * implies a tall, tube-like body.
     */
    record Profile(String name, float bevelRatio, float bevelMin, float bevelMax, float amplitude, float rimWidth,
            float rim, float cool, float fresnel, float shade, float saturation, float blurSigma, float lift,
            float ior, float dispersion, float lightAngle, float adapt, float inner, float intensity, float sheen) {
        /** Calibration variant: the optical terms of the board, everything else at the defaults. */
        static Profile variant(String name, float bevelRatio, float bevelMin, float bevelMax, float amplitude,
                float rimWidth, float rim, float cool, float fresnel, float shade, float saturation, float blurSigma,
                float lift) {
            return new Profile(name, bevelRatio, bevelMin, bevelMax, amplitude, rimWidth, rim, cool, fresnel, shade,
                    saturation, blurSigma, lift, 1.5f, .06f, 236f, .30f, .22f, 1f, 0f);
        }

        /** The owner's parameters (ClockSettings keys), each falling back to its default. */
        static Profile of(java.util.Map<String, Double> v) {
            return new Profile("owner", f(v, io.github.igorcv88.oneuiliquidglass.config.ClockSettings.BEVEL_RATIO),
                    f(v, "clock.bevel.min"), f(v, "clock.bevel.max"), f(v, "clock.refract.amplitude"),
                    f(v, "clock.rim.width"), f(v, "clock.rim.key"), f(v, "clock.rim.back"), f(v, "clock.rim.fresnel"),
                    f(v, "clock.body.shade"), f(v, "clock.body.saturation"), f(v, "clock.body.blur"),
                    f(v, "clock.body.lift"), f(v, "clock.refract.ior"), f(v, "clock.refract.dispersion"),
                    f(v, "clock.light.angle"), f(v, "clock.light.adapt"), f(v, "clock.rim.inner"),
                    f(v, "clock.light.intensity"), f(v, "clock.body.sheen"));
        }

        private static float f(java.util.Map<String, Double> v, String key) {
            Double d = v.get(key);
            return d == null ? (float) io.github.igorcv88.oneuiliquidglass.config.ClockSettings.param(key).def()
                    : d.floatValue();
        }
    }

    /**
     * Clock profile, eighth round: a flat slab with a narrow bevel, clean transmission and a thin
     * rim (variant "B" of docs/clock/renders/round8). Values are calibration results on host
     * renders, not Apple constants.
     */
    static final Profile CLOCK = Profile.of(java.util.Map.of());
    /** Calibration variants rendered against CLOCK on identical backgrounds (round 8 boards). */
    static final Profile VARIANT_A = Profile.variant("flat-a", .25f, 1.2f, 10f, 4f, 1.4f, .22f, .12f, .03f, .02f,
            1.03f, 1.5f, .04f);
    /** Selected default (round 12, variant "d" of docs/clock/renders/round12): the owner profile. */
    static final Profile VARIANT_B = CLOCK;
    static final Profile VARIANT_C = Profile.variant("flat-c", .40f, 1.2f, 14f, 7f, 2.0f, .35f, .20f, .06f, .05f,
            1.05f, 3.0f, .10f);
    static final float BEVEL_RATIO = CLOCK.bevelRatio(), BEVEL_MIN = CLOCK.bevelMin(), BEVEL_MAX = CLOCK.bevelMax();
    /** Refraction amplitude in local pixels (decoupled from the bevel width). */
    static final float REFRACTION_GAIN = CLOCK.amplitude();
    static final float IOR = CLOCK.ior();
    static final float DISPERSION = CLOCK.dispersion();
    private static final String SOURCE = """
            uniform shader backdrop;
            uniform shader contour;
            uniform shader thickness;
            uniform float2 origin;
            uniform float rasterScale;
            uniform float range;
            uniform float2 axisX;
            uniform float2 axisY;
            uniform float2 screenOrigin;
            uniform float2 surfaceOrigin;
            uniform float2 wallpaperScale;
            uniform float bevelRatio;
            uniform float bevelMin;
            uniform float bevelMax;
            uniform float gain;
            uniform float shapeNorm;
            uniform float foldLimit;
            uniform float ior;
            uniform float dispersion;
            uniform float lit;
            uniform float rimWidth;
            uniform float4 weights;   // rim, cool, fresnel, shade
            uniform float saturation;
            uniform float lift;
            uniform float2 lightDir;
            uniform float adaptRange;
            uniform float innerLine;
            uniform float rimOnly;
            uniform float4 dim;
            uniform float2 boxOrigin;
            uniform float2 boxSize;
            uniform float sheen;
            uniform float edgeForm;  // +1 convex (pillow), -1 lip and step down (round 16c)

            float shiftAt(float depth, float b) {
                if (depth >= b || b <= 0.0) return 0.0;
                float u = 1.0 - depth / b;
                float s = sqrt(max(1.0 - u * u, 0.0004));
                float t1 = atan(u / s);
                float t2 = asin(clamp(sin(t1) / ior, -1.0, 1.0));
                return b * s * tan(t1 - t2);
            }

            half3 sampleScreen(float2 screen) {
                return backdrop.eval((screen - surfaceOrigin) * wallpaperScale).rgb;
            }

            // Local (glyph) normal -> display normal through the inverse transpose of the glyph
            // matrix J = [axisX axisY]; the returned length k converts local distances along that
            // normal to display distances (d_display = d_local / k). Exact for any affine matrix,
            // including non-uniform scale, rotation and shear.
            float2 displayNormal(float2 n, out float k) {
                float det = axisX.x * axisY.y - axisY.x * axisX.y;
                float2 t = float2(axisY.y * n.x - axisX.y * n.y, -axisY.x * n.x + axisX.x * n.y) / det;
                k = length(t);
                return k > 0.00001 ? t / k : float2(0.0);
            }

            half3 transmittedTone(half3 energy, float frost, float smoke) {
                half3 color = fromLinearSrgb(clamp(energy, 0.0, 1.0));
                color = pow(color, half3(1.0 / (1.0 + 2.0 * frost)));
                return mix(color, half3(1.0), half(0.12 * frost)) * half(smoke);
            }

            half4 main(float2 p) {
                float2 uv = (p - origin) * rasterScale;
                half4 field = contour.eval(uv);
                float depthLocal = float(field.r) * float(field.r) * range / rasterScale;  // sqrt-encoded
                float halfLocal = float(thickness.eval(uv).r) * range / rasterScale;
                float2 inward = float2(field.g, field.b) * 2.0 - 1.0;
                float nl = length(inward);
                inward = nl > 0.05 ? inward / nl : float2(0.0);
                // Everything optical is in display pixels: the field is converted along its own normal,
                // so a scaled, stretched or sheared glyph keeps the same rim, bevel and displacement.
                float k = 1.0;
                float2 inwardD = nl > 0.05 ? displayNormal(inward, k) : float2(0.0);
                float toDisplay = k > 0.00001 ? 1.0 / k : 1.0;
                float depth = depthLocal * toDisplay;
                // Bevel from the profile; when the set amplitude needs a wider bevel to stay fold-free,
                // the bevel widens up to 95% of the half-stroke (round 12: above 100% the basic
                // Refraction control used to saturate on the fold cap and change nothing).
                float halfD = halfLocal * toDisplay;
                float b = max(clamp(halfD * bevelRatio, bevelMin, bevelMax), min(gain / foldLimit, halfD * 0.95));
                float2 P = screenOrigin + axisX * p.x + axisY * p.y;
                // Lighting normal (low-pass) in display space.
                half4 lt = thickness.eval(uv);
                float2 sm = float2(lt.g, lt.b) * 2.0 - 1.0;
                float sml = length(sm);
                sm = sml > 0.05 ? sm / sml : inward;
                float kk = 1.0;
                float2 outward = -displayNormal(sm, kk);
                float facing = dot(outward, lightDir);
                float band = 1.0 - smoothstep(0.0, max(b, 1.0), depth);
                // Specular rim: its own narrow width, independent of the refracting bevel; a flat top
                // over the first ~0.6 width so every contour pixel reaches it (crisp, unaliased line).
                // R21 (157670/157673: bright rims, abrupt dark lines): a thinner rim with a softer
                // falloff; the refracting bevel is unchanged.
                float edge = 1.0 - smoothstep(0.35 * rimWidth, 1.25 * rimWidth, depth);
                float key = smoothstep(-0.35, 1.0, facing);
                float back = smoothstep(-0.35, 1.0, -facing);
                if (rimOnly > 0.5) {
                    // Route B: Samsung's path blur is the body; only the light of the profile is
                    // drawn, premultiplied (no refraction, no fill, no backdrop sample).
                    float light = (key * key * edge * weights.x + back * edge * weights.y + edge * edge * weights.z) * lit;
                    float shadeA = back * band * (1.0 - band) * 0.04 * weights.w * lit;
                    // Route B: a faint milky body only (the glass lift is a gamma frost since round 16).
                    float veil = 0.4 * lift * lit;
                    float a = clamp(light + shadeA + veil, 0.0, 1.0) * (1.0 - dim.a);
                    return half4(half3(clamp(light + veil, 0.0, 1.0) * (1.0 - dim.a)), half(a));
                }
                // Round 15d: a rounded cross-section over the bevel (parabolic height), not a Snell
                // spike at the edge. The displacement (1 - u)^2 goes to zero at the end of the bevel
                // with zero slope, so the two sides of a stroke meet without a crease and the stroke
                // magnifies its backdrop like a cylindrical lens. Fold guard: the sample point moves
                // monotonically while amp < b / 2 (2 amp / b is the slope at the edge).
                float uB = clamp(depth / max(b, 0.0001), 0.0, 1.0);
                float amp = min(gain, foldLimit * b);
                float s = amp * (1.0 - uB) * (1.0 - uB);
                // Round 16c: a lip and a step down into the flat face. The step's wall leans inward, so it
                // refracts what lies just outside the figure (a neighbouring shape's colour shows on
                // the edge, as in the reference) instead of pulling the inside outward like a bulge.
                s *= edgeForm;
                half3 c = half3(sampleScreen(P + inwardD * (s * (1.0 - dispersion))).r,
                                sampleScreen(P + inwardD * s).g,
                                sampleScreen(P + inwardD * (s * (1.0 + dispersion))).b);
                if (lit <= 0.0) return half4(mix(c, half3(dim.rgb), half(dim.a)), 1.0);
                half3 linear = toLinearSrgb(c);
                float luma = dot(float3(linear), float3(0.2126, 0.7152, 0.0722));
                // Local adaptation from a fixed, normal-independent display footprint: the backdrop is
                // already blurred, so this is a continuous low-frequency luminance.
                // Round 16b: a wider footprint (was b + 6): next to a sharp backdrop edge the gradient
                // used to turn within a pixel or two, so the rim vanished and the relief flipped.
                float r = b + 24.0;
                float3 lum = float3(0.2126, 0.7152, 0.0722);
                float lpp = dot(float3(toLinearSrgb(sampleScreen(P + float2(r, r)))), lum);
                float lmp = dot(float3(toLinearSrgb(sampleScreen(P + float2(-r, r)))), lum);
                float lpm = dot(float3(toLinearSrgb(sampleScreen(P + float2(r, -r)))), lum);
                float lmm = dot(float3(toLinearSrgb(sampleScreen(P + float2(-r, -r)))), lum);
                float ambient = (lpp + lmp + lpm + lmm) * 0.25;
                float adapt = mix(1.0 + adaptRange, 1.0 - adaptRange, clamp(ambient, 0.0, 1.0));
                // Round 13: the light comes from the wallpaper, not from a fixed corner. The local
                // luminance gradient (same four samples) gives the direction of the brighter side;
                // its strength, relative to the local level, decides how directional the rim is. On
                // a uniform sky the gradient vanishes and the rim is one thin, even line all around
                // (key and back averaged); the profile angle only breaks ties on strong gradients.
                float2 grad = float2((lpp + lpm) - (lmp + lmm), (lpp + lmp) - (lpm + lmm)) * 0.5;
                float gl = length(grad);
                float directional = smoothstep(0.04, 0.25, gl / max(ambient, 0.05));
                float2 towardLight = gl > 0.00001 ? grad / gl : lightDir;
                float facingW = dot(outward, normalize(mix(lightDir * 0.25, towardLight, 0.8)));
                float keyW = smoothstep(-0.35, 1.0, facingW);
                float backW = smoothstep(-0.35, 1.0, -facingW);
                float even = 0.5 * (weights.x + weights.y) * edge;
                // A continuous floor: the rim narrows and widens with the light but never disappears.
                float rim = max(mix(even * 0.75, keyW * keyW * edge * weights.x, directional), 0.45 * even) * adapt;
                float cool = max(mix(even * 0.25, backW * edge * weights.y, directional), 0.15 * even) * adapt;
                float fresnel = edge * edge * weights.z;
                // Bevel relief (round 15): across the whole bevel, brighter on the side facing the
                // light and darker on the other, so the stroke reads as a rounded glass volume and not
                // as a transparent body inside a line (round-14 photo). The light is the wallpaper's
                // local gradient where there is one; on a uniform backdrop the profile angle, weaker.
                // Round 16b: the profile's light leads, the backdrop only bends it: one consistent
                // shading along a figure instead of bands that flip at every backdrop edge.
                float2 reliefDir = normalize(lightDir * (1.0 - 0.35 * directional) + towardLight * 0.35 * directional
                        + float2(0.00001));
                float facingR = dot(outward, reliefDir);
                // Slope of the rounded section: largest at the edge, zero at the end of the bevel, so
                // the shading crosses the middle of the stroke linearly (a lit cylinder), with no
                // band in the middle of the bevel (round-15 photo: two bright/dark bands per stroke).
                float reliefPeak = (1.0 - clamp(depth / max(b, 0.0001), 0.0, 1.0));
                // A step down shades inverted: the wall on the lit side faces away from the light.
                float relief = edgeForm * weights.w * (0.6 + 0.4 * directional) * reliefPeak * facingR;
                // The far side darkens at half the rate the lit side brightens: full-strength
                // darkening turned mid-grey strokes into chrome bands (owner's photo, round 15).
                relief = relief < 0.0 ? relief * 0.5 : relief;

                // Clean transmission: no additive veil (blacks stay black), a slight gain and saturation.
                half l = half(luma);
                linear = mix(half3(l), linear, half(1.0 + (saturation - 1.0) * lit));
                // Adaptive inner line just inside the rim: on a bright backdrop the glass edge reads by
                // a faint darker line (legibility on light wallpapers); it fades out on dark ones.
                // R21: kept apart from the rim and ramped in and out gradually (no dark line glued
                // to the highlight).
                float inner = smoothstep(1.0 * rimWidth, 2.2 * rimWidth, depth)
                        * (1.0 - smoothstep(2.2 * rimWidth, 4.0 * rimWidth, depth));
                float darken = inner * innerLine * ambient * ambient;
                // R24: positive relief and the additive specular terms share the same local
                // linear-light headroom. The earlier independent gains could clip together.
                // Keep the original body, negative relief and inner shading; only the excess
                // positive contribution gets a continuous shoulder. Below the knee the original
                // arithmetic is retained, including at the flat face and at low light intensity.
                float gainBody = 1.0 + 0.03 * lit;
                half3 body = linear * half(max(0.0, 1.0 + min(relief, 0.0) * lit - darken * lit) * gainBody);
                half3 shaded = linear * half(max(0.0, 1.0 + relief * lit - darken * lit) * gainBody);
                half3 specular = half3((rim + fresnel) * lit) * half3(1.0, 0.995, 0.985)
                        + half3(cool * lit) * half3(0.97, 0.985, 1.0);
                linear = shaded + specular;
                float3 base = float3(body);
                float3 positive = float3(linear) - base;
                float demand = max(0.0, max(positive.r, max(positive.g, positive.b)));
                if (demand > 0.00001) {
                    // The reference is the nondirectional rim plus locally transmitted light,
                    // not a terminal location or a brightness-only threshold.
                    float reference = max(0.12 * lit, (even * adapt + 0.5 * max(luma, ambient)) * lit);
                    float headroom = max(0.0, 1.0 - max(base.r, max(base.g, base.b)));
                    float limit = min(headroom, 2.0 * reference);
                    float knee = min(reference, 0.75 * limit);
                    if (demand > knee) {
                        float excess = demand - knee;
                        float span = max(limit - knee, 0.00001);
                        float compressed = knee + excess / (1.0 + excess / span);
                        linear = half3(base + positive * (compressed / demand));
                    }
                }
                // The frost curve can still amplify a highlight well below linear clipping.
                float bright = smoothstep(0.35, 0.9, ambient);
                float frost = lift * lit * (1.0 - 0.6 * bright);
                float smoke = 1.0 - adaptRange * 0.45 * bright * lit;
                half3 shown = transmittedTone(linear, frost, smoke);
                // The recessed bevel reverses the relief, so contours facing away from the light
                // can acquire a bright lip on top of the structural rim. Fit excess displayed
                // contrast against this fragment's transmitted body after the same frost curve.
                // Keep the incident-light rim, the body and the other bevel shapes as they were.
                float opposed = edgeForm < 0.0 ? smoothstep(0.1, 0.75, -facingR) * reliefPeak
                        * smoothstep(0.0, 0.5, relief * lit) : 0.0;
                if (opposed > 0.0 && demand > 0.00001) {
                    half3 bodyTone = transmittedTone(body, frost, smoke);
                    float3 difference = float3(shown) - float3(bodyTone);
                    float bodyY = clamp(dot(float3(bodyTone), lum), 0.0, 1.0);
                    float contrast = dot(difference, lum);
                    float knee = (0.14 + 0.12 * bodyY) * min(1.0, lit);
                    if (contrast > knee) {
                        float span = (0.13 + 0.06 * bodyY) * sqrt(lit);
                        float excess = contrast - knee;
                        float fitted = knee + excess / (1.0 + excess / span);
                        shown -= half3(difference * (opposed * (1.0 - fitted / contrast)));
                    }
                }
                // Distributed sheen (round 12): a soft reflection across the whole body, strongest on
                // the side facing the light, so the body reads as a lit glass volume and not only as
                // a lit contour. Glyph-relative, so it follows the figure at any height or position.
                float2 pn = clamp((p - boxOrigin) / max(boxSize, float2(1.0)), 0.0, 1.0) - 0.5;
                float toward = clamp(0.5 + dot(pn, lightDir) * 1.2, 0.0, 1.0);
                shown = mix(shown, half3(1.0), half(sheen * lit * toward * toward));
                // SystemUI scrims (notification dimming) sit between the wallpaper and the clock: the
                // backdrop is the undimmed wallpaper, so the same scrim is composited last.
                return half4(mix(shown, half3(dim.rgb), half(dim.a)), 1.0);
            }
            """;
    /**
     * Longest side of a glyph's distance raster, in texels. Round 13: 256 left a tall HEGT figure
     * (~1000 display px) at a quarter scale, a few texels of half-stroke and a stepped rim/bevel on
     * narrow strokes. 448 keeps a tall figure above ~0.45 texel per display pixel (bilinear field,
     * sub-pixel contour) for ~0.8 MB per glyph (two ARGB rasters), computed off the main thread.
     */
    /** +1: convex edge (round 15); -1: a lip and a step down into a flat face (round 16c). */
    static volatile float EDGE_FORM = -1f;

    static final int MAX_DIMENSION = 448;

    record Geometry(Bitmap distance, Bitmap thickness, float left, float top, float scale, float halfStroke) {
        /** Bevel in local (glyph) pixels. */
        float bevel() {
            return Math.max(BEVEL_MIN, Math.min(BEVEL_MAX, halfStroke * BEVEL_RATIO));
        }
    }

    /**
     * Glass with no contour: every pixel is deeper than any bevel, so there is no displacement and
     * no rim. Drawn while a new glyph's field is computed, so a changed digit stays glass (flat)
     * instead of switching to the solid native material; no other glyph's field is reused.
     */
    static Geometry flat() {
        Bitmap distance = Bitmap.createBitmap(new int[] {0xffff8080}, 1, 1, Bitmap.Config.ARGB_8888);
        Bitmap thickness = Bitmap.createBitmap(new int[] {0xff008080}, 1, 1, Bitmap.Config.ARGB_8888);
        return new Geometry(distance, thickness, 0f, 0f, 1f, 0f);
    }

    static Geometry rasterize(Path outline) {
        RectF box = new RectF();
        outline.computeBounds(box, true);
        if (box.isEmpty() || !Float.isFinite(box.width()) || !Float.isFinite(box.height())) return null;
        float scale = Math.min(1f, (MAX_DIMENSION - 4f) / Math.max(box.width(), box.height()));
        int w = (int) Math.ceil(box.width() * scale) + 4;
        int h = (int) Math.ceil(box.height() * scale) + 4;
        float left = box.left - 2f / scale;
        float top = box.top - 2f / scale;
        Bitmap image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.scale(scale, scale);
        canvas.translate(-left, -top);
        canvas.drawPath(outline, new Paint(Paint.ANTI_ALIAS_FLAG));
        int[] pixels = new int[w * h];
        image.getPixels(pixels, 0, w, 0, 0, w, h);
        float[] signed = ContourDistance.signed(pixels, w, h);
        // Round 15: exact distance to the vector outline near the contour (the anti-aliased
        // transform stays as the far field and the fallback).
        float[] segments = VectorDistance.segments(outline, scale, left, top);
        if (segments != null) segments = VectorDistance.boundary(segments, pixels, w, h);
        if (segments != null && VectorDistance.enabled) VectorDistance.refine(signed, w, h, segments);
        float[] field = signed.clone();
        for (int i = 0; i < field.length; i++) field[i] = Math.max(0f, field[i]);
        float half = ContourDistance.halfStroke(field, w, h) / scale;  // local px
        float[] local = ContourDistance.thickness(field, w, h);
        int[] thick = ContourDistance.encodeLighting(signed, local, w, h);
        Bitmap thickness = Bitmap.createBitmap(thick, w, h, Bitmap.Config.ARGB_8888);
        image.setPixels(ContourDistance.encode(signed, w, h), 0, w, 0, 0, w, h);
        return new Geometry(image, thickness, left, top, scale, half);
    }

    static RuntimeShader create(Geometry geometry, Bitmap wallpaper, int width, int height) {
        return create(geometry, wallpaper, width, height, REFRACTION_GAIN, 1f);
    }

    static RuntimeShader create(Geometry geometry, Bitmap wallpaper, int width, int height, float gain, float lit) {
        return create(CLOCK, geometry, wallpaper, width, height, gain, lit);
    }

    /**
     * {@code gain} 0 removes refraction; {@code lit} 0 removes every styling term, leaving the
     * transmitted backdrop exactly (used to verify the projection pixel by pixel).
     */
    static RuntimeShader create(Profile profile, Geometry geometry, Bitmap wallpaper, int width, int height,
            float gain, float lit) {
        RuntimeShader shader = new RuntimeShader(SOURCE);
        BitmapShader contour = new BitmapShader(geometry.distance(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        contour.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        shader.setInputBuffer("contour", contour);
        BitmapShader local = new BitmapShader(geometry.thickness(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        local.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        shader.setInputBuffer("thickness", local);
        BitmapShader screen = new BitmapShader(wallpaper, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        screen.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        shader.setInputShader("backdrop", screen);
        shader.setFloatUniform("origin", geometry.left(), geometry.top());
        shader.setFloatUniform("rasterScale", geometry.scale());
        shader.setFloatUniform("range", ContourDistance.RANGE);
        shader.setFloatUniform("wallpaperScale", wallpaper.getWidth() / (float) width,
                wallpaper.getHeight() / (float) height);
        shader.setFloatUniform("bevelRatio", profile.bevelRatio());
        shader.setFloatUniform("bevelMin", profile.bevelMin());
        shader.setFloatUniform("bevelMax", profile.bevelMax());
        shader.setFloatUniform("gain", gain);
        float[] shape = shape(profile.ior());
        shader.setFloatUniform("shapeNorm", shape[0]);
        shader.setFloatUniform("foldLimit", FOLD_LIMIT);
        double angle = Math.toRadians(profile.lightAngle());
        shader.setFloatUniform("lightDir", (float) Math.cos(angle), (float) Math.sin(angle));
        shader.setFloatUniform("adaptRange", profile.adapt());
        shader.setFloatUniform("innerLine", profile.inner());
        shader.setFloatUniform("rimOnly", 0f);
        shader.setFloatUniform("dim", 0f, 0f, 0f, 0f);
        shader.setFloatUniform("rimWidth", profile.rimWidth());
        shader.setFloatUniform("weights", profile.rim(), profile.cool(), profile.fresnel(), profile.shade());
        shader.setFloatUniform("saturation", profile.saturation());
        shader.setFloatUniform("lift", profile.lift());
        shader.setFloatUniform("ior", profile.ior());
        shader.setFloatUniform("dispersion", profile.dispersion());
        shader.setFloatUniform("lit", lit);
        shader.setFloatUniform("boxOrigin", geometry.left() + 2f / geometry.scale(), geometry.top() + 2f / geometry.scale());
        shader.setFloatUniform("boxSize", Math.max(1f, (geometry.distance().getWidth() - 4) / geometry.scale()),
                Math.max(1f, (geometry.distance().getHeight() - 4) / geometry.scale()));
        shader.setFloatUniform("sheen", profile.sheen());
        shader.setFloatUniform("edgeForm", EDGE_FORM);
        return shader;
    }

    /** Scrim over the wallpaper (sRGB colour, alpha), composited after the glass; 0 alpha = none. */
    static void dim(RuntimeShader shader, int color, float alpha) {
        shader.setFloatUniform("dim", ((color >> 16) & 0xff) / 255f, ((color >> 8) & 0xff) / 255f, (color & 0xff) / 255f,
                Math.max(0f, Math.min(1f, alpha)));
    }

    private static Bitmap blank;

    /**
     * Route B: the profile's light only, premultiplied, over a body drawn by Samsung's path blur.
     * No backdrop is sampled (a 1x1 placeholder satisfies the input).
     */
    static synchronized RuntimeShader rimOnly(Profile profile, Geometry geometry) {
        if (blank == null) blank = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        RuntimeShader shader = create(profile, geometry, blank, 1, 1, 0f, profile.intensity());
        shader.setFloatUniform("rimOnly", 1f);
        return shader;
    }

    static boolean position(RuntimeShader shader, Matrix localToScreen, float[] values) {
        return position(shader, localToScreen, 0, 0, values);
    }

    /**
     * {@code localToScreen}: glyph-local to display pixels; {@code surfaceLeft/Top}: display position
     * of the wallpaper surface origin. Texture = (display - surface origin) * texture/surface scale.
     */
    static boolean position(RuntimeShader shader, Matrix localToScreen, int surfaceLeft, int surfaceTop,
            float[] values) {
        localToScreen.getValues(values);
        for (float value : values) if (!Float.isFinite(value)) return false;
        if (values[6] != 0f || values[7] != 0f || values[8] != 1f) return false;
        shader.setFloatUniform("screenOrigin", values[2], values[5]);
        shader.setFloatUniform("surfaceOrigin", surfaceLeft, surfaceTop);
        shader.setFloatUniform("axisX", values[0], values[3]);
        shader.setFloatUniform("axisY", values[1], values[4]);
        return true;
    }

    /**
     * Where a glyph samples the backdrop (round 14, P0-A). The texture is sampled with CLAMP: a
     * glyph whose samples fall outside the texture shows the colour of the texture's edge row or
     * column over its whole body (one small region of the photo spread over the clock), and a
     * collapsed transform shows one texel. Both are projection errors, not glass.
     *
     * @param local glyph-local box that is drawn (canvas coordinates of the draw)
     * @return the sampled box in texture pixels, the fraction of it outside the texture, and a
     *     verdict: {@code ok}, {@code degenerate} (box under one texel or non-finite) or
     *     {@code outside} (more than {@link #MAX_OUTSIDE} of the box clamps)
     */
    static Projection project(Matrix localToScreen, RectF local, int surfaceLeft, int surfaceTop, int frameWidth,
            int frameHeight, int textureWidth, int textureHeight) {
        RectF screen = new RectF(local);
        localToScreen.mapRect(screen);
        float sx = frameWidth > 0 ? textureWidth / (float) frameWidth : 0f;
        float sy = frameHeight > 0 ? textureHeight / (float) frameHeight : 0f;
        RectF texture = new RectF((screen.left - surfaceLeft) * sx, (screen.top - surfaceTop) * sy,
                (screen.right - surfaceLeft) * sx, (screen.bottom - surfaceTop) * sy);
        float area = texture.width() * texture.height();
        if (!(Float.isFinite(area)) || texture.width() < 1f || texture.height() < 1f) {
            return new Projection(texture, 1f, "degenerate");
        }
        RectF inside = new RectF(texture);
        float outside = inside.intersect(0, 0, textureWidth, textureHeight)
                ? 1f - inside.width() * inside.height() / area : 1f;
        return new Projection(texture, outside, outside > MAX_OUTSIDE ? "outside" : "ok");
    }

    /** Above this clamped fraction a glyph would mostly show the texture's edge: not refracted. */
    static final float MAX_OUTSIDE = .35f;

    record Projection(RectF texture, float outside, String verdict) {
        boolean ok() {
            return "ok".equals(verdict);
        }

        /** Metadata only: the sampled box in texture pixels and the clamped share. */
        String describe() {
            return "sample=[" + Math.round(texture.left) + "," + Math.round(texture.top) + "]["
                    + Math.round(texture.right) + "," + Math.round(texture.bottom) + "] out="
                    + Math.round(outside * 100) + "% projection=" + verdict;
        }
    }

    /** Snell shift of a quarter-circle bevel of width 1 (shape only). */
    static double unitShift(double depth) {
        return unitShift(depth, IOR);
    }

    static double unitShift(double depth, double ior) {
        if (depth >= 1.0) return 0.0;
        double u = 1.0 - depth;
        double s = Math.sqrt(Math.max(1.0 - u * u, .0004));
        double t1 = Math.atan(u / s);
        double t2 = Math.asin(Math.max(-1, Math.min(1, Math.sin(t1) / ior)));
        return s * Math.tan(t1 - t2);
    }

    private static final java.util.Map<Float, float[]> SHAPES = new java.util.concurrent.ConcurrentHashMap<>();

    /** {peak of the unit shift, fold limit} for an index of refraction (cached). */
    static float[] shape(float ior) {
        return SHAPES.computeIfAbsent(ior, k -> {
            double peak = 0, slope = 0;
            int n = 4000;
            for (int i = 0; i <= n; i++) {
                peak = Math.max(peak, unitShift(i / (double) n, k));
                if (i > 0) slope = Math.max(slope, (unitShift((i - 1) / (double) n, k) - unitShift(i / (double) n, k)) * n);
            }
            return new float[] {(float) peak, (float) (.9 * peak / Math.max(slope, 1e-9))};
        });
    }

    /** Peak of {@link #unitShift}: the shader divides by it, so {@code gain} is the peak displacement. */
    static final float SHAPE_NORM = shape(IOR)[0];
    /**
     * Largest amplitude per bevel pixel of the round-15d lens profile (shift = amp (1 - d/b)^2,
     * slope 2 amp / b at the edge): 0.45 keeps that slope at 0.9, below the fold (1).
     */
    static final float FOLD_LIMIT = .45f;

    /** Host model of the shader's bevel (display px) for a half-stroke, profile and gain. */
    static float effectiveBevel(float halfDisplay, float ratio, float min, float max, float gain) {
        float b = Math.max(min, Math.min(max, halfDisplay * ratio));
        return Math.max(b, Math.min(gain / FOLD_LIMIT, halfDisplay * .95f));
    }

    static float amplitude(float gain, float bevel) {
        return Math.min(gain, FOLD_LIMIT * bevel);
    }

    /** Host model of the shader's displacement, in local pixels (for field tests). */
    static float shift(float depth, float bevel) {
        return shift(depth, bevel, REFRACTION_GAIN);
    }

    static float shift(float depth, float bevel, float gain) {
        if (depth >= bevel || bevel <= 0f) return 0f;
        float u = 1f - depth / bevel;
        return u * u * amplitude(gain, bevel);
    }

    private GlyphGlass() {}
}
