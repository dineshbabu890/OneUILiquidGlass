package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FilesInstallIntentTest {
    @Test public void installHandOffs() {
        assertTrue(FilesInstallIntent.matches("android.intent.action.INSTALL_PACKAGE", null, null));
        assertTrue(FilesInstallIntent.matches("android.intent.action.VIEW", "application/vnd.android.package-archive", null));
        assertTrue(FilesInstallIntent.matches("android.intent.action.VIEW", null, "/storage/emulated/0/Download/app.APK"));
        assertTrue(FilesInstallIntent.matches("android.intent.action.VIEW", null, "/x/app.apks"));
    }

    @Test public void otherStartsAreNot() {
        assertFalse(FilesInstallIntent.matches(null, null, null));
        assertFalse(FilesInstallIntent.matches("android.intent.action.VIEW", "image/png", "/x/a.png"));
        assertFalse(FilesInstallIntent.matches("android.intent.action.SEND", "application/vnd.android.package-archive", "/x/a.apk"));
    }
}
