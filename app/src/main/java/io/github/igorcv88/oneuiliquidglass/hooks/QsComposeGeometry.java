package io.github.igorcv88.oneuiliquidglass.hooks;

import android.graphics.Outline;
import android.graphics.Rect;
import java.lang.reflect.Method;

/** Reads the Compose coordinate and graphics-layer state on the UI thread. */
final class QsComposeGeometry {
    private static final int MAX_ANCESTORS = 48;

    private QsComposeGeometry() {}

    static Object coordinator(Object node) {
        return Reflect.read(node, "coordinator");
    }

    private static Object parent(Object coordinator) {
        return Reflect.read(coordinator, "wrappedBy");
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
        if ((int) (packed >>> 32) != width + 2 * inset || (int) packed != height + 2 * inset) return false;
        try {
            Method outer = localToRoot(outside.getClass()), inner = localToRoot(inside.getClass());
            if (outer == null || inner == null) return false;
            long a = (Long) outer.invoke(outside, 0L), b = (Long) inner.invoke(inside, 0L);
            return alignedInset(Float.intBitsToFloat((int) (b >>> 32)) - Float.intBitsToFloat((int) (a >>> 32)),
                    Float.intBitsToFloat((int) b) - Float.intBitsToFloat((int) a), inset);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    static boolean alignedInset(float x, float y, int inset) {
        return Math.abs(x - inset) <= 1f && Math.abs(y - inset) <= 1f;
    }

    static float alpha(Object node) {
        float alpha = 1f;
        Object coordinator = coordinator(node);
        Object layout = Reflect.read(coordinator, "layoutNode");
        if (Boolean.FALSE.equals(get(coordinator, "isAttached"))
                || Boolean.FALSE.equals(get(layout, "isPlaced"))) return 0f;
        for (int i = 0; coordinator != null && i < MAX_ANCESTORS; i++, coordinator = parent(coordinator)) {
            Object layer = Reflect.read(coordinator, "layer");
            Object source = Reflect.read(layer, "graphicsLayer");
            if (source == null) source = Reflect.read(layer, "renderNode");
            if (source == null) continue;
            Object value = get(source, "getAlpha");
            if (value instanceof Number) alpha *= ((Number) value).floatValue();
            if (alpha <= 0f) return 0f;
        }
        return Float.isFinite(alpha) ? Math.max(0f, Math.min(1f, alpha)) : 0f;
    }

    static final class Traversal {
        private final java.util.IdentityHashMap<Object, AlphaPath> parents = new java.util.IdentityHashMap<>();
        private final java.util.IdentityHashMap<Object, Float> nodes = new java.util.IdentityHashMap<>();
        private final java.util.IdentityHashMap<Object, AlphaLink> links = new java.util.IdentityHashMap<>();
        private record AlphaLink(Object parent, float own) {}
        int layersRead, cacheHits, depthLimits;

        private static final class AlphaPath {
            final float alpha;
            final int length;
            AlphaPath(float alpha, int length) { this.alpha = alpha; this.length = length; }
        }
        private static final AlphaPath END = new AlphaPath(1f, 0);

        void reset() {
            parents.clear();
            nodes.clear();
            links.clear();
        }

        float alpha(Object node) {
            Float known = nodes.get(node);
            if (known != null) { cacheHits++; return known; }
            Object coordinator = coordinator(node);
            Object layout = Reflect.read(coordinator, "layoutNode");
            Object attached = get(coordinator, "isAttached$1");
            if (attached == null) attached = get(coordinator, "isAttached");
            float alpha = Boolean.FALSE.equals(attached)
                    || Boolean.FALSE.equals(get(layout, "isPlaced")) ? 0f : chain(coordinator, 0).alpha;
            alpha = Float.isFinite(alpha) ? Math.max(0f, Math.min(1f, alpha)) : 0f;
            nodes.put(node, alpha);
            return alpha;
        }

        private AlphaPath chain(Object coordinator, int depth) {
            if (coordinator == null) return END;
            if (depth >= MAX_ANCESTORS) { depthLimits++; return END; }
            AlphaPath known = parents.get(coordinator);
            if (known != null && known.length <= MAX_ANCESTORS - depth) { cacheHits++; return known; }
            AlphaLink link = links.get(coordinator);
            if (link == null) {
                layersRead++;
                Object layer = Reflect.read(coordinator, "layer");
                Object source = Reflect.read(layer, "graphicsLayer");
                if (source == null) source = Reflect.read(layer, "renderNode");
                Object value = Reflect.read(Reflect.read(source, "impl"), "alpha");
                if (!(value instanceof Number)) value = get(source, "getAlpha");
                float own = value instanceof Number ? ((Number) value).floatValue() : 1f;
                link = new AlphaLink(parent(coordinator), own);
                links.put(coordinator, link);
            }
            float own = link.own;
            int beforeLimit = depthLimits;
            AlphaPath suffix = own <= 0f ? END : chain(link.parent, depth + 1);
            AlphaPath path = new AlphaPath(own * suffix.alpha, suffix.length + 1);
            if (depthLimits == beforeLimit && Float.isFinite(path.alpha)) parents.put(coordinator, path);
            return path;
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
                if (shape.getRect(scratch) && aligned(scratch.left, scratch.top, scratch.right, scratch.bottom, width, height))
                    return shape.getRadius();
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
        return left == 0f && top == 0f && right == width && bottom == height;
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
