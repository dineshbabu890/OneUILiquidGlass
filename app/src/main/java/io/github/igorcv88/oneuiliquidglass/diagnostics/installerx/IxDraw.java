package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.os.Looper;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Draw-side capture of the InstallerX probe, active only on frames a window selected: canvas draw and
 * clip operations (with the recording's matrix, clip and RenderNode, and the Compose draw node that
 * issued them), changes of watched layer RenderNodes, and the blur requests the process sends to the
 * compositor. Text operations keep position and paint only.
 */
final class IxDraw {
    private IxDraw() {}

    private static final Set<String> DRAW_OPS = new HashSet<>(Arrays.asList(
            "drawRect", "drawRoundRect", "drawDoubleRoundRect", "drawPath", "drawOval", "drawCircle", "drawArc",
            "drawColor", "drawPaint", "drawBitmap", "drawLine", "drawLines", "drawText", "drawTextRun",
            "drawRenderNode", "drawPatch"));
    private static final Set<String> CLIP_OPS = new HashSet<>(Arrays.asList(
            "clipRect", "clipPath", "clipOutRect", "clipOutPath"));
    private static final Set<String> RN_SETTERS = new HashSet<>(Arrays.asList(
            "setAlpha", "setTranslationX", "setTranslationY", "setTranslationZ", "setScaleX", "setScaleY",
            "setRotationX", "setRotationY", "setRotationZ", "setPivotX", "setPivotY", "setElevation", "setPosition",
            "setOutline", "setClipToOutline", "setClipRect", "setClipToBounds", "setRenderEffect",
            "setUseCompositingLayer", "setCameraDistance", "setHasOverlappingRendering"));
    static final int MAX_OPS = 1500;

    /** The window whose draw is under way (set by its OnDrawListener, main thread). */
    static IxWindows.Win current;
    static boolean capturing;
    static int frame, ops;
    private static int depth;
    private static final ArrayDeque<Object> drawNodes = new ArrayDeque<>();
    private static final Matrix matrix = new Matrix();
    private static final float[] values = new float[9];
    private static final Rect clip = new Rect();
    private static final RectF pathBounds = new RectF();
    private static boolean recordingNodeTried;

    /** Draw node whose fill is veiled (experimental stage only) and the alpha it is drawn with. */
    static Object veilNode;
    static int veilAlpha = 0x40;
    /** Fill candidates seen on the window's selected frame, for the experimental stage. */
    static IxRegion.Collector collector;

    static boolean tracking() { return IxGate.glass || capturing || veilNode != null; }

    static void install() {
        int canvas = 0, rn = 0, tx = 0, text = 0;
        for (String name : new String[]{"android.graphics.Canvas", "android.graphics.BaseRecordingCanvas",
                "android.graphics.RecordingCanvas"}) {
            Class<?> c;
            try { c = Class.forName(name); } catch (ClassNotFoundException e) { IxLog.line("IX_HOOK", "class=" + name + " missing"); continue; }
            for (Method m : c.getDeclaredMethods()) {
                int mod = m.getModifiers();
                if (Modifier.isStatic(mod) || Modifier.isAbstract(mod) || !Modifier.isPublic(mod)) continue;
                if (IxGate.glass && (m.getName().equals("drawText") || m.getName().equals("drawTextRun"))) {
                    try { XposedBridge.hookMethod(m, TEXT); text++; }
                    catch (Throwable t) { IxLog.line("IX_HOOK", "text=" + m + " error=" + t.getClass().getSimpleName()); }
                    continue;
                }
                if (IxGate.glass && !m.getName().equals("drawRoundRect") && !m.getName().equals("drawPath")
                        && !m.getName().equals("drawRect") && !m.getName().equals("drawBitmap")) continue;
                if (IxGate.glass && m.getName().equals("drawBitmap")) {
                    try { XposedBridge.hookMethod(m, ICON); text++; }
                    catch (Throwable t) { IxLog.line("IX_HOOK", "icon=" + m + " error=" + t.getClass().getSimpleName()); }
                    continue;
                }
                boolean draw = DRAW_OPS.contains(m.getName()), clipOp = CLIP_OPS.contains(m.getName());
                if (!draw && !clipOp) continue;
                try { XposedBridge.hookMethod(m, OP); canvas++; }
                catch (Throwable t) { IxLog.line("IX_HOOK", "op=" + m + " error=" + t.getClass().getSimpleName()); }
            }
        }
        if (!IxGate.glass) for (Method m : RenderNode.class.getDeclaredMethods()) {
            int mod = m.getModifiers();
            if (Modifier.isStatic(mod) || !Modifier.isPublic(mod) || !RN_SETTERS.contains(m.getName())) continue;
            try { XposedBridge.hookMethod(m, RN); rn++; }
            catch (Throwable t) { IxLog.line("IX_HOOK", "renderNode=" + m.getName() + " error=" + t.getClass().getSimpleName()); }
        }
        try {
            Class<?> t = Class.forName("android.view.SurfaceControl$Transaction");
            for (Method m : t.getDeclaredMethods()) {
                if (IxGate.glass && !IxGate.validation) continue;
                if (!m.getName().equals("setBlurRegions") && !m.getName().equals("setBackgroundBlurRadius")) continue;
                try { XposedBridge.hookMethod(m, TX); tx++; }
                catch (Throwable e) { IxLog.line("IX_HOOK", "transaction=" + m.getName() + " error=" + e.getClass().getSimpleName()); }
            }
        } catch (ClassNotFoundException | LinkageError e) { IxLog.error("IX_HOOK_TRANSACTION", e); }
        IxLog.line("IX_HOOK", "canvasOps=" + canvas + " textOps=" + text + " renderNodeSetters=" + rn + " blurTransactions=" + tx
                + " (setBlurRegions absent = hidden API not visible to the module)");
    }

    // ------------------------------------------------------------------ frames

    static void beginWindow(IxWindows.Win w, boolean capture) {
        endFrame();
        current = w;
        capturing = capture;
        drawNodes.clear();
        if (!capture) return;
        frame++;
        ops = 0;
        IxLog.line("IX_FRAME", "w=" + w.id + " f=" + frame + " reason=" + w.captureReason);
    }

    static void endFrame() {
        if (capturing && current != null) {
            IxLog.line("IX_FRAME_END", "w=" + current.id + " f=" + frame + " ops=" + ops);
            if (collector != null && collector.window == current) { IxRegion.Collector c = collector; collector = null; c.done(); }
        }
        capturing = false;
        current = null;
    }

    // ------------------------------------------------------------------ draw nodes

    private static final Set<Method> HOOKED_DRAW = new HashSet<>();
    static boolean outlineInstalled;

    static void watchDrawClass(Class<?> c) {
        Method m = ComposeAbi.drawMethod(c);
        IxNames names = IxNames.current;
        boolean background = names.is(c, IxProbe.BACKGROUND_NODE);
        if (IxGate.glass && background) {
            // drawOutline is the narrow target; R8 inlines it into draw in official releases, where
            // the structural draw method found above is the only correct hook.
            Method outline = names.methodOf(c.getClassLoader(), x -> x.getDeclaringClass() == c
                    && x.getReturnType() == void.class && !Modifier.isStatic(x.getModifiers())
                    && x.getParameterTypes().length == 1, IxProbe.BACKGROUND_NODE + ".drawOutline");
            // Order: drawOutline, then the mapped draw, then the structural draw found above (fallback).
            Method draw = outline != null ? null : names.methodOf(c.getClassLoader(), x -> x.getDeclaringClass() == c
                    && x.getReturnType() == void.class && !Modifier.isStatic(x.getModifiers())
                    && x.getParameterTypes().length == 1, IxProbe.BACKGROUND_NODE + ".draw");
            String using = outline != null ? "outline" : draw != null ? "mapped-draw" : m != null ? "structural-draw" : "none";
            if (outline != null) m = outline;
            else if (draw != null) {
                if (m != null && !m.equals(draw)) IxLog.line("IX_OUTLINE_ABI", "structural=" + m.getName() + " mapped=" + draw.getName() + " using=mapped");
                m = draw;
            }
            if (IxGate.validation) IxLog.line("IX_OUTLINE_ABI", "outline=" + names.status(IxProbe.BACKGROUND_NODE + ".drawOutline") + " using=" + using);
        }
        if (IxGate.glass && background && names.status(IxProbe.BACKGROUND_NODE + ".drawOutline").equals("kept")) {
            // Rectangular fills (the Miuix sheet's overscroll strip) have their own method there.
            Method rect = names.methodOf(c.getClassLoader(), x -> x.getDeclaringClass() == c
                    && x.getReturnType() == void.class && !Modifier.isStatic(x.getModifiers())
                    && x.getParameterTypes().length == 1, IxProbe.BACKGROUND_NODE + ".drawRect");
            if (rect != null) hookDraw(c, rect, false);
        }
        if (m != null) hookDraw(c, m, background);
    }

    private static void hookDraw(Class<?> c, Method m, boolean background) {
        synchronized (HOOKED_DRAW) {
            if (!HOOKED_DRAW.add(m)) return;
        }
        try {
            XposedBridge.hookMethod(m, DRAW_NODE);
            if (background) outlineInstalled = true;
            IxLog.line("IX_DRAW_NODE_HOOK", "class=" + m.getDeclaringClass().getName() + " method=" + m.getName()
                    + " scope=" + m.getParameterTypes()[0].getName());
        } catch (Throwable t) {
            IxLog.line("IX_DRAW_NODE_HOOK", "class=" + c.getName() + " error=" + t.getClass().getSimpleName());
        }
    }

    private static final XC_MethodHook DRAW_NODE = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            if (!tracking() || Looper.myLooper() != Looper.getMainLooper()) return;
            if (IxGate.glass) {
                if (current == null || !"dialog".equals(current.kind)) return;
                try { if (!IxComposeHost.owns(p.args[0],p.thisObject)) return; }
                catch (IllegalAccessException e) { IxLog.error("IX_OWNER",e); return; }
            }
            drawNodes.push(p.thisObject);
            p.setObjectExtra("ix", Boolean.TRUE);
        }
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.getObjectExtra("ix") == null) return;
            if (!drawNodes.isEmpty() && drawNodes.peek() == p.thisObject) drawNodes.pop();
            else drawNodes.remove(p.thisObject);
        }
    };

    // ------------------------------------------------------------------ canvas operations

    private static final XC_MethodHook OP = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            if (!tracking() || Looper.myLooper() != Looper.getMainLooper()) return;
            if (IxGate.glass && (drawNodes.isEmpty() || !IxGate.probe())) return;
            depth++;
            p.setObjectExtra("ixDepth", Boolean.TRUE);
            if (depth != 1) return;
            Canvas canvas = (Canvas) p.thisObject;
            if (!canvas.isHardwareAccelerated()) return;
            String op = p.method.getName();
            Object node = drawNodes.peek();
            Paint paint = paint(p.args);
            if (IxGate.glass && current != null && node != null && paint != null) {
                try {
                    if (current.material.draw(node, canvas, p.args, paint)) p.setResult(null);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    current.material.fail(e);
                }
                return;
            }
            if (veilNode != null && node == veilNode && paint != null && paint.getStyle() == Paint.Style.FILL
                    && (op.equals("drawRoundRect") || op.equals("drawRect") || op.equals("drawPath"))) {
                int a = paint.getAlpha();
                p.setObjectExtra("ixAlpha", a);
                paint.setAlpha(Math.max(1, a * veilAlpha / 255));
            }
            if (!capturing || current == null) return;
            if (collector != null && collector.window == current && node != null && paint != null
                    && paint.getStyle() == Paint.Style.FILL) {
                try { collector.offer(op, node, p.args, paint, canvas); } catch (RuntimeException ignored) { }
            }
            if (ops >= MAX_OPS) { if (ops++ == MAX_OPS) IxLog.line("IX_OP_CUT", "w=" + current.id + " f=" + frame); return; }
            ops++;
            try { IxLog.line("IX_OP", describe(canvas, op, p.args, node)); }
            catch (RuntimeException e) { IxLog.line("IX_OP", "w=" + current.id + " f=" + frame + " op=" + op + " describe=" + e.getClass().getSimpleName()); }
        }
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.getObjectExtra("ixDepth") == null) return;
            depth--;
            Object a = p.getObjectExtra("ixAlpha");
            if (a != null) { Paint paint = paint(p.args); if (paint != null) paint.setAlpha((Integer) a); }
        }
    };

    // ------------------------------------------------------------------ text ink

    private static int textDepth;
    /** Runs re-inked per window, for one summary line per decision. */
    static int textRuns, textKept;

    /**
     * Render-only ink of the dialog's text: the paint's colour is changed for this one draw call
     * and restored after it, so no TextStyle, ColorScheme or LocalContentColor is ever written.
     * Only while a glass dialog window records, only with a decision, never on shader text, and
     * once per call (Canvas overloads that delegate to each other keep the outer colour).
     */
    private static final XC_MethodHook TEXT = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            if (Looper.myLooper() != Looper.getMainLooper()) return;
            if (textDepth++ > 0) { p.setObjectExtra("ixTextDepth", Boolean.TRUE); return; }
            p.setObjectExtra("ixTextDepth", Boolean.TRUE);
            IxWindows.Win w = current;
            if (w == null || !"dialog".equals(w.kind) || w.material == null) return;
            int ink = w.material.textInk();
            Paint paint = paint(p.args);
            if (paint == null || paint.getShader() != null) return;
            int native_ = paint.getColor();
            Integer action = w.material.actionText(drawNodes, native_);
            if (action == null && ink == IxInk.UNKNOWN) return;
            if (action == null && w.material.keepsColours(drawNodes)) { textKept++; return; }
            int inked = action != null ? action
                    : w.material.badge(paint) ? IxSheet.badgeText(ink, native_) : IxInk.text(ink, native_);
            if (inked == native_) { textKept++; return; }
            p.setObjectExtra("ixTextColor", native_);
            paint.setColor(inked);
            textRuns++;
        }
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.getObjectExtra("ixTextDepth") == null) return;
            textDepth--;
            Object c = p.getObjectExtra("ixTextColor");
            if (c == null) return;
            Paint paint = paint(p.args);
            if (paint != null) paint.setColor((Integer) c);
        }
    };

    /**
     * The Miuix sheet's icons (close, back, settings) in the same ink as its text: Compose draws a
     * vector as a cached bitmap under a SRC_IN tint, which is swapped for this one call. Untinted
     * bitmaps (the app's icon) are IxIcon's; other windows are left alone.
     */
    private static final XC_MethodHook ICON = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            if (Looper.myLooper() != Looper.getMainLooper()) return;
            IxWindows.Win w = current;
            if (w == null || !w.material.sheet()) return;
            Paint paint = paint(p.args);
            if (paint == null || !(paint.getColorFilter() instanceof android.graphics.BlendModeColorFilter)) return;
            android.graphics.BlendModeColorFilter f = (android.graphics.BlendModeColorFilter) paint.getColorFilter();
            if (f.getMode() != android.graphics.BlendMode.SRC_IN || w.material.keepsColours(drawNodes)) return;
            int inked = IxInk.text(w.material.textInk(), f.getColor());
            if (inked == f.getColor()) return;
            p.setObjectExtra("ixIconFilter", f);
            paint.setColorFilter(new android.graphics.BlendModeColorFilter(inked, android.graphics.BlendMode.SRC_IN));
        }
        @Override protected void afterHookedMethod(MethodHookParam p) {
            Object f = p.getObjectExtra("ixIconFilter");
            Paint paint = f == null ? null : paint(p.args);
            if (paint != null) paint.setColorFilter((android.graphics.ColorFilter) f);
        }
    };

    private static Paint paint(Object[] args) {
        for (int i = args.length - 1; i >= 0; i--) if (args[i] instanceof Paint) return (Paint) args[i];
        return null;
    }

    private static String describe(Canvas canvas, String op, Object[] args, Object node) {
        StringBuilder b = new StringBuilder(256);
        b.append("w=").append(current.id).append(" f=").append(frame).append(" i=").append(ops)
                .append(" op=").append(op);
        Object owner = null;
        if (node != null) synchronized (IxTree.MOD_OWNER) { owner = IxTree.MOD_OWNER.get(node); }
        b.append(" dn=").append(IxFormat.id(node)).append(node == null ? "" : ":" + node.getClass().getName())
                .append(" ln=").append(IxFormat.id(owner))
                .append(" c=").append(IxFormat.id(canvas)).append(" rec=").append(IxFormat.id(recording(canvas)))
                .append(" save=").append(canvas.getSaveCount());
        boolean text = op.startsWith("drawText");
        b.append(" a=");
        boolean first = true;
        int floats = 0;
        for (Object a : args) if (a instanceof Float) floats++;
        int seenFloats = 0;
        for (Object a : args) {
            String s = null;
            if (a instanceof Float) {
                seenFloats++;
                if (!text || seenFloats > floats - 2) s = IxFormat.f((Float) a);
            } else if (a instanceof Integer) {
                if (!text) s = Integer.toString((Integer) a);
            } else if (a instanceof RectF) {
                RectF r = (RectF) a;
                s = IxFormat.f(r.left) + "," + IxFormat.f(r.top) + "," + IxFormat.f(r.right) + "," + IxFormat.f(r.bottom);
            } else if (a instanceof Rect) {
                s = ((Rect) a).toShortString();
            } else if (a instanceof Path) {
                ((Path) a).computeBounds(pathBounds, true);
                s = "path[" + IxFormat.f(pathBounds.left) + "," + IxFormat.f(pathBounds.top) + ","
                        + IxFormat.f(pathBounds.right) + "," + IxFormat.f(pathBounds.bottom) + " convex="
                        + (((Path) a).isConvex() ? 1 : 0) + "]";
            } else if (a instanceof Bitmap) {
                Bitmap bm = (Bitmap) a;
                s = "bitmap" + bm.getWidth() + "x" + bm.getHeight();
            } else if (a instanceof RenderNode) {
                RenderNode rn = (RenderNode) a;
                String owner2;
                synchronized (IxTree.WATCHED) { owner2 = IxTree.WATCHED.get(rn); }
                s = "rn" + IxFormat.id(rn) + (owner2 == null ? "" : "(" + owner2 + ")") + IxTree.renderNodeState(rn);
            } else if (a instanceof Boolean) {
                if (!text) s = ((Boolean) a) ? "1" : "0";
            } else if (a instanceof Enum) {
                s = ((Enum<?>) a).name();
            }
            if (s == null) continue;
            b.append(first ? "" : ";").append(s);
            first = false;
        }
        Paint paint = paint(args);
        if (paint != null) {
            b.append(" paint=").append(Integer.toHexString(paint.getColor())).append('/').append(paint.getStyle().name().charAt(0));
            if (paint.getStyle() != Paint.Style.FILL) b.append(" stroke=").append(IxFormat.f(paint.getStrokeWidth()));
            if (paint.getShader() != null) b.append(" shader=").append(paint.getShader().getClass().getSimpleName());
            if (paint.getColorFilter() != null) b.append(" filter=").append(paint.getColorFilter().getClass().getSimpleName());
            if (paint.getBlendMode() != null) b.append(" blend=").append(paint.getBlendMode().name());
            if (text) b.append(" textSize=").append(IxFormat.f(paint.getTextSize()));
        }
        canvas.getMatrix(matrix);
        if (!matrix.isIdentity()) {
            matrix.getValues(values);
            b.append(" m=").append(IxFormat.f(values[0])).append(',').append(IxFormat.f(values[1])).append(',')
                    .append(IxFormat.f(values[2])).append(',').append(IxFormat.f(values[3])).append(',')
                    .append(IxFormat.f(values[4])).append(',').append(IxFormat.f(values[5]));
        }
        if (canvas.getClipBounds(clip)) b.append(" clip=").append(clip.toShortString());
        return b.toString();
    }

    private static Object recording(Canvas canvas) {
        // RecordingCanvas.mNode: the RenderNode being recorded (hidden; absent from the log if blocked).
        Object node = io.github.igorcv88.oneuiliquidglass.hooks.Reflect.read(canvas, "mNode");
        if (node == null && !recordingNodeTried) {
            recordingNodeTried = true;
            IxLog.line("IX_RECORDING_NODE", "field=unavailable canvas=" + canvas.getClass().getName());
        }
        return node;
    }

    // ------------------------------------------------------------------ layer RenderNodes

    private static final XC_MethodHook RN = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.hasThrowable() || Boolean.FALSE.equals(p.getResult())) return;
            String owner;
            synchronized (IxTree.WATCHED) {
                if (IxTree.WATCHED.isEmpty()) return;
                owner = IxTree.WATCHED.get(p.thisObject);
            }
            if (owner == null || !IxGate.probe()) return;
            StringBuilder b = new StringBuilder(96);
            b.append("rn=").append(IxFormat.id(p.thisObject)).append(" owner=").append(owner)
                    .append(" set=").append(p.method.getName()).append(" v=");
            for (int i = 0; i < p.args.length; i++) {
                Object a = p.args[i];
                b.append(i == 0 ? "" : ",");
                if (a instanceof Float) b.append(IxFormat.f((Float) a));
                else if (a instanceof android.graphics.Outline) b.append(outline((android.graphics.Outline) a));
                else if (a instanceof Rect) b.append(((Rect) a).toShortString());
                else if (a == null) b.append("null");
                else if (a instanceof Number || a instanceof Boolean) b.append(a);
                else b.append(a.getClass().getSimpleName());
            }
            IxLog.line("IX_RN", b.toString());
        }
    };

    static String outline(android.graphics.Outline o) {
        Rect r = new Rect();
        boolean rect = o.getRect(r);
        return "outline[" + (rect ? r.toShortString() + " r=" + IxFormat.f(o.getRadius()) : "path")
                + " a=" + IxFormat.f(o.getAlpha()) + " clip=" + (o.canClip() ? 1 : 0) + "]";
    }

    // ------------------------------------------------------------------ compositor blur requests

    /** SurfaceControl identity -> window id, filled as windows draw. */
    static final Map<Integer, String> SURFACES = new ConcurrentHashMap<>();

    private static final XC_MethodHook TX = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.hasThrowable() || !IxGate.probe()) return;
            Object sc = p.args.length > 0 ? p.args[0] : null;
            String window = sc == null ? "-" : SURFACES.get(System.identityHashCode(sc));
            StringBuilder b = new StringBuilder(128);
            b.append("call=").append(p.method.getName()).append(" sc=").append(IxFormat.id(sc))
                    .append(" w=").append(window == null ? "?" : window)
                    .append(" thread=").append(Thread.currentThread().getName());
            if (p.args.length > 1 && p.args[1] instanceof float[][]) {
                float[][] regions = (float[][]) p.args[1];
                b.append(" regions=").append(regions.length);
                for (int i = 0; i < regions.length && i < 8; i++) {
                    b.append(" [");
                    float[] r = regions[i];
                    for (int j = 0; r != null && j < r.length; j++) b.append(j == 0 ? "" : ",").append(IxFormat.f(r[j]));
                    b.append(']');
                }
            } else if (p.args.length > 1) b.append(" value=").append(p.args[1]);
            IxLog.line("IX_BLUR_TX", b.toString());
        }
    };

    static List<Object> nodesForTest() { return Arrays.asList(drawNodes.toArray()); }
}
