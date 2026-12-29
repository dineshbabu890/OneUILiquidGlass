package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class QsDiscGlassTest {
    @Test public void acceptsRoundAndNearlyRoundTilesOnly() {
        assertTrue(QsDiscBackgroundHooks.isRoundTileSize(168f, 168f));
        assertTrue(QsDiscBackgroundHooks.isRoundTileSize(156f, 168f));
        assertFalse(QsDiscBackgroundHooks.isRoundTileSize(480f, 168f));
        assertFalse(QsDiscBackgroundHooks.isRoundTileSize(168f, 64f));
        assertFalse(QsDiscBackgroundHooks.isRoundTileSize(0f, 168f));
        assertFalse(QsDiscBackgroundHooks.isRoundTileSize(Float.NaN, 168f));
    }

    @Test public void idleClearSheenIsSubtleTranslucentWhite() {
        int a = (QsDiscBackgroundHooks.CLEAR_IDLE_SHEEN >>> 24) & 0xff;
        assertTrue("subtle alpha expected: " + a, a >= 12 && a <= 40);
        assertTrue("neutral white RGB expected", (QsDiscBackgroundHooks.CLEAR_IDLE_SHEEN & 0x00ffffff) == 0x00ffffff);
    }
}
