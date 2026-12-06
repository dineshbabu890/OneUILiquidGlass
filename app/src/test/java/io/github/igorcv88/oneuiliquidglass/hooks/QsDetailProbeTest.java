package io.github.igorcv88.oneuiliquidglass.hooks;

import io.github.igorcv88.oneuiliquidglass.diagnostics.InstallerDialogProbe;
import org.junit.Test;
import static org.junit.Assert.*;

public class QsDetailProbeTest {
    @Test public void largeBackgroundsIncludeObservedDetailGeometry() {
        assertTrue(QsDetailProbe.large(1312, 1372, 1440));
        assertTrue(QsDetailProbe.large(660, 290, 1440));
        assertTrue(QsDetailProbe.large(1312, 1372, 1320));
        assertFalse(QsDetailProbe.large(1206, 168, 1440));
        assertFalse(QsDetailProbe.large(200, 1372, 1440));
        assertFalse(QsDetailProbe.large(1312, 1372, 0));
    }
    @Test public void installerProbeOnlyAdmitsVerifiedMainProcess() {
        String p = "com.google.android.packageinstaller";
        assertTrue(InstallerDialogProbe.admits(p, p));
        assertFalse(InstallerDialogProbe.admits(p, p + ":remote"));
        assertFalse(InstallerDialogProbe.admits("com.android.systemui", "com.android.systemui"));
        assertFalse(InstallerDialogProbe.admits("com.android.packageinstaller", "com.android.packageinstaller"));
        assertFalse(InstallerDialogProbe.admits(null, null));
    }
}
