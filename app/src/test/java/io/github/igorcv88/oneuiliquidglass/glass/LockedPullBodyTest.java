package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;
import org.junit.Test;

public final class LockedPullBodyTest {
    private static final float[] SHIRT = {0.58f, 0.565f, 0.55f};
    private static final LockedPullBody BASE = LockedPullBody.base(0.50f, 0.22f, 0.85f, 0f, 0f);
    private static final LockedPullBody CLEAR = LockedPullBody.clear(0.04f, 0.85f, 0f, 0f, 0.1f);

    private static float light(LockedPullBody b, float weight, float shade) {
        float[] l = {shade, shade, shade};
        b.blend(SHIRT, new int[] {0, 0}, SHIRT, weight, l);
        return BodyLift.luma(l[0], l[1], l[2]);
    }

    @Test public void theShadeOverTheLockScreenHasTheLockMaterialsLight() {
        // refract.h's oulg_material: y + flat * cap * (level - y).
        float y = BodyLift.luma(SHIRT[0], SHIRT[1], SHIRT[2]);
        assertEquals(0.11f * (0.85f - y), light(BASE, 1f, 0f), 1e-4f);
        float veiled = 0.04f * (0.85f - y);
        assertTrue("Clear Glass adds its lift over the veil", light(CLEAR, 1f, 0f) > veiled + 0.02f);
    }

    @Test public void theCardEndsAtTheLockScreensBodyWhateverTheShadeDraws() {
        // The shade's own light and its dark veil are replaced, the fill both surfaces draw is kept.
        int fill = 0x0a000000;
        float[] lit = {0f, 0f, 0f}, lock = new float[3], shade = new float[3];
        CLEAR.blend(SHIRT, new int[0], new float[3], 1f, lit);
        BodyLift.body(lit, new int[] {0, fill}, lock);
        for (int veil : new int[] {0, 0x40000000}) {
            BodyLift.body(SHIRT, new int[] {veil, fill}, shade);
            float[] l = {0.07f, 0.07f, 0.07f};
            CLEAR.blend(SHIRT, new int[] {0, fill}, shade, 1f, l);
            for (int i = 0; i < 3; i++) assertEquals(lock[i], shade[i] + l[i], 1e-4f);
        }
    }

    @Test public void anUnlockUnderTheOpenShadeEasesToTheShadesOwnLight() {
        assertEquals(1f, LockedPullBody.fade(0, 360f), 0f);
        assertEquals(0.5f, LockedPullBody.fade(180, 360f), 1e-6f);
        assertEquals(0f, LockedPullBody.fade(400, 360f), 0f);
        assertEquals("the shade's own light", 0.07f, light(BASE, 0f, 0.07f), 0f);
    }

    @Test public void withoutTheCompositorOrADarkeningMaterialNothingIsAdded() {
        assertEquals(0f, light(LockedPullBody.none(), 1f, 0f), 0f);
        assertEquals(0f, light(LockedPullBody.clear(0f, 0.85f, 0f, 0.3f, 0f), 1f, 0f), 0f);
        float[] l = {0f, 0f, 0f};
        BASE.blend(new float[] {Float.NaN, 0f, 0f}, new int[0], SHIRT, 1f, l);
        assertEquals(0f, l[1], 0f);
    }
}
