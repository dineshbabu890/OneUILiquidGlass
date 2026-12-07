package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.igorcv88.oneuiliquidglass.glass.Tuning;
import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.Test;

/**
 * Round 10: R9 video f56/f57, the cards' profile-1 regions vanished on the first frame of Samsung's
 * window blur (PANEL_BLUR 9 -> 51), before BAR_STATE 2. Over the lock screen the panel's blur moves
 * to the layer's background blur, drawn under the window's blur regions; the unlocked shade keeps
 * Samsung's.
 */
public class LockedPanelRouteTest {
    private static final Integer SHADE = Eligibility.BAR_SHADE, KEYGUARD = Eligibility.BAR_KEYGUARD,
            LOCKED = Eligibility.BAR_SHADE_LOCKED;

    @Test public void onlyTheLockedSurfacesAreRerouted() {
        assertEquals(Tuning.PANEL_LAYER, LockedPanelRoute.route(Tuning.PANEL_LAYER, true, LOCKED, true));
        assertEquals(Tuning.PANEL_LAYER, LockedPanelRoute.route(Tuning.PANEL_LAYER, true, KEYGUARD, false));
        assertEquals(Tuning.PANEL_NONE, LockedPanelRoute.route(Tuning.PANEL_NONE, true, LOCKED, true));
        // The unlocked shade keeps Samsung's blur, unless an unlock handover still holds the cards.
        assertEquals(Tuning.PANEL_NATIVE, LockedPanelRoute.route(Tuning.PANEL_LAYER, true, SHADE, false));
        assertEquals(Tuning.PANEL_LAYER, LockedPanelRoute.route(Tuning.PANEL_LAYER, true, SHADE, true));
        assertEquals(Tuning.PANEL_NATIVE, LockedPanelRoute.route(Tuning.PANEL_LAYER, true, null, false));
        // Off switches: the material hold or the control itself.
        assertEquals(Tuning.PANEL_NATIVE, LockedPanelRoute.route(Tuning.PANEL_LAYER, false, LOCKED, true));
        assertEquals(Tuning.PANEL_NATIVE, LockedPanelRoute.route(Tuning.PANEL_NATIVE, true, LOCKED, true));
    }

    @Test public void aTouchRampIsNotThePanel() {
        assertFalse(LockedPanelRoute.engaged(0));
        assertFalse(LockedPanelRoute.engaged(4));
        assertTrue(LockedPanelRoute.engaged(9));
    }

    /** Wiring, on the source: the shade window's request is rerouted, and the origin is taken before the pull moves the card. */
    @Test public void theHooksRouteThePanelAndMeasureTheOriginBeforeMotion() throws Exception {
        String src = new String(Files.readAllBytes(Paths.get(
                "src/main/java/io/github/igorcv88/oneuiliquidglass/hooks/HeadsUpHooks.java")), "UTF-8");
        assertTrue(src.contains("p.args[0] = routePanelBlur(v, p.args[0]);"));
        assertTrue(src.contains("!Tuning.get().lockedShadeTone || panelEngaged) return;"));
        int rest = src.indexOf("                trackKeyguardRest(v);\n                updateReferenceVeil(v);");
        assertTrue(rest > 0);
        // The session starts with the pull (bar 1, panel engaged) as well as with the locked shade.
        assertTrue(src.contains("boolean pull = barState != null && barState == Eligibility.BAR_KEYGUARD && panelEngaged;"));
        // The panel's route returns to native with the cards when the hold ends.
        assertTrue(src.contains("syncPanelRoute(\"holdEnd:\" + reason);"));
        assertTrue(src.contains("s.clearReferenceVeil();"));
    }
}
