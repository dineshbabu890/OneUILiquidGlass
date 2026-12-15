package io.github.igorcv88.oneuiliquidglass;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;

import io.github.igorcv88.oneuiliquidglass.config.*;

import java.util.Map;

/** Read-only protocol. root URI is the legacy enabled column; /v1/snapshot is key/value. */
public final class ConfigProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    /** Samsung's wallpaper/clock editor (Dressroom), the only reader besides SystemUI and the app. */
    static final String EDITOR_PACKAGE = "com.samsung.android.app.dressroom";

    /**
     * Round 13: the editor process (its own UID) was refused, so the clock hooks there ran with no
     * configuration (every flag off): no glass in the preview and Samsung's subject-avoiding stretch
     * measured with Depth on. Only a system-image Dressroom may read, only the snapshot, and only the
     * clock's keys ({@link #editorKey}); calls, files and every other key stay SystemUI/app-only.
     */
    private boolean editorCaller() {
        int uid = Binder.getCallingUid();
        try {
            android.content.pm.PackageManager pm = getContext().getPackageManager();
            String[] names = pm.getPackagesForUid(uid);
            if (names == null || !java.util.Arrays.asList(names).contains(EDITOR_PACKAGE)) return false;
            android.content.pm.ApplicationInfo info = pm.getApplicationInfo(EDITOR_PACKAGE, 0);
            return info.uid == uid && (info.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException e) {
            return false;
        }
    }

    /** Keys the editor may read: the master switch, the snapshot header, clock flags and parameters. */
    static boolean editorKey(String key) {
        return "schemaVersion".equals(key) || "generation".equals(key) || "enabled".equals(key)
                || key.startsWith("surface.clock.") && ProductFlags.known(key)
                || ClockSettings.known(key);
    }

    static boolean systemPackageAllowed(
            android.content.pm.PackageManager pm,
            int uid,
            String callingPackage,
            String expectedPackage) {
        if (pm == null || expectedPackage == null) return false;
        if (callingPackage != null && !expectedPackage.equals(callingPackage)) return false;
        try {
            String[] packages = pm.getPackagesForUid(uid);
            if (packages == null || !java.util.Arrays.asList(packages).contains(expectedPackage))
                return false;
            android.content.pm.ApplicationInfo info = pm.getApplicationInfo(expectedPackage, 0);
            return info.uid == uid
                    && (info.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException e) {
            return false;
        }
    }

    private boolean systemPackageCaller(String expectedPackage) {
        return systemPackageAllowed(
                getContext().getPackageManager(),
                Binder.getCallingUid(),
                getCallingPackage(),
                expectedPackage);
    }

    /** A saved InstallerX dialog value, validated against its registry domain; null when unset or invalid. */
    private static String look(android.content.SharedPreferences prefs, String key) {
        String value = prefs.getString(io.github.igorcv88.oneuiliquidglass.config.ConfigRepository.PREFIX + key, null);
        io.github.igorcv88.oneuiliquidglass.config.SettingSpec spec =
                io.github.igorcv88.oneuiliquidglass.config.SettingsRegistry.get(key);
        if (value == null || spec == null) return null;
        try {
            return spec.validate(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private boolean isolatedCaller(String expectedPackage) {
        int uid = Binder.getCallingUid();
        try {
            android.content.pm.PackageManager pm = getContext().getPackageManager();
            String[] packages = pm.getPackagesForUid(uid);
            return expectedPackage.equals(getCallingPackage())
                    && packages != null && packages.length == 1
                    && expectedPackage.equals(packages[0])
                    && pm.getPackageUid(expectedPackage, 0) == uid;
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException e) {
            return false;
        }
    }

    private void authorize() {
        int uid = Binder.getCallingUid();
        if (uid == android.os.Process.myUid()) return;
        try {
            int expected =
                    getContext().getPackageManager().getPackageUid("com.android.systemui", 0);
            String[] names = getContext().getPackageManager().getPackagesForUid(uid);
            if (uid == expected
                    && names != null
                    && java.util.Arrays.asList(names).contains("com.android.systemui")) return;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
        }
        throw new SecurityException("Config is restricted to SystemUI and the app UID");
    }

    /** SystemUI may only report a package identifier, never message or sender details. */
    @Override public Bundle call(String method, String arg, Bundle extras) {
        authorize();
        if (!"reportMissingNotificationIcon".equals(method) || extras != null
                || !NotificationIconStore.validPackage(arg))
            throw new IllegalArgumentException("Unsupported call");
        NotificationIconStore.recordMissing(getContext(), arg);
        return Bundle.EMPTY;
    }

    /** Bounded PNGs imported explicitly by the user; never exposes the app's other files. */
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws java.io.FileNotFoundException {
        authorize();
        if (!"r".equals(mode) || !Config.AUTHORITY.equals(uri.getAuthority())
                || uri.getQuery() != null || uri.getFragment() != null
                || uri.getPathSegments().size() != 2
                || !NotificationIconStore.SEGMENT.equals(uri.getPathSegments().get(0)))
            throw new java.io.FileNotFoundException("Unsupported icon URI");
        String pkg = uri.getPathSegments().get(1);
        if (!NotificationIconStore.validPackage(pkg)) throw new java.io.FileNotFoundException("Invalid package");
        return ParcelFileDescriptor.open(NotificationIconStore.file(getContext(), pkg), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(
            Uri uri, String[] projection, String selection, String[] args, String sort) {
        if (Config.CONNECTIVITY_CONFIG.equals(uri)) {
            if (!systemPackageCaller(Config.SETTINGS_PACKAGE))
                throw new SecurityException("Connectivity surface config is restricted");
            if (projection != null || selection != null || args != null || sort != null
                    || uri.getQuery() != null || uri.getFragment() != null)
                throw new IllegalArgumentException("Unsupported connectivity query");
            android.content.SharedPreferences prefs = Config.open(getContext());
            MatrixCursor cursor = new MatrixCursor(
                    new String[] {Config.KEY_ENABLED, ProductFlags.QUICK_SETTINGS});
            cursor.addRow(new Object[] {
                    prefs.getBoolean(Config.KEY_ENABLED, false) ? 1 : 0,
                    prefs.getBoolean(
                            ProductFlags.QUICK_SETTINGS,
                            ProductFlags.defaultEnabled(ProductFlags.QUICK_SETTINGS)) ? 1 : 0
            });
            return cursor;
        }
        if (Config.INSTALLERX_CONFIG.equals(uri)) {
            if (!isolatedCaller(io.github.igorcv88.oneuiliquidglass.diagnostics.installerx.IxProbe.PACKAGE)
                    && !isolatedCaller(io.github.igorcv88.oneuiliquidglass.diagnostics.installerx.IxProbe.TEST_PACKAGE))
                throw new SecurityException("InstallerX config is restricted");
            if (projection != null || selection != null || args != null || sort != null
                    || uri.getQuery() != null || uri.getFragment() != null)
                throw new IllegalArgumentException("Unsupported InstallerX query");
            android.content.SharedPreferences prefs = Config.open(getContext());
            // The two switches, then the dialog's live values (IxSettings.LOOK_KEYS; null when unset).
            MatrixCursor cursor = new MatrixCursor(new String[] {Config.KEY_ENABLED, ProductFlags.INSTALLERX,
                    "ix.dim", "ix.tint", "ix.blur", "ix.outblur"});
            cursor.addRow(new Object[] {
                    prefs.getBoolean(Config.KEY_ENABLED, false) ? 1 : 0,
                    prefs.getBoolean(ProductFlags.INSTALLERX, ProductFlags.defaultEnabled(ProductFlags.INSTALLERX)) ? 1 : 0,
                    look(prefs, "ix.dim"), look(prefs, "ix.tint"), look(prefs, "ix.blur"), look(prefs, "ix.outblur")
            });
            return cursor;
        }
        boolean installer = Config.INSTALLER_CONFIG.equals(uri);
        if (installer || Config.QUICK_TOOLS_CONFIG.equals(uri)) {
            if (!isolatedCaller(installer ? Config.INSTALLER_PACKAGE : Config.QUICK_TOOLS_PACKAGE))
                throw new SecurityException("Isolated surface config is restricted");
            if (projection != null || selection != null || args != null || sort != null)
                throw new IllegalArgumentException("Unsupported Quick Tools query");
            MatrixCursor cursor = new MatrixCursor(new String[] {Config.KEY_ENABLED});
            cursor.addRow(new Object[] {
                    Config.open(getContext()).getBoolean(Config.KEY_ENABLED, false) ? 1 : 0
            });
            return cursor;
        }
        boolean editor = false;
        try {
            authorize();
        } catch (SecurityException refused) {
            if (!ConfigRepository.SNAPSHOT.equals(uri) || !editorCaller()) throw refused;
            editor = true;
        }
        if (!Config.AUTHORITY.equals(uri.getAuthority())
                || uri.getQuery() != null
                || uri.getFragment() != null
                || selection != null
                || args != null
                || sort != null) throw new IllegalArgumentException("Unsupported query");
        ConfigRepository repo = new ConfigRepository(getContext());
        if (uri.getPath() == null || uri.getPath().isEmpty() || uri.getPath().equals("/")) {
            if (projection != null
                    && !java.util.Arrays.equals(projection, new String[] {Config.KEY_ENABLED}))
                throw new IllegalArgumentException("projection");
            MatrixCursor c = new MatrixCursor(new String[] {Config.KEY_ENABLED});
            c.addRow(
                    new Object[] {
                        repo.preferences().getBoolean(Config.KEY_ENABLED, false) ? 1 : 0
                    });
            return c;
        }
        if (!uri.equals(ConfigRepository.SNAPSHOT)
                || projection != null
                        && !java.util.Arrays.equals(projection, new String[] {"key", "value"}))
            throw new IllegalArgumentException("Unsupported URI/projection");
        ConfigRepository.Snapshot snapshot = repo.snapshotValues();
        MatrixCursor c = new MatrixCursor(new String[] {"key", "value"});
        c.addRow(new Object[] {"schemaVersion", "1"});
        c.addRow(new Object[] {"generation", Long.toString(snapshot.generation)});
        c.addRow(new Object[] {"enabled", snapshot.enabled ? "1" : "0"});
        for (Map.Entry<String, String> e : snapshot.overrides.entrySet()) {
            if (editor && !editorKey(e.getKey())) continue;
            SettingSpec s = SettingsRegistry.get(e.getKey());
            if (s == null || s.applyMode == SettingSpec.ApplyMode.LIVE && !s.helperOwned())
                c.addRow(new Object[] {e.getKey(), e.getValue()});
        }
        return c;
    }

    @Override
    public String getType(Uri uri) {
        authorize();
        return "vnd.android.cursor.dir/vnd.oulg.config";
    }

    @Override
    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException("Read only");
    }

    @Override
    public int delete(Uri u, String s, String[] a) {
        throw new UnsupportedOperationException("Read only");
    }

    @Override
    public int update(Uri u, ContentValues v, String s, String[] a) {
        throw new UnsupportedOperationException("Read only");
    }
}
