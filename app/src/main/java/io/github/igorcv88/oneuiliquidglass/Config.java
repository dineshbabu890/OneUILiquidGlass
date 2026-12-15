package io.github.igorcv88.oneuiliquidglass;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

/** Module configuration shared by the app UI and the config provider SystemUI queries. */
public final class Config {
    private Config() {}
    public static final String PACKAGE = "io.github.igorcv88.oneuiliquidglass";
    public static final String AUTHORITY = PACKAGE + ".config";
    public static final String QUICK_TOOLS_PACKAGE = "com.samsung.android.sidegesturepad";
    public static final android.net.Uri QUICK_TOOLS_CONFIG =
            android.net.Uri.parse("content://" + AUTHORITY + "/v1/quick-tools");
    public static final String INSTALLER_PACKAGE = "com.google.android.packageinstaller";
    public static final android.net.Uri INSTALLER_CONFIG =
            android.net.Uri.parse("content://" + AUTHORITY + "/v1/installer");
    /** InstallerX Revived (release and its .test build): master switch and its own opt-in only. */
    public static final android.net.Uri INSTALLERX_CONFIG =
            android.net.Uri.parse("content://" + AUTHORITY + "/v1/installerx");
    public static final String SETTINGS_PACKAGE = "com.android.settings";
    public static final android.net.Uri CONNECTIVITY_CONFIG =
            android.net.Uri.parse("content://" + AUTHORITY + "/v1/connectivity");
    public static final String PREFS = "glass";
    public static final String KEY_ENABLED = "enabled";

    /** True when LSPosed redirected the preferences so SystemUI can read them via XSharedPreferences. */
    public static boolean lsposedPrefs;

    /**
     * LSPosed (xposedsharedprefs) only redirects MODE_WORLD_READABLE files to a SystemUI-readable
     * location; without its hook the framework throws SecurityException and the file stays private.
     * SystemUI then reads the value through {@link ConfigProvider} instead.
     */
    @SuppressWarnings("deprecation")
    @SuppressLint("WorldReadableFiles")
    public static SharedPreferences open(Context context) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_WORLD_READABLE);
            lsposedPrefs = true;
            return prefs;
        } catch (SecurityException e) {
            lsposedPrefs = false;
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        }
    }
}
