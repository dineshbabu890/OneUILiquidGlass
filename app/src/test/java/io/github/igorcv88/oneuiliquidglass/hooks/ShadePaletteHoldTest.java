package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk = 34)
public class ShadePaletteHoldTest {
    @Test public void shortUnlockOnSameForegroundCanHoldPalette() {
        assertTrue(HeadsUpHooks.paletteHoldValid(1000, 3000, 900, 1, 1, 2, 2, true, true));
    }
    @Test public void foregroundConfigThemeAndExpiryInvalidateHold() {
        assertFalse(HeadsUpHooks.paletteHoldValid(1000, 3000, 2000, 1, 1, 2, 2, true, true));
        assertFalse(HeadsUpHooks.paletteHoldValid(1000, 3000, 900, 1, 3, 2, 2, true, true));
        assertFalse(HeadsUpHooks.paletteHoldValid(1000, 3000, 900, 1, 1, 2, 3, true, true));
        assertFalse(HeadsUpHooks.paletteHoldValid(1000, 3000, 900, 1, 1, 2, 2, true, false));
        assertFalse(HeadsUpHooks.paletteHoldValid(1000, 31001, 900, 1, 1, 2, 2, true, true));
    }

    /** Round R2: a held palette covers an opening only where capture cannot answer (unavailable, just unlocked). */
    @Test public void heldPaletteOnlyAsCaptureFallback() {
        assertFalse("normal opening, capture available", HeadsUpHooks.paletteHoldAllowed(true, -1));
        assertFalse("long after unlock", HeadsUpHooks.paletteHoldAllowed(true, HeadsUpHooks.UNLOCK_HOLD_MS + 1));
        assertTrue("right after unlock", HeadsUpHooks.paletteHoldAllowed(true, 800));
        assertTrue("capture unavailable", HeadsUpHooks.paletteHoldAllowed(false, -1));
    }

    /** Round R2: shadesample changes the detection cadence only; confirmations keep PR 233's values. */
    @Test public void shadeTimingKeepsConfirmations() {
        io.github.igorcv88.oneuiliquidglass.glass.ShadePerceptualPolicy.Timing t = HeadsUpHooks.shadeTiming(250);
        assertEquals(250, t.idleSampleMs());
        assertEquals(900, t.persistentMs());
        assertEquals(300, t.extremeMs());
        assertEquals(1800, t.relaxMs());
        assertEquals(100, t.minSampleMs());
    }
}
