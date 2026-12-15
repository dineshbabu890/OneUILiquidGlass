package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class IxProgressTest {
    private static final int[] LENGTHS = {10, 40, 10, 40}, COLORS = {1, 2, 3, 4};

    @Test public void totalKeptColourOfTheCurrentStage() {
        assertArrayEquals(new int[] {100, 1}, IxProgress.merged(LENGTHS, COLORS, 0));
        assertArrayEquals(new int[] {100, 2}, IxProgress.merged(LENGTHS, COLORS, 10));
        assertArrayEquals(new int[] {100, 3}, IxProgress.merged(LENGTHS, COLORS, 55));
        assertArrayEquals(new int[] {100, 4}, IxProgress.merged(LENGTHS, COLORS, 99));
        assertArrayEquals(new int[] {100, 4}, IxProgress.merged(LENGTHS, COLORS, 100));
    }
}
