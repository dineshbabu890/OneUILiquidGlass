package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.os.SystemClock;

/**
 * Process-start modes. Normal use follows the module's InstallerX switch (glass only, no
 * instrumentation). debug.oulg.ixprobe overrides it for diagnostics: 1 for the legacy probe,
 * validate for manual phases, glass for glass, off to force native; empty defers to the setting.
 */
public final class IxGate {
    private IxGate() {}
    public static final String PROBE = "debug.oulg.ixprobe";
    public static final String REGION = "debug.oulg.ixregion";
    public static final String TARGET = "debug.oulg.ixtarget";

    /** What decided this process: the debug property, or the module's setting. */
    enum Source { PROP, SETTINGS }

    private static volatile long nextRead;
    static boolean glass, validation;
    private static volatile boolean probe;
    private static volatile String region = "";
    static volatile Source source = Source.PROP;
    /** Live value of the setting, when it can be re-read cheaply (LSPosed preferences); else null. */
    private static volatile java.util.function.BooleanSupplier setting;

    /** A property value that turns the probe on. */
    static boolean on(String value) {
        return "1".equals(value) || "glass".equals(value) || "validate".equals(value);
    }

    /** A property value that forces native dialogs whatever the setting says. */
    static boolean forcedOff(String value) {
        return "off".equals(value) || "0".equals(value);
    }

    /** The debug override as read at process start ("" when unset; one getprop if reflection is refused). */
    static String overrideAtStart() {
        String value = read(PROBE);
        if (value == null) value = exec(PROBE);
        region = read(REGION);
        return value == null ? "" : value;
    }

    /** Decides from the debug property. */
    static boolean startFromProperty(String value) {
        source = Source.PROP;
        setting = null;
        glass = "glass".equals(value) || "validate".equals(value);
        validation = "validate".equals(value);
        probe = on(value);
        nextRead = SystemClock.elapsedRealtime() + 1000L;
        return probe;
    }

    /** Glass from the module's setting: no validation phases, no capture instrumentation. */
    static void startFromSetting(java.util.function.BooleanSupplier live) {
        source = Source.SETTINGS;
        setting = live;
        glass = true;
        validation = false;
        probe = true;
        nextRead = SystemClock.elapsedRealtime() + 1000L;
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
            if (source == Source.PROP) {
                if (p != null) probe = on(p); // unreadable: keep the value read at start
            } else if (p != null && forcedOff(p)) {
                probe = false;
            } else if (p == null || p.isEmpty()) {
                // Switching off in the app stops the glass at the next dialog; switching on needs a
                // new process, because the hooks are only installed at start.
                java.util.function.BooleanSupplier live = setting;
                if (live != null) probe = live.getAsBoolean();
            }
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
