package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import java.lang.reflect.Method;
import org.junit.Test;

/**
 * R20: Dressroom's ql.h declares the typed h(Region, Size) and javac's bridge d(Object, Object).
 * R18/R19 looked the typed method up by jadx's name "d" and bound nothing. The lookup by signature
 * finds the typed method whatever its name and never the bridge.
 */
public class ClockContractSignatureTest {
    abstract static class Stage<I, P> {
        abstract Object d(I input, P param);
    }

    static final class Drawing extends Stage<CharSequence, Integer> {
        // Typed override: javac emits it as d(CharSequence, Integer) plus a bridge d(Object, Object).
        @Override String d(CharSequence input, Integer param) {
            return input + ":" + param;
        }
    }

    @Test public void findsTheTypedMethodNotTheBridge() throws Exception {
        Method m = ClockContract.bySignature(Drawing.class, String.class, CharSequence.class, Integer.class);
        assertFalse(m.isBridge());
        assertEquals("x:1", m.invoke(new Drawing(), "x", 1));
    }

    @Test(expected = NoSuchMethodException.class)
    public void bridgeOnlySignatureIsAbsent() throws Exception {
        ClockContract.bySignature(Drawing.class, Object.class, Object.class, Object.class);
    }

    @Test(expected = NoSuchMethodException.class)
    public void nameLookupOfTheBridgeShapeFails() throws Exception {
        // What R19 effectively did for ql.h: a typed signature under a name that only the bridge has.
        ClockContract.method(Drawing.class, "d", Object.class, Object.class, Object.class);
    }
}
