package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The probe enters the release and the test build of InstallerX Revived, main process only. */
public class IxProbeAdmissionTest {
    private static final String RELEASE = "com.rosan.installer.x.revived";
    private static final String TEST = "com.rosan.installer.x.revived.test";

    @Test public void admitsReleaseBuildInItsMainProcess() {
        assertTrue(IxProbe.admits(RELEASE, RELEASE));
    }

    @Test public void admitsTestBuildInItsMainProcess() {
        assertTrue(IxProbe.admits(TEST, TEST));
    }

    @Test public void rejectsSecondaryProcesses() {
        assertFalse(IxProbe.admits(RELEASE, RELEASE + ":privileged"));
        assertFalse(IxProbe.admits(TEST, TEST + ":privileged"));
    }

    @Test public void rejectsCrossedPackageAndProcess() {
        assertFalse(IxProbe.admits(RELEASE, TEST));
        assertFalse(IxProbe.admits(TEST, RELEASE));
    }

    @Test public void rejectsOtherPackages() {
        assertFalse(IxProbe.admits("com.rosan.installer.x", "com.rosan.installer.x"));
        assertFalse(IxProbe.admits("com.rosan.installer.x.revived.debug", "com.rosan.installer.x.revived.debug"));
        assertFalse(IxProbe.admits("com.google.android.packageinstaller", "com.google.android.packageinstaller"));
        assertFalse(IxProbe.admits(null, null));
        assertFalse(IxProbe.admits(RELEASE, null));
    }

    @Test public void constantsMatchTheTwoBuilds() {
        assertTrue(RELEASE.equals(IxProbe.PACKAGE));
        assertTrue(TEST.equals(IxProbe.TEST_PACKAGE));
    }
}
