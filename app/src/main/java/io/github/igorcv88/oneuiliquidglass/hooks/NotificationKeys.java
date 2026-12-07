package io.github.igorcv88.oneuiliquidglass.hooks;

/**
 * Round 10: a notification row's identity that survives this firmware.
 *
 * <p>Collection OULG_PR231_R9: every KG_MATERIAL_HOLD origin read {@code card=none originY=na
 * fromKeyguard=false} and both sessions ended with {@code origins=0}. The key was read only as
 * {@code row.getEntry().getKey()}; on One UI 9 / Android 17 that path does not answer
 * (NotificationEntry access moved behind {@code getEntryLegacy()} / an entry adapter), the
 * reflection failed, the key came back null and no origin was recorded.</p>
 *
 * <p>The chain tries, in order: the row's own {@code getKey()}; the entry through
 * {@code getEntry()}, {@code getEntryLegacy()}, {@code getEntryAdapter()} or the {@code mEntry}
 * field, then its {@code getKey()} or {@code mKey}. When none answers, the row object itself
 * identifies the card ({@code row:<identity>}): SystemUI keeps one row per entry for its life, so
 * a drawable recreated during a session still finds its origin. {@link #source} says which link
 * answered, for the log; the key itself is never logged.</p>
 */
final class NotificationKeys {
    private NotificationKeys() {}

    static final String[] ENTRY_METHODS = {"getEntry", "getEntryLegacy", "getEntryAdapter"};

    /** The key and the link of the chain that gave it. */
    record Key(String value, String source) {}

    static Key of(Object row) {
        if (row == null) return new Key(null, "noRow");
        String own = string(row, "getKey", null);
        if (own != null) return new Key(own, "row.getKey");
        for (String m : ENTRY_METHODS) {
            Object entry = invoke(row, m);
            String k = entry == null ? null : string(entry, "getKey", "mKey");
            if (k != null) return new Key(k, m);
        }
        Object entry = Reflect.read(row, "mEntry");
        String k = entry == null ? null : string(entry, "getKey", "mKey");
        if (k != null) return new Key(k, "mEntry");
        return new Key("row:" + Integer.toHexString(System.identityHashCode(row)), "rowIdentity");
    }

    private static Object invoke(Object target, String method) {
        try { return Reflect.method(target.getClass(), method) == null ? null : Reflect.call(target, method); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError e) { return null; }
    }

    private static String string(Object target, String method, String field) {
        Object v = invoke(target, method);
        if (v == null && field != null) v = Reflect.read(target, field);
        if (v == null) return null;
        String s = String.valueOf(v);
        return s.isEmpty() || "null".equals(s) ? null : s;
    }
}
