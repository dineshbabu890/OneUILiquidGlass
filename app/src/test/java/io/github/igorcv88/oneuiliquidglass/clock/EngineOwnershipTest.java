package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import org.junit.Test;

/** Samsung always wins the ObjectCapture engine; the module's own calls never count as native. */
public class EngineOwnershipTest {
    @Test public void aStartedActivityMakesTheEngineSamsungsUntilItStops() {
        EngineOwnership o = new EngineOwnership();
        Object editor = new Object();
        assertFalse(o.nativeBusy());
        long before = o.nativeEpoch();
        o.activityStarted(editor);
        assertTrue(o.nativeBusy());
        assertTrue("an opening editor invalidates a module session", o.nativeEpoch() > before);
        o.activityStarted(editor);
        o.activityStopped(editor);
        assertFalse("identity set: start twice, stop once", o.nativeBusy());
    }

    @Test public void nativeCallsAreBusyWhileInFlightAndBumpTheEpoch() {
        EngineOwnership o = new EngineOwnership();
        long e = o.nativeEpoch();
        assertTrue(o.nativeEnter());
        assertTrue(o.nativeBusy());
        o.nativeExit();
        assertFalse(o.nativeBusy());
        assertEquals(e + 1, o.nativeEpoch());
    }

    @Test public void theModulesOwnCallsAreNotNative() {
        EngineOwnership o = new EngineOwnership();
        o.module(true);
        long e = o.nativeEpoch();
        assertFalse(o.nativeEnter());
        assertFalse(o.nativeBusy());
        assertEquals(e, o.nativeEpoch());
        o.module(false);
        assertTrue(o.nativeEnter());
    }

    @Test public void anotherThreadIsNativeEvenDuringAModuleSession() throws Exception {
        EngineOwnership o = new EngineOwnership();
        o.module(true);
        boolean[] seen = new boolean[1];
        Thread t = new Thread(() -> seen[0] = o.nativeEnter());
        t.start();
        t.join();
        assertTrue(seen[0]);
        assertTrue(o.nativeBusy());
    }

    @Test public void anUnbalancedExitNeverGoesNegative() {
        EngineOwnership o = new EngineOwnership();
        o.nativeExit();
        assertTrue(o.nativeEnter());
        assertTrue(o.nativeBusy());
    }
}
