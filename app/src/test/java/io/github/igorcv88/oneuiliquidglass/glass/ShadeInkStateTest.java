package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.junit.Test;

/**
 * Shade contrast after #239: one plan per opening. Replays of the R2 behaviour (generations 76-86)
 * with representative fixtures: the R2 logs carry aggregated scores only, so the assertions are on
 * states, times and populations, not on reconstructed pixels.
 */
public class ShadeInkStateTest {
    static final ShadeInkPolicy.Ink L = ShadeInkPolicyTest.LIGHT, D = ShadeInkPolicyTest.DARK;
    static final int[] RECT = {0, 400, 1440, 2400};

    /** A uniform backdrop lattice at relative luminance {@code y}. */
    static ShadeBackdropBaseline lattice(float y, long captured) {
        float[] v = new float[ShadeBackdropBaseline.COLS * ShadeBackdropBaseline.ROWS];
        Arrays.fill(v, y);
        return ShadeBackdropBaseline.of(RECT, v, captured);
    }

    static ShadeInkState opened(List<ShadeInkPolicy.Card> cards, float backdrop, long t) {
        ShadeInkState s = new ShadeInkState();
        s.acquire(7, cards, L, D, true, lattice(backdrop, t).scene(), null, t, lattice(backdrop, t));
        return s;
    }

    static boolean offer(ShadeInkState s, List<ShadeInkPolicy.Card> cards, long t, float backdrop) {
        return s.offer(7, cards, L, D, t, lattice(backdrop, t), lattice(backdrop, t).scene(), true);
    }

    // ---- HOME 76-80: native white from the first decision, no revision, no correction ----

    @Test public void homeRepeatedOpeningsAreWhiteFromTheStartAndStable() {
        for (int gen = 76; gen <= 80; gen++) {
            ShadeInkState s = new ShadeInkState();
            s.acquire(gen, ShadeInkPolicyTest.home(false), L, D, true, lattice(.14f, 1000).scene(), null, 1000, lattice(.14f, 1000));
            assertTrue("gen " + gen, s.lightInk());
            // ~3 s of 8 Hz samples, measured population with different keys (no backdrop change).
            for (long t = 1100; t < 4000; t += 125) {
                assertFalse(s.offer(gen, ShadeInkPolicyTest.home(true), L, D, t, lattice(.14f, t), lattice(.14f, t).scene(), true));
                assertTrue(s.lightInk());
            }
            assertEquals(0, s.revisions());
        }
    }

    // ---- SOUND 81-83: no light->dark->light dance, no penumbra ----

    @Test public void soundOpeningsNeverReviseAndNeverDarkenTheCards() {
        ShadeInkState s = opened(ShadeInkPolicyTest.soundSplitX(false), .25f, 0);
        assertTrue(s.lightInk());
        // Samples that, before, wanted the other polarity after ~260 ms and started gains after ~770 ms.
        for (long t = 125; t < 7000; t += 125) {
            assertFalse(offer(s, ShadeInkPolicyTest.soundSplitX(true), t, .25f));
            assertFalse(s.switchPending());
        }
        assertTrue(s.lightInk());
        assertEquals(0, s.revisions());
    }

    // ---- GOV 84-86: dark at once, corrections only where reachable ----

    @Test public void govDarkFromTheOpeningAndTheUnreachableCardStaysIdentity() {
        ShadeInkState s = opened(ShadeInkPolicyTest.govSplitY(false, .25f), .7f, 0);
        assertFalse(s.lightInk());
        for (long t = 125; t < 3000; t += 125) offer(s, ShadeInkPolicyTest.govSplitY(true, .25f), t, .7f);
        assertFalse(s.lightInk());
    }


    // ---- the exceptional revision gate ----

    @Test public void scoreOrPopulationChangesWithoutBackdropDeltaNeverRevise() {
        // Opening on HOME (white kept), then evidence that by itself prefers dark (GOV-like cards), with
        // the backdrop lattice unchanged: population, geometry and rank changed, the backdrop did not.
        ShadeInkState s = opened(ShadeInkPolicyTest.home(false), .14f, 0);
        // The viewport offered is light (the fresh decision wants black); the stack lattice is unchanged.
        for (long t = 125; t < 5000; t += 125)
            assertFalse(s.offer(7, ShadeInkPolicyTest.govSplitY(true, .30f), L, D, t, lattice(.14f, t), view(.8f), true));
        assertTrue(s.lightInk());
        assertEquals(0, s.revisions());
        assertEquals("steady:noBackdropChange", s.note());
    }

    @Test public void smallPersistentDifferenceNeverRevises() {
        ShadeInkState s = opened(ShadeInkPolicyTest.home(false), .14f, 0);
        // The backdrop brightens by ~15 L* and stays: below the extreme gate.
        for (long t = 125; t < 10000; t += 125) assertFalse(offer(s, ShadeInkPolicyTest.govSplitY(true, .30f), t, .24f));
        assertTrue(s.lightInk());
        assertEquals(0, s.revisions());
    }

    @Test public void extremeRealChangeRevisesOnceAfterConfirmationAndBack() {
        ShadeInkState s = opened(List.of(ShadeInkPolicyTest.card(1, .03f, false), ShadeInkPolicyTest.card(2, .02f, false)), .03f, 0);
        assertTrue(s.lightInk());
        List<ShadeInkPolicy.Card> white = List.of(ShadeInkPolicyTest.card(1, .85f, true), ShadeInkPolicyTest.card(2, .9f, true));
        int changes = 0;
        long t = 125;
        for (; t < 3000; t += 125) if (offer(s, white, t, .85f)) changes++;
        assertEquals(1, changes);
        assertFalse(s.lightInk());
        assertEquals(1, s.revisions());
        // The baseline followed the accepted decision: the white page itself no longer counts as change.
        for (; t < 5000; t += 125) assertFalse(offer(s, white, t, .85f));
        // And back to a dark app: one more revision, not stuck for ever.
        List<ShadeInkPolicy.Card> dark = List.of(ShadeInkPolicyTest.card(1, .03f, true), ShadeInkPolicyTest.card(2, .02f, true));
        changes = 0;
        for (; t < 8000; t += 125) if (offer(s, dark, t, .03f)) changes++;
        assertEquals(1, changes);
        assertTrue(s.lightInk());
        assertEquals(2, s.revisions());
    }

    @Test public void revisionNeedsDistinctConsistentCapturesSpanningTheWindow() {
        ShadeInkState s = opened(List.of(ShadeInkPolicyTest.card(1, .03f, false)), .03f, 0);
        List<ShadeInkPolicy.Card> white = List.of(ShadeInkPolicyTest.card(1, .85f, true));
        assertFalse(offer(s, white, 100, .85f));
        assertTrue(s.switchPending());
        // Duplicate and out-of-order captures do not count.
        assertFalse(offer(s, white, 100, .85f));
        assertEquals("hold:duplicate", s.note());
        assertFalse(offer(s, white, 50, .85f));
        assertEquals("hold:stale", s.note());
        assertFalse(offer(s, white, 200, .85f));
        assertFalse("three captures but only 200 ms", offer(s, white, 300, .85f));
        // A contrary sample (backdrop back) cancels it.
        assertFalse(offer(s, List.of(ShadeInkPolicyTest.card(1, .03f, true)), 400, .03f));
        assertFalse(s.switchPending());
        assertEquals("revision:cancelled", s.note());
        assertTrue(s.lightInk());
    }

    @Test public void lateAcquisitionOnlyOnceAndOnlyWhenTheOpeningHadNoEvidence() {
        ShadeInkState s = new ShadeInkState();
        s.acquire(7, List.of(), L, D, true, lattice(.85f, 0).scene(), null, 0, lattice(.85f, 0));
        assertEquals("noEvidence", s.planReason());
        List<ShadeInkPolicy.Card> white = List.of(ShadeInkPolicyTest.card(1, .85f, true), ShadeInkPolicyTest.card(2, .9f, true));
        assertTrue(offer(s, white, 125, .85f));
        assertFalse(s.lightInk());
        assertTrue(s.planReason().startsWith("late:"));
        // Never a second time without the gate.
        List<ShadeInkPolicy.Card> dark = List.of(ShadeInkPolicyTest.card(1, .03f, true), ShadeInkPolicyTest.card(2, .02f, true));
        assertFalse(offer(s, dark, 250, .85f));
        // With evidence at the opening there is no late acquisition at all.
        ShadeInkState e = opened(ShadeInkPolicyTest.home(false), .14f, 0);
        assertFalse(offer(e, white, 125, .14f));
    }

    @Test public void lateAcquisitionSurvivesCapturesStillShortOfCoverage() {
        ShadeInkState s = new ShadeInkState();
        s.acquire(7, List.of(), L, D, true, lattice(.85f, 0).scene(), null, 0, lattice(.85f, 0));
        ShadeInkPolicy.Region bright = ShadeInkPolicy.Region.uniform(ShadeInkPolicyTest.code(.85f));
        ShadeInkPolicy.Region none = new ShadeInkPolicy.Region(null, null);
        // One known bright card, two unknown: still insufficient, the late decision is not spent.
        List<ShadeInkPolicy.Card> partial = List.of(new ShadeInkPolicy.Card(1, bright, bright, 1f, true),
                new ShadeInkPolicy.Card(2, none, none, 1f, true, false), new ShadeInkPolicy.Card(3, none, none, 1f, true, false));
        assertFalse(offer(s, partial, 125, .85f));
        assertTrue(s.lightInk());
        // The complete population, same backdrop: the late acquisition still decides.
        List<ShadeInkPolicy.Card> full = List.of(ShadeInkPolicyTest.card(1, .85f, true),
                ShadeInkPolicyTest.card(2, .85f, true), ShadeInkPolicyTest.card(3, .9f, true));
        assertTrue(offer(s, full, 250, .85f));
        assertFalse(s.lightInk());
        assertTrue(s.planReason().startsWith("late:"));
    }

    // ---- PR240: GOV mixed decided before the first draw, stable ----

    @Test public void govMixedIsDarkFromTheFirstDecisionAndNeverFlips() {
        // The resting (layout-projected) evidence at the acquisition and the measured one once still
        // describe the same population: dark from the plan, no revision, no late flip.
        ShadeInkState s = opened(ShadeInkPolicyTest.govMixedAtRest(false), .6f, 0);
        assertFalse(s.lightInk());
        assertEquals("admit", s.planReason());
        for (long t = 125; t < 3000; t += 125) {
            assertFalse(offer(s, ShadeInkPolicyTest.govMixedAtRest(true), t, .6f));
            assertFalse(s.lightInk());
        }
        assertEquals(0, s.revisions());
    }


    // ---- PR240 R3: memory only stabilises an admissible other ink ----

    /** A uniform whole viewport at relative luminance {@code y}. */
    static ShadeInkPolicy.Scene view(float y) { return lattice(y, 0).scene(); }

    /**
     * Successive openings, each with its own evidence and scene, the memory chained as the hook
     * chains it (match on the whole-viewport lattice and the population, positive endorsement at
     * rest, stored at close). Returns the ink of each opening.
     */
    static boolean[] chain(List<List<ShadeInkPolicy.Card>> openings, float[] views) {
        ShadeInkMemory memory = null;
        boolean[] out = new boolean[openings.size()];
        long t = 0;
        for (int i = 0; i < openings.size(); i++, t += 20_000) {
            ShadeInkState s = new ShadeInkState();
            ShadeBackdropBaseline whole = lattice(views[i], t);
            List<ShadeInkPolicy.Card> o = openings.get(i);
            ShadeInkMemory.Match m = ShadeInkMemory.match(memory, whole, o.size(), "cfg", true, t);
            s.acquire(i, o, L, D, true, whole.scene(), m.use() ? memory.light : null, t, whole);
            for (int k = 1; k <= 3; k++)
                s.offer(i, o, L, D, t + 125L * k, lattice(views[i], t + 125L * k), whole.scene(), true);
            out[i] = s.lightInk();
            if (s.endorsed() != null) memory = new ShadeInkMemory(whole, o.size(), s.endorsed(), "cfg", true, t);
        }
        return out;
    }

    static List<ShadeInkPolicy.Card> measured(List<ShadeInkPolicy.Card> cards) {
        List<ShadeInkPolicy.Card> out = new ArrayList<>();
        for (ShadeInkPolicy.Card c : cards) out.add(new ShadeInkPolicy.Card(c.key(), c.primary(), c.secondary(), c.relevance(), true, c.known()));
        return out;
    }

    @Test public void blackColouredMixedColouredIsDecidedByEachSceneWhateverTheOrder() {
        List<ShadeInkPolicy.Card> white = new ArrayList<>(), coloured = measured(ShadeInkPolicyTest.home(true)),
                mixed = ShadeInkPolicyTest.govMixedAtRest(true), mid = ShadeInkPolicyTest.midScene(.62f, null);
        for (int k = 1; k <= 6; k++) white.add(ShadeInkPolicyTest.card(k, .85f, true));
        Object[][] scenes = {{white, .8f, false}, {coloured, .14f, true}, {mixed, .6f, false}, {mid, .2f, true}};
        int[][] orders = {{0, 1, 2, 3, 1}, {3, 2, 1, 0, 2}, {2, 0, 3, 1, 0}, {1, 3, 0, 2, 3}, {0, 0, 1, 2, 2, 3, 3}};
        for (int[] order : orders) {
            List<List<ShadeInkPolicy.Card>> o = new ArrayList<>();
            float[] v = new float[order.length];
            for (int i = 0; i < order.length; i++) { o.add((List<ShadeInkPolicy.Card>) scenes[order[i]][0]); v[i] = (float) scenes[order[i]][1]; }
            boolean[] got = chain(o, v);
            for (int i = 0; i < order.length; i++)
                assertEquals(Arrays.toString(order) + " #" + i, scenes[order[i]][2], got[i]);
        }
    }

    @Test public void memoryNeverPromotesBlackAndAWhiteMemoryNeverBlocksAnAdmission() {
        // Memory dark over an equivalent coloured scene: the fresh decision is native and black is not
        // holdable there (nothing practically invisible): white.
        ShadeInkState s = new ShadeInkState();
        s.acquire(1, measured(ShadeInkPolicyTest.home(true)), L, D, true, view(.14f), Boolean.FALSE, 0, lattice(.14f, 0));
        assertTrue(s.lightInk());
        assertTrue(s.holdNote(), s.holdNote().startsWith("released"));
        // Memory white (native) over a plainly white page: black from the first decision.
        List<ShadeInkPolicy.Card> white = new ArrayList<>();
        for (int k = 1; k <= 6; k++) white.add(ShadeInkPolicyTest.card(k, .85f, true));
        ShadeInkState w = new ShadeInkState();
        w.acquire(1, white, L, D, true, view(.8f), Boolean.TRUE, 0, lattice(.8f, 0));
        assertFalse(w.lightInk());
        assertEquals("admit", w.planReason());
        assertEquals("native", w.holdNote());
    }

    @Test public void aHeldBlackStaysOnlyWhileItIsStillHoldable() {
        // Three of nine cards practically invisible in white over a light viewport: not robustly
        // admitted (one card fewer is 2 of 8), but holdable: a remembered black is kept...
        List<ShadeInkPolicy.Card> edge = new ArrayList<>();
        for (int k = 1; k <= 3; k++) edge.add(ShadeInkPolicyTest.card(k, .9f, true));
        for (int k = 4; k <= 8; k++) edge.add(ShadeInkPolicyTest.card(k, .3f, true));
        // (one black cannot read on, so the text's colour alone does not answer: no rescue)
        edge.add(ShadeInkPolicyTest.card(9, .004f, true));
        ShadeInkState s = new ShadeInkState();
        s.acquire(1, edge, L, D, true, view(.8f), Boolean.FALSE, 0, lattice(.8f, 0));
        assertFalse(s.lightInk());
        assertEquals("hold", s.planReason());
        assertTrue(s.freshReason(), s.freshReason().startsWith("native:notRobust("));
        // ...and its resting evidence endorses nothing (neither admitted nor released): it only ages.
        for (long t = 125; t <= 500; t += 125) offer(s, edge, t, .8f);
        assertEquals(null, s.endorsed());
        // Without a remembered black the same evidence is white.
        ShadeInkState f = new ShadeInkState();
        f.acquire(1, edge, L, D, true, view(.8f), null, 0, lattice(.8f, 0));
        assertTrue(f.lightInk());
    }

    @Test public void endorsementIsPositive() {
        // A white plan whose still stack shows a plainly white page (admitted robustly): no revision
        // now (intra-opening stability), black endorsed for the next equivalent opening.
        ShadeInkState s = opened(ShadeInkPolicyTest.home(false), .14f, 0);
        assertTrue(s.lightInk());
        List<ShadeInkPolicy.Card> white = new ArrayList<>();
        for (int k = 1; k <= 6; k++) white.add(ShadeInkPolicyTest.card(k, .85f, true));
        for (long t = 125; t <= 500; t += 125) assertFalse(offer(s, white, t, .14f));
        assertTrue(s.lightInk());
        // White does not read there and black does on every notification: endorsed whatever surrounds
        // them, and the text changes once confirmed over REVISION_SPAN_MS, before any dim.
        assertEquals(Boolean.FALSE, s.endorsed());
        assertTrue(s.switchPending());
        assertTrue(offer(s, white, 625, .14f));
        assertFalse(s.lightInk());
        // The same cards over a light viewport: black admitted robustly and endorsed, still no revision.
        ShadeInkState b = opened(ShadeInkPolicyTest.home(false), .14f, 0);
        for (long t = 125; t <= 500; t += 125) b.offer(7, white, L, D, t, lattice(.14f, t), view(.8f), true);
        assertEquals(Boolean.FALSE, b.endorsed());
        assertEquals(0, b.revisions());
        // Projected-only evidence never endorses.
        ShadeInkState p = opened(ShadeInkPolicyTest.home(false), .14f, 0);
        offer(p, ShadeInkPolicyTest.govMixedAtRest(false), 125, .6f);
        assertEquals(null, p.endorsed());
    }

    @Test public void successiveOpeningsOfAMidVideoAreWhiteAndNeverFlip() {
        for (float base : new float[]{.54f, .58f, .62f}) {
            for (int seed = 1; seed <= 3; seed++) {
                Random r = new Random(seed);
                List<List<ShadeInkPolicy.Card>> o = new ArrayList<>();
                float[] v = new float[30];
                for (int i = 0; i < 30; i++) { o.add(ShadeInkPolicyTest.midScene(base, r)); v[i] = .2f + r.nextFloat() * .02f; }
                for (boolean light : chain(o, v)) assertTrue(base + "/" + seed, light);
            }
        }
    }

    /**
     * A lighter video, some cards at white ~1.7:1 and all readable in black: the text may turn black, and
     * an equivalent next opening keeps it (the hold's slack), so it does not alternate.
     */
    /** Rows scrolled over bright, then dark parts of one still backdrop: the text follows both ways. */
    @Test public void aRescueIsUndoneWithoutABackdropChange() {
        List<ShadeInkPolicy.Card> bright = new ArrayList<>(), dark = new ArrayList<>();
        for (int k = 1; k <= 5; k++) {
            bright.add(ShadeInkPolicyTest.card(k, .85f, true));
            dark.add(ShadeInkPolicyTest.card(k, .01f, true));
        }
        ShadeInkState s = opened(dark, .14f, 0);
        long t = 0;
        for (int i = 0; i < 5; i++) offer(s, bright, t += 250, .14f);
        assertFalse(s.lightInk());
        assertFalse("one sample is not enough", offer(s, dark, t += 250, .14f));
        for (int i = 0; i < 3; i++) offer(s, dark, t += 250, .14f);
        assertTrue(s.lightInk());
        assertEquals(2, s.revisions());
    }

    @Test public void successiveOpeningsOfALighterVideoDoNotAlternate() {
        // Every tone around the border: a few fixed ones skipped it.
        for (int k = 60; k <= 82; k++) {
            float base = k / 100f;
            for (int seed = 1; seed <= 8; seed++) {
                Random r = new Random(seed);
                List<List<ShadeInkPolicy.Card>> o = new ArrayList<>();
                float[] v = new float[30];
                for (int i = 0; i < 30; i++) { o.add(ShadeInkPolicyTest.midScene(base, r)); v[i] = .2f + r.nextFloat() * .02f; }
                int changes = 0;
                boolean last = true;
                for (boolean light : chain(o, v)) { if (light != last) changes++; last = light; }
                assertTrue(base + "/" + seed + " changes=" + changes, changes <= 1);
            }
        }
    }

    // ---- hygiene ----

    @Test public void generationCloseReopenAndRecycledRowsLeakNothing() {
        ShadeInkState s = opened(ShadeInkPolicyTest.govSplitY(false, .37f), .7f, 0);
        offer(s, ShadeInkPolicyTest.govSplitY(true, .37f), 125, .7f);
        offer(s, ShadeInkPolicyTest.govSplitY(true, .37f), 250, .7f);
        // An offer for another generation does nothing.
        assertFalse(s.offer(8, ShadeInkPolicyTest.govSplitY(true, .37f), L, D, 400, lattice(.7f, 400), lattice(.7f, 400).scene(), true));
        assertEquals("hold:notStarted", s.note());
        // Reopen: a fresh plan.
        s.acquire(8, ShadeInkPolicyTest.home(false), L, D, true, lattice(.14f, 500).scene(), null, 500, lattice(.14f, 500));
        assertTrue(s.planned(8));
        assertFalse(s.planned(7));
        s.reset();
        assertFalse(s.planned(8));
        assertEquals(null, s.lightInk());
    }

    @Test public void secondaryOpacityIsFixedByThePlanNotPerSample() {
        ShadeInkState s = opened(ShadeInkPolicyTest.govSplitY(false, .9f), .8f, 0);
        float a = s.secondaryAlpha();
        List<ShadeInkPolicy.Card> varied = new ArrayList<>(ShadeInkPolicyTest.govSplitY(true, .5f));
        for (long t = 125; t < 3000; t += 125) {
            offer(s, t % 250 == 0 ? varied : ShadeInkPolicyTest.govSplitY(true, .95f), t, .8f);
            assertEquals(a, s.secondaryAlpha(), 0f);
        }
    }

    // ---- 29/12/2026: three notifications over white, two over dark ----

    private static List<ShadeInkPolicy.Card> codes(float... c) {
        List<ShadeInkPolicy.Card> out = new ArrayList<>();
        for (int i = 0; i < c.length; i++) out.add(ShadeInkPolicyTest.codeCard(i + 1, c[i], true));
        return out;
    }
    private static ShadeInkState open(List<ShadeInkPolicy.Card> cards, float scene, boolean dimmable, Boolean held) {
        ShadeInkState s = new ShadeInkState();
        s.dimmable(dimmable);
        s.acquire(1, cards, L, D, true, view(scene), held, 0, lattice(scene, 0));
        return s;
    }

    /** Median luma under the text in the owner's recording. */
    @Test public void aMixedStackOpensWithWhiteTextAndTheDim() {
        List<ShadeInkPolicy.Card> mixed = codes(.97f, .934f, .863f, .073f, .103f);
        assertFalse("the reported opening: black kept from the previous one", open(mixed, .8f, false, Boolean.FALSE).lightInk());
        ShadeInkState s = open(mixed, .8f, true, null);
        assertTrue(s.lightInk());
        assertTrue(ShadeNeedDim.need(mixed) > .35f);
        ShadeInkState held = open(mixed, .8f, true, Boolean.FALSE);
        assertTrue("nor from the previous opening's black", held.lightInk());
        assertTrue(held.holdNote(), held.holdNote().startsWith("released mixed"));
        // Few enough cards for the fresh decision itself to have taken black.
        List<ShadeInkPolicy.Card> four = codes(.97f, .934f, .863f, .073f);
        assertFalse(open(four, .8f, false, null).lightInk());
        assertEquals("native:mixed", open(four, .8f, true, null).freshReason());
        // Black reads on every one: still black, no dim.
        assertFalse(open(codes(.97f, .934f, .863f, .6f, .6f), .8f, true, null).lightInk());
    }

    @Test public void aStackThatTurnsMixedGoesBackToWhite() {
        ShadeInkState s = open(codes(.95f, .95f, .95f), .8f, true, null);
        assertFalse(s.lightInk());
        for (long t = 250; t <= 1250; t += 250) offer2(s, codes(.95f, .95f, .95f, .08f), t);
        assertTrue(s.lightInk());
    }

    /** HDR content takes the dim away: the previous rule decides again, confirmed as any revision. */
    @Test public void withoutTheDimTheAdmissionDecides() {
        List<ShadeInkPolicy.Card> mixed = codes(.97f, .934f, .863f, .073f);
        ShadeInkState s = open(mixed, .8f, true, null);
        s.dimmable(false);
        offer2(s, mixed, 250);
        assertTrue(s.lightInk());
        for (long t = 500; t <= 1250; t += 250) offer2(s, mixed, t);
        assertFalse(s.lightInk());
    }

    private static void offer2(ShadeInkState s, List<ShadeInkPolicy.Card> c, long t) {
        s.offer(1, c, L, D, t, lattice(.8f, t), view(.8f), true);
    }

    /** One darker notification at every tone, +-2 L* of noise: successive openings do not alternate. */
    @Test public void aDarkerNotificationAtTheBorderDoesNotAlternate() {
        for (int k = 10; k <= 60; k++) for (int seed = 1; seed <= 8; seed++) {
            Random r = new Random(seed);
            boolean last = true; int changes = 0;
            for (int i = 0; i < 30; i++) {
                List<ShadeInkPolicy.Card> c = ShadeInkPolicy.perturbed(codes(.95f, .93f, .9f, k / 100f), r.nextFloat() * 4f - 2f);
                boolean light = open(c, .8f, true, last ? null : Boolean.FALSE).lightInk();
                if (light != last) changes++;
                last = light;
            }
            assertTrue(k + "/" + seed + " changes=" + changes, changes <= 1);
        }
    }
}
