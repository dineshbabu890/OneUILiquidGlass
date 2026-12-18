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

    @Test public void plateDividerSeparatesContentFromASingleAction() {
        // One action inset 72 px in a 960 px plate: the divider at its top, plate inner width.
        assertArrayEquals(new float[]{72, 900, 888, 900},
                IxSurface.separators(new int[][]{{72, 900, 888, 1050}}, D, 960), 0f);
    }

    @Test public void plateDividerAndRowLinesShareTheSymmetricInnerWidth() {
        // Two stacked actions, left margin 72, right margin 80: both lines use the smaller (72).
        int[][] rects = {{72, 900, 880, 1050}, {72, 1062, 880, 1212}};
        float[] lines = IxSurface.separators(rects, D, 960);
        assertArrayEquals(new float[]{72, 900, 888, 900, 72, 1056, 888, 1056}, lines, 0f);
    }

    @Test public void sideBySideActionsMeetTheDividerInOneJunction() {
        int[][] rects = {{72, 900, 474, 1050}, {486, 900, 888, 1050}};
        float[] lines = IxSurface.separators(rects, D, 960);
        assertArrayEquals(new float[]{72, 900, 888, 900, 480, 900, 480, 1050 - Math.min(12 * D, 150 * .23f)}, lines, 0.001f);
    }

    @Test public void mixedLayoutKeepsEveryJunction() {
        int[][] rects = {{72, 900, 888, 1050}, {72, 1062, 474, 1212}, {486, 1062, 888, 1212}};
        float[] lines = IxSurface.separators(rects, D, 960);
        assertEquals(12, lines.length);
        assertArrayEquals(new float[]{72, 900, 888, 900, 72, 1056, 888, 1056}, java.util.Arrays.copyOfRange(lines, 0, 8), 0f);
        assertEquals(1056f, lines[9], 0f);
    }
}
