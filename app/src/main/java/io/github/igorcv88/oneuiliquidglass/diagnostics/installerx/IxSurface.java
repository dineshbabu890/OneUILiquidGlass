package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

/** Only application dialogs. Popups, activity content and embedded sheets keep the app theme. */
final class IxSurface {
    static boolean operation(String owner) {
        return "com.rosan.installer.ui.activity.InstallerActivity".equals(owner)
                || "com.rosan.installer.ui.activity.UninstallerActivity".equals(owner)
                || "com.rosan.installer.ui.activity.SessionConfirmActivity".equals(owner)
                || "com.rosan.installer.ui.activity.UnarchiveActivity".equals(owner);
    }

    static String role(String kind, int depth, float w, float h, int host, float d, float r, boolean path) {
        if (!"dialog".equals(kind) || host <= 0 || d <= 0 || w > host+1 || w < 104*d
                || (!path && (r <= 0 || 2*r >= Math.min(w,h)-1))) return null;
        if (depth <= 5 && w >= .85f*host && h >= 80*d) return path ? "sheet" : "dialog";
        return null;
    }

    /**
     * Shared separators of one action group, as {x0,y0,x1,y1} quadruples in the container's
     * coordinates. rects are {left,top,right,bottom}. One horizontal hairline spans the whole group
     * between consecutive rows (centred in the gap), and one vertical hairline divides adjacent
     * actions of a row, starting on that horizontal line so the two meet in a single junction.
     * Nothing is drawn around the outside of the group, and no action gets its own box.
     */
    static float[] separators(int[][] rects, float d) { return separators(rects, d, Float.NaN); }

    /**
     * As {@link #separators(int[][], float)}, and with a plate width: one more horizontal line at the
     * top of the first row, dividing content from actions (also over a single action); every
     * horizontal line then spans the plate's inner width, symmetric about its centre with the group's
     * smaller side margin; the first row's vertical lines start on that divider (single junctions).
     */
    static float[] separators(int[][] rects, float d, float plateWidth) {
        boolean divider = plateWidth > 0;
        if (rects == null || rects.length < (divider ? 1 : 2) || !(d > 0)) return new float[0];
        int[][] r = rects.clone();
        java.util.Arrays.sort(r, (p, q) -> p[1] != q[1] ? Integer.compare(p[1], q[1]) : Integer.compare(p[0], q[0]));
        java.util.List<java.util.List<int[]>> rows = new java.util.ArrayList<>();
        for (int[] x : r) {
            java.util.List<int[]> last = rows.isEmpty() ? null : rows.get(rows.size() - 1);
            if (last != null && Math.abs(last.get(0)[1] - x[1]) <= 1) last.add(x);
            else { java.util.List<int[]> row = new java.util.ArrayList<>(); row.add(x); rows.add(row); }
        }
        float left = Integer.MAX_VALUE, right = Integer.MIN_VALUE;
        for (int[] x : r) { left = Math.min(left, x[0]); right = Math.max(right, x[2]); }
        if (divider) {
            float margin = Math.max(0f, Math.min(left, plateWidth - right));
            left = margin;
            right = plateWidth - margin;
        }
        java.util.List<Float> out = new java.util.ArrayList<>();
        float prevBottom = Float.NaN;
        boolean first = true;
        for (java.util.List<int[]> row : rows) {
            row.sort((p, q) -> Integer.compare(p[0], q[0]));
            float top = Integer.MAX_VALUE, bottom = Integer.MIN_VALUE;
            for (int[] x : row) { top = Math.min(top, x[1]); bottom = Math.max(bottom, x[3]); }
            float lineY = Float.NaN;
            if (!Float.isNaN(prevBottom)) lineY = (prevBottom + top) / 2f;
            else if (divider && first) lineY = top;
            first = false;
            if (!Float.isNaN(lineY)) java.util.Collections.addAll(out, left, lineY, right, lineY);
            float inset = Math.min(12 * d, (bottom - top) * .23f);
            for (int i = 1; i < row.size(); i++) {
                float x = (row.get(i - 1)[2] + row.get(i)[0]) / 2f;
                java.util.Collections.addAll(out, x, Float.isNaN(lineY) ? top + inset : lineY, x, bottom - inset);
            }
            prevBottom = bottom;
        }
        float[] a = new float[out.size()];
        for (int i = 0; i < a.length; i++) a[i] = out.get(i);
        return a;
    }

    static boolean action(float width, float height, float parentWidth, float d) {
        return d > 0 && height >= 40*d && height <= 64*d && width >= 2*height
                && width >= .35f*parentWidth && width < parentWidth;
    }
}
