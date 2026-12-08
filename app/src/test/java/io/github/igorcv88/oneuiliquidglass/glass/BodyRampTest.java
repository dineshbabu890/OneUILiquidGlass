package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Body brightness timing (device, 6/12: the light trailed the card by up to a ramp after every new veil). */
public class BodyRampTest {
    private static final float[] BLUE = {0.10f, 0.20f, 0.60f}, GREY = {0.5f, 0.5f, 0.5f};

    @Test public void preparationTakesTheValueAtOnce() {
        BodyRamp r = new BodyRamp();
        assertEquals(0f, r.set(true, BLUE, 0.25f, 0.3f, false, false, 1000), 0f);
        assertFalse(r.easing(1000));
        assertEquals(0.25f, r.lift(1000), 0f);
        float[] out = new float[3]; r.backdrop(1000, out);
        assertEquals(0.60f, out[2], 0f);
    }

    @Test public void firstValueDuringTheOpeningIsNotEased() {
        BodyRamp r = new BodyRamp();
        assertEquals(0f, r.set(true, BLUE, 0.25f, 0.3f, true, true, 1000), 0f);
        assertEquals(0.25f, r.lift(1000), 0f);
        assertFalse(r.easing(1000));
    }

    @Test public void lateFirstValueRisesFromNoLift() {
        BodyRamp r = new BodyRamp();
        assertEquals(BodyRamp.LATER_MS, r.set(true, BLUE, 0.4f, 0.3f, true, false, 1000), 0f);
        assertEquals(0f, r.lift(1000), 0f);
        assertEquals(0.2f, r.lift(1000 + (long) (BodyRamp.LATER_MS / 2)), 1e-6f);
        assertEquals(0.4f, r.lift(1000 + (long) BodyRamp.LATER_MS), 0f);
        float[] out = new float[3]; r.backdrop(1000, out);
        assertEquals(0.60f, out[2], 0f); // the colour is the measurement's from the start
    }

    @Test public void replacedMeasurementEasesShortDuringTheOpeningLongAfter() {
        BodyRamp r = new BodyRamp();
        r.set(true, BLUE, 0.2f, 0.3f, true, true, 1000);
        assertEquals(BodyRamp.OPENING_MS, r.set(true, GREY, 0.2f, 0.6f, true, true, 1050), 0f);
        assertTrue(r.easing(1100));
        assertFalse(r.easing(1050 + (long) BodyRamp.OPENING_MS));
        assertEquals(BodyRamp.LATER_MS, r.set(true, BLUE, 0.1f, 0.3f, true, false, 3000), 0f);
        assertEquals(0.2f, r.lift(3000), 0f); // from the current value, not a restart
        assertEquals(0.1f, r.lift(3000 + (long) BodyRamp.LATER_MS), 0f);
    }

    @Test public void retargetMidRampStartsFromTheEasedValue() {
        BodyRamp r = new BodyRamp();
        r.set(true, GREY, 0f, 0.5f, false, false, 0);
        r.set(true, GREY, 0.36f, 0.5f, true, false, 1000);
        float mid = r.lift(1180);
        r.set(true, GREY, 0.30f, 0.5f, true, false, 1180);
        assertEquals(mid, r.lift(1180), 1e-6f);
    }

    @Test public void unchangedInputsDoNotRestartTheRamp() {
        BodyRamp r = new BodyRamp();
        r.set(true, GREY, 0.25f, 0.5f, true, false, 1000);
        assertEquals(-1f, r.set(true, GREY, 0.25f, 0.5f, true, false, 1100), 0f);
        assertEquals(1000, r.setAt());
    }

    @Test public void nanP90IsNeverInterpolated() {
        BodyRamp r = new BodyRamp();
        r.set(true, GREY, 0.25f, Float.NaN, false, false, 0);
        r.set(true, GREY, 0.25f, 0.7f, true, false, 1000);
        assertEquals(0.7f, r.bright(1000), 0f);
        r.set(true, GREY, 0.25f, Float.NaN, true, false, 2000);
        assertTrue(Float.isNaN(r.bright(2000)));
    }

    @Test public void unknownClearsAtOnce() {
        BodyRamp r = new BodyRamp();
        assertEquals(-1f, r.set(false, null, 0, 0, true, false, 0), 0f);
        r.set(true, GREY, 0.25f, 0.5f, true, true, 0);
        assertEquals(0f, r.set(false, null, 0, 0, true, false, 10), 0f);
        assertFalse(r.known());
        assertEquals(0f, r.lift(10), 0f);
    }
}
