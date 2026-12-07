package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver;
import io.github.igorcv88.oneuiliquidglass.glass.P3EdgeSelection;
import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.Test;

/**
 * Round 9: the locked shade keeps the lock screen's resolved material (KeyguardMaterialHold).
 * R8 generation 15 is the failing case: the card left profile 1 on BAR_STATE 2 at its original
 * position and the Java route decided again on the destination (lift 0.111 -> 0.250, dark text).
 */
public class KeyguardMaterialHoldTest {
    private static final Integer SHADE = Eligibility.BAR_SHADE, KEYGUARD = Eligibility.BAR_KEYGUARD,
            LOCKED = Eligibility.BAR_SHADE_LOCKED;

    @Test public void theLockedShadeHoldsAndTheOtherSurfacesDoNot() {
        for (Boolean expanded : new Boolean[] {true, false, null}) {
            assertTrue(KeyguardMaterialHold.holds(true, false, LOCKED, expanded, false));
            assertFalse("lockedshadetone 0: the native locked shade", KeyguardMaterialHold.holds(false, false, LOCKED, expanded, false));
            assertFalse("the pill keeps its own material", KeyguardMaterialHold.holds(true, true, LOCKED, expanded, false));
            // The lock screen itself is already KEYGUARD; the unlocked shade and pop-ups never hold.
            assertFalse(KeyguardMaterialHold.holds(true, false, KEYGUARD, expanded, false));
            assertFalse(KeyguardMaterialHold.holds(true, false, SHADE, expanded, false));
            assertFalse(KeyguardMaterialHold.holds(true, false, null, expanded, true));
        }
        // An unlock under the open shade: held only while the handover runs and the shade is open.
        assertTrue(KeyguardMaterialHold.holds(true, false, SHADE, true, true));
        assertFalse(KeyguardMaterialHold.holds(true, false, SHADE, false, true));
        assertFalse(KeyguardMaterialHold.holds(false, false, SHADE, true, true));
    }

    @Test public void materialBarIsKeyguardWhileHeld() {
        assertEquals(KEYGUARD, KeyguardMaterialHold.materialBar(LOCKED, true));
        assertEquals(KEYGUARD, KeyguardMaterialHold.materialBar(SHADE, true));
        assertEquals(LOCKED, KeyguardMaterialHold.materialBar(LOCKED, false));
        assertEquals(SHADE, KeyguardMaterialHold.materialBar(SHADE, false));
        assertNull(KeyguardMaterialHold.materialBar(null, false));
    }

    /**
     * Every per-card decision the resolver makes for a held locked-shade card equals the lock
     * screen's, in sRGB, Display P3 SDR and HDR, heads-up and Samsung's lagging row flags included.
     */
    @Test public void aHeldCardResolvesExactlyAsTheLockScreenInEveryChroma() {
        int[] modes = {0, 7, P3EdgeSelection.DISPLAY_P3};
        float[] ratios = {1f, 1.6f, 3f};
        for (int mode : modes) for (float ratio : ratios) for (Boolean headsUp : new Boolean[] {false, true, null})
            for (Boolean rowKeyguard : new Boolean[] {true, false, null}) for (Integer bar : new Integer[] {LOCKED, SHADE}) {
                boolean handover = bar.equals(SHADE);
                boolean held = KeyguardMaterialHold.holds(true, false, bar, true, handover);
                assertTrue(held);
                Integer mb = KeyguardMaterialHold.materialBar(bar, held);
                String c = "mode=" + mode + " ratio=" + ratio + " headsUp=" + headsUp + " row=" + rowKeyguard + " bar=" + bar;
                assertEquals(c, MaterialResolver.Surface.KEYGUARD, MaterialResolver.surface(mb, false, headsUp, true));
                assertEquals(c, MaterialResolver.surface(KEYGUARD, false, headsUp, true), MaterialResolver.surface(mb, false, headsUp, true));
                assertEquals(c, MaterialResolver.Surface.KEYGUARD, MaterialResolver.backdropSurface(mb, false, true, rowKeyguard));
                assertEquals(c, "keyguard", MaterialResolver.configKey(MaterialResolver.backdropSurface(mb, false, true, rowKeyguard)));
                // No HDR program (the lock screen keeps the compositor's light), same P3 decision.
                assertEquals(c, 1f, MaterialResolver.hdrRatio(mb, false, ratio), 0f);
                assertEquals(c, MaterialResolver.hdrRatio(KEYGUARD, false, ratio), MaterialResolver.hdrRatio(mb, false, ratio), 0f);
                for (boolean p3Enabled : new boolean[] {false, true})
                    assertEquals(c, MaterialResolver.p3Compat(KEYGUARD, false, p3Enabled, mode), MaterialResolver.p3Compat(mb, false, p3Enabled, mode));
                // The lock screen's shared premultiplied program, gain 1 in every colour mode.
                boolean compat = MaterialResolver.p3Compat(mb, false, true, mode);
                float gain = MaterialResolver.programGain(0, compat, true, MaterialResolver.hdrRatio(mb, false, ratio));
                assertEquals(c, 1f, gain, 0f);
                assertSame(c, MaterialResolver.PREMULTIPLIED, MaterialResolver.edge(0, compat, gain));
                // Compositor profile 1: lens and keyguard optics, never the shared shade backdrop.
                assertTrue(c, Eligibility.keyguardOptics(mb, headsUp, true));
                assertTrue(c, Eligibility.lens(mb, true, rowKeyguard));
            }
    }

    /** Without the hold (lockedshadetone 0) the locked shade keeps its former, native route. */
    @Test public void withoutTheHoldTheLockedShadeIsUnchanged() {
        Integer mb = KeyguardMaterialHold.materialBar(LOCKED, KeyguardMaterialHold.holds(false, false, LOCKED, true, false));
        assertEquals(LOCKED, mb);
        assertEquals(MaterialResolver.Surface.SHADE, MaterialResolver.surface(mb, false, false, true));
        assertFalse(Eligibility.keyguardOptics(mb, false, true));
        assertFalse(Eligibility.lens(mb, true, true));
    }

    @Test public void sessionOriginsAreBoundToKeySceneAndOpening() {
        KeyguardMaterialHold h = new KeyguardMaterialHold();
        assertNull("no session, no origin", h.origin("k1", 1573, true));
        assertTrue(h.begin(15, "sceneA", 1000));
        assertFalse("same opening and scene keep their session", h.begin(15, "sceneA", 1100));
        KeyguardMaterialHold.Origin o = h.origin("k1", 1573, true);
        assertNotNull(o);
        assertEquals(1573, o.sourceY);
        assertTrue(o.keyguard);
        // A recreated drawable of the same notification finds the same origin, whatever it reports.
        assertSame(o, h.origin("k1", 390, false));
        assertSame(o, h.known("k1"));
        // A notification that appears only in the expanded shade is recorded as such.
        KeyguardMaterialHold.Origin late = h.origin("k2", Integer.MIN_VALUE, false);
        assertFalse(late.keyguard);
        assertNull(h.origin(null, 0, true));
        // Another scene or another opening is another session: nothing is carried over.
        assertTrue(h.begin(15, "sceneB", 1200));
        assertNull(h.known("k1"));
        assertTrue(h.begin(16, "sceneB", 1300));
        assertEquals(0, h.origins());
        h.end();
        assertFalse(h.active());
        assertNull(h.known("k2"));
    }

    /** Round 10: a card without its own reference takes the session's lock-screen references, never the destination's. */
    @Test public void theSessionReferenceComesFromOriginsOnly() {
        KeyguardMaterialHold h = new KeyguardMaterialHold();
        h.begin(3, "s", 0);
        assertNull(h.sessionReference());
        h.origin("a", 1500, true).reference = new float[] {0.6f, 0.6f, 0.6f};
        h.origin("b", 1800, true).reference = new float[] {0.4f, 0.5f, 0.6f};
        h.origin("late", Integer.MIN_VALUE, false).reference = new float[] {1f, 1f, 1f};
        h.origin("unmeasured", 1200, true);
        float[] r = h.sessionReference();
        assertEquals(0.5f, r[0], 1e-6f);
        assertEquals(0.55f, r[1], 1e-6f);
        assertEquals(0.6f, r[2], 1e-6f);
        h.end();
        assertNull(h.sessionReference());
    }

    @Test public void originsAreBounded() {
        KeyguardMaterialHold h = new KeyguardMaterialHold();
        h.begin(1, "s", 0);
        for (int i = 0; i < KeyguardMaterialHold.MAX_ORIGINS + 10; i++) h.origin("k" + i, i, true);
        assertEquals(KeyguardMaterialHold.MAX_ORIGINS, h.origins());
    }

    /** Unlock: the compositor keeps lighting until the unlocked material exists, then both switch. */
    @Test public void theHandoverEndsWhenTheUnlockedMaterialIsResolvedOrOnTimeout() {
        KeyguardMaterialHold h = new KeyguardMaterialHold();
        assertFalse("no session: nothing to hand over", h.startHandover(0));
        h.begin(15, "s", 0);
        assertTrue(h.startHandover(500));
        assertTrue(h.handover(500));
        assertTrue(h.handover(500 + KeyguardMaterialHold.HANDOVER_MAX_MS));
        assertFalse(h.handoverExpired(500 + KeyguardMaterialHold.HANDOVER_MAX_MS));
        assertFalse(h.handover(501 + KeyguardMaterialHold.HANDOVER_MAX_MS));
        assertTrue(h.handoverExpired(501 + KeyguardMaterialHold.HANDOVER_MAX_MS));
        // Ready: this opening's grid, or a palette held for it.
        assertTrue(KeyguardMaterialHold.unlockedReady(16, 16, -1));
        assertTrue(KeyguardMaterialHold.unlockedReady(16, -1, 16));
        assertFalse(KeyguardMaterialHold.unlockedReady(16, 15, 15));
        assertFalse(KeyguardMaterialHold.unlockedReady(16, -1, -1));
        h.end();
        assertFalse(h.handover(600));
    }

    @Test public void labelsDoNotCarryTheKey() {
        String key = "0|com.example.app|42|tag|10123";
        String label = KeyguardMaterialHold.label(key);
        assertFalse(label.contains("example"));
        assertEquals(label, KeyguardMaterialHold.label(key));
        assertEquals("none", KeyguardMaterialHold.label(null));
    }

    /**
     * The card resolves every material decision through materialBar(), and the locked shade no
     * longer reaches the measured tone or the Java body light. Checked on the source.
     */
    @Test public void everyResolutionPointGoesThroughTheHold() throws Exception {
        String src = new String(Files.readAllBytes(Paths.get(
                "src/main/java/io/github/igorcv88/oneuiliquidglass/hooks/HeadsUpHooks.java")), "UTF-8");
        assertTrue(src.contains("MaterialResolver.hdrRatio(materialBar(), pill, ratio)"));
        assertTrue(src.contains("MaterialResolver.surface(materialBar(), pill, isHeadsUp(), shadeExpanded)"));
        assertTrue(src.contains("boolean compat = MaterialResolver.p3Compat(bar, pill, p3Enabled, mode);"));
        assertTrue(src.contains("MaterialResolver.p3Compat(materialBar(), pill, p3Enabled, p3Mode)"));
        assertTrue(src.contains("MaterialResolver.backdropSurface(materialBar(), pill, shadeExpanded,"));
        assertTrue(src.contains("Eligibility.keyguardOptics(bar,"));
        assertTrue(src.contains("Eligibility.lens(bar, shadeExpanded, keyguard)"));
        assertTrue(src.contains("if (r == null || keyguardMaterial() ||"));
        // tone(): a held card takes the lock screen's (native) branch before any shade tone.
        int tone = src.indexOf("            Integer bar = materialBar();\n            if (bar != null && (bar == Eligibility.BAR_KEYGUARD");
        int shade = src.indexOf("bar != null && bar == Eligibility.BAR_SHADE) { shadeTone(v); return; }");
        assertTrue(tone > 0 && shade > tone);
        assertFalse(src.contains("LockedShadeTone.lockedOpening("));
        // Handover: one pass re-resolves every card when the hold ends; the body light starts at once.
        assertTrue(src.contains("checkKeyguardHandover(\"grid:\" + state);"));
        assertTrue(src.contains("checkKeyguardHandover(\"unlockOpen\");"));
        assertTrue(src.contains("now - keyguardHoldReleasedAt < BODY_OPENING_MS"));
    }
}
