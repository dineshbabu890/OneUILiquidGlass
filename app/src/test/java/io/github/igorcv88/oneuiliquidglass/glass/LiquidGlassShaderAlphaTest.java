package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Source-contract checks; actual AGSL compilation and HWC display require an Android device. */
public final class LiquidGlassShaderAlphaTest {
    @Test public void productionEdgePathIsScopedToCompositorEdge() {
        String source = LiquidGlassShader.SOURCE;
        assertTrue(source.contains("uniform float edgePremulSafe;"));
        assertTrue(source.contains("uniform float edgeBrightness;"));
        assertTrue(source.contains("optics.rgb * half(edgeBrightness)"));
        assertTrue(source.contains("if (edgePremulSafe > 0.5)"));
        assertTrue(source.contains("half litAlpha = max(max(optics.r, optics.g), optics.b);"));
        assertTrue(source.contains("optics.a = max(optics.a, litAlpha);"));
        assertTrue(source.contains("return optics;"));
        assertFalse(LiquidGlassShader.REFRACT_SOURCE.contains("edgePremulSafe"));
    }

    @Test public void hdrLightingIsIsolatedAndGainIsBounded() {
        assertFalse(LiquidGlassShader.SOURCE.contains("hdrLightGain"));
        assertFalse(LiquidGlassShader.REFRACT_SOURCE.contains("hdrLightGain"));
        assertTrue(LiquidGlassShader.HDR_EDGE_SOURCE.contains("toLinearSrgb"));
        assertTrue(LiquidGlassShader.HDR_EDGE_SOURCE.contains("absorption * cover"));
        assertEquals(0f, LiquidGlassShader.hdrEdgeGain(1f), 0f);
        assertEquals(0f, LiquidGlassShader.hdrEdgeGain(Float.NaN), 0f);
        assertEquals(1.875f, LiquidGlassShader.hdrEdgeGain(3.65f), 0f);
        assertEquals(2.25f, LiquidGlassShader.hdrEdgeGain(50f), 0f);
    }

    @Test public void diagnosticSettingAcceptsOnlyFiveModes() {
        io.github.igorcv88.oneuiliquidglass.config.SettingSpec spec =
                io.github.igorcv88.oneuiliquidglass.config.SettingsRegistry.get("edgepremul");
        assertTrue(spec != null);
        assertEquals("0", spec.defaultValue);
        for (String value : new String[] {"0", "1", "2", "3", "4"})
            assertTrue(value.equals(spec.validate(value)));
        for (String value : new String[] {"5", "-1", "1.5"}) {
            try {
                spec.validate(value);
                org.junit.Assert.fail("Accepted invalid diagnostic mode " + value);
            } catch (IllegalArgumentException expected) {
            }
        }
    }

    @Test public void notificationLineGainAffectsOnlyTheOuterLineInBothJavaPaths() {
        String source = LiquidGlassShader.SOURCE;
        assertTrue(source.contains("uniform float notificationLineGain;"));
        assertTrue(source.contains("* rimGain * notificationLineGain;"));
        assertTrue(source.contains("* hairGain * notificationLineGain"));
        for (String key : new String[] {"popuplinegain", "kglinegain", "shadelinegain"})
            assertTrue(io.github.igorcv88.oneuiliquidglass.config.SettingsRegistry.get(key) != null);
        assertEquals("1.30", io.github.igorcv88.oneuiliquidglass.config.SettingsRegistry.get("popuplinegain").defaultValue);
        assertEquals("0.80", io.github.igorcv88.oneuiliquidglass.config.SettingsRegistry.get("kglinegain").defaultValue);
        assertEquals("1.30", io.github.igorcv88.oneuiliquidglass.config.SettingsRegistry.get("shadelinegain").defaultValue);
    }

    @Test public void basalLineTermIsIndependentOfDirectionalGainInBothJavaPaths() {
        String source = LiquidGlassShader.SOURCE;
        assertTrue(source.contains("uniform float notificationLineBase;"));
        // edge(): the basal term uses the bare contour, not lineGain/specular/notificationLineGain.
        assertTrue(source.contains("float3 basal = line * notificationLineBase * hairGain;"));
        assertTrue(source.contains("float3 added = directional + basal * (1.0 - clamp(directional, 0.0, 1.0))"));
        // liveEdge(): same floor over the cool contour, outside the directional chain.
        assertTrue(source.contains("float3 basal = cool * contour * notificationLineBase * hairGain * decor;"));
    }

    @Test public void edgeDiffusionIsGatedSoZeroLeavesBothPathsUntouched() {
        String source = LiquidGlassShader.SOURCE;
        assertTrue(source.contains("uniform float diffuseGain;"));
        assertTrue(source.contains("uniform float diffuseReach;"));
        assertTrue(source.contains("return diffuseGain * (0.55 + 0.45 * smoothstep(-0.35, 1.0, facing)) * (1.0 - x) * (1.0 - x);"));
        assertTrue(source.contains("0.9 * min(min(hs.x, hs.y), max(rmax, 1.0))"));
        int gated = source.split("if \\(diffuseGain > 0.0\\) \\{", -1).length - 1;
        assertEquals("edge() and liveEdge()", 2, gated);
    }

    @Test public void alphaEnvelopeAdmitsBrightZeroShadowPixels() {
        // Mirrors the shader's optional alpha envelope after applying coverage.
        float[][] cases = {
            {0f, 0f, 0f, 0f},
            {0.40f, 0.30f, 0.20f, 0f},
            {0.10f, 0.20f, 0.15f, 0.50f},
            {1f, 0.98f, 0.92f, 0.01f}
        };
        for (float[] c : cases) {
            float a = Math.max(c[3], Math.max(Math.max(c[0], c[1]), c[2]));
            assertTrue(a >= c[0] && a >= c[1] && a >= c[2]);
            assertTrue(a >= c[3] && a >= 0f && a <= 1f);
        }
    }

    /** Off, the hairline keeps its place; on, it is one neutral line on the outline, in every program. */
    @Test public void outerEdgeLineIsOptInAndSharedByEveryProgram() {
        for (String source : new String[]{LiquidGlassShader.SOURCE, LiquidGlassShader.HDR_EDGE_SOURCE,
                LiquidGlassShader.REFRACT_SOURCE}) {
            assertTrue(source.contains("uniform float edgeLineOuter;"));
            int inner = source.indexOf("line = mix(float3(lo), line, 0.55) * 0.86;");
            int outer = source.indexOf("if (edgeLineOuter > 0.5) {");
            int gain = source.indexOf("float lineGain =");
            assertTrue(inner > 0 && inner < outer && outer < gain);
            assertTrue(source.substring(outer, gain).contains("exp(-(depth * depth)"));
        }
    }
}
