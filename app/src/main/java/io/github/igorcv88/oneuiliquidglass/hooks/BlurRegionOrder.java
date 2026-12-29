package io.github.igorcv88.oneuiliquidglass.hooks;

import android.graphics.Rect;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * Keeps the shade panel's blur region under the cards' regions, and a group's children under the card they
 * come out from. All of them belong to one layer, and the
 * compositor draws them in the order of the list the window sends, each one blurring what is already
 * drawn (docs/shade-refraction.md, section 8.6). That list is an ArraySet's (BackgroundBlurDrawable.Aggregator),
 * ordered by identity hash. With the panel after a card that keeps the lock screen's lens
 * (LockedShadeTone.holdsLock), the panel blurred the finished lens, body light and lit edge included
 * (28/12/2026: SurfaceFlinger's dump lists both cards, 12 px, before the panel, 38 px and full screen).
 *
 * <p>Only the order changes, only from the pull over the lock screen (or a group opening on it)
 * until the panel's blur is gone. It is set where the window's list is made (getBlurRegionsCopyForRT) and again where it is sent
 * (dispatchBlurRegions): the first version hooked only the latter, which installed and never acted on the device.
 */
final class BlurRegionOrder {
    private BlurRegionOrder() {}

    /** BackgroundBlurDrawable.BlurRegion.toFloatArray: radius, alpha, left, top, right, bottom, corners. */
    private static final int LEFT = 2, LENGTH = 10;

    private static volatile boolean installed, active;
    /** Per activation: the stages (1 made, 2 sent) already logged as seen and as reordered. */
    private static volatile int seen, moved;

    /** Whether the order can be kept: without it a held card would end up under the panel's blur. */
    static boolean installed() { return installed; }

    static void setActive(boolean on) {
        if (active == on) return;
        if (on) { seen = 0; moved = 0; }
        active = on;
        Probe.log("BLUR_ORDER", "active=" + on);
    }

    static void install() {
        if (installed) return;
        boolean made = false, sent = false;
        try {
            Class<?> aggregator = Class.forName("com.android.internal.graphics.drawable.BackgroundBlurDrawable$Aggregator");
            for (Method m : aggregator.getDeclaredMethods()) {
                if (m.getName().equals("getBlurRegionsCopyForRT") && m.getParameterTypes().length == 0
                        && Object[].class.isAssignableFrom(m.getReturnType())) {
                    Field rect = m.getReturnType().getComponentType().getDeclaredField("rect");
                    rect.setAccessible(true);
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            if (!active || !(p.getResult() instanceof Object[])) return;
                            Object[] regions = (Object[]) p.getResult();
                            Object[] ordered = order(regions, rects(regions, rect));
                            report(1, "made", regions.length, ordered != regions);
                            // A new array: the window keeps its own, which the render thread may be reading.
                            if (ordered != regions) p.setResult(ordered);
                        }
                    });
                    made = true;
                }
            }
            // ART may have inlined either method into its caller, where a hook on it never runs.
            for (Method m : aggregator.getDeclaredMethods())
                if (m.getName().equals("handleDispatchBlurTransactionLocked") || m.getName().contains("registerPreDrawListener")) deoptimize(m);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { Probe.error("BLUR_ORDER_FAILED", "made", e); }
        try {
            for (Method m : Class.forName("android.view.ViewRootImpl").getDeclaredMethods()) {
                Class<?>[] types = m.getParameterTypes();
                if (!m.getName().equals("dispatchBlurRegions") || types.length == 0 || types[0] != float[][].class) continue;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        if (!active || p.args[0] == null) return;
                        float[][] regions = (float[][]) p.args[0], ordered = order(regions, rects(regions));
                        report(2, "sent", regions.length, ordered != regions);
                        if (ordered != regions) p.args[0] = ordered;
                    }
                });
                sent = true;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { Probe.error("BLUR_ORDER_FAILED", "sent", e); }
        installed = made || sent;
        Probe.log("BLUR_ORDER", "hooked=" + installed + " made=" + made + " sent=" + sent);
    }

    /** LSPosed's XposedBridge.deoptimizeMethod(Member); not in the API 82 stubs, so optional. */
    private static void deoptimize(Method m) {
        try { XposedBridge.class.getMethod("deoptimizeMethod", Member.class).invoke(null, m); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError e) { Probe.error("BLUR_ORDER_DEOPT", m.getName(), e); }
    }

    private static void report(int stage, String name, int regions, boolean reordered) {
        boolean first = (seen & stage) == 0, firstMove = reordered && (moved & stage) == 0;
        if (!first && !firstMove) return;
        seen |= stage;
        if (reordered) moved |= stage;
        Probe.log("BLUR_ORDER", "stage=" + name + " regions=" + regions + " moved=" + reordered);
    }

    /** Left, top, right, bottom of each region; null when an entry is not one. */
    static float[][] rects(float[][] regions) {
        float[][] out = new float[regions.length][];
        for (int i = 0; i < regions.length; i++) {
            if (regions[i] == null || regions[i].length < LENGTH) return null;
            out[i] = Arrays.copyOfRange(regions[i], LEFT, LEFT + 4);
        }
        return out;
    }

    private static float[][] rects(Object[] regions, Field rect) {
        float[][] out = new float[regions.length][];
        try {
            for (int i = 0; i < regions.length; i++) {
                Object r = regions[i] == null ? null : rect.get(regions[i]);
                if (!(r instanceof Rect)) return null;
                out[i] = new float[]{((Rect) r).left, ((Rect) r).top, ((Rect) r).right, ((Rect) r).bottom};
            }
        } catch (IllegalAccessException e) { return null; }
        return out;
    }

    /** The region from the window's corner at least as wide and as tall as every other one, or -1 without one. */
    static int panelIndex(float[][] rects) {
        if (rects.length < 2) return -1;
        int panel = 0;
        for (int i = 1; i < rects.length; i++) if (width(rects[i]) * height(rects[i]) > width(rects[panel]) * height(rects[panel])) panel = i;
        // The largest card is no panel (its blur has not come yet, or is gone).
        if (rects[panel][0] > 0f || rects[panel][1] > 0f || height(rects[panel]) <= 0f) return -1;
        // By size, not position: a card sliding off the screen is still over the panel.
        for (float[] r : rects) if (width(r) > width(rects[panel]) || height(r) > height(rects[panel])) return -1;
        return panel;
    }

    /**
     * The panel first, then the cards from the bottom of the screen up: a group's children come out from
     * under the card above them, whose lens must be drawn over theirs. The list itself when already so.
     */
    static <T> T[] order(T[] list, float[][] rects) {
        if (rects == null || list.length < 2) return list;
        int panel = panelIndex(rects);
        Integer[] by = new Integer[list.length];
        for (int i = 0; i < by.length; i++) by[i] = i;
        Arrays.sort(by, (a, b) -> a.equals(b) ? 0 : a == panel ? -1 : b == panel ? 1 : Float.compare(rects[b][1], rects[a][1]));
        T[] out = Arrays.copyOf(list, list.length);
        boolean same = true;
        for (int i = 0; i < by.length; i++) { out[i] = list[by[i]]; same &= by[i] == i; }
        return same ? list : out;
    }

    private static float width(float[] r) { return Math.max(0f, r[2] - r[0]); }
    private static float height(float[] r) { return Math.max(0f, r[3] - r[1]); }
}
