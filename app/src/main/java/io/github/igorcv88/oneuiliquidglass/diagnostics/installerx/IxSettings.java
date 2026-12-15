package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.content.Context;
import android.database.Cursor;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;

/**
 * The module's InstallerX switch as InstallerX's own process sees it: LSPosed's redirected
 * preferences first (no IPC, readable before the app has a Context), else the module's provider,
 * whose InstallerX URI answers only these two packages and only these two values.
 */
final class IxSettings {
    final boolean readable, master, flag;
    /** Re-reads the preferences when the file changed; null when the value cannot be re-read cheaply. */
    final java.util.function.BooleanSupplier live;

    private IxSettings(boolean readable, boolean master, boolean flag, java.util.function.BooleanSupplier live) {
        this.readable = readable;
        this.master = master;
        this.flag = flag;
        this.live = live;
    }

    static IxSettings of(boolean master, boolean flag) { return new IxSettings(true, master, flag, null); }
    static IxSettings unreadable() { return new IxSettings(false, false, false, null); }

    /** Glass needs both the module's master switch and the InstallerX opt-in. */
    boolean on() { return readable && master && flag; }

    static boolean defaultFlag() { return ProductFlags.defaultEnabled(ProductFlags.INSTALLERX); }

    static IxSettings fromLsposed() {
        try {
            de.robv.android.xposed.XSharedPreferences prefs =
                    new de.robv.android.xposed.XSharedPreferences(Config.PACKAGE, Config.PREFS);
            prefs.reload();
            java.io.File file = prefs.getFile();
            if (file == null || !file.canRead()) return unreadable();
            boolean master = prefs.getBoolean(Config.KEY_ENABLED, false);
            boolean flag = prefs.getBoolean(ProductFlags.INSTALLERX, defaultFlag());
            return new IxSettings(true, master, flag, () -> {
                try {
                    if (prefs.hasFileChanged()) prefs.reload();
                    return prefs.getBoolean(Config.KEY_ENABLED, false)
                            && prefs.getBoolean(ProductFlags.INSTALLERX, defaultFlag());
                } catch (RuntimeException e) {
                    return true; // unreadable now: keep what was decided at start
                }
            });
        } catch (RuntimeException | LinkageError e) {
            return unreadable();
        }
    }

    static IxSettings fromProvider(Context context) {
        try (Cursor c = context.getContentResolver().query(Config.INSTALLERX_CONFIG, null, null, null, null)) {
            if (c == null || !c.moveToFirst() || c.getColumnCount() < 2) return unreadable();
            return of(c.getInt(0) == 1, c.getInt(1) == 1);
        } catch (RuntimeException e) {
            return unreadable();
        }
    }
}
