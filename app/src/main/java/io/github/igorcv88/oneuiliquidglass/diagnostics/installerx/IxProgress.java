package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.app.Notification;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * InstallerX's install notification splits its progress into one segment per stage (resolve,
 * prepare, analyse, install), which Android draws as separate bars for a process of a few
 * seconds. Inside InstallerX's own process only (and only with its glass switch on), the stages
 * are shown as one continuous bar: the total length is kept, and the colour is that of the stage
 * the progress is in (so a failed stage still shows its error colour). No other app is touched,
 * and the notification's progress value is unchanged.
 */
@android.annotation.TargetApi(36)
final class IxProgress {
    private IxProgress() {}

    private static final Map<Object, List<Notification.ProgressStyle.Segment>> stages =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<Boolean> internal = new ThreadLocal<>();
    private static Method set;
    private static String lastSignature;

    static void install() {
        try {
            Class<?> style = Notification.ProgressStyle.class;
            set = style.getMethod("setProgressSegments", List.class);
            XposedBridge.hookMethod(set, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    internal.set(Boolean.TRUE);
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    internal.remove();
                    if (p.hasThrowable() || !(p.args[0] instanceof List)) return;
                    List<Notification.ProgressStyle.Segment> copy = new ArrayList<>();
                    for (Object o : (List<?>) p.args[0]) if (o instanceof Notification.ProgressStyle.Segment) copy.add((Notification.ProgressStyle.Segment) o);
                    stages.put(p.thisObject, copy);
                    merge(p.thisObject);
                }
            });
            XposedBridge.hookMethod(style.getMethod("addProgressSegment", Notification.ProgressStyle.Segment.class), new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(internal.get())) return;
                    if (p.hasThrowable() || p.args[0] == null) return;
                    List<Notification.ProgressStyle.Segment> list = stages.get(p.thisObject);
                    if (list == null) {
                        // Segments added before any set: start from what the style holds now.
                        list = new ArrayList<>(((Notification.ProgressStyle) p.thisObject).getProgressSegments());
                        stages.put(p.thisObject, list);
                    } else list.add((Notification.ProgressStyle.Segment) p.args[0]);
                    merge(p.thisObject);
                }
            });
            XposedBridge.hookMethod(style.getMethod("setProgress", int.class), new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (Boolean.TRUE.equals(internal.get())) return;
                    if (!p.hasThrowable() && stages.containsKey(p.thisObject)) merge(p.thisObject);
                }
            });
            IxLog.line("IX_PROGRESS", "hooked=1");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            IxLog.error("IX_PROGRESS_FAILED", e);
        }
    }

    private static void merge(Object style) {
        List<Notification.ProgressStyle.Segment> list = stages.get(style);
        if (list == null || list.size() < 2) return;
        if (Boolean.TRUE.equals(internal.get())) return;
        internal.set(Boolean.TRUE);
        try {
            int[] lengths = new int[list.size()], colors = new int[list.size()];
            for (int i = 0; i < lengths.length; i++) { lengths[i] = list.get(i).getLength(); colors[i] = list.get(i).getColor(); }
            Notification.ProgressStyle ps = (Notification.ProgressStyle) style;
            int progress = ps.getProgress();
            int[] one = merged(lengths, colors, progress);
            Notification.ProgressStyle.Segment s = new Notification.ProgressStyle.Segment(one[0]);
            if (one[1] != Notification.COLOR_DEFAULT) s.setColor(one[1]);
            XposedBridge.invokeOriginalMethod(set, style, new Object[] { Collections.singletonList(s) });
            int outMax = ps.getProgressMax();
            String sig = lengths.length + "/" + one[0] + "/" + progress + "/" + outMax + "/" + Integer.toHexString(one[1]);
            if (!sig.equals(lastSignature)) {
                lastSignature = sig;
                IxLog.line("IX_PROGRESS", "stages=" + lengths.length + " inTotal=" + one[0]
                        + " progress=" + progress + " outMax=" + outMax + " color=" + Integer.toHexString(one[1]));
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            IxLog.error("IX_PROGRESS_FAILED", e);
        } finally {
            internal.remove();
        }
    }

    /** {total length, colour of the stage holding {@code progress}} (the last stage at or past the end). */
    static int[] merged(int[] lengths, int[] colors, int progress) {
        int total = 0, color = colors.length == 0 ? Notification.COLOR_DEFAULT : colors[colors.length - 1];
        boolean found = false;
        for (int i = 0; i < lengths.length; i++) {
            total += Math.max(0, lengths[i]);
            if (!found && progress <= total) { color = colors[i]; found = true; }
        }
        return new int[] { total, color };
    }
}
