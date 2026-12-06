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

    /** A landscape cut is a vector path, but a hardware clip can quantize its coverage.
     * Isolate only the intersecting slot and remove the ground with an antialiased DST_OUT
     * paint. Subject depth keeps the original clip route. The restore erases the entire
     * slot transaction (native shadow, body and rim) before it is composited over wallpaper. */
    record Cut(int save, int contentSave, Path erase, LandscapeMatte matte, Matrix displayToLocal,
            LandscapeExperiment experiment) {
        String blend() {
            if (experiment != null && experiment.optical() && matte.hasForeground())
                return "foregroundSrcAtop+refinedDstOut";
            if (experiment != null && experiment.refined())
                return experiment.optical() ? "refinedDstOut(noForegroundColors)" : "refinedDstOut";
            return contact() ? "contactSrcAtop+matteDstOut" : "matteDstOut";
        }
        boolean contact() { return experiment == null || experiment.contact(); }
    }

    static Cut beginCut(android.graphics.Canvas canvas, Path local, boolean landscape) {
        return beginCut(canvas, local, landscape, null, null);
    }

    static Cut beginCut(android.graphics.Canvas canvas, Path local, boolean landscape,
            LandscapeMatte matte, Matrix localToDisplay) {
        return beginCut(canvas, local, landscape, matte, localToDisplay,
                landscape ? LandscapeExperiment.B_REFERENCE : null);
    }

    static Cut beginCut(android.graphics.Canvas canvas, Path local, boolean landscape,
            LandscapeMatte matte, Matrix localToDisplay, LandscapeExperiment experiment) {
        if (!landscape || (experiment != null && experiment.nativeClip())) {
            int save = canvas.save();
            try {
                canvas.clipOutPath(local);
                return new Cut(save, -1, null, null, null, landscape ? experiment : null);
            } catch (RuntimeException e) {
                canvas.restoreToCount(save);
                throw e;
            }
        }
        Matrix inverse = new Matrix();
        boolean useMatte = matte != null && localToDisplay.invert(inverse);
        int save = canvas.saveLayer(null, null);
        try {
            return new Cut(save, canvas.save(), local, useMatte ? matte : null, inverse, experiment);
        } catch (RuntimeException e) {
            canvas.restoreToCount(save);
            throw e;
        }
    }

    static void endCut(android.graphics.Canvas canvas, Cut cut, boolean drawn) {
        try {
            if (cut.erase() != null && drawn) {
                canvas.restoreToCount(cut.contentSave());
                if (cut.matte() != null) {
                    cut.matte().composite(canvas, cut.displayToLocal(), cut.contact(), cut.experiment() != null && cut.experiment().refined(),
                            cut.experiment() != null && cut.experiment().optical());
                } else {
                    android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                    paint.setColor(android.graphics.Color.BLACK);
                    paint.setBlendMode(android.graphics.BlendMode.DST_OUT);
                    canvas.drawPath(cut.erase(), paint);
                }
            }
        } finally {
            canvas.restoreToCount(cut.save());
        }
    }

    private DepthMask() {}
}
