package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Region;
import android.graphics.RegionIterator;

/**
 * Geometry of the native clock depth effect, all in display pixels (the space of the subject mask,
 * see {@link DepthSource}).
 *
 * <ul>
 *   <li>{@link #OVERLAP}: how far into the subject's height the stretch solver may grow the
 *   figures ({@link DepthSource#relax}).</li>
 *   <li>{@link #glyphHiddenFraction}: legibility guard per glyph, on its painted area.</li>
 *   <li>{@link #local}: the subject in a slot's own coordinates, through the same display transform
 *   the glass backdrop uses.</li>
 * </ul>
 */
final class DepthMask {
    /** Fraction of the subject's height (from its top) that the solver may place figures over. */
    static final float OVERLAP = .30f;
    /** A glyph whose painted area would be hidden beyond this fraction is drawn whole (readable time). */
    static final float MAX_HIDDEN = .55f;

    /**
     * Fraction of a glyph's painted area (its outline in display pixels, not its slot box) that
     * the subject covers.
     */
    static float glyphHiddenFraction(Region subject, Path glyphOnDisplay) {
        android.graphics.RectF bounds = new android.graphics.RectF();
        glyphOnDisplay.computeBounds(bounds, true);
        Rect clip = new Rect();
        bounds.roundOut(clip);
        if (clip.isEmpty()) return 0f;
        Region glyph = new Region();
        glyph.setPath(glyphOnDisplay, new Region(clip));
        long total = area(glyph);
        if (total == 0) return 0f;
        glyph.op(subject, Region.Op.INTERSECT);
        return area(glyph) / (float) total;
    }

    /** {hidden, painted} areas of a glyph outline in display pixels. */
    static long[] glyphAreas(Region subject, Path glyphOnDisplay) {
        android.graphics.RectF bounds = new android.graphics.RectF();
        glyphOnDisplay.computeBounds(bounds, true);
        Rect clip = new Rect();
        bounds.roundOut(clip);
        if (clip.isEmpty()) return new long[] {0, 0};
        Region glyph = new Region();
        glyph.setPath(glyphOnDisplay, new Region(clip));
        long total = area(glyph);
        glyph.op(subject, Region.Op.INTERSECT);
        return new long[] {area(glyph), total};
    }

    /** Accumulate subject, landscape and total painted pixels from one rasterization. */
    static void addCoverage(Path outline, DepthSource.Mask subject, DepthSource.Mask landscape, long[] areas) {
        android.graphics.RectF bounds = new android.graphics.RectF();
        outline.computeBounds(bounds, true);
        Rect clip = new Rect();
        bounds.roundOut(clip);
        if (clip.isEmpty()) return;
        Region glyph = new Region();
        glyph.setPath(outline, new Region(clip));
        addCoverage(glyph, subject, landscape, areas);
    }

    static void addCoverage(Region glyph, DepthSource.Mask subject, DepthSource.Mask landscape, long[] areas) {
        areas[2] += area(glyph);
        areas[0] += covered(glyph, subject);
        areas[1] += covered(glyph, landscape);
    }

    private static long covered(Region glyph, DepthSource.Mask mask) {
        if (mask == null || glyph.quickReject(mask.bounds())) return 0;
        Region cut = new Region(glyph);
        cut.op(mask.subject(), Region.Op.INTERSECT);
        return area(cut);
    }

    /** Whole-clock legibility: occlude every slot when the subject hides at most MAX_HIDDEN of the clock. */
    static boolean groupOccludes(long hidden, long painted) {
        return painted == 0 || hidden <= (long) (painted * (double) MAX_HIDDEN);
    }

    static long area(Region region) {
        long area = 0;
        RegionIterator it = new RegionIterator(region);
        Rect r = new Rect();
        while (it.next(r)) area += (long) r.width() * r.height();
        return area;
    }

    static int rects(Region region) {
        int count = 0;
        RegionIterator it = new RegionIterator(region);
        Rect r = new Rect();
        while (it.next(r)) count++;
        return count;
    }

    static float hiddenFraction(Region subject, Rect box) {
        if (box.isEmpty()) return 0f;
        Region covered = new Region(box);
        covered.op(subject, Region.Op.INTERSECT);
        return area(covered) / (float) ((long) box.width() * box.height());
    }

    /** {@code displayPath} mapped into the space where {@code localToDisplay} starts; null if singular. */
    static Path local(Path displayPath, Matrix localToDisplay) {
        Matrix inverse = new Matrix();
        if (!localToDisplay.invert(inverse)) return null;
        Path local = new Path();
        displayPath.transform(inverse, local);
        return local;
    }

    /** Display box of a local rectangle (axis-aligned bounds). */
    static Rect displayBox(Matrix localToDisplay, float width, float height) {
        android.graphics.RectF box = new android.graphics.RectF(0, 0, width, height);
        localToDisplay.mapRect(box);
        Rect out = new Rect();
        box.roundOut(out);
        return out;
    }

    private DepthMask() {}
}
