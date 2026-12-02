package io.github.igorcv88.oneuiliquidglass.config;

import static org.junit.Assert.*;

import io.github.igorcv88.oneuiliquidglass.ConfigProviderAccess;
import org.junit.Test;

/** Round 13: the clock editor (Dressroom) reads only the clock's keys, read-only. */
public class EditorConfigScopeTest {
    @Test public void editorSeesClockKeysOnly() {
        for (String k : new String[] {"schemaVersion", "generation", "enabled", ProductFlags.CLOCK_GLASS,
                ProductFlags.CLOCK_DEPTH, ProductFlags.CLOCK_FILL, ProductFlags.CLOCK_ADAPTIVE, ProductFlags.CLOCK_DATE})
            assertTrue(k, ConfigProviderAccess.editorKey(k));
        for (String k : ClockSettings.KEYS) assertTrue(k, ConfigProviderAccess.editorKey(k));
        for (String k : new String[] {"surface.headsup.enabled", "surface.clock.bogus", "notification.icon", ""})
            assertFalse(k, ConfigProviderAccess.editorKey(k));
    }
}
