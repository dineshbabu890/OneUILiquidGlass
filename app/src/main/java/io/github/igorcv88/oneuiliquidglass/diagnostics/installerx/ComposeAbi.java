package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Structural view of an obfuscated Compose runtime (R8 renames every class and field of InstallerX's
 * Compose). Nothing is looked up by name: each role is recognised by the shape of the types around
 * it, verified on the live tree, and reported (IX_ABI) with the members it chose.
 *
 * <ul>
 * <li>LayoutNode T: a field of the compose view whose type has two or more fields of its own type and
 * a field of an interface the view implements (the Owner).</li>
 * <li>Children: an {@code Object[]}+{@code int} vector reachable from T in one or two hops whose
 * elements are T and point back at the node through one T field (that field is the parent).</li>
 * <li>NodeCoordinator C: abstract, a final field of type T, two fields of its own type; the chain Y
 * of T holds the outer coordinator (declared C) and the inner one (a final subclass).</li>
 * <li>wrappedBy: the C field that leads from a child's outer coordinator to its parent's inner one;
 * position: the single long C declares (IntOffset); width/height: the two ints of the Placeable base,
 * ordered by matching the root to the view's size.</li>
 * <li>Modifier.Node M: abstract, three or more fields of its own type (one is {@code this}) and one of
 * type C; head and tail come from the chain; child is the link the head follows.</li>
 * <li>When the build's symbol table maps the modifier chain (LayoutNode#nodes, NodeChain head, tail
 * and coordinators, Modifier.Node child, parent and coordinator), those members are used instead of
 * the shapes above, and the structure only verifies them: a walk head to tail along child, with
 * parent reciprocal at every step. A mapped build never falls back to shapes.</li>
 * <li>DrawModifierNode: an interface with one abstract method whose single parameter is a class
 * holding a field of that same interface (the shared draw scope).</li>
 * </ul>
 */
public final class ComposeAbi {
    public final Class<?> viewClass;
    final Field rootField;
    public final Class<?> nodeClass;
    final Field parentField;
    final Field childHolder, childInner, childArray, childSize;
    final Field chainField, outerField, innerField, headField, tailField;
    public final Class<?> coordClass;
    final Field coordNode, wrappedField, wrappedByField, positionField, widthField, heightField;
    public final Class<?> modClass;
    final Field modChild, modParent, modCoord;
    final Method invalidateLayers;
    public final String sizeOrder;
    /** "mapped" when the chain members come from the build's symbol table, else "structural". */
    public final String names;

    private ComposeAbi(Builder b) {
        viewClass = b.viewClass; rootField = b.rootField; nodeClass = b.nodeClass;
        parentField = b.parentField; childHolder = b.childHolder; childInner = b.childInner;
        childArray = b.childArray; childSize = b.childSize; chainField = b.chainField;
        outerField = b.outerField; innerField = b.innerField; headField = b.headField; tailField = b.tailField;
        coordClass = b.coordClass; coordNode = b.coordNode; wrappedField = b.wrappedField;
        wrappedByField = b.wrappedByField; positionField = b.positionField; widthField = b.widthField;
        heightField = b.heightField; modClass = b.modClass; modChild = b.modChild; modParent = b.modParent;
        modCoord = b.modCoord; invalidateLayers = b.invalidateLayers; sizeOrder = b.sizeOrder;
        names = b.names;
    }

    /** The outcome of one resolution: the ABI, or the step that failed. */
    public static final class Result {
        public final ComposeAbi abi;
        public final String failure;
        Result(ComposeAbi abi, String failure) { this.abi = abi; this.failure = failure; }
    }

    private static final Map<Class<?>, ComposeAbi> RESOLVED = new ConcurrentHashMap<>();

    public static ComposeAbi cached(Class<?> viewClass) { return RESOLVED.get(viewClass); }

    /** Whether the class can hold a Compose root at all: cheap, used before any resolution. */
    public static boolean candidateView(Class<?> viewClass) {
        if (RESOLVED.containsKey(viewClass)) return true;
        for (Field f : instanceFields(viewClass)) if (nodeCandidate(f.getType(), viewClass)) return true;
        return false;
    }

    public static Result resolve(Object view, int viewWidth, int viewHeight) {
        ComposeAbi known = RESOLVED.get(view.getClass());
        if (known != null) return new Result(known, null);
        try {
            Builder b = new Builder();
            String failure = b.run(view, viewWidth, viewHeight);
            if (failure != null) return new Result(null, failure);
            ComposeAbi abi = new ComposeAbi(b);
            RESOLVED.put(view.getClass(), abi);
            return new Result(abi, null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return new Result(null, "exception:" + e.getClass().getSimpleName() + ":" + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ tree access

    public Object root(Object view) { return get(rootField, view); }
    public Object parent(Object node) { return get(parentField, node); }

    public List<Object> children(Object node) {
        Object holder = get(childHolder, node);
        if (holder != null && childInner != null) holder = get(childInner, holder);
        if (holder == null) return Collections.emptyList();
        Object[] array = (Object[]) get(childArray, holder);
        int size;
        try { size = childSize.getInt(holder); } catch (IllegalAccessException e) { return Collections.emptyList(); }
        if (array == null || size <= 0) return Collections.emptyList();
        List<Object> out = new ArrayList<>(Math.min(size, array.length));
        for (int i = 0; i < size && i < array.length; i++) if (nodeClass.isInstance(array[i])) out.add(array[i]);
        return out;
    }

    public Object outer(Object node) { Object chain = get(chainField, node); return chain == null ? null : get(outerField, chain); }
    public Object inner(Object node) { Object chain = get(chainField, node); return chain == null ? null : get(innerField, chain); }
    public Object head(Object node) { Object chain = get(chainField, node); return chain == null ? null : get(headField, chain); }
    public Object tail(Object node) { Object chain = get(chainField, node); return chain == null ? null : get(tailField, chain); }
    public Object wrapped(Object coordinator) { return get(wrappedField, coordinator); }
    public Object wrappedBy(Object coordinator) { return get(wrappedByField, coordinator); }
    public Object coordinatorNode(Object coordinator) { return get(coordNode, coordinator); }
    public Object modChild(Object mod) { return get(modChild, mod); }
    public Object modCoordinator(Object mod) { return get(modCoord, mod); }

    /** IntOffset of the coordinator relative to the one that wraps it: {x, y}. */
    public int[] position(Object coordinator) {
        if (positionField == null || coordinator == null) return new int[]{0, 0};
        try {
            long packed = positionField.getLong(coordinator);
            return new int[]{(int) (packed >> 32), (int) packed};
        } catch (IllegalAccessException e) { return new int[]{0, 0}; }
    }

    public int[] size(Object coordinator) {
        if (coordinator == null) return new int[]{0, 0};
        try { return new int[]{widthField.getInt(coordinator), heightField.getInt(coordinator)}; }
        catch (IllegalAccessException e) { return new int[]{0, 0}; }
    }

    /** The coordinators of a node, outer to inner. */
    public List<Object> coordinators(Object node) {
        List<Object> out = new ArrayList<>(4);
        Object c = outer(node), last = inner(node);
        for (int guard = 0; c != null && guard < 64; guard++) {
            out.add(c);
            if (c == last) break;
            Object next = wrapped(c);
            if (next == null || coordinatorNode(next) != node) break;
            c = next;
        }
        return out;
    }

    /**
     * The modifier nodes of a chain, head to tail (the tail sentinel is left out), each followed by
     * the delegates a delegating node holds (fields of type M declared below M).
     */
    public List<Object> modifiers(Object node) {
        List<Object> out = new ArrayList<>(8);
        Object tail = tail(node);
        Object m = head(node);
        for (int guard = 0; m != null && m != tail && guard < 256; guard++) {
            out.add(m);
            addDelegates(m, out, 0);
            m = modChild(m);
        }
        return out;
    }

    private static final Map<Class<?>, List<Field>> DELEGATE_FIELDS = new ConcurrentHashMap<>();

    private void addDelegates(Object m, List<Object> out, int depth) {
        if (depth > 3) return;
        for (Field f : delegateFields(m.getClass())) {
            Object d = get(f, m);
            for (int guard = 0; d != null && guard < 32; guard++) {
                if (d == m || out.contains(d)) break;
                out.add(d);
                addDelegates(d, out, depth + 1);
                d = modChild(d);
            }
        }
    }

    List<Field> delegateFields(Class<?> c) {
        List<Field> known = DELEGATE_FIELDS.get(c);
        if (known != null) return known;
        List<Field> out = new ArrayList<>(2);
        for (Class<?> k = c; k != null && k != modClass && !framework(k); k = k.getSuperclass())
            for (Field f : k.getDeclaredFields())
                if (!Modifier.isStatic(f.getModifiers()) && modClass.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    out.add(f);
                }
        DELEGATE_FIELDS.put(c, out);
        return out;
    }

    /** Whether a modifier node is a Modifier.Node of this runtime. */
    public boolean isModifier(Object o) { return o != null && modClass.isInstance(o); }

    // ------------------------------------------------------------------ draw modifier recognition

    /** The DrawModifierNode draw method a modifier class implements, or null. */
    public static Method drawMethod(Class<?> c) {
        Object known = DRAW_METHODS.get(c);
        if (known != null) return known == NONE ? null : (Method) known;
        Method found = null;
        for (Class<?> i : allInterfaces(c)) {
            if (framework(i)) continue;
            for (Method m : i.getDeclaredMethods()) {
                if (!Modifier.isAbstract(m.getModifiers()) || m.getParameterTypes().length != 1) continue;
                Class<?> scope = m.getParameterTypes()[0];
                if (scope.isPrimitive() || framework(scope) || m.getReturnType() != void.class) continue;
                if (!drawScope(scope, i)) continue;
                found = implementation(c, m.getName(), scope);
                if (found != null) break;
            }
            if (found != null) break;
        }
        DRAW_METHODS.put(c, found == null ? NONE : found);
        return found;
    }

    private static boolean drawScope(Class<?> scope, Class<?> contract) {
        if (declaresFieldOf(scope, contract)) return true;
        if (scope.getSimpleName().endsWith("DrawScope")) return true;
        // ContentDrawScope extends DrawScope and adds drawContent(). R8 can rename both.
        if (!scope.isInterface() || scope.getInterfaces().length == 0) return false;
        for (Method m : scope.getDeclaredMethods())
            if (m.getParameterCount() == 0 && m.getReturnType() == void.class
                    && Modifier.isAbstract(m.getModifiers())) return true;
        return false;
    }

    private static final Object NONE = new Object();
    private static final Map<Class<?>, Object> DRAW_METHODS = new ConcurrentHashMap<>();

    private static Method implementation(Class<?> c, String name, Class<?> param) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                Method m = k.getDeclaredMethod(name, param);
                if (!Modifier.isAbstract(m.getModifiers())) return m;
            } catch (NoSuchMethodException ignored) { }
        }
        return null;
    }

    private static boolean declaresFieldOf(Class<?> holder, Class<?> type) {
        for (Field f : holder.getDeclaredFields()) if (!Modifier.isStatic(f.getModifiers()) && f.getType() == type) return true;
        return false;
    }

    private static List<Class<?>> allInterfaces(Class<?> c) {
        List<Class<?>> out = new ArrayList<>();
        ArrayDeque<Class<?>> work = new ArrayDeque<>();
        for (Class<?> k = c; k != null; k = k.getSuperclass()) Collections.addAll(work, k.getInterfaces());
        while (!work.isEmpty()) {
            Class<?> i = work.poll();
            if (out.contains(i)) continue;
            out.add(i);
            Collections.addAll(work, i.getInterfaces());
        }
        return out;
    }

    // ------------------------------------------------------------------ description

    public String describe() {
        return "view=" + viewClass.getName() + " root=" + name(rootField) + " node=" + nodeClass.getName()
                + " parent=" + name(parentField) + " children=" + name(childHolder)
                + (childInner == null ? "" : "." + childInner.getName()) + "[" + childArray.getName() + "/" + childSize.getName() + "]"
                + " chain=" + name(chainField) + " outer=" + outerField.getName() + " inner=" + innerField.getName()
                + " head=" + headField.getName() + " tail=" + tailField.getName()
                + " coordinator=" + coordClass.getName() + " layoutNode=" + coordNode.getName()
                + " wrapped=" + wrappedField.getName() + " wrappedBy=" + wrappedByField.getName()
                + " position=" + (positionField == null ? "missing" : positionField.getName())
                + " width=" + name(widthField) + " height=" + name(heightField) + " sizeOrder=" + sizeOrder
                + " modifier=" + modClass.getName() + " child=" + modChild.getName() + " parentMod=" + name(modParent)
                + " modCoordinator=" + modCoord.getName()
                + " invalidateLayers=" + (invalidateLayers == null ? "missing" : invalidateLayers.getName())
                + " names=" + names;
    }

    private static String name(Field f) { return f == null ? "missing" : f.getDeclaringClass().getSimpleName() + "." + f.getName(); }

    // ------------------------------------------------------------------ helpers

    static Object get(Field f, Object o) {
        if (f == null || o == null) return null;
        try { return f.get(o); } catch (IllegalAccessException | RuntimeException e) { return null; }
    }

    /** Framework and language classes: never part of the obfuscated runtime. */
    public static boolean framework(Class<?> c) {
        String n = c.getName();
        return n.startsWith("android.") || n.startsWith("java.") || n.startsWith("javax.")
                || n.startsWith("dalvik.") || n.startsWith("kotlin.") || n.startsWith("com.android.internal.")
                || n.startsWith("libcore.") || n.startsWith("sun.");
    }

    static List<Field> instanceFields(Class<?> c) {
        List<Field> out = new ArrayList<>();
        for (Class<?> k = c; k != null && !framework(k); k = k.getSuperclass())
            for (Field f : k.getDeclaredFields())
                if (!Modifier.isStatic(f.getModifiers())) { f.setAccessible(true); out.add(f); }
        return out;
    }

    private static List<Field> declared(Class<?> c) {
        List<Field> out = new ArrayList<>();
        for (Field f : c.getDeclaredFields())
            if (!Modifier.isStatic(f.getModifiers())) { f.setAccessible(true); out.add(f); }
        return out;
    }

    private static int fieldsOfType(Class<?> holder, Class<?> type) {
        int n = 0;
        for (Field f : instanceFields(holder)) if (f.getType() == type) n++;
        return n;
    }

    private static boolean nodeCandidate(Class<?> t, Class<?> viewClass) {
        if (t.isPrimitive() || t.isArray() || t.isInterface() || framework(t)) return false;
        if (fieldsOfType(t, t) < 2) return false;
        for (Field g : instanceFields(t))
            if (g.getType().isInterface() && !framework(g.getType()) && g.getType().isAssignableFrom(viewClass)) return true;
        return false;
    }

    private static boolean coordinatorClass(Class<?> c, Class<?> node) {
        if (c.isPrimitive() || c.isInterface() || framework(c) || !Modifier.isAbstract(c.getModifiers())) return false;
        boolean nodeField = false;
        int own = 0;
        for (Field f : declared(c)) {
            if (f.getType() == node && Modifier.isFinal(f.getModifiers())) nodeField = true;
            if (f.getType() == c) own++;
        }
        return nodeField && own >= 2;
    }

    private static boolean modifierClass(Class<?> m, Class<?> coord) {
        if (m.isPrimitive() || m.isInterface() || framework(m) || !Modifier.isAbstract(m.getModifiers())) return false;
        int own = 0;
        boolean coordinator = false;
        for (Field f : declared(m)) {
            if (f.getType() == m) own++;
            if (coord.isAssignableFrom(f.getType())) coordinator = true;
        }
        return own >= 3 && coordinator;
    }

    private static final class Builder {
        Class<?> viewClass, nodeClass, coordClass, modClass;
        Field rootField, parentField, childHolder, childInner, childArray, childSize;
        Field chainField, outerField, innerField, headField, tailField;
        Field coordNode, wrappedField, wrappedByField, positionField, widthField, heightField;
        Field modChild, modParent, modCoord;
        Method invalidateLayers;
        String sizeOrder = "declared";
        String names = "structural";
        /** Final Modifier.Node-typed fields of the chain other than head: the tail is the one a walk ends on. */
        final List<Field> tailCandidates = new ArrayList<>(2);
        /** Mapped NodeChain#sentinelHead, when the table has it: never a walk's terminal. */
        Field sentinelField;

        String run(Object view, int viewWidth, int viewHeight) throws ReflectiveOperationException {
            viewClass = view.getClass();
            Object root = null;
            for (Field f : instanceFields(viewClass)) {
                if (!nodeCandidate(f.getType(), viewClass)) continue;
                Object v = f.get(view);
                if (v == null) continue;
                rootField = f; nodeClass = f.getType(); root = v;
                break;
            }
            if (root == null) return "node:no-owner-typed-root";
            if (!children(root)) return "children:no-vector";
            String mapped = mappedChain(root, viewClass.getClassLoader());
            if (mapped == null) {
                if (!chain(root)) return "chain:no-coordinator-chain";
            } else if (!mapped.isEmpty()) {
                return mapped;
            }
            if (!coordinatorRoles(root)) return "coordinator:wrappedBy-unresolved";
            sizes(root, viewWidth, viewHeight);
            if ("mapped".equals(names)) {
                if (!verifyMappedModifiers(root)) return "modifier:mapped-unverified";
            } else if (!modifierRoles(root)) {
                return "modifier:child-unresolved";
            }
            int unnamed = 0;
            for (Method m : viewClass.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getReturnType() != void.class || p.length != 1 || p[0] != nodeClass) continue;
                if (m.getName().startsWith("invalidateLayers")) { invalidateLayers = m; break; }
                if (Modifier.isStatic(m.getModifiers())) invalidateLayers = ++unnamed == 1 ? m : null;
            }
            if (invalidateLayers != null) invalidateLayers.setAccessible(true);
            return null;
        }

        /** Every node reachable from the root, breadth first, up to a bound. */
        List<Object> sample(Object root, int max) {
            List<Object> out = new ArrayList<>();
            ArrayDeque<Object> work = new ArrayDeque<>();
            work.add(root);
            while (!work.isEmpty() && out.size() < max) {
                Object n = work.poll();
                out.add(n);
                work.addAll(kids(n));
            }
            return out;
        }

        List<Object> kids(Object node) {
            Object holder = get(childHolder, node);
            if (holder != null && childInner != null) holder = get(childInner, holder);
            List<Object> out = new ArrayList<>();
            if (holder == null) return out;
            Object[] a = (Object[]) get(childArray, holder);
            int n;
            try { n = childSize.getInt(holder); } catch (IllegalAccessException e) { return out; }
            for (int i = 0; a != null && i < n && i < a.length; i++) if (nodeClass.isInstance(a[i])) out.add(a[i]);
            return out;
        }

        boolean children(Object root) throws IllegalAccessException {
            Field bestHolder = null, bestInner = null, bestArray = null, bestSize = null, bestParent = null;
            for (Field f : instanceFields(nodeClass)) {
                Class<?> t = f.getType();
                if (t.isPrimitive() || t.isArray() || t == nodeClass) continue;
                Object v = f.get(root);
                if (v == null || framework(v.getClass())) continue;
                // One hop: the vector itself; two hops: a vector wrapped by a tracking holder.
                Field[] direct = vector(v, root);
                if (direct != null && bestHolder == null) {
                    bestHolder = f; bestInner = null; bestArray = direct[0]; bestSize = direct[1]; bestParent = direct[2];
                }
                for (Field w : instanceFields(v.getClass())) {
                    if (w.getType().isPrimitive() || w.getType().isArray()) continue;
                    Object inner = w.get(v);
                    if (inner == null || framework(inner.getClass())) continue;
                    Field[] wrapped = vector(inner, root);
                    if (wrapped == null) continue;
                    // The tracked vector (two hops) is the composition order: preferred.
                    bestHolder = f; bestInner = w; bestArray = wrapped[0]; bestSize = wrapped[1]; bestParent = wrapped[2];
                    childHolder = bestHolder; childInner = bestInner; childArray = bestArray; childSize = bestSize;
                    parentField = bestParent;
                    return confirmParent(root);
                }
            }
            if (bestHolder == null) return false;
            childHolder = bestHolder; childInner = bestInner; childArray = bestArray; childSize = bestSize;
            parentField = bestParent;
            return confirmParent(root);
        }

        /** {array, size, parent} when the object is a vector of this node's children. */
        Field[] vector(Object v, Object root) throws IllegalAccessException {
            Field array = null;
            List<Field> ints = new ArrayList<>();
            for (Field f : instanceFields(v.getClass())) {
                if (f.getType() == Object[].class && array == null) array = f;
                else if (f.getType() == int.class) ints.add(f);
            }
            if (array == null || ints.isEmpty()) return null;
            Object[] a = (Object[]) array.get(v);
            if (a == null) return null;
            for (Field s : ints) {
                int n = s.getInt(v);
                if (n <= 0 || n > a.length) continue;
                boolean all = true;
                for (int i = 0; i < n && all; i++) all = nodeClass.isInstance(a[i]);
                if (!all) continue;
                Field parent = backLink(a, n, root);
                if (parent != null) return new Field[]{array, s, parent};
            }
            return null;
        }

        Field backLink(Object[] kids, int n, Object root) throws IllegalAccessException {
            for (Field p : instanceFields(nodeClass)) {
                if (p.getType() != nodeClass) continue;
                boolean all = true;
                for (int i = 0; i < n && all; i++) all = p.get(kids[i]) == root;
                if (all) return p;
            }
            return null;
        }

        /** The parent link must hold one level further down as well, where one exists. */
        boolean confirmParent(Object root) throws IllegalAccessException {
            for (Object n : sample(root, 256)) {
                for (Object k : kids(n)) if (parentField.get(k) != n) return false;
            }
            return true;
        }

        boolean chain(Object root) throws IllegalAccessException {
            for (Field f : instanceFields(nodeClass)) {
                Class<?> y = f.getType();
                if (y.isPrimitive() || y.isArray() || y.isInterface() || framework(y) || y == nodeClass) continue;
                boolean back = false;
                for (Field g : declared(y)) if (g.getType() == nodeClass && Modifier.isFinal(g.getModifiers())) back = true;
                if (!back) continue;
                Field outer = null, inner = null, head = null, tail = null;
                Class<?> coord = null, mod = null;
                for (Field g : declared(y)) {
                    Class<?> t = g.getType();
                    if (coordinatorClass(t, nodeClass)) { coord = t; outer = g; }
                }
                if (coord == null) continue;
                for (Field g : declared(y)) {
                    Class<?> t = g.getType();
                    if (t != coord && coord.isAssignableFrom(t)) inner = g;
                    if (modifierClass(t, coord) && (mod == null || t.isAssignableFrom(mod))) {
                        mod = t; head = g;
                    }
                }
                if (inner == null || mod == null) continue;
                // NodeChain declares head (mutable, Modifier.Node), tail (final) and, in R8
                // builds, a final sentinelHead; R8 narrows both final fields to their own
                // subtypes (TailModifierNode, the sentinel's class), and dex order puts the
                // sentinel first. Neither type nor order tells them apart: modifierRoles keeps
                // the candidate a reciprocal walk from head actually ends on.
                head = null;
                List<Field> finals = new ArrayList<>(2);
                for (Field g : declared(y)) {
                    if (!mod.isAssignableFrom(g.getType())) continue;
                    if (g.getType() == mod && !Modifier.isFinal(g.getModifiers())) head = g;
                    else if (Modifier.isFinal(g.getModifiers())) finals.add(g);
                }
                if (head == null || finals.isEmpty()) continue;
                if (f.get(root) == null) continue;
                tailCandidates.clear();
                tailCandidates.addAll(finals);
                tail = finals.get(0);
                chainField = f; outerField = outer; innerField = inner; headField = head; tailField = tail;
                coordClass = coord; modClass = mod;
                return true;
            }
            return false;
        }

        boolean coordinatorRoles(Object root) throws IllegalAccessException {
            List<Field> own = new ArrayList<>();
            List<Field> longs = new ArrayList<>();
            for (Field f : declared(coordClass)) {
                if (f.getType() == nodeClass && Modifier.isFinal(f.getModifiers())) coordNode = f;
                else if (f.getType() == coordClass) own.add(f);
                else if (f.getType() == long.class) longs.add(f);
            }
            if (coordNode == null || own.size() < 2) return false;
            positionField = longs.size() == 1 ? longs.get(0) : null;
            Object rootInner = get(innerField, get(chainField, root));
            for (Object child : kids(root)) {
                Object outer = get(outerField, get(chainField, child));
                if (outer == null) continue;
                Field by = null;
                for (Field f : own) if (f.get(outer) == rootInner && rootInner != null) by = f;
                if (by == null) continue;
                wrappedByField = by;
                for (Field f : own) if (f != by) { wrappedField = f; break; }
                return true;
            }
            return false;
        }

        void sizes(Object root, int viewWidth, int viewHeight) throws IllegalAccessException {
            for (Class<?> k = coordClass.getSuperclass(); k != null && !framework(k); k = k.getSuperclass()) {
                List<Field> ints = new ArrayList<>();
                for (Field f : declared(k)) if (f.getType() == int.class) ints.add(f);
                if (ints.size() != 2) continue;
                widthField = ints.get(0); heightField = ints.get(1);
                Object outer = get(outerField, get(chainField, root));
                if (outer != null) {
                    int a = widthField.getInt(outer), b = heightField.getInt(outer);
                    if (a == viewWidth && b == viewHeight) sizeOrder = "matched";
                    else if (a == viewHeight && b == viewWidth) {
                        Field t = widthField; widthField = heightField; heightField = t;
                        sizeOrder = "swapped";
                    } else sizeOrder = "declared(" + a + "x" + b + "/" + viewWidth + "x" + viewHeight + ")";
                }
                return;
            }
            throw new IllegalStateException("placeable: no two-int base");
        }

        boolean modifierRoles(Object root) throws IllegalAccessException {
            List<Field> own = new ArrayList<>();
            for (Field f : declared(modClass)) {
                if (f.getType() == modClass) own.add(f);
                else if (coordClass.isAssignableFrom(f.getType())) modCoord = f;
            }
            if (modCoord == null) return false;
            List<Field> tails = tailCandidates.isEmpty() ? Collections.singletonList(tailField) : tailCandidates;
            for (Object n : sample(root, 512)) {
                Object chain = get(chainField, n);
                Object head = get(headField, chain);
                if (head == null) continue;
                for (Field tf : tails) {
                    Object tail = get(tf, chain);
                    if (tail == null || head == tail) continue;
                    for (Field c : own) {
                        Object next = c.get(head);
                        if (next == null || next == head) continue;
                        for (Field p : own) {
                            if (p == c || p.get(next) != head) continue;
                            // A reciprocal pair is insufficient. Follow it up to the actual terminal.
                            Object cursor = next;
                            for (int i = 0; cursor != null && cursor != tail && i < 256; i++)
                                cursor = c.get(cursor);
                            if (cursor != tail || c.get(tail) != null) continue;
                            modChild = c; modParent = p; tailField = tf;
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        // -------------------------------------------------------------- mapped chain

        static final String LAYOUT_NODE = "androidx.compose.ui.node.LayoutNode";
        static final String NODE_CHAIN = "androidx.compose.ui.node.NodeChain";
        static final String MODIFIER_NODE = "androidx.compose.ui.Modifier$Node";
        static final String[] CHAIN_KEYS = {
                LAYOUT_NODE + "#nodes",
                NODE_CHAIN + "#head", NODE_CHAIN + "#tail",
                NODE_CHAIN + "#outerCoordinator", NODE_CHAIN + "#innerCoordinator",
                MODIFIER_NODE + "#child", MODIFIER_NODE + "#parent", MODIFIER_NODE + "#coordinator",
        };

        /**
         * The chain from the build's symbol table. Null: the table maps none of it (or an
         * unobfuscated build does not use these names), so the shapes decide. Empty: resolved and
         * type-checked. Otherwise the failure, with no fallback: a mapped build whose mapped members
         * do not load or do not fit together is not guessed at.
         */
        String mappedChain(Object root, ClassLoader loader) throws IllegalAccessException {
            IxNames n = IxNames.current;
            boolean mappedBuild = n.mode == IxNames.Mode.MAPPED;
            boolean anyKept = false;
            if (mappedBuild) for (String k : CHAIN_KEYS) if ("kept".equals(n.status(k))) anyKept = true;
            if (mappedBuild && !anyKept) return null;
            if (n.mode == IxNames.Mode.UNMAPPED) return null;
            Field[] f = new Field[CHAIN_KEYS.length];
            for (int i = 0; i < f.length; i++) {
                f[i] = n.fieldOf(loader, CHAIN_KEYS[i]);
                if (f[i] != null) continue;
                if (!mappedBuild) return null;
                return "chain:mapped-unresolved:" + shortKey(CHAIN_KEYS[i]) + "(" + n.status(CHAIN_KEYS[i]) + ")";
            }
            Field nodes = f[0], head = f[1], tail = f[2], outer = f[3], inner = f[4];
            Field child = f[5], parent = f[6], coordinator = f[7];
            Class<?> chain = nodes.getType(), mod = head.getType(), coord = outer.getType();
            String bad = null;
            if (!nodes.getDeclaringClass().isAssignableFrom(nodeClass)) bad = "nodes-owner";
            else if (head.getDeclaringClass() != chain || tail.getDeclaringClass() != chain
                    || outer.getDeclaringClass() != chain || inner.getDeclaringClass() != chain) bad = "chain-owner";
            else if (!mod.isAssignableFrom(tail.getType())) bad = "tail-type";
            else if (child.getDeclaringClass() != mod || parent.getDeclaringClass() != mod
                    || coordinator.getDeclaringClass() != mod) bad = "modifier-owner";
            else if (child.getType() != mod || parent.getType() != mod) bad = "link-type";
            else if (!coord.isAssignableFrom(coordinator.getType())) bad = "modifier-coordinator";
            else if (!coordinatorClass(coord, nodeClass)) bad = "coordinator-shape";
            else if (inner.getType() == coord || !coord.isAssignableFrom(inner.getType())) bad = "inner-type";
            else if (nodes.get(root) == null) bad = "root-chain-null";
            if (bad != null) return "chain:mapped-mismatch:" + bad;
            chainField = nodes; headField = head; tailField = tail; outerField = outer; innerField = inner;
            coordClass = coord; modClass = mod;
            modChild = child; modParent = parent; modCoord = coordinator;
            Field sentinel = n.fieldOf(loader, NODE_CHAIN + "#sentinelHead");
            sentinelField = sentinel != null && sentinel.getDeclaringClass() == chain && sentinel != tail ? sentinel : null;
            names = "mapped";
            return "";
        }

        /**
         * Every sampled node with modifiers walks head to tail along the mapped child link, parent
         * reciprocal at each step, ending on tail (whose child is null), never on the sentinel. At
         * least one such node must exist.
         */
        boolean verifyMappedModifiers(Object root) throws IllegalAccessException {
            int verified = 0;
            for (Object n : sample(root, 512)) {
                Object chain = get(chainField, n);
                Object head = get(headField, chain), tail = get(tailField, chain);
                if (head == null || tail == null) return false;
                if (head == tail) continue;
                Object sentinel = get(sentinelField, chain);
                Object cursor = head;
                int i = 0;
                for (; cursor != tail && i < 256; i++) {
                    Object next = modChild.get(cursor);
                    if (next == null || next == cursor || next == sentinel || modParent.get(next) != cursor) return false;
                    cursor = next;
                }
                if (cursor != tail || modChild.get(tail) != null) return false;
                verified++;
            }
            return verified > 0;
        }

        private static String shortKey(String key) {
            int dot = key.lastIndexOf('.');
            return dot < 0 ? key : key.substring(dot + 1);
        }
    }
}
