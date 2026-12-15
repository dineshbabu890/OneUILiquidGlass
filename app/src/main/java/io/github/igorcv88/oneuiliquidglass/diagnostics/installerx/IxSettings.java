package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.content.Context;
import android.database.Cursor;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.config.ConfigRepository;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;

/**
 * The module's InstallerX switch and dialog settings as InstallerX's own process sees them: LSPosed's
 * redirected preferences first (no IPC, readable before the app has a Context, re-read when the file
 * changes), else the module's provider, whose InstallerX URI answers only these two packages and only
 * the two switches and the dialog's live values ({@link #LOOK_KEYS}): the switches are read once at
 * start, the values again before each dialog ({@link #refresh}).
 */
final class IxSettings {
    final boolean readable, master, flag;
    /** Re-reads the preferences when the file changed; null when the value cannot be re-read cheaply. */
    final java.util.function.BooleanSupplier live;
    /** The dialog's saved values by key (IxLook); null when unset. */
    final java.util.function.Function<String, String> values;
    /** Re-reads {@link #values} (provider only; LSPosed's values are live already). */
    final Runnable refresh;
    /** The live dialog settings this process may read, in the provider's column order after the switches. */
    static final String[] LOOK_KEYS = {IxLook.DIM, IxLook.TINT, IxLook.BLUR, IxLook.OUT_BLUR};

    private IxSettings(boolean readable, boolean master, boolean flag, java.util.function.BooleanSupplier live,
            java.util.function.Function<String, String> values) {
        this(readable, master, flag, live, values, null);
    }

    private IxSettings(boolean readable, boolean master, boolean flag, java.util.function.BooleanSupplier live,
            java.util.function.Function<String, String> values, Runnable refresh) {
        this.refresh = refresh;
        this.readable = readable;
        this.master = master;
        this.flag = flag;
        this.live = live;
        this.values = values == null ? k -> null : values;
    }

    static IxSettings of(boolean master, boolean flag) { return new IxSettings(true, master, flag, null, null); }
    static IxSettings unreadable() { return new IxSettings(false, false, false, null, null); }

    static boolean lookKey(String key) {
        for (String k : LOOK_KEYS) if (k.equals(key)) return true;
        return false;
    }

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
            }, key -> {
                if (!lookKey(key)) return null;
                try {
                    if (prefs.hasFileChanged()) prefs.reload();
                    return prefs.getString(ConfigRepository.PREFIX + key, null);
                } catch (RuntimeException e) {
                    return null;
                }
            });
        } catch (RuntimeException | LinkageError e) {
            return unreadable();
        }
    }

    static IxSettings fromProvider(Context context) {
        try (Cursor c = context.getContentResolver().query(Config.INSTALLERX_CONFIG, null, null, null, null)) {
            if (c == null || !c.moveToFirst() || c.getColumnCount() < 2) return unreadable();
            java.util.Map<String, String> look = new java.util.concurrent.ConcurrentHashMap<>();
            read(c, look);
            Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            Runnable refresh = () -> {
                try (Cursor r = app.getContentResolver().query(Config.INSTALLERX_CONFIG, null, null, null, null)) {
                    if (r != null && r.moveToFirst()) read(r, look);
                }
            };
            return new IxSettings(true, c.getInt(0) == 1, c.getInt(1) == 1, null, look::get, refresh);
        } catch (RuntimeException e) {
            return unreadable();
        }
    }

    private static void read(Cursor c, java.util.Map<String, String> look) {
        for (int i = 0; i < LOOK_KEYS.length; i++) {
            if (2 + i < c.getColumnCount() && !c.isNull(2 + i)) look.put(LOOK_KEYS[i], c.getString(2 + i));
            else look.remove(LOOK_KEYS[i]);
        }
    }

    /** Hands the dialog values to IxLook, with where they came from. */
    void wireLook(String via) {
        IxLook.settings = values;
        IxLook.refresh = refresh;
        IxLook.source = readable ? via : "none";
    }
}
