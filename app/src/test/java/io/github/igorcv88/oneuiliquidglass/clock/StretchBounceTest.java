package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class StretchBounceTest {
    @Test public void theSpringIsOffOnlyWhileTheGlassIsOn() {
        assertEquals(false, StretchBounce.effective(true, true));
        assertEquals("Samsung's value back when the glass is off", true, StretchBounce.effective(true, false));
        assertEquals("never turned on by the module", false, StretchBounce.effective(false, false));
        assertEquals(false, StretchBounce.effective(false, true));
    }
}
