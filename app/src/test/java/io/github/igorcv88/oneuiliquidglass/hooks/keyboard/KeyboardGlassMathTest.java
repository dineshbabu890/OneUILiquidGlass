package io.github.igorcv88.oneuiliquidglass.hooks.keyboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import io.github.igorcv88.oneuiliquidglass.ui.KeyboardSheet;

public final class KeyboardGlassMathTest {
    @Test public void mapsThicknessAndDepthFactorsMonotonically() {
        assertEquals(0.30f, KeyboardGlassShader.thicknessFactor(0), 0.001f);
        assertEquals(0.78f, KeyboardGlassShader.thicknessFactor(46), 0.001f);
        assertEquals(1.85f, KeyboardGlassShader.thicknessFactor(100), 0.001f);
        assertTrue(KeyboardGlassShader.thicknessFactor(58) > KeyboardGlassShader.thicknessFactor(46));

        assertEquals(0.00f, KeyboardGlassShader.depthFactor(0), 0.001f);
        assertEquals(0.68f, KeyboardGlassShader.depthFactor(40), 0.001f);
        assertEquals(1.90f, KeyboardGlassShader.depthFactor(100), 0.001f);
        assertTrue(KeyboardGlassShader.depthFactor(52) > KeyboardGlassShader.depthFactor(40));

        // Clamps out-of-range inputs cleanly.
        assertEquals(KeyboardGlassShader.thicknessFactor(0), KeyboardGlassShader.thicknessFactor(-20), 0f);
        assertEquals(KeyboardGlassShader.thicknessFactor(100), KeyboardGlassShader.thicknessFactor(150), 0f);
    }

    @Test public void mapsRefractionSquishAndBlurRadius() {
        assertEquals(0f, KeyboardGlassShader.refractionFactor(0), 0.001f);
        assertEquals(1.6f, KeyboardGlassShader.refractionFactor(48), 0.001f);
        assertEquals(1f, KeyboardGlassShader.squishFactor(60), 0.001f);

        // 0% disables compositor blur completely.
        assertEquals(0, KeyboardGlassShader.blurRadiusPx(0, 3.5f));
        assertTrue(KeyboardGlassShader.blurRadiusPx(45, 3.5f) > 0);
        assertEquals(168, KeyboardGlassShader.blurRadiusPx(100, 3.5f));
        // Density scaling preserves physical blur size in dp (e.g. Fold 8 cover vs S25 Ultra).
        assertEquals(126, KeyboardGlassShader.blurRadiusPx(100, 2.625f));
    }

    @Test public void computesStandardAndCustomPopupOpacity() {
        // Off by default: 67% dark (0xAB), 78% light (0xC7).
        assertEquals(0xAB, KeyboardGlassShader.popupAlpha(true, false, 10));
        assertEquals(0xC7, KeyboardGlassShader.popupAlpha(false, false, 10));
        assertEquals(0, KeyboardGlassShader.popupAlpha(true, true, 0));
        assertEquals(242, KeyboardGlassShader.popupAlpha(true, true, 95));
        assertEquals(255, KeyboardGlassShader.popupAlpha(true, true, 120));
    }

    @Test public void springOvershootsAndSettlesSmoothly() {
        KeyboardGlassSpring.Spring s = new KeyboardGlassSpring.Spring();
        s.target = 1f;
        s.velocity = 7.5f;
        float peak = 0f;
        for (int i = 0; i < 150; i++) {
            s.step(680f, 0.60f, 0.004f);
            if (s.value > peak) peak = s.value;
        }
        assertTrue("Expected elastic overshoot above 1.0, got " + peak, peak > 1.0f);
        assertTrue("Expected spring to settle near 1.0, got " + s.value, Math.abs(s.value - 1f) < 0.01f);

        s.target = 0f;
        for (int i = 0; i < 300; i++) {
            s.step(420f, 0.44f, 0.004f);
        }
        assertTrue(s.settled());
    }

    @Test public void samsungKeyboardDefaultsStayWithinValidBounds() {
        assertTrue(KeyboardSheet.DEF_LENS_ENABLED);
        assertTrue(KeyboardSheet.DEF_JELLY_ENABLED);
        assertFalse(KeyboardSheet.DEF_TILT_LIGHT);
        assertFalse(KeyboardSheet.DEF_POPUP_OPACITY_ENABLED);
        assertTrue(KeyboardSheet.DEF_SMOOTH_SUGGESTIONS);
        assertEquals(KeyboardSuggestionAnimator.STYLE_GROW, KeyboardSheet.DEF_SMOOTH_SUGGESTIONS_STYLE);
        assertTrue(KeyboardSheet.DEF_RIM >= KeyboardSheet.MIN_EDGE_GLARE);
        assertTrue(KeyboardSheet.DEF_KEY_TINT >= KeyboardSheet.MIN_BODY_TINT);
    }

    @Test public void normalizesSuggestionAnimationStylesAndLabels() {
        assertEquals(KeyboardSuggestionAnimator.STYLE_GROW, KeyboardSuggestionAnimator.normalizeStyle(-1));
        assertEquals(KeyboardSuggestionAnimator.STYLE_GROW, KeyboardSuggestionAnimator.normalizeStyle(99));
        for (int s = 0; s < KeyboardSuggestionAnimator.STYLE_COUNT; s++) {
            assertEquals(s, KeyboardSuggestionAnimator.normalizeStyle(s));
            String label = KeyboardSuggestionAnimator.styleLabel(s);
            assertTrue(label != null && !label.isEmpty());
        }
        assertEquals("Soft wave", KeyboardSuggestionAnimator.styleLabel(KeyboardSuggestionAnimator.STYLE_SOFT_WAVE));
        assertEquals("Bounce", KeyboardSuggestionAnimator.styleLabel(KeyboardSuggestionAnimator.STYLE_BOUNCE));
        assertEquals("Shrink pop", KeyboardSuggestionAnimator.styleLabel(KeyboardSuggestionAnimator.STYLE_SHRINK));
        assertEquals("Zoom pop", KeyboardSuggestionAnimator.styleLabel(KeyboardSuggestionAnimator.STYLE_GROW));
        assertEquals("Wobble", KeyboardSuggestionAnimator.styleLabel(KeyboardSuggestionAnimator.STYLE_TILT));
        assertEquals("Slide wave", KeyboardSuggestionAnimator.styleLabel(KeyboardSuggestionAnimator.STYLE_SLIDE));
    }

    @Test public void computesCenteredAndClampedSuggestionPillBounds() {
        assertEquals(null, KeyboardGlassKeyDrawable.computePillBounds(0f, 100f, 50f, 20f, 3f));
        assertEquals(null, KeyboardGlassKeyDrawable.computePillBounds(200f, 0f, 50f, 20f, 3f));

        // Short word expands to minimum 54dp pill width, centered horizontally & vertically.
        float[] shortPill = KeyboardGlassKeyDrawable.computePillBounds(360f, 150f, 40f, 30f, 3f);
        assertEquals(162f, shortPill[2] - shortPill[0], 0.01f); // 54 * 3
        assertEquals(84f, shortPill[3] - shortPill[1], 0.01f);  // min(138, min(108, 30+54))
        assertEquals(180f, (shortPill[0] + shortPill[2]) * 0.5f, 0.01f);
        assertEquals(75f, (shortPill[1] + shortPill[3]) * 0.5f, 0.01f);

        // Very long word clamps to viewW - 2dp.
        float[] longPill = KeyboardGlassKeyDrawable.computePillBounds(240f, 120f, 400f, 40f, 3f);
        assertEquals(234f, longPill[2] - longPill[0], 0.01f);
        assertEquals(3f, longPill[0], 0.01f);
        assertEquals(237f, longPill[2], 0.01f);
    }
}
