package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.*;

import org.junit.Test;

/**
 * R5 4.4: the layer isolation is opt-in, selects surfaces by persistent traits (role, inner size)
 * or a session id, and ends by itself. The first device run armed id 710 (the landscape panel of
 * an earlier session) and matched nothing: a size or role selector survives sessions.
 */
public class QsLayerIsolationTest {
    @Test public void centerAndRestAreComplementaryOnlyForEligibleGridRoles() {
        QsLayerIsolation q = new QsLayerIsolation();
        for (String group : new String[]{"grid-center", "grid-rest"}) {
            boolean center = group.equals("grid-center");
            assertNotNull(q.arm(group + ":96", 200));
            assertEquals(center ? 96 : 32, q.gridDiagnostic("container", false, 1344, 201));
            assertEquals(center ? 32 : 96, q.gridDiagnostic("container", false, 660, 201));
            assertEquals(center ? 32 : 96, q.gridDiagnostic("slider", false, 276, 201));
            assertEquals(0, q.gridDiagnostic("container", true, 1344, 201));
            assertEquals(0, q.gridDiagnostic("brightness-detail", false, 1344, 201));
            assertEquals(0, q.gridDiagnostic("container", false, 1344, 200 + QsLayerIsolation.WINDOW_MS));
        }
        assertNotNull(q.arm("grid-center:33", 200));
        assertEquals(33, q.gridDiagnostic("container", false, 1344, 201));
        assertEquals(32, q.gridDiagnostic("container", false, 660, 201));
        assertNull(q.arm("", 202));
        assertEquals(0, q.gridDiagnostic("container", false, 1344, 203));
    }

    @Test public void centerGridMatchesHostWidthRatioAcrossDevices() {
        // S25 Ultra portrait (1440 px): full-width 1344 matches, half-width 660 does not.
        assertTrue(QsLayerIsolation.isCenterGridContainer("container", false, 1344, 1440));
        assertFalse(QsLayerIsolation.isCenterGridContainer("container", false, 660, 1440));
        // Galaxy Z Fold 8 cover (~1080 px) and unfolded inner (~2184 px).
        assertTrue(QsLayerIsolation.isCenterGridContainer("container", false, 996, 1080));
        assertFalse(QsLayerIsolation.isCenterGridContainer("container", false, 480, 1080));
        assertTrue(QsLayerIsolation.isCenterGridContainer("container", false, 2040, 2184));
        assertFalse(QsLayerIsolation.isCenterGridContainer("container", false, 1000, 2184));
        // Popups and non-container roles never match.
        assertFalse(QsLayerIsolation.isCenterGridContainer("container", true, 1344, 1440));
        assertFalse(QsLayerIsolation.isCenterGridContainer("slider", false, 1344, 1440));
        // Missing host width falls back to the validated DZIF portrait width.
        assertTrue(QsLayerIsolation.isCenterGridContainer("container", false, 1344, 0));
        assertFalse(QsLayerIsolation.isCenterGridContainer("container", false, 1000, 0));

        QsLayerIsolation q = new QsLayerIsolation();
        assertNotNull(q.arm("grid-center:96", 200));
        assertEquals(96, q.gridDiagnostic("container", false, 996, 1080, 201));
        assertEquals(32, q.gridDiagnostic("container", false, 480, 1080, 201));
    }

    @Test public void isCentralGridTargetsOnlyNonPopupCentralContainer() {
        assertTrue(QsLayerIsolation.isCentralGrid("container", false, 1344f));
        assertTrue(QsLayerIsolation.isCentralGrid("container", false, 1341f));
        assertTrue(QsLayerIsolation.isCentralGrid("container", false, 1347f));
        assertFalse(QsLayerIsolation.isCentralGrid("container", true, 1344f));
        assertFalse(QsLayerIsolation.isCentralGrid("container", false, 660f));
        assertFalse(QsLayerIsolation.isCentralGrid("slider", false, 1344f));
        assertFalse(QsLayerIsolation.isCentralGrid("media-active", false, 1344f));
        assertFalse(QsLayerIsolation.isCentralGrid("media-empty", false, 1344f));
        assertFalse(QsLayerIsolation.isCentralGrid("brightness-detail", false, 1344f));
    }

    @Test public void isChromaContainerIncludesQsContainersAndExcludesApprovedProtectedSurfaces() {
        assertTrue(QsLayerIsolation.isChromaContainer("container", false));
        assertFalse(QsLayerIsolation.isChromaContainer("container", true));
        assertFalse(QsLayerIsolation.isChromaContainer("slider", false));
        assertFalse(QsLayerIsolation.isChromaContainer("media-active", false));
        assertFalse(QsLayerIsolation.isChromaContainer("media-empty", false));
        assertFalse(QsLayerIsolation.isChromaContainer("brightness-detail", false));
        assertFalse(QsLayerIsolation.isChromaContainer("popup-detail", false));
    }

    @Test public void gridIsolationDoesNotAffectPopupOrProtectedSurfaces() {
        QsLayerIsolation isolation = new QsLayerIsolation();
        assertNull(isolation.arm("container@1312x1372:96", 200));
        assertNull(isolation.arm("grid:128", 200));
        assertNotNull(isolation.arm("grid:96", 200));
        assertEquals(96, isolation.gridDiagnostic("container", false, 201));
        assertEquals(96, isolation.gridDiagnostic("slider", false, 201));
        assertEquals(0, isolation.gridDiagnostic("container", true, 201));
        assertEquals(0, isolation.gridDiagnostic("brightness-detail", false, 201));
        assertEquals(0, isolation.gridDiagnostic("sound-detail", false, 201));
        assertEquals(0, isolation.gridDiagnostic("container", false, 200 + QsLayerIsolation.WINDOW_MS));
    }

    @Test public void compositionProofRequiresExplicitSizedContainer() {
        QsLayerIsolation i = new QsLayerIsolation();
        for (String rejected : new String[]{"", "container:8", "1312x1372:8", "slider@1312x1372:8",
                "container@1312x1372:24", "container@1312x1372:10", "container@1312x1372:129",
                "container@1320x1380:128"}) assertNull(rejected, QsLayerIsolation.parse(rejected));
        assertNotNull(i.arm("container@1312x1372:8", 200));
        assertEquals(QsLayerIsolation.AGSL_PROOF, i.diagnostic(9, "container", 1312, 1372, 201));
        assertEquals(0, i.diagnostic(9, "container", 652, 282, 201));
        assertEquals(0, i.diagnostic(9, "brightness-detail", 1312, 1372, 201));
        assertEquals(0, i.diagnostic(9, "container", 1312, 1372, 200 + QsLayerIsolation.WINDOW_MS));
        assertNotNull(i.arm("container@1312x1372:128", 200));
        assertEquals(QsLayerIsolation.SF_PROOF, i.diagnostic(9, "container", 1312, 1372, 201));
    }

    @Test public void markersAreAbsentFromProductionAndLegacyAgsl() {
        assertTrue(QsCapsuleOptics.diagnosticSource(QsLayerIsolation.AGSL_PROOF).contains("qsMaterial"));
        assertFalse(QsCapsuleOptics.diagnosticSource(0).contains("qsMaterial"));
        String legacy = QsCapsuleOptics.diagnosticSource(QsLayerIsolation.AGSL_LEGACY);
        assertFalse(legacy.contains("qsMaterial"));
        assertFalse(legacy.contains("brightShade"));
    }

    @Test public void malformedSelectorsDisarm() {
        for (String bad : new String[] {null, "", "2145", ":1", "2145:", "0:1", "2145:0", "2145:8", "x:1",
                "2145:a", "tile:1", "container@:1", "container@12x:1", "0x5:1", "foo@652x282:1"})
            assertNull(bad, QsLayerIsolation.parse(bad));
        QsLayerIsolation i = new QsLayerIsolation();
        assertNull(i.arm("", 0));
        assertFalse(i.active(0));
    }

    @Test public void sizeRoleAndIdSelectTheSurface() {
        QsLayerIsolation.Selector panel = QsLayerIsolation.parse("1336x909:2");
        assertTrue(panel.matches(450, "container", 1336, 909));
        assertTrue("any session id, +-3 px", panel.matches(2145, "container", 1338, 907));
        assertFalse(panel.matches(450, "container", 652, 282));
        QsLayerIsolation.Selector caps = QsLayerIsolation.parse("container@652x282:4");
        assertTrue(caps.matches(446, "container", 652, 282));
        assertTrue(caps.matches(447, "container", 652, 282));
        assertFalse("role must match", caps.matches(452, "slider", 652, 282));
        QsLayerIsolation.Selector sliders = QsLayerIsolation.parse("slider:1");
        assertTrue(sliders.matches(452, "slider", 268, 595));
        assertFalse(sliders.matches(450, "container", 1336, 909));
        QsLayerIsolation.Selector id = QsLayerIsolation.parse(" 710 : 1 ");
        assertTrue(id.matches(710, "container", 1912, 223));
        assertFalse(id.matches(450, "container", 1336, 909));
    }

    @Test public void eachBitRemovesOneLayerAndOutlinesFollowLearnedBoxes() {
        QsLayerIsolation i = new QsLayerIsolation();
        String line = i.arm("1336x909:2", 1000);
        assertTrue(line, line.contains("agsl=off") && line.contains("sfProfile3=on") && line.contains("composeRim=on"));
        assertTrue(i.off(450, "container", 1336, 909, QsLayerIsolation.AGSL, 1000));
        assertFalse("other layers stay", i.off(450, "container", 1336, 909, QsLayerIsolation.SF_PROFILE3, 1000));
        assertFalse("other boxes stay", i.off(446, "container", 652, 282, QsLayerIsolation.AGSL, 1000));
        Object box = new Object(), other = new Object();
        assertFalse("no outline bit: nothing to learn", i.learn(box));
        i.arm("1336x909:4", 1000);
        assertFalse("box unknown until it matches", i.rimOff(box, 1000));
        assertTrue("first match asks for one recomposition", i.learn(box));
        assertFalse(i.learn(box));
        assertTrue(i.rimOff(box, 1000));
        assertFalse(i.rimOff(other, 1000));
    }

    @Test public void theWindowEndsByItselfAndDisarmingClearsIt() {
        QsLayerIsolation i = new QsLayerIsolation();
        i.arm("container:1", 1000);
        assertTrue(i.off(7, "container", 10, 10, QsLayerIsolation.SF_PROFILE3, 1000 + QsLayerIsolation.WINDOW_MS - 1));
        assertFalse(i.off(7, "container", 10, 10, QsLayerIsolation.SF_PROFILE3, 1000 + QsLayerIsolation.WINDOW_MS));
        i.arm("container:5", 5000);
        Object box = new Object();
        assertTrue(i.learn(box));
        i.arm("", 6000);
        assertFalse(i.active(6000));
        assertFalse("disarm forgets learned boxes", i.rimOff(box, 6000));
        assertTrue(i.firstHit(1));
        assertFalse("one line per layer", i.firstHit(1));
    }

    @Test public void allSelectorIsolatesEveryQsRoleForLayersOneThroughSeven() {
        QsLayerIsolation i = new QsLayerIsolation();
        assertNotNull(i.arm("all:1", 500));
        assertTrue(i.off(1, "container", 1336, 909, QsLayerIsolation.SF_PROFILE3, 600));
        assertTrue(i.off(2, "slider", 1336, 180, QsLayerIsolation.SF_PROFILE3, 600));
        assertTrue(i.off(3, "media-active", 652, 282, QsLayerIsolation.SF_PROFILE3, 600));
        assertFalse(i.off(1, "container", 1336, 909, QsLayerIsolation.AGSL, 600));
        assertNull(QsLayerIsolation.parse("all:8"));
        assertNull(QsLayerIsolation.parse("all:0"));
    }
}
