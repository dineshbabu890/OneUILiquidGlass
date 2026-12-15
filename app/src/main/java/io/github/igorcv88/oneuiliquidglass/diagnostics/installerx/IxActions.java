package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.content.Context;
import android.view.View;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * The text colour of InnerButton's actions, in the test build and in R8-obfuscated releases.
 *
 * <p>InnerButton builds its colours with ButtonDefaults.buttonColors(container, content), which is
 * MaterialTheme.colorScheme.defaultButtonColors.copy(container, content, Unspecified, Unspecified).
 * ButtonColors.copy survives R8 (26.09: a residual "(JJJJ)" method) while the ColorScheme getters
 * do not, so only the content argument of that call is replaced, and only while InnerButton is on
 * this thread's stack. Container, disabled colours, press feedback and recomposition stay native;
 * no ColorScheme field is ever written.
 *
 * <p>Rule: every enabled action reads as one neutral text (onSurface), a destructive action as the
 * scheme's error colour. onSurface is recovered from the receiver itself (its disabled content is
 * onSurface at 38 %); error from the ColorScheme whose cached default ButtonColors is the receiver.
 */
final class IxActions {
    private static final ThreadLocal<int[]> role = new ThreadLocal<>();
    private static final java.util.Set<Object> schemes =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static final String MD3 = "com.rosan.installer.ui.family.md3.installer.dialog.";
    private static final String PAGE = "com.rosan.installer.ui.page.main.installer.dialog.";
    static final String COLORS = "androidx.compose.material3.ButtonColors";
    static final String SCHEME = "androidx.compose.material3.ColorScheme";

    static void install(ClassLoader loader) {
        IxNames names = IxNames.current;
        try {
            Class<?> button = names.load(loader, MD3+"DialogButton", PAGE+"DialogButton");
            Class<?> colors = names.load(loader, COLORS);
            Class<?> scheme = names.load(loader, SCHEME);
            Field enabled = names.fieldOf(loader, MD3+"DialogButton#enabled", PAGE+"DialogButton#enabled");
            Field label = names.fieldOf(loader, MD3+"DialogButton#text", PAGE+"DialogButton#text");
            Method inner = button == null ? null : names.methodOf(loader,
                    m -> m.getParameterTypes().length > 0 && m.getParameterTypes()[0] == button,
                    MD3+"DialogButtonsKt.InnerButton", PAGE+"DialogButtonsKt.InnerButton");
            Method copy = colors == null ? null : names.methodOf(loader, m -> m.getReturnType() == colors
                    && !java.lang.reflect.Modifier.isStatic(m.getModifiers())
                    && java.util.Arrays.equals(m.getParameterTypes(), new Class<?>[]{long.class,long.class,long.class,long.class}),
                    COLORS+".copy-jRlVdoo");
            Field disabledContent = names.fieldOf(loader, COLORS+"#disabledContentColor");
            Field cached = names.fieldOf(loader, SCHEME+"#defaultButtonColorsCached");
            Field error = names.fieldOf(loader, SCHEME+"#error");
            if (enabled == null || label == null || inner == null || copy == null || disabledContent == null) {
                IxLog.line("IX_ACTION_TONE", "available=0 inner=" + (inner != null) + " copy=" + (copy != null)
                        + " fields=" + (enabled != null && label != null && disabledContent != null) + " build=" + names.label);
                return;
            }
            boolean destructive = scheme != null && cached != null && error != null && cached.getType() == colors
                    && error.getType() == long.class;
            if (destructive) XposedBridge.hookAllConstructors(scheme, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!p.hasThrowable()) synchronized (schemes) { schemes.add(p.thisObject); }
                }
            });
            XposedBridge.hookMethod(inner,new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    p.setObjectExtra("ixPriorRole",role.get());
                    role.remove();
                    View decor = IxComposeHost.activeInstaller();
                    if (decor == null || !IxGate.probe() || IxGate.validation && "native".equals(IxGate.read(IxGate.REGION))) return;
                    try {
                        if (!enabled.getBoolean(p.args[0])) return;
                        Object text = label.get(p.args[0]);
                        if (!(text instanceof String)) return;
                        int r = role(decor.getContext(),(String)text);
                        if (r == UNMAPPED && IxGate.validation) IxLog.line("IX_ACTION_TONE","role=unmapped");
                        role.set(new int[]{r});
                    } catch (ReflectiveOperationException | RuntimeException ignored) { role.remove(); }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    int[] previous = (int[])p.getObjectExtra("ixPriorRole");
                    if (previous == null) role.remove(); else role.set(previous);
                }
            });
            XposedBridge.hookMethod(copy,new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    int[] r = role.get();
                    if (r == null) return;
                    role.remove(); // one copy per InnerButton composition: never leak into nested buttons
                    try {
                        long neutral = opaque(disabledContent.getLong(p.thisObject));
                        long tone = neutral;
                        if (r[0] == ERROR && destructive) {
                            Long e = errorOf(p.thisObject, cached, error);
                            if (e != null) tone = e;
                        }
                        if (tone != 0L) p.args[1] = tone;
                    } catch (ReflectiveOperationException | RuntimeException ignored) { /* keep native */ }
                }
            });
            IxLog.line("IX_ACTION_TONE", "available=1 destructive=" + destructive + " copy="
                    + copy.getDeclaringClass().getName() + "." + copy.getName() + " build=" + names.label);
        } catch (Throwable e) { IxLog.error("IX_ACTION_ABI",e); }
    }

    /** The scheme's error colour when receiver is that scheme's cached default ButtonColors. */
    private static Long errorOf(Object receiver, Field cached, Field error) throws IllegalAccessException {
        synchronized (schemes) {
            for (Object s : schemes)
                if (s != null && cached.get(s) == receiver) return error.getLong(s);
        }
        return null;
    }

    /**
     * Same colour at full alpha, for an sRGB packed Compose Color (ARGB in the high 32 bits,
     * colour-space id 0 in the low 6 bits). Any other colour space returns 0 (keep native).
     */
    static long opaque(long packed) {
        if ((packed & 0x3fL) != 0L) return 0L;
        return ((packed >>> 32) | 0xff000000L) << 32;
    }

    static final int UNMAPPED = 0, ACCENT = 1, NEUTRAL = 2, ERROR = 3;

    /*
     * Roles of every operation dialog's labels (source f88bdf4 and official 26.09). Accent and
     * neutral now render alike (one neutral text); the distinction stays for logs and tests.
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
