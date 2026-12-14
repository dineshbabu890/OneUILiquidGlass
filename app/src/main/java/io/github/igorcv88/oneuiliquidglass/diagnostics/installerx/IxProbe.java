package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.os.Build;
import android.os.Process;

/** InstallerX main-process entry. The ordinary glass path skips capture and RenderNode hooks. */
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

    static final String BACKGROUND_NODE = "androidx.compose.foundation.BackgroundNode";

    public static synchronized void install(ClassLoader loader, String pkg, String apkPath) {
        if (installed) return;
        installed = true;
        if (!IxGate.probeAtStart()) return;
        String target = "release".equals(IxGate.read("debug.oulg.ixtarget")) ? PACKAGE : TEST_PACKAGE;
        if (IxGate.glass && !pkg.equals(target)) {
            // Proves "opened, in scope, declined by target" apart from "never loaded" (no line at all).
            IxLog.line("IX_PROBE", "ready=0 reason=not-target package=" + pkg + " target=" + target
                    + " pid=" + Process.myPid());
            return;
        }
        // The test build is unobfuscated. A release resolves names only through a table proven for
        // its exact dex; an unknown release installs nothing rather than hooking guessed names.
        IxNames names = TEST_PACKAGE.equals(pkg) ? IxNames.identity()
                : IxNames.forApk(IxProbe.class.getClassLoader(), apkPath);
        IxNames.current = names;
        if (!names.usable()) {
            IxLog.line("IX_PROBE", "ready=0 reason=unmapped-build package=" + pkg + " detail=" + names.label
                    + " pid=" + Process.myPid());
            return;
        }
        try {
            IxLog.line("IX_NAMES", "mode=" + names.mode + " build=" + names.label);
            IxLog.line("IX_PROBE", "ready=1 pid=" + Process.myPid() + " sdk=" + Build.VERSION.SDK_INT
                    + " regionCycle=" + IxGate.regionCycle());
            IxWindows.install();
            IxDraw.install();
            if (IxGate.glass) {
                IxComposeHost.install(loader);
                IxActions.install(loader);
                Class<?> background = names.load(loader, BACKGROUND_NODE);
                if (background != null) IxDraw.watchDrawClass(background);
                // else: discovered structurally on first traversal
            }
        } catch (RuntimeException | LinkageError e) {
            IxLog.error("IX_PROBE_FAILED", e);
        }
    }
}
