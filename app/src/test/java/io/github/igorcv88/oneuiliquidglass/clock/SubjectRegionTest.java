package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * R20: the region the notifications keep clear comes from native semantic detections (Samsung's
 * SemFaceDetection and deepsky object model, run where the mask is made), never from RGB skin
 * thresholds or the mask's row widths. Every result carries its kind and confidence; below
 * {@link SubjectRegion#MIN_CONFIDENCE} the stack keeps Samsung's position.
 */
public class SubjectRegionTest {
    private static final float H = 3120, W = 1440;
    private static final int[] SUBJECT = {200, 800, 1300, 3120};

    private static SubjectRegion.Semantics person(int l, int t, int r, int b) {
        return new SubjectRegion.Semantics(new int[] {l, t, r, b, 0}, new int[0], Float.NaN);
    }

    @Test public void closedShirtEndsBelowTheCollar() {
        SubjectRegion.Result r = SubjectRegion.of(person(520, 1000, 920, 1450), SUBJECT, H);
        assertEquals("person", r.kind());
        assertTrue(r.confidence() >= SubjectRegion.MIN_CONFIDENCE);
        float face = 450;
        assertTrue("hair kept: " + r.region().top(), r.region().top() < 1000 && r.region().top() >= 800);
        assertTrue("chin at the face's bottom: " + r.region().chin(), r.region().chin() >= 1450);
        assertTrue("neck and collar below the chin: " + r.region().collar(),
                r.region().collar() >= 1450 + .45f * face && r.region().collar() <= 1450 + .8f * face);
        assertTrue("not the chest", r.region().bottom() < 1450 + 1.1f * face);
        assertEquals("R21: a small margin below the collar", r.region().collar() + .25f * face, r.region().bottom(), .5f);
    }

    @Test public void openShirtKeepsTheExposedChest() {
        SubjectRegion.Semantics open = new SubjectRegion.Semantics(new int[] {520, 1000, 920, 1450, 0}, new int[0], 2300);
        SubjectRegion.Result r = SubjectRegion.of(open, SUBJECT, H);
        assertEquals("person", r.kind());
        assertTrue("chest down to the exposed skin: " + r.region().bottom(), r.region().bottom() >= 2300);
    }

    /** R19 A3: head=822..830. A face a few px tall is not a head: no region, Samsung's position. */
    @Test public void anImplausiblySmallFaceIsNotAHead() {
        SubjectRegion.Result r = SubjectRegion.of(person(600, 822, 608, 830), SUBJECT, H);
        assertFalse(r.region().valid());
        assertTrue(r.confidence() < SubjectRegion.MIN_CONFIDENCE);
    }

    @Test public void aFaceOutsideTheSubjectIsNotTheSubject() {
        SubjectRegion.Result r = SubjectRegion.of(person(1350, 200, 1430, 300), SUBJECT, H);
        assertFalse(r.region().valid());
    }

    @Test public void severalPeopleKeepEveryHead() {
        SubjectRegion.Semantics two = new SubjectRegion.Semantics(
                new int[] {300, 1000, 600, 1350, 0, 800, 1300, 1100, 1650, 0}, new int[0], Float.NaN);
        SubjectRegion.Result r = SubjectRegion.of(two, SUBJECT, H);
        assertTrue(r.region().top() < 1000);
        assertTrue("below the lower collar", r.region().collar() > 1650);
    }

    @Test public void anAnimalKeepsItsHeadAndNeck() {
        SubjectRegion.Semantics cat = new SubjectRegion.Semantics(new int[0],
                new int[] {SubjectRegion.ANIMAL_HEAD, 500, 1100, 900, 1500}, Float.NaN);
        SubjectRegion.Result r = SubjectRegion.of(cat, SUBJECT, H);
        assertEquals("animal", r.kind());
        assertTrue(r.region().top() <= 1100);
        assertTrue(r.region().collar() > 1500 && r.region().collar() < 1500 + .6f * 400);
    }

    @Test public void anObjectKeepsItsWholeBox() {
        SubjectRegion.Semantics car = new SubjectRegion.Semantics(new int[0],
                new int[] {SubjectRegion.CAR, 100, 1700, 1300, 2300}, Float.NaN);
        SubjectRegion.Result r = SubjectRegion.of(car, SUBJECT, H);
        assertEquals("object", r.kind());
        assertEquals(1700, r.region().top(), 0f);
        assertTrue(r.region().bottom() >= 2300);
    }

    /** A mask with no semantic class (a landscape, a building, a shape): Samsung's position. */
    @Test public void noSubjectWithoutASemanticDetection() {
        SubjectRegion.Result r = SubjectRegion.of(new SubjectRegion.Semantics(new int[0], new int[0], Float.NaN),
                SUBJECT, H);
        assertEquals("none", r.kind());
        assertFalse(r.region().valid());
    }

    @Test public void noSemanticsAtAllIsNoSubject() {
        assertFalse(SubjectRegion.of(null, SUBJECT, H).region().valid());
        assertFalse(SubjectRegion.of(person(520, 1000, 920, 1450), null, H).region().valid());
    }

    @Test public void aPersonOutranksAnObjectAndAnAnimal() {
        SubjectRegion.Semantics both = new SubjectRegion.Semantics(new int[] {520, 1000, 920, 1450, 0},
                new int[] {SubjectRegion.CAR, 0, 2400, (int) W, 3000}, Float.NaN);
        assertEquals("person", SubjectRegion.of(both, SUBJECT, H).kind());
    }
}
