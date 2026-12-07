package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Round 10 (R9: card=none on every origin): the key chain answers on each firmware shape. */
public class NotificationKeysTest {
    public static final class Entry { private final String mKey; Entry(String k) { mKey = k; } public String getKey() { return mKey; } }
    public static final class FieldEntry { private final String mKey; FieldEntry(String k) { mKey = k; } }
    public static final class OwnKey { public String getKey() { return "own"; } }
    public static final class Legacy { public Entry getEntry() { throw new IllegalStateException("moved"); } public Entry getEntryLegacy() { return new Entry("legacy"); } }
    public static final class Adapter { public FieldEntry getEntryAdapter() { return new FieldEntry("adapter"); } }
    public static final class Field { private final Entry mEntry = new Entry("field"); }
    public static final class Nothing { }

    @Test public void theChainAnswersEachShape() {
        assertEquals(new NotificationKeys.Key("own", "row.getKey"), NotificationKeys.of(new OwnKey()));
        assertEquals(new NotificationKeys.Key("legacy", "getEntryLegacy"), NotificationKeys.of(new Legacy()));
        assertEquals(new NotificationKeys.Key("adapter", "getEntryAdapter"), NotificationKeys.of(new Adapter()));
        assertEquals(new NotificationKeys.Key("field", "mEntry"), NotificationKeys.of(new Field()));
    }

    /** Without any key the row itself identifies the card for the session: never null, never shared. */
    @Test public void theRowIdentityIsTheLastResort() {
        Nothing a = new Nothing(), b = new Nothing();
        NotificationKeys.Key ka = NotificationKeys.of(a);
        assertEquals("rowIdentity", ka.source());
        assertTrue(ka.value().startsWith("row:"));
        assertEquals(ka, NotificationKeys.of(a));
        assertNotEquals(ka.value(), NotificationKeys.of(b).value());
        assertEquals("noRow", NotificationKeys.of(null).source());
    }
}
