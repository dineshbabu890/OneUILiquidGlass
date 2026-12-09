package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertFalse;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public final class HookEnablementTest {
    @Test
    public void customHooksFailClosedWhenPrefsAreUnavailable() {
        assertFalse(OhoHooks.isEnabled());
        assertFalse(SettingsHooks.isEnabled());
        assertFalse(ActionChipHooks.isEnabled());
    }
}
