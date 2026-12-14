package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.content.Context;
import android.view.View;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Only the content color read inside MD3 installer DialogButtonsKt.InnerButton. */
final class IxActions {
    private static final ThreadLocal<Method> tone = new ThreadLocal<>();

    private static final String MD3 = "com.rosan.installer.ui.family.md3.installer.dialog.";
    private static final String PAGE = "com.rosan.installer.ui.page.main.installer.dialog.";
    private static final String SCHEME = "androidx.compose.material3.ColorScheme.";

    static void install(ClassLoader loader) {
        IxNames names = IxNames.current;
        try {
            Class<?> button = names.load(loader, MD3+"DialogButton", PAGE+"DialogButton");
            if (button == null) { IxLog.line("IX_ACTION_ABI", "button=absent build=" + names.label); return; }
            // Fields, not getters: R8 inlines the getters in releases, the fields survive in every build.
            Field enabled = names.fieldOf(loader, MD3+"DialogButton#enabled", PAGE+"DialogButton#enabled");
            Field label = names.fieldOf(loader, MD3+"DialogButton#text", PAGE+"DialogButton#text");
            Method inner = names.methodOf(loader, m -> m.getParameterTypes().length > 0 && m.getParameterTypes()[0] == button,
                    MD3+"DialogButtonsKt.InnerButton", PAGE+"DialogButtonsKt.InnerButton");
            // The tone is swapped where InnerButton reads onPrimaryContainer. Releases inline that
            // getter into a field read, which no hook can intercept: the tone is then unavailable,
            // and the glass, fill suppression and separators still apply.
            java.util.function.Predicate<Method> getter = m -> m.getReturnType() == long.class && m.getParameterTypes().length == 0;
            Method accent = names.methodOf(loader, getter, SCHEME+"getPrimary-0d7_KjU");
            Method error = names.methodOf(loader, getter, SCHEME+"getError-0d7_KjU");
            Method neutral = names.methodOf(loader, getter, SCHEME+"getOnSurface-0d7_KjU");
            Method original = names.methodOf(loader, getter, SCHEME+"getOnPrimaryContainer-0d7_KjU");
            if (enabled == null || label == null || inner == null || accent == null || error == null || neutral == null || original == null) {
                IxLog.line("IX_ACTION_TONE", "available=0 inner=" + (inner != null) + " fields=" + (enabled != null && label != null)
                        + " getter=" + names.status(SCHEME+"getOnPrimaryContainer-0d7_KjU") + " build=" + names.label);
                return;
            }
            XposedBridge.hookMethod(inner,new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    p.setObjectExtra("ixPriorTone",tone.get());
                    tone.remove();
                    View decor = IxComposeHost.activeInstaller();
                    if (decor == null || !IxGate.probe() || IxGate.validation && "native".equals(IxGate.read(IxGate.REGION))) return;
                    try {
                        if (!enabled.getBoolean(p.args[0])) return;
                        Object text = label.get(p.args[0]);
                        if (!(text instanceof String)) return;
                        int role = role(decor.getContext(),(String)text);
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

    // Match localized resources by resource name, never infer the role from position or substrings.
    // Resource names survive R8 (the R class does not), so this holds in every build.
    private static int role(Context c, String text) {
        android.content.res.Resources res = c.getResources();
        for (String[] group : new String[][]{ERROR_LABELS, NEUTRAL_LABELS, ACCENT_LABELS})
            for (String name : group) {
                int id = res.getIdentifier(name, "string", c.getPackageName());
                try { if (id != 0 && c.getString(id).equals(text)) return roleOf(name); }
                catch (RuntimeException ignored) { /* optional resource */ }
            }
        return UNMAPPED;
    }
}
