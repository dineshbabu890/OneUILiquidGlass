package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** PR 235 R5: the shade panel's structure tag (PanelStructTag, sfhook/struct.h OULG_STRUCT_PANEL_R). */
public class PanelStructTagTest {
    /** Stand-ins for SemBlurInfo layouts: a scalar corner, four corners (array / fields), and decoys. */
    static final class Scalar { int mBlurRadius = 34; float mAlpha = 1f; float mBackgroundCornerRadius; }
    static final class Four { float mDim = .17f; float[] mBackgroundCornerRadii = new float[4]; }
    /** A single-radius setter that fans out to four fields (rejected as ambiguous before the R5 fix). */
    static final class Fields { float mAlpha = 1f; float mTl, mTr, mBr, mBl; }
    static final class Mixed { float mCorner; float[] mCorners = new float[4]; }
    static final class TwoArrays { float[] a = new float[4]; float[] b = new float[4]; }

    private static Fields fields(float tl, float tr, float br, float bl) {
        Fields f = new Fields(); f.mTl = tl; f.mTr = tr; f.mBr = br; f.mBl = bl; return f;
    }

    @Test public void radiusMatchesTheCompositorDecode() {
        assertEquals(44.25f, PanelStructTag.RADIUS, 0f);
        float f = PanelStructTag.RADIUS - (float) Math.floor(PanelStructTag.RADIUS);
        assertTrue(f > 0.21f && f < 0.29f);
        assertEquals(0f, (PanelStructTag.RADIUS * 32f) % 1f, 0f);
        // The four-corner sentinels are distinct, exact in fp32 and none is the tag.
        for (int i = 0; i < 4; i++) {
            assertTrue(PanelStructTag.SENTINELS4[i] != PanelStructTag.RADIUS);
            for (int j = i + 1; j < 4; j++) assertTrue(PanelStructTag.SENTINELS4[i] != PanelStructTag.SENTINELS4[j]);
        }
    }

    @Test public void singleProbeFindsScalarArrayAndFanOut() {
        Scalar s = new Scalar(); s.mBackgroundCornerRadius = PanelStructTag.SENTINEL;
        PanelStructTag.Slot slot = PanelStructTag.discover(s, PanelStructTag.SENTINEL);
        assertEquals("mBackgroundCornerRadius", slot.toString());
        assertFalse(slot.isArray());
        Four f = new Four(); java.util.Arrays.fill(f.mBackgroundCornerRadii, PanelStructTag.SENTINEL);
        slot = PanelStructTag.discover(f, PanelStructTag.SENTINEL);
        assertEquals("mBackgroundCornerRadii[]", slot.toString());
        float x = PanelStructTag.SENTINEL;
        slot = PanelStructTag.discover(fields(x, x, x, x), x);
        assertEquals(4, slot.fields.length);
        // Nothing, an array and fields at once, or two arrays: no tag.
        assertNull(PanelStructTag.discover(new Scalar(), x));
        Mixed m = new Mixed(); m.mCorner = x; java.util.Arrays.fill(m.mCorners, x);
        assertNull(PanelStructTag.discover(m, x));
        TwoArrays t = new TwoArrays(); java.util.Arrays.fill(t.a, x); java.util.Arrays.fill(t.b, x);
        assertNull(PanelStructTag.discover(t, x));
        assertNull(PanelStructTag.discover(null, x));
    }

    @Test public void fourProbeMapsEachCornerAndAgreesWithTheSingleProbe() {
        float[] s4 = PanelStructTag.SENTINELS4;
        PanelStructTag.Slot four = PanelStructTag.discoverFour(fields(s4[0], s4[1], s4[2], s4[3]), s4);
        assertEquals("mTl+mTr+mBr+mBl", four.toString());
        Four a = new Four(); a.mBackgroundCornerRadii = s4.clone();
        assertEquals("mBackgroundCornerRadii[]", PanelStructTag.discoverFour(a, s4).toString());
        // A corner missing, or held twice: no mapping.
        assertNull(PanelStructTag.discoverFour(fields(s4[0], s4[1], s4[2], 0f), s4));
        assertNull(PanelStructTag.discoverFour(fields(s4[0], s4[0], s4[2], s4[3]), s4));
        // Both setters present: the probes must name the same storage.
        float x = PanelStructTag.SENTINEL;
        PanelStructTag.Slot single = PanelStructTag.discover(fields(x, x, x, x), x);
        assertEquals(four, PanelStructTag.reconcile(single, four, true, true));
        Scalar elsewhere = new Scalar(); elsewhere.mBackgroundCornerRadius = x;
        assertNull(PanelStructTag.reconcile(PanelStructTag.discover(elsewhere, x), four, true, true));
        // Only one setter: its own result. A probe that found nothing with the other absent: nothing.
        assertEquals(single, PanelStructTag.reconcile(single, null, true, false));
        assertEquals(four, PanelStructTag.reconcile(null, four, false, true));
        assertNull(PanelStructTag.reconcile(null, null, true, true));
    }

    @Test public void tagsAndRestoresTheNativeCorner() throws Exception {
        Scalar probe = new Scalar(); probe.mBackgroundCornerRadius = PanelStructTag.SENTINEL;
        PanelStructTag tag = new PanelStructTag(PanelStructTag.discover(probe, PanelStructTag.SENTINEL));
        Scalar info = new Scalar(); info.mBackgroundCornerRadius = 3f;
        assertTrue(tag.apply(info, true));
        assertEquals(PanelStructTag.RADIUS, info.mBackgroundCornerRadius, 0f);
        assertEquals(34, info.mBlurRadius);
        assertEquals(1f, info.mAlpha, 0f);
        assertTrue(tag.tagged());
        assertFalse(tag.apply(info, true));
        assertTrue(tag.apply(info, false));
        assertEquals(3f, info.mBackgroundCornerRadius, 0f);
        assertFalse(tag.tagged());
        Scalar next = new Scalar(); next.mBackgroundCornerRadius = 0f;
        tag.apply(next, true);
        tag.apply(next, false);
        assertEquals(0f, next.mBackgroundCornerRadius, 0f);
        Scalar untouched = new Scalar(); untouched.mBackgroundCornerRadius = 5f;
        assertFalse(tag.apply(untouched, false));
        assertEquals(5f, untouched.mBackgroundCornerRadius, 0f);
    }

    @Test public void tagsAllFourCornersAndRestoresThem() throws Exception {
        Four probe = new Four(); java.util.Arrays.fill(probe.mBackgroundCornerRadii, PanelStructTag.SENTINEL);
        PanelStructTag tag = new PanelStructTag(PanelStructTag.discover(probe, PanelStructTag.SENTINEL));
        Four info = new Four(); info.mBackgroundCornerRadii = new float[] {1f, 2f, 3f, 4f};
        assertTrue(tag.apply(info, true));
        assertArrayEquals(new float[] {44.25f, 44.25f, 44.25f, 44.25f}, info.mBackgroundCornerRadii, 0f);
        assertEquals(.17f, info.mDim, 0f);
        assertTrue(tag.apply(info, false));
        assertArrayEquals(new float[] {1f, 2f, 3f, 4f}, info.mBackgroundCornerRadii, 0f);
    }

    @Test public void tagsFieldGroupsAndRestoresEachCorner() throws Exception {
        float[] s4 = PanelStructTag.SENTINELS4;
        PanelStructTag tag = new PanelStructTag(PanelStructTag.discoverFour(fields(s4[0], s4[1], s4[2], s4[3]), s4));
        Fields info = fields(1f, 2f, 3f, 4f);
        assertTrue(tag.apply(info, true));
        assertArrayEquals(new float[] {44.25f, 44.25f, 44.25f, 44.25f}, tag.read(info), 0f);
        assertEquals(1f, info.mAlpha, 0f);
        assertTrue(tag.apply(info, false));
        assertArrayEquals(new float[] {1f, 2f, 3f, 4f}, new float[] {info.mTl, info.mTr, info.mBr, info.mBl}, 0f);
    }

    @Test public void dumpShowsTheFirmwareFieldsBounded() {
        String d = PanelStructTag.dump(fields(1f, 2f, 3f, 4f));
        assertTrue(d, d.contains("mTl=1.0") && d.contains("mBl=4.0") && d.contains("mAlpha=1.0"));
        assertEquals("null", PanelStructTag.dump(null));
    }

    @Test public void failedDiscoveryRetriesOncePerOpeningWithinBudget() {
        PanelStructTag.Attempts a = new PanelStructTag.Attempts(3);
        assertTrue(a.take(0));
        // Every further blur update of the same opening (per frame): no retry.
        for (int i = 0; i < 100; i++) assertFalse(a.take(0));
        assertTrue(a.take(1));
        assertFalse(a.take(1));
        assertTrue(a.take(2));
        // Budget spent: never again in this process.
        assertFalse(a.take(3));
        assertFalse(a.take(4));
        assertEquals(3, a.used());
    }

    private static final PanelStructTag.Qs HIDDEN = PanelStructTag.Qs.HIDDEN, OPEN = PanelStructTag.Qs.OPEN,
            COLLAPSED = PanelStructTag.Qs.COLLAPSED, UNKNOWN = PanelStructTag.Qs.UNKNOWN;
    /** {host known, shown, ancestor alpha, visible share, expansion}. */
    private static float[] surface(float known, float shown, float alpha, float share, float expansion) {
        return new float[] {known, shown, alpha, share, expansion};
    }

    @Test public void gateReasonsAreExplicit() {
        assertNull(PanelStructTag.reason(true, true, true, true, HIDDEN, 0f));
        assertNull(PanelStructTag.reason(true, true, true, true, COLLAPSED, -1f));
        assertEquals("qsUnknown", PanelStructTag.reason(true, true, true, true, UNKNOWN, 0f));
        assertEquals("qsUnknown", PanelStructTag.reason(true, true, true, true, null, 0f));
        assertEquals("qsOpen", PanelStructTag.reason(true, true, true, true, OPEN, 0f));
        assertEquals("qsAmbientOpen", PanelStructTag.reason(true, true, true, true, HIDDEN, 0.4f));
        assertEquals("notCompiled", PanelStructTag.reason(false, true, true, true, HIDDEN, 0f));
        assertEquals("panelSwitchOff", PanelStructTag.reason(true, false, true, true, HIDDEN, 0f));
        assertEquals("cardsNotRefracting", PanelStructTag.reason(true, true, false, true, HIDDEN, 0f));
        assertEquals("shadeNotOpen", PanelStructTag.reason(true, true, true, false, HIDDEN, 0f));
    }

    /**
     * R5b's device run: the compose adapter's expansion read 1.0 for the whole notification shade (no
     * Quick Settings grid on screen) and kept the gate at qsOpen. The panel's own presence decides.
     */
    @Test public void quickSettingsStateComesFromTheRootOnScreen() {
        // No root seen yet: unknown (fails closed).
        assertEquals(UNKNOWN, PanelStructTag.qs(null));
        assertEquals(UNKNOWN, PanelStructTag.qs(surface(0, 0, 0, 0, -1)));
        // The R5b case: expansion 1 with the root not shown, transparent or off screen: hidden.
        assertEquals(HIDDEN, PanelStructTag.qs(surface(1, 0, 0, 0, 1f)));
        assertEquals(HIDDEN, PanelStructTag.qs(surface(1, 1, 0f, 1, 1f)));
        assertEquals(HIDDEN, PanelStructTag.qs(surface(1, 1, 1, 0f, 1f)));
        // On screen: the expansion says how far; unreadable or NaN on screen is unknown.
        assertEquals(OPEN, PanelStructTag.qs(surface(1, 1, 1, 1, 1f)));
        assertEquals(OPEN, PanelStructTag.qs(surface(1, 1, 0.5f, 0.4f, 0.2f)));
        assertEquals(COLLAPSED, PanelStructTag.qs(surface(1, 1, 1, 1, 0f)));
        assertEquals(UNKNOWN, PanelStructTag.qs(surface(1, 1, 1, 1, -1f)));
        assertEquals(UNKNOWN, PanelStructTag.qs(surface(1, 1, 1, 1, Float.NaN)));
    }

    /**
     * A replayed session: direct opening of the notification shade (expansion rising to 1, the Quick
     * Settings root hidden), a lateral pass to Quick Settings and back, Quick Settings unknown for a
     * read, then the closing. The tag follows the visible surface: on from the opening's first info,
     * off at once when Quick Settings shows, back after two reads, never on with Quick Settings unknown
     * or after the shade closes.
     */
    @Test public void replayedSessionTagsTheShadeOnlyWhileItIsTheVisibleSurface() {
        PanelStructTag.Hold hold = new PanelStructTag.Hold();
        boolean tagged = false;
        // {shadeOpen, qs surface ..., ambient, expected tagged after this read}
        float[][] reads = {
                {1, 1, 0, 0, 0, 0.30f, 0, 1},   // first info of the opening: hidden root, expansion 0.30
                {1, 1, 0, 0, 0, 0.58f, 0, 1},
                {1, 1, 0, 0, 0, 1.00f, 0, 1},   // the R5b qsOpen case: shade fully open, QS not on screen
                {1, 1, 0, 0, 0, 1.00f, 0, 1},
                {1, 1, 1, 1, 0.3f, 1.00f, 0, 0}, // lateral pass: Quick Settings on screen -> off at once
                {1, 1, 1, 1, 1, 1.00f, 0, 0},
                {1, 1, 0, 0, 0, 1.00f, 0, 0},   // back to notifications: one read is not enough
                {1, 1, 0, 0, 0, 1.00f, 0, 1},   // second read in a row: on again
                {1, 1, 1, 1, 1, -1f, 0, 0},     // on screen, expansion unreadable: unknown -> off
                {1, 1, 0, 0, 0, 1.00f, 0, 0},
                {1, 1, 0, 0, 0, 1.00f, 0.5f, 0}, // the stack reports a Quick Settings expansion: veto
                {1, 1, 0, 0, 0, 1.00f, 0, 0},
                {1, 1, 0, 0, 0, 1.00f, 0, 1},
                {0, 1, 0, 0, 0, 0.40f, 0, 0},   // closing: off at once
                {0, 1, 0, 0, 0, 0.00f, 0, 0},
        };
        for (int i = 0; i < reads.length; i++) {
            float[] r = reads[i];
            PanelStructTag.Qs qs = PanelStructTag.qs(surface(r[1], r[2], r[3], r[4], r[5]));
            boolean want = PanelStructTag.wanted(true, true, true, r[0] >= 0.5f, qs, r[6]);
            // The first read is the opening's blur info: it applies the gate directly.
            if (i == 0 ? want != tagged : hold.refresh(want, tagged)) tagged = want;
            assertEquals("read " + i, r[7] >= 0.5f, tagged);
        }
    }

    @Test public void holdRemovesAtOnceAndRestoresAfterTwoReads() {
        PanelStructTag.Hold hold = new PanelStructTag.Hold();
        assertFalse(hold.refresh(true, true));
        assertTrue(hold.refresh(false, true));
        assertFalse(hold.refresh(true, false));
        assertTrue(hold.refresh(true, false));
        // An interrupted pair starts over.
        assertFalse(hold.refresh(true, false));
        assertFalse(hold.refresh(false, false));
        assertFalse(hold.refresh(true, false));
        assertTrue(hold.refresh(true, false));
    }

    @Test public void compiledStateComesOnlyFromSt1() {
        assertTrue(Tuning.compiledShadeStruct("hu:0,kg:0,hl:0.000,kl:0.000,o:29,t:3,sr:1,rf:0,rm:1,st:1"));
        assertFalse(Tuning.compiledShadeStruct("hu:0,kg:0,hl:0.000,kl:0.000,o:29,t:3,sr:1,rf:0,rm:1"));
        assertFalse(Tuning.compiledShadeStruct("st:0"));
        assertFalse(Tuning.compiledShadeStruct(""));
        assertFalse(Tuning.compiledShadeStruct(null));
    }
    @Test public void quickSettingsHandOffReadmitsOnTheFirstDefiniteRead() {
        // PR239 C: lateral return from an expanded Quick Settings to the shade.
        PanelStructTag.Hold hold = new PanelStructTag.Hold();
        assertTrue(hold.refresh("qsOpen", true, PanelStructTag.Qs.OPEN));      // removed at once
        assertTrue(hold.awaitingHandoff());
        assertFalse(hold.refresh("qsOpen", false, PanelStructTag.Qs.OPEN));
        assertTrue(hold.refresh(null, false, PanelStructTag.Qs.HIDDEN));       // first definite read
        assertFalse(hold.awaitingHandoff());
        // Any other closing still needs two reads to come back.
        assertTrue(hold.refresh("qsUnknown", true, PanelStructTag.Qs.UNKNOWN));
        assertFalse(hold.refresh(null, false, PanelStructTag.Qs.HIDDEN));
        assertTrue(hold.refresh(null, false, PanelStructTag.Qs.HIDDEN));
        // A collapsed (not hidden) panel after qsOpen is not the definite hand-off.
        hold.refresh("qsOpen", true, PanelStructTag.Qs.OPEN);
        assertFalse(hold.refresh(null, false, PanelStructTag.Qs.COLLAPSED));
        assertTrue(hold.refresh(null, false, PanelStructTag.Qs.COLLAPSED));
    }

    @Test public void qsStructuralEquivalenceHandsOffAtomicallyWithoutDroppingTag() throws Exception {
        assertEquals(46.25f, PanelStructTag.QS_RADIUS, 0f);
        assertEquals(0f, (PanelStructTag.QS_RADIUS * 32f) % 1f, 0f);
        assertTrue(Tuning.compiledQsStruct("hu:1,kg:1,o:30,sr:1,rf:0,rm:1,st:1,qsst:1"));
        assertFalse(Tuning.compiledQsStruct("hu:1,kg:1,o:29,sr:1,rf:0,rm:1,st:1"));

        // Direct Shade -> QS -> Shade ownership transfer preserves native corner radius.
        Scalar probe = new Scalar(); probe.mBackgroundCornerRadius = PanelStructTag.SENTINEL;
        PanelStructTag tag = new PanelStructTag(PanelStructTag.discover(probe, PanelStructTag.SENTINEL));
        Scalar info = new Scalar(); info.mBackgroundCornerRadius = 0f;

        assertEquals(PanelStructTag.Owner.SHADE,
                PanelStructTag.resolveOwner(true, true, true, true, true, true, true, HIDDEN, 0f));
        assertTrue(tag.apply(info, PanelStructTag.Owner.SHADE));
        assertEquals(44.25f, info.mBackgroundCornerRadius, 0f);
        assertEquals(PanelStructTag.Owner.SHADE, tag.owner());

        assertEquals(PanelStructTag.Owner.QS,
                PanelStructTag.resolveOwner(true, true, true, true, true, true, true, OPEN, 0f));
        assertTrue(tag.apply(info, PanelStructTag.Owner.QS));
        assertEquals(46.25f, info.mBackgroundCornerRadius, 0f);
        assertEquals(PanelStructTag.Owner.QS, tag.owner());

        // Returning to Shade transfers atomically back to 44.25 without untagged frame.
        assertTrue(tag.apply(info, PanelStructTag.Owner.SHADE));
        assertEquals(44.25f, info.mBackgroundCornerRadius, 0f);

        // Closing panel restores native 0.0f.
        assertTrue(tag.apply(info, PanelStructTag.Owner.NONE));
        assertEquals(0f, info.mBackgroundCornerRadius, 0f);
        assertEquals(PanelStructTag.Owner.NONE, tag.owner());

        // Fail-closed when qsst:1 is not compiled (optics 29).
        assertEquals(PanelStructTag.Owner.NONE,
                PanelStructTag.resolveOwner(true, true, true, false, true, true, true, OPEN, 0f));
    }
}
