package io.github.igorcv88.oneuiliquidglass.hooks;

import android.content.Context;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import java.util.function.UnaryOperator;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.diagnostics.P3DisplayProbe;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Perf;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.BackgroundBlurBridge;
import io.github.igorcv88.oneuiliquidglass.glass.QsCentralChroma;
import io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass;
import io.github.igorcv88.oneuiliquidglass.glass.ShadeColorReconcile;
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
    static final String INVALID_CORNER_RADIUS = "invalid-corner-radius";
    private static final int MIN_OPTICS = 10;
    /** Containers recoloured in one composition are bound in the same frame; more is a leak. */
    private static final int MAX_PENDING_ELEMENTS = 256;
    private static final int MAX_POOLED_BRIDGES = 8;
    private final ArrayList<BackgroundBlurBridge> bridgePool = new ArrayList<>(MAX_POOLED_BRIDGES);
    private Object pooledRoot;
    private int activePopupDetails;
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
    View currentHost() { return host.get(); }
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
        boolean consumed, nativeFillSuppressed, opticsDrawn, compositorDrawn, suppressedByPopupDetail;
        float detailRadius = -1f;
        float width, height, density;
        int diagnosticMask;
        boolean diagnosticAgslSkipped;
        String opticsParameters;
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
            if (previous == shape) return;
            for (Map.Entry<Object, Edge> en : nodes.entrySet()) {
                Edge e = en.getValue();
                java.lang.ref.WeakReference<Object> ref = e.spec.token.box;
                if (ref == null || ref.get() != box || en.getKey() == null) continue;
                if (previous == null && e.spec.shape == shape && !e.invalidTag) continue;
                if (redraw == null) redraw = new ArrayList<>();
                redraw.add(en.getKey());
                e.geometryReports = 0;
                e.invalidTag = false;
                e.invalidCornerReported = false;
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
        int lastWidth, lastHeight, clipRetries;
        String detailAdmitState;
        float lastGeometryRadius = -1f, lastGeometryTag = -1f;
        Object root;
        float tag = -1f;
        final Rect clipBounds = new Rect();
        final Rect region = new Rect();
        final float[] regionRadii = new float[8];
        boolean needsContainerDraw;
        boolean drawn, invalidTag, clipRetryPosted, brightnessFillReported, awaitingVisibleDraw;
        WeakReference<Object> popupOutline;
        WeakReference<Object> popupDetailOwner;
        boolean popupCovered;
        String diagnosticDraw;
        int diagnosticReports;
        int gridWidth, gridHeight, gridReports, gridViewportReports;
        String lastGridViewportKey;
        /** PR #252 central grid identity and P3/HDR container eligibility (for optics routing & trace). */
        boolean centralGrid, centralGridRegionSuppressed, chromaEligible;
        QsCentralChroma lastCentralDrawnChroma;
        final ChromaRedraw chromaRedraw = new ChromaRedraw();
        boolean lastCentralDrawnLight;
        long lastCentralDrawnSession = -1L;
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
            publishPopupCoverage(this, false);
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
                    boolean replaceFill = draw(p.thisObject, p.args[0]);
                    Long fallback = popupNodes.get(p.thisObject);
                    if (fallback != null && !popupDrawn(p.thisObject)) {
                        setDrawColor(p, fallback);
                    } else if (replaceFill) {
                        Field color = Reflect.field(p.thisObject.getClass(), "color");
                        if (color != null && color.getType() == long.class) {
                            try {
                                Edge edge = nodes.get(p.thisObject);
                                long nativeCol = color.getLong(p.thisObject);
                                p.setObjectExtra("qsNativeColor", nativeCol);
                                boolean isPopup = edge != null && QsDetailOwner.POPUP_ROLE.equals(edge.spec.token.role);
                                long replacement = (isPopup && QsDetailFillPolicy.popupCoherent())
                                        ? QsDetailFillPolicy.modalScrimColor(lightScene.getAsBoolean())
                                        : QsDetailFillPolicy.clearFill();
                                color.setLong(p.thisObject, replacement);
                                DrawFrame frame = drawing.get();
                                if (frame != null) frame.nativeFillSuppressed = true;
                                if (Probe.trace && edge != null && !edge.brightnessFillReported
                                        && QsDetailOwner.BRIGHTNESS_ROLE.equals(edge.spec.token.role)) {
                                    edge.brightnessFillReported = true;
                                    Probe.log("QS_BRIGHTNESS_FILL_DRAW", "id=" + edge.spec.token.id
                                            + " native=0x" + Long.toHexString(nativeCol)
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
                    if (f != null && f.node == p.thisObject) {
                        Edge edge = nodes.get(f.node);
                        if (edge != null && edge.popupOutline != null) {
                            publishPopupCoverage(edge, !p.hasThrowable()
                                    && (f.opticsDrawn || f.diagnosticAgslSkipped) && f.compositorDrawn);
                            logDiagnosticDraw(edge, f);
                        } else if (edge != null && QsDetailOwner.POPUP_ROLE.equals(edge.spec.token.role)) {
                            logDiagnosticDraw(edge, f);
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

    private final WeakIdentityMap<Object, Long> popupElements = new WeakIdentityMap<>();
    private final WeakIdentityMap<Object, Long> popupNodes = new WeakIdentityMap<>();
    private final WeakIdentityMap<Object, Edge> popupCoverage = new WeakIdentityMap<>();

    synchronized void popupOutline(Object element, long nativeColor) { popupElements.put(element, nativeColor); }

    private static boolean container(Edge edge) { return "container".equals(edge.spec.token.role); }

    interface Surrounds { boolean test(Object outer, Object inner, int width, int height, int inset); }
    private Surrounds surrounds = QsComposeGeometry::surrounds;

    private Object popupInset(Object node, Edge edge, int width, int height, int inset) {
        if (!container(edge) || inset <= 0 || popupNodes.size() == 0) return null;
        for (Object outline : popupNodes.keys())
            if (surrounds.test(outline, node, width, height, inset)) return outline;
        return null;
    }

    private Object activePopupDetailSurrounding(Object innerNode, Edge innerEdge, int width, int height, int inset) {
        if (activePopupDetails == 0 || !container(innerEdge) || inset <= 0 || nodes.isEmpty()) return null;
        for (Map.Entry<Object, Edge> entry : nodes.entrySet()) {
            Object detailNode = entry.getKey();
            Edge detailEdge = entry.getValue();
            if (detailNode == null || detailNode == innerNode || detailEdge == null) continue;
            if (!QsDetailOwner.POPUP_ROLE.equals(detailEdge.spec.token.role)) continue;
            if (QsComposeGeometry.alpha(detailNode) <= 0f) continue;
            if (surrounds.test(detailNode, innerNode, width, height, inset)) return detailNode;
        }
        return null;
    }

    private boolean surroundedByActivePopupDetail(Edge edge, boolean useTraversal) {
        Object owner = edge.popupDetailOwner == null ? null : edge.popupDetailOwner.get();
        if (owner == null) return false;
        float ownerAlpha = useTraversal ? traversal.alpha(owner) : QsComposeGeometry.alpha(owner);
        if (!nodes.containsKey(owner) || ownerAlpha <= 0f) {
            edge.popupDetailOwner = null;
            return false;
        }
        return true;
    }

    private boolean popupDrawn(Object outline) {
        Edge edge = popupCoverage.get(outline);
        return edge != null && edge.popupCovered && enabled.getAsBoolean() && !suppressed
                && edge.bridge != null && edge.bridge.drawable.getAlpha() > 0;
    }

    private void associatePopup(Edge edge, Object outline) {
        Object previous = edge.popupOutline == null ? null : edge.popupOutline.get();
        if (previous == outline) return;
        publishPopupCoverage(edge, false);
        edge.popupOutline = outline == null ? null : new WeakReference<>(outline);
    }

    private void publishPopupCoverage(Edge edge, boolean covered) {
        Object outline = edge.popupOutline == null ? null : edge.popupOutline.get();
        if (outline == null || edge.popupCovered == covered) return;
        edge.popupCovered = covered;
        if (covered) popupCoverage.put(outline, edge);
        else if (popupCoverage.get(outline) == edge) popupCoverage.remove(outline);
        View view = host.get();
        if (view == null || invalidateDraw == null) return;
        WeakReference<Object> target = new WeakReference<>(outline);
        view.postOnAnimation(() -> {
            Object node = target.get();
            if (node == null || popupNodes.get(node) == null || host.get() != view) return;
            try { invalidateDraw.invoke(null, node); }
            catch (ReflectiveOperationException | RuntimeException e) { Probe.error("QS_POPUP_FILL_REDRAW_FAILED", e); }
        });
    }

    private static void setDrawColor(XC_MethodHook.MethodHookParam p, long value) {
        Field color = Reflect.field(p.thisObject.getClass(), "color");
        if (color == null || color.getType() != long.class) return;
        try {
            p.setObjectExtra("qsNativeColor", color.getLong(p.thisObject));
            color.setLong(p.thisObject, value);
        } catch (IllegalAccessException ignored) { }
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
            popupNodes.clear(); popupCoverage.clear();
            activePopupDetails = 0;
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
        Long popupColor = popupElements.get(element);
        if (popupColor != null) popupNodes.put(node, popupColor);
        else { popupNodes.remove(node); popupCoverage.remove(node); }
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
            if (e != null) {
                if (QsDetailOwner.POPUP_ROLE.equals(e.spec.token.role) && activePopupDetails > 0) activePopupDetails--;
                releaseNode(e); nodes.remove(node);
            }
            return;
        }
        if (e != null && e.spec == s) return;
        if (e != null && e.spec.token.role.equals(s.token.role)) {
            if (!QsDetailOwner.outer(s.token.role)) e.park();
            e.needsContainerDraw = container(e);
            e.awaitingVisibleDraw = e.needsContainerDraw;
            e.spec = s;
            associatePopup(e, null);
            e.clipRetryPosted = false;
            compatibleRebinds++;
        } else {
            if (e != null) {
                if (QsDetailOwner.POPUP_ROLE.equals(e.spec.token.role) && activePopupDetails > 0) activePopupDetails--;
                releaseNode(e);
            }
            if (QsDetailOwner.POPUP_ROLE.equals(s.token.role)) activePopupDetails++;
            nodes.put(node, new Edge(s));
        }
        if (QsDetailOwner.outer(s.token.role)) suppressed = false;
        coverage.stage(s.token, "bound", "element=" + identity(element) + " node=" + identity(node));
        if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.BIND))
            diagnostic.event(QuickSettingsEdgeDiagnostics.Event.BIND,
                    "element=" + identity(element) + " node=" + identity(node));
    }

    private void unbind(Object node) {
        List<Object> restorePopupTiles = null;
        synchronized (this) {
            detailProbe.detach(node);
            popupNodes.remove(node);
            popupCoverage.remove(node);
            Edge e = nodes.isEmpty() ? null : nodes.remove(node);
            if (e != null) {
                if (QsDetailOwner.POPUP_ROLE.equals(e.spec.token.role)) {
                    if (activePopupDetails > 0) activePopupDetails--;
                    for (Map.Entry<Object, Edge> en : nodes.entrySet()) {
                        Edge other = en.getValue();
                        if (other.popupDetailOwner != null && other.popupDetailOwner.get() == node) {
                            other.popupDetailOwner = null;
                            if (other.spec.token.rimSuppressedByPopup) {
                                other.spec.token.rimSuppressedByPopup = false;
                                notifyRimSuppression(other.spec.token, "popup-detach");
                            }
                            if (en.getKey() != null) {
                                if (restorePopupTiles == null) restorePopupTiles = new ArrayList<>(2);
                                restorePopupTiles.add(en.getKey());
                            }
                        }
                    }
                }
                recycleNode(e);
            }
        }
        if (restorePopupTiles != null && invalidateDraw != null) {
            for (Object inner : restorePopupTiles) {
                try { invalidateDraw.invoke(null, inner); }
                catch (ReflectiveOperationException | RuntimeException ex) { Probe.error("QS_EDGE_REDRAW_FAILED", ex); }
            }
        }
    }

    private void clearPool() {
        for (int i = 0; i < bridgePool.size(); i++) bridgePool.get(i).release();
        bridgePool.clear();
        pooledRoot = null;
    }

    private BackgroundBlurBridge acquirePooledBridge(Object root) {
        if (root == null || pooledRoot != root) {
            clearPool();
            return null;
        }
        return bridgePool.isEmpty() ? null : bridgePool.remove(bridgePool.size() - 1);
    }

    private void recycleNode(Edge e) {
        if (e.bridge != null && visible && !suppressed && active() && e.root != null
                && (pooledRoot == null || pooledRoot == e.root)
                && bridgePool.size() < MAX_POOLED_BRIDGES) {
            e.park();
            bridgePool.add(e.bridge);
            pooledRoot = e.root;
            e.bridge = null;
            e.root = null;
            e.tag = -1f;
            e.drawn = false;
            publishPopupCoverage(e, false);
        } else {
            e.release();
        }
        if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.NODE_RELEASED))
            diagnostic.event(QuickSettingsEdgeDiagnostics.Event.NODE_RELEASED, "");
    }

    private void releaseNode(Edge e) {
        e.release();
        if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.NODE_RELEASED))
            diagnostic.event(QuickSettingsEdgeDiagnostics.Event.NODE_RELEASED, "");
    }

    private Runnable tileGlassReleaser;
    private java.util.function.Consumer<Float> tileGlassFade;
    void setTileGlassReleaser(Runnable r) { tileGlassReleaser = r; }
    void setTileGlassFade(java.util.function.Consumer<Float> c) { tileGlassFade = c; }

    int tileGlassAlpha(Object node) {
        if (!active() || suppressed) return 0;
        View v = host.get();
        if (v == null) return 0;
        if (fadeHost.get() != v) fade();
        if (edgeFade <= 0f) return 0;
        return edgeAlpha(edgeFade * traversal.alpha(node));
    }

    /** Runs on every pre-draw while inactive: no copy, and release() does not touch the map. */
    private void releaseAll() {
        for (Edge e : nodes.values()) if (e.bridge != null) e.release();
        clearPool();
        Runnable r = tileGlassReleaser;
        if (r != null) r.run();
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
        boolean outerDetail = QsDetailOwner.outer(e.spec.token.role);
        if (!active() || (suppressed && !outerDetail)) { e.release(); return false; }
        View v = host.get();
        if (fadeHost.get() != v) fade();
        if (edgeFade <= 0f) { e.release(); return false; }
        int nodeAlpha = edgeAlpha(edgeFade * (container(e) || outerDetail
                ? QsComposeGeometry.alpha(node) : traversal.alpha(node)));
        if (nodeAlpha == 0) {
            e.park();
            publishPopupCoverage(e, false);
            e.needsContainerDraw = container(e);
            e.awaitingVisibleDraw = true;
            if (outerDetail) logDetailAdmit(e, node, "alpha-zero", -1f, -1f, 0);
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
            e.lastWidth = w;
            e.lastHeight = h;
            // Samsung pads the background's box by the outline width (Compose rounds it to px).
            float density = (Float) getDensity.invoke(scope);
            int out = QuickSettingsGlass.edgeOutset(e.spec.border, density);
            Object popupDetail = activePopupDetailSurrounding(node, e, w, h, out);
            if (popupDetail != null) {
                e.popupDetailOwner = new WeakReference<>(popupDetail);
                e.park();
                publishPopupCoverage(e, false);
                if (!e.spec.token.rimSuppressedByPopup && QsDetailFillPolicy.popupCoherent()) {
                    e.spec.token.rimSuppressedByPopup = true;
                    notifyRimSuppression(e.spec.token, "popup-detail");
                }
                DrawFrame frame = drawing.get();
                if (frame != null && frame.node == node) frame.suppressedByPopupDetail = true;
                return false;
            }
            if (e.spec.token.rimSuppressedByPopup) {
                e.spec.token.rimSuppressedByPopup = false;
                notifyRimSuppression(e.spec.token, "popup-detail-end");
            }
            e.popupDetailOwner = null;
            Object outline = popupInset(node, e, w, h, out);
            associatePopup(e, outline);
            boolean alignPopup = outline != null;
            int ow = w + 2 * out, oh = h + 2 * out;
            long outer = ((long) Float.floatToRawIntBits(ow) << 32) | (Float.floatToRawIntBits(oh) & 0xffffffffL);
            Object shape = shapeOf(e);
            Object corner = shape == null ? null : topStart.get(shape);
            float radius = corner == null ? -1f : (Float) toPx.invoke(corner, scope, outer);
            if (!(radius > out)) {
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
            int hostWidth = v != null ? v.getWidth() : 0;
            int gridDiagnostic = isolation.gridDiagnostic(e.spec.token.role, alignPopup, right - left, hostWidth, isoNow);
            boolean centralGrid = QsLayerIsolation.isCenterGridContainer(e.spec.token.role, alignPopup, right - left, hostWidth);
            e.centralGrid = centralGrid;
            e.chromaEligible = QsLayerIsolation.isChromaContainer(e.spec.token.role, alignPopup);
            // Temporary DZIF workaround (#252, 2026-12-18). Only grid-center:96 stopped
            // the expansion flash. Keeping just this region or removing its tag still flashed.
            // Preserve explicit A/B controls for investigating the 50 px panel + 12 px region.
            boolean skipCenter = !centerGlassEnabled && gridDiagnostic == 0 && centralGrid;
            if (skipCenter || (gridDiagnostic & QsLayerIsolation.GRID_NO_REGION) != 0) {
                e.centralGridRegionSuppressed = centralGrid;
                if (!skipCenter) logGridDraw(e, node, gridDiagnostic, left, top, right, bottom, -1f, 0);
                e.release();
                return false;
            }
            e.centralGridRegionSuppressed = false;
            if (tag >= 0f && (gridDiagnostic & QsLayerIsolation.SF_PROFILE3) != 0) tag = (float) Math.floor(radius);
            boolean popupRole = QsDetailOwner.POPUP_ROLE.equals(e.spec.token.role);
            int diagnosticMask = (alignPopup || popupRole)
                    ? isolation.diagnostic(e.spec.token.id, e.spec.token.role, w, h, isoNow) : 0;
            if (tag >= 0f && (diagnosticMask & QsLayerIsolation.SF_PROOF) != 0) tag = 125.8125f;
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
                if (outerDetail) logDetailAdmit(e, node, "invalid-tag", radius, tag, nodeAlpha);
                if (e.bridge != null && e.bridge.drawable.getAlpha() != 0) parkedTags++;
                e.invalidTag = true;
                e.park();
                return false;
            }
            e.invalidTag = false;
            e.awaitingVisibleDraw = false;
            e.clipRetries = 0;
            e.clipRetryPosted = false;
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
                BackgroundBlurBridge pooled = acquirePooledBridge(root);
                if (pooled != null) {
                    e.bridge = pooled;
                } else {
                    try {
                        e.bridge = BackgroundBlurBridge.create(v);
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
                        if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.BLUR_FACTORY_FAILED))
                            diagnostic.event(QuickSettingsEdgeDiagnostics.Event.BLUR_FACTORY_FAILED,
                                    "error=" + ex.getClass().getSimpleName());
                        throw ex;
                    }
                    if (diagnostic.count(QuickSettingsEdgeDiagnostics.Event.REGION_CREATED))
                        diagnostic.event(QuickSettingsEdgeDiagnostics.Event.REGION_CREATED,
                                "node=" + identity(node) + " drawable=" + identity(e.bridge.drawable));
                }
                e.root = root;
                e.tag = -1f;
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
            e.needsContainerDraw = false;
            if (gridDiagnostic != 0) logGridDraw(e, node, gridDiagnostic, left, top, right, bottom, tag, nodeAlpha);
            if ((Probe.trace || gridDiagnostic != 0) && container(e) && right - left >= 1000)
                logGridViewport(e, node, v, left, top, right, bottom, tag, nodeAlpha);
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
            if (frame != null && frame.node == node) {
                frame.width = Float.intBitsToFloat((int) (size >>> 32));
                frame.height = Float.intBitsToFloat((int) size);
                frame.density = density;
                frame.compositorDrawn = alignPopup || popupRole;
                frame.diagnosticMask = diagnosticMask;
            }
            if (outerDetail && frame != null && frame.node == node
                    && optics != null && QsCapsuleOptics.available()) {
                frame.detailRadius = radius;
                logDetailAdmit(e, node, "admitted", radius, tag, nodeAlpha);
                return true;
            }
            return false;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            fail(ex);
            return false;
        }
    }

    private static final int MAX_DETAIL_CLIP_RETRIES = 4;

    private void retryDetailClip(Object node, Edge e, View hostView) {
        if (e.clipRetryPosted || e.clipRetries >= MAX_DETAIL_CLIP_RETRIES || invalidateDraw == null) return;
        e.clipRetryPosted = true;
        e.clipRetries++;
        hostView.postOnAnimation(() -> {
            synchronized (QuickSettingsEdgeLight.this) {
                e.clipRetryPosted = false;
                if (nodes.get(node) != e || host.get() != hostView || invalidateDraw == null) return;
                try { invalidateDraw.invoke(null, node); }
                catch (ReflectiveOperationException | RuntimeException ex) { Probe.error("QS_DETAIL_REDRAW_FAILED", ex); }
            }
        });
    }

    private void logDetailAdmit(Edge e, Object node, String reason, float radius, float tag, int alphaSent) {
        String state = Probe.trace
                ? reason + ":" + e.lastWidth + "x" + e.lastHeight + ":" + (tag >= 0f)
                : reason + ":" + (tag >= 0f);
        if (state.equals(e.detailAdmitState)) return;
        e.detailAdmitState = state;
        Probe.log("QS_DETAIL_ADMIT", "role=" + e.spec.token.role + " token=" + e.spec.token.id
                + " node=" + identity(node) + " reason=" + reason
                + " size=" + e.lastWidth + "x" + e.lastHeight
                + " radius=" + radius + " tag=" + tag + " alpha=" + alphaSent
                + " retries=" + e.clipRetries + " bridge=" + (e.bridge != null));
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
        registerHdrListener(v);
        ViewTreeObserver o = v.getViewTreeObserver();
        if (preDraw != null && observed == o && o.isAlive()) return;
        if (observed != null && observed.isAlive() && preDraw != null)
            observed.removeOnPreDrawListener(preDraw);
        if (preDraw == null) preDraw = () -> {
            long started = Perf.start(Perf.QS_EDGE_REFRESH);
            try { refresh(); } catch (RuntimeException | LinkageError e) { fail(e); }
            finally { Perf.end(Perf.QS_EDGE_REFRESH, started); }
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
            displayHdrRatio = currentHdrRatio(resolveDisplay(host.get()));
            startColorWatch();
            for (Edge e : nodes.values()) {
                e.spec.token.attempted = false; e.spec.token.drawn = false;
                e.gridReports = 0; e.gridViewportReports = 0; e.lastGridViewportKey = null;
                e.lastCentralDrawnChroma = null; e.lastCentralDrawnSession = -1L;
                e.chromaRedraw.reset();
                coverage.adopt(e.spec.token);
            }
            for (Spec spec : elements.valuesSnapshot()) coverage.adopt(spec.token);
            redrawNodes();
        }
        alpha = edgeAlpha(f);
        if (suppressed && detailOpen()) suppressed = false;
        if (!sf) releaseAll();
        else if (suppressed) {
            for (Edge e : nodes.values())
                if (e.bridge != null && !QsDetailOwner.outer(e.spec.token.role)) e.release();
            Runnable r = tileGlassReleaser;
            if (r != null) r.run();
        }
        else {
            java.util.function.Consumer<Float> tf = tileGlassFade;
            if (tf != null) tf.accept(f);
            for (Map.Entry<Object, Edge> entry : nodes.entrySet()) {
            Edge e = entry.getValue();
            if (e.invalidTag) {
                if (QsDetailOwner.outer(e.spec.token.role) && e.lastWidth > 0 && e.lastHeight > 0
                        && edgeAlpha(f * traversal.alpha(entry.getKey())) > 0
                        && QsComposeGeometry.roundedClip(entry.getKey(), e.lastWidth, e.lastHeight, e.clipBounds) > 0f) {
                    e.invalidTag = false;
                    e.clipRetryPosted = false;
                    try {
                        if (invalidateDraw != null) invalidateDraw.invoke(null, entry.getKey());
                    } catch (ReflectiveOperationException | RuntimeException ex) {
                        Probe.error("QS_EDGE_REDRAW_FAILED", ex);
                    }
                }
                continue;
            }
            // A zero-alpha draw skipped drawRenderNode, or bind changed the shape.
            // Never publish a previous recording's bounds with the new alpha. Request
            // exactly one recording when visible, even on a first draw without a bridge.
            if (e.bridge == null || e.needsContainerDraw) {
                // A tile recorded without its optics under a popup detail, and without a region
                // to follow below: record it again on the frame the detail stops covering it.
                boolean uncovered = container(e) && e.popupDetailOwner != null
                        && !surroundedByActivePopupDetail(e, true);
                if (uncovered) e.popupDetailOwner = null; // a collected owner stays set: ask once
                if ((uncovered || e.awaitingVisibleDraw)
                        && edgeAlpha(f * traversal.alpha(entry.getKey())) > 0) {
                    e.awaitingVisibleDraw = false;
                    try {
                        if (invalidateDraw != null) invalidateDraw.invoke(null, entry.getKey());
                    } catch (ReflectiveOperationException | RuntimeException ex) {
                        Probe.error("QS_EDGE_REDRAW_FAILED", ex);
                    }
                }
                continue;
            }
            if (container(e)) {
                boolean hadPopupOwner = e.popupDetailOwner != null;
                if (surroundedByActivePopupDetail(e, true)) {
                    e.park();
                    publishPopupCoverage(e, false);
                    continue;
                }
                if (hadPopupOwner && e.spec.token.rimSuppressedByPopup) {
                    e.spec.token.rimSuppressedByPopup = false;
                    notifyRimSuppression(e.spec.token, "popup-alpha-zero");
                }
                int current = edgeAlpha(f * traversal.alpha(entry.getKey()));
                if (e.bridge.drawable.getAlpha() != current) e.bridge.drawable.setAlpha(current);
                if (hadPopupOwner && current > 0 && invalidateDraw != null) {
                    try { invalidateDraw.invoke(null, entry.getKey()); }
                    catch (ReflectiveOperationException | RuntimeException ex) { Probe.error("QS_EDGE_REDRAW_FAILED", ex); }
                }
                if (current == 0) publishPopupCoverage(e, false);
                continue;
            }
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
        }
        observe(false);
    }

    private void logGridDraw(Edge edge, Object node, int mode, int left, int top, int right,
            int bottom, float tag, int alpha) {
        int width = right - left, height = bottom - top;
        if (edge.gridReports >= 8 || edge.gridReports > 0 && Math.abs(edge.gridWidth - width) < 32
                && Math.abs(edge.gridHeight - height) < 32) return;
        edge.gridReports++;
        edge.gridWidth = width;
        edge.gridHeight = height;
        Probe.log("QS_BACKDROP_GRID", "mode=" + mode + " role=" + edge.spec.token.role
                + " token=" + edge.spec.token.id + " node=" + identity(node)
                + " boundsLocal=" + left + "," + top + "," + right + "," + bottom
                + " size=" + width + "x" + height + " tag=" + tag + " alpha=" + alpha
                + " blurPx=" + (tag >= 0f ? blurPx : 0)
                + " submitted=" + (tag >= 0f) + " expansion=" + lastExpansion);
    }

    private final int[] hostScreenPos = new int[2];

    /** Bounded grid viewport transition trace in real screen coordinates (opt-in trace/diagnostic only). */
    private void logGridViewport(Edge edge, Object node, View hostView, int left, int top,
            int right, int bottom, float tag, int alphaSent) {
        if (edge.gridViewportReports >= 12) return;
        int w = right - left, h = bottom - top;
        int displayH = hostView == null || hostView.getResources() == null
                ? 0 : hostView.getResources().getDisplayMetrics().heightPixels;
        int hostH = hostView == null ? 0 : hostView.getHeight();
        int screenTop = Integer.MIN_VALUE, screenBottom = Integer.MIN_VALUE;
        long rootOrigin = QsComposeGeometry.rootOrigin(node);
        if (hostView != null && rootOrigin != Long.MIN_VALUE) {
            hostView.getLocationOnScreen(hostScreenPos);
            int nodeY = Math.round(Float.intBitsToFloat((int) rootOrigin));
            screenTop = hostScreenPos[1] + nodeY + top;
            screenBottom = hostScreenPos[1] + nodeY + bottom;
        }
        boolean clippedByDisplay = displayH > 0 && screenTop != Integer.MIN_VALUE
                && (screenTop < 0 || screenBottom > displayH);
        boolean overHalfDisplay = displayH > 0 && h > displayH / 2;
        String key = (h / 256) + ":" + overHalfDisplay + ":" + clippedByDisplay + ":" + blurPx;
        if (key.equals(edge.lastGridViewportKey)) return;
        edge.lastGridViewportKey = key;
        edge.gridViewportReports++;
        Probe.log("QS_GRID_VIEWPORT", "token=" + edge.spec.token.id + " node=" + identity(node)
                + " boundsLocal=" + left + "," + top + "," + right + "," + bottom
                + " size=" + w + "x" + h + " screenY=" + screenTop + ".." + screenBottom
                + " hostH=" + hostH + " displayH=" + displayH
                + " overHalfDisplay=" + overHalfDisplay + " clippedByDisplay=" + clippedByDisplay
                + " tag=" + tag + " blurPx=" + blurPx + " alpha=" + alphaSent
                + " expansion=" + lastExpansion);
    }

    private void logDiagnosticDraw(Edge edge, DrawFrame frame) {
        if (frame.diagnosticMask == 0 || edge.diagnosticReports >= 3
                || !isolation.atRequestedSize(frame.width, frame.height)) return;
        Object outline = edge.popupOutline == null ? null : edge.popupOutline.get();
        String event = "mode=" + frame.diagnosticMask + " token=" + edge.spec.token.id
                + " node=" + identity(frame.node) + " outer=" + identity(outline)
                + " size=" + frame.width + "x" + frame.height + " bounds=" + edge.region.toShortString()
                + " tag=" + edge.tag + " alpha=" + (edge.bridge == null ? 0 : edge.bridge.drawable.getAlpha())
                + " sfSubmitted=" + frame.compositorDrawn + " sfProfileAtDraw=unobserved"
                + " agslRecorded=" + frame.opticsDrawn + " agslIsolated=" + frame.diagnosticAgslSkipped
                + " outerFillReplacementAdmitted=" + popupDrawn(outline) + " innerFill=compose"
                + " composeRimAttenuated=" + edge.spec.token.rimAttenuated + " " + frame.opticsParameters;
        if (event.equals(edge.diagnosticDraw)) return;
        edge.diagnosticDraw = event;
        edge.diagnosticReports++;
        Probe.log("QS_COMPOSITION_PROOF", event);
    }

    private void closeRegions(String reason) {
        stopColorWatch(reason);
        suppressed = false;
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
    private UnaryOperator<float[]> backdropRgb = out -> null;
    private IntSupplier containerFill = () -> QuickSettingsGlass.CLEAR;
    private final float[] centralUnderScratch = new float[3];
    private int activeColorMode = -1;
    private float displayHdrRatio = 1f;
    private QsCentralChroma lastCentralRoute;
    private Handler mainHandler;
    private ExecutorService colorWorker;
    private boolean colorWatching, colorInFlight, colorUnknown;
    private int colorWatchGeneration;
    /** Samples taken and containers invalidated in this opening, for QS_COLOR_WATCH. */
    private int colorSamples, colorRedraws;
    private final Runnable colorWatchTick = this::sampleColorAsync;
    private Display hdrDisplay;
    private Consumer<Display> hdrListener;

    /** The capsules' glass optics (APK-side, with or without the compositor). */
    void optics(QsCapsuleOptics o, BooleanSupplier light) {
        optics(o, light, () -> 1d);
    }

    /** Scene-specific light gain; legacy callers retain neutral gain through the overload. */
    void optics(QsCapsuleOptics o, BooleanSupplier light, DoubleSupplier gain) {
        optics(o, light, gain, null, null);
    }

    /** Scene optics with measured backdrop RGB and container fill for central-grid P3/HDR composition. */
    void optics(QsCapsuleOptics o, BooleanSupplier light, DoubleSupplier gain,
            UnaryOperator<float[]> rgb, IntSupplier fill) {
        optics = o;
        lightScene = light == null ? () -> false : light;
        lightGain = gain == null ? () -> 1d : gain;
        backdropRgb = rgb == null ? out -> null : rgb;
        containerFill = fill == null ? () -> QuickSettingsGlass.CLEAR : fill;
    }

    private Handler main() {
        if (mainHandler == null) mainHandler = new Handler(Looper.getMainLooper());
        return mainHandler;
    }

    private ExecutorService colorWorker() {
        if (colorWorker == null) {
            colorWorker = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "OULG-QS-ColorWatch");
                t.setDaemon(true);
                return t;
            });
        }
        return colorWorker;
    }

    private static Display resolveDisplay(View v) {
        if (v == null) return null;
        Display d = v.getDisplay();
        if (d != null) return d;
        Context ctx = v.getContext();
        if (ctx == null) return null;
        try {
            DisplayManager dm = ctx.getSystemService(DisplayManager.class);
            return dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static float currentHdrRatio(Display display) {
        if (Build.VERSION.SDK_INT < 34 || display == null) return 1f;
        try {
            return display.isHdrSdrRatioAvailable() ? display.getHdrSdrRatio() : 1f;
        } catch (RuntimeException | LinkageError e) {
            return 1f;
        }
    }

    private void registerHdrListener(View v) {
        if (Build.VERSION.SDK_INT < 34 || v == null) return;
        Display d = resolveDisplay(v);
        if (d == null || d == hdrDisplay) return;
        unregisterHdrListener();
        try {
            if (!d.isHdrSdrRatioAvailable()) return;
            Consumer<Display> listener = changed -> onHdrRatioChanged(currentHdrRatio(changed));
            d.registerHdrSdrRatioChangedListener(main()::post, listener);
            hdrDisplay = d;
            hdrListener = listener;
            displayHdrRatio = currentHdrRatio(d);
        } catch (RuntimeException | LinkageError e) {
            Probe.error("QS_CENTRAL_HDR_LISTENER_FAILED", e);
        }
    }

    private void unregisterHdrListener() {
        if (Build.VERSION.SDK_INT < 34 || hdrDisplay == null || hdrListener == null) return;
        try {
            hdrDisplay.unregisterHdrSdrRatioChangedListener(hdrListener);
        } catch (RuntimeException | LinkageError ignored) { }
        hdrDisplay = null;
        hdrListener = null;
    }

    private synchronized void onHdrRatioChanged(float ratio) {
        float normalized = Float.isFinite(ratio) && ratio > 1.01f ? ratio : 1f;
        if (displayHdrRatio == normalized) return;
        displayHdrRatio = normalized;
        if (visible && ready && enabled.getAsBoolean()) {
            reconcileCentralChroma("hdrChange", false);
        }
    }

    private void startColorWatch() {
        if (colorWatching || !visible || !enabled.getAsBoolean()) return;
        View v = host.get();
        if (v == null || !v.isAttachedToWindow()) return;
        colorWatching = true;
        colorInFlight = false;
        colorUnknown = false;
        colorSamples = colorRedraws = 0;
        main().removeCallbacks(colorWatchTick);
        // Sample immediately on QS open so P3 displays switch before settling, then at 33 ms cadence.
        main().post(colorWatchTick);
    }

    private void stopColorWatch(String why) {
        if (!colorWatching) return;
        colorWatching = false;
        colorInFlight = false;
        colorWatchGeneration++;
        if (mainHandler != null) mainHandler.removeCallbacks(colorWatchTick);
        // One line per opening: redraws near samples x containers would be the #257 loop again.
        Probe.log("QS_COLOR_WATCH", "state=stop why=" + why + " samples=" + colorSamples
                + " redraws=" + colorRedraws + " nodes=" + nodes.size());
    }

    /** Foreground task change while QS is open: sample compositor color mode immediately. */
    synchronized void kickColorWatch() {
        if (!colorWatching || colorInFlight || !visible) return;
        main().removeCallbacks(colorWatchTick);
        main().post(colorWatchTick);
    }

    private void sampleColorAsync() {
        final Context context;
        final int generation;
        final long started;
        synchronized (this) {
            if (!colorWatching || colorInFlight) return;
            View v = host.get();
            if (!visible || !enabled.getAsBoolean() || v == null || !v.isAttachedToWindow()) {
                stopColorWatch("ineligible");
                return;
            }
            context = v.getContext();
            generation = colorWatchGeneration;
            started = android.os.SystemClock.uptimeMillis();
            colorInFlight = true;
        }
        colorWorker().execute(() -> {
            int mode = P3DisplayProbe.activeColorMode(context);
            main().post(() -> onColorSampled(generation, mode, started));
        });
    }

    private void onColorSampled(int sampleGeneration, int mode, long sampleStarted) {
        boolean reschedule;
        synchronized (this) {
            ShadeColorReconcile.Outcome outcome = ShadeColorReconcile.accept(
                    colorWatching, sampleGeneration, colorWatchGeneration, mode, activeColorMode);
            if (outcome == ShadeColorReconcile.Outcome.STALE) return;
            colorInFlight = false;
            colorSamples++;
            if (outcome == ShadeColorReconcile.Outcome.UNKNOWN) {
                if (!colorUnknown && Probe.trace) {
                    Probe.log("QS_CENTRAL_COLOR_UNKNOWN", "kept=" + activeColorMode
                            + " generation=" + sampleGeneration);
                }
                colorUnknown = true;
            } else {
                colorUnknown = false;
                int previous = activeColorMode;
                activeColorMode = ShadeColorReconcile.next(outcome, mode, previous);
                boolean modeChanged = outcome == ShadeColorReconcile.Outcome.CHANGED;
                reconcileCentralChroma(modeChanged ? "colorWatch" : "colorSync", modeChanged);
            }
            reschedule = colorWatching && visible && enabled.getAsBoolean();
            if (!reschedule) stopColorWatch("ineligible");
        }
        if (reschedule) {
            long now = android.os.SystemClock.uptimeMillis();
            main().postDelayed(colorWatchTick, Math.max(ShadeColorReconcile.MIN_GAP_MS,
                    ShadeColorReconcile.INTERVAL_MS - (now - sampleStarted)));
        }
    }

    private QsCentralChroma resolveCentralChroma() {
        float[] measured = backdropRgb.apply(centralUnderScratch);
        int fillArgb = containerFill.getAsInt();
        return QsCentralChroma.resolve(
                Tuning.get().edgePremulMode,
                P3DisplayProbe.edgeCompatEnabled(),
                activeColorMode,
                displayHdrRatio,
                measured,
                fillArgb,
                QsCapsuleOptics.hdrProgramAvailable());
    }

    private void reconcileCentralChroma(String phase, boolean forceLog) {
        QsCentralChroma next = resolveCentralChroma();
        boolean routeChanged = lastCentralRoute == null || !next.sameRouteAs(lastCentralRoute);
        int invalidated = invalidateStaleChroma(next);
        colorRedraws += invalidated;
        if (!routeChanged && !forceLog && !(Probe.trace && invalidated > 0)) return;
        lastCentralRoute = next;
        boolean suppressedCenter = false;
        for (Edge e : nodes.values()) if (e.centralGrid && e.centralGridRegionSuppressed) { suppressedCenter = true; break; }
        Probe.log("QS_CENTRAL_CHROMA_ROUTE", "session=" + coverage.session()
                + " phase=" + phase
                + " mode=" + next.colorMode
                + " chroma=" + next.chroma
                + " edge=" + next.edge
                + " program=" + next.programName()
                + " blend=" + next.edge.blendName()
                + " composition=" + next.edge.composition
                + " hdrRatio=" + String.format(Locale.ROOT, "%.2f", next.displayHdrRatio)
                + " exposure=" + next.programGain
                + " p3Compat=" + next.p3Compat
                + " under=" + String.format(Locale.ROOT, "%.3f/%.3f/%.3f", next.underR, next.underG, next.underB)
                + " measuredUnder=" + next.measuredUnder
                + " centerRegionSuppressed=" + suppressedCenter
                + " invalidated=" + invalidated);
    }

    /** Asks the containers not showing {@code next} to draw again; the ones that match are left alone. */
    private int invalidateStaleChroma(QsCentralChroma next) {
        if (invalidateDraw == null) return 0;
        long now = android.os.SystemClock.uptimeMillis();
        List<Object> stale = null;
        for (Map.Entry<Object, Edge> entry : nodes.entrySet()) {
            Edge e = entry.getValue();
            if (entry.getKey() == null || e == null || !e.chromaEligible
                    || !e.chromaRedraw.due(next, e.lastCentralDrawnChroma, now)) continue;
            if (stale == null) stale = new ArrayList<>();
            stale.add(entry.getKey());
        }
        if (stale == null) return 0;
        int n = 0;
        for (Object node : stale) {
            try { invalidateDraw.invoke(null, node); n++; }
            catch (ReflectiveOperationException | RuntimeException e) {
                invalidateDraw = null;
                Probe.error("QS_EDGE_REDRAW_FAILED", e);
                break;
            }
        }
        return n;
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

    /** WP1: draw-phase suppression of duplicate popup outlines or transient 0-radius return outlines. */
    interface RimSuppression { void suppressed(QsOpticsCoverage.Token token, boolean suppressed, String reason); }
    private volatile RimSuppression rimSuppression = (t, s, r) -> {};
    void onRimSuppression(RimSuppression r) { rimSuppression = r == null ? (t, s, rsn) -> {} : r; }

    private void notifyRimSuppression(QsOpticsCoverage.Token token, String reason) {
        boolean suppressed = token.rimHidden();
        try { rimSuppression.suppressed(token, suppressed, reason); }
        catch (RuntimeException | LinkageError ex) { Probe.error("QS_RIM_SUPPRESS_FAILED", ex); }
    }

    /** True while QS is actively animating (expansion in flight, popup open, or slider drag). */
    boolean isAnimating() {
        return suppressed || activePopupDetails > 0
                || (lastExpansion > 0.01f && lastExpansion < 0.99f);
    }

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
        if (frame != null && frame.node == node && frame.suppressedByPopupDetail) return;
        boolean outerDetail = QsDetailOwner.outer(e.spec.token.role);
        if (outerDetail && (frame == null || frame.node != node
                || !frame.nativeFillSuppressed || frame.detailRadius <= 0f)) return;
        // A slider drag: Samsung fades every other capsule, and their light goes with their
        // compositor regions (suppress) instead of relying on the layer alpha alone. The dragged
        // slider's container keeps its optics. Not a failure: the outline state is left as it is.
        if (dragging && !outerDetail && !e.spec.token.role.equals("slider")) return;
        if (o == null || !QsCapsuleOptics.available() || !enabled.getAsBoolean()) {
            coverage.stage(e.spec.token, "fallback", "disabled-or-shader"); return;
        }
        coverage.stage(e.spec.token, "attempt", rimOnlyOverlay ? "after-node-rim" : "drawContent");
        boolean sample = (++agslDrawCalls & 63) == 0;
        long started = sample ? android.os.SystemClock.elapsedRealtimeNanos() : 0L;
        try {
            boolean recorded = frame != null && frame.node == node && frame.width > 0f;
            long size = recorded ? 0L : (Long) getSize.invoke(scope);
            float w = recorded ? frame.width : Float.intBitsToFloat((int) (size >>> 32));
            float h = recorded ? frame.height : Float.intBitsToFloat((int) size);
            float density = recorded ? frame.density : (Float) getDensity.invoke(scope);
            long isoNow = android.os.SystemClock.uptimeMillis();
            if (isolation.matches(e.spec.token.id, e.spec.token.role, w, h, isoNow)) {
                learnIsolated(e);
                if (isolation.off(e.spec.token.id, e.spec.token.role, w, h, QsLayerIsolation.AGSL, isoNow)) {
                    // Diagnostic: this box's AGSL optics are not drawn; its outline state is left as it is.
                    if (isolation.firstHit(QsLayerIsolation.AGSL))
                        Probe.log("QS_LAYER_ISOLATION", "state=applied layer=agsl id=" + e.spec.token.id
                                + " role=" + e.spec.token.role + " w=" + w + " h=" + h);
                    if (frame != null && frame.node == node && frame.diagnosticMask != 0)
                        frame.diagnosticAgslSkipped = true;
                    return;
                }
            }
            Object canvas = contextCanvas.invoke(drawContext.invoke(scope));
            Object raw = nativeCanvas.getDeclaringClass().isInstance(canvas) ? nativeCanvas.get(canvas) : null;
            if (!(raw instanceof android.graphics.Canvas) || !((android.graphics.Canvas) raw).isHardwareAccelerated()) {
                result(e.spec.token, false, "no-hardware-canvas"); return;
            }
            int out = QuickSettingsGlass.edgeOutset(e.spec.border, density);
            if (container(e) && out > 0) {
                synchronized (this) {
                    if (activePopupDetailSurrounding(node, e, Math.round(w), Math.round(h), out) != null) return;
                }
            }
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
                if (container(e) && QsDetailFillPolicy.popupCoherent()) {
                    if (e.spec.token.transientInvalidFrames < 2) {
                        e.spec.token.transientInvalidFrames++;
                        notifyRimSuppression(e.spec.token, "transient-radius");
                    } else if (e.spec.token.transientInvalidFrames == 2) {
                        e.spec.token.transientInvalidFrames++;
                        notifyRimSuppression(e.spec.token, "transient-radius-timeout");
                    }
                }
                result(e.spec.token, false, INVALID_CORNER_RADIUS);
                return;
            }
            if (e.spec.token.transientInvalidFrames > 0) {
                e.spec.token.transientInvalidFrames = 0;
                notifyRimSuppression(e.spec.token, "radius-resolved");
            }
            radius = effective;
            boolean media = !usesCompositor(e.spec.token.role);
            int agslMode = frame == null ? 0 : frame.diagnosticMask & (QsLayerIsolation.AGSL_PROOF | QsLayerIsolation.AGSL_LEGACY);
            boolean alignPopup = e.popupOutline != null && e.popupOutline.get() != null;
            boolean centralGrid = QsLayerIsolation.isCentralGrid(e.spec.token.role, alignPopup, w + 2f * out);
            boolean chromaEligible = QsLayerIsolation.isChromaContainer(e.spec.token.role, alignPopup);
            QsCentralChroma containerChroma = null;
            boolean centerSuppressed = false;
            boolean bridgeActive = false;
            synchronized (this) {
                e.centralGrid = centralGrid;
                e.chromaEligible = chromaEligible;
                if (chromaEligible && agslMode == 0) {
                    containerChroma = resolveCentralChroma();
                    centerSuppressed = e.centralGridRegionSuppressed;
                    bridgeActive = e.bridge != null;
                }
            }
            boolean lightNow = lightScene.getAsBoolean();
            float gainNow = sceneGain();
            long perf = Perf.start(Perf.QS_OPTICS);
            boolean success;
            try {
                success = o.draw(node, (android.graphics.Canvas) raw, x, y, w, h, radius,
                    density, lightNow, rimOnlyOverlay, media, gainNow, 1f, agslMode, containerChroma);
            } finally { Perf.end(Perf.QS_OPTICS, perf); }
            if (frame != null && frame.diagnosticMask != 0)
                frame.opticsParameters = o.diagnosticUniforms(w, h, radius, density, lightNow, gainNow)
                        + " order=" + (rimOnlyOverlay ? "after-node-rim" : "drawContent");
            if (frame != null && frame.node == node) frame.opticsDrawn = success;
            boolean first = !e.spec.token.drawn;
            result(e.spec.token, success, success ? "agsl" : "shader-or-size");
            if (success && containerChroma != null) {
                long session = coverage.session();
                boolean logRoute;
                synchronized (this) {
                    logRoute = e.lastCentralDrawnSession != session
                            || e.lastCentralDrawnChroma == null
                            || !containerChroma.sameRouteAs(e.lastCentralDrawnChroma)
                            || e.lastCentralDrawnLight != lightNow;
                    e.lastCentralDrawnChroma = containerChroma;
                    e.lastCentralDrawnLight = lightNow;
                    e.lastCentralDrawnSession = session;
                    lastCentralRoute = containerChroma;
                }
                if (logRoute && (centralGrid || Probe.trace)) {
                    Probe.log(centralGrid ? "QS_CENTRAL_OPTICS_DRAWN" : "QS_CONTAINER_OPTICS_DRAWN",
                            "session=" + session
                            + " id=" + e.spec.token.id
                            + " w=" + w + " h=" + h + " radius=" + radius
                            + " mode=" + containerChroma.colorMode
                            + " chroma=" + containerChroma.chroma
                            + " edge=" + containerChroma.edge
                            + " program=" + containerChroma.programName()
                            + " blend=" + containerChroma.edge.blendName()
                            + " composition=" + containerChroma.edge.composition
                            + " hdrRatio=" + String.format(Locale.ROOT, "%.2f", containerChroma.displayHdrRatio)
                            + " exposure=" + containerChroma.programGain
                            + " p3Compat=" + containerChroma.p3Compat
                            + " under=" + String.format(Locale.ROOT, "%.3f/%.3f/%.3f",
                                    containerChroma.underR, containerChroma.underG, containerChroma.underB)
                            + " measuredUnder=" + containerChroma.measuredUnder
                            + " centerRegionSuppressed=" + centerSuppressed
                            + " centerBridgeActive=" + bridgeActive
                            + " light=" + lightNow
                            + " " + o.diagnosticUniforms(w, h, radius, density, lightNow, gainNow));
                }
            }
            if (success && first && Probe.trace) Probe.log("QS_OPTICS_DRAWN", "session=" + coverage.session()
                    + " id=" + e.spec.token.id + " role=" + e.spec.token.role + " w=" + w + " h=" + h
                    + " radius=" + radius + " hardware=true layer="
                    + (rimOnlyOverlay ? "after-node-rim" : "drawContent")
                    + " light=" + lightNow);
            if (success && first && Probe.trace) {
                io.github.igorcv88.oneuiliquidglass.glass.Tuning tuning = io.github.igorcv88.oneuiliquidglass.glass.Tuning.get();
                Probe.log("QS_EDGE_LAYER_STACK", "session="+coverage.session()+" id="+e.spec.token.id
                        +" role="+e.spec.token.role+" composeOutline=true agsl="+success
                        +" compositor="+usesCompositor(e.spec.token.role)+" fallbackOverlay="+rimOnlyOverlay
                        +" lightScene="+lightNow+" qsGlint="+tuning.qsGlint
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

    private boolean detailOpen() {
        for (Map.Entry<Object, Edge> entry : nodes.entrySet()) {
            Edge e = entry.getValue();
            if (QsDetailOwner.outer(e.spec.token.role)
                    && (e.awaitingVisibleDraw || QsComposeGeometry.alpha(entry.getKey()) > 0f)) return true;
        }
        return false;
    }

    synchronized void suppress(boolean on) {
        if (on && detailOpen()) return;
        if (suppressed == on) return;
        suppressed = on;
        int released = 0;
        if (on) {
            clearPool();
            for (Edge e : nodes.values())
                if (e.bridge != null && !QsDetailOwner.outer(e.spec.token.role)) { e.release(); released++; }
        }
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
    private volatile boolean centerGlassEnabled;
    private static boolean readCenterGlass() {
        try {
            Class<?> props = Class.forName("android.os.SystemProperties");
            Object v = props.getMethod("get", String.class, String.class).invoke(null, "debug.oulg.qscenterglass", "");
            return "1".equals(v == null ? "" : String.valueOf(v).trim());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return false;
        }
    }
    private void armIsolation() {
        centerGlassEnabled = readCenterGlass();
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
        int clamped = QuickSettingsGlass.edgeBlurPx(blur);
        if (blurPx == clamped) return;
        blurPx = clamped;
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
        unregisterHdrListener();
        closeRegions("detach"); hostGeneration++;
        activeColorMode = -1;
        displayHdrRatio = 1f;
        lastCentralRoute = null;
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
        unregisterHdrListener();
        stopColorWatch("unwatch");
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
