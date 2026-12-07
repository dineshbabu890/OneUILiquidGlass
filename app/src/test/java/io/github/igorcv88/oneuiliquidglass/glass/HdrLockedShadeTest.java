package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.igorcv88.oneuiliquidglass.hooks.Eligibility;
import org.junit.Test;

/**
 * HDR edge on the locked shade (BAR_SHADE_LOCKED): eligibility, backdrops, P3 SDR vs HDR and the
 * shader's handling of the edge diffusion. AGSL compilation and the display's HDR/SDR ratio need
 * a device.
 */
public final class HdrLockedShadeTest {
    @Test public void lockedAndUnlockedShadeBothTakeTheHdrEdge() {
        assertTrue(Eligibility.hdrEdge(Eligibility.BAR_SHADE, false));
        assertTrue(Eligibility.hdrEdge(Eligibility.BAR_SHADE_LOCKED, false));
        // The bare lock screen keeps the compositor's light; pills and an unknown state never.
        assertFalse(Eligibility.hdrEdge(Eligibility.BAR_KEYGUARD, false));
        assertFalse(Eligibility.hdrEdge(Eligibility.BAR_SHADE_LOCKED, true));
        assertFalse(Eligibility.hdrEdge(null, false));
    }

    @Test public void lockedUnlockedTransitionsKeepTheRoute() {
        // Unlocking under an open shade (SHADE_LOCKED -> SHADE) and locking back never drop the
        // HDR edge for a frame; leaving to the lock screen hands it to the compositor.
        int[] path = {Eligibility.BAR_SHADE_LOCKED, Eligibility.BAR_SHADE, Eligibility.BAR_SHADE_LOCKED};
        for (int s : path) assertTrue(Eligibility.hdrEdge(s, false));
        assertFalse(Eligibility.hdrEdge(Eligibility.BAR_KEYGUARD, false));
    }

    @Test public void displayP3SdrIsNotHdr() {
        // Display P3 SDR content reports an HDR/SDR ratio of 1: no HDR gain, the P3 route stays.
        assertEquals(0f, LiquidGlassShader.hdrEdgeGain(1f), 0f);
        assertEquals(0f, LiquidGlassShader.hdrEdgeGain(1.01f), 0f);
        assertTrue(LiquidGlassShader.hdrEdgeGain(1.5f) >= 1.125f);
        assertTrue(LiquidGlassShader.hdrEdgeGain(4f) > LiquidGlassShader.hdrEdgeGain(1.5f));
    }

    @Test public void sharedPanelBlurTakesTheHdrEdge() {
        assertTrue(LiquidGlassShader.hdrBackdrop(new SharedBackdrop()));
        assertFalse(LiquidGlassShader.hdrBackdrop(null));
    }

    @Test public void diffusionStaysSdrAndOutOfAlpha() {
        String s = LiquidGlassShader.HDR_EDGE_SOURCE;
        // Taken out of the exposed light, screened back after it, never in lightCoverage.
        assertTrue(s.contains("float3 contourLight = clamp((float3(optics.rgb) - spread) / (1.0 - spread), 0.0, 1.0);"));
        assertTrue(s.contains("toLinearSrgb(contourLight)"));
        assertTrue(s.contains("float3 sdr = lit + spread * (1.0 - lit);"));
        assertTrue(s.contains("float lightCoverage = max(max(lit.r, lit.g), lit.b);"));
        assertTrue(s.contains("float3 light = bodyLight * cover;"));
        assertTrue(s.contains("min(sdr * cover + light, float3(1.0))"));
        // Same diffusion term as liveEdge (shadediffuse / shadediffreach), not a second one.
        assertTrue(s.contains("diffusion(max(-d, 0.0), hs, face) * specular / 0.60 * decor"));
        assertTrue(LiquidGlassShader.SOURCE.contains("cool * diffusion(depth, hs, facing) * specular / 0.60 * decor"));
        // The basal line is still part of edge(), so the HDR path follows notificationLineBase.
        assertTrue(LiquidGlassShader.SOURCE.contains("contour * notificationLineBase * hairGain * decor"));
    }

    @Test public void screenInversionIsExact() {
        // liveEdge: f = a + s (1 - a); the HDR path recovers a = (f - s) / (1 - s).
        for (int i = 0; i <= 20; i++) for (int j = 0; j <= 19; j++) {
            double a = i / 20.0, sp = j / 20.0;
            double f = a + sp * (1 - a);
            assertEquals(a, (f - sp) / (1 - sp), 1e-12);
        }
    }
}
