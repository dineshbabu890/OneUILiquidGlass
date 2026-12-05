package io.github.igorcv88.oneuiliquidglass.hooks;

import android.view.View;
import java.util.ArrayList;
import java.util.WeakHashMap;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.SemBlurBridge;

/** Remove only the native blur behind the two DZIF keyguard shortcut icons. */
final class LockShortcutBlur {
    private static final String OWNER = "com.android.systemui.statusbar.KeyguardSecAffordanceView";
    private static final String PACKAGE = "com.android.systemui";
    // Main thread, like the existing Samsung blur guard. Weak keys never retain a discarded view.
    private final WeakHashMap<View, Boolean> requested = new WeakHashMap<>();

    static boolean target(String owner, String pkg, String id) {
        return OWNER.equals(owner) && PACKAGE.equals(pkg)
                && ("start_button".equals(id) || "end_button".equals(id));
    }

    static boolean target(View v) {
        if (!OWNER.equals(v.getClass().getName()) || v.getId() == View.NO_ID) return false;
        try {
            return target(v.getClass().getName(), v.getResources().getResourcePackageName(v.getId()),
                    v.getResources().getResourceEntryName(v.getId()));
        } catch (RuntimeException e) {
            return false;
        }
    }

    static Object filteredInfo(Object nativeInfo, boolean enabled) {
        return enabled ? null : nativeInfo;
    }

    /** Let the real setter run with null; merely blocking it could leave an old blur region. */
    Object filter(View v, Object nativeInfo, boolean enabled) {
        SemBlurBridge.recordNative(v, nativeInfo);
        Boolean previous = requested.put(v, nativeInfo != null);
        if (enabled && nativeInfo != null && !Boolean.TRUE.equals(previous)) {
            Probe.log("LOCK_SHORTCUT_BLUR", "id=" + v.getResources().getResourceEntryName(v.getId())
                    + " action=clear");
        }
        return filteredInfo(nativeInfo, enabled);
    }

    /** Master switch changes restore the last native request or remove its background again. */
    void refresh(boolean enabled) {
        for (View v : new ArrayList<>(requested.keySet())) {
            if (v == null || !v.isAttachedToWindow() || !target(v)
                    || !Boolean.TRUE.equals(requested.get(v))) continue;
            if (enabled) SemBlurBridge.clearNative(v);
            else SemBlurBridge.restoreNative(v);
        }
    }
}
