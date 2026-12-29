package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.Test;

/**
 * PR 233 final round: the open shade's in-session revisions (ShadePerceptualPolicy) are sampled on the
 * policy's clock, traced per sample, and applied as one animated transition: veil, body lift and the
 * text swap at the veil's midpoint over BodyRamp.LATER_MS, the panel dim held for the opening.
 */
public class ShadeRevisionTransitionTest {
    private static String source() throws Exception {
        return new String(Files.readAllBytes(Paths.get(
                "src/main/java/io/github/igorcv88/oneuiliquidglass/hooks/HeadsUpHooks.java")), "UTF-8");
    }

    private static String method(String src, String signature) {
        int at = src.indexOf(signature);
        assertTrue(signature, at >= 0);
        int depth = 0, i = src.indexOf('{', at);
        for (int j = i; j < src.length(); j++) {
            char c = src.charAt(j);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return src.substring(at, j + 1);
        }
        throw new AssertionError(signature);
    }

    @Test public void revisionRampMatchesTheBodyEase() {
        assertEquals((long) io.github.igorcv88.oneuiliquidglass.glass.BodyRamp.LATER_MS, HeadsUpHooks.REVISION_RAMP_MS);
        assertTrue("the opening's own ramp is unchanged", HeadsUpHooks.REVISION_RAMP_MS > 180);
    }

    @Test public void aRevisionRampsAndSwapsTheTextAtItsMidpoint() throws Exception {
        String setTone = method(source(), "void setTone(float luma, boolean transition, Material decision)");
        assertTrue(setTone.contains("boolean revision = shade && decision != null && transition && !lockedShadeOpening()\n"
                + "                    && \"legibility\".equals(shadeGridState);"));
        assertTrue(setTone.contains("applyMeasuredVeil(veil, revision ? REVISION_RAMP_MS : VEIL_RAMP_MS)"));
        // A shade decision that ramps keeps its swap for the midpoint (flushPendingSwap at fraction 0.5).
        assertTrue(setTone.contains("if (!ramped || !shade || lockedShadeOpening() || decision == null) flushPendingSwap();"));
        String ramp = method(source(), "boolean applyMeasuredVeil(int veil, long duration)");
        assertTrue(ramp.contains("a.setDuration(duration);"));
        assertTrue(ramp.contains("if (an.getAnimatedFraction() >= 0.5f) { flushPendingSwap(); flushLightStyle(); }"));
    }

    @Test public void theUnlockedShadeSamplesOnThePolicyClockAndOnTaskChanges() throws Exception {
        String src = source();
        assertTrue(method(src, "private long unlockedResampleInterval(long now)")
                .contains("BackdropEvents.burst(now) ? BURST_RESAMPLE_MS : shadePolicy.nextSampleMs()"));
        String resample = method(src, "private void resampleShade()");
        assertEquals(2, resample.split("locked \\? resampleInterval\\(now\\) : unlockedResampleInterval\\(now\\)", -1).length - 1);
        String changed = method(src, "private void backdropChanged()");
        assertFalse("task changes reach the unlocked shade too", changed.contains("lockedOpenings == shadeOpens &&"));
        assertTrue(changed.contains("resampleShade();"));
    }

    @Test public void everySampleIsTracedAndBothInksAreOffered() throws Exception {
        String update = method(source(), "private void updateShadeGrid(ToneGrid grid, String source, boolean light)");
        assertTrue(update.contains("ShadeTone.oppositeFor(grid.whole(), current.material, true)"));
        assertTrue(update.contains("shadePolicy.offer(sample, proposal, opposite, model)"));
        assertTrue(update.contains("Probe.log(\"SHADE_POLICY_SAMPLE\""));
    }

    @Test public void thePanelDimIsHeldThroughARevision() throws Exception {
        String adopt = method(source(), "private void adoptGrid(ToneGrid grid, String state, boolean scene, Material accepted)");
        assertTrue(adopt.contains("else if (!\"legibility\".equals(state)) {\n            dimByNeed = false;\n            panelDim("));
    }
}
