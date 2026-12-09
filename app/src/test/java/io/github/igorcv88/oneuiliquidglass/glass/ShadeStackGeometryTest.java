package io.github.igorcv88.oneuiliquidglass.glass;

import org.junit.Test;
import static org.junit.Assert.*;

public class ShadeStackGeometryTest {
    @Test public void unionUsesCurrentVisibleRowsRegardlessOfCallbackOrder() {
        int[][] visible = {{1224, 1935}, {1410, 2121}, {204, 2910}};
        int[] forward = new int[2], reverse = new int[2];
        for (int[] row : visible) CardBasis.union(forward, row[0], row[1]);
        for (int i = visible.length - 1; i >= 0; i--) {
            CardBasis.union(reverse, visible[i][0], visible[i][1]);
        }
        assertArrayEquals(new int[]{204, 2910}, forward);
        assertArrayEquals(forward, reverse);
        CardBasis.Geometry geometry = new CardBasis.Geometry();
        assertFalse(geometry.observe(60, forward[0], forward[1], 10));
        assertTrue(geometry.observe(60, reverse[0], reverse[1], 1_000));
    }

    @Test public void scrollAndResizeInvalidateBothEdges() {
        CardBasis.Geometry geometry = new CardBasis.Geometry();
        assertFalse(geometry.observe(60, 204, 2910, 10));
        assertTrue(geometry.observe(60, 204, 2910, 160));
        assertFalse(geometry.observe(60, 1224, 1935, 161));
        assertFalse(geometry.observe(60, 1410, 2121, 175));
        assertFalse(geometry.observe(60, 1410, 1935, 200));
        assertTrue(geometry.observe(60, 1410, 1935, 350));
        assertFalse(geometry.observe(61, 1410, 1935, 351));
    }

    @Test public void capturedBandsCrossTheUnchangedClassifierThreshold() {
        assertFalse(VeilMath.classify(0.585f, false, 0.48f, 0.62f));
        assertTrue(VeilMath.classify(0.634f, false, 0.48f, 0.62f));
        assertTrue(VeilMath.classify(0.90f, false, 0.48f, 0.62f));
        assertFalse(VeilMath.classify(0.14f, true, 0.48f, 0.62f));
    }

    @Test public void clipExcludesFullyHiddenRows() {
        int[] rows = {1224, 1935};
        assertTrue(CardBasis.clip(rows, 1400, 1600));
        assertArrayEquals(new int[]{1400, 1600}, rows);
        assertFalse(CardBasis.clip(rows, 1935, 2121));
    }
}
