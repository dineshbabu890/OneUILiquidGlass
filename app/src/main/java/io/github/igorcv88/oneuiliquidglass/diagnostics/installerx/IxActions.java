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
                        int role = role(c,strings,text);
                        if (role == ERROR) tone.set(error);
                        else if (role == NEUTRAL) tone.set(neutral);
                        else if (role == ACCENT) tone.set(accent);
                        else if (IxGate.validation) IxLog.line("IX_ACTION_TONE","role=unmapped");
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

    static final int UNMAPPED = 0, ACCENT = 1, NEUTRAL = 2, ERROR = 3;

    /*
     * One rule for every operation dialog (InstallerX md3 dialogs, source f88bdf4): the action that
     * performs the operation is accent, navigation and dismissal are neutral, removal is error.
     * The primary labels are InstallStateUiMapper's buttonTextId values; a missing entry ("upgrade"
     * before this table) silently rendered the primary action neutral.
     */
    static final String[] ACCENT_LABELS = {"install","upgrade","reinstall","install_anyway","unarchive",
            "unarchive_restore","next","open","open_lsposed","suggestion_allow_unknown_source","confirm"};
    static final String[] NEUTRAL_LABELS = {"cancel","close","previous","back","finish","menu",
            "install_choice","installer_move_to_background"};
    static final String[] ERROR_LABELS = {"uninstall","uninstall_archive"};

    /** The resource-name role, for tests and for the table above. */
    static int roleOf(String resourceName) {
        for (String n : ERROR_LABELS) if (n.equals(resourceName)) return ERROR;
        for (String n : NEUTRAL_LABELS) if (n.equals(resourceName)) return NEUTRAL;
        for (String n : ACCENT_LABELS) if (n.equals(resourceName)) return ACCENT;
        return UNMAPPED;
    }

    // Match localized resources, never infer the role from position or substrings.
    private static int role(Context c, Class<?> strings, String text) {
        for (String[] group : new String[][]{ERROR_LABELS, NEUTRAL_LABELS, ACCENT_LABELS})
            for (String name : group) {
                try {
                    if (c.getString(strings.getField(name).getInt(null)).equals(text)) return roleOf(name);
                } catch (ReflectiveOperationException | RuntimeException ignored) { /* optional resource */ }
            }
        return UNMAPPED;
    }
}
