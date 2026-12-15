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
        assertTrue(IxLook.popup(""));
        assertTrue(IxLook.popup(null));
        assertTrue(IxLook.popup("popup"));
        assertFalse(IxLook.popup("plain"));
    }

    @Test public void dimOnlyLowers() {
        assertEquals(0.40f, IxLook.target(0.60f, true, 0.40f), 0f);
        assertTrue(Float.isNaN(IxLook.target(0.60f, false, 0.40f)));
        assertTrue(Float.isNaN(IxLook.target(0.30f, true, 0.40f)));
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

    /** Round to the nearest fp16 value (normal range, round-half-even is irrelevant here). */
    private static float halfRound(float v) {
        int e = Math.getExponent(v);
        float step = (float) Math.pow(2, e - 10);
        return Math.round(v / step) * step;
    }
}
