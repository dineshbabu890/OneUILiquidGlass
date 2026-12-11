package io.github.igorcv88.oneuiliquidglass.hooks;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.BackgroundBlurBridge;
import io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;

/**
 * Backdrop-dependent edge light for the Quick Settings containers, drawn by the compositor
 * (sfhook profile 3, debug.oulg.sf.optics >= 10). The module's Compose path recolours Samsung's
 * containers but has no pixels of what is behind the shade window; the compositor has them. Each
 * glass container gets a blur region tagged for profile 3, which the rewritten shader turns into
 * light entering from the outline (deeper the brighter the backdrop right behind it) and, from
 * library v0.27 (optics 11), a refraction of the backdrop over the outline's bevel; past the bevel
 * the region is transparent. The module's basal rim and veil stay as they are, so without the
 * compositor (APK only) nothing changes.
 *
 * <p>The region is drawn from the container's own background node (BackgroundNode.draw), inside
 * Compose's display list: its RenderNode follows every layout, scroll and transform of the
 * container. It covers the container's outer box, the background's inner box grown by Samsung's
 * outline width, with the outer box's corner radius, so the light band lies on the rim Compose
 * draws. What the region does not follow is alpha (a blur region ignores the alpha of whoever
 * draws it): the panel's fade is the expansion fraction and its ancestors' view alpha, read before
 * each frame of the window; a scaled ancestor removes the light, since the tag needs whole pixels.</p>
 *
 * <p>Lifecycle: a BackgroundBlurDrawable stays in its ViewRootImpl's aggregator (a strong set) while
 * it is visible with a non-zero alpha and radius, even after its RenderNode stops being drawn (it
 * then sends an empty rect). So every region is released (BackgroundBlurBridge.release: radius 0,
 * invisible, alpha 0) when its node is detached, rebound to another element, replaced, when the
 * effect is switched off, and when a hook fails. A transient fade keeps alpha >= 1 instead: a
 * zero-alpha drawable skips its draw, and the region would stay missing when the panel fades back
 * in without this display list being recorded again.</p>
 */
final class QuickSettingsEdgeLight {
    private static final int MIN_OPTICS = 10;
    /** Containers recoloured in one composition are bound in the same frame; more is a leak. */
    private static final int MAX_PENDING_ELEMENTS = 256;
    private final ClassLoader loader;
    final QsDetailProbe detailProbe = new QsDetailProbe();
    private final BooleanSupplier enabled, option, master;
    private final QuickSettingsEdgeDiagnostics diagnostic =
            new QuickSettingsEdgeDiagnostics(s -> Probe.log("QS_EDGE_STATUS", s));
    /**
     * BackgroundElements the recolouring built for a glass container. By identity: the element's
     * equals() compares colour, brush, alpha and shape, and every container's background is the
     * same veil on a RectangleShape, so a hash map would merge them all (and match any equal
     * background elsewhere in SystemUI).
     */
    private final WeakIdentityMap<Object, Spec> elements = new WeakIdentityMap<>();
    private final WeakIdentityMap<Object, Spec> knownElements = new WeakIdentityMap<>();
    private final QsComposeGeometry.Traversal traversal = new QsComposeGeometry.Traversal();
    private boolean firstRegionObserved;
    private long traversalSamples, traversalNanos, compatibleRebinds, parkedTags;
    private long sfDrawCalls, sfDrawSampleNanos, agslDrawCalls, agslDrawSampleNanos;
    /** Background nodes currently drawing one of those elements (Modifier.Node: identity equals). */
    private final Map<Object, Edge> nodes = new WeakHashMap<>();
    private WeakReference<View> host = new WeakReference<>(null);
    private Object adapter;
    private Method getSize, getDensity, drawContext, contextCanvas, toPx, flowValue;
    private Field nativeCanvas, topStart, expansionField;
    /** topEnd, bottomEnd, bottomStart: read only for the bounded geometry trace (asymmetry check). */
    private Field[] otherCorners;

    /** The four corners in px (topStart, topEnd, bottomEnd, bottomStart), for the trace only. */
    private String corners(Object shape, Object scope, long outer) {
        if (otherCorners == null) return "na";
        StringBuilder b = new StringBuilder();
        try {
            b.append(toPx.invoke(topStart.get(shape), scope, outer));
            for (Field f : otherCorners) b.append('/').append(toPx.invoke(f.get(shape), scope, outer));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { return "na"; }
        return b.toString();
    }
    private ViewTreeObserver.OnPreDrawListener preDraw;
    private ViewTreeObserver observed;
    private int alpha = 255;
    private int blurPx = QuickSettingsGlass.EDGE_BLUR_PX;
    /** Last expansion read (-1: none, or unreadable), for the log; 0 = closed, 1 = open is assumed. */
    private float lastExpansion = -1f;
    private boolean ready, logged, compositorBroken, visible;
    private long hostGeneration;
    private final QsOpticsCoverage coverage = new QsOpticsCoverage((event, detail) -> {
        if (!event.equals("QS_OPTICS_PATH") || Probe.trace) Probe.log(event, detail);
    });
    synchronized QsOpticsCoverage.Token selected(String role) { return coverage.select(role); }
    private final ThreadLocal<DrawFrame> drawing = new ThreadLocal<>();
    /** LayoutNodeDrawScope.drawContent, when hooked, places optics between background and content. */
    private boolean contentBoundary;
    private static final class DrawFrame {
        final Object node, scope;
        boolean consumed, nativeFillSuppressed;
        float detailRadius = -1f;
        DrawFrame(Object node, Object scope) { this.node=node; this.scope=scope; }
    }
    private float ancestorAlpha, edgeFade;
    private WeakReference<View> fadeHost = new WeakReference<>(null);
    private boolean shown, scaled;
    /**
     * A slider is being dragged: Samsung fades every other control with a Compose layer alpha,
     * which a blur region does not see, so their edge regions stayed on screen as empty glass
     * outlines over the home screen (device screenshot, 28/10). While suppressed every region is
     * released (radius 0, invisible, alpha 0: gone from the compositor, not just dimmed) and no
     * draw creates one; when the finger lifts, {@link #restored} recomposes the containers, whose
     * next draw builds the regions again (the same path as switching the effect on).
     */
    private boolean suppressed;
    private Runnable restored = () -> {};
    void onRestore(Runnable r) { restored = r == null ? () -> {} : r; }
    /** Whether regions may exist now (tests and diagnostics). */
    synchronized boolean suppressed() { return suppressed; }
    private View.OnAttachStateChangeListener attachListener;
    private Runnable settledSnapshot;

    /** A recoloured container background: its element, its shape and Samsung's outline width (dp). */
    private static final class Spec {
        final WeakReference<Object> element;
        final Object shape;
        final float border, outer;
        final QsOpticsCoverage.Token token;
        Spec(Object element, Object shape, float border, float outer, QsOpticsCoverage.Token token) {
            this.token = token;
            this.element = new WeakReference<>(element); this.shape = shape; this.border = border; this.outer = outer;
        }
    }

    /**
     * The shape each box (BoxWithOutline restart scope) was last composed with. The inner box is
     * clip(shape).background(colour) over RectangleShape, so BackgroundElement does not carry the
     * shape: when Samsung changes only the shape (QS opening: 70 -> 144.807 px on a 652x282
     * capsule, R5 trace), Compose keeps the BackgroundNode and its element and never calls update.
     * The spec registered at the first composition then kept the old corner for the compositor
     * region and the AGSL optics, while Samsung's border and clip moved to the new one: two
     * contours (R5 physical validation). The border element is rebuilt on every composition with
     * the current shape, so it publishes the shape here and the box's node draws again.
     */
    private final Map<Object, Object> liveShapes = new WeakHashMap<>();
    private int shapeRefreshLogs;

    /** Composition (main thread): the shape {@code box} is drawn with now. */
    void shape(Object box, Object shape) {
        if (box == null || shape == null) return;
        List<Object> redraw = null;
        synchronized (this) {
            Object previous = liveShapes.put(box, shape);
            if (previous == null || previous == shape) return;
            for (Map.Entry<Object, Edge> en : nodes.entrySet()) {
                Edge e = en.getValue();
                java.lang.ref.WeakReference<Object> ref = e.spec.token.box;
                if (ref == null || ref.get() != box || en.getKey() == null) continue;
                if (redraw == null) redraw = new ArrayList<>();
                redraw.add(en.getKey());
                e.geometryReports = 0;
                if (shapeRefreshLogs < 32) {
                    shapeRefreshLogs++;
                    Probe.log("QS_SHAPE_REFRESH", "session=" + coverage.session() + " id=" + e.spec.token.id
                            + " role=" + e.spec.token.role + " registered=" + identity(e.spec.shape)
                            + " previous=" + identity(previous) + " current=" + identity(shape));
                }
            }
        }
        if (redraw == null || invalidateDraw == null) return;
        for (Object node : redraw) {
            try { invalidateDraw.invoke(null, node); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError ex) { Probe.error("QS_SHAPE_REFRESH_FAILED", ex); return; }
        }
    }

    /** The shape this edge's box is drawn with now; the registered one until the box reports. */
    private synchronized Object shapeOf(Edge e) {
        java.lang.ref.WeakReference<Object> ref = e.spec.token.box;
        Object box = ref == null ? null : ref.get();
        Object live = box == null ? null : liveShapes.get(box);
        return live != null ? live : e.spec.shape;
    }

    private final class Edge {
        Spec spec;
        BackgroundBlurBridge bridge;
        int lastGeometryW = -1, lastGeometryH = -1, geometryReports;
        float lastGeometryRadius = -1f, lastGeometryTag = -1f;
        Object root;
        float tag = -1f;
        final Rect clipBounds = new Rect();
        final Rect region = new Rect();
        final float[] regionRadii = new float[8];
        boolean drawn, invalidTag, clipRetryPosted, brightnessFillReported, awaitingVisibleDraw;
        /** Report malformed Compose corner geometry at most once for this bound node. */
        boolean invalidCornerReported;
        Edge(Spec spec) { this.spec = spec; }
        void park() {
            if (bridge != null && bridge.drawable.getAlpha() != 0) bridge.drawable.setAlpha(0);
        }

        void release() {
            if (bridge != null) {
                bridge.release();
                if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.REGION_RELEASED))
                    diagnostic.event(QuickSettingsEdgeDiagnostics.Event.REGION_RELEASED, "");
            }
            bridge = null; root = null; tag = -1f; drawn = false;
        }
    }

    QuickSettingsEdgeLight(ClassLoader loader, BooleanSupplier enabled,
            BooleanSupplier option, BooleanSupplier master) {
        this.loader = loader;
        this.enabled = enabled;
        this.option = option;
        this.master = master;
    }

    synchronized void install(Class<?> backgroundElement) {
        String member = "Compose classes";
        try {
            Class<?> node = Class.forName("androidx.compose.foundation.BackgroundNode", false, loader);
            Class<?> scope = Class.forName("androidx.compose.ui.graphics.drawscope.DrawScope", false, loader);
            Class<?> density = Class.forName("androidx.compose.ui.unit.Density", false, loader);
            Class<?> cornerSize = Class.forName("androidx.compose.foundation.shape.CornerSize", false, loader);
            Class<?> cornerShape = Class.forName("androidx.compose.foundation.shape.CornerBasedShape", false, loader);
            Class<?> nodeBase = Class.forName("androidx.compose.ui.Modifier$Node", false, loader);
            member = "DrawScope.getSize-NH-jbRc";
            getSize = scope.getMethod("getSize-NH-jbRc");
            member = "Density.getDensity";
            getDensity = density.getMethod("getDensity");
            member = "DrawScope.getDrawContext";
            drawContext = scope.getMethod("getDrawContext");
            member = "DrawContext.getCanvas";
            contextCanvas = drawContext.getReturnType().getMethod("getCanvas");
            member = "CornerSize.toPx-TmRCtEA";
            toPx = cornerSize.getMethod("toPx-TmRCtEA", density, long.class);
            member = "CornerBasedShape.topStart";
            topStart = cornerShape.getDeclaredField("topStart");
            topStart.setAccessible(true);
            try {
                otherCorners = new Field[] {cornerShape.getDeclaredField("topEnd"),
                        cornerShape.getDeclaredField("bottomEnd"), cornerShape.getDeclaredField("bottomStart")};
                for (Field f : otherCorners) f.setAccessible(true);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { otherCorners = null; }
            member = "AndroidCanvas.internalCanvas";
            nativeCanvas = Class.forName("androidx.compose.ui.graphics.AndroidCanvas", false, loader)
                    .getDeclaredField("internalCanvas");
            nativeCanvas.setAccessible(true);
            member = "BackgroundElement.create";
            Class<?> contentScope = Class.forName("androidx.compose.ui.graphics.drawscope.ContentDrawScope", false, loader);
            QsNodeAbi abi = QsNodeAbi.resolve(backgroundElement, node, contentScope);
            Method create = abi.create, update = abi.update, draw = abi.draw;
            member = "Modifier.Node.markAsDetached$ui";
            Method detach = nodeBase.getDeclaredMethod("markAsDetached$ui");
            // BackgroundNode.draw paints the background then invokes this concrete drawContent.
            // Intercept only that exact scope/frame, before it enters descendants.
            // Optional: if absent/inlined, draw a bevel-only overlay after BackgroundNode.draw.
            // Drawing at the start can be hidden by Samsung's background and falsely report success.
            Method drawContent = null;
            try {
                drawContent = Class.forName("androidx.compose.ui.node.LayoutNodeDrawScope", false, loader)
                        .getDeclaredMethod("drawContent");
            } catch (ReflectiveOperationException | LinkageError e) {
                Probe.log("QS_HOOK_STATUS", "family=optics step=drawContent ready=false fallback=after-node-rim error="
                        + e.getClass().getSimpleName());
            }
            try {
                Class<?> drawNode = Class.forName("androidx.compose.ui.node.DrawModifierNode", false, loader);
                invalidateDraw = Class.forName("androidx.compose.ui.node.DrawModifierNodeKt", false, loader)
                        .getMethod("invalidateDraw", drawNode);
            } catch (ReflectiveOperationException | LinkageError e) { invalidateDraw = null; }
            member = "Xposed hooks";
            XposedBridge.hookMethod(create, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) { bind(p.thisObject, p.getResult()); }
            });
            XposedBridge.hookMethod(update, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) { bind(p.thisObject, p.args[0]); }
            });
            XposedBridge.hookMethod(detach, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) { unbind(p.thisObject); }
            });
            boolean boundaryHooked = false;
            if (drawContent != null) try {
                XposedBridge.hookMethod(drawContent, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        DrawFrame f = drawing.get();
                        if (f == null || f.consumed || f.scope != p.thisObject) return;
                        f.consumed = true;
                        optics(f.node, f.scope);
                    }
                });
                boundaryHooked = true;
            } catch (RuntimeException | LinkageError ex) {
                Probe.log("QS_HOOK_STATUS", "family=optics step=drawContent ready=false fallback=after-node-rim error="
                        + ex.getClass().getSimpleName());
            }
            XposedBridge.hookMethod(draw, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    p.setObjectExtra("qsEdgePrevious", drawing.get());
                    if (nodes.containsKey(p.thisObject)) drawing.set(new DrawFrame(p.thisObject, p.args[0]));
                    else drawing.remove();
                    if (draw(p.thisObject, p.args[0])) {
                        Field color = Reflect.field(p.thisObject.getClass(), "color");
                        if (color != null && color.getType() == long.class) {
                            try {
                                p.setObjectExtra("qsNativeColor", color.getLong(p.thisObject));
                                color.setLong(p.thisObject, 0x00ffffff00000000L);
                                DrawFrame frame = drawing.get();
                                if (frame != null) frame.nativeFillSuppressed = true;
                                Edge edge = nodes.get(p.thisObject);
                                if (Probe.trace && edge != null && !edge.brightnessFillReported
                                        && QsDetailOwner.BRIGHTNESS_ROLE.equals(edge.spec.token.role)) {
                                    edge.brightnessFillReported = true;
                                    Probe.log("QS_BRIGHTNESS_FILL_DRAW", "id=" + edge.spec.token.id
                                            + " native=0x" + Long.toHexString((Long) p.getObjectExtra("qsNativeColor"))
                                            + " submitted=0x" + Long.toHexString(color.getLong(p.thisObject)));
                                }
                            } catch (IllegalAccessException ignored) { }
                        }
                    }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    DrawFrame f = drawing.get();
                    if (f != null && !f.consumed) {
                        if (!p.hasThrowable()) {
                            // Guaranteed to be above Samsung's background. The optics draw clips
                            // itself to the bevel so a late draw cannot cover centre labels.
                            f.consumed = true;
                            optics(f.node, f.scope, true);
                        } else {
                            Edge e = nodes.get(f.node);
                            if (e != null) result(e.spec.token, false, "background-draw-threw");
                        }
                    }
                    Object nativeColor = p.getObjectExtra("qsNativeColor");
                    if (nativeColor instanceof Long) {
                        Field color = Reflect.field(p.thisObject.getClass(), "color");
                        try { if (color != null) color.setLong(p.thisObject, (Long) nativeColor); }
                        catch (IllegalAccessException ignored) { }
                    }
                    DrawFrame old = (DrawFrame) p.getObjectExtra("qsEdgePrevious");
                    if (old == null) drawing.remove(); else drawing.set(old);
                }
            });
            // Prevent an inlined drawContent from bypassing the optical layer boundary.
            try { XposedBridge.class.getMethod("deoptimizeMethod", java.lang.reflect.Member.class).invoke(null, draw); }
            catch (ReflectiveOperationException | RuntimeException ignored) { }
            contentBoundary = boundaryHooked;
            ready = true;
            Probe.log("QS_HOOK_STATUS", "family=optics step=" + (contentBoundary ? "drawContent" : "after-node-rim")
                    + " ready=true method=" + (contentBoundary ? drawContent.toGenericString() : draw.toGenericString()));
            Probe.log("QS_EDGE_READY", "draw=" + draw.toGenericString());
            Probe.log("QS_EDGE_STATUS", "phase=install ready=true host=" + (host.get() != null));
            active();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            if (e instanceof ClassNotFoundException) member = e.getMessage();
            Probe.log("QS_EDGE_STATUS", "phase=install ready=false member=" + member
                    + " error=" + e.getClass().getSimpleName());
            Probe.log("QS_OPTICS_STATUS", "ready=false step=" + member);
            Probe.error("QS_EDGE_INSTALL_FAILED", e);
        }
    }

    /** The recolouring built this element for a glass container of this shape and outline width. */
    synchronized void element(Object element, Object shape, float borderDp) { element(element, shape, borderDp, 1f); }

    synchronized void element(Object element, Object shape, float borderDp, float outer) {
        element(element, shape, borderDp, outer, selected("unknown"));
    }

    synchronized void element(Object element, Object shape, float borderDp, float outer, QsOpticsCoverage.Token token) {
        if (token == null) token = selected("unknown");
        if (!ready || shape == null && !QsDetailOwner.outer(token.role)) { coverage.stage(token, "fallback", "not-ready-or-shape"); return; }
        coverage.stage(token, "registered", "element=" + identity(element));
        if (elements.size() >= MAX_PENDING_ELEMENTS) {
            List<Object> keys = elements.keys();
            if (!keys.isEmpty()) elements.remove(keys.get(0));
            if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.PENDING_EVICTED))
                diagnostic.event(QuickSettingsEdgeDiagnostics.Event.PENDING_EVICTED, "limit=" + MAX_PENDING_ELEMENTS);
        }
        elements.put(element, new Spec(element, shape, borderDp, outer, token));
        if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.ELEMENT))
            diagnostic.event(QuickSettingsEdgeDiagnostics.Event.ELEMENT, "element=" + identity(element));
    }

    private final WeakIdentityMap<Object, Boolean> popupElements = new WeakIdentityMap<>();
    private final java.util.Set<Object> popupNodes = java.util.Collections.newSetFromMap(new WeakHashMap<>());

    synchronized void popupOutline(Object element) { popupElements.put(element, Boolean.TRUE); }

    private boolean popupInset(Object node, Edge edge, int width, int height, int inset) {
        if (!"container".equals(edge.spec.token.role) || inset <= 0) return false;
        for (Object outline : popupNodes)
            if (QsComposeGeometry.surrounds(outline, node, width, height, inset)) return true;
        return false;
    }

    /** SecQSPanelCompose.attachComposeView: the panel root and its expansion state. */
    synchronized void panel(Object controller) {
        diagnostic.begin("panel-attached");
        Object view = Reflect.read(controller, "view");
        Object a = Reflect.read(controller, "composeAdapter");
        View old = host.get();
        if (old != view) {
            unwatch(old);
            closeRegions("host-replaced");
            nodes.clear(); elements.clear(); knownElements.clear();
            hostGeneration++;
        }
        host = new WeakReference<>(view instanceof View ? (View) view : null);
        adapter = a;
        expansionField = null;
        flowValue = null;
        try {
            expansionField = a == null ? null : Reflect.field(a.getClass(), "expansionFraction");
            Object flow = expansionField == null ? null : expansionField.get(a);
            flowValue = flow == null ? null : flow.getClass().getMethod("getValue");
        } catch (ReflectiveOperationException | RuntimeException e) {
            flowValue = null;
        }
        Probe.log("QS_EDGE_PANEL", "host=" + (view instanceof View) + " expansion=" + (flowValue != null));
        Probe.log("QS_EDGE_STATUS", "phase=panel afterInstall=" + ready + " host=" + (view instanceof View)
                + " view=" + identity(view) + " adapter=" + (a != null)
                + " expansionReadable=" + (flowValue != null));
        if (view instanceof View) {
            View v = (View) view;
            if (old != view || attachListener == null) {
                attachListener = new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View v) { watch(v); }
                    @Override public void onViewDetachedFromWindow(View v) { detached(v); }
                };
                v.addOnAttachStateChangeListener(attachListener);
            }
            watch(v);
        }
        active();
        summary("snapshot");
    }

    private synchronized void bind(Object element, Object node) {
        if (node == null) return;
        detailProbe.bind(element, node);
        if (popupElements.get(element) != null) popupNodes.add(node);
        else popupNodes.remove(node);
        Spec s = elements.remove(element);
        Edge e = nodes.get(node);
        if (s != null) {
            knownElements.put(element, s);
        } else if (e == null || e.spec.element.get() != element) {
            Spec prior = knownElements.get(element);
            if (prior != null) {
                QsOpticsCoverage.Token token = selected(prior.token.role);
                token.box = prior.token.box;
                s = new Spec(element, prior.shape, prior.border, prior.outer, token);
                coverage.stage(token, "registered", "known-element-remount");
            }
        }
        // Compose can call update twice with the same element (typed and erased bridges).
        if (s == null && e != null && e.spec.element.get() == element) return;
        if (s == null) {
            // Ordinary Compose backgrounds are not QS candidates. Only diagnose misses while a QS
            // spec is pending or when this node previously belonged to us.
            if (e != null
                    && diagnostic.count(QuickSettingsEdgeDiagnostics.Event.ELEMENT_UNMATCHED))
                diagnostic.event(QuickSettingsEdgeDiagnostics.Event.ELEMENT_UNMATCHED,
                        "element=" + identity(element) + " node=" + identity(node) + " pending=" + elements.size());
            if (e != null) { releaseNode(e); nodes.remove(node); }
            return;
        }
        if (e != null && e.spec == s) return;
        if (e != null && e.spec.token.role.equals(s.token.role)) {
            e.park();
            e.awaitingVisibleDraw = false;
            e.spec = s;
            e.clipRetryPosted = false;
            compatibleRebinds++;
        } else {
            if (e != null) releaseNode(e);
            nodes.put(node, new Edge(s));
        }
        coverage.stage(s.token, "bound", "element=" + identity(element) + " node=" + identity(node));
        if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.BIND))
            diagnostic.event(QuickSettingsEdgeDiagnostics.Event.BIND,
                    "element=" + identity(element) + " node=" + identity(node));
    }

    private synchronized void unbind(Object node) {
        detailProbe.detach(node);
        popupNodes.remove(node);
        Edge e = nodes.isEmpty() ? null : nodes.remove(node);
        if (e != null) releaseNode(e);
    }

    private void releaseNode(Edge e) {
        e.release();
        if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.NODE_RELEASED))
            diagnostic.event(QuickSettingsEdgeDiagnostics.Event.NODE_RELEASED, "");
    }

    /** Runs on every pre-draw while inactive: no copy, and release() does not touch the map. */
    private void releaseAll() {
        for (Edge e : nodes.values()) if (e.bridge != null) e.release();
    }

    /** Compositor edge light wanted and possible: the option, the compositor and its profile 3. */
    private boolean active() {
        Tuning t = Tuning.get();
        boolean on = enabled.getAsBoolean();
        diagnostic.gate(ready, option.getAsBoolean(), master.getAsBoolean(), on,
                t.sfRefract, t.sfOptics, host.get() != null);
        return ready && !compositorBroken && on && t.sfRefract && t.sfOptics >= MIN_OPTICS && host.get() != null;
    }

    private synchronized boolean draw(Object node, Object scope) {
        Edge e = nodes.isEmpty() ? null : nodes.get(node);
        detailProbe.draw(node, scope, getSize, host.get(), e != null);
        if (e == null) return false;
        boolean sample = (++sfDrawCalls & 63) == 0;
        long started = sample ? android.os.SystemClock.elapsedRealtimeNanos() : 0L;
        try { return drawBound(node, scope, e); }
        finally {
            if (sample) sfDrawSampleNanos += android.os.SystemClock.elapsedRealtimeNanos() - started;
        }
    }

    private boolean drawBound(Object node, Object scope, Edge e) {
        // The media artwork already occupies the container: an independent SF blur contour
        // would create a second, wide halo. Its AGSL hairline follows the artwork exactly.
        if (!usesCompositor(e.spec.token.role)) { e.release(); return false; }
        if (!active() || suppressed) { e.release(); return false; }
        View v = host.get();
        if (fadeHost.get() != v) fade();
        if (edgeFade <= 0f) { e.release(); return false; }
        boolean outerDetail = QsDetailOwner.outer(e.spec.token.role);
        boolean popupCandidate = "container".equals(e.spec.token.role) && !popupNodes.isEmpty();
        int cachedAlpha = outerDetail ? 0 : edgeAlpha(edgeFade * traversal.alpha(node));
        if (!outerDetail && !popupCandidate && cachedAlpha == 0) {
            e.awaitingVisibleDraw = e.bridge != null;
            e.park();
            return false;
        }
        try {
            long size = (Long) getSize.invoke(scope);
            int w = Math.round(Float.intBitsToFloat((int) (size >>> 32))), h = Math.round(Float.intBitsToFloat((int) size));
            if (w <= 0 || h <= 0) {
                if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.INVALID_SIZE))
                    diagnostic.event(QuickSettingsEdgeDiagnostics.Event.INVALID_SIZE, "width=" + w + " height=" + h);
                e.release(); return false;
            }
            // Samsung pads the background's box by the outline width (Compose rounds it to px).
            int out = QuickSettingsGlass.edgeOutset(e.spec.border, (Float) getDensity.invoke(scope));
            boolean alignPopup = popupCandidate && popupInset(node, e, w, h, out);
            int nodeAlpha = alignPopup || outerDetail
                    ? edgeAlpha(edgeFade * QsComposeGeometry.alpha(node)) : cachedAlpha;
            if (nodeAlpha == 0) {
                e.awaitingVisibleDraw = e.bridge != null;
                e.park();
                return false;
            }
            int ow = w + 2 * out, oh = h + 2 * out;
            long outer = ((long) Float.floatToRawIntBits(ow) << 32) | (Float.floatToRawIntBits(oh) & 0xffffffffL);
            Object shape = shapeOf(e);
            Object corner = shape == null ? null : topStart.get(shape);
            float radius = corner == null ? -1f : (Float) toPx.invoke(corner, scope, outer);
            if (outerDetail || !(radius > out)) {
                float clip = QsComposeGeometry.roundedClip(node, w, h, e.clipBounds);
                if (clip > 0f) radius = clip + out;
                else if (outerDetail) retryDetailClip(node, e, v);
            }
            float[] envelope = QuickSettingsGlass.envelope(ow, oh, e.spec.outer);
            if (e.spec.outer < 1f) radius = Math.min(envelope[2]-envelope[0], envelope[3]-envelope[1])/2f;
            float requestedRadius = radius;
            // CornerSize.toPx is not the final Compose RoundRect radius. In landscape a
            // 225 px request on a 231 px high box loses the fractional tag if Skia clamps it.
            // Resolve against the *rounded integer bounds actually sent*, not the grid cell.
            int left = Math.round(-out + envelope[0]), top = Math.round(-out + envelope[1]);
            int right = Math.round(-out + envelope[2]), bottom = Math.round(-out + envelope[3]);
            radius = QuickSettingsGlass.opticalRadius(radius, right - left, bottom - top);
            if (alignPopup) {
                radius = QuickSettingsGlass.opticalRadius(radius - out, w, h);
                left = top = 0;
                right = w;
                bottom = h;
            }
            float tag = QuickSettingsGlass.edgeTag(radius);
            long isoNow = android.os.SystemClock.uptimeMillis();
            if (isolation.matches(e.spec.token.id, e.spec.token.role, w, h, isoNow)) learnIsolated(e);
            if (tag >= 0f && isolation.off(e.spec.token.id, e.spec.token.role, w, h, QsLayerIsolation.SF_PROFILE3, isoNow)) {
                // Diagnostic: same region and blur, integer radius, so profile 3 is not selected.
                tag = (float) Math.floor(radius);
                if (isolation.firstHit(QsLayerIsolation.SF_PROFILE3))
                    Probe.log("QS_LAYER_ISOLATION", "state=applied layer=sfProfile3 id=" + e.spec.token.id
                            + " role=" + e.spec.token.role + " bounds=" + left + "," + top + "," + right + "," + bottom
                            + " radius=" + radius + " tag=" + tag);
            }
            if (tag < 0f) {
                if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.INVALID_RADIUS_TAG))
                    diagnostic.event(QuickSettingsEdgeDiagnostics.Event.INVALID_RADIUS_TAG,
                            "width=" + ow + " height=" + oh + " radius=" + radius + " tag=" + tag + " eligible=false");
                if (e.bridge != null && e.bridge.drawable.getAlpha() != 0) parkedTags++;
                e.invalidTag = true;
                e.park();
                return false;
            }
            e.invalidTag = false;
            e.awaitingVisibleDraw = false;
            Object canvas = contextCanvas.invoke(drawContext.invoke(scope));
            Object raw = nativeCanvas.getDeclaringClass().isInstance(canvas) ? nativeCanvas.get(canvas) : null;
            if (!(raw instanceof android.graphics.Canvas) || !((android.graphics.Canvas) raw).isHardwareAccelerated()) {
                if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.NONHARDWARE_CANVAS))
                    diagnostic.event(QuickSettingsEdgeDiagnostics.Event.NONHARDWARE_CANVAS, "");
                e.release(); return false;
            }
            Object root = Reflect.call(v, "getViewRootImpl");
            if (root == null) {
                if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.MISSING_VIEWROOT))
                    diagnostic.event(QuickSettingsEdgeDiagnostics.Event.MISSING_VIEWROOT, "");
                e.release(); return false;
            }
            if (e.bridge == null || e.root != root) {
                e.release();
                try {
                    e.bridge = BackgroundBlurBridge.create(v);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
                    if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.BLUR_FACTORY_FAILED))
                        diagnostic.event(QuickSettingsEdgeDiagnostics.Event.BLUR_FACTORY_FAILED,
                                "error=" + ex.getClass().getSimpleName());
                    throw ex;
                }
                e.root = root;
                if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.REGION_CREATED))
                    diagnostic.event(QuickSettingsEdgeDiagnostics.Event.REGION_CREATED,
                            "node=" + identity(node) + " drawable=" + identity(e.bridge.drawable));
            }
            if (tag != e.tag) {
                java.util.Arrays.fill(e.regionRadii, tag);
                // No region colour: the shader draws the light and the refracted bevel; past it, nothing.
                e.bridge.update(blurPx, 0, e.regionRadii);
                e.tag = tag;
                if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.REGION_UPDATED))
                    diagnostic.event(QuickSettingsEdgeDiagnostics.Event.REGION_UPDATED,
                            "width=" + ow + " height=" + oh + " radius=" + radius + " tag=" + tag);
            }
            watch(v);
            // The same alpha is submitted on successive Compose draws. Rewriting it can
            // invalidate the OEM blur region even when the visual state did not change.
            if (e.bridge.drawable.getAlpha() != nodeAlpha) e.bridge.drawable.setAlpha(nodeAlpha);
            // The inner box grown back to the outer one: the RenderNode reports these bounds whatever
            // the inner clip, and the light band then sits on Samsung's outline.
            e.region.set(left, top, right, bottom);
            e.bridge.draw((android.graphics.Canvas) raw, e.region);
            if (Probe.trace && e.geometryReports < 8 && (e.lastGeometryW != right - left || e.lastGeometryH != bottom - top
                    || e.lastGeometryRadius != requestedRadius || e.lastGeometryTag != tag)) {
                e.geometryReports++;
                e.lastGeometryW = right - left; e.lastGeometryH = bottom - top;
                e.lastGeometryRadius = requestedRadius; e.lastGeometryTag = tag;
                Probe.log("QS_EDGE_GEOMETRY", "id=" + e.spec.token.id + " role=" + e.spec.token.role
                        + " bounds=" + left + "," + top + "," + right + "," + bottom
                        + " requested=" + requestedRadius + " normalized=" + radius + " sent=" + tag
                        + " outset=" + out + " alignedPopup=" + alignPopup
                        + " corners=" + (shape == null ? "clip=" + radius : corners(shape, scope, outer))
                        + " shape=" + identity(shape) + " registered=" + (shape == e.spec.shape));
            }
            if (!e.drawn) {
                e.drawn = true;
                if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.REGION_DRAWN))
                    diagnostic.event(QuickSettingsEdgeDiagnostics.Event.REGION_DRAWN, "alphaSent=" + e.bridge.drawable.getAlpha());
            }
            if (!firstRegionObserved) {
                firstRegionObserved = true;
                observe(true);
            }
            if (!logged) {
                logged = true;
                Probe.log("QS_EDGE_REGION", "size=" + ow + "x" + oh + " border=" + out + " radius=" + radius + " tag=" + tag
                        + " alpha=" + alpha + " lightScene=" + lightScene.getAsBoolean()
                        + " sceneGain=" + sceneGain() + " expansion=" + lastExpansion);
            }
            DrawFrame frame = drawing.get();
            if (outerDetail && frame != null && frame.node == node
                    && optics != null && QsCapsuleOptics.available()) {
                frame.detailRadius = radius;
                return true;
            }
            return false;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            fail(ex);
            return false;
        }
    }

    private void retryDetailClip(Object node, Edge e, View hostView) {
        if (e.clipRetryPosted || invalidateDraw == null) return;
        e.clipRetryPosted = true;
        hostView.postOnAnimation(() -> {
            synchronized (QuickSettingsEdgeLight.this) {
                if (nodes.get(node) != e || host.get() != hostView || invalidateDraw == null) return;
                try { invalidateDraw.invoke(null, node); }
                catch (ReflectiveOperationException | RuntimeException ex) { Probe.error("QS_DETAIL_REDRAW_FAILED", ex); }
            }
        });
    }

    private void fail(Throwable ex) {
        // A compositor failure must not disable the independent APK optical material.
        compositorBroken = true;
        releaseAll();
        Probe.error("QS_EDGE_FAILED", ex);
        status("failure");
    }

    /** Before each frame of the window: the fade from the expansion and the ancestors, to every region. */
    private synchronized void watch(View v) {
        ViewTreeObserver o = v.getViewTreeObserver();
        if (preDraw != null && observed == o && o.isAlive()) return;
        if (observed != null && observed.isAlive() && preDraw != null)
            observed.removeOnPreDrawListener(preDraw);
        if (preDraw == null) preDraw = () -> {
            try { refresh(); } catch (RuntimeException | LinkageError e) { fail(e); }
            return true;
        };
        observed = o;
        o.addOnPreDrawListener(preDraw);
        refresh();
    }

    /** Before each frame of the shade window. */
    private synchronized void refresh() { refresh(false); }

    /**
     * Switched off (option, master, compositor): release, do not keep a residual alpha. A later
     * switch on recomposes the containers (QuickSettingsHooks.refresh), which draws them again.
     * The listener stays on the shade window from panel() on, also with the option off (its
     * default), so an inactive frame only checks the gate: the ancestor walk and the reflective
     * expansion read run only for a snapshot (toggle, config callback, failure).
     */
    private void refresh(boolean snapshot) {
        traversal.reset();
        boolean sample = (++traversalSamples & 31) == 0;
        long started = sample ? android.os.SystemClock.elapsedRealtimeNanos() : 0L;
        try { refreshSurfaces(snapshot); }
        finally {
            if (sample) traversalNanos += android.os.SystemClock.elapsedRealtimeNanos() - started;
        }
    }

    private void refreshSurfaces(boolean snapshot) {
        boolean sf = active();
        boolean on = enabled.getAsBoolean() && ready;
        if (!on && !snapshot) { closeRegions("disabled"); return; }
        float f = fade();
        boolean now = on && edgeAlpha(f) > 0;
        if (!now) { closeRegions("hidden-or-zero-fade"); observe(false); return; }
        if (!visible) {
            visible = true;
            firstRegionObserved = false;
            coverage.begin();
            detailProbe.begin();
            shapeRefreshLogs = 0;
            armIsolation();
            for (Edge e : nodes.values()) {
                e.spec.token.attempted = false; e.spec.token.drawn = false;
                coverage.adopt(e.spec.token);
            }
            for (Spec spec : elements.valuesSnapshot()) coverage.adopt(spec.token);
            redrawNodes();
        }
        alpha = edgeAlpha(f);
        if (!sf || suppressed) releaseAll();
        else for (Map.Entry<Object, Edge> entry : nodes.entrySet()) {
            Edge e = entry.getValue();
            if (e.bridge == null || e.invalidTag) continue;
            int submitted = e.bridge.drawable.getAlpha();
            if (submitted == 0 && !e.awaitingVisibleDraw) continue;
            int surfaceAlpha = edgeAlpha(f * traversal.alpha(entry.getKey()));
            if (surfaceAlpha == 0) {
                e.awaitingVisibleDraw = true;
                e.park();
            } else if (submitted == 0) {
                // A retained display list may become visible without drawing the node again.
                // Ask Compose to record fresh bounds before making its SF region visible.
                e.awaitingVisibleDraw = false;
                try {
                    if (invalidateDraw != null) invalidateDraw.invoke(null, entry.getKey());
                } catch (ReflectiveOperationException | RuntimeException ex) {
                    Probe.error("QS_EDGE_REDRAW_FAILED", ex);
                }
            } else if (submitted != surfaceAlpha) {
                e.bridge.drawable.setAlpha(surfaceAlpha);
            }
        }
        observe(false);
    }

    private void closeRegions(String reason) {
        int before = 0;
        for (Edge e : nodes.values()) if (e.bridge != null) before++;
        releaseAll();
        alpha = 0;
        if (visible || before > 0) {
            coverage.summary("exit");
            Probe.log("QS_EDGE_EXIT", "session=" + coverage.session() + " reason=" + reason
                    + " regionsBefore=" + before + " regionsAfter=0 alphaPositiveAfter=0");
        }
        visible = false;
        cancelSettled(host.get());
    }

    private float fade() {
        View v = host.get();
        if (fadeHost.get() != v) fadeHost = new WeakReference<>(v);
        shown = v != null && v.isShown();
        scaled = false;
        ancestorAlpha = 0f;
        edgeFade = 0f;
        lastExpansion = -1f;
        if (!shown) return 0f;
        float a = 1f;
        for (Object x = v; x instanceof View; x = ((View) x).getParent()) {
            View view = (View) x;
            // A scaled region reaches the compositor at a fractional size: the tag would not hold.
            if (view.getScaleX() != 1f || view.getScaleY() != 1f) scaled = true;
            a *= view.getAlpha() * view.getTransitionAlpha();
            ViewParent parent = view.getParent();
            if (!(parent instanceof View)) break;
        }
        // An expansion that cannot be read is not taken as "open": no dynamic light rather than one
        // that may outlive the panel's fade.
        float expansion = readExpansion();
        lastExpansion = expansion;
        ancestorAlpha = a;
        edgeFade = scaled || expansion < 0f ? 0f : QuickSettingsGlass.edgeFade(a, expansion);
        return edgeFade;
    }

    /**
     * SecQSPanelComposeAdapter.expansionFraction (0 closed, 1 open), -1 before panel() or when it
     * cannot be read. Also the opening signal of the backdrop sampling (QsBackdrop): the compose
     * root may stay VISIBLE while the panel is collapsed.
     */
    synchronized float expansion() { return readExpansion(); }

    private final android.graphics.Rect surfaceRect = new android.graphics.Rect();
    /**
     * PR 235 R5c: the Quick Settings panel's own presence on screen, for the shade's panel-struct gate
     * (HeadsUpHooks.panelStruct): {host known 1/0, attached and shown 1/0, ancestor alpha, visible share
     * of the root's area, expansion (-1 unreadable)}. The expansion alone is not the panel's visibility:
     * R5b's device run read 1.0 through a whole notification-shade session with no Quick Settings grid
     * on screen (the adapter follows the shade window's expansion; the panel's page is hidden).
     * Read-only, main thread, no allocation.
     */
    synchronized float[] surface(float[] out) {
        View v = host.get();
        out[0] = v == null ? 0f : 1f;
        out[1] = 0f; out[2] = 0f; out[3] = 0f; out[4] = readExpansion();
        if (v == null || !v.isAttachedToWindow() || !v.isShown()) return out;
        out[1] = 1f;
        float a = 1f;
        for (Object x = v; x instanceof View; x = ((View) x).getParent()) {
            View view = (View) x;
            a *= view.getAlpha() * view.getTransitionAlpha();
        }
        out[2] = a;
        long area = (long) v.getWidth() * v.getHeight();
        if (area > 0 && v.getGlobalVisibleRect(surfaceRect))
            out[3] = Math.min(1f, (float) ((long) surfaceRect.width() * surfaceRect.height()) / area);
        return out;
    }

    private float readExpansion() {
        try {
            Object flow = expansionField == null || adapter == null ? null : expansionField.get(adapter);
            Object value = flow == null || flowValue == null ? null : flowValue.invoke(flow);
            return value instanceof Float ? (Float) value : -1f;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return -1f;
        }
    }

    private QsCapsuleOptics optics;
    /** Opt-in per-box layer isolation (debug.oulg.qslayers); inert unless armed. */
    final QsLayerIsolation isolation = new QsLayerIsolation();
    /** Told when an isolation window ends, so outlines recompose with their normal brush. */
    private volatile Runnable isolationEnded = () -> {};
    void onIsolationEnded(Runnable r) { isolationEnded = r == null ? () -> {} : r; }
    private volatile java.util.function.Consumer<Object> isolatedBox = b -> {};
    void onIsolatedBox(java.util.function.Consumer<Object> c) { isolatedBox = c == null ? b -> {} : c; }
    static boolean usesCompositor(String role) { return role == null || !role.startsWith("media"); }
    private BooleanSupplier lightScene = () -> false;
    private DoubleSupplier lightGain = () -> 1d;
    /** The capsules' glass optics (APK-side, with or without the compositor). */
    void optics(QsCapsuleOptics o, BooleanSupplier light) {
        optics(o, light, () -> 1d);
    }

    /** Scene-specific light gain; legacy callers retain neutral gain through the overload. */
    void optics(QsCapsuleOptics o, BooleanSupplier light, DoubleSupplier gain) {
        optics = o;
        lightScene = light == null ? () -> false : light;
        lightGain = gain == null ? () -> 1d : gain;
    }

    private float sceneGain() {
        if (!lightScene.getAsBoolean()) return 1f;
        double gain = lightGain.getAsDouble();
        return Double.isFinite(gain) ? (float) Math.max(0d, Math.min(2d, gain)) : 1f;
    }

    private int edgeAlpha(float visibility) {
        return Math.round(255f * Math.max(0f, Math.min(1f, visibility * sceneGain())));
    }

    /** Told whether a box's optics drew (token, drawn, panel session): the per-capsule outline follows it. */
    interface OpticsResult { void drawn(QsOpticsCoverage.Token token, boolean drawn, long session); }
    private volatile OpticsResult opticsResult = (t, d, s) -> {};
    void onOptics(OpticsResult r) { opticsResult = r == null ? (t, d, s) -> {} : r; }

    private void result(QsOpticsCoverage.Token token, boolean drawn, String reason) {
        if (drawn ? !token.drawn : token.drawn || !reason.equals(token.fallback))
            coverage.stage(token, drawn ? "drawn" : "fallback", reason);
        try { opticsResult.drawn(token, drawn, coverage.session()); }
        catch (RuntimeException | LinkageError ex) { Probe.error("QS_RIM_OWNER_FAILED", ex); }
    }

    /** Draws the optics into a glass container's inner box; any failure leaves the capsule as it is. */
    private void optics(Object node, Object scope) { optics(node, scope, false); }

    private void optics(Object node, Object scope, boolean rimOnlyOverlay) {
        QsCapsuleOptics o = optics;
        Edge e;
        boolean dragging;
        synchronized (this) { e = nodes.isEmpty() ? null : nodes.get(node); dragging = suppressed; }
        if (e == null) return;
        DrawFrame frame = drawing.get();
        boolean outerDetail = QsDetailOwner.outer(e.spec.token.role);
        if (outerDetail && (frame == null || frame.node != node
                || !frame.nativeFillSuppressed || frame.detailRadius <= 0f)) return;
        // A slider drag: Samsung fades every other capsule, and their light goes with their
        // compositor regions (suppress) instead of relying on the layer alpha alone. The dragged
        // slider's container keeps its optics. Not a failure: the outline state is left as it is.
        if (dragging && !e.spec.token.role.equals("slider")) return;
        if (o == null || !QsCapsuleOptics.available() || !enabled.getAsBoolean()) {
            coverage.stage(e.spec.token, "fallback", "disabled-or-shader"); return;
        }
        coverage.stage(e.spec.token, "attempt", rimOnlyOverlay ? "after-node-rim" : "drawContent");
        boolean sample = (++agslDrawCalls & 63) == 0;
        long started = sample ? android.os.SystemClock.elapsedRealtimeNanos() : 0L;
        try {
            long size = (Long) getSize.invoke(scope);
            float w = Float.intBitsToFloat((int) (size >>> 32)), h = Float.intBitsToFloat((int) size);
            float density = (Float) getDensity.invoke(scope);
            long isoNow = android.os.SystemClock.uptimeMillis();
            if (isolation.matches(e.spec.token.id, e.spec.token.role, w, h, isoNow)) {
                learnIsolated(e);
                if (isolation.off(e.spec.token.id, e.spec.token.role, w, h, QsLayerIsolation.AGSL, isoNow)) {
                    // Diagnostic: this box's AGSL optics are not drawn; its outline state is left as it is.
                    if (isolation.firstHit(QsLayerIsolation.AGSL))
                        Probe.log("QS_LAYER_ISOLATION", "state=applied layer=agsl id=" + e.spec.token.id
                                + " role=" + e.spec.token.role + " w=" + w + " h=" + h);
                    return;
                }
            }
            Object canvas = contextCanvas.invoke(drawContext.invoke(scope));
            Object raw = nativeCanvas.getDeclaringClass().isInstance(canvas) ? nativeCanvas.get(canvas) : null;
            if (!(raw instanceof android.graphics.Canvas) || !((android.graphics.Canvas) raw).isHardwareAccelerated()) {
                result(e.spec.token, false, "no-hardware-canvas"); return;
            }
            int out = QuickSettingsGlass.edgeOutset(e.spec.border, density);
            long outer = ((long) Float.floatToRawIntBits(w + 2 * out) << 32) | (Float.floatToRawIntBits(h + 2 * out) & 0xffffffffL);
            Object shape = shapeOf(e);
            Object corner = shape == null ? null : topStart.get(shape);
            // Raw inner corner as Compose resolves it (toPx on the outer box, minus the border
            // inset) is kept for the fail-closed diagnostic; only a valid outer request is
            // normalized against the outer bounds, so -4 stays -4 instead of a sentinel.
            float requestedOuter = corner == null ? Float.NaN : (Float) toPx.invoke(corner, scope, outer);
            if (!outerDetail && !(requestedOuter > out)) {
                float clip = QsComposeGeometry.roundedClip(node, Math.round(w), Math.round(h), e.clipBounds);
                if (clip > 0f) requestedOuter = clip + out;
            }
            float rawRadius = corner == null && !outerDetail ? Math.min(w, h) / 2f : requestedOuter - out;
            float normalizedOuter = QuickSettingsGlass.opticalRadius(requestedOuter, w + 2 * out, h + 2 * out);
            float radius = outerDetail ? frame.detailRadius
                    : (corner == null || normalizedOuter < 0f ? rawRadius : normalizedOuter - out);
            float x = 0f, y = 0f;
            if (e.spec.outer < 1f) {
                // A thinner slider capsule (qs.outer, QsPillShape): the optics follow its envelope,
                // a centred pill inside the native box, as the compositor region does.
                float[] env = QuickSettingsGlass.envelope(w, h, e.spec.outer);
                x = env[0]; y = env[1]; w = env[2] - env[0]; h = env[3] - env[1];
                radius = Math.min(w, h) / 2f;
                rawRadius = radius;
            }
            // A zero/negative corner (observed as -4 px after Samsung's border inset)
            // used to be clamped to zero by QsCapsuleOptics while reporting a successful
            // AGSL draw. That incorrectly let QsLitRims attenuate the native rounded rim,
            // even though the compositor refused the corresponding radius tag.
            // Fail closed: keep the full Compose outline rather than claiming optical light.
            float effective = QuickSettingsGlass.opticalRadius(radius, w, h);
            if (!Float.isFinite(effective) || effective <= 0f) {
                if (!e.invalidCornerReported) {
                    e.invalidCornerReported = true;
                    Probe.log("QS_OPTICS_INVALID_RADIUS", "session=" + coverage.session()
                            + " id=" + e.spec.token.id + " role=" + e.spec.token.role
                            + " w=" + w + " h=" + h + " borderPx=" + out
                            + " radius=" + rawRadius + " effective=" + effective
                            + " shape=" + (shape == null ? "ancestor-clip" : shape.getClass().getName())
                            + " hasBox=" + (e.spec.token.box != null && e.spec.token.box.get() != null));
                }
                result(e.spec.token, false, "invalid-corner-radius");
                return;
            }
            radius = effective;
            boolean media = !usesCompositor(e.spec.token.role);
            boolean success = o.draw(node, (android.graphics.Canvas) raw, x, y, w, h, radius,
                    density, lightScene.getAsBoolean(), rimOnlyOverlay, media, sceneGain());
            boolean first = !e.spec.token.drawn;
            result(e.spec.token, success, success ? "agsl" : "shader-or-size");
            if (success && first && Probe.trace) Probe.log("QS_OPTICS_DRAWN", "session=" + coverage.session()
                    + " id=" + e.spec.token.id + " role=" + e.spec.token.role + " w=" + w + " h=" + h
                    + " radius=" + radius + " hardware=true layer="
                    + (rimOnlyOverlay ? "after-node-rim" : "drawContent")
                    + " light=" + lightScene.getAsBoolean());
            if (success && first && Probe.trace) {
                io.github.igorcv88.oneuiliquidglass.glass.Tuning tuning = io.github.igorcv88.oneuiliquidglass.glass.Tuning.get();
                Probe.log("QS_EDGE_LAYER_STACK", "session="+coverage.session()+" id="+e.spec.token.id
                        +" role="+e.spec.token.role+" composeOutline=true agsl="+success
                        +" compositor="+usesCompositor(e.spec.token.role)+" fallbackOverlay="+rimOnlyOverlay
                        +" lightScene="+lightScene.getAsBoolean()+" qsGlint="+tuning.qsGlint
                        +" liveSheen="+tuning.liveSheen+" outline="+tuning.lightOutline);
            }
            if (success && first && media) Probe.log("QS_MEDIA_EDGE_DRAWN", "session=" + coverage.session()
                    + " id=" + e.spec.token.id + " role=" + e.spec.token.role
                    + " insetDp=0 border=native-artwork-edge compositor=false");

        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            result(e.spec.token, false, "geometry");
            if (Probe.trace) Probe.error("QS_OPTICS_FAILED", "geometry id=" + e.spec.token.id, ex);
        } finally {
            if (sample) agslDrawSampleNanos += android.os.SystemClock.elapsedRealtimeNanos() - started;
        }
    }

    synchronized void suppress(boolean on) {
        if (suppressed == on) return;
        suppressed = on;
        int released = 0;
        if (on) for (Edge e : nodes.values()) if (e.bridge != null) { e.release(); released++; }
        Probe.log("QS_EDGE_SUPPRESS", "session=" + coverage.session() + " trigger=slider dragging=" + on + " nodes=" + nodes.size() + " released=" + released);
        // Drag start: the faded capsules' cached display lists still hold their AGSL light; draw
        // them again without it (draw invalidation only, no recomposition mid-gesture).
        if (on) invalidateNodes();
        else if (enabled.getAsBoolean() && fade() > 0f) redrawNodes();
    }

    private int invalidateNodes() {
        int n = 0;
        if (invalidateDraw == null) return 0;
        for (Object node : new ArrayList<>(nodes.keySet())) {
            try { invalidateDraw.invoke(null, node); n++; }
            catch (ReflectiveOperationException | RuntimeException e) { invalidateDraw = null; Probe.error("QS_EDGE_REDRAW_FAILED", e); break; }
        }
        return n;
    }

    /** A backdrop reclassification changes both the AGSL uniforms and the region alpha.
     * Updating the region alpha alone cannot update a cached Compose display list drawn
     * under UNKNOWN/DARK_SCENE. Redraw only the QS background nodes while the panel is open. */
    synchronized void backdropChanged() {
        if(!visible || !ready || !enabled.getAsBoolean())return;
        int n=invalidateNodes();
        Probe.log("QS_EDGE_SCENE_REDRAW", "light="+lightScene.getAsBoolean()
                +" gain="+sceneGain()+" nodes="+nodes.size()+" invalidated="+n
                +" fallbackRecompose="+(invalidateDraw==null));
    }

    /** DrawModifierNodeKt.invalidateDraw: the background nodes' own draw runs again (null: unavailable). */
    private Method invalidateDraw;

    /** Panel opened: read debug.oulg.qslayers once; schedule the automatic return to normal. */
    private void armIsolation() {
        long now = android.os.SystemClock.uptimeMillis();
        boolean was = isolation.active(now);
        String line = isolation.arm(QsLayerIsolation.read(), now);
        if (line == null) { if (was) restoreIsolation(); return; }
        Probe.log("QS_LAYER_ISOLATION", "state=armed " + line);
        View v = host.get();
        if (v != null) v.postDelayed(() -> {
            if (isolation.active(android.os.SystemClock.uptimeMillis())) return; // re-armed later
            Probe.log("QS_LAYER_ISOLATION", "state=ended selector=" + isolation.selector());
            restoreIsolation();
        }, QsLayerIsolation.WINDOW_MS + 50);
    }

    /** A box matched the selector: remember its scope so its outline can be removed too. */
    private void learnIsolated(Edge e) {
        java.lang.ref.WeakReference<Object> ref = e.spec.token.box;
        Object box = ref == null ? null : ref.get();
        if (isolation.learn(box)) {
            try { isolatedBox.accept(box); }
            catch (RuntimeException | LinkageError ex) { Probe.error("QS_LAYER_ISOLATION_RECOMPOSE_FAILED", ex); }
        }
        if (isolation.firstHit(1 << 8))
            Probe.log("QS_LAYER_ISOLATION", "state=matched id=" + e.spec.token.id + " role=" + e.spec.token.role
                    + " box=" + (box != null));
    }

    private void restoreIsolation() {
        redrawNodes();
        try { isolationEnded.run(); }
        catch (RuntimeException | LinkageError e) { Probe.error("QS_LAYER_ISOLATION_RESTORE_FAILED", e); }
    }

    /** Rebuilds released regions: each background node draws again, which creates its region. */
    private void redrawNodes() {
        int n = invalidateNodes();
        // Without the draw invalidation, recompose the containers instead.
        if (invalidateDraw == null) try { restored.run(); }
        catch (RuntimeException | LinkageError e) { Probe.error("QS_EDGE_RESTORE_FAILED", e); }
        Probe.log("QS_EDGE_RESTORE", "session=" + coverage.session() + " nodes=" + nodes.size() + " invalidated=" + n + " recreated=0" + " recomposed=" + (invalidateDraw == null));
    }

    synchronized void configure(int blur) {
        if (blurPx == blur) return;
        blurPx = Math.max(1, Math.min(32, blur));
        try {
            for (Edge e : nodes.values()) if (e.bridge != null && e.tag >= 0f) {
                float t=e.tag;
                e.bridge.update(blurPx, 0, new float[]{t,t,t,t,t,t,t,t});
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { fail(e); }
    }

    /** Config callbacks with no material toggle still expose changes to effective compositor gates. */
    synchronized void check() { refresh(true); }

    /** Also called when there is no region: a failed gate must not make the diagnostics disappear. */
    synchronized void status(String reason) {
        cancelSettled(host.get());
        diagnostic.begin(reason);
        refresh(true);
        summary("snapshot");
    }

    private void observe(boolean postDraw) {
        diagnostic.fade(shown, scaled, ancestorAlpha, lastExpansion, edgeFade);
        int positiveDrawn = 0;
        for (Edge e : nodes.values())
            if (e.bridge != null && e.drawn && e.bridge.drawable.getAlpha() > 0 && edgeFade > 0f)
                positiveDrawn++;
        String phase = diagnostic.observe(shown, lastExpansion, positiveDrawn, postDraw);
        if (phase != null) {
            summary(phase);
            if (phase.equals("exit")) cancelSettled(host.get());
            if (phase.equals("settled")) scheduleSettled();
        }
    }

    /** One delayed snapshot, after the opening animation, rather than an alpha log per frame. */
    private void scheduleSettled() {
        View v = host.get();
        if (v == null) return;
        cancelSettled(v);
        long ticket = hostGeneration, session = coverage.session();
        settledSnapshot = () -> {
            synchronized (QuickSettingsEdgeLight.this) {
                settledSnapshot = null;
                if (host.get() != v || hostGeneration != ticket || coverage.session() != session || !visible) return;
                try {
                    refresh(true);
                    if (shown && lastExpansion >= 0.95f) summary("stabilized");
                } catch (RuntimeException | LinkageError e) { fail(e); }
            }
        };
        v.postDelayed(settledSnapshot, 350);
    }

    private void cancelSettled(View v) {
        if (v != null && settledSnapshot != null) v.removeCallbacks(settledSnapshot);
        settledSnapshot = null;
    }

    private void summary(String phase) {
        coverage.summary(phase);
        int regions = 0, positive = 0, drawn = 0, min = 256, max = 0;
        for (Edge e : nodes.values()) {
            if (e.bridge == null) continue;
            regions++;
            int sent = e.bridge.drawable.getAlpha();
            min = Math.min(min, sent); max = Math.max(max, sent);
            if (sent > 0) positive++;
            if (e.drawn && sent > 0 && edgeFade > 0f) drawn++;
        }
        diagnostic.summary(phase, "nodesActive=" + nodes.size()
                + " pending=" + elements.size() + " regionsActive=" + regions
                + " compatibleRebinds=" + compatibleRebinds + " parkedTags=" + parkedTags
                + " composeLayersRead=" + traversal.layersRead + " alphaCacheHits=" + traversal.cacheHits
                + " alphaDepthLimits=" + traversal.depthLimits
                + " refreshCalls=" + traversalSamples + " refreshSampleNanos=" + traversalNanos
                + " sfDrawCalls=" + sfDrawCalls + " sfDrawSampleNanos=" + sfDrawSampleNanos
                + " agslDrawCalls=" + agslDrawCalls + " agslDrawSampleNanos=" + agslDrawSampleNanos
                + " alphaPositive=" + positive + " visibleCandidates=" + drawn
                + " alphaSentMin=" + (regions == 0 ? 0 : min) + " alphaSentMax=" + max
                + " alphaCalculated=" + Math.round(255f * edgeFade)
                + " host=" + identity(host.get()) + " shown=" + shown + " ancestorAlpha=" + ancestorAlpha
                + " scaled=" + scaled + " expansion=" + lastExpansion + " edgeFade=" + edgeFade
                + " expansionReadable=" + (flowValue != null));
    }

    private synchronized void detached(View v) {
        cancelSettled(v);
        closeRegions("detach"); hostGeneration++;
        suppressed = false;
        shown = false; lastExpansion = -1f; edgeFade = 0f;
        observe(false);
        summary("detach");
        if (observed != null && observed.isAlive() && preDraw != null)
            observed.removeOnPreDrawListener(preDraw);
        observed = null;
    }

    private void unwatch(View v) {
        cancelSettled(v);
        if (observed != null && observed.isAlive() && preDraw != null)
            observed.removeOnPreDrawListener(preDraw);
        observed = null;
        if (v != null && attachListener != null) v.removeOnAttachStateChangeListener(attachListener);
        attachListener = null;
    }

    private static String identity(Object value) {
        return value == null ? "none" : Integer.toHexString(System.identityHashCode(value));
    }
}
