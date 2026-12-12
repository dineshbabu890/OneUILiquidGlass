package io.github.igorcv88.oneuiliquidglass;

/** Test access to the provider's package-private scope rule. */
public final class ConfigProviderAccess {
    public static boolean editorKey(String key) {
        return ConfigProvider.editorKey(key);
    }

    public static boolean systemPackageAllowed(
            android.content.pm.PackageManager pm,
            int uid,
            String callingPackage,
            String expectedPackage) {
        return ConfigProvider.systemPackageAllowed(pm, uid, callingPackage, expectedPackage);
    }

    private ConfigProviderAccess() {}
}
