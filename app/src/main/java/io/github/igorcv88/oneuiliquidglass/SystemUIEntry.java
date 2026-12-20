package io.github.igorcv88.oneuiliquidglass;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.IXposedHookZygoteInit;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import io.github.igorcv88.oneuiliquidglass.clock.ClockHooks;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.hooks.DialogHooks;
import io.github.igorcv88.oneuiliquidglass.hooks.ActionChipHooks;
import io.github.igorcv88.oneuiliquidglass.hooks.SettingsHooks;
import io.github.igorcv88.oneuiliquidglass.hooks.RippleHooks;
import io.github.igorcv88.oneuiliquidglass.hooks.HeadsUpHooks;
import io.github.igorcv88.oneuiliquidglass.hooks.KeyboardHooks;
import io.github.igorcv88.oneuiliquidglass.hooks.OhoHooks;
import io.github.igorcv88.oneuiliquidglass.hooks.VolumeHooks;

public final class SystemUIEntry implements IXposedHookLoadPackage, IXposedHookZygoteInit {
    private static boolean installed;
    /** The APK path LSPosed loaded this code from (round 10: compared with the installed one). */
    @Override public void initZygote(StartupParam param) {
        io.github.igorcv88.oneuiliquidglass.diagnostics.ModuleIdentity.modulePath(param == null ? null : param.modulePath);
    }
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p) {
        if (KeyboardHooks.admits(p.packageName)
                && p.packageName.equals(p.processName)) {
            KeyboardHooks.install(p.classLoader);
            return;
        }
        if (OhoHooks.PACKAGE.equals(p.packageName)
                && p.packageName.equals(p.processName)) {
            OhoHooks.install(p.classLoader);
            return;
        }
        if (io.github.igorcv88.oneuiliquidglass.hooks.ConnectivityDialogGlass.admits(p.packageName, p.processName)) {
            io.github.igorcv88.oneuiliquidglass.hooks.ConnectivityDialogGlass.install(p.classLoader);
            if ("com.android.settings".equals(p.packageName) && p.packageName.equals(p.processName)) {
                SettingsHooks.install(p.classLoader);
            }
            return;
        }
        if ("com.android.settings".equals(p.packageName) && p.packageName.equals(p.processName)) {
            SettingsHooks.install(p.classLoader);
            return;
        }
        if (io.github.igorcv88.oneuiliquidglass.diagnostics.InstallerDialogProbe.admits(p.packageName, p.processName)) {
            io.github.igorcv88.oneuiliquidglass.diagnostics.InstallerDialogProbe.install(p.classLoader);
            return;
        }
        if (io.github.igorcv88.oneuiliquidglass.diagnostics.installerx.IxProbe.admits(p.packageName, p.processName)) {
            // InstallerX only. Glass and diagnostics are opt-in at process start.
            io.github.igorcv88.oneuiliquidglass.diagnostics.installerx.IxProbe.install(p.classLoader, p.packageName, p.appInfo);
            return;
        }
        if (io.github.igorcv88.oneuiliquidglass.hooks.FilesInstallVeil.admits(p.packageName, p.processName)) {
            // Files by Google: its install progress windows go invisible while an installer is shown.
            io.github.igorcv88.oneuiliquidglass.hooks.FilesInstallVeil.install(p.classLoader);
            return;
        }
        if (io.github.igorcv88.oneuiliquidglass.hooks.QuickToolsHooks.admits(p.packageName, p.processName)) {
            io.github.igorcv88.oneuiliquidglass.hooks.QuickToolsHooks.install(p.classLoader);
            return;
        }
        if (io.github.igorcv88.oneuiliquidglass.clock.DepthProducer.PACKAGE.equals(p.packageName)
                && p.packageName.equals(p.processName)) {
            // Depth effect: subject segmentation runs where Samsung's ObjectCapture SDK lives.
            io.github.igorcv88.oneuiliquidglass.clock.DepthProducer.install(p.classLoader);
            // Lock-screen editor: the clock views Dressroom loads from the AOD plugin.
            ClockHooks.installEditor(p.classLoader);
            // Round 17: the editor's own stretch pipeline follows the Depth layout too.
            ClockHooks.installEditorStretch(p.classLoader);
            return;
        }
        if (!"com.android.systemui".equals(p.packageName) || !"com.android.systemui".equals(p.processName)) return;
        synchronized (SystemUIEntry.class) { if (installed) return; installed = true; }
        try {
            Probe.firmware();
            io.github.igorcv88.oneuiliquidglass.diagnostics.ModuleIdentity.report(p.processName, Config.PACKAGE);
            XSharedPreferences prefs = new XSharedPreferences(Config.PACKAGE, Config.PREFS);
            prefs.reload();
            boolean readable = prefs.getFile().canRead();
            boolean enabled = prefs.getBoolean(Config.KEY_ENABLED, false);
            Probe.log("CONFIG", "enabled=" + enabled + " readable=" + readable);
            // Unreadable file: the value is fetched from ConfigProvider once SystemUI has a Context.
            // InstallerX dialog: SystemUI answers its luminance requests (numbers only).
            io.github.igorcv88.oneuiliquidglass.hooks.IxBackdropRelay.install();
            new HeadsUpHooks(p.classLoader, readable ? Boolean.valueOf(enabled) : null).install();
            ClockHooks.install(p.classLoader);
            // R17b: lock-screen notification stack position (SystemUI's own classes, not the AOD plugin).
            io.github.igorcv88.oneuiliquidglass.clock.NotificationAnchor.install(p.classLoader);
            io.github.igorcv88.oneuiliquidglass.clock.LockLayout.install(p.classLoader);
            VolumeHooks.install(p.classLoader);
            DialogHooks.install(p.classLoader);
            ActionChipHooks.install(p.classLoader);
            RippleHooks.install(p.classLoader);
        } catch (RuntimeException | LinkageError e) { Probe.error("INSTALL_FAILED", e); }
    }
}
