package io.github.igorcv88.oneuiliquidglass.glass;

import org.junit.Test;
import static org.junit.Assert.*;

public class ShadeBrightEdgeTest {
    private final ShadePerceptualPolicy.Model model =
            new ShadePerceptualPolicy.Model(true, 0x14ffffff, 0x14ffffff, .55f, .45f, .24f, .25f);
    private final Material light = new Material(0x2effffff, true, true);
    private ShadePerceptualPolicy.Sample sample(float mean, float p90) {
        return new ShadePerceptualPolicy.Sample(1, mean, p90, mean, mean, mean);
    }

    @Test public void preservesDarkAndMiddleAndEasesIntoBrightOptics() {
        assertEquals(0f, ShadePerceptualPolicy.brightEdge(.25f, .55f), 0f);
        assertEquals("the approved colourful wallpaper", 0f, ShadePerceptualPolicy.brightEdge(.40f, .55f), 0f);
        float moderate = ShadePerceptualPolicy.brightEdge(.50f, .55f);
        assertTrue(moderate > 0f && moderate < 1f);
        assertTrue(ShadePerceptualPolicy.brightEdge(.52f, .55f) > moderate);
        assertEquals("a uniform orange", 1f, ShadePerceptualPolicy.brightEdge(.554f, .55f), 0f);
        assertEquals(1f, ShadePerceptualPolicy.brightEdge(1f, .55f), 0f);
    }

    /** The line's light is scaled into the room each channel has, not cut at a ceiling (a wide plateau). */
    @Test public void theBrightLineIsScaledNotCut() {
        assertFalse(LiquidGlassShader.SOURCE.contains("min(float3(optics.rgb), margin"));
        assertTrue(LiquidGlassShader.SOURCE.contains("float3(optics.rgb) * margin * 0.90"));
        assertTrue(LiquidGlassShader.HDR_EDGE_SOURCE.contains("sdr * margin * 0.90"));
    }

    /** The shade also draws through the additive and the shared premultiplied routes; neither is PLUS. */
    @Test public void theBrightLineIsNotTiedToThePlusRoute() throws Exception {
        assertFalse(MaterialResolver.edge(0, false).plus);
        java.nio.file.Path p = java.nio.file.Path.of("src/main/java/io/github/igorcv88/oneuiliquidglass/glass/GlassDrawable.java");
        if (!java.nio.file.Files.exists(p)) p = java.nio.file.Path.of("app").resolve(p);
        String s = new String(java.nio.file.Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(s.contains("float bright = s == shader || s == hdrShader ? brightEdge() : 0f;"));
        assertFalse(s.contains("route.plus ? shadeBrightEdge"));
    }

    @Test public void whiteAndRecordedModerateLightKeepDarkInkWithMinimumVeil() {
        for (ShadePerceptualPolicy.Sample sample : new ShadePerceptualPolicy.Sample[]{
                sample(.557f, .779f), sample(.567f, .728f), sample(1f, 1f)}) {
            Material selected = ShadePerceptualPolicy.initial(sample, light, model);
            assertTrue(selected.swap);
            assertEquals(0, selected.veil >>> 24);
            assertTrue(ShadePerceptualPolicy.predictedLuma(sample, selected, model, 0f) >= .45f);
        }
    }

    /**
     * 28/12/2026 captures: over orange (.933/.475/.227) a line of .25 came out white and 9-12 px wide,
     * because the alpha that raises the light reached 3.6. The screen gains the additive light, no more.
     */
    @Test public void aFaintLineOverABrightBackdropStaysFaint() {
        float[] under = {.933f, .475f, .227f}, light = {.25f, .25f, .25f}, out = new float[3];
        float a = MaterialResolver.exactLight(light, under, new float[3], 0f, out);
        for (int i = 0; i < 3; i++) {
            float screen = Math.min(1f, out[i]) + under[i] * (1f - a);
            assertEquals(Math.min(1f, under[i] + light[i]), screen, .001f);
        }
    }
}
