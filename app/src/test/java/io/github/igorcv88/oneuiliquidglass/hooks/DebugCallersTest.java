package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.*;

import org.junit.Test;

public class DebugCallersTest {
    @SuppressWarnings("unused")
    static class Shape {
        public static String getCallers(int depth) { return "x"; }
        public static String getCallers(int start, int depth) { return "x"; }
        public static String getCallers(int depth, String prefix) { return "x"; }
        public static StackTraceElement[] getCallers(String other) { return null; }
        public String getCallers() { return "x"; }
        public static String getCaller() { return "x"; }
    }

    @Test public void onlyTheStaticTextOverloadsAreTaken() {
        assertEquals(3, DebugCallers.methods(Shape.class).size());
    }

    @Test public void aMissingEntryLookupIsJustNull() {
        assertNull(NotificationIconTreatment.findEntry(new Object()));
        Object entry = new Object();
        assertSame(entry, NotificationIconTreatment.findEntry(new Object() { @SuppressWarnings("unused") Object getEntry() { return entry; } }));
    }
}
