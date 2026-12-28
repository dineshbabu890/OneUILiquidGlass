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

    public static synchronized void install(ClassLoader loader, String pkg, android.content.pm.ApplicationInfo app) {
        if (installed) return;
        installed = true;
        String override = IxGate.overrideAtStart();
        if (IxGate.on(override)) {
            // Diagnostics: the property decides, and selects which of the two builds it applies to.
            IxGate.startFromProperty(override);
            String target = "release".equals(IxGate.read(IxGate.TARGET)) ? PACKAGE : TEST_PACKAGE;
            if (IxGate.glass && !pkg.equals(target)) {
                // Proves "opened, in scope, declined by target" apart from "never loaded" (no line at all).
                IxLog.line("IX_PROBE", "ready=0 reason=not-target package=" + pkg + " target=" + target
                        + " pid=" + Process.myPid());
                return;
            }
            IxLog.line("IX_GATE", "source=debug-prop mode=" + override + " package=" + pkg + " pid=" + Process.myPid());
            // The property decides the gate only: the dialog's values still come from the app's settings.
            wireLook(loader);
            start(loader, pkg, app);
            return;
        }
        if (IxGate.forcedOff(override)) {
            IxLog.line("IX_GATE", "source=debug-prop mode=off package=" + pkg + " pid=" + Process.myPid());
            return;
        }
        IxSettings settings = IxSettings.fromLsposed();
        if (settings.readable) {
            fromSetting(settings, "lsposed-prefs", loader, pkg, app);
            return;
        }
        // Preferences not redirected by LSPosed: ask the module's provider once the process has a
        // Context, which is before any activity (and so before any dialog) exists.
        try {
            de.robv.android.xposed.XposedHelpers.findAndHookMethod(android.app.Application.class, "attach",
                    android.content.Context.class, new de.robv.android.xposed.XC_MethodHook() {
                        private boolean asked;
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            synchronized (IxProbe.class) {
                                if (asked) return;
                                asked = true;
                            }
                            fromSetting(IxSettings.fromProvider((android.content.Context) p.args[0]), "provider", loader, pkg, app);
                        }
                    });
        } catch (RuntimeException | LinkageError e) {
            IxLog.line("IX_GATE", "source=none reason=" + e.getClass().getSimpleName() + " package=" + pkg + " pid=" + Process.myPid());
        }
    }

    private static void fromSetting(IxSettings s, String via, ClassLoader loader, String pkg,
            android.content.pm.ApplicationInfo app) {
        IxLog.line("IX_GATE", "source=settings via=" + via + " readable=" + (s.readable ? 1 : 0)
                + " master=" + (s.master ? 1 : 0) + " installerx=" + (s.flag ? 1 : 0)
                + " package=" + pkg + " pid=" + Process.myPid());
        if (!s.on()) return;
        s.wireLook(via);
        IxGate.startFromSetting(s.live);
        start(loader, pkg, app);
    }

    /** The settings' values without deciding the gate: LSPosed's preferences, else the provider once a Context exists. */
    private static void wireLook(ClassLoader loader) {
        IxSettings s = IxSettings.fromLsposed();
        if (s.readable) { s.wireLook("lsposed-prefs"); return; }
        try {
            de.robv.android.xposed.XposedHelpers.findAndHookMethod(android.app.Application.class, "attach",
                    android.content.Context.class, new de.robv.android.xposed.XC_MethodHook() {
                        private boolean asked;
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            synchronized (IxProbe.class) {
                                if (asked) return;
                                asked = true;
                            }
                            IxSettings.fromProvider((android.content.Context) p.args[0]).wireLook("provider");
                        }
                    });
        } catch (RuntimeException | LinkageError e) {
            IxLog.line("IX_LOOK_SOURCE", "source=none reason=" + e.getClass().getSimpleName());
        }
    }

    private static void start(ClassLoader loader, String pkg, android.content.pm.ApplicationInfo app) {
        // A build resolves names through a table proven for its exact dex (CRC, size, SHA-256), or by
        // its own names when they demonstrably exist (unobfuscated). Anything else installs nothing.
        String apkPath = app == null ? null : app.sourceDir;
        java.io.File cache = app == null || app.dataDir == null ? null : new java.io.File(app.dataDir, "code_cache");
        long t0 = android.os.SystemClock.elapsedRealtime();
        IxNames names = apkPath == null ? IxNames.unmapped("no-apk-path")
                : IxNames.forApk(IxProbe.class.getClassLoader(), apkPath, loader, cache);
        IxNames.current = names;
        if (!names.usable()) {
            IxLog.line("IX_PROBE", "ready=0 reason=unmapped-build package=" + pkg + " detail=" + names.label
                    + " ms=" + (android.os.SystemClock.elapsedRealtime() - t0) + " pid=" + Process.myPid());
            return;
        }
        try {
            java.util.Map<String, String> oulg = io.github.igorcv88.oneuiliquidglass.diagnostics.ModuleIdentity.loaded();
            IxLog.line("IX_NAMES", "mode=" + names.mode + " build=" + names.label + " package=" + pkg
                    + " ms=" + (android.os.SystemClock.elapsedRealtime() - t0)
                    + " oulgCommit=" + (oulg == null ? "?" : oulg.get("commit"))
                    + " oulgNonce=" + (oulg == null ? "?" : oulg.get("nonce")));
            IxLog.line("IX_PROBE", "ready=1 pid=" + Process.myPid() + " sdk=" + Build.VERSION.SDK_INT
                    + " regionCycle=" + IxGate.regionCycle());
            IxWindows.install();
            IxDraw.install();
            if (IxGate.glass) {
                IxMotion.install();
                IxComposeHost.install(loader);
                IxActions.install(loader);
                IxIcon.install();
                if (Build.VERSION.SDK_INT >= 36) IxProgress.install();
                Class<?> background = names.load(loader, BACKGROUND_NODE);
                if (background != null) IxDraw.watchDrawClass(background);
                // else: discovered structurally on first traversal
            }
        } catch (RuntimeException | LinkageError e) {
            IxLog.error("IX_PROBE_FAILED", e);
        }
    }
}
