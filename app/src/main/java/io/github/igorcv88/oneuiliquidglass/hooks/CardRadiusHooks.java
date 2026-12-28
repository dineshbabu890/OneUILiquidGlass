package io.github.igorcv88.oneuiliquidglass.hooks;

import android.content.res.Resources;
import java.util.function.BooleanSupplier;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;

/**
 * Lowers the corner radius of notification cards (debug.oulg.cardradius). RoundableState.maxRadius is
 * the one value SystemUI derives the outline, the content clip and the background's mCornerRadii from,
 * and the glass, its blur region and the compositor tag read mCornerRadii, so all of them follow.
 * The value is taken when a card is created: a change needs a new notification or a SystemUI restart.
 */
public final class CardRadiusHooks {
    private static final String STATE = "com.android.systemui.statusbar.notification.RoundableState";
    private CardRadiusHooks() {}
    private static boolean logged;

    public static void install(ClassLoader loader, BooleanSupplier enabled) {
        try {
            Class<?> state = Class.forName(STATE, false, loader);
            XC_MethodHook lower = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!enabled.getAsBoolean()) return;
                    float density = Resources.getSystem().getDisplayMetrics().density;
                    for (int i = 0; i < p.args.length; i++) {
                        if (!(p.args[i] instanceof Float)) continue;
                        float own = (Float) p.args[i], next = CardHeight.radius(own, Tuning.get().cardRadius, density);
                        p.args[i] = next;
                        if (!logged && next != own) { logged = true; Probe.log("CARD_RADIUS_APPLIED", "native=" + own + " px=" + next); }
                        return;
                    }
                }
            };
            int constructors = XposedBridge.hookAllConstructors(state, lower).size();
            int setters = XposedBridge.hookAllMethods(state, "setMaxRadius", lower).size();
            Probe.log("CARD_RADIUS", "constructors=" + constructors + " setters=" + setters);
        } catch (ClassNotFoundException | RuntimeException | LinkageError e) { Probe.error("CARD_RADIUS_INSTALL_FAILED", e); }
    }
}
