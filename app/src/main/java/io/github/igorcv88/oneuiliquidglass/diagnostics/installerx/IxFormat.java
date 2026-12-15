package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Metadata-only rendering of runtime objects: primitive fields by their (obfuscated) names, nested
 * objects of the app's own classes up to a depth, and class names for everything else. Text never
 * leaves: String, CharSequence, char, arrays and collections are skipped whole, and framework objects
 * are reduced to their class name.
 */
public final class IxFormat {
    private IxFormat() {}

    public static String id(Object o) { return o == null ? "-" : Integer.toHexString(System.identityHashCode(o)); }

    public static String f(float v) {
        if (Float.isNaN(v)) return "nan";
        if (v == Math.rint(v) && Math.abs(v) < 1e7f) return Integer.toString((int) v);
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static final Map<Class<?>, List<Field>> FIELDS = new ConcurrentHashMap<>();

    private static final Map<Class<?>, List<Field>> OWN_FIELDS = new ConcurrentHashMap<>();

    static List<Field> fields(Class<?> c, Class<?> stopAt) {
        Map<Class<?>, List<Field>> cache = stopAt == null ? FIELDS : OWN_FIELDS;
        List<Field> known = cache.get(c);
        if (known != null) return known;
        List<Field> out = new ArrayList<>();
        for (Class<?> k = c; k != null && k != stopAt && !ComposeAbi.framework(k); k = k.getSuperclass())
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || text(f.getType())) continue;
                f.setAccessible(true);
                out.add(f);
            }
        cache.put(c, out);
        return out;
    }

    static boolean text(Class<?> t) {
        return t == char.class || t == String.class || CharSequence.class.isAssignableFrom(t)
                || t.isArray() || java.util.Collection.class.isAssignableFrom(t) || Map.class.isAssignableFrom(t);
    }

    /**
     * Writes {name=value,...} for an object of the app: primitives, nested app objects to the given
     * depth; references to the given roles (tree members) are written as their identity only.
     */
    public static void object(StringBuilder b, Object o, Class<?> stopAt, int depth, Roles roles, int budget) {
        IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
        write(b, o, stopAt, depth, roles, seen, b.length() + budget);
    }

    /** Objects that are named by reference rather than expanded (tree members, views). */
    public interface Roles {
        /** A short tag for an object of a known role, or null to expand / reduce it normally. */
        String tag(Object o);
    }

    private static void write(StringBuilder b, Object o, Class<?> stopAt, int depth, Roles roles,
            IdentityHashMap<Object, Boolean> seen, int limit) {
        if (seen.put(o, Boolean.TRUE) != null) { b.append("^").append(id(o)); return; }
        b.append('{');
        boolean first = true;
        for (Field f : fields(o.getClass(), stopAt)) {
            if (b.length() > limit) { b.append("…"); break; }
            Object v;
            try { v = f.get(o); } catch (IllegalAccessException | RuntimeException e) { continue; }
            Class<?> t = f.getType();
            if (t.isPrimitive()) {
                if (!first) b.append(',');
                first = false;
                b.append(f.getName()).append('=');
                primitive(b, t, v);
                continue;
            }
            if (v == null || text(v.getClass())) continue;
            if (!first) b.append(',');
            first = false;
            b.append(f.getName()).append('=');
            value(b, v, depth, roles, seen, limit);
        }
        b.append('}');
    }

    private static void value(StringBuilder b, Object v, int depth, Roles roles,
            IdentityHashMap<Object, Boolean> seen, int limit) {
        String tag = roles == null ? null : roles.tag(v);
        if (tag != null) { b.append(tag); return; }
        Class<?> c = v.getClass();
        if (v instanceof Number || v instanceof Boolean) { b.append(v); return; }
        if (ComposeAbi.framework(c)) { b.append(c.getSimpleName()); return; }
        b.append(c.getName());
        if (depth > 1) write(b, v, null, depth - 1, roles, seen, limit);
    }

    private static void primitive(StringBuilder b, Class<?> t, Object v) {
        if (t == long.class) b.append("0x").append(Long.toHexString((Long) v));
        else if (t == float.class) b.append(f((Float) v));
        else if (t == double.class) b.append(f(((Double) v).floatValue()));
        else if (t == boolean.class) b.append(((Boolean) v) ? '1' : '0');
        else b.append(v);
    }

    /** A Compose Color (ULong): sRGB keeps ARGB in the high 32 bits; else the raw value. */
    public static String composeColor(long value) {
        if ((value & 0x3fL) == 0L) return "argb=" + Integer.toHexString((int) (value >>> 32));
        return "color=0x" + Long.toHexString(value);
    }
}
