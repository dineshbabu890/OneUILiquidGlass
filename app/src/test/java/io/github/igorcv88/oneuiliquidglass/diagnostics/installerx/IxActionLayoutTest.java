package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class IxActionLayoutTest {
    private static final float D = 3f;

    @Test public void onePlusTwoSharesOneHorizontalAndOneVerticalLine() {
        // 1 full-width action, 4dp gap, then two actions side by side with a 4dp gap (MD3 dialogButtons).
        int[][] rects = {{72, 900, 888, 1050}, {72, 1062, 474, 1212}, {486, 1062, 888, 1212}};
        float[] lines = IxSurface.separators(rects, D);
        assertEquals(8, lines.length);
        // Horizontal: the whole group width, centred in the row gap.
        assertArrayEquals(new float[]{72, 1056, 888, 1056}, java.util.Arrays.copyOfRange(lines, 0, 4), 0f);
        // Vertical: centred in the action gap, starting on the horizontal line (single junction).
        assertEquals(480f, lines[4], 0f);
        assertEquals(1056f, lines[5], 0f);
        assertEquals(480f, lines[6], 0f);
        assertEquals(1212f - Math.min(12 * D, 150 * .23f), lines[7], 0.001f);
    }

    @Test public void stackedActionsGetOnlyTheLineBetweenThem() {
        int[][] rects = {{72, 1062, 888, 1212}, {72, 900, 888, 1050}};
        assertArrayEquals(new float[]{72, 1056, 888, 1056}, IxSurface.separators(rects, D), 0f);
    }

    @Test public void singleRowPairIsInsetAtBothEnds() {
        int[][] rects = {{486, 0, 888, 150}, {72, 0, 474, 150}};
        float inset = Math.min(12 * D, 150 * .23f);
        assertArrayEquals(new float[]{480, inset, 480, 150 - inset}, IxSurface.separators(rects, D), 0.001f);
    }

    @Test public void oneActionHasNoSeparator() {
        assertEquals(0, IxSurface.separators(new int[][]{{0, 0, 10, 10}}, D).length);
        assertEquals(0, IxSurface.separators(null, D).length);
    }

    @Test public void everyPrimaryLabelOfTheInstallerIsAccent() {
        // InstallStateUiMapper.buttonTextId values: a gap here renders the primary action neutral.
        for (String label : new String[]{"install", "upgrade", "reinstall", "install_anyway", "unarchive"})
            assertEquals(label, IxActions.ACCENT, IxActions.roleOf(label));
    }

    @Test public void navigationIsNeutralAndRemovalIsError() {
        for (String label : new String[]{"cancel", "close", "previous", "finish", "menu", "install_choice"})
            assertEquals(label, IxActions.NEUTRAL, IxActions.roleOf(label));
        assertEquals(IxActions.ERROR, IxActions.roleOf("uninstall"));
        assertEquals(IxActions.ERROR, IxActions.roleOf("uninstall_archive"));
        assertEquals(IxActions.UNMAPPED, IxActions.roleOf("update"));
    }
}
