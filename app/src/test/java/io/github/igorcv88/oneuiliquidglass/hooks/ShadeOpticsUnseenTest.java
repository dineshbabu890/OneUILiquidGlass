package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.*;

import org.junit.Test;

public class ShadeOpticsUnseenTest {
    @Test public void aTaskAfterTheLastCaptureRetiresItAtOnce() {
        assertTrue(HeadsUpHooks.opticsUnseen(false, 1000, 1001, 1010));
        assertFalse(HeadsUpHooks.opticsUnseen(false, 1000, 900, 1010));
    }
    @Test public void withoutATaskItAgesOut() {
        assertFalse(HeadsUpHooks.opticsUnseen(false, 1000, 0, 1999));
        assertTrue(HeadsUpHooks.opticsUnseen(false, 1000, 0, 2000));
    }
    @Test public void aSecureRefusalRetiresItAtOnce() {
        assertTrue(HeadsUpHooks.opticsUnseen(true, 1000, 0, 1010));
    }
}
