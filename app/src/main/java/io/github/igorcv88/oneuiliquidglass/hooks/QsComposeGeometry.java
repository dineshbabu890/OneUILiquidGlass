package io.github.igorcv88.oneuiliquidglass.hooks;

import android.graphics.Outline;
import android.graphics.Rect;
import java.lang.reflect.Method;

/** Reads the Compose coordinate and graphics-layer state on the UI thread. */
final class QsComposeGeometry {
    static final int MAX_ANCESTORS = 128;

    private QsComposeGeometry() {}

    static Object coordinator(Object node) {
        return Reflect.read(node, "coordinator");
    }

    // Bimorphic fast-path cache for the two hot Compose NodeCoordinator subclasses
    // (InnerNodeCoordinator & LayoutModifierNodeCoordinator), avoiding ConcurrentHashMap lookups
    // on ~65-level ancestor walks at 120 Hz.
    private static volatile Class<?> coordTypeA, coordTypeB;
    private static volatile java.lang.reflect.Field wrappedByA, wrappedByB, layerA, layerB;
    private static volatile Class<?> lastLayerType, lastSourceType, lastImplType;
    private static volatile java.lang.reflect.Field lastGraphicsLayer, lastImpl, lastImplAlpha;

    private static java.lang.reflect.Field coordField(Class<?> type, boolean wantLayer) {
        if (type == coordTypeA) return wantLayer ? layerA : wrappedByA;
        if (type == coordTypeB) return wantLayer ? layerB : wrappedByB;
        java.lang.reflect.Field wb = Reflect.field(type, "wrappedBy");
        java.lang.reflect.Field ly = Reflect.field(type, "layer");
        if (coordTypeA == null) {
            wrappedByA = wb; layerA = ly; coordTypeA = type;
        } else {
            wrappedByB = wb; layerB = ly; coordTypeB = type;
        }
        return wantLayer ? ly : wb;
    }

    private static Object parent(Object coordinator) {
        if (coordinator == null) return null;
        java.lang.reflect.Field f = coordField(coordinator.getClass(), false);
        if (f == null) return null;
        try { return f.get(coordinator); }
        catch (IllegalAccessException | RuntimeException e) { return null; }
    }

    private static Object layerOf(Object coordinator) {
        if (coordinator == null) return null;
        java.lang.reflect.Field f = coordField(coordinator.getClass(), true);
        if (f == null) return null;
        try { return f.get(coordinator); }
        catch (IllegalAccessException | RuntimeException e) { return null; }
    }

    private static final java.util.concurrent.ConcurrentHashMap<Class<?>, java.util.Optional<Method>> LOCAL_TO_ROOT =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static Method localToRoot(Class<?> type) {
        return LOCAL_TO_ROOT.computeIfAbsent(type, key -> {
            for (Method method : key.getMethods()) {
                if (method.getName().startsWith("localToRoot-") && method.getReturnType() == long.class
                        && method.getParameterCount() == 1 && method.getParameterTypes()[0] == long.class)
                    return java.util.Optional.of(method);
            }
            return java.util.Optional.empty();
        }).orElse(null);
    }

    static boolean surrounds(Object outlineNode, Object innerNode, int width, int height, int inset) {
        Object outside = coordinator(outlineNode), inside = coordinator(innerNode);
        if (outside == null || inside == null || outside == inside || inset <= 0) return false;
        Object size = get(outside, "getSize-YbymL2g");
        if (!(size instanceof Long)) return false;
        long packed = (Long) size;
        if (!popupSizeMatches((int) (packed >>> 32), (int) packed, width, height, inset)) return false;
        try {
            Method outer = localToRoot(outside.getClass()), inner = localToRoot(inside.getClass());
            if (outer == null || inner == null) return false;
            int bits = Float.floatToRawIntBits(inset);
            long localInset = ((long) bits << 32) | (bits & 0xffffffffL);
            long expected = (Long) outer.invoke(outside, localInset);
            long actual = (Long) inner.invoke(inside, 0L);
            return alignedPopupOrigin(expected, actual);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    static boolean popupSizeMatches(int outerW, int outerH, int width, int height, int inset) {
        // Independent rounding at the end of the same Compose transition can differ by one px.
        return inset > 0 && width > 0 && height > 0
                && Math.abs(outerW - width - 2 * inset) <= 1
                && Math.abs(outerH - height - 2 * inset) <= 1;
    }

    static boolean alignedPopupOrigin(long expected, long actual) {
        return alignedInset(Float.intBitsToFloat((int) (actual >>> 32))
                        - Float.intBitsToFloat((int) (expected >>> 32)),
                Float.intBitsToFloat((int) actual) - Float.intBitsToFloat((int) expected), 0);
    }

    static long rootOrigin(Object node) {
        Object coord = coordinator(node);
        if (coord == null) return Long.MIN_VALUE;
        Method m = localToRoot(coord.getClass());
        if (m == null) return Long.MIN_VALUE;
        try { return (Long) m.invoke(coord, 0L); }
        catch (ReflectiveOperationException | RuntimeException e) { return Long.MIN_VALUE; }
    }

    static boolean alignedInset(float x, float y, int inset) {
        return Math.abs(x - inset) <= 1f && Math.abs(y - inset) <= 1f;
    }

    static float alpha(Object node) {
        float alpha = 1f;
        Object coordinator = coordinator(node);
        Object layout = Reflect.read(coordinator, "layoutNode");
        if (Boolean.FALSE.equals(attached(coordinator))
                || Boolean.FALSE.equals(get(layout, "isPlaced"))) return 0f;
        for (int i = 0; coordinator != null && i < MAX_ANCESTORS; i++, coordinator = parent(coordinator)) {
            alpha *= ownAlpha(coordinator);
            if (alpha <= 0f) return 0f;
        }
        return Float.isFinite(alpha) ? Math.max(0f, Math.min(1f, alpha)) : 0f;
    }

    private static Object attached(Object coordinator) {
        Object value = get(coordinator, "isAttached$1");
        return value != null ? value : get(coordinator, "isAttached");
    }

    private static float ownAlpha(Object coordinator) {
        Object layer = layerOf(coordinator);
        if (layer == null) return 1f;
        Object source = fastRead(layer, "graphicsLayer", 0);
        if (source == null) source = Reflect.read(layer, "renderNode");
        if (source == null) return 1f;
        Object impl = fastRead(source, "impl", 1);
        Object value = impl == null ? null : fastRead(impl, "alpha", 2);
        if (!(value instanceof Number)) value = get(source, "getAlpha");
        return value instanceof Number ? ((Number) value).floatValue() : 1f;
    }

    private static Object fastRead(Object target, String name, int slot) {
        Class<?> type = target.getClass();
        java.lang.reflect.Field f;
        if (slot == 0) {
            f = type == lastLayerType ? lastGraphicsLayer : null;
            if (f == null) { f = Reflect.field(type, name); if (f != null) { lastGraphicsLayer = f; lastLayerType = type; } }
        } else if (slot == 1) {
            f = type == lastSourceType ? lastImpl : null;
            if (f == null) { f = Reflect.field(type, name); if (f != null) { lastImpl = f; lastSourceType = type; } }
        } else {
            f = type == lastImplType ? lastImplAlpha : null;
            if (f == null) { f = Reflect.field(type, name); if (f != null) { lastImplAlpha = f; lastImplType = type; } }
        }
        if (f == null) return null;
        try { return f.get(target); }
        catch (IllegalAccessException | RuntimeException e) { return null; }
    }

    static final class Traversal {
        private final java.util.IdentityHashMap<Object, Float> nodes = new java.util.IdentityHashMap<>();
        private final java.util.IdentityHashMap<Object, AlphaLink> links = new java.util.IdentityHashMap<>();
        private final AlphaLink[] path = new AlphaLink[MAX_ANCESTORS];
        int layersRead, cacheHits, depthLimits;

        private static final class AlphaLink {
            final Object parent;
            final float own;
            int length;
            float product;

            AlphaLink(Object parent, float own) { this.parent = parent; this.own = own; }
        }

        void reset() {
            nodes.clear();
            links.clear();
        }

        float alpha(Object node) {
            Float known = nodes.get(node);
            if (known != null) { cacheHits++; return known; }
            Object coordinator = coordinator(node);
            Object layout = Reflect.read(coordinator, "layoutNode");
            float alpha = Boolean.FALSE.equals(attached(coordinator))
                    || Boolean.FALSE.equals(get(layout, "isPlaced")) ? 0f : chain(coordinator);
            alpha = Float.isFinite(alpha) ? Math.max(0f, Math.min(1f, alpha)) : 0f;
            nodes.put(node, alpha);
            return alpha;
        }

        private float chain(Object coordinator) {
            int depth = 0;
            int length = 0;
            float product = 1f;
            boolean complete = true;
            while (coordinator != null) {
                if (depth == MAX_ANCESTORS) {
                    depthLimits++;
                    complete = false;
                    break;
                }
                AlphaLink link = links.get(coordinator);
                if (link == null) {
                    layersRead++;
                    link = new AlphaLink(parent(coordinator), ownAlpha(coordinator));
                    links.put(coordinator, link);
                }
                if (link.length > 0 && link.length <= MAX_ANCESTORS - depth) {
                    cacheHits++;
                    product = link.product;
                    length = link.length;
                    break;
                }
                path[depth++] = link;
                if (link.own <= 0f) break;
                coordinator = link.parent;
            }
            while (depth > 0) {
                AlphaLink link = path[--depth];
                path[depth] = null;
                product *= link.own;
                length++;
                if (complete && Float.isFinite(product)) {
                    link.product = product;
                    link.length = length;
                }
            }
            return product;
        }
    }

    static float roundedClip(Object node, int width, int height, Rect scratch) {
        Object coordinator = coordinator(node);
        // Both the node's layer and a same-size wrapper can carry the clip.
        for (int i = 0; coordinator != null && i < MAX_ANCESTORS; i++, coordinator = parent(coordinator)) {
            Object layer = Reflect.read(coordinator, "layer");
            if (layer == null) continue;
            Object source = Reflect.read(layer, "graphicsLayer");
            if (source == null) source = Reflect.read(layer, "renderNode");
            Object clip = Reflect.read(source, "clip");
            if (clip == null) clip = Reflect.read(Reflect.read(source, "impl"), "clip");
            if (clip == null) clip = get(source, "getClip");
            if (clip == null) clip = get(source, "getClipToOutline");
            Object resolver = Reflect.read(layer, "outlineResolver");
            if (clip == null) clip = Reflect.read(resolver, "isClipping");
            if (clip == null) clip = Reflect.read(coordinator, "isClipping");
            if (!Boolean.TRUE.equals(clip)) continue;
            Object outline = get(resolver, "getOutline");
            if (outline == null) outline = Reflect.read(resolver, "cachedOutline");
            if (outline instanceof Outline) {
                Outline shape = (Outline) outline;
                if (shape.getRect(scratch) && aligned(scratch.left, scratch.top, scratch.right, scratch.bottom, width, height)) {
                    float r = shape.getRadius();
                    if (r > 0f) return r;
                }
            }
            Object shape = get(source, "getOutline");
            if (shape == null) shape = Reflect.read(layer, "outline");
            if (shape == null) shape = Reflect.read(resolver, "outline");
            Object roundRect = Reflect.read(shape, "roundRect");
            if (roundRect == null || !aligned(number(roundRect, "left"), number(roundRect, "top"),
                    number(roundRect, "right"), number(roundRect, "bottom"), width, height)) continue;
            float radius = corner(roundRect, "topLeftCornerRadius");
            if (radius > 0f && radius == corner(roundRect, "topRightCornerRadius")
                    && radius == corner(roundRect, "bottomLeftCornerRadius")
                    && radius == corner(roundRect, "bottomRightCornerRadius")) return radius;
        }
        return -1f;
    }

    static boolean aligned(float left, float top, float right, float bottom, int width, int height) {
        return Math.abs(left) <= 1f && Math.abs(top) <= 1f
                && Math.abs(right - width) <= 1f && Math.abs(bottom - height) <= 1f;
    }

    private static float number(Object instance, String name) {
        Object value = Reflect.read(instance, name);
        return value instanceof Number ? ((Number) value).floatValue() : Float.NaN;
    }

    private static float corner(Object instance, String name) {
        Object value = Reflect.read(instance, name);
        if (!(value instanceof Long)) return -1f;
        long packed = (Long) value;
        if ((int) (packed >>> 32) != (int) packed) return -1f;
        return Float.intBitsToFloat((int) packed);
    }

    private static Object get(Object source, String name) {
        if (source == null) return null;
        Method method = Reflect.method(source.getClass(), name);
        if (method == null) return null;
        try { return method.invoke(source); }
        catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }
}
