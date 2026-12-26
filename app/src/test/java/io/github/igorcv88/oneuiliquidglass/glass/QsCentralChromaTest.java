package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Unit tests for {@link QsCentralChroma}: sRGB SDR preservation, Display P3 SDR premultiplied
 * routing, HDR linear-light exposure, under-color compensation, fallbacks, and live transitions.
 */
public final class QsCentralChromaTest {
    private static final int SRGB = 7;
    private static final int P3 = P3EdgeSelection.DISPLAY_P3;

    @Test public void srgbSdrPreservesApprovedAdditiveMode0() {
        for (int mode : new int[]{-1, 0, SRGB}) {
            QsCentralChroma route = QsCentralChroma.resolve(0, true, mode, 1f, new float[]{0.4f, 0.5f, 0.6f}, 0, true);
            assertSame(MaterialResolver.Chroma.SRGB, route.chroma);
            assertEquals(0, route.edge.mode);
            assertFalse(route.edge.program());
            assertSame(MaterialResolver.Composition.ADDITIVE, route.edge.composition);
            assertEquals("SRC_OVER", route.edge.blendName());
            assertEquals(QsCentralChroma.PROGRAM_SOURCE, route.programName());
            assertEquals(0f, route.programGain, 0f);
            assertFalse(route.p3Compat);
            assertEquals(0f, route.underR, 0f);
            assertEquals(0f, route.underG, 0f);
            assertEquals(0f, route.underB, 0f);
        }
    }

    @Test public void displayP3SdrUsesSharedPremultipliedProgramAtExposureOne() {
        QsCentralChroma unmeasured = QsCentralChroma.resolve(0, true, P3, 1f, null, 0, true);
        assertSame(MaterialResolver.Chroma.P3, unmeasured.chroma);
        assertSame(MaterialResolver.PREMULTIPLIED, unmeasured.edge);
        assertTrue(unmeasured.edge.program());
        assertSame(MaterialResolver.Composition.PREMULTIPLIED_OVER, unmeasured.edge.composition);
        assertEquals("SRC_OVER", unmeasured.edge.blendName());
        assertEquals(QsCentralChroma.PROGRAM_HDR_EDGE, unmeasured.programName());
        assertEquals(1f, unmeasured.programGain, 0f);
        assertTrue(unmeasured.p3Compat);
        assertFalse(unmeasured.measuredUnder);
        assertEquals(MaterialResolver.DEFAULT_UNDER, unmeasured.underR, 0.0001f);
        assertEquals(MaterialResolver.DEFAULT_UNDER, unmeasured.underG, 0.0001f);
        assertEquals(MaterialResolver.DEFAULT_UNDER, unmeasured.underB, 0.0001f);

        QsCentralChroma measured = QsCentralChroma.resolve(0, true, P3, 1f, new float[]{0.2f, 0.4f, 0.7f}, 0, true);
        assertTrue(measured.measuredUnder);
        assertEquals(0.2f, measured.underR, 0.0001f);
        assertEquals(0.4f, measured.underG, 0.0001f);
        assertEquals(0.7f, measured.underB, 0.0001f);
    }

    @Test public void hdrUsesLinearExposureProportionalToSqrtRatio() {
        QsCentralChroma hdrP3 = QsCentralChroma.resolve(0, true, P3, 3.65f, new float[]{0.3f, 0.3f, 0.3f}, 0, true);
        assertSame(MaterialResolver.Chroma.HDR, hdrP3.chroma);
        assertSame(MaterialResolver.HDR, hdrP3.edge);
        assertTrue(hdrP3.edge.program());
        assertEquals(QsCentralChroma.PROGRAM_HDR_EDGE, hdrP3.programName());
        assertEquals(1.875f, hdrP3.programGain, 0f);
        assertEquals(LiquidGlassShader.hdrEdgeGain(3.65f), hdrP3.programGain, 0f);
        assertEquals(3.65f, hdrP3.displayHdrRatio, 0f);

        // HDR also applies when activeColorMode is sRGB (7) or unknown (-1) with ratio > 1.01.
        QsCentralChroma hdrSrgb = QsCentralChroma.resolve(0, true, SRGB, 4f, null, 0, true);
        assertSame(MaterialResolver.Chroma.HDR, hdrSrgb.chroma);
        assertSame(MaterialResolver.HDR, hdrSrgb.edge);
        assertEquals(2.0f, hdrSrgb.programGain, 0f);
    }

    @Test public void lightSceneContainerFillIsCompositedIntoUnderColor() {
        float[] backdrop = {0.8f, 0.8f, 0.8f};
        int darkTintFill = 0x20141823; // ~12.5% dark tint drawn before drawContent
        QsCentralChroma clear = QsCentralChroma.resolve(0, true, P3, 1f, backdrop, 0, true);
        QsCentralChroma tinted = QsCentralChroma.resolve(0, true, P3, 1f, backdrop, darkTintFill, true);
        assertTrue(tinted.underR < clear.underR);
        assertTrue(tinted.underG < clear.underG);
        assertTrue(tinted.underB < clear.underB);
    }

    @Test public void optOutAndHdrCompileFailureDegradeSafely() {
        QsCentralChroma optOutP3 = QsCentralChroma.resolve(0, false, P3, 1f, null, 0, true);
        assertFalse(optOutP3.p3Compat);
        assertEquals(0, optOutP3.edge.mode);
        assertEquals(QsCentralChroma.PROGRAM_SOURCE, optOutP3.programName());

        // If HDR_EDGE_SOURCE fails to compile, P3 falls back to SOURCE mode 3 (PLUS, 1.5x).
        QsCentralChroma fallback = QsCentralChroma.resolve(0, true, P3, 1f, null, 0, false);
        assertEquals(P3EdgeSelection.COMPAT_EDGE_MODE, fallback.edge.mode);
        assertEquals(QsCentralChroma.PROGRAM_SOURCE, fallback.programName());
        assertEquals("PLUS", fallback.edge.blendName());
        assertEquals(1.5f, fallback.edge.brightness, 0f);
    }

    @Test public void liveTransitionsAndHdrStepHysteresis() {
        QsCentralChroma srgb = QsCentralChroma.resolve(0, true, SRGB, 1f, null, 0, true);
        QsCentralChroma p3 = QsCentralChroma.resolve(0, true, P3, 1f, null, 0, true);
        QsCentralChroma hdrA = QsCentralChroma.resolve(0, true, P3, 2.50f, null, 0, true);
        QsCentralChroma hdrB = QsCentralChroma.resolve(0, true, P3, 2.55f, null, 0, true);

        assertFalse(srgb.sameRouteAs(p3));
        assertFalse(p3.sameRouteAs(hdrA));
        assertTrue("same stepped HDR gain avoids redundant redraws", hdrA.sameRouteAs(hdrB));
        assertTrue(hdrA.sameRenderingAs(hdrB));
    }

    @Test public void exactLightMatchesAdditiveSrgbOverPremultipliedUnder() {
        QsCentralChroma p3 = QsCentralChroma.resolve(0, true, P3, 1f, new float[]{0.35f, 0.45f, 0.60f}, 0, true);
        float[] under = {p3.underR, p3.underG, p3.underB};
        float[] edgeLight = {0.28f, 0.30f, 0.32f};
        float[] zeroEdge = {0f, 0f, 0f};
        float[] outLight = new float[3];
        float absorption = 0.02f;

        float alpha = MaterialResolver.exactLight(edgeLight, under, zeroEdge, absorption, outLight);
        for (int i = 0; i < 3; i++) {
            assertTrue("premultiplied contract rgb <= alpha", outLight[i] <= alpha + 1e-5f);
            float screenPremul = outLight[i] + under[i] * (1f - alpha);
            float screenAdditive = edgeLight[i] + under[i] * (1f - absorption);
            assertEquals("screen gain matches additive sRGB", screenAdditive, screenPremul, 1e-4f);
        }
    }
}
