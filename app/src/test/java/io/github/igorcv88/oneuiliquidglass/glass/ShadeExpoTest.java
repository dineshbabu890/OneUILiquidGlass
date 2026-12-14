package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;


import org.junit.Test;
public class ShadeExpoTest {
    @Test public void fieldIsExplicitAndBackwardNeutral() {
        assertTrue(Tuning.compiledField("o:30,tm:6"));
        assertFalse(Tuning.compiledField("tm:6,tm:5"));
        for (String old : new String[]{null, "tm:5", "tm:60", "tm:4"}) assertFalse(Tuning.compiledField(old));
        for (float command : new float[]{RegionalTone.FIELD_LIFT, RegionalTone.FIELD_DIM}) {
            assertEquals(64.06f, RegionalTone.encodeField(64.06f, command, false), 0f);
            assertEquals(40f, RegionalTone.encodeField(40f, command, true), 0f);
            assertEquals(command == RegionalTone.FIELD_DIM ? 65.3125f : 65.25f,
                    RegionalTone.encodeField(64.06f, command, true), 0f);
        }
    }
}