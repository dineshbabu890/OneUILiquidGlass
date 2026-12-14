package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.graphics.RenderNode;
import android.view.View;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * One Compose host (an AndroidComposeView) of a window: samples its LayoutNode tree (identity,
 * hierarchy, local and absolute bounds per coordinator), reports lifecycle and movement, and dumps the
 * full structure with each modifier node's own fields and the layers' RenderNode properties.
 */
final class IxTree {
    final View view;
    final ComposeAbi abi;
    final String id;
    /** Last sample: node -> {absLeft, absTop, width, height, depth, parentIdentity}. */
    private IdentityHashMap<Object, int[]> last = new IdentityHashMap<>();
    long signature, dumpedSignature = Long.MIN_VALUE, lastSample = -1;
    int dumps, nodeCount;
    /** Modifier node -> its layout node (for draw-op attribution); weak. */
    static final Map<Object, Object> MOD_OWNER = new WeakHashMap<>();
    /** Layer RenderNodes of the tree -> "window/node/coordinatorIndex". */
    static final Map<Object, String> WATCHED = new WeakHashMap<>();

    IxTree(View view, ComposeAbi abi) {
        this.view = view;
        this.abi = abi;
        this.id = IxFormat.id(view);
    }

    Object root() { return abi.root(view); }

    /** Absolute origin of the host in its window. */
    int[] origin() {
        int[] xy = new int[2];
        view.getLocationInWindow(xy);
        return xy;
    }

    static final class Sample {
        final IdentityHashMap<Object, int[]> nodes = new IdentityHashMap<>();
        final List<Object> order = new ArrayList<>();
        long signature = 17;
    }

    /** Walks the tree top down: absolute bounds come from the coordinator offsets, outer to inner. */
    Sample sample(int maxNodes) {
        Sample s = new Sample();
        Object root = root();
        if (root == null) return s;
        int[] o = origin();
        ArrayDeque<Object[]> work = new ArrayDeque<>();
        work.add(new Object[]{root, new int[]{o[0], o[1]}, 0, null});
        while (!work.isEmpty() && s.order.size() < maxNodes) {
            Object[] w = work.poll();
            Object node = w[0];
            int[] base = (int[]) w[1];
            int depth = (Integer) w[2];
            int x = base[0], y = base[1];
            int[] outerAt = null, size = new int[]{0, 0};
            int[] innerAt = new int[]{x, y};
            for (Object c : abi.coordinators(node)) {
                int[] p = abi.position(c);
                x += p[0]; y += p[1];
                if (outerAt == null) { outerAt = new int[]{x, y}; size = abi.size(c); }
                innerAt = new int[]{x, y};
            }
            if (outerAt == null) outerAt = new int[]{base[0], base[1]};
            int[] info = {outerAt[0], outerAt[1], size[0], size[1], depth,
                    w[3] == null ? 0 : System.identityHashCode(w[3])};
            s.nodes.put(node, info);
            s.order.add(node);
            s.signature = s.signature * 31 + System.identityHashCode(node);
            s.signature = s.signature * 31 + (((long) info[0]) << 40 ^ ((long) info[1]) << 20 ^ info[2] * 7919L ^ info[3]);
            for (Object k : abi.children(node)) work.add(new Object[]{k, innerAt, depth + 1, node});
        }
        return s;
    }

    /**
     * Compares with the previous sample: added and removed nodes (identity, parent, depth) and, when
     * asked, nodes whose absolute bounds moved. Returns the nodes added.
     */
    List<Object> diff(Sample s, String window, boolean moves) {
        List<Object> added = new ArrayList<>();
        StringBuilder add = new StringBuilder(), del = new StringBuilder(), mov = new StringBuilder();
        int moved = 0;
        for (Object n : s.order) {
            int[] now = s.nodes.get(n), before = last.get(n);
            if (before == null) {
                added.add(n);
                if (add.length() < 3000) add.append(IxFormat.id(n)).append('<').append(Integer.toHexString(now[5])).append(' ');
            } else if (moves && (before[0] != now[0] || before[1] != now[1] || before[2] != now[2] || before[3] != now[3])) {
                if (moved++ < 48) mov.append(IxFormat.id(n)).append('=').append(now[0]).append(',').append(now[1])
                        .append(',').append(now[2]).append('x').append(now[3]).append(' ');
            }
        }
        for (Map.Entry<Object, int[]> e : last.entrySet())
            if (!s.nodes.containsKey(e.getKey()) && del.length() < 3000) del.append(IxFormat.id(e.getKey())).append(' ');
        if (add.length() > 0 || del.length() > 0)
            IxLog.line("IX_LIFE", "w=" + window + " host=" + id + " count=" + s.order.size()
                    + " added=" + added.size() + " [" + add.toString().trim() + "] removed=[" + del.toString().trim() + "]");
        if (moved > 0)
            IxLog.line("IX_MOVE", "w=" + window + " host=" + id + " moved=" + moved + " [" + mov.toString().trim() + "]");
        last = s.nodes;
        signature = s.signature;
        nodeCount = s.order.size();
        return added;
    }

    /** Registers the modifiers of new nodes: their owner, and the draw method of each class. */
    void adopt(List<Object> nodes) {
        for (Object n : nodes) {
            for (Object m : abi.modifiers(n)) {
                synchronized (MOD_OWNER) { MOD_OWNER.put(m, n); }
                IxDraw.watchDrawClass(m.getClass());
            }
        }
    }

    int[] bounds(Object node) { return last.get(node); }

    /** Absolute {x, y, width, height} of one coordinator of a sampled node, or null. */
    int[] coordinatorBounds(Object node, Object coordinator) {
        int[] info = last.get(node);
        if (info == null) return null;
        int x = info[0], y = info[1];
        List<Object> coords = abi.coordinators(node);
        for (int i = 0; i < coords.size(); i++) {
            Object c = coords.get(i);
            if (i > 0) { int[] p = abi.position(c); x += p[0]; y += p[1]; }
            if (c == coordinator) { int[] s = abi.size(c); return new int[]{x, y, s[0], s[1]}; }
        }
        return new int[]{info[0], info[1], info[2], info[3]};
    }

    /** Full structure, one line per node; returns the number of lines written. */
    int dump(String window, Sample s, int maxLines) {
        int lines = 0;
        int[] o = origin();
        IxLog.line("IX_TREE", "w=" + window + " host=" + id + " nodes=" + s.order.size() + " origin=" + o[0] + "," + o[1]
                + " hostSize=" + view.getWidth() + "x" + view.getHeight() + " signature=" + Long.toHexString(s.signature)
                + " dump=" + dumps);
        IxFormat.Roles roles = this::tag;
        for (Object node : s.order) {
            if (lines >= maxLines) { IxLog.line("IX_TREE_CUT", "w=" + window + " host=" + id + " at=" + lines); break; }
            int[] info = s.nodes.get(node);
            StringBuilder b = new StringBuilder(512);
            b.append("w=").append(window).append(" host=").append(id).append(" n=").append(IxFormat.id(node))
                    .append(" p=").append(Integer.toHexString(info[5])).append(" d=").append(info[4])
                    .append(" b=").append(info[0]).append(',').append(info[1]).append(',')
                    .append(info[0] + info[2]).append(',').append(info[1] + info[3]);
            List<Object> coords = abi.coordinators(node);
            b.append(" co=[");
            int ci = 0;
            for (Object c : coords) {
                int[] p = abi.position(c), sz = abi.size(c);
                b.append(ci == 0 ? "" : ";").append(ci).append(':').append(c.getClass().getName()).append('@')
                        .append(p[0]).append(',').append(p[1]).append('/').append(sz[0]).append('x').append(sz[1]);
                Object rn = renderNode(c);
                if (rn != null) {
                    synchronized (WATCHED) { WATCHED.put(rn, window + "/" + IxFormat.id(node) + "/" + ci); }
                    b.append(" rn=").append(IxFormat.id(rn)).append(renderNodeState(rn));
                }
                ci++;
            }
            b.append("] mods=[");
            int mi = 0;
            for (Object m : abi.modifiers(node)) {
                synchronized (MOD_OWNER) { MOD_OWNER.put(m, node); }
                IxDraw.watchDrawClass(m.getClass());
                Object mc = abi.modCoordinator(m);
                b.append(mi++ == 0 ? "" : " | ").append(IxFormat.id(m)).append(':').append(m.getClass().getName())
                        .append("@c").append(coords.indexOf(mc))
                        .append(ComposeAbi.drawMethod(m.getClass()) != null ? " draw" : "");
                IxFormat.object(b, m, abi.modClass, 3, roles, 700);
            }
            b.append(']');
            IxLog.chunked("IX_NODE", b);
            lines++;
        }
        dumps++;
        dumpedSignature = s.signature;
        return lines;
    }

    /** Tree members, hosts and render nodes are referenced by identity, never expanded. */
    String tag(Object o) {
        if (abi.nodeClass.isInstance(o)) return "N" + IxFormat.id(o);
        if (abi.coordClass.isInstance(o)) return "C" + IxFormat.id(o);
        if (abi.modClass.isInstance(o)) return "M" + IxFormat.id(o);
        if (o instanceof View) return "V" + IxFormat.id(o);
        if (o instanceof RenderNode) return "R" + IxFormat.id(o);
        if (abi.viewClass.isInstance(o)) return "V" + IxFormat.id(o);
        return null;
    }

    // ------------------------------------------------------------------ coordinator layer -> RenderNode

    private static volatile Field[] layerPath;
    private static int searches;

    Object renderNode(Object coordinator) {
        Field[] path = layerPath;
        if (path != null) {
            Object v = coordinator;
            boolean mismatch = false;
            for (Field f : path) {
                if (v == null) return null; // no layer on this coordinator
                if (!f.getDeclaringClass().isInstance(v)) { mismatch = true; break; }
                v = ComposeAbi.get(f, v);
            }
            if (!mismatch) return v instanceof RenderNode ? v : null;
        }
        if (searches > 64) return null;
        searches++;
        Field[] found = search(coordinator);
        if (found != null) layerPath = found;
        if (found == null) return null;
        Object v = coordinator;
        for (Field f : found) v = ComposeAbi.get(f, v);
        return v instanceof RenderNode ? v : null;
    }

    /** Breadth first through the app's own objects (never tree members or views), four hops at most. */
    private Field[] search(Object coordinator) {
        ArrayDeque<Object[]> work = new ArrayDeque<>();
        work.add(new Object[]{coordinator, new Field[0]});
        IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
        while (!work.isEmpty()) {
            Object[] w = work.poll();
            Object o = w[0];
            Field[] path = (Field[]) w[1];
            if (path.length >= 4 || seen.put(o, Boolean.TRUE) != null) continue;
            List<Field> fields = new ArrayList<>(ComposeAbi.instanceFields(o.getClass()));
            fields.sort((a, b) -> Boolean.compare(!a.getType().isInterface(), !b.getType().isInterface()));
            for (Field f : fields) {
                if (f.getType().isPrimitive() || f.getType().isArray()) continue;
                Object v = ComposeAbi.get(f, o);
                if (v == null) continue;
                Field[] next = java.util.Arrays.copyOf(path, path.length + 1);
                next[path.length] = f;
                if (v instanceof RenderNode) return next;
                if (o != coordinator && (abi.coordClass.isInstance(v))) continue;
                if (abi.nodeClass.isInstance(v) || abi.modClass.isInstance(v) || v instanceof View
                        || abi.viewClass.isInstance(v) || ComposeAbi.framework(v.getClass())) continue;
                work.add(new Object[]{v, next});
            }
        }
        return null;
    }

    static String renderNodeState(Object o) {
        RenderNode r = (RenderNode) o;
        return "{ltrb=" + r.getLeft() + "," + r.getTop() + "," + r.getRight() + "," + r.getBottom()
                + " a=" + IxFormat.f(r.getAlpha()) + " s=" + IxFormat.f(r.getScaleX()) + "," + IxFormat.f(r.getScaleY())
                + " t=" + IxFormat.f(r.getTranslationX()) + "," + IxFormat.f(r.getTranslationY())
                + " z=" + IxFormat.f(r.getTranslationZ()) + " e=" + IxFormat.f(r.getElevation())
                + " rot=" + IxFormat.f(r.getRotationZ()) + " clipOutline=" + (r.getClipToOutline() ? 1 : 0)
                + " list=" + (r.hasDisplayList() ? 1 : 0) + "}";
    }

    /** Re-records every layer of the host once (the runtime's own invalidate-all), then a redraw. */
    boolean invalidateAll() {
        Method m = abi.invalidateLayers;
        Object root = root();
        if (m == null || root == null) { view.invalidate(); return false; }
        try { m.invoke(null, root); }
        catch (ReflectiveOperationException | RuntimeException e) {
            IxLog.error("IX_INVALIDATE_FAILED", e);
            view.invalidate();
            return false;
        }
        view.invalidate();
        return true;
    }
}
