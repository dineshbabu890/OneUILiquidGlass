package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class IxProgressTest {
    private static final int[] LENGTHS = {1, 4, 1, 4}, COLORS = {1, 2, 3, 4};

    @Test public void totalKeptColourOfTheCurrentStageAndTerminalFailures() {
        assertArrayEquals(new int[] {10, 1}, IxProgress.merged(LENGTHS, COLORS, 0));
        // End of stage 0 (e.g. InstallResolvedFailed at progress=1) preserves stage 0's error colour.
        assertArrayEquals(new int[] {10, 1}, IxProgress.merged(LENGTHS, COLORS, 1));
        assertArrayEquals(new int[] {10, 2}, IxProgress.merged(LENGTHS, COLORS, 3));
        // End of stage 2 (e.g. InstallAnalysedFailed at progress=6) preserves stage 2's error colour.
        assertArrayEquals(new int[] {10, 3}, IxProgress.merged(LENGTHS, COLORS, 6));
        assertArrayEquals(new int[] {10, 4}, IxProgress.merged(LENGTHS, COLORS, 9));
        assertArrayEquals(new int[] {10, 4}, IxProgress.merged(LENGTHS, COLORS, 10));
    }
}
