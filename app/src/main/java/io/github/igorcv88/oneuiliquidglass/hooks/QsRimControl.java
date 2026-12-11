package io.github.igorcv88.oneuiliquidglass.hooks;

import android.os.Looper;

import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * WP1 2.1/2.2: the capsule outline follows its box's optics in the draw phase, without a corrective
 * recomposition. Device ABI (SystemUI qb/115062535, QS_BORDER_ABI): BorderModifierNode keeps the
 * public fields {@code brush} and {@code drawWithCacheModifierNode}; its setters were inlined by R8
 * into BorderModifierNodeElement.update, which does {@code node.brush = b;
 * node.drawWithCacheModifierNode.invalidateDrawCache()}. This class does exactly that, on the UI
 * thread, from the background node's optics in the same draw pass (the background draws before the
 * border's cache is read). Anything missing or failing returns false: the caller keeps recomposing.
 */
final class QsRimControl {
    enum State { FULL, ATTENUATED, SUPPRESSED }

    private final Map<Object, QsOpticsCoverage.Token> elements = new WeakHashMap<>();
    /** Stable identity across recompositions when Compose updates only one of Border/Background. */
    private final Map<Object, WeakReference<Object>> boxNodes = new WeakHashMap<>();
    private final Map<Object, Object[]> boxBrushes = new WeakHashMap<>();
    private Field brushField, cacheField;
    private Method invalidate;
    private volatile Object clearBrush;
    private boolean ready;
    /** WP1 coverage of one panel session, main thread (apply's thread): one summary line each. */
    final Stats stats = new Stats();

    /** Outcomes of {@link #apply}; {@link #summary} prints and resets them. */
    static final class Stats {
        int direct, unchanged, offThread, noNode, noBrush, noCache, failed, suppressed;
        long session = -1;

        boolean any() { return direct + unchanged + offThread + noNode + noBrush + noCache + failed > 0; }

        String line() {
            return "session=" + session + " draw=" + direct + " unchanged=" + unchanged + " suppressed=" + suppressed
                    + " recompose(noNode=" + noNode + " noBrush=" + noBrush + " noCache=" + noCache
                    + " offThread=" + offThread + " failed=" + failed + ")";
        }

        void reset(long next) {
            direct = unchanged = offThread = noNode = noBrush = noCache = failed = suppressed = 0;
            session = next;
        }
    }

    /**
     * The panel session of the draw being handled. A new one closes the previous: its summary
     * (QS_RIM_SUMMARY) is returned once, null when nothing happened in it.
     */
    String summary(long session) {
        synchronized (stats) {
            if (session == stats.session) return null;
            String line = stats.session >= 0 && stats.any() ? stats.line() : null;
            stats.reset(session);
            return line;
        }
    }

    /** Supplies the transparent brush used to suppress duplicate/transient outlines in the draw phase. */
    void setClearBrush(Object brush) { this.clearBrush = brush; }

    boolean ready() { return ready; }

    /**
     * Resolves the non-bridge {@code create()} and {@code update(node)} hooks on a
     * {@code BorderModifierNodeElement} class. Kotlin/R8 emits synthetic bridge methods
     * ({@code update(Modifier.Node)} alongside {@code update(BorderModifierNode)}); filtering
     * bridge/synthetic methods and checking both flags avoids the {@code hooked == 3 != 2} failure
     * that left {@code QsRimControl} permanently {@code ready=false}.
     */
    static Method[] resolveLifecycleMethods(Class<?> element, Class<?> node) {
        Method createMethod = null, updateMethod = null;
        Method fallbackCreate = null, fallbackUpdate = null;
        for (Method m : element.getDeclaredMethods()) {
            boolean synthetic = m.isBridge() || m.isSynthetic();
            if (m.getName().equals("create") && m.getParameterCount() == 0
                    && (node.isAssignableFrom(m.getReturnType()) || m.getReturnType().isAssignableFrom(node))) {
                if (!synthetic) createMethod = m;
                else if (fallbackCreate == null) fallbackCreate = m;
            } else if (m.getName().equals("update") && m.getParameterCount() == 1
                    && m.getParameterTypes()[0].isAssignableFrom(node)) {
                if (!synthetic) updateMethod = m;
                else if (fallbackUpdate == null) fallbackUpdate = m;
            }
        }
        return new Method[]{
                createMethod != null ? createMethod : fallbackCreate,
                updateMethod != null ? updateMethod : fallbackUpdate
        };
    }

    /** Hooks the element's create/update to learn each node's token; false leaves recomposition only. */
    boolean install(Class<?> element, ClassLoader loader) {
        boolean hasCreate = false, hasUpdate = false;
        try {
            Class<?> node = Class.forName("androidx.compose.foundation.BorderModifierNode", false, loader);
            Class<?> cache = Class.forName("androidx.compose.ui.draw.CacheDrawModifierNode", false, loader);
            brushField = node.getDeclaredField("brush");
            cacheField = node.getDeclaredField("drawWithCacheModifierNode");
            brushField.setAccessible(true);
            cacheField.setAccessible(true);
            invalidate = cache.getMethod("invalidateDrawCache");
            Method[] hooks = resolveLifecycleMethods(element, node);
            if (hooks[0] != null) {
                XposedBridge.hookMethod(hooks[0], new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        recordNode(p.thisObject, p.getResult(), node);
                    }
                });
                hasCreate = true;
            }
            if (hooks[1] != null) {
                XposedBridge.hookMethod(hooks[1], new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        recordNode(p.thisObject, p.args[0], node);
                    }
                });
                hasUpdate = true;
            }
            ready = hasCreate && hasUpdate;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Probe.error("QS_RIM_CONTROL_MISSING", e);
            ready = false;
        }
        Probe.log("QS_RIM_CONTROL", "ready=" + ready + " create=" + hasCreate + " update=" + hasUpdate);
        return ready;
    }

    private void recordNode(Object element, Object n, Class<?> nodeClass) {
        if (element == null || n == null || !nodeClass.isInstance(n)) return;
        QsOpticsCoverage.Token t;
        synchronized (elements) {
            t = elements.get(element);
            if (t != null) {
                WeakReference<Object> ref = new WeakReference<>(n);
                t.node = ref;
                Object box = t.box == null ? null : t.box.get();
                if (box != null) boxNodes.put(box, ref);
            }
        }
    }

    /** The element just built for this token's box (border constructor, after). */
    void bind(Object element, QsOpticsCoverage.Token token) {
        if (!ready || element == null || token == null) return;
        synchronized (elements) {
            elements.put(element, token);
            Object box = token.box == null ? null : token.box.get();
            if (box != null && token.fullBrush != null) {
                boxBrushes.put(box, new Object[]{token.fullBrush, token.litBrush});
            }
        }
    }

    /** The outline's brush for the box's optics state: attenuated only when its optics drew. */
    static Object brushFor(boolean drawn, Object full, Object lit) {
        return brushFor(drawn ? State.ATTENUATED : State.FULL, full, lit, null);
    }

    static Object brushFor(State state, Object full, Object lit, Object clear) {
        if (state == State.SUPPRESSED) return clear;
        return state == State.ATTENUATED ? lit : full;
    }

    /** Sets the node's outline now (UI thread only); false: not possible, the caller recomposes. */
    boolean apply(QsOpticsCoverage.Token token, boolean drawn) {
        return apply(token, drawn ? State.ATTENUATED : State.FULL);
    }

    boolean apply(QsOpticsCoverage.Token token, State state) {
        if (!ready || token == null) return false;
        if (Looper.myLooper() != Looper.getMainLooper()) { count(Outcome.OFF_THREAD, state); return false; }
        Outcome o = applyOnMain(token, state);
        count(o, state);
        return o == Outcome.DIRECT || o == Outcome.UNCHANGED;
    }

    enum Outcome { DIRECT, UNCHANGED, OFF_THREAD, NO_NODE, NO_BRUSH, NO_CACHE, FAILED }

    private void count(Outcome o, State state) {
        synchronized (stats) {
            switch (o) {
                case DIRECT: stats.direct++; if (state == State.SUPPRESSED) stats.suppressed++; break;
                case UNCHANGED: stats.unchanged++; break;
                case OFF_THREAD: stats.offThread++; break;
                case NO_NODE: stats.noNode++; break;
                case NO_BRUSH: stats.noBrush++; break;
                case NO_CACHE: stats.noCache++; break;
                default: stats.failed++; break;
            }
        }
    }

    private Outcome applyOnMain(QsOpticsCoverage.Token token, State state) {
        Object box = token.box == null ? null : token.box.get();
        Object node = token.node == null ? null : token.node.get();
        Object full = token.fullBrush, lit = token.litBrush;
        if ((node == null || full == null || (state == State.ATTENUATED && lit == null)) && box != null) {
            synchronized (elements) {
                if (node == null) {
                    WeakReference<Object> ref = boxNodes.get(box);
                    if (ref != null) node = ref.get();
                }
                Object[] pair = boxBrushes.get(box);
                if (pair != null) {
                    if (full == null) full = pair[0];
                    if (lit == null) lit = pair[1];
                }
            }
        }
        Object brush = brushFor(state, full, lit, clearBrush);
        if (node == null) return Outcome.NO_NODE;
        if (brush == null) return Outcome.NO_BRUSH;
        try {
            if (brush.equals(brushField.get(node))) {
                token.rimAttenuated = (state == State.ATTENUATED);
                return Outcome.UNCHANGED;
            }
            // Without its draw cache the new brush would not be drawn until something else
            // invalidates it: leave the node untouched and let the caller recompose.
            Object cache = cacheField.get(node);
            if (cache == null) return Outcome.NO_CACHE;
            brushField.set(node, brush);
            invalidate.invoke(cache);
            token.rimAttenuated = (state == State.ATTENUATED);
            return Outcome.DIRECT;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Probe.error("QS_RIM_CONTROL_FAILED", e);
            return Outcome.FAILED;
        }
    }
}
