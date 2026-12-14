package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.content.Context;
import android.view.View;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Method;

/** Only the content color read inside MD3 installer DialogButtonsKt.InnerButton. */
final class IxActions {
    private static final ThreadLocal<Method> tone = new ThreadLocal<>();

    static void install(ClassLoader loader) {
        try {
            String pkg = "com.rosan.installer.ui.family.md3.installer.dialog.";
            Class<?> button = loader.loadClass(pkg+"DialogButton");
            Method inner = loader.loadClass(pkg+"DialogButtonsKt").getDeclaredMethod("InnerButton",button,
                    loader.loadClass("androidx.compose.ui.Modifier"),
                    loader.loadClass("androidx.compose.runtime.Composer"),int.class,int.class);
            Method enabled = button.getDeclaredMethod("getEnabled");
            Method label = button.getDeclaredMethod("getText");
            Class<?> strings = loader.loadClass("com.rosan.installer.R$string");
            Class<?> scheme = loader.loadClass("androidx.compose.material3.ColorScheme");
            Method accent = scheme.getDeclaredMethod("getPrimary-0d7_KjU");
            Method error = scheme.getDeclaredMethod("getError-0d7_KjU");
            Method neutral = scheme.getDeclaredMethod("getOnSurface-0d7_KjU");
            Method original = scheme.getDeclaredMethod("getOnPrimaryContainer-0d7_KjU");
            XposedBridge.hookMethod(inner,new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    p.setObjectExtra("ixPriorTone",tone.get());
                    tone.remove();
                    View decor = IxComposeHost.activeInstaller();
                    if (decor == null || !IxGate.probe() || IxGate.validation && "native".equals(IxGate.read(IxGate.REGION))) return;
                    try {
                        if (!Boolean.TRUE.equals(enabled.invoke(p.args[0]))) return;
                        String text = (String)label.invoke(p.args[0]);
                        Context c = decor.getContext();
                        if (matches(c,strings,text,"uninstall")) tone.set(error);
                        else if (matches(c,strings,text,"cancel","back","previous","install_choice")) tone.set(neutral);
                        else if (matches(c,strings,text,"install","install_anyway","confirm","next","reinstall","update")) tone.set(accent);
                    } catch (ReflectiveOperationException | RuntimeException ignored) { tone.remove(); }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Method previous = (Method)p.getObjectExtra("ixPriorTone");
                    if (previous == null) tone.remove(); else tone.set(previous);
                }
            });
            XposedBridge.hookMethod(original,new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Method value = tone.get();
                    if (value == null || p.hasThrowable()) return;
                    tone.remove();
                    try { p.setResult(value.invoke(p.thisObject)); }
                    catch (ReflectiveOperationException | RuntimeException ignored) { /* keep original */ }
                }
            });
        } catch (Throwable e) { IxLog.error("IX_ACTION_ABI",e); }
    }

    // Match localized resources, never infer destructive intent from position or substrings.
    private static boolean matches(Context c, Class<?> strings, String text, String... names) {
        for (String name : names) {
            try {
                if (c.getString(strings.getField(name).getInt(null)).equals(text)) return true;
            } catch (ReflectiveOperationException | RuntimeException ignored) { /* optional resource */ }
        }
        return false;
    }
}
