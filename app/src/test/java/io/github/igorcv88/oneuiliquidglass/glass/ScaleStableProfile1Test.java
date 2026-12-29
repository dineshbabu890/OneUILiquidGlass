package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.Test;

/**
 * Verifies the optics-34 scale-invariant profile-1 carrier shared between
 * {@link BackgroundBlurBridge} and {@code sfhook/refract.h}.
 */
public class ScaleStableProfile1Test {
    private static float[] uniform(float r) {
        return new float[]{r, r, r, r, r, r, r, r};
    }

    private static Tuning tuningWithOptics(int optics) throws Exception {
        java.lang.reflect.Constructor<Tuning> ctor = Tuning.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Tuning t = ctor.newInstance();
        java.lang.reflect.Field f = Tuning.class.getDeclaredField("sfOptics");
        f.setAccessible(true);
        f.setInt(t, optics);
        return t;
    }

    private static String readRepoFile(String rel) throws Exception {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null && !Files.isRegularFile(p.resolve("sfhook/refract.h"))) p = p.getParent();
        assertTrue("repository root found", p != null);
        return new String(Files.readAllBytes(p.resolve(rel)), StandardCharsets.UTF_8);
    }

    @Test public void ratioRoundTripsStrengthWithinToleranceAcrossScales() {
        for (float k = 0.1f; k <= 1.201f; k += 0.11f) {
            float ratio = BackgroundBlurBridge.profile1ScaleRatio(k);
            assertTrue("inside shader guard window: " + ratio, ratio >= 0.9858f && ratio <= 0.9922f);
            assertTrue("strictly below uniform 1.0", ratio < 1.0f);
            for (float scale : new float[]{0.86f, 0.93f, 0.995f, 1.0f, 1.02f, 1.12f}) {
                float tl = 72.37f * scale;
                float tr = (72.37f * ratio) * scale;
                float rr = tr / tl;
                float decoded = 2.1f + 1.1f * Math.max(0f, Math.min(1f, (0.992f - rr) / 0.006f));
                assertEquals("k=" + k + " scale=" + scale, 2.0f + k, decoded, 1e-4f);
            }
        }
        assertEquals(0.992f, BackgroundBlurBridge.profile1ScaleRatio(-5f), 0f);
        assertEquals(0.986f, BackgroundBlurBridge.profile1ScaleRatio(5f), 0f);
    }

    @Test public void gatingProtectsLegacyBinariesAndOtherSurfaces() throws Exception {
        Tuning oldSf = tuningWithOptics(33);
        Tuning newSf = tuningWithOptics(34);
        float[] r = uniform(72f);

        assertFalse("old SF", BackgroundBlurBridge.useScaleStableProfile1(oldSf, 1, false, false, false, r, 1080, 240));
        assertTrue("eligible wide profile-1 card", BackgroundBlurBridge.useScaleStableProfile1(newSf, 1, false, false, false, r, 1080, 240));
        assertFalse("profile 0", BackgroundBlurBridge.useScaleStableProfile1(newSf, 0, false, false, false, r, 1080, 240));
        assertFalse("profile 2", BackgroundBlurBridge.useScaleStableProfile1(newSf, 2, false, false, false, r, 1080, 240));
        assertFalse("refract", BackgroundBlurBridge.useScaleStableProfile1(newSf, 1, true, false, false, r, 1080, 240));
        assertFalse("pill", BackgroundBlurBridge.useScaleStableProfile1(newSf, 1, false, true, false, r, 1080, 240));
        assertFalse("nowBar", BackgroundBlurBridge.useScaleStableProfile1(newSf, 1, false, false, true, r, 1080, 240));
        assertFalse("narrow", BackgroundBlurBridge.useScaleStableProfile1(newSf, 1, false, false, false, r, 180, 240));
        assertFalse("short", BackgroundBlurBridge.useScaleStableProfile1(newSf, 1, false, false, false, r, 1080, 72));
        float[] asym = new float[]{72f, 72f, 72f, 72f, 16f, 16f, 16f, 16f};
        assertFalse("grouped asymmetric card", BackgroundBlurBridge.useScaleStableProfile1(newSf, 1, false, false, false, asym, 1080, 240));
    }

    @Test public void shaderAndJavaContractsMatch() throws Exception {
        String r = readRepoFile("sfhook/refract.h");
        assertTrue(r.contains("#define OULG_OPTICS_VERSION \"34\""));
        assertTrue(r.contains("oulg_d.x < 0.08 && oulg_d.y < 0.08"));
        assertTrue(r.contains("oulg_p1_rr >= 0.9858 && oulg_p1_rr <= 0.9922"));
        assertTrue(r.contains("abs(radii_x.x - radii_x.w) < 0.0005 && abs(radii_x.y - radii_x.z) < 0.0005"));
    }
}
