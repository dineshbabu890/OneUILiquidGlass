package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class LockShortcutBlurTest {
    private static final String OWNER = "com.android.systemui.statusbar.KeyguardSecAffordanceView";
    private static final String PKG = "com.android.systemui";

    @Test public void targetsBothSlotsRegardlessOfShortcutIcon() {
        assertTrue(LockShortcutBlur.target(OWNER, PKG, "start_button"));
        assertTrue(LockShortcutBlur.target(OWNER, PKG, "end_button"));
    }

    @Test public void leavesOtherViewsAndResourcesAlone() {
        assertFalse(LockShortcutBlur.target("android.view.View", PKG, "start_button"));
        assertFalse(LockShortcutBlur.target(OWNER, "another.package", "end_button"));
        assertFalse(LockShortcutBlur.target(OWNER, PKG, "notification_background"));
        assertFalse(LockShortcutBlur.target(OWNER, PKG, null));
        assertFalse(LockShortcutBlur.target(null, PKG, "start_button"));
    }

    @Test public void sendsNullOnlyWhenModuleEnabled() {
        Object nativeInfo = new Object();
        assertNull(LockShortcutBlur.filteredInfo(nativeInfo, true));
        assertSame(nativeInfo, LockShortcutBlur.filteredInfo(nativeInfo, false));
        assertNull(LockShortcutBlur.filteredInfo(null, true));
        assertNull(LockShortcutBlur.filteredInfo(null, false));
    }
}
