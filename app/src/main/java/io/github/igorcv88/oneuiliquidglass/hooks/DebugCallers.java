package io.github.igorcv88.oneuiliquidglass.hooks;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Samsung's View.setRequestedFrameRate writes a log line with {@code Debug.getCallers} on every call,
 * and Compose calls it on every draw. Each one walks the whole stack, and LSPosed intercepts that walk:
 * 9.6 % of SystemUI's main-thread cycles while the control centre opens and closes (device profile,
 * 29/12/2026), nearly all of it added by this module being loaded.
 *
 * <p>The text only fills the "caller=" part of debug lines, so SystemUI gets it empty. Nothing drawn
 * or decided depends on it. {@code setprop debug.oulg.callers 1} before SystemUI starts keeps the
 * original.</p>
 */
final class DebugCallers {
    private DebugCallers() { }

    static final String PROP = "debug.oulg.callers";

    static void install() {
        try {
            if ("1".equals(property())) { Probe.log("DEBUG_CALLERS", "hooked=0 reason=property"); return; }
            List<Method> methods = methods(android.os.Debug.class);
            XC_MethodHook empty = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) { p.setResult(""); }
            };
            for (Method m : methods) XposedBridge.hookMethod(m, empty);
            Probe.log("DEBUG_CALLERS", "hooked=" + methods.size());
        } catch (RuntimeException | LinkageError e) { Probe.error("DEBUG_CALLERS_FAILED", e); }
    }

    /** The static getCallers overloads that return the text. */
    static List<Method> methods(Class<?> type) {
        List<Method> out = new ArrayList<>();
        for (Method m : type.getDeclaredMethods())
            if (m.getName().equals("getCallers") && Modifier.isStatic(m.getModifiers()) && m.getReturnType() == String.class) out.add(m);
        return out;
    }

    private static String property() {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class).invoke(null, PROP, "");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { return ""; }
    }
}
