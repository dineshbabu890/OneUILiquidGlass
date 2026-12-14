package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.os.SystemClock;

/**
 * Switches of the InstallerX Revived diagnostic probe. Off by default: nothing is hooked unless
 * debug.oulg.ixprobe=1 when the InstallerX process starts; clearing it later stops every log and
 * releases the experimental region (read with a one-second cache).
 *
 * debug.oulg.ixregion=cycle enables the isolated, reversible experimental stage on Compose dialog
 * windows (native, veil, body, optic, restored); any other value keeps it off.
 */
public final class IxGate {
    private IxGate() {}
    public static final String PROBE = "debug.oulg.ixprobe";
    public static final String REGION = "debug.oulg.ixregion";
    private static volatile long nextRead;
    static boolean glass, validation;
    private static volatile boolean probe;
    private static volatile String region = "";

    /** Read now, without the cache: decides once whether the process gets any hook. */
    public static boolean probeAtStart() {
        String value = read(PROBE);
        if (value == null) value = exec(PROBE); // reflection refused: one getprop at start
        region = read(REGION);
        glass = "glass".equals(value) || "validate".equals(value);
        validation = "validate".equals(value);
        boolean on = "1".equals(value) || glass;
        probe = on;
        nextRead = SystemClock.elapsedRealtime() + 1000L;
        return on;
    }

    public static boolean probe() {
        refresh();
        return probe;
    }

    public static boolean regionCycle() {
        refresh();
        return !glass && probe && "cycle".equals(region);
    }

    private static void refresh() {
        long now = SystemClock.elapsedRealtime();
        if (now < nextRead) return;
        synchronized (IxGate.class) {
            if (now < nextRead) return;
            String p = read(PROBE);
            if (p != null) probe = "1".equals(p) || "glass".equals(p) || "validate".equals(p); // unreadable: keep the value read at start
            String r = read(REGION);
            if (r != null) region = r;
            nextRead = now + 1000L;
        }
    }

    static String read(String key) {
        try {
            Object value = Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class, String.class).invoke(null, key, "");
            return value instanceof String ? (String) value : "";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static String exec(String key) {
        try {
            java.lang.Process p = new ProcessBuilder("getprop", key).redirectErrorStream(true).start();
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
                String line = r.readLine();
                return line == null ? "" : line.trim();
            } finally { p.destroy(); }
        } catch (java.io.IOException | RuntimeException e) {
            return "";
        }
    }
}
