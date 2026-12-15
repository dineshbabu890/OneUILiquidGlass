package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;

/** Probe lines of the InstallerX diagnostic: same tag and format as the module's, bounded. */
final class IxLog {
    private IxLog() {}
    private static final int MAX_LINE = 3600;
    private static final long MAX_LINES = 600_000L;
    private static long lines;
    private static boolean capped;

    static void line(String event, String detail) {
        if (!count()) return;
        Probe.log(event, detail);
    }

    /** Long lines continue on event+ lines with the same prefix up to the first space. */
    static void chunked(String event, CharSequence detail) {
        if (detail.length() <= MAX_LINE) { line(event, detail.toString()); return; }
        String s = detail.toString();
        int part = 0;
        for (int i = 0; i < s.length(); i += MAX_LINE) {
            String piece = s.substring(i, Math.min(s.length(), i + MAX_LINE));
            line(part == 0 ? event : event + "+", (part == 0 ? "" : "part=" + part + " ") + piece);
            part++;
        }
    }

    static void error(String event, Throwable e) {
        if (!count()) return;
        Probe.error(event, e);
    }

    private static synchronized boolean count() {
        if (lines >= MAX_LINES) {
            if (!capped) { capped = true; Probe.log("IX_LOG_CAP", "lines=" + lines); }
            return false;
        }
        lines++;
        return true;
    }
}
