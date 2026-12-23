package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import io.github.igorcv88.oneuiliquidglass.Config;

public final class QuickToolsHooksTest {
    @Test public void marksTheBuilderRadiusInLocalResourcePixels() {
        assertEquals(83.25f, QuickToolsHooks.carrier(74f, 74), 0f);
        assertEquals(55.125f, QuickToolsHooks.carrier(49f, 49), 0f);
        assertEquals(81f, QuickToolsHooks.carrier(81f, 74), 0f);
        assertEquals(74f, QuickToolsHooks.carrier(74f, 0), 0f);
    }

    @Test public void materialAttenuatesWithoutRaisingNativeOpacity() {
        assertEquals(46, QuickToolsMaterial.materialAlpha(255, 46));
        assertEquals(16, QuickToolsMaterial.materialAlpha(16, 46));
        assertEquals(0, QuickToolsMaterial.materialAlpha(128, 0));
        assertEquals(109, QuickToolsMaterial.materialAlpha(255, 109));
    }

    @Test public void admitsOnlyTheMainOneHandOperationProcess() {
        String pkg = Config.QUICK_TOOLS_PACKAGE;
        assertTrue(QuickToolsHooks.admits(pkg, pkg));
        assertFalse(QuickToolsHooks.admits(pkg, pkg + ":remote"));
        assertFalse(QuickToolsHooks.admits(pkg + ".other", pkg));
        assertFalse(QuickToolsHooks.admits("com.android.systemui", "com.android.systemui"));
        assertFalse(QuickToolsHooks.admits(null, pkg));
    }

    @Test public void fallsBackToVerifiedIdsWhenResourcesUnavailable() {
        QuickToolsHooks.Ids ids = QuickToolsHooks.resolveIds(null, Config.QUICK_TOOLS_PACKAGE);
        assertFalse(ids.allNamed);
        assertEquals(0x7f0900ef, ids.container);
        assertEquals(0x7f070071, ids.cornerRadius);
        assertEquals(0x7f090211, ids.media);
        assertEquals(0x7f090081, ids.stroke);
    }
}
