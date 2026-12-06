package io.github.igorcv88.oneuiliquidglass.diagnostics;

import android.os.SystemClock;

/** Read-only diagnostics, opt-in independently of material/tuning. */
public final class DetailProbeGate {
    private DetailProbeGate() {}
    public static final String PROPERTY = "debug.oulg.detailprobe";
    private static volatile long nextRead;
    private static volatile boolean enabled;

    public static boolean enabled() {
        long now = SystemClock.elapsedRealtime();
        if (now >= nextRead) refresh(now);
        return enabled;
    }

    private static synchronized void refresh(long now) {
        if (now < nextRead) return;
        try {
            Object value = Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class, String.class).invoke(null, PROPERTY, "0");
            enabled = "1".equals(value);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            enabled = false;
        }
        nextRead = now + 1000L;
    }
}
