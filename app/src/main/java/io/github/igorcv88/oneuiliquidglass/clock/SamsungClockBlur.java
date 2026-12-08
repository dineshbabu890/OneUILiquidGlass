package io.github.igorcv88.oneuiliquidglass.clock;

import android.view.View;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;
import io.github.igorcv88.oneuiliquidglass.glass.SemBlurBridge;

/**
 * Samsung's own clock blur (the lock screen editor's clock blur effect: AOD ClockBlurManager,
 * {@code tx0.b} from {@code cq0}) on the clock blur container (tag {@code lock_clock_blur}).
 *
 * <p>Round 12 (PR 231): with that effect on, Samsung's SemBlurInfo blurs the wallpaper through the
 * native glyph and date outlines under the module's glass. Where the subject cuts the glass (Depth)
 * it showed through as a dark, unrefracted patch, and the date's native-size outline showed as a
 * second, larger date behind the module's scaled one. While the module's clock glass owns the clock
 * in SystemUI, Samsung's request reaches the setter as null and the module's own body
 * ({@link ClockPathBlur}) is the only blur on that container. The last request is kept and handed
 * back when the glass is switched off or the plugin goes away. The editor keeps Samsung's.</p>
 */
public final class SamsungClockBlur {
    private SamsungClockBlur() {}

    // Main thread, like the blur guard that feeds it. Weak keys never retain a discarded container.
    private static final Map<View, Object> REQUESTED = new WeakHashMap<>();
    private static boolean suppressed;

    /** The pure policy: SystemUI's clock, plugin bound, clock glass on. */
    static boolean suppress(boolean editor, boolean bound, boolean active, boolean glass) {
        return !editor && bound && active && glass;
    }

    /** The info the setter receives: Samsung's own, or null while the module owns the body. */
    static Object filtered(Object nativeInfo, boolean moduleCall, boolean suppress) {
        return moduleCall || !suppress ? nativeInfo : null;
    }

    public static boolean host(View v) {
        return ClockPathBlur.CONTAINER_TAG.equals(v.getTag());
    }

    static boolean suppressing() {
        return ClockHooks.ownsClockBody();
    }

    /** Blur guard, for every semSetBlurInfo on the clock container. */
    public static Object filter(View host, Object nativeInfo) {
        if (ClockPathBlur.applying) return nativeInfo;
        REQUESTED.put(host, nativeInfo);
        SemBlurBridge.recordNative(host, nativeInfo);
        boolean suppress = suppressing();
        Object out = filtered(nativeInfo, false, suppress);
        if (nativeInfo != null && out == null) {
            ClockHooks.event("CLOCK_SAMSUNG_BLUR", "action=replaced host="
                    + Integer.toHexString(System.identityHashCode(host)));
        }
        return out;
    }

    /**
     * Main thread: follows the policy after a switch, a bind or an unbind. Turning on clears a
     * Samsung blur already on a container the module's body does not hold; turning off hands
     * Samsung's last request back.
     */
    static void reconcile(ClockPathBlur moduleBody) {
        boolean now = suppressing();
        if (now == suppressed) return;
        suppressed = now;
        for (View host : new ArrayList<>(REQUESTED.keySet())) {
            if (host == null || REQUESTED.get(host) == null || !host.isAttachedToWindow()) continue;
            if (now) {
                if (moduleBody == null || !moduleBody.installedOn(host)) SemBlurBridge.clearNative(host);
            } else {
                SemBlurBridge.restoreNative(host);
            }
        }
        ClockHooks.event("CLOCK_SAMSUNG_BLUR", "action=" + (now ? "suppressed" : "restored")
                + " requests=" + REQUESTED.size());
    }
}
