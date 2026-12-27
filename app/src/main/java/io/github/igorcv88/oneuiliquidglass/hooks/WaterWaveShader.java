package io.github.igorcv88.oneuiliquidglass.hooks;

/**
 * Clean-room AGSL refractive water-ripple shader for Android 13+ {@code RuntimeShader}.
 *
 * <p>Reads the upsampled {@code RGBA_F16} gradient field from {@link WaterWaveField}, refracts the
 * live display backdrop with subtle chromatic dispersion, adds Fresnel + environment reflection +
 * tight specular highlights, and outputs minimal premultiplied alpha so undisturbed pixels stay
 * completely transparent.</p>
 */
final class WaterWaveShader {
    static final String BACKDROP = "backdrop";
    static final String FIELD = "field";
    static final String PROGRESS = "progress";
    static final String REFRACTION = "refraction";
    static final String CHARGING = "charging";
    static final String RESOLUTION = "resolution";

    static final String SOURCE = """
        uniform shader backdrop;
        uniform shader field;
        uniform float progress;
        uniform float refraction;
        uniform float charging;
        uniform float2 resolution;

        float2 clampInside(float2 q) {
            return clamp(q, float2(0.5), resolution - 0.5);
        }

        float3 envReflection(float3 n) {
            float up = clamp(-n.y * 0.5 + 0.5, 0.0, 1.0);
            float3 sky = mix(float3(0.15, 0.17, 0.21), float3(0.84, 0.90, 0.98), smoothstep(0.15, 0.95, up));
            float3 ground = mix(float3(0.36, 0.35, 0.32), float3(0.46, 0.44, 0.39), clamp(n.x * 0.5 + 0.5, 0.0, 1.0));
            float3 body = mix(ground, sky, smoothstep(0.30, 0.72, up));
            float edge = smoothstep(0.52, 0.97, length(n.xy));
            float3 warmRim = float3(0.98, 0.84, 0.60);
            float3 chargeRim = float3(0.42, 0.88, 1.00);
            return mix(body, mix(warmRim, chargeRim, charging), edge * 0.68);
        }

        half4 main(float2 p) {
            float4 f = float4(field.eval(p));
            float2 g = f.rg;
            float slope = length(g);
            if (slope < 0.003) {
                return half4(0.0);
            }

            float3 n = normalize(float3(-g * 7.8, 1.0));
            float3 ray = refract(float3(0.0, 0.0, -1.0), n, 1.0 / 1.48);
            float2 offset = ray.xy * refraction;

            float3 base = float3(backdrop.eval(p).rgb);
            float3 bent = float3(
                backdrop.eval(clampInside(p + offset * 1.022)).r,
                backdrop.eval(clampInside(p + offset)).g,
                backdrop.eval(clampInside(p + offset * 0.978)).b
            );

            float3 light = normalize(float3(-0.40, -0.72, 0.57));
            float shoulder = clamp(dot(n.xy, -light.xy) * 2.4, -1.0, 1.0) * 0.25;
            float3 color = bent * (1.0 + shoulder);

            float fresnel = 0.02 + 0.98 * pow(1.0 - clamp(n.z, 0.0, 1.0), 5.0);
            color = mix(color, mix(bent, envReflection(n), 0.56), clamp(fresnel * 0.62, 0.0, 1.0));

            if (charging > 0.5) {
                float tintMask = smoothstep(0.04, 0.28, slope * 3.0);
                color = mix(color, color * float3(0.82, 0.98, 1.08) + float3(0.02, 0.09, 0.14), tintMask * 0.35);
            }

            float3 reflected = reflect(-light, n);
            float glint = pow(max(reflected.z, 0.0), 360.0);
            color += mix(float3(glint), float3(0.55, 0.92, 1.0) * glint, charging * 0.5);
            color = clamp(color, 0.0, 1.0);

            float coverage = smoothstep(0.010, 0.088, slope * 3.0);
            float fade = progress < 0.72 ? 1.0 : clamp((1.0 - progress) / 0.28, 0.0, 1.0);
            float3 target = mix(base, color, coverage);

            // Solve the minimal premultiplied alpha so undisturbed pixels stay transparent.
            float alpha = 0.0;
            for (int c = 0; c < 3; c++) {
                float t = target[c];
                float d = base[c];
                float need = t > d ? (t - d) / max(1.0 - d, 0.0001) : (d - t) / max(d, 0.0001);
                alpha = max(alpha, need);
            }
            alpha = clamp(alpha, 0.0, 1.0);
            float3 premul = clamp(target - base * (1.0 - alpha), 0.0, 1.0);
            return half4(half3(premul * fade), half(alpha * fade));
        }
    """;

    private WaterWaveShader() {}
}
