package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.os.Build;
import android.os.Process;

/**
 * Entry of the InstallerX Revived diagnostic probe (read-only instrumentation of the app's own
 * windows; the app, its installs, sessions and privileges are never touched). Nothing is hooked
 * unless debug.oulg.ixprobe=1 when the process starts.
 */
public final class IxProbe {
    /** Release build of InstallerX Revived. */
    public static final String PACKAGE = "com.rosan.installer.x.revived";
    /** Test build (same app, applicationId suffix ".test"). */
    public static final String TEST_PACKAGE = PACKAGE + ".test";
    private static boolean installed;
    private IxProbe() {}

    public static boolean admits(String pkg, String process) {
        // Exactly one of the two packages, and only in its own main process.
        return (PACKAGE.equals(pkg) || TEST_PACKAGE.equals(pkg)) && pkg.equals(process);
    }

    public static synchronized void install(ClassLoader loader, String pkg) {
        if (installed) return;
        installed = true;
        if (!IxGate.probeAtStart()) return;
        if (IxGate.glass && !pkg.equals("release".equals(IxGate.read("debug.oulg.ixtarget")) ? PACKAGE : TEST_PACKAGE)) return;
        try {
            IxLog.line("IX_PROBE", "ready=1 pid=" + Process.myPid() + " sdk=" + Build.VERSION.SDK_INT
                    + " regionCycle=" + IxGate.regionCycle());
            IxWindows.install();
            IxDraw.install();
            if (IxGate.glass) {
                try { IxDraw.watchDrawClass(Class.forName("androidx.compose.foundation.BackgroundNode", false, loader)); }
                catch (ClassNotFoundException ignored) { /* discover structurally on first traversal */ }
            }
        } catch (RuntimeException | LinkageError e) {
            IxLog.error("IX_PROBE_FAILED", e);
        }
    }
}
