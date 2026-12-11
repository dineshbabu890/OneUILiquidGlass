package io.github.igorcv88.oneuiliquidglass.hooks;

import org.junit.Test;
import static org.junit.Assert.*;

public class QsSliderOriginTest {
    @Test public void onlyUnambiguousSamsungCallerDeterminesRole() {
        assertEquals("brightness",QsSliderOrigin.identify(stack("com.android.systemui.BrightnessSliderKt")));
        assertEquals("volume",QsSliderOrigin.identify(stack("com.samsung.systemui.VolumeSliderKt")));
        assertEquals("unknown",QsSliderOrigin.identify(stack("com.android.systemui.GenericBar")));
        assertEquals("unknown",QsSliderOrigin.identify(new StackTraceElement[] {
                new StackTraceElement("com.samsung.BrightnessBar","render","a",12),
                new StackTraceElement("com.samsung.VolumeBar","render","b",15)
        }));
    }
    @Test public void onlyVerifiedGridBrightnessSuppressesOtherCapsules() {
        assertFalse(QsSliderOrigin.suppress(QsSliderOrigin.VOLUME));
        assertTrue(QsSliderOrigin.suppress(QsSliderOrigin.BRIGHTNESS));
        assertFalse("ambiguous/unknown slider origin must never suppress detail or grid capsules",
                QsSliderOrigin.suppress(QsSliderOrigin.UNKNOWN));
    }
    @Test public void originOnlyContainsMethodAndClassNames() {
        String hint=QsSliderOrigin.stackHint(stack("com.android.systemui.BrightnessSliderKt"));
        assertTrue(hint.contains("BrightnessSliderKt#compose"));
    }
    @Test public void dzifBarCallbacksIdentifyRoleEvenWhenR8ErasesOwnerFromStack() {
        String prefix="com.android.systemui.samsung.quicksetting.ui.tiles.";
        assertEquals(QsSliderOrigin.BRIGHTNESS, QsSliderOrigin.identifyClassNames(java.util.Arrays.asList(
                "androidx.compose.ui.Modifier", prefix+"IconProgressBarKt$$ExternalSyntheticLambda9",
                prefix+"BrightBarKt$$ExternalSyntheticLambda1")));
        assertEquals(QsSliderOrigin.VOLUME, QsSliderOrigin.identifyClassNames(java.util.Arrays.asList(
                prefix+"IconProgressBarKt$$ExternalSyntheticLambda9",prefix+"VolumeBarKt$$ExternalSyntheticLambda12")));
        assertEquals(QsSliderOrigin.UNKNOWN, QsSliderOrigin.identifyClassNames(java.util.Arrays.asList(
                prefix+"IconProgressBarKt$$ExternalSyntheticLambda9")));
        assertEquals(QsSliderOrigin.UNKNOWN, QsSliderOrigin.identifyClassNames(java.util.Arrays.asList(
                prefix+"BrightBarKt$$ExternalSyntheticLambda1",prefix+"VolumeBarKt$$ExternalSyntheticLambda12")));
    }
    @Test public void detailSlidersIdentifyAsDetailRolesAndNeverSuppressDetailContainers() {
        String tiles = "com.android.systemui.samsung.quicksetting.ui.tiles.";
        String details = "com.android.systemui.samsung.quicksetting.ui.details.";
        assertEquals(QsSliderOrigin.BRIGHTNESS_DETAIL,
                QsSliderOrigin.identify(stack(details + "SecBrightnessDetailSceneKt")));
        assertEquals(QsSliderOrigin.VOLUME_DETAIL,
                QsSliderOrigin.identify(stack(details + "soundcraft.SoundCraftMainKt")));
        assertEquals(QsSliderOrigin.DETAIL,
                QsSliderOrigin.identify(stack(details + "GenericDetailSceneKt")));
        assertEquals(QsSliderOrigin.BRIGHTNESS_DETAIL, QsSliderOrigin.identifyClassNames(java.util.Arrays.asList(
                tiles + "IconProgressBarKt$$ExternalSyntheticLambda9",
                details + "SecBrightnessDetailSceneKt$$ExternalSyntheticLambda2")));
        assertEquals(QsSliderOrigin.VOLUME_DETAIL, QsSliderOrigin.identifyClassNames(java.util.Arrays.asList(
                tiles + "IconProgressBarKt$$ExternalSyntheticLambda9",
                details + "soundcraft.SoundCraftMainKt$$ExternalSyntheticLambda4")));
        assertFalse(QsSliderOrigin.suppress(QsSliderOrigin.BRIGHTNESS_DETAIL));
        assertFalse(QsSliderOrigin.suppress(QsSliderOrigin.VOLUME_DETAIL));
        assertFalse(QsSliderOrigin.suppress(QsSliderOrigin.DETAIL));
    }
    private static StackTraceElement[] stack(String clazz) {
        return new StackTraceElement[]{new StackTraceElement(clazz,"compose","Firmware.java",14)};
    }
}
