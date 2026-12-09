package io.github.igorcv88.oneuiliquidglass.hooks;

import android.os.SystemClock;
import android.view.View;
import io.github.igorcv88.oneuiliquidglass.diagnostics.DetailProbeGate;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.WeakHashMap;

/** Observe large Compose backgrounds, including those not admitted to the current QS material.
 * No argument, drawable, alpha, draw order, or region is changed by this probe.
 */
final class QsDetailProbe {
    private static final int LIMIT = 256;
    private final ArrayList<Record> elements = new ArrayList<>();
    private final Map<Object, Snapshot> bound = new WeakHashMap<>();
    private final Map<Object, String> drawn = new WeakHashMap<>();
    private final HashSet<String> boxes = new HashSet<>();
    private long captureEpoch;
    private int captures, drawLogs;

    private static final class Record {
        final WeakReference<Object> element;
        final Snapshot snapshot;
        Record(Object e, Snapshot s) { element = new WeakReference<>(e); snapshot = s; }
    }
    static final class Snapshot {
        final String original, owner;
        String effective = "unknown";
        Snapshot(String original, String owner) { this.original = original; this.owner = owner; }
    }

    private static String type(Object o) { return o == null ? "null" : o.getClass().getName(); }
    private static String number(Object o) {
        return o instanceof Long ? Long.toHexString((Long)o)
                : o instanceof Number || o instanceof Boolean ? String.valueOf(o) : "unknown";
    }
    private static String background(Object[] a) {
        return a.length < 4 ? "abi=unknown" : "packed=" + number(a[0]) + " brush=" + type(a[1])
                + " alpha=" + number(a[2]) + " shape=" + type(a[3]);
    }
    private static String owner() {
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (StackTraceElement f : Thread.currentThread().getStackTrace()) {
            String name = f.getClassName();
            if (!name.startsWith("com.android.systemui.")) continue;
            if (n++ != 0) b.append('|');
            b.append(name).append('#').append(f.getMethodName());
            if (n == 6) break;
        }
        return n == 0 ? "unknown" : b.toString();
    }
    synchronized void begin() {
        if (!DetailProbeGate.enabled()) return;
        drawn.clear();
        boxes.clear();
        drawLogs = 0;
    }
    synchronized void box(Object[] a) {
        if (!DetailProbeGate.enabled() || a.length < 10 || boxes.size() >= 96) return;
        try {
            String key = "outlined=" + number(a[1]) + " border=" + number(a[2])
                    + " outline=" + number(a[3]) + " nativeFill=" + number(a[4])
                    + " shape=" + type(a[5]) + " content=" + type(a[6])
                    + " mask=" + number(a[9]) + " owner=" + owner();
            if (boxes.add(key)) Probe.log("QS_DETAIL_BOX", key);
        } catch (RuntimeException | LinkageError ignored) { }
    }
    synchronized Snapshot capture(Object[] a) {
        if (!DetailProbeGate.enabled()) return null;
        long now = SystemClock.elapsedRealtime();
        if (now - captureEpoch >= 10000L) { captureEpoch = now; captures = 0; }
        if (captures >= LIMIT) return null;
        captures++;
        try { return new Snapshot(background(a), owner()); }
        catch (RuntimeException | LinkageError ignored) { return null; }
    }
    synchronized void element(Object e, Snapshot s, Object[] a) {
        if (s == null || e == null || !DetailProbeGate.enabled()) return;
        try {
            s.effective = background(a);
            for (Iterator<Record> it = elements.iterator(); it.hasNext();) {
                Object old = it.next().element.get();
                if (old == null || old == e) it.remove();
            }
            if (elements.size() >= LIMIT) elements.remove(0);
            elements.add(new Record(e, s));
        } catch (RuntimeException | LinkageError ignored) { }
    }
    synchronized void bind(Object e, Object node) {
        if (!DetailProbeGate.enabled() || node == null) return;
        try {
            for (Record record : elements) if (record.element.get() == e) {
                bound.put(node, record.snapshot);
                return;
            }
            bound.remove(node);
        } catch (RuntimeException | LinkageError ignored) { }
    }
    synchronized void detach(Object node) {
        bound.remove(node);
        drawn.remove(node);
    }
    /** Relative to the host; include full panels as well as medium-size reference containers. */
    static boolean large(int w, int h, int hostW) {
        return hostW > 0 && w >= hostW * .45f && h >= hostW * .18f;
    }
    synchronized void draw(Object node, Object scope, Method sizeGetter, View host, boolean owned) {
        if (!DetailProbeGate.enabled() || drawLogs >= 160 || host == null || !host.isShown()) return;
        try {
            long size = (Long)sizeGetter.invoke(scope);
            int w = Math.round(Float.intBitsToFloat((int)(size >>> 32)));
            int h = Math.round(Float.intBitsToFloat((int)size));
            if (!large(w, h, host.getWidth())) return;
            Snapshot s = bound.get(node);
            String key = w + "x" + h + " owned=" + owned
                    + " native=" + (s == null ? "unknown" : s.original)
                    + " effective=" + (s == null ? "unknown" : s.effective)
                    + " nodeColor=" + number(Reflect.read(node, "color"))
                    + " nodeAlpha=" + number(Reflect.read(node, "alpha"))
                    + " nodeShape=" + type(Reflect.read(node, "shape"))
                    + " owner=" + (s == null ? "unknown" : s.owner);
            if (key.equals(drawn.put(node, key))) return;
            drawLogs++;
            Probe.log("QS_DETAIL_BACKGROUND", "node=" + Integer.toHexString(System.identityHashCode(node)) + " " + key);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { }
    }
}
