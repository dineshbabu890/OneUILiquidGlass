package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Edge optics drawn over a backdrop this process cannot sample.
 *
 * <p>The blur behind a notification is produced by the compositor (Samsung window blur) or by the
 * shade's own scrim, so there are no backdrop pixels to refract. What remains is what makes an edge
 * read as glass rather than as a drawn stroke, every term a function of the distance to the outline
 * and never of the vertical position (vertical shading reads as a moulded dome):
 * a narrow hairline round the whole contour with a small geometric color fringe, uneven lit runs on
 * the side facing the light, a fainter cool run opposite, a damped lower edge, and a thickness
 * shadow that starts inside the outline rather than on it.</p>
 *
 * <p>With live = 1 (LSPosed-only mode, a live compositor blur and no lens) edge() hands over to
 * liveEdge(), a model without the uniform hairline: see its comment. decor then scales the whole
 * term ({@link Tuning#liveOptics}).</p>
 *
 * <p>hairGain scales the hairline and decor the lit runs and the thickness shadow (1 by default). A
 * card the compositor lights itself (sfhook profile 1) takes decor 0 and a thinner hairline, so its
 * rim is not lit twice.</p>
 *
 * <p>notificationLineGain scales only the outer line in both standard edge() and liveEdge(). Its
 * default is 1 for Now Bar, QS and every non-notification drawable; HeadsUpHooks assigns a small
 * per-notification surface gain. Fresnel, glints, internal reflections, geometry and blur stay as
 * before. The compositor's native structural rim is independent.</p>
 *
 * <p>notificationLineBase is the outer line's basal light, separate from that gain: a level that
 * does not depend on the light direction, the uneven lit runs, the damped lower edge or the
 * backdrop, added to the same narrow line profile. It is combined with the directional line as
 * a screen (b + d (1 - b)), so where the directional light is already near its peak it adds
 * almost nothing: the dark stretches of the contour gain definition while the lit runs, their
 * direction and the reflections keep their values. 0 (the default) leaves the output unchanged
 * to the bit. It works over black: nothing here samples the backdrop.</p>
 *
 * <p>edgeLineOuter = 1 (notification cards, not the media player) puts edge()'s hairline on the
 * outline as one thin neutral line; 0, the default and every other surface, leaves it where it was.
 * liveEdge() already draws its contour there.</p>
 *
 * <p>smoothExtent / smoothExponent give those same cards continuous corners ({@link CornerCurve});
 * extent 0, the default, keeps the circular ones.</p>
 *
 * <p>diffuseGain / diffuseReach spread the edge light inward, as a thin slab carries light entering
 * at its outline: an added cool light that is diffuseGain at the outline and falls as
 * (1 - depth / reach)^2 to 0 at the reach (slope 0 there, so no step), stronger where the outline
 * faces the light but never gone opposite. The reach is held under 0.9 of the corner radius and of
 * the half size, where the outward normal (and so the facing) is continuous. It is screened like
 * the basal light, independent of it and of the line gain, and scaled by the edge intensity
 * (specular, decor). Only shade cards the compositor does not tag use it (their compositor light
 * is absent); 0, the default and every other surface, leaves the output unchanged to the bit.</p>
 *
 * <p>bodyLight is the body brightness of shade cards ({@link BodyLift}): one colour of light added
 * to the whole body, so the backdrop's structure keeps its amplitude. On the sRGB route (edge mode
 * 0, the approved unlocked shade) alpha is untouched. On the premultiplied routes (P3 edge modes and
 * the HDR edge) alpha is raised to cover the light, as those routes do for the edge light, and the
 * light is raised by what that alpha takes from the colour under it (bodyUnder, chosen by
 * {@link MaterialResolver#bodyUnder}): the screen gains the same light as on the sRGB route instead
 * of L (1 - B). (0, 0, 0) outside a lifted shade card, which leaves both programs unchanged to the
 * bit.</p>
 *
 * <p>The legacy edge output uses additive RGB with independent shadow alpha, so light can be
 * nonzero where alpha is zero. That violates AGSL's premultiplied-alpha contract, and is under
 * investigation for wide-gamut hardware-composition losses. In DISPLAY_P3 notifications only,
 * the opt-out guarded mode 3 raises alpha to cover all RGB values, adds the edge light and applies
 * a 1.5x RGB gain. The standard edge mode remains 0 in other color modes and surfaces.
 * Rim, hairline and shadow terms are adapted from WaEnhancerX Community LiquidLens.</p>
 *
 * <p>{@link #REFRACT_SOURCE} is the variant for a captured backdrop: the same geometry and edge
 * optics over backdrop pixels displaced by the Snell shift of a quarter-circle bevel.</p>
 */
public final class LiquidGlassShader {
    private LiquidGlassShader() {}

    /** Geometry and edge optics shared by both programs. edge() returns added light and shadow alpha. */
    private static final String COMMON = """
        uniform float2 size;
        uniform float2 origin;
        uniform float4 corners;
        uniform float4 smoothExtent;
        uniform float4 smoothExponent;
        uniform float bevel;
        uniform float hair;
        uniform float fringe;
        uniform float2 light;
        uniform float specular;
        uniform float shadow;
        uniform float hairGain;
        uniform float notificationLineGain;
        uniform float notificationLineBase;
        uniform float edgeLineOuter;
        uniform float diffuseGain;
        uniform float diffuseReach;
        uniform float decor;
        uniform float live;
        uniform float sheen;
        uniform float glintGain;
        uniform float innerGain;
        uniform float rimGain;
        uniform float outline;
        uniform float qsDirectionalWrap;

        float roundedBox(float2 p, float2 hs, float r) {
            float2 q = abs(p) - hs + r;
            return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
        }
        // Continuous corner (CornerCurve): the superellipse's level over its gradient, a distance to
        // first order near the outline and exact along the straight sides.
        float smoothBox(float2 p, float2 hs, float e, float n) {
            float2 raw = abs(p) - hs + e;
            float2 q = max(raw, 0.0);
            float m = max(q.x, q.y);
            if (m <= 0.0) {
                return max(raw.x, raw.y) - e;
            }
            float level = m * pow(1.0 + pow(min(q.x, q.y) / m, n), 1.0 / n);
            float2 g = float2(pow(q.x / level, n - 1.0), pow(q.y / level, n - 1.0));
            return (level - e) / length(g);
        }
        float field(float2 p, float2 hs) {
            float e = p.y < 0.0 ? (p.x < 0.0 ? smoothExtent.x : smoothExtent.y)
                                : (p.x < 0.0 ? smoothExtent.w : smoothExtent.z);
            if (e > 0.0) {
                return smoothBox(p, hs, e, p.y < 0.0 ? (p.x < 0.0 ? smoothExponent.x : smoothExponent.y)
                                                     : (p.x < 0.0 ? smoothExponent.w : smoothExponent.z));
            }
            float r = p.y < 0.0 ? (p.x < 0.0 ? corners.x : corners.y)
                                : (p.x < 0.0 ? corners.w : corners.z);
            return roundedBox(p, hs, clamp(r, 0.0, min(hs.x, hs.y)));
        }
        float2 outward(float2 p, float2 hs) {
            float2 n = float2(field(p + float2(1.0, 0.0), hs) - field(p - float2(1.0, 0.0), hs),
                              field(p + float2(0.0, 1.0), hs) - field(p - float2(0.0, 1.0), hs));
            float nl = length(n);
            return nl > 0.0001 ? n / nl : float2(0.0, -1.0);
        }
        // Edge diffusion: light entering at the outline spread inward (see the class comment).
        float diffusion(float depth, float2 hs, float facing) {
            float rmax = max(max(corners.x, corners.y), max(corners.z, corners.w));
            float reach = max(min(diffuseReach, 0.9 * min(min(hs.x, hs.y), max(rmax, 1.0))), 1.5);
            float x = clamp(depth / reach, 0.0, 1.0);
            return diffuseGain * (0.55 + 0.45 * smoothstep(-0.35, 1.0, facing)) * (1.0 - x) * (1.0 - x);
        }
        // LSPosed-only cards: the compositor gives a live blur and no lens, so the glass has to read
        // from light alone. No term is uniform round the contour: a thin outline that is bright on
        // the lit side and nearly gone opposite, a Fresnel lift that grows toward the outline, a
        // specular glint where the outline faces the light, a fainter internal reflection opposite,
        // a soft absorption ring inside the far side (the slab's thickness) and a faint sheen
        // across the top. Light is added, absorption is the alpha, as in edge().
        half4 liveEdge(float2 p, float2 hs, float d, float2 n) {
            float depth = max(-d, 0.0);
            float2 ld = normalize(light + float2(0.0001, 0.0));
            float facing = dot(n, -ld);
            float lit = smoothstep(-0.35, 1.0, facing);
            // QS only: broaden the angular response so the overhead light follows the
            // rounded corners instead of ending where the straight top edge turns.
            // Keep the direction and let the light decay naturally down the side.
            if (qsDirectionalWrap > 0.5) {
                float wrapped = smoothstep(-0.65, 1.0, facing);
                lit = mix(lit, wrapped, 0.8);
            }
            float far = smoothstep(0.0, 1.0, -facing);
            float b = max(bevel, 4.0);

            float sigma = max(hair * 0.75, 1.1);
            float contour = exp(-(depth * depth) / (2.0 * sigma * sigma));
            // rimGain: the outer line alone (debug.oulg.liverim), independent of Fresnel and glint.
            float contourGain = (0.06 + 0.28 * lit * lit) * rimGain * notificationLineGain;

            float fw = b * 0.60;
            float ft = clamp(1.0 - depth / fw, 0.0, 1.0);
            float fresnel = ft * ft * ft * (0.035 + 0.075 * lit);

            float g = (depth - b * 0.22) / (b * 0.14);
            // glintGain: the short arc ~0.22 bevel inside the lit corner read as a second rim (a
            // bubble) on pop-ups; it is scaled per surface (debug.oulg.liveglint) without the contour.
            float glint = exp(-g * g) * pow(max(facing, 0.0), 20.0) * 0.30 * glintGain;
            float g2 = (depth - b * 0.34) / (b * 0.20);
            // QS disables this opposed arc: on its translucent pills it reads as a second,
            // detached reflection at the lower-right corner. Shade cards retain it.
            float inner = exp(-g2 * g2) * pow(max(-facing, 0.0), 16.0) * 0.10 * innerGain;

            float a = (depth - b * 0.60) / (b * 0.45);
            float absorb = exp(-a * a) * far * far * 0.05;
            // outline: light glass (debug.oulg.lightoutline). Light bent round the outer edge: a
            // bright contour all round (stronger on the lit side, never gone opposite) and a
            // Fresnel lift that grows toward it. On a white card it shows where the card meets
            // the darker backdrop and the card's own shadow.
            float bent = contour * outline * (0.55 + 0.45 * lit);
            fresnel *= 1.0 + outline;

            float top = clamp((p.y + hs.y) / max(hs.y * 2.0, 1.0), 0.0, 1.0);
            float sh = sheen * (1.0 - smoothstep(0.0, 0.65, top));

            float3 cool = float3(0.95, 0.975, 1.0);
            float3 added = cool * (contour * contourGain + bent + fresnel + inner + sh) + float3(1.0, 0.995, 0.985) * glint;
            // A slight QS-only reduction reserves visible contrast for the independent,
            // backdrop-sampled SurfaceFlinger edge light; all other surfaces are unchanged.
            added *= specular / 0.60 * decor * (qsDirectionalWrap > 0.5 ? 0.97 : 1.0);
            // Basal line light: the same contour profile, no direction, combined as a screen.
            float3 basal = cool * contour * notificationLineBase * hairGain * decor;
            added = added + basal * (1.0 - clamp(added, 0.0, 1.0));
            if (diffuseGain > 0.0) {
                float3 spread = cool * diffusion(depth, hs, facing) * specular / 0.60 * decor;
                added = added + spread * (1.0 - clamp(added, 0.0, 1.0));
            }
            return half4(half3(clamp(added, 0.0, 1.0)), half(clamp(absorb * shadow / 0.26 * decor, 0.0, 1.0)));
        }
        half4 edge(float2 p, float2 hs, float d, float2 n) {
            if (live > 0.5) {
                return liveEdge(p, hs, d, n);
            }
            float depth = max(-d, 0.0);
            float facing = dot(n, -normalize(light + float2(0.0001, 0.0)));
            float2 q = p / max(hs, float2(1.0, 1.0));
            float angle = atan(q.y, q.x);
            float runs = clamp(0.52 + 0.31 * sin(angle * 3.0 + 0.7) + 0.17 * sin(angle * 5.0 - 2.1), 0.06, 1.0);
            float under = clamp(n.y, 0.0, 1.0);

            float hw = max(hair, 1.0);
            float sep = hw * 0.90 * fringe;
            float core = max(0.9, hw * 0.32);
            float ramp = max(hw * 0.5, 1.0);
            float reach = sep + core + ramp;
            float3 line = float3(
                clamp((reach - abs(d + reach + 2.0 * sep)) / ramp, 0.0, 1.0),
                clamp((reach - abs(d + reach + sep)) / ramp, 0.0, 1.0),
                clamp((reach - abs(d + reach)) / ramp, 0.0, 1.0));
            line *= clamp(1.0 - abs(d + reach + sep) / (reach + sep), 0.0, 1.0);
            float lo = min(line.r, min(line.g, line.b));
            line = mix(float3(lo), line, 0.55) * 0.86;
            if (edgeLineOuter > 0.5) {
                // Notification cards: one thin line on the outline itself (liveEdge's profile). The
                // line above peaks ~5 px inside; with the rim or diffusion that starts at the outline
                // it read as two nested borders 13 px wide (device, 28/12/2026). 0.68, not 0.86: that
                // rim is brightest here, so the sum keeps the old line's peak.
                float s = max(hw * 0.75, 1.1);
                line = float3(0.68 * exp(-(depth * depth) / (2.0 * s * s)));
            }
            float lineGain = (0.70 + 0.22 * max(facing, 0.0)) * mix(1.0, runs, 0.35)
                    * (1.0 - 0.30 * under * under) * 0.60;

            float bandW = max(bevel * 0.34, 3.0);
            float band = clamp(1.0 - depth / bandW, 0.0, 1.0);
            float lit = pow(max(facing, 0.0), 3.0) * band * runs;
            float back = pow(max(-facing, 0.0), 1.4) * band * runs * (1.0 - 0.82 * under * under);
            float3 directional = line * lineGain * specular * hairGain * notificationLineGain;
            // Basal line light: the same line profile without facing, runs or the lower-edge damping.
            float3 basal = line * notificationLineBase * hairGain;
            float3 added = directional + basal * (1.0 - clamp(directional, 0.0, 1.0))
                    + float3(1.0, 0.995, 0.98) * lit * 0.26 * specular * decor
                    + float3(0.95, 0.975, 1.0) * back * 0.10 * specular * decor;

            if (diffuseGain > 0.0) {
                float3 spread = float3(0.95, 0.975, 1.0) * diffusion(depth, hs, facing) * specular / 0.60 * decor;
                added = added + spread * (1.0 - clamp(added, 0.0, 1.0));
            }

            float t = clamp(depth / max(bevel, 1.0), 0.0, 1.0);
            float sw = clamp(bevel * 0.9, 4.0, 40.0);
            float thick = pow(clamp(1.0 - depth / sw, 0.0, 1.0), 1.5) * t * max(-facing, 0.0) * shadow * decor;
            return half4(half3(clamp(added, 0.0, 1.0)), half(0.26 * thick));
        }
        """;

    /** Edge optics over a compositor or shade blur. Mode 0 keeps legacy additive RGB. */
    public static final String SOURCE = COMMON + """
        uniform float edgePremulSafe;
        uniform float edgeBrightness;
        uniform float brightShade;
        uniform float3 brightShadeUnder;
        uniform float3 bodyLight;
        uniform float3 bodyUnder;
        half4 main(float2 coord) {
            float2 hs = size * 0.5;
            float2 p = coord - origin - hs;
            float d = field(p, hs);
            float cover = clamp(0.5 - d / 1.5, 0.0, 1.0);
            if (cover <= 0.004) {
                return half4(0.0);
            }
            half4 optics = edge(p, hs, d, outward(p, hs)) * half(cover);
            if (edgeBrightness > 1.0) {
                // Modes 3/4 preserve PLUS blending, applying only their requested edge RGB gain.
                optics.rgb = clamp(optics.rgb * half(edgeBrightness), half3(0.0), half3(1.0));
            }
            if (brightShade > 0.0) {
                float3 margin = 1.0 - clamp(brightShadeUnder + bodyLight, 0.0, 1.0);
                // Scaled into what each channel has left, never cut at it: a cut turned the thin
                // line's peak into a flat band 9-12 px wide over white, and added light clipped to
                // yellow over orange (28/12/2026 captures).
                optics.rgb = half3(mix(float3(optics.rgb), float3(optics.rgb) * margin * 0.90, brightShade));
            }
            if (edgePremulSafe > 0.5) {
                // Diagnostic: preserve RGB light but satisfy premultiplied RGBA (rgb <= alpha).
                half litAlpha = max(max(optics.r, optics.g), optics.b);
                optics.a = max(optics.a, litAlpha);
            }
            float3 light = float3(bodyLight) * cover;
            if (edgePremulSafe > 0.5 && max(max(light.r, light.g), light.b) > 0.0) {
                // Premultiplied route (P3 modes): the body light must be covered by alpha, which
                // takes U (A - a) of the colour under it away (MaterialResolver.exactLight). Add
                // that back so the screen gains exactly the light the additive sRGB route adds:
                // A = max(a, (E + L - U a) / (1 - U)) per channel, L' = L + U (A - a).
                float a = float(optics.a);
                float3 under = clamp(bodyUnder, 0.0, 0.95);
                float3 fixedA = (float3(optics.rgb) + light - under * a) / (1.0 - under);
                float coverA = min(max(a, max(max(fixedA.r, fixedA.g), fixedA.b)), 1.0);
                optics.rgb = half3(min(float3(optics.rgb) + light + under * (coverA - a), float3(1.0)));
                optics.a = half(min(coverA, 1.0));
                return optics;
            }
            // Body brightness (BodyLift): light added over the whole body, never to alpha, after
            // the edge's own gain and alpha so neither changes it. 0 adds exactly nothing.
            optics.rgb = min(optics.rgb + half3(bodyLight) * half(cover), half3(1.0));
            if (edgePremulSafe > 0.5) {
                // The premultiplied route with no body light: the edge already satisfies
                // rgb <= alpha and this changes nothing.
                optics.a = max(optics.a, max(max(optics.r, optics.g), optics.b));
            }
            return optics;
        }
        """;

    /**
     * The backdrops whose card edge the HDR path draws: the per-card blur region (PR #226) and the
     * shade's shared panel blur (SharedBackdrop, the locked shade's cards included). Samsung's
     * SemBlur bridge and the sampled lens keep the SDR edge.
     */
    static boolean hdrBackdrop(Backdrop b) {
        return b instanceof BackgroundBlurBridge || b instanceof SharedBackdrop;
    }

    /** Gain steps avoid rebuilding every notification on each frame of a display HDR ramp. */
    public static float hdrEdgeGain(float ratio) {
        if (!Float.isFinite(ratio) || ratio <= 1.01f) return 0f;
        float gain = (float) Math.sqrt(ratio);
        return Math.max(1.125f, Math.min(2.25f, Math.round(gain * 8f) / 8f));
    }

    /**
     * The shared premultiplied notification edge in the SDR UI layer: HDR (hdrLightGain above 1:
     * linear-light exposure and the far-side shoulder) and, at exposure 1, Display P3 SDR and the
     * lock screen in every colour mode, where it reproduces the SDR edge. Colour managed,
     * premultiplied, and composed exactly like the additive sRGB route over bodyUnder.
     */
    public static final String HDR_EDGE_SOURCE = COMMON + """
        uniform float hdrLightGain;
        uniform float brightShade;
        uniform float3 brightShadeUnder;
        uniform float3 bodyLight;
        uniform float3 bodyUnder;
        half4 main(float2 coord) {
            float2 hs = size * 0.5;
            float2 p = coord - origin - hs;
            float d = field(p, hs);
            float cover = clamp(0.5 - d / 1.5, 0.0, 1.0);
            if (cover <= 0.004) return half4(0.0);

            float2 n = outward(p, hs);
            half4 optics = edge(p, hs, d, n);
            // Edge diffusion is a body veil set in SDR (shadediffuse / shadediffreach): it is taken
            // back out of the edge light (liveEdge screens it over the rest, a + s (1 - a), which
            // inverts exactly), kept out of the HDR exposure and out of alpha, and screened back
            // after it, so HDR changes neither its level nor the card's opacity. The basal line
            // stays in the edge light and takes the exposure with the outline it belongs to.
            float3 spread = float3(0.0);
            if (live > 0.5 && diffuseGain > 0.0) {
                float face = dot(n, -normalize(light + float2(0.0001, 0.0)));
                spread = clamp(float3(0.95, 0.975, 1.0) * diffusion(max(-d, 0.0), hs, face) * specular / 0.60 * decor,
                        0.0, 0.999);
            }
            float3 contourLight = clamp((float3(optics.rgb) - spread) / (1.0 - spread), 0.0, 1.0);
            // Boost the original contours and glints in linear light. This shoulder keeps
            // highlight differences within the drawable's SDR range instead of clipping them.
            float3 linear = max(float3(0.0), toLinearSrgb(contourLight));
            float3 exposed = linear * hdrLightGain;
            float3 mapped = exposed / (1.0 + max(hdrLightGain - 1.0, 0.0) * linear);
            float3 lit = clamp(fromLinearSrgb(mapped), 0.0, 1.0);

            // Hairline contrast on the far side of the bevel, derived from the same light
            // direction as the specular edge. Do not draw a uniform black stroke.
            float facing = dot(n, -normalize(light + float2(0.0001, 0.0)));
            float sigma = max(hair * 0.75, 1.1);
            float depth = max(-d, 0.0);
            float offset = (depth - 2.5 * sigma) / (1.4 * sigma);
            float shoulder = exp(-offset * offset) * mix(0.12, 0.03, smoothstep(-0.5, 0.8, facing));
            // The far-side shoulder belongs to the HDR exposure; at exposure 1 (Display P3 SDR, the
            // lock screen) the program reproduces the SDR edge (mode 0) and adds none.
            float hdrShoulder = hdrLightGain > 1.0 ? 1.0 : 0.0;
            float absorption = clamp(max(float(optics.a), shoulder * hairGain * decor * hdrShoulder), 0.0, 1.0);
            // Edge, diffusion and body brightness, all in SDR terms (the diffusion veil screened back
            // after the exposure, the body light added as in SOURCE).
            float3 sdr = lit + spread * (1.0 - lit);
            if (brightShade > 0.0) {
                // As in SOURCE: the line keeps its thin profile over a bright backdrop.
                float3 margin = 1.0 - clamp(brightShadeUnder + bodyLight, 0.0, 1.0);
                sdr = mix(sdr, sdr * margin * 0.90, brightShade);
            }
            float3 light = (sdr + bodyLight) * cover;
            // Premultiplied and exact (MaterialResolver.exactLight): alpha covers every light it
            // carries (rgb <= alpha, valid in every colour mode), and the light is raised by what
            // that alpha takes from the colour under it, U (A - a), so the screen gains what the
            // additive sRGB route adds over that colour: A = max(a, (E - U a) / (1 - U)) per
            // channel, rgb = E + U (A - a). A stops at 1 before it raises the light: over a bright under
            // colour (U near 1) it reached 3-4, and U (A - a) turned a faint line into a wide white one.
            float a = absorption * cover;
            float3 under = clamp(bodyUnder, 0.0, 0.95);
            float3 fixedA = (light - under * a) / (1.0 - under);
            float coverA = min(max(a, max(max(fixedA.r, fixedA.g), fixedA.b)), 1.0);
            return half4(half3(min(light + under * (coverA - a), float3(1.0))), half(min(coverA, 1.0)));
        }
        """;

    /**
     * Opaque material over a sampled backdrop, run as a RenderEffect whose input {@code backdrop} is
     * the captured image, already Gaussian-blurred, in the effect node's own pixels (origin is the
     * glass bounds' offset inside that node). Each channel is displaced inward by the lens profile
     * (lensAt, bounded slope; or the Snell shift scaled by refractScale when profile = 1; red bends
     * less, blue more by +-dispersion), saturated, veiled by tint and fill, then lit and shadowed by
     * edge(). With rimOnly the output fades to transparent across the bevel so a live compositor
     * blur shows through the body.
     */
    public static final String REFRACT_SOURCE = COMMON + """
        uniform shader backdrop;
        uniform float refractScale;
        uniform float lensRatio;
        uniform float profile;
        uniform float rimOnly;
        uniform float ior;
        uniform float saturation;
        uniform float dispersion;
        uniform half4 tint;
        uniform half4 fillColor;

        float shiftAt(float depth, float b) {
            if (depth >= b || b <= 0.0) {
                return 0.0;
            }
            float u = 1.0 - depth / b;
            float s = sqrt(max(1.0 - u * u, 0.0004));
            float t1 = atan(u / s);
            float t2 = asin(clamp(sin(t1) / ior, -1.0, 1.0));
            return b * s * tan(t1 - t2);
        }
        float lensAt(float depth, float b) {
            if (depth >= b || b <= 0.0) {
                return 0.0;
            }
            float e = 1.0 - depth / b;
            return lensRatio * b * e * e;
        }
        half3 tap(float2 q) {
            return backdrop.eval(q).rgb;
        }
        half4 main(float2 coord) {
            float2 hs = size * 0.5;
            float2 p = coord - origin - hs;
            float d = field(p, hs);
            float cover = clamp(0.5 - d / 1.5, 0.0, 1.0);
            if (cover <= 0.004) {
                return half4(0.0);
            }
            float2 n = outward(p, hs);
            float depth = max(-d, 0.0);
            // rimOnly: the compositor blur fills the body live; only the lens band is drawn here.
            float rim = rimOnly > 0.5 ? 1.0 - smoothstep(bevel * 0.35, bevel, depth) : 1.0;
            if (rim <= 0.004) {
                return half4(0.0);
            }
            float s = profile > 0.5 ? shiftAt(depth, bevel) * refractScale : lensAt(depth, bevel);
            half3 c;
            if (s > 0.25 && dispersion > 0.0) {
                c = half3(tap(coord - n * (s * (1.0 - dispersion))).r,
                          tap(coord - n * s).g,
                          tap(coord - n * (s * (1.0 + dispersion))).b);
            } else {
                c = tap(coord - n * s);
            }
            half l = dot(c, half3(0.2126, 0.7152, 0.0722));
            c = clamp(mix(half3(l), c, half(saturation)), 0.0, 1.0);
            c = c * (1.0 - tint.a) + tint.rgb;
            c = c * (1.0 - fillColor.a) + fillColor.rgb;
            half4 e = edge(p, hs, d, n);
            c = c * (1.0 - e.a) + e.rgb;
            half a = half(cover * rim);
            return half4(clamp(c, 0.0, 1.0) * a, a);
        }
        """;
}
