package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import io.github.igorcv88.oneuiliquidglass.config.EnergyGovernor;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import io.github.igorcv88.oneuiliquidglass.glass.EnergyPolicy;
import java.util.List;
import org.junit.Test;

public class ClockContractTest {
    interface Contract { Object getClockView(int type); }
    static final class Family implements Contract {
        public String getClockView(int type) { return "clock"; }
        public String getClockView(int type, boolean measurement) { return "measurement"; }
    }

    @Test public void resolvesCovariantMethodWithoutTouchingBridgeOrSibling() throws Exception {
        assertEquals(String.class, ClockContract.method(Family.class, "getClockView",
                String.class, int.class).getReturnType());
        assertThrows(NoSuchMethodException.class, () ->
                ClockContract.method(Family.class, "getClockView", Object.class, int.class));
        assertThrows(NoSuchMethodException.class, () ->
                ClockContract.method(Family.class, "getClockView", String.class, boolean.class));
    }

    @Test public void rejectsAbsentOrParentOwnedImplementation() {
        ClassLoader parentOnly = new ClassLoader(getClass().getClassLoader()) {};
        assertThrows(ClassNotFoundException.class, () -> ClockContract.owned(parentOnly, Family.class.getName()));
        assertThrows(ClassNotFoundException.class, () -> ClockContract.owned(parentOnly, "fixture.NotPresent"));
    }

    @Test public void admitsOnlyCompleteFirmwareIdentity() {
        assertTrue(ClockContract.supports("SM-S938B", ClockContract.FINGERPRINT, 37));
        assertFalse(ClockContract.supports("SM-S938U", ClockContract.FINGERPRINT, 37));
        assertFalse(ClockContract.supports("SM-S938B", ClockContract.FINGERPRINT, 36));
        assertFalse(ClockContract.supports("SM-S938B", ClockContract.FINGERPRINT.replace("DZIF", "DZIG"), 37));
    }

    @Test public void settingsAreIndependentlyOptInAndRespectLockscreenEnergyPause() {
        for (String flag : List.of(ProductFlags.CLOCK_GLASS, ProductFlags.CLOCK_ADAPTIVE,
                ProductFlags.CLOCK_FILL, ProductFlags.CLOCK_GEOMETRY, ProductFlags.CLOCK_DEPTH)) {
            assertTrue(ProductFlags.known(flag));
            assertFalse(ProductFlags.defaultEnabled(flag));
            assertTrue(EnergyGovernor.suspended(EnergyPolicy.BIT_KEYGUARD, flag));
            assertFalse(EnergyGovernor.suspended(EnergyPolicy.BIT_SHADE, flag));
        }
    }

    @Test public void roundedPresetKeepsAxisCompatibilityAndRejectsCorruptRatios() {
        assertEquals(804, AdaptiveClock.roundedType(801, false));
        assertEquals(805, AdaptiveClock.roundedType(802, true));
        assertEquals(AdaptiveClock.SAME_FAMILY, AdaptiveClock.roundedType(804, false));
        // Apple style is independent of the Samsung font chosen before (device: 503, 814).
        assertEquals(804, AdaptiveClock.roundedType(700, false));
        assertEquals(805, AdaptiveClock.roundedType(812, true));
        assertTrue(AdaptiveClock.validHeights(null));
        assertTrue(AdaptiveClock.validHeights(List.of(1f, 1.2f, 1.1f, 1.25f)));
        assertFalse(AdaptiveClock.validHeights(List.of(1f, Float.NaN)));
        assertFalse(AdaptiveClock.validHeights(List.of(.9f)));
        assertFalse(AdaptiveClock.validHeights(List.of(1f, 1f, 1f, 1f, 1f, 1f)));
    }
}
