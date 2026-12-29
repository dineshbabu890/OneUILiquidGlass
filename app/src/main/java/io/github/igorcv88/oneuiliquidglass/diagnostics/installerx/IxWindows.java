package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * The windows of the InstallerX process: lifecycle and attributes (type, flags, dim, blur behind,
 * insets, animations), the Compose hosts each holds, and the per-frame scheduling of samples, dumps,
 * captured frames, screenshots requests and the experimental stage. Main thread only.
 */
final class IxWindows {
    private IxWindows() {}

    static final int MAX_NODES = 4000;
    static final int DUMP_LINES = 2500;
    private static final Map<View, Win> WINDOWS = new IdentityHashMap<>();
    private static final Map<View, String> DIALOGS = new IdentityHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean environmentLogged;
    private static int sequence;

    static final class Win implements ViewTreeObserver.OnDrawListener, View.OnAttachStateChangeListener {
        final View root;
        final String id;
        final int type;
        final String kind, owner;
        final long added = SystemClock.uptimeMillis();
        final List<IxTree> trees = new ArrayList<>();
        final List<Class<?>> failedClasses = new ArrayList<>();
        String lastParams = "";
        ViewTreeObserver observer;
        boolean removed;
        long lastScan = -1, changedAt = -1, hotUntil = -1, lastCapture = -1, lastSurface = -1;
        int captured, hotFrames;
        boolean captureNext, surfaceLogged;
        String captureReason = "", pendingReason = "";
        IxRegion region;
        /** The Dialog's own Window (set at show); its attributes are the ones the app re-sends. */
        java.lang.ref.WeakReference<Window> window;
        /** The app's dim before lowerDim changed it; NaN while unchanged. Main thread. */
        float originalDim = Float.NaN;
        final IxMaterial material = new IxMaterial(this);

        /**
         * Sets the system dim behind a dialog that received the glass material (ix.dim, 0 none to 1
         * black), through the Dialog's Window so a later attribute update by the app keeps it. Once
         * per window; never adds a dim where the app has none.
         */
        void lowerDim(float wanted) { lowerDim(wanted, 0); }

        /**
         * The dim and, with outBlur > 0, the system blur behind the dialog (ix.outblur, px): the
         * whole screen outside the card, on the dim layer. Windows that do not dim are left alone.
         */
        void lowerDim(float wanted, int outBlur) {
            Window wd = window == null ? null : window.get();
            if (wd == null || removed) { IxLog.line("IX_LOOK", "w=" + id + " dim=skip reason=no-window"); return; }
            MAIN.post(() -> {
                try {
                    if (removed) return;
                    WindowManager.LayoutParams a = wd.getAttributes();
                    float to = IxLook.target(a.dimAmount, (a.flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0, wanted);
                    IxLog.line("IX_LOOK", "w=" + id + " dim=" + IxFormat.f(a.dimAmount) + "->"
                            + (Float.isNaN(to) ? "kept" : IxFormat.f(to)));
                    if (!Float.isNaN(to)) {
                        if (Float.isNaN(originalDim)) originalDim = a.dimAmount;
                        wd.setDimAmount(to);
                    }
                    if (outBlur > 0 && Build.VERSION.SDK_INT >= 31) widen(wd);
                } catch (RuntimeException | LinkageError e) { IxLog.error("IX_LOOK_FAILED", e); }
            });
        }

        /**
         * ix.outblur: the window grows to the whole display so the outer blur can be the background
         * blur of the dialog's own layer, which SurfaceFlinger draws before the card's blur region
         * (IxMaterial.outer). The content keeps the exact
         * box it had: android:id/content is padded by the difference, corrected after each layout
         * until it matches. frame is the window's old box on screen: a gesture that starts outside
         * it is what used to land outside the window and is handed to the Dialog as such.
         */
        boolean wide;
        final Rect frame = new Rect();
        private final Rect contentBox = new Rect();
        private int corrections;
        boolean outsideGesture;

        @android.annotation.TargetApi(31)
        private void widen(Window wd) {
            if (wide) return;
            WindowManager.LayoutParams a = wd.getAttributes();
            View content = root.findViewById(android.R.id.content);
            String skip = !(wd.getCallback() instanceof Dialog) ? "no-dialog"
                    : (a.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0 ? "not-touch-modal"
                    : content == null ? "no-content" : root.getWidth() <= 0 ? "not-laid-out" : null;
            if (skip != null) { IxLog.line("IX_WIDE", "w=" + id + " skip=" + skip); return; }
            Rect d = wd.getWindowManager().getCurrentWindowMetrics().getBounds();
            int[] xy = new int[2];
            root.getLocationOnScreen(xy);
            frame.set(xy[0], xy[1], xy[0] + root.getWidth(), xy[1] + root.getHeight());
            content.getLocationOnScreen(xy);
            contentBox.set(xy[0] + content.getPaddingLeft(), xy[1] + content.getPaddingTop(),
                    xy[0] + content.getWidth() - content.getPaddingRight(), xy[1] + content.getHeight() - content.getPaddingBottom());
            wide = true;
            // The Miuix sheet's window already covers the display.
            if (frame.equals(d)) { IxLog.line("IX_WIDE", "w=" + id + " already display=" + d.toShortString()); return; }
            content.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                    if (removed || corrections >= 4) { v.removeOnLayoutChangeListener(this); return; }
                    int[] at = new int[2];
                    v.getLocationOnScreen(at);
                    int dl = contentBox.left - (at[0] + v.getPaddingLeft()), dt = contentBox.top - (at[1] + v.getPaddingTop());
                    int dr = (at[0] + v.getWidth() - v.getPaddingRight()) - contentBox.right;
                    int db = (at[1] + v.getHeight() - v.getPaddingBottom()) - contentBox.bottom;
                    if (dl == 0 && dt == 0 && dr == 0 && db == 0) {
                        IxLog.line("IX_WIDE", "w=" + id + " content=kept box=" + contentBox.toShortString() + " corrections=" + corrections);
                        v.removeOnLayoutChangeListener(this);
                        return;
                    }
                    corrections++;
                    v.setPadding(Math.max(0, v.getPaddingLeft() + dl), Math.max(0, v.getPaddingTop() + dt),
                            Math.max(0, v.getPaddingRight() + dr), Math.max(0, v.getPaddingBottom() + db));
                }
            });
            // First estimate: the content keeps its margins to the old window box.
            content.setPadding(content.getPaddingLeft() + frame.left - d.left, content.getPaddingTop() + frame.top - d.top,
                    content.getPaddingRight() + d.right - frame.right, content.getPaddingBottom() + d.bottom - frame.bottom);
            a.width = WindowManager.LayoutParams.MATCH_PARENT;
            a.height = WindowManager.LayoutParams.MATCH_PARENT;
            a.x = 0;
            a.y = 0;
            a.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            a.setFitInsetsTypes(0);
            a.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            // The window now reaches under the system bars: its decor must not paint their (black)
            // backgrounds over the outer blur.
            wd.setStatusBarColor(0);
            wd.setNavigationBarColor(0);
            wd.setNavigationBarContrastEnforced(false);
            wd.setAttributes(a);
            IxLog.line("IX_WIDE", "w=" + id + " frame=" + frame.toShortString() + " display=" + d.toShortString()
                    + " content=" + contentBox.toShortString());
        }

        /** Whether a point of this window (its own coordinates) lies outside the old window box. */
        boolean outsideFrame(float x, float y) {
            int[] xy = new int[2];
            root.getLocationOnScreen(xy);
            return !frame.contains(Math.round(x) + xy[0], Math.round(y) + xy[1]);
        }

        /** The app's own blur-behind radius (WindowBlurEffect), as it last asked for it; 0 when none. */
        int appBlur;
        /** The system dim that stands for the Miuix sheet's own; NaN while the sheet is native. */
        float sheetDim = Float.NaN;

        void readAppBlur(WindowManager.LayoutParams a) {
            if (Build.VERSION.SDK_INT < 31) return;
            int now = (a.flags & WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0 ? a.getBlurBehindRadius() : 0;
            if (now == appBlur) return;
            appBlur = now;
            MAIN.post(() -> {
                try {
                    if (removed || !material.ownsOuter()) return;
                    Window wd = window == null ? null : window.get();
                    if (appBlur > 0 && !wide && wd != null) { // asked for after the first glass frame
                        widen(wd);
                        wd.setAttributes(wd.getAttributes());
                    }
                    material.refreshOuter();
                } catch (RuntimeException | LinkageError e) { IxLog.error("IX_LOOK_FAILED", e); }
            });
        }

        /** The outer blur of this window: ix.outblur, else what the app asks for behind its dialog. */
        int outerRadius(IxLook look) {
            return !look.ix ? 0 : look.outBlur > 0 ? look.outBlur : Math.min(IxLook.MAX_BLUR, appBlur);
        }

        /**
         * What the window manager gets instead of the app's attributes, or null when they stand. The
         * app's object is never written, so its later updates and its own reads stay consistent.
         * <ul><li>blur-behind: it blurs the image the card's region then samples, so the card could
         * never be sharper than it; while the same blur is drawn by the dialog's layer it is
         * left out here;</li>
         * <li>dim: the sheet's, see {@link #sheetDim}.</li></ul>
         */
        WindowManager.LayoutParams overlay(WindowManager.LayoutParams app) {
            boolean blur = Build.VERSION.SDK_INT >= 31 && wide && material.ownsOuter()
                    && (app.flags & WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0;
            boolean dim = !Float.isNaN(sheetDim);
            if (!blur && !dim) return null;
            WindowManager.LayoutParams a = new WindowManager.LayoutParams();
            a.copyFrom(app);
            if (blur) {
                a.flags &= ~WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
                a.setBlurBehindRadius(0);
            }
            if (dim) {
                a.flags |= WindowManager.LayoutParams.FLAG_DIM_BEHIND;
                a.dimAmount = sheetDim;
            }
            return a;
        }

        /** The Miuix sheet became glass: the system's dim and the outer blur replace its own. */
        void sheetDim(float dim, int outBlur) {
            Window wd = window == null ? null : window.get();
            if (wd == null || removed) { IxLog.line("IX_LOOK", "w=" + id + " dim=skip reason=no-window"); return; }
            MAIN.post(() -> {
                try {
                    if (removed) return;
                    sheetDim = dim;
                    if (outBlur > 0 && Build.VERSION.SDK_INT >= 31) widen(wd);
                    wd.setAttributes(wd.getAttributes());
                    material.refreshOuter();
                    IxLog.line("IX_LOOK", "w=" + id + " sheet=1 dim=" + IxFormat.f(dim) + " outblur=" + outBlur + " appBlur=" + appBlur);
                } catch (RuntimeException | LinkageError e) { IxLog.error("IX_LOOK_FAILED", e); }
            });
        }

        /** Gives the app's own dim back (validation: switching to the native phase). */
        void restoreDim() {
            Window wd = window == null ? null : window.get();
            if (wd == null) return;
            MAIN.post(() -> {
                try {
                    if (removed) return;
                    sheetDim = Float.NaN;
                    wd.setAttributes(wd.getAttributes()); // overlay() no longer applies
                    if (Float.isNaN(originalDim)) return;
                    IxLog.line("IX_LOOK", "w=" + id + " dim=restore->" + IxFormat.f(originalDim));
                    wd.setDimAmount(originalDim);
                    originalDim = Float.NaN;
                } catch (RuntimeException | LinkageError e) { IxLog.error("IX_LOOK_FAILED", e); }
            });
        }

        Win(View root, int type) {
            this.root = root;
            this.type = type;
            this.owner = ownerOf(root.getContext());
            this.id = "W" + (++sequence) + ":" + IxFormat.id(root);
            this.kind = type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION ? "activity"
                    : type == WindowManager.LayoutParams.TYPE_APPLICATION ? "dialog"
                    : type >= 1000 && type <= 1999 ? "sub" : "other";
        }

        int maxDumps() { return "dialog".equals(kind) ? 80 : "activity".equals(kind) ? 60 : 30; }
        int maxFrames() { return "dialog".equals(kind) ? 500 : "activity".equals(kind) ? 260 : 120; }

        IxTree treeOf(Object node) {
            if (node == null) return null;
            for (IxTree t : trees) if (t.bounds(node) != null) return t;
            return null;
        }

        /**
         * The Compose host a drawn node belongs to. treeOf knows only sampled nodes (diagnostic
         * mode); with the glass on nothing is sampled, so the attached host is taken (the largest
         * when the window holds several).
         */
        View hostOf(Object node) {
            IxTree t = treeOf(node);
            if (t != null) return t.view;
            View best = null;
            for (IxTree x : trees) {
                View v = x.view;
                if (!v.isAttachedToWindow()) continue;
                if (best == null || (long) v.getWidth() * v.getHeight() > (long) best.getWidth() * best.getHeight()) best = v;
            }
            return best;
        }

        void attach() {
            ViewTreeObserver vto = root.getViewTreeObserver();
            if (vto == observer || !vto.isAlive()) return;
            observer = vto;
            vto.addOnDrawListener(this);
        }

        void detach() {
            if (observer != null && observer.isAlive()) {
                try { observer.removeOnDrawListener(this); } catch (IllegalStateException ignored) { }
            }
            observer = null;
        }

        @Override public void onViewAttachedToWindow(View v) { attach(); }
        @Override public void onViewDetachedFromWindow(View v) { detach(); }

        @Override public void onDraw() {
            if (removed) return;
            if (!IxGate.probe()) {
                if (region != null) region.release("probe-off");
                IxDraw.beginWindow(this, false);
                return;
            }
            try { frame(); }
            catch (RuntimeException | LinkageError e) { IxLog.error("IX_FRAME_FAILED", e); }
        }

        private void frame() {
            long now = SystemClock.uptimeMillis();
            if (now - lastSurface >= 1000) { lastSurface = now; surface(); }
            if (lastScan < 0 || now - lastScan >= (trees.isEmpty() ? 300 : 2000)) { lastScan = now; scan(); }
            if (IxGate.glass) {
                IxDraw.beginWindow(this, false);
                material.start();
                material.discoverSheet();
                MAIN.postAtFrontOfQueue(() -> { if (IxDraw.current == this) IxDraw.endFrame(); });
                return;
            }
            boolean hot = now < hotUntil;
            for (IxTree t : trees) {
                // Large trees (the main activity) are sampled at most every 50 ms even while moving.
                if (now - t.lastSample < (hot ? (t.nodeCount <= 600 ? 0 : 50) : 100)) continue;
                t.lastSample = now;
                IxTree.Sample s = t.sample(MAX_NODES);
                long before = t.signature;
                List<Object> added = t.diff(s, id, hot);
                t.adopt(added);
                if (s.signature != before) {
                    if (now >= hotUntil) hotFrames = 0;
                    changedAt = now;
                    hotUntil = now + 800;
                }
                if (s.signature != t.dumpedSignature && changedAt >= 0 && now - changedAt >= 350 && t.dumps < maxDumps()) {
                    t.dump(id, s, DUMP_LINES);
                    requestFullFrame(t, "dump" + (t.dumps - 1));
                    shot(this, "stable-" + (t.dumps - 1), false);
                }
            }
            boolean capture = false;
            if (captureNext) { capture = true; captureNext = false; captureReason = pendingReason; }
            else if (now < hotUntil && hotFrames < 30 && now - lastCapture >= 33) { capture = true; hotFrames++; captureReason = "motion"; }
            if (captured >= maxFrames()) capture = false;
            if (capture) {
                captured++;
                lastCapture = now;
                if (region != null && region.waiting() && captureReason.startsWith("dump")) IxDraw.collector = region.collector();
                MAIN.postAtFrontOfQueue(IxDraw::endFrame);
            }
            IxDraw.beginWindow(this, capture);
            if (region != null) region.onDraw();
        }

        /** A full re-record of the host's layers on the next frame, captured whole. */
        void requestFullFrame(IxTree t, String reason) {
            MAIN.post(() -> {
                if (removed) return;
                boolean all = t.invalidateAll();
                pendingReason = reason + (all ? "" : "-partial");
                captureNext = true;
                root.invalidate();
            });
        }

        private void scan() {
            for (int i = trees.size() - 1; i >= 0; i--) if (!trees.get(i).view.isAttachedToWindow()) {
                IxLog.line("IX_HOST", "w=" + id + " host=" + trees.get(i).id + " event=detached");
                trees.remove(i);
            }
            List<View> found = new ArrayList<>();
            collect(root, 0, found, new int[]{600});
            for (View v : found) {
                boolean known = false;
                for (IxTree t : trees) if (t.view == v) known = true;
                if (known || v.getWidth() <= 0 || v.getHeight() <= 0) continue;
                ComposeAbi.Result r = ComposeAbi.resolve(v, v.getWidth(), v.getHeight());
                if (r.abi == null) {
                    if (!failedClasses.contains(v.getClass())) {
                        failedClasses.add(v.getClass());
                        IxLog.line("IX_ABI", "w=" + id + " view=" + v.getClass().getName() + " ready=false failure=" + r.failure);
                    }
                    continue;
                }
                IxTree t = new IxTree(v, r.abi);
                trees.add(t);
                if (IxGate.glass && !IxDraw.outlineInstalled) material.discover(t);
                logAbi(r.abi);
                IxLog.line("IX_HOST", "w=" + id + " host=" + t.id + " event=found class=" + v.getClass().getName()
                        + " size=" + v.getWidth() + "x" + v.getHeight() + " path=" + path(v));
            }
        }

        private void surface() {
            try {
                Method get = View.class.getMethod("getViewRootImpl");
                Object vri = get.invoke(root);
                Object sc = vri == null ? null : vri.getClass().getMethod("getSurfaceControl").invoke(vri);
                if (sc != null) IxDraw.SURFACES.put(System.identityHashCode(sc), id);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                if (!surfaceLogged) {
                    surfaceLogged = true;
                    IxLog.line("IX_SURFACE", "w=" + id + " association=unavailable error=" + e.getClass().getSimpleName());
                }
            }
        }
    }

    private static final List<String> LOGGED_ABI = new ArrayList<>();

    private static void logAbi(ComposeAbi abi) {
        String key = abi.viewClass.getName();
        if (LOGGED_ABI.contains(key)) return;
        LOGGED_ABI.add(key);
        IxLog.line("IX_ABI", "ready=true " + abi.describe());
    }

    private static void collect(View v, int depth, List<View> out, int[] budget) {
        if (depth > 16 || budget[0]-- <= 0) return;
        if (!ComposeAbi.framework(v.getClass()) && ComposeAbi.candidateView(v.getClass())) { out.add(v); return; }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), depth + 1, out, budget);
        }
    }

    private static String path(View v) {
        StringBuilder b = new StringBuilder();
        for (Object p = v; p instanceof View && b.length() < 600; p = ((View) p).getParent())
            b.insert(0, "/" + p.getClass().getName());
        return b.toString();
    }

    // ------------------------------------------------------------------ hooks

    static void install() {
        int hooked = 0;
        try {
            Class<?> impl = Class.forName("android.view.WindowManagerImpl");
            for (Method m : impl.getDeclaredMethods()) {
                String n = m.getName();
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 0 || p[0] != View.class) continue;
                if (n.equals("addView") && p.length == 2) { XposedBridge.hookMethod(m, ADD); hooked++; }
                else if (n.equals("updateViewLayout") && p.length == 2) { XposedBridge.hookMethod(m, UPDATE); hooked++; }
                else if ((n.equals("removeView") || n.equals("removeViewImmediate")) && p.length == 1) { XposedBridge.hookMethod(m, REMOVE); hooked++; }
            }
        } catch (Throwable t) { IxLog.error("IX_HOOK_WINDOWS", t); }
        try {
            XposedBridge.hookMethod(Dialog.class.getDeclaredMethod("show"), DIALOG_SHOW); hooked++;
            XposedBridge.hookMethod(Dialog.class.getDeclaredMethod("dismiss"), DIALOG_DISMISS); hooked++;
            XposedBridge.hookMethod(Dialog.class.getDeclaredMethod("dispatchTouchEvent", android.view.MotionEvent.class), DIALOG_TOUCH); hooked++;
        } catch (Throwable t) { IxLog.error("IX_HOOK_DIALOG", t); }
        IxLog.line("IX_HOOK", "windows=" + hooked);
    }

    /**
     * A widened dialog (ix.outblur): a gesture that starts outside the old window box used to reach
     * the Dialog out of its bounds, where no view takes it and Dialog.onTouchEvent decides (cancel on
     * touch outside, when the app allows it). The same gesture is now inside the window; it is kept
     * from the views and its release is handed to onTouchEvent as ACTION_OUTSIDE, which the platform
     * treats exactly like a release out of bounds (Window.shouldCloseOnTouch, the Dialog's
     * cancelable and close-on-touch-outside flags, the app's own override).
     */
    private static final XC_MethodHook DIALOG_TOUCH = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            Dialog dialog = (Dialog) p.thisObject;
            Window w = dialog.getWindow();
            if (w == null) return;
            Win win = WINDOWS.get(w.peekDecorView());
            if (win == null || !win.wide) return;
            android.view.MotionEvent ev = (android.view.MotionEvent) p.args[0];
            int action = ev.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) win.outsideGesture = win.outsideFrame(ev.getX(), ev.getY());
            if (!win.outsideGesture) return;
            if (action == android.view.MotionEvent.ACTION_UP && win.outsideFrame(ev.getX(), ev.getY())) {
                android.view.MotionEvent outside = android.view.MotionEvent.obtain(ev);
                outside.setAction(android.view.MotionEvent.ACTION_OUTSIDE);
                try {
                    boolean handled = dialog.onTouchEvent(outside);
                    IxLog.line("IX_WIDE", "w=" + win.id + " touch=outside handled=" + handled);
                } finally { outside.recycle(); }
            }
            if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) win.outsideGesture = false;
            p.setResult(true);
        }
    };

    private static final XC_MethodHook ADD = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.hasThrowable() || !IxGate.probe() || !(p.args[0] instanceof View)) return;
            try { add((View) p.args[0], (ViewGroup.LayoutParams) p.args[1]); }
            catch (RuntimeException | LinkageError e) { IxLog.error("IX_WINDOW_FAILED", e); }
        }
    };

    private static final XC_MethodHook UPDATE = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            Win w = WINDOWS.get(p.args[0]);
            if (w == null || !(p.args[1] instanceof WindowManager.LayoutParams)) return;
            try {
                WindowManager.LayoutParams app = (WindowManager.LayoutParams) p.args[1];
                w.readAppBlur(app);
                WindowManager.LayoutParams ours = w.overlay(app);
                if (ours != null) p.args[1] = ours;
            } catch (RuntimeException | LinkageError e) { IxLog.error("IX_WINDOW_FAILED", e); }
        }
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.hasThrowable() || !IxGate.probe()) return;
            Win w = WINDOWS.get(p.args[0]);
            if (w == null || !(p.args[1] instanceof WindowManager.LayoutParams)) return;
            String now = params((WindowManager.LayoutParams) p.args[1]);
            if (now.equals(w.lastParams)) return;
            w.lastParams = now;
            IxLog.line("IX_WINDOW", "w=" + w.id + " event=update " + now);
        }
    };

    private static final XC_MethodHook REMOVE = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            Win w = WINDOWS.remove(p.args[0]);
            if (w == null) return;
            w.removed = true;
            w.material.close();
            if (w.region != null) w.region.release("window-removed");
            w.detach();
            w.root.removeOnAttachStateChangeListener(w);
            if (IxDraw.current == w) IxDraw.endFrame();
            IxLog.line("IX_WINDOW", "w=" + w.id + " event=remove kind=" + w.kind + " aliveMs="
                    + (SystemClock.uptimeMillis() - w.added) + " capturedFrames=" + w.captured);
        }
    };

    private static final XC_MethodHook DIALOG_SHOW = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.hasThrowable() || !IxGate.probe()) return;
            Dialog d = (Dialog) p.thisObject;
            Window window = d.getWindow();
            View decor = window == null ? null : window.peekDecorView();
            if (decor == null) return;
            DIALOGS.put(decor, d.getClass().getName());
            Win w = WINDOWS.get(decor);
            if (w != null) w.window = new java.lang.ref.WeakReference<>(window);
            IxLog.line("IX_DIALOG", "event=show dialog=" + IxFormat.id(d) + " class=" + d.getClass().getName()
                    + " w=" + (w == null ? "?" : w.id));
        }
    };

    private static final XC_MethodHook DIALOG_DISMISS = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            if (!IxGate.probe()) return;
            Dialog d = (Dialog) p.thisObject;
            Window window = d.getWindow();
            View decor = window == null ? null : window.peekDecorView();
            Win w = decor == null ? null : WINDOWS.get(decor);
            IxLog.line("IX_DIALOG", "event=dismiss dialog=" + IxFormat.id(d) + " w=" + (w == null ? "?" : w.id));
        }
    };

    static String ownerOf(Context c) {
        for (int i=0; i<16 && c instanceof android.content.ContextWrapper; i++) {
            if (c instanceof android.app.Activity) return c.getClass().getName();
            c=((android.content.ContextWrapper)c).getBaseContext();
        }
        return "unknown";
    }

    private static void add(View root, ViewGroup.LayoutParams lp) {
        if (WINDOWS.containsKey(root)) return;
        int type = lp instanceof WindowManager.LayoutParams ? ((WindowManager.LayoutParams) lp).type : -1;
        if (IxGate.glass && type != WindowManager.LayoutParams.TYPE_APPLICATION) return;
        Win w = new Win(root, type);
        WINDOWS.put(root, w);
        if (IxGate.glass) IxLog.line("IX_OWNER","w="+w.id+" package="+root.getContext().getPackageName()
                +" pid="+android.os.Process.myPid()+" activity="+w.owner);
        if (!environmentLogged) { environmentLogged = true; environment(root.getContext()); }
        w.lastParams = lp instanceof WindowManager.LayoutParams ? params((WindowManager.LayoutParams) lp) : "params=" + lp;
        IxLog.line("IX_WINDOW", "w=" + w.id + " event=add kind=" + w.kind + " root=" + root.getClass().getName()
                + " dialog=" + DIALOGS.get(root) + " " + w.lastParams + " crossWindowBlur=" + crossWindowBlur(root.getContext()));
        if (lp instanceof WindowManager.LayoutParams) w.readAppBlur((WindowManager.LayoutParams) lp);
        root.addOnAttachStateChangeListener(w);
        if (root.isAttachedToWindow()) w.attach();
        if (IxGate.glass && "dialog".equals(w.kind)) {
            try { w.material.askEarly(); } catch (RuntimeException | LinkageError e) { IxLog.error("IX_BACKDROP_FAILED", e); }
        }
        if ("dialog".equals(w.kind) && IxGate.regionCycle()) {
            w.region = new IxRegion(w);
            IxLog.line("IX_REGION_PHASE", "w=" + w.id + " phase=armed experimental=1");
        }
        MAIN.postDelayed(() -> { if (!w.removed) shot(w, "window-added", true); }, 700L);
    }

    static String params(WindowManager.LayoutParams a) {
        StringBuilder b = new StringBuilder(256);
        b.append("type=").append(a.type).append(" flags=0x").append(Integer.toHexString(a.flags))
                .append(" dimBehind=").append((a.flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0 ? 1 : 0)
                .append(" blurBehindFlag=").append((a.flags & WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0 ? 1 : 0)
                .append(" dim=").append(IxFormat.f(a.dimAmount)).append(" alpha=").append(IxFormat.f(a.alpha))
                .append(" format=").append(a.format).append(" gravity=0x").append(Integer.toHexString(a.gravity))
                .append(" size=").append(a.width).append('x').append(a.height).append(" xy=").append(a.x).append(',').append(a.y)
                .append(" anim=0x").append(Integer.toHexString(a.windowAnimations))
                .append(" softInput=0x").append(Integer.toHexString(a.softInputMode))
                .append(" cutout=").append(a.layoutInDisplayCutoutMode);
        if (Build.VERSION.SDK_INT >= 31) b.append(" blurBehindRadius=").append(a.getBlurBehindRadius());
        try {
            Object insets = WindowManager.LayoutParams.class.getField("surfaceInsets").get(a);
            if (insets instanceof Rect) b.append(" surfaceInsets=").append(((Rect) insets).toShortString());
        } catch (ReflectiveOperationException | RuntimeException e) { b.append(" surfaceInsets=hidden"); }
        try {
            Object pf = WindowManager.LayoutParams.class.getField("privateFlags").get(a);
            b.append(" privateFlags=0x").append(Integer.toHexString((Integer) pf));
        } catch (ReflectiveOperationException | RuntimeException e) { b.append(" privateFlags=hidden"); }
        return b.toString();
    }

    /** Whether the system draws window blur-behind right now (ix.outblur has an effect only then). */
    static boolean crossWindowBlurOn(Context c) {
        if (Build.VERSION.SDK_INT < 31) return false;
        try {
            WindowManager wm = c.getSystemService(WindowManager.class);
            return wm != null && wm.isCrossWindowBlurEnabled();
        } catch (RuntimeException e) { return false; }
    }

    private static String crossWindowBlur(Context c) {
        if (Build.VERSION.SDK_INT < 31) return "n/a";
        try {
            WindowManager wm = c.getSystemService(WindowManager.class);
            return wm == null ? "?" : String.valueOf(wm.isCrossWindowBlurEnabled());
        } catch (RuntimeException e) { return "error"; }
    }

    private static void environment(Context c) {
        String version = "?";
        try {
            android.content.pm.PackageInfo info = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            version = info.versionName + "/" + info.getLongVersionCode();
        } catch (Exception ignored) { }
        String disable = "?";
        try { disable = String.valueOf(android.provider.Settings.Global.getInt(c.getContentResolver(), "disable_window_blurs", 0)); }
        catch (RuntimeException ignored) { }
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        IxLog.line("IX_ENV", "package=" + c.getPackageName() + " version=" + version + " sdk=" + Build.VERSION.SDK_INT
                + " density=" + dm.density + " display=" + dm.widthPixels + "x" + dm.heightPixels
                + " crossWindowBlur=" + crossWindowBlur(c) + " disableWindowBlurs=" + disable
                + " compositorReady=" + Tuning.quickToolsCompositorReady()
                + " region=" + (IxGate.regionCycle() ? "cycle" : "off"));
    }

    // ------------------------------------------------------------------ capture requests for the script

    private static long lastShot = -1;

    /**
     * Asks the collection script for a screenshot (and, when compositor is set, a SurfaceFlinger
     * snapshot) of the state just reached; at most one per 700 ms unless forced.
     */
    static void shot(Win w, String reason, boolean compositor) {
        long now = SystemClock.uptimeMillis();
        if (!IxGate.probe() || (!compositor && lastShot >= 0 && now - lastShot < 700)) return;
        lastShot = now;
        IxLog.line(compositor ? "IX_SF" : "IX_SHOT", "w=" + w.id + " kind=" + w.kind + " reason=" + reason
                + " uptime=" + now);
    }
}
