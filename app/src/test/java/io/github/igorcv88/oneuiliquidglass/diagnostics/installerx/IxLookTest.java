package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass;
import org.junit.Test;

public class IxLookTest {

    @Test public void defaultsAndOverrides() {
        assertEquals(0.40f, IxLook.dim(""), 0f);
        assertEquals(0.40f, IxLook.dim(null), 0f);
        assertEquals(0.25f, IxLook.dim("0.25"), 0f);
        assertTrue(Float.isNaN(IxLook.dim("native")));
        assertEquals(0.40f, IxLook.dim("2"), 0f);
        assertEquals(0.40f, IxLook.dim("x"), 0f);
        assertEquals(32, IxLook.tint(""));
        assertEquals(64, IxLook.tint("64"));
        assertEquals(32, IxLook.tint("300"));
        assertTrue(IxLook.highLens(""));
        assertTrue(IxLook.highLens(null));
        assertFalse(IxLook.highLens("base"));
    }

    @Test public void dimSetsTheWholeRangeOnDimmingWindowsOnly() {
        assertEquals(0.40f, IxLook.target(0.60f, true, 0.40f), 0f);
        assertEquals(0f, IxLook.target(0.60f, true, 0f), 0f);
        assertEquals(1f, IxLook.target(0.60f, true, 1f), 0f);
        assertEquals(0.40f, IxLook.target(0.30f, true, 0.40f), 0f);
        assertTrue(Float.isNaN(IxLook.target(0.40f, true, 0.40f)));
        assertTrue(Float.isNaN(IxLook.target(0.60f, false, 0.40f)));
        assertTrue(Float.isNaN(IxLook.target(0.60f, true, Float.NaN)));
    }

    @Test public void baseLensMatchesSharedTag() {
        for (float r = 30f; r < 300f; r += 0.5f) assertEquals(QuickSettingsGlass.edgeTag(r), IxLook.edgeTag(r, false), 0f);
    }

    @Test public void highLensOnlyWhereTheTagHoldsIt() {
        assertEquals(83.9375f, IxLook.edgeTag(84f, true), 0f);
        assertEquals(1.1f * (0.1375f / 0.15f) + 0.1f, IxLook.strength(0.9375f), 1e-5f);
        assertEquals(0.65f, IxLook.strength(0.875f), 1e-5f);
        assertEquals(126.9375f, IxLook.edgeTag(127.9f, true), 0f);
        assertEquals(126.875f + 1f, IxLook.edgeTag(128f, true), 0f);
        assertEquals(-1f, IxLook.edgeTag(42f, true), 0f);
        // The tag survives fp16 (radius + 0.5) exactly wherever the high fraction is chosen.
        for (float r = 43f; r < 256f; r += 1f) {
            float tag = IxLook.edgeTag(r, true);
            float frac = tag - (float) Math.floor(tag);
            float stored = halfRound(tag + 0.5f) - 0.5f;
            assertEquals("r=" + r, tag, stored, 0f);
            assertTrue(frac == IxLook.HIGH_FRACTION || r >= 128f);
        }
    }

    @Test public void blurKeepsTheRefractionAlive() {
        assertEquals(16, IxLook.blur(null));
        assertEquals(16, IxLook.blur(""));
        assertEquals(4, IxLook.blur("4"));
        assertEquals(0, IxLook.blur("-3"));
        assertEquals(24, IxLook.blur("24"));
        assertEquals(150, IxLook.blur("400"));
        assertEquals(16, IxLook.blur("x"));
        assertEquals(0, IxLook.outBlur(null));
        assertEquals(40, IxLook.outBlur("40"));
        assertEquals(150, IxLook.outBlur("999"));
        assertEquals(0, IxLook.outBlur("x"));
    }

    @Test public void compiledOnlyWithItsOwnToken() {
        assertTrue(IxLook.compiled("hu:0,kg:0,hl:0.000,kl:0.000,o:30,t:3,sr:1,rf:0,rm:1,ix:1"));
        assertFalse(IxLook.compiled("hu:0,kg:0,o:30,t:3,sr:1,rf:0,rm:1"));
        assertFalse(IxLook.compiled("ix:10"));
        assertFalse(IxLook.compiled(null));
    }

    /** The dialog carrier: x.75 on r, x.25 on r + 0.5, exact in fp16, inside the decoders' bands. */
    @Test public void ixTagSurvivesBothDecoders() {
        assertEquals(83.75f, IxLook.ixTag(84f), 0f);
        assertEquals(83.75f, IxLook.ixTag(84.9f), 0f);
        assertEquals(-1f, IxLook.ixTag(42f), 0f);
        assertEquals(126.75f, IxLook.ixTag(127.9f), 0f);
        assertEquals(-1f, IxLook.ixTag(128.5f), 0f);
        for (float r = 43f; r < 128.5f; r += 0.25f) {
            float tag = IxLook.ixTag(r);
            if (tag < 0) continue;
            assertTrue("r=" + r, tag > 40f);
            float vertex = tag - (float) Math.floor(tag);
            assertTrue(vertex > 0.74f && vertex < 0.76f);
            float stored = halfRound(tag + 0.5f);
            float clip = stored - (float) Math.floor(stored);
            assertTrue("r=" + r, clip > 0.24f && clip < 0.26f);
            // Outside every profile band of both decoders (refract.h OULG_DECODE arguments).
            assertFalse(vertex > 0.54f && vertex < 0.71f || vertex > 0.29f && vertex < 0.46f
                    || vertex > 0.04f && vertex < 0.21f || vertex > 0.79f && vertex < 0.96f);
            assertFalse(clip > 0.04f && clip < 0.21f || clip > 0.79f && clip < 0.96f
                    || clip > 0.54f && clip < 0.71f || clip > 0.29f && clip < 0.46f);
        }
    }

    @Test public void settingsThenPropertyOrder() {
        java.util.function.Function<String, String> before = IxLook.settings;
        try {
            IxLook.settings = k -> k.equals("ix.tint") ? "80" : null;
            // No debug property in a JVM test: the setting decides.
            assertEquals("80", IxLook.number("ix.tint"));
            assertEquals(null, IxLook.number("ix.dim"));
            IxLook.settings = k -> { throw new IllegalStateException(); };
            assertEquals(null, IxLook.number("ix.tint"));
        } finally {
            IxLook.settings = before;
        }
    }

    /** Round to the nearest fp16 value (normal range, round-half-even is irrelevant here). */
    private static float halfRound(float v) {
        int e = Math.getExponent(v);
        float step = (float) Math.pow(2, e - 10);
        return Math.round(v / step) * step;
    }

    @Test public void cardOverCarriesTheOuterBlurInQuadrature() {
        assertEquals(16, IxLook.cardOver(16, 0));
        assertEquals(50, IxLook.cardOver(30, 40));
        assertEquals(10, IxLook.cardOver(0, 4));
        assertEquals(150, IxLook.cardOver(150, 150));
    }

    @Test public void cardRegionComposesInQuadratureAndKeepsTheLensFloor() {
        // No outer blur: the card's own value, floored at 10 with the lens.
        assertEquals(24, IxLook.cardRegion(24, 0, true));
        assertEquals(10, IxLook.cardRegion(4, 0, true));
        assertEquals(4, IxLook.cardRegion(4, 0, false));
        // 24 over a 24 px outer blur needs no more: the floor keeps the lens alive.
        assertEquals(10, IxLook.cardRegion(24, 24, true));
        assertEquals(0, IxLook.cardRegion(24, 24, false));
        // 50 over 30: sqrt(2500 - 900) = 40.
        assertEquals(40, IxLook.cardRegion(50, 30, true));
        // Outer blur above the card's: nothing to add.
        assertEquals(10, IxLook.cardRegion(16, 60, true));
    }
}
