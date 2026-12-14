package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

/** The InstallerX switch: opt-in, both switches required, the debug property only overrides. */
public class IxSettingsTest {
    @Test public void theSwitchIsAnOptInOffByDefault() {
        assertTrue(ProductFlags.OPT_IN.contains(ProductFlags.INSTALLERX));
        assertTrue(ProductFlags.known(ProductFlags.INSTALLERX));
        assertFalse(ProductFlags.defaultEnabled(ProductFlags.INSTALLERX));
        assertFalse(IxSettings.defaultFlag());
    }

    @Test public void glassNeedsTheMasterAndTheInstallerxSwitch() {
        assertTrue(IxSettings.of(true, true).on());
        assertFalse(IxSettings.of(false, true).on());
        assertFalse(IxSettings.of(true, false).on());
        assertFalse(IxSettings.unreadable().on());
    }

    @Test public void theDebugPropertyOverridesWithoutBeingRequired() {
        for (String v : new String[] {"1", "glass", "validate"}) assertTrue(v, IxGate.on(v));
        for (String v : new String[] {"", "release", "cycle", "off", "0"}) assertFalse(v, IxGate.on(v));
        assertTrue(IxGate.forcedOff("off"));
        assertTrue(IxGate.forcedOff("0"));
        assertFalse("empty defers to the setting", IxGate.forcedOff(""));
    }

    private static final List<String> BUILD = Collections.singletonList("classes.dex 0000abcd 10");
    private static final String TABLE = String.join("\n", "format 1",
            "build 26.09 InstallerX-Revived-online-26.09 reproduced=identifiers",
            "dex classes.dex 0000abcd 10 aa");

    @Test public void aBuildWithAShippedTableIsSupportedUnderItsReleaseName() {
        IxCompatibility.Status s = IxCompatibility.classify(BUILD, Collections.singletonList(TABLE));
        assertEquals(IxCompatibility.Kind.SUPPORTED, s.kind);
        assertEquals("26.09", s.build);
    }

    @Test public void anyOtherBuildIsReportedUnsupported() {
        IxCompatibility.Status s = IxCompatibility.classify(
                Arrays.asList("classes.dex 0000abcd 10", "classes2.dex 00000001 2"), Collections.singletonList(TABLE));
        assertEquals(IxCompatibility.Kind.UNSUPPORTED, s.kind);
        assertEquals("", s.build);
        assertEquals(IxCompatibility.Kind.UNSUPPORTED,
                IxCompatibility.classify(BUILD, Collections.emptyList()).kind);
    }

    @Test public void theShippedIndexListsEveryShippedTable() throws Exception {
        List<String> tables = IxNames.bundledTables(IxCompatibility.class.getClassLoader());
        assertFalse(tables.isEmpty());
        for (String t : tables) assertTrue(t.startsWith("# OULG InstallerX symbol table") || t.contains("format 1"));
    }
}
