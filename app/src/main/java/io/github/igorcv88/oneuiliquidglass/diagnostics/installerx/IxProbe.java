package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.os.Build;
import android.os.Process;

/**
 * Entry of the InstallerX Revived diagnostic probe (read-only instrumentation of the app's own
 * windows; the app, its installs, sessions and privileges are never touched). Nothing is hooked
 * unless debug.oulg.ixprobe=1 when the process starts.
 */
public final class IxProbe {
    public static final String PACKAGE = "com.rosan.installer.x.revived";
    private static boolean installed;
    private IxProbe() {}

    public static boolean admits(String pkg, String process) {
        return PACKAGE.equals(pkg) && PACKAGE.equals(process);
    }

    public static synchronized void install(ClassLoader loader) {
        if (installed) return;
        installed = true;
        if (!IxGate.probeAtStart()) return;
        try {
            IxLog.line("IX_PROBE", "ready=1 pid=" + Process.myPid() + " sdk=" + Build.VERSION.SDK_INT
                    + " regionCycle=" + IxGate.regionCycle());
            IxWindows.install();
            IxDraw.install();
        } catch (RuntimeException | LinkageError e) {
            IxLog.error("IX_PROBE_FAILED", e);
        }
    }
}
