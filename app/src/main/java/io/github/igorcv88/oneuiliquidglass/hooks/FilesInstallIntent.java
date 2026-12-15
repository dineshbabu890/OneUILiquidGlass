package io.github.igorcv88.oneuiliquidglass.hooks;

import java.util.Locale;

/** Which activity starts of Files by Google hand a package archive to an installer (FilesInstallVeil). */
final class FilesInstallIntent {
    private FilesInstallIntent() {}

    static final String APK_TYPE = "application/vnd.android.package-archive";

    /** An intent that hands a package archive to an installer. */
    static boolean matches(String action, String type, String path) {
        if (action == null) return false;
        boolean install = "android.intent.action.INSTALL_PACKAGE".equals(action);
        boolean view = "android.intent.action.VIEW".equals(action);
        if (!install && !view) return false;
        if (install) return true;
        if (type != null && type.toLowerCase(Locale.ROOT).startsWith(APK_TYPE)) return true;
        String p = path == null ? "" : path.toLowerCase(Locale.ROOT);
        return p.endsWith(".apk") || p.endsWith(".apks") || p.endsWith(".xapk") || p.endsWith(".apkm");
    }
}
