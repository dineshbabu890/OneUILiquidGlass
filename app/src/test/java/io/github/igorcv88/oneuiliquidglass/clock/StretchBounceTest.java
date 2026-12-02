package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StretchBounceTest {
    @Test public void theSpringEndsAtOnceOnlyWhileTheGlassIsOn() {
        assertTrue(StretchBounce.skip(true, true));
        assertFalse("glass off: Samsung's spring", StretchBounce.skip(false, true));
        assertFalse("nothing running", StretchBounce.skip(true, false));
    }
}
