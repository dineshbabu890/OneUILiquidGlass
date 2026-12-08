package io.github.igorcv88.oneuiliquidglass.hooks;

import org.junit.Test;
import static org.junit.Assert.*;

public class QsDetailGeometryTest {
    @Test public void matchesRecordedInsetButRejectsAdjacentTile() {
        assertTrue(QsComposeGeometry.alignedInset(4f, 4f, 4));
        assertFalse(QsComposeGeometry.alignedInset(4f, 238f, 4));
        assertFalse(QsComposeGeometry.alignedInset(Float.NaN, 4f, 4));
        assertTrue(QsComposeGeometry.aligned(0, 0, 1320, 1260, 1320, 1260));
        assertFalse(QsComposeGeometry.aligned(0, 0, 1320, 1380, 1320, 1260));
    }

    @Test public void admitsSceneFacadeWithoutDependingOnLambdaNumber() {
        String pkg = "com.android.systemui.samsung.quicksetting.ui.details.";
        assertEquals("brightness-detail", QsDetailOwner.outerOwner(new StackTraceElement[]{
                frame(pkg + "SecBrightnessDetailSceneKt$$ExternalSyntheticLambda55")}));
        assertEquals("sound-detail", QsDetailOwner.outerOwner(new StackTraceElement[]{
                frame(pkg + "soundcraft.SoundCraftMainKt")}));
        assertNull(QsDetailOwner.outerOwner(new StackTraceElement[]{
                frame("com.android.systemui.samsung.quicksetting.ui.tiles.BidirectionalBarKt"),
                frame(pkg + "SecBrightnessDetailSceneKt")}));
    }

    @Test public void installerLimitsTheMaterialToVerifiedFlows() {
        String pkg = "com.android.packageinstaller.v2.ui.fragments.";
        assertTrue(InstallerDialogGlass.ownsFlow(pkg + "InstallationFragment"));
        assertTrue(InstallerDialogGlass.ownsFlow(pkg + "UninstallationFragment"));
        assertFalse(InstallerDialogGlass.ownsFlow(pkg + "UnarchiveFragment"));
        assertFalse(InstallerDialogGlass.ownsFlow("unknown"));
    }

    private static StackTraceElement frame(String owner) {
        return new StackTraceElement(owner, "invoke", null, -1);
    }
}
