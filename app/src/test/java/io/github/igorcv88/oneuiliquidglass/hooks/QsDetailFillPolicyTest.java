package io.github.igorcv88.oneuiliquidglass.hooks;

import io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass;
import org.junit.Test;
import static org.junit.Assert.*;

public class QsDetailFillPolicyTest {
    private static final long NATIVE = QuickSettingsGlass.color(0x3d20314b);
    private static final String ROUND = QsDetailFillPolicy.SHAPE;
    private static StackTraceElement frame(String owner, String method) {
        return new StackTraceElement(owner, method, null, -1);
    }
    @Test public void onlyVerifiedSolidTranslucentRoundedPaintIsEligible() {
        assertTrue(QsDetailFillPolicy.candidate(NATIVE, null, 1f, ROUND));
        assertTrue(QsDetailFillPolicy.candidate(QuickSettingsGlass.color(0x3dffeedd), null, 1f, ROUND));
        assertFalse(QsDetailFillPolicy.candidate(NATIVE, new Object(), 1f, ROUND));
        assertFalse(QsDetailFillPolicy.candidate(NATIVE, null, .5f, ROUND));
        assertFalse(QsDetailFillPolicy.candidate(NATIVE, null, 1f, "RectangleShape"));
        assertFalse(QsDetailFillPolicy.candidate(QuickSettingsGlass.color(0xff20314b), null, 1f, ROUND));
        assertFalse(QsDetailFillPolicy.candidate(QuickSettingsGlass.color(0x0020314b), null, 1f, ROUND));
        assertFalse(QsDetailFillPolicy.candidate(NATIVE | 1L, null, 1f, ROUND));
        assertEquals(0, QuickSettingsGlass.argb(QsDetailFillPolicy.clearFill()) >>> 24);
    }
    @Test public void exactDirectOwnerOnlyNotNestedTilesOrOtherDetails() {
        StackTraceElement target = frame(QsDetailFillPolicy.OWNER, QsDetailFillPolicy.METHOD);
        StackTraceElement ctor = frame("androidx.compose.foundation.BackgroundElement", "<init>");
        StackTraceElement nested = frame("com.android.systemui.samsung.quicksetting.ui.common.uielement.BoxWithOutlineKt", "BoxWithOutline-8QY48No");
        assertTrue(QsDetailFillPolicy.directOwner(new StackTraceElement[]{ctor, target}));
        assertFalse(QsDetailFillPolicy.directOwner(new StackTraceElement[]{ctor, nested, target}));
        assertFalse(QsDetailFillPolicy.directOwner(new StackTraceElement[]{ctor, frame(QsDetailFillPolicy.OWNER, "OtherMethod")}));
        assertFalse(QsDetailFillPolicy.directOwner(new StackTraceElement[]{ctor}));
    }
    @Test public void nullableInkDoesNotUnboxNativeSentinel() {
        assertNull(QsDetailFillPolicy.headerInk(null, Float.NaN));
        assertEquals(Float.valueOf(.3f), QsDetailFillPolicy.headerInk(.3f, Float.NaN));
        assertEquals(Float.valueOf(0f), QsDetailFillPolicy.headerInk(null, 0f));
        assertEquals(Float.valueOf(1f), QsDetailFillPolicy.headerInk(.3f, 1f));
    }
}
