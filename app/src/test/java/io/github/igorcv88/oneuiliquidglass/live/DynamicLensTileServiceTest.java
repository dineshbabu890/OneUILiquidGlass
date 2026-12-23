package io.github.igorcv88.oneuiliquidglass.live;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class DynamicLensTileServiceTest {
    @Test public void sanitizesOpticsVersionProperty() {
        assertEquals("31", DynamicLensTileService.sanitizeOpticsVersion("31"));
        assertEquals("31.2", DynamicLensTileService.sanitizeOpticsVersion("  31.2\n"));
        assertEquals("", DynamicLensTileService.sanitizeOpticsVersion(null));
        assertEquals("", DynamicLensTileService.sanitizeOpticsVersion(""));
        assertEquals("", DynamicLensTileService.sanitizeOpticsVersion("   "));
        assertEquals("", DynamicLensTileService.sanitizeOpticsVersion("31;rm -rf /"));
        assertEquals("", DynamicLensTileService.sanitizeOpticsVersion("12345678901234567"));
    }
}
