package io.github.igorcv88.oneuiliquidglass.glass;

import org.junit.Test;
import static org.junit.Assert.*;

public final class ShadePerceptualPolicyTest {
    private static final Material NATIVE = new Material(0, false, false);
    private static final Material LIGHT = new Material(0x33ffffff, true, true);
    private static final ShadePerceptualPolicy.Model MODEL =
            new ShadePerceptualPolicy.Model(true, 0x14ffffff, 0x14ffffff, .55f, .45f, .24f, .25f);

    private static ShadePerceptualPolicy.Sample sample(long at, float value) {
        return new ShadePerceptualPolicy.Sample(at, value, value, value, value, value);
    }

    @Test public void generation23ViewportStayStableWhenTheRecordedRowsAlternate() {
        ToneGrid grid = new ToneGrid(504, 483, new float[]{.55222005f, .55222005f, .3313345f, .3313345f},
                new float[]{.55222005f, .55222005f, .3313345f, .3313345f}, 23, 100);
        assertEquals(.55222005f, grid.luma(504, 1470), .000001f);
        assertEquals(.46881974f, grid.luma(504, 2056), .001f);
        int[][] bounds = {{504, 1470}, {504, 2056}, {504, 1470}, {522, 2092}};
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.start(sample(100, grid.whole()), NATIVE);
        float weight = policy.bodyWeight();
        for (int i = 0; i < bounds.length; i++) {
            assertTrue(grid.luma(bounds[i][0], bounds[i][1]) > 0f);
            assertNull(policy.offer(sample(100 + (i + 1) * 900, grid.whole()), LIGHT, MODEL));
            assertEquals(weight, policy.bodyWeight(), 0f);
        }
    }

    @Test public void generation25PrefersTheReadableMaterialAcrossItsRecordedCrossing() {
        float[] measured = {.63257927f, .63604814f, .64354175f, .6507147f, .6477767f, .64569336f,
                .6447464f, .64336723f, .6425821f, .6428385f, .64506006f, .6436764f, .6442577f,
                .6459573f, .640f, .594f, .640f, .594f};
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.start(sample(0, measured[0]), LIGHT);
        float weight = policy.bodyWeight();
        for (int i = 1; i < measured.length; i++) {
            assertNull(policy.offer(sample(i * 900L, measured[i]), i % 2 == 0 ? NATIVE : LIGHT, MODEL));
            assertEquals(weight, policy.bodyWeight(), 0f);
        }
    }

    @Test public void deadBandHoldsTintAndInkEvenNearTheBoundary() {
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.start(sample(0, .55f), NATIVE);
        for (int i = 1; i < 12; i++) {
            float noise = i % 2 == 0 ? .001f : .01f;
            assertNull(policy.offer(sample(i * 900L, .55f + noise), LIGHT, MODEL));
        }
        assertNull(policy.offer(new ShadePerceptualPolicy.Sample(12000, .55f, .55f, .56f, .54f, .551f), LIGHT, MODEL));
    }

    @Test public void persistentBlackWhiteBlackChangesInkButNotTheBodyGain() {
        // PR 233 behaviour, kept by shadelightadapt=0 (ShadeLightCalibrationTest covers 1).
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.reweighOnRevision(false);
        policy.start(sample(0, .03f), NATIVE);
        float weight = policy.bodyWeight();
        assertNull(policy.offer(sample(900, .98f), LIGHT, MODEL));
        assertNull(policy.offer(null, LIGHT, MODEL));
        assertNull(policy.offer(sample(800, .98f), LIGHT, MODEL));
        assertNull(policy.offer(sample(1200, Float.NaN), LIGHT, MODEL));
        assertSame(LIGHT, policy.offer(sample(1800, .98f), LIGHT, MODEL));
        assertEquals(weight, policy.bodyWeight(), 0f);
        assertNull(policy.offer(sample(2700, .03f), NATIVE, MODEL));
        assertSame(NATIVE, policy.offer(sample(3600, .03f), NATIVE, MODEL));
        assertEquals(weight, policy.bodyWeight(), 0f);
    }

    @Test public void persistentBlackWhiteBlackReweighsTheBodyGainWithEachRevision() {
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.start(sample(0, .03f), NATIVE);
        assertEquals(1f, policy.bodyWeight(), 0f);
        assertNull(policy.offer(sample(900, .98f), LIGHT, MODEL));
        assertSame(LIGHT, policy.offer(sample(1800, .98f), LIGHT, MODEL));
        assertEquals(BodyLift.adaptiveWeight(.98f, .98f), policy.bodyWeight(), 0f);
        assertNull(policy.offer(sample(2700, .03f), NATIVE, MODEL));
        assertSame(NATIVE, policy.offer(sample(3600, .03f), NATIVE, MODEL));
        assertEquals(1f, policy.bodyWeight(), 0f);
    }
}
