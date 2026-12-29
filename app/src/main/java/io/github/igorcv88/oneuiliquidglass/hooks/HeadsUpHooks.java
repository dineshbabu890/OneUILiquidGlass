package io.github.igorcv88.oneuiliquidglass.hooks;

import io.github.igorcv88.oneuiliquidglass.glass.DimRamp;

import android.content.res.Configuration;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ImageView;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowManager;
import android.view.ViewTreeObserver;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Perf;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.diagnostics.WindowSurvey;
import io.github.igorcv88.oneuiliquidglass.diagnostics.P3DisplayProbe;
import io.github.igorcv88.oneuiliquidglass.glass.Backdrop;
import io.github.igorcv88.oneuiliquidglass.glass.BackdropMotion;
import io.github.igorcv88.oneuiliquidglass.glass.CardBasis;
import io.github.igorcv88.oneuiliquidglass.glass.ShadePerceptualPolicy;
import io.github.igorcv88.oneuiliquidglass.glass.BackgroundBlurBridge;
import io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver;
import io.github.igorcv88.oneuiliquidglass.diagnostics.LiveRenderProbe;
import io.github.igorcv88.oneuiliquidglass.glass.CaptureBackdrop;
import io.github.igorcv88.oneuiliquidglass.glass.CaptureHub;
import io.github.igorcv88.oneuiliquidglass.glass.GridBackdrop;
import io.github.igorcv88.oneuiliquidglass.glass.HybridBackdrop;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;
import io.github.igorcv88.oneuiliquidglass.glass.RegionalTone;
import io.github.igorcv88.oneuiliquidglass.glass.WallpaperBackdrop;
import io.github.igorcv88.oneuiliquidglass.glass.SemBlurBridge;
import io.github.igorcv88.oneuiliquidglass.glass.SharedBackdrop;
import io.github.igorcv88.oneuiliquidglass.glass.ShadeTone;
import io.github.igorcv88.oneuiliquidglass.glass.ToneGrid;
import io.github.igorcv88.oneuiliquidglass.glass.Material;
import io.github.igorcv88.oneuiliquidglass.glass.GlassDrawable;
import io.github.igorcv88.oneuiliquidglass.glass.GlassSpec;
import io.github.igorcv88.oneuiliquidglass.glass.P3EdgeSelection;
import io.github.igorcv88.oneuiliquidglass.glass.P3ModeBus;
import io.github.igorcv88.oneuiliquidglass.glass.ShadeColorReconcile;
import io.github.igorcv88.oneuiliquidglass.glass.NotificationEdgeLineGain;
import io.github.igorcv88.oneuiliquidglass.glass.CornerGeometry;
import io.github.igorcv88.oneuiliquidglass.glass.PanelStructTag;
import io.github.igorcv88.oneuiliquidglass.hooks.ongoing.LiveSurfaceHooks.CardInk;
import io.github.igorcv88.oneuiliquidglass.hooks.ongoing.MediaArtGlass;

public final class HeadsUpHooks {
    private static final String ROW = "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow";
    private static final String BACKGROUND = "com.android.systemui.statusbar.notification.row.NotificationBackgroundView";
    private final ClassLoader loader;
    private volatile boolean enabled;
    private final LockShortcutBlur shortcutBlur = new LockShortcutBlur();
    private boolean configPending;
    // A background View owns its State through its attach listener. This is just an index:
    // a strong value could retain the weak key through tracked child Views or the row entry.
    // Snapshots and lookups must tolerate callbacks arriving from other hook threads.
    private final WeakIdentityMap<View, WeakReference<State>> states = new WeakIdentityMap<>();

    private State registeredState(View view) {
        WeakReference<State> ref = states.get(view);
        return ref == null ? null : ref.get();
    }
    private final ShadePerceptualPolicy shadePolicy = new ShadePerceptualPolicy();
    private ShadeDecision acceptedShadeDecision;
    /**
     * PR239 WP3: the one Shade ink decision (ShadeInkPolicy) of the unlocked opening: polarity,
     * secondary opacity and one field direction for all eligible cards.
     */
    private final io.github.igorcv88.oneuiliquidglass.glass.ShadeInkState inkState =
            new io.github.igorcv88.oneuiliquidglass.glass.ShadeInkState();
    private long inkLoggedAt;
    /** The ink-relevant configuration the current plan was acquired with (a change re-plans, once). */
    private String inkPlanKey = "";
    /** Media rows by structure, cached per opening (a row's media role does not change while open). */
    private final java.util.Map<View, Boolean> mediaRows = new java.util.WeakHashMap<>();
    private int mediaRowsGeneration = -1;
    /** PR240: the ink endorsed by the last opening's resting evidence, over its scene (between openings). */
    private io.github.igorcv88.oneuiliquidglass.glass.ShadeInkMemory inkMemory;
    /** The fixed-viewport lattice and unit count of this opening's endorsing capture (null: none yet). */
    private io.github.igorcv88.oneuiliquidglass.glass.ShadeBackdropBaseline endorsedLattice;
    private int endorsedUnits;
    /** The memory's verdict at this opening's acquisition (logs). */
    private String inkMemoryNote = "none";
    /** Last evidence population (SHADE_INK_EVIDENCE): measured, projected, merged, unknown. */
    private String inkPopulation = "none";
    private String inkPlaceQuality = "none";
    private boolean usableFieldEvidence() {
        var decision = inkState.last();
        return decision != null && !"noEvidence".equals(decision.reason())
                && !"insufficient".equals(decision.reason()) && !decision.cards().isEmpty();
    }

    private boolean fieldReady;

    private static boolean inkRoute() { return Tuning.get().shadeInkOnly; }
    /** Only enable the field when the compositor advertises its exact protocol. */
    private static boolean inkCorrectionAllowed() {
        Tuning t = Tuning.get();
        return t.shadeExceptional && t.sfShadeField;
    }
    /** The inputs a plan depends on beyond the backdrop: changing one is an explicit re-plan. */
    private static String inkConfigKey() {
        Tuning t = Tuning.get();
        return t.shadeInkOnly + "/" + t.shadeExceptional + "/" + t.sfShadeField + "/" + ShadeTone.lightText();
    }
    /** Whether {@code row} hosts the media player (structure, cached for the opening). */
    private boolean mediaRow(View row) {
        if (row == null) return false;
        if (mediaRowsGeneration != shadeOpens) { mediaRows.clear(); mediaRowsGeneration = shadeOpens; }
        Boolean known = mediaRows.get(row);
        if (known != null) return known || MediaArtGlass.shadeArtAlpha(row) < .999f;
        boolean m = MediaArtGlass.shadeMediaRow(row);
        mediaRows.put(row, m);
        return m || MediaArtGlass.shadeArtAlpha(row) < .999f;
    }

    private static ShadePerceptualPolicy.Sample shadeSample(ToneGrid grid) {
        float mean = grid.whole();
        float bright = grid.wholeBright();
        float[] rgb = new float[3];
        if (!grid.wholeColor(rgb)) java.util.Arrays.fill(rgb, mean);
        return new ShadePerceptualPolicy.Sample(grid.takenAt, mean, bright >= 0f ? bright : mean,
                rgb[0], rgb[1], rgb[2]);
    }

    /**
     * PR 235 R5i: the whole-viewport sample with the legibility basis of the stack's predictable
     * region ({@link #stackRegion}); the whole viewport alone when the region is not known (R5g).
     * One decision for every card; the optical weight and illumination stay whole-viewport. R5j: the
     * basis is the area share shadeveilshare (default 0.50, the stack's typical area); the cards' plates
     * protect text over the rest.
     */
    private ShadePerceptualPolicy.Sample shadeSample(ToneGrid grid, int[] region) {
        ShadePerceptualPolicy.Sample s = shadeSample(grid);
        ShadePerceptualPolicy.Legibility l = region == null ? null
                : io.github.igorcv88.oneuiliquidglass.glass.ShadeSpatialContrast.aggregate(
                        io.github.igorcv88.oneuiliquidglass.glass.ShadeSpatialContrast.stack(grid, region),
                        Tuning.get().shadeVeilShare);
        return l == null ? s : s.with(l);
    }
    /** R5i: how the last {@link #stackRegion} was found (SHADE_SPATIAL). */
    private String stackSource = "none";

    /**
     * One eligible stack row of the last {@link #stackRegion} walk: identity, order and geometry
     * from the same walk (never re-matched by height). {@code top}: its screen top as the evidence
     * reads it (the native walk's resting place during the opening, its place once still).
     */
    private static final class StackRow {
        final View view;
        final boolean media;
        final int drawn, nowTop;
        int top;
        StackRow(View view, boolean media, int drawn, int nowTop) {
            this.view = view; this.media = media; this.drawn = drawn; this.nowTop = nowTop; this.top = nowTop;
        }
    }
    private final List<StackRow> stackSnapshot = new ArrayList<>();
    /** Where a stack row can be seen (screen l, t, r, b), and the stack's screen left. */
    private int[] stackViewport;
    private int stackLeft;
    /** The snapshot's tops are the native walk's resting places (the rows are not still yet). */
    private boolean stackAtRest;
    /** Which native parameters the resting walk read (SHADE_STACK_PROJECTION, SHADE_INK_*). */
    private String stackRestSource = "none";
    /** Per opening: the resting tops projected per row key, and when the stack was seen still. */
    private final java.util.Map<Long, Integer> projectedTops = new java.util.HashMap<>();
    private int projectionGeneration = -1;
    private boolean stackSettled, projectionLogged;
    private String stackStillSig = "";
    private long stackStillAt;
    /** StackScrollAlgorithm's section test, resolved once (null: not found). */
    private java.lang.reflect.Method beginsSection;
    private boolean beginsSectionResolved;

    /**
     * PR 235 R5i: where the stack's text can be, read from the live stack at the time of the decision:
     * the stack container's layout top (translations removed: the opening's slide is not where the
     * cards rest), leading media rows skipped (their art owns their ink), and the summed layout heights
     * of the rows below, clipped to the container; horizontally the text column (12-88% of its width).
     * Positions of individual cards and anything from an earlier session are never used, so a list
     * added to, removed from, reordered or scrolled gives the same region for the same content height.
     * Null (the whole viewport decides, R5g) when the stack is not found or the grid has no cells.
     *
     * <p>PR240: one walk records every eligible row (identity, order, drawn height, media role). On
     * the ink route the rows' places come from the native walk at rest ({@link #nativeRest}: the
     * resting top padding, the first-row inset and the section gap SystemUI applies) until the stack
     * has been seen still in this opening; then from where they are.</p>
     */
    private int[] stackRegion(ToneGrid grid) {
        stackSnapshot.clear();
        stackViewport = null;
        stackAtRest = false;
        if (grid == null || !grid.spatial()) { stackSource = "bands"; return null; }
        ViewGroup stack = null;
        for (State st : stateSnapshot()) {
            if (st.pill) continue;
            View r = st.row.get();
            if (r == null || !r.isAttachedToWindow()) continue;
            ViewParent p = r.getParent();
            if (p instanceof ViewGroup && p.getClass().getName().contains("StackScroll")) { stack = (ViewGroup) p; break; }
        }
        if (stack == null || stack.getWidth() <= 0) { stackSource = "noStack"; return null; }
        int[] xy = new int[2];
        stack.getLocationOnScreen(xy);
        float translation = 0f;
        for (ViewParent p = stack; p instanceof View; p = p.getParent()) translation += ((View) p).getTranslationY();
        int top = xy[1] - Math.round(translation) + stack.getPaddingTop();
        int bottom = xy[1] - Math.round(translation) + stack.getHeight() - stack.getPaddingBottom();
        long content = 0;
        int rows = 0, media = 0;
        boolean leading = true, anyVisible = false;
        int lastBottom = Integer.MIN_VALUE;
        for (int i = 0; i < stack.getChildCount(); i++) {
            View c = stack.getChildAt(i);
            if (rowClass != null && rowClass.isInstance(c) && c.getVisibility() == View.VISIBLE && c.getHeight() > 0) { anyVisible = true; break; }
        }
        // PR239 C: the region starts at the first text row's place in the stack (its layout top plus
        // the stack algorithm's translation, this session), not at the container's top (y=0).
        int containerTop = top, stackOrigin = xy[1] - Math.round(translation);
        int childCount = stack.getChildCount();
        int[] rowTops = new int[childCount], rowHeights = new int[childCount];
        boolean[] rowMedia = new boolean[childCount];
        int eligible = 0;
        for (int i = 0; i < childCount; i++) {
            View c = stack.getChildAt(i);
            if (c.getVisibility() == View.GONE || rowClass == null || !rowClass.isInstance(c) || c.getHeight() <= 0) continue;
            if (!io.github.igorcv88.oneuiliquidglass.glass.CardBasis.stackRowEligible(c.getVisibility() == View.VISIBLE, anyVisible)) continue;
            Object actual = Reflect.read(c, "mActualHeight");
            int drawn = io.github.igorcv88.oneuiliquidglass.glass.CardBasis.stackRowHeight(
                    c.getHeight(), actual instanceof Integer ? (Integer) actual : 0);
            Object clipTopObj = Reflect.read(c, "mClipTopAmount");
            int clipTop = clipTopObj instanceof Integer ? Math.max(0, (Integer) clipTopObj) : 0;
            if (drawn - clipTop <= 0) continue;
            boolean isMedia = mediaRow(c);
            int rowTop = stackOrigin + c.getTop() + Math.round(c.getTranslationY());
            rowTops[eligible] = rowTop;
            rowHeights[eligible] = drawn;
            rowMedia[eligible] = isMedia;
            stackSnapshot.add(new StackRow(c, isMedia, drawn, rowTop));
            eligible++;
            if (isMedia) {
                if (leading) media++;
                continue;
            }
            if (leading) top = Math.max(containerTop, rowTop);
            leading = false;
            content += drawn;
            lastBottom = Math.max(lastBottom, rowTop + drawn);
            rows++;
        }
        boolean overlapping = !anyVisible
                || io.github.igorcv88.oneuiliquidglass.glass.CardBasis.rowsOverlapping(rowTops, rowHeights, eligible);
        boolean ink = inkRoute();
        if (ink) observeStill(overlapping);
        // WP3 resting geometry: during initial acquisition the rows are still invisible and stacked
        // at collapsed translations (e.g. ty=4, 144, 144, 144). Derive their resting band from the
        // native stack algorithm's AmbientState.mTopPadding + mPaddingBetweenElements + mActualHeight.
        // PR240 (ink route): plus the first-row inset and the section gaps, until the stack is still.
        boolean restingUsed = false;
        // PR240 R3: SystemUI's own layout, when the rows are laid out (at rest, or before the first
        // draw when the opening only offsets the stack): its section gap is learnt (mGapHeight read 0
        // on the device while the real gap after media was 36 px) and, before the stack is still,
        // the rows' resting places are taken from it directly.
        io.github.igorcv88.oneuiliquidglass.glass.CardBasis.SectionObservation laid = null;
        if (ink && !overlapping && eligible > 1 && (stackSettled || !anyVisible)) {
            laid = io.github.igorcv88.oneuiliquidglass.glass.CardBasis.observeSections(rowTops, rowHeights,
                    sectionStarts(eligible, false), eligible, rowGap(stack));
            if (laid != null && laid.boundaries() > 0) {
                learnedSectionGap = laid.sectionGap();
                sectionFlagsAgree = laid.flagsAgree();
            }
        }
        if (rows > 0 && (overlapping || (ink && !stackSettled))) {
            io.github.igorcv88.oneuiliquidglass.glass.CardBasis.Rest rest = nativeRest(stack, stackOrigin, ink);
            boolean[] begins = ink ? sectionStarts(eligible) : null;
            int[] tops = new int[eligible];
            if (laid != null) {
                io.github.igorcv88.oneuiliquidglass.glass.CardBasis.layoutRowTops(rest, rowTops, rowHeights, eligible, tops);
                stackRestSource += " place=layout";
            } else {
                io.github.igorcv88.oneuiliquidglass.glass.CardBasis.restingRowTops(rest, begins, rowHeights, eligible, tops);
                if (ink) stackRestSource += " place=walk";
            }
            int[] resting = io.github.igorcv88.oneuiliquidglass.glass.CardBasis.textBand(
                    tops, rowHeights, rowMedia, eligible, bottom);
            if (resting != null) {
                top = Math.max(containerTop, resting[0]);
                bottom = Math.min(bottom, resting[1]);
                restingUsed = true;
                for (int i = 0; i < eligible; i++) {
                    stackSnapshot.get(i).top = tops[i];
                    if (ink) projectedTops.put((long) System.identityHashCode(stackSnapshot.get(i).view), tops[i]);
                }
            }
        }
        if (!restingUsed) {
            // The last text row's drawn bottom, gaps between rows included.
            bottom = (int) Math.min(bottom, Math.max(top + content, lastBottom));
        }
        stackAtRest = restingUsed;
        stackLeft = xy[0];
        stackViewport = new int[]{xy[0], Math.max(grid.top, stackOrigin), xy[0] + stack.getWidth(),
                Math.min(grid.bottom(), stackOrigin + stack.getHeight())};
        if (ink && stackSettled && !projectionLogged) logProjection();
        if (rows == 0 || bottom <= top) { stackSource = "empty rows=" + rows; return null; }
        int left = xy[0] + Math.round(stack.getWidth() * .12f), right = xy[0] + Math.round(stack.getWidth() * .88f);
        stackSource = (restingUsed ? "stack-resting" : "stack") + " rows=" + rows + " media=" + media
                + " region=" + left + "," + top + "," + right + "," + bottom;
        if (Probe.trace) logStackGeometry(stack, xy, translation, anyVisible);
        return new int[] {left, top, right, bottom};
    }

    /**
     * The stack is still once two walks at least 60 ms apart find the same rows at the same places,
     * not overlapping (per opening; the opening's slide and spread are motion, not rest).
     */
    private void observeStill(boolean overlapping) {
        if (projectionGeneration != shadeOpens) {
            projectionGeneration = shadeOpens;
            projectedTops.clear();
            stackSettled = false; projectionLogged = false; stackStillSig = ""; stackStillAt = 0;
        }
        if (stackSettled || overlapping) { if (overlapping) stackStillSig = ""; return; }
        StringBuilder sig = new StringBuilder();
        for (StackRow r : stackSnapshot) sig.append(System.identityHashCode(r.view)).append('@').append(r.nowTop).append(',');
        long now = android.os.SystemClock.uptimeMillis();
        String s = sig.toString();
        if (s.equals(stackStillSig)) { if (now - stackStillAt >= 60) stackSettled = true; }
        else { stackStillSig = s; stackStillAt = now; }
    }

    /**
     * The native walk's parameters at rest, read from SystemUI (nothing calibrated): the ambient top
     * padding (and stack top margin); on the ink route also StackScrollAlgorithm's first-row inset
     * (mNotificationScrimPadding, unlocked shade) and its section gap (mGapHeight). A field that is
     * not found counts 0 and is reported as such.
     */
    private io.github.igorcv88.oneuiliquidglass.glass.CardBasis.Rest nativeRest(ViewGroup stack, int stackOrigin, boolean ink) {
        Object ambient = Reflect.read(stack, "mAmbientState");
        Object ambPad = ambient == null ? null : Reflect.read(ambient, "mTopPadding");
        Object ambMargin = ambient == null ? null : Reflect.read(ambient, "mStackTopMargin");
        Object gapObj = Reflect.read(stack, "mPaddingBetweenElements");
        int restPad = ambPad instanceof Number ? ((Number) ambPad).intValue() : stack.getPaddingTop();
        if (ambMargin instanceof Number) restPad += ((Number) ambMargin).intValue();
        int gap = gapObj instanceof Number ? Math.max(0, ((Number) gapObj).intValue()) : 0;
        if (!ink) {
            // The legacy route's band exactly as before PR240 (Integer fields only).
            int pad = ambPad instanceof Integer ? (Integer) ambPad : stack.getPaddingTop();
            if (ambMargin instanceof Integer) pad += (Integer) ambMargin;
            int g = gapObj instanceof Integer ? Math.max(0, (Integer) gapObj) : 0;
            stackRestSource = "legacy pad=" + pad + " gap=" + g;
            return new io.github.igorcv88.oneuiliquidglass.glass.CardBasis.Rest(stackOrigin, pad, 0, g, 0);
        }
        Object algo = Reflect.read(stack, "mStackScrollAlgorithm");
        Object inset = algo == null ? null : Reflect.read(algo, "mNotificationScrimPadding");
        Object section = algo == null ? null : Reflect.read(algo, "mGapHeight");
        if (!(gapObj instanceof Number) && algo != null) {
            Object g = Reflect.read(algo, "mPaddingBetweenElements");
            if (g instanceof Number) gap = Math.max(0, ((Number) g).intValue());
        }
        int in = inset instanceof Number ? Math.round(((Number) inset).floatValue()) : 0;
        int field = section instanceof Number ? Math.round(((Number) section).floatValue()) : 0;
        // PR240 R3: the field when SystemUI gives one; else the gap SystemUI's own layout showed
        // (learnt this process); else 0, logged as unknown (never a structural guess).
        int sg = field > 0 ? field : Math.max(0, learnedSectionGap);
        String src = field > 0 ? "field" : learnedSectionGap >= 0 ? "layout" : "unknown";
        stackRestSource = "pad=" + (ambPad instanceof Number ? restPad : "view:" + restPad) + " inset=" + (inset == null ? "na" : in)
                + " gap=" + gap + " section=" + sg + "/" + src + (section == null ? "/fieldNa" : "/field" + field);
        return new io.github.igorcv88.oneuiliquidglass.glass.CardBasis.Rest(stackOrigin, restPad, in, gap, sg);
    }

    /**
     * Which snapshot rows begin a section (the native walk adds the section gap before them):
     * SystemUI's own section provider when it answers, else the structural media boundary (the
     * media section ends where a non-media row follows a media row, and the reverse).
     */
    private boolean[] sectionStarts(int count) { return sectionStarts(count, true); }

    private boolean[] sectionStarts(int count, boolean log) {
        boolean[] out = new boolean[count];
        View stack = count > 0 && stackSnapshot.get(0).view.getParent() instanceof View ? (View) stackSnapshot.get(0).view.getParent() : null;
        Object ambient = stack == null ? null : Reflect.read(stack, "mAmbientState");
        Object provider = ambient == null ? null : Reflect.read(ambient, "mSectionProvider");
        if (provider == null && stack != null) provider = Reflect.read(stack, "mSectionsManager");
        java.lang.reflect.Method m = provider == null ? null : beginsSectionMethod(provider.getClass());
        // PR240 R3: a provider whose flags SystemUI's own layout contradicted is not used again.
        boolean viaProvider = m != null && sectionFlagsAgree;
        View prev = null;
        for (int i = 0; i < count; i++) {
            StackRow r = stackSnapshot.get(i);
            if (prev != null) {
                Boolean b = null;
                if (viaProvider) {
                    try { Object v = m.invoke(provider, r.view, prev); if (v instanceof Boolean) b = (Boolean) v; }
                    catch (ReflectiveOperationException | RuntimeException e) { viaProvider = false; }
                }
                out[i] = b != null ? b : r.media != stackSnapshot.get(i - 1).media;
            }
            prev = r.view;
        }
        if (log) stackRestSource += " sections=" + (viaProvider ? "provider" : sectionFlagsAgree ? "mediaBoundary" : "mediaBoundary(providerMismatch)");
        return out;
    }

    /**
     * PR240 R4: the last measured error of the resting projection in this process (max |dy| between
     * the projected and the still row tops, SHADE_STACK_PROJECTION; -1: never measured).
     */
    private int projectionWorstDy = -1;
    /** The projection error up to which a projected text place counts as real layout evidence. */
    static final int PROJECTION_TOL_PX = 12;

    /**
     * PR240 R4, the quality of the acquisition's text places: {@code measured} (the stack is still,
     * places on screen), {@code layout} (SystemUI's own layout projected to rest: a known section gap,
     * not the legacy band, and no measured projection error above {@link #PROJECTION_TOL_PX}),
     * {@code generic} (a projection that is not proven), {@code none} (no spatial evidence).
     */
    private String inkPlaceQuality(ToneGrid grid) {
        if (grid == null || !grid.spatial()) return "none";
        if (!stackAtRest) return "measured";
        String src = stackRestSource;
        if (src.startsWith("legacy") || src.contains("/unknown") || !(src.contains("place=layout") || src.contains("place=walk")))
            return "generic";
        if (projectionWorstDy > PROJECTION_TOL_PX) return "generic";
        return "layout";
    }

    /** PR240 R3: section gap and flag agreement learnt from SystemUI's laid-out rows (-1: none yet). */
    private int learnedSectionGap = -1;
    private boolean sectionFlagsAgree = true;

    /** mPaddingBetweenElements as the walk reads it (0 when absent). */
    private static int rowGap(ViewGroup stack) {
        Object g = Reflect.read(stack, "mPaddingBetweenElements");
        if (!(g instanceof Number)) {
            Object algo = Reflect.read(stack, "mStackScrollAlgorithm");
            g = algo == null ? null : Reflect.read(algo, "mPaddingBetweenElements");
        }
        return g instanceof Number ? Math.max(0, ((Number) g).intValue()) : 0;
    }

    private java.lang.reflect.Method beginsSectionMethod(Class<?> type) {
        if (beginsSectionResolved) return beginsSection;
        beginsSectionResolved = true;
        for (Class<?> c = type; c != null && beginsSection == null; c = c.getSuperclass()) {
            for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getName().equals("beginsSection") && p.length == 2 && View.class.isAssignableFrom(p[0])
                        && View.class.isAssignableFrom(p[1]) && (m.getReturnType() == boolean.class)) {
                    try { m.setAccessible(true); beginsSection = m; } catch (RuntimeException ignored) { }
                    break;
                }
            }
        }
        return beginsSection;
    }

    /**
     * SHADE_STACK_PROJECTION, once per opening when the stack is first still: per row key the top
     * the native walk projected at the acquisition against where it came to rest (dy), so the
     * projection is proven per key and not only as a band.
     */
    private void logProjection() {
        projectionLogged = true;
        if (projectedTops.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        int worst = 0;
        for (StackRow r : stackSnapshot) {
            Integer p = projectedTops.get((long) System.identityHashCode(r.view));
            if (p == null) continue;
            int dy = r.nowTop - p;
            worst = Math.max(worst, Math.abs(dy));
            sb.append(Integer.toHexString(System.identityHashCode(r.view))).append(':').append(r.media ? "media/" : "")
                    .append(p).append('>').append(r.nowTop).append("/dy").append(dy).append("/h").append(r.drawn).append(';');
        }
        projectionWorstDy = worst;
        Probe.log("SHADE_STACK_PROJECTION", "generation=" + shadeOpens + " rest=[" + stackRestSource + "] worstDy=" + worst
                + " rows=[" + sb + "]");
    }

    /**
     * The rows a notification row draws for the evidence: at rest (the opening) its whole drawn
     * height (mActualHeight; the opening's transient clips are not where it rests), once still its
     * clips too.
     */
    private ShadeInkEvidence.Rows inkRows(boolean resting) {
        return new ShadeInkEvidence.Rows() {
            @Override public boolean isRow(View v) { return rowClass != null && rowClass.isInstance(v); }
            @Override public void drawn(View row, int[] out) {
                Object actual = Reflect.read(row, "mActualHeight");
                int h = io.github.igorcv88.oneuiliquidglass.glass.CardBasis.stackRowHeight(
                        row.getHeight(), actual instanceof Integer ? (Integer) actual : 0);
                int clipTop = 0, clipBottom = 0;
                if (!resting) {
                    Object t = Reflect.read(row, "mClipTopAmount"), b = Reflect.read(row, "mClipBottomAmount");
                    clipTop = t instanceof Integer ? Math.max(0, (Integer) t) : 0;
                    clipBottom = b instanceof Integer ? Math.max(0, (Integer) b) : 0;
                }
                out[0] = clipTop;
                out[1] = Math.max(clipTop, h - clipBottom);
            }
        };
    }

    /**
     * The identity body for the ink policy's evidence (native tint, fill and Body brightness), per
     * channel over the cell's colour, as relative luminance: the same material for both inks.
     */
    private ShadeInkEvidence.Compose inkCompose() {
        ShadePerceptualPolicy.Model model = shadeModel();
        float w = shadePolicy.bodyWeight();
        float weight = Float.isFinite(w) ? w : 0f;
        return (r, g, b) -> ShadePerceptualPolicy.identityBodyLuminance(r, g, b, model, weight);
    }

    /** Per card of the last {@link #inkEvidence}, same order: role, parent, rows (SHADE_INK_*; no text). */
    private final List<String> inkCardMeta = new ArrayList<>();

    /**
     * Shade contrast after #239 / PR240: the ink policy's population, ONE vote per notification row
     * that shows text (a stack row, or a row nested in a group), each text counted once, for its
     * nearest row. Its place: the native walk's resting place during the opening (role {@code l},
     * the real text layout projected; not "measured", so no correction is planned on it), its place
     * on screen once the stack is still (role {@code m}). A row with no theme-tone text found votes
     * with the generic text column (role {@code p}). Rows outside the visible stack do not vote
     * (offscreen, not unknown); media rows are reserved. Nothing found: the whole capture as one card.
     * {@code nativeInk[0..1]}: the weakest native secondary found (code, alpha).
     */
    private List<io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Card> inkEvidence(ToneGrid grid, float[] nativeInk) {
        List<io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Card> cards = new ArrayList<>();
        inkCardMeta.clear();
        nativeInk[0] = Float.NaN; nativeInk[1] = Float.NaN;
        inkPopulation = "none";
        if (grid == null) return cards;
        ShadeInkEvidence.Compose compose = inkCompose();
        boolean nativeLight = ShadeTone.lightText();
        float extreme = nativeLight ? 1f : 0x1d / 255f;
        float weakest = Float.POSITIVE_INFINITY;
        int measured = 0, layout = 0, band = 0, nested = 0, unknown = 0, offscreen = 0, media = 0;
        if (grid.spatial()) {
            stackRegion(grid);
            boolean resting = stackAtRest;
            ShadeInkEvidence.Rows rows = inkRows(resting);
            int[] vp = stackViewport;
            int[] d = new int[2];
            for (StackRow sr : stackSnapshot) {
                if (sr.media) { media++; continue; }
                int x = stackLeft + sr.view.getLeft(), y = sr.top;
                rows.drawn(sr.view, d);
                int[] seen = ShadeInkEvidence.intersect(new int[]{x, y + d[0], x + sr.view.getWidth(), y + d[1]}, vp);
                long rowKey = System.identityHashCode(sr.view);
                if (seen == null) { offscreen++; continue; }
                List<ShadeInkEvidence.Unit> units = ShadeInkEvidence.units(sr.view, x, y, vp, rows, nativeLight);
                if (units.isEmpty()) {
                    List<int[]> primary = new ArrayList<>(1), secondary = new ArrayList<>(1);
                    List<int[]> p0 = new ArrayList<>(1), s0 = new ArrayList<>(1);
                    ShadeInkEvidence.projected(x, y + d[0], x + sr.view.getWidth(), y + d[1], p0, s0);
                    for (int[] r : p0) { int[] c = ShadeInkEvidence.intersect(r, seen); if (c != null) primary.add(c); }
                    for (int[] r : s0) { int[] c = ShadeInkEvidence.intersect(r, seen); if (c != null) secondary.add(c); }
                    if (primary.isEmpty() && secondary.isEmpty()) { offscreen++; continue; }
                    io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Card card =
                            ShadeInkEvidence.card(rowKey, grid, primary, secondary, compose, false);
                    cards.add(card);
                    inkCardMeta.add(meta(rowKey, 'p', 0, seen));
                    band++;
                    if (!card.known()) unknown++;
                    continue;
                }
                for (ShadeInkEvidence.Unit u : units) {
                    io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Card card =
                            ShadeInkEvidence.card(u.key, grid, u.text.primary, u.text.secondary, compose, !resting);
                    cards.add(card);
                    inkCardMeta.add(meta(u.key, resting ? 'l' : 'm', u.parent, u.clip));
                    if (resting) layout++; else measured++;
                    if (u.parent != 0) nested++;
                    if (!card.known()) unknown++;
                    if (Float.isFinite(u.text.secondaryAlpha)) {
                        float strength = u.text.secondaryAlpha * (1f - Math.abs(u.text.secondaryCode - extreme));
                        if (strength < weakest) { weakest = strength; nativeInk[0] = u.text.secondaryCode; nativeInk[1] = u.text.secondaryAlpha; }
                    }
                }
            }
        }
        if (cards.isEmpty()) {
            float y = grid.meanLuminance(new int[]{0, grid.top, Math.max(1, grid.right()), grid.bottom()});
            float whole = Float.isFinite(y) ? io.github.igorcv88.oneuiliquidglass.glass.RegionalTone.linearToSrgb(y) : grid.whole();
            if (Float.isFinite(whole) && whole >= 0f) {
                io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Region all =
                        io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Region.uniform(compose.body(whole, whole, whole));
                cards.add(new io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Card(0, all, all, 1f, false));
                inkCardMeta.add("0:w");
                inkPopulation = "whole offscreen=" + offscreen + " stackRows=" + stackSnapshot.size();
                return cards;
            }
        }
        inkPopulation = "units=" + cards.size() + " measured=" + measured + " layout=" + layout + " band=" + band
                + " nested=" + nested + " unknown=" + unknown + " offscreen=" + offscreen + " media=" + media
                + " stackRows=" + stackSnapshot.size() + " place=" + (stackAtRest ? "rest" : "still")
                + " rest=[" + stackRestSource + "]";
        return cards;
    }

    /** key:role/parent/top-bottom of what the card may show (screen rows). */
    private static String meta(long key, char role, long parent, int[] clip) {
        return Integer.toHexString((int) key) + ':' + role + '/' + (parent == 0 ? "-" : Integer.toHexString((int) parent))
                + '/' + (clip == null ? "-" : clip[1] + "-" + clip[3]);
    }

    /**
     * The lattice rectangle compared between openings: the whole captured viewport, independent of
     * the stack (its population changes the stack region, not the scene).
     */
    private static int[] inkMemoryRect(ToneGrid grid) {
        return new int[]{0, grid.top, Math.max(1, grid.right()), grid.bottom()};
    }

    /**
     * PR240 R3 logs: luminance and chromaticity of the backdrop per horizontal third of the viewport
     * (top/mid/bottom): mean luma code, chroma (max - min of the mean sRGB code) and dominant hue
     * (r/y/g/c/b/m, n when neutral). Numbers only, no content.
     */
    private static String regionTones(ToneGrid grid) {
        if (grid == null || !grid.spatial()) return "none";
        int[] r = inkMemoryRect(grid);
        StringBuilder out = new StringBuilder();
        String[] names = {"top", "mid", "bot"};
        for (int i = 0; i < 3; i++) {
            int y0 = r[1] + (r[3] - r[1]) * i / 3, y1 = r[1] + (r[3] - r[1]) * (i + 1) / 3;
            ToneGrid.Region g = grid.region(new int[]{r[0], y0, r[2], y1});
            if (out.length() > 0) out.append(' ');
            out.append(names[i]).append(':');
            if (g == null) { out.append('-'); continue; }
            float mx = Math.max(g.r, Math.max(g.g, g.b)), mn = Math.min(g.r, Math.min(g.g, g.b));
            out.append(String.format(java.util.Locale.ROOT, "y%.2f/c%.2f/", g.mean, mx - mn)).append(hue(g.r, g.g, g.b, mx - mn));
        }
        return out.toString();
    }

    private static char hue(float r, float g, float b, float chroma) {
        if (chroma < .06f) return 'n';
        float mx = Math.max(r, Math.max(g, b));
        float h;
        if (mx == r) h = ((g - b) / chroma + 6f) % 6f;
        else if (mx == g) h = (b - r) / chroma + 2f;
        else h = (r - g) / chroma + 4f;
        return "rygcbm".charAt(Math.round(h) % 6);
    }

    /** Votes of an evidence list (0 for the whole-capture fallback). */
    private static int inkUnits(List<io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Card> cards) {
        return cards.size() == 1 && cards.get(0).key() == 0 ? 0 : cards.size();
    }

    /** Stores the endorsed ink of the closing opening (none endorsed: the previous memory stays, ageing). */
    /** The notifications' area of the last ink decision or sample, as the policy's scene. */
    private io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Scene inkScene;

    private void rememberInk() {
        Boolean e = inkState.endorsed();
        if (e != null && endorsedLattice != null && endorsedUnits > 0) {
            inkMemory = new io.github.igorcv88.oneuiliquidglass.glass.ShadeInkMemory(endorsedLattice, endorsedUnits, e,
                    inkPlanKey, ShadeTone.lightText(), android.os.SystemClock.uptimeMillis());
            Probe.log("SHADE_INK_MEMORY", "generation=" + shadeOpens + " stored=" + (e ? "light" : "dark")
                    + " units=" + endorsedUnits + " lattice=" + endorsedLattice.id() + " plan=" + inkState.planReason());
        }
        endorsedLattice = null;
        endorsedUnits = 0;
    }

    /** The baseline lattice's rectangle: the stack's region at the acquisition, else the capture. */
    private int[] inkBaselineRect(ToneGrid grid) {
        int[] region = stackRegion(grid);
        if (region != null) return region;
        return new int[]{0, grid.top, Math.max(1, grid.right()), grid.bottom()};
    }

    /** SHADE_INK_DECISION / SHADE_INK_SAMPLE: bounded (decisions always, samples at most every 250 ms). */
    private void logInk(String what, ToneGrid grid, boolean force) {
        logInk(what, grid, force, null);
    }
    /**
     * Compact, no text: decision/sample with the plan's reason, baseline id, the comparable backdrop
     * delta, the evidence population and its clock domain ({@code captured}: capture uptime; {@code t}
     * of the Probe line is the log clock). Per card: main/secondary contrast at identity, requested gain
     * and committed target.
     */
    private void logInk(String what, ToneGrid grid, boolean force, String cause) {
        io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Decision d = inkState.last();
        long now = android.os.SystemClock.uptimeMillis();
        if (d == null || (!force && now - inkLoggedAt < 250)) return;
        inkLoggedAt = now;
        StringBuilder gains = new StringBuilder();
        List<io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.CardResult> lc = d.light() == null ? null : d.light().cards();
        List<io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.CardResult> dc = d.dark() == null ? null : d.dark().cards();
        boolean aligned = inkCardMeta.size() == d.cards().size();
        for (int i = 0; i < d.cards().size(); i++) {
            io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.CardResult c = d.cards().get(i);
            if (gains.length() > 0) gains.append(';');
            // key:role/parent/rows (or the key alone), applied p/s, both polarities' main contrast,
            gains.append(aligned ? inkCardMeta.get(i) : Integer.toHexString((int) c.key())).append(':')
                    .append(String.format(java.util.Locale.ROOT, "p%.2f/s%.2f/L%.2f/D%.2f", c.primaryContrast(),
                            c.secondaryContrast(), lc != null && i < lc.size() ? lc.get(i).main() : Float.NaN,
                            dc != null && i < dc.size() ? dc.get(i).main() : Float.NaN));
        }
        Probe.log(what, "generation=" + shadeOpens + " captured=" + grid.takenAt + " age=" + (now - grid.takenAt)
                + " note=" + inkState.note() + " applied=" + (inkState.lightInk() == null ? "none" : inkState.lightInk() ? "light" : "dark")
                + " floor=" + Foreground.textAlphaFloor + " field=" + fieldReady
                + " plan=" + inkState.planReason() + " revisions=" + inkState.revisions()
                + " baseline=" + (inkState.baseline() == null ? "none" : inkState.baseline().id())
                + " delta=[" + (inkState.lastDelta() == null ? "none" : inkState.lastDelta().describe()) + "]"
                + " evidence=[" + inkPopulation + "] places=" + inkPlaceQuality + " projDy=" + projectionWorstDy
                + " scene=[" + (inkScene == null ? "none"
                        : inkScene.describe(ShadeInkEvidence.inks(ShadeTone.lightText(), Float.NaN, Float.NaN)[ShadeTone.lightText() ? 0 : 1])) + "]"
                + " tones=[" + regionTones(grid) + "]"
                + " fresh=" + inkState.freshReason() + " memory=[" + inkMemoryNote + "] hold=[" + inkState.holdNote() + "]"
                + " endorsed=" + (inkState.endorsed() == null ? "none" : inkState.endorsed() ? "light" : "dark")
                + " cause=" + (cause == null ? "-" : cause)
                + " tFromOpen=" + (shadeOpenAt == 0 ? -1 : now - shadeOpenAt) + " earlyDraws=" + shadeEarlyDraws
                + " material=identity tint=" + Integer.toHexString(spec.shadeDarkFill) + "/sem" + Tuning.get().semAlpha
                + " " + d.describe() + " cards=[" + gains + "]");
    }

    /** Applies the decided secondary opacity to swapped text (Foreground.textAlphaFloor; 0: none). */
    private void applyInkFloor() {
        float a = inkState.secondaryAlpha();
        int floor = Float.isFinite(a) && inkRoute() ? Math.round(Math.max(0f, Math.min(1f, a)) * 255f) : 0;
        if (Foreground.textAlphaFloor == floor) return;
        Foreground.textAlphaFloor = floor;
        for (State st : stateSnapshot()) if (SURFACE_SHADE.equals(st.toneSurface) && st.swapped) st.refloor = true;
    }

    private long stackGeometryLoggedAt;
    /**
     * Diagnostic (debug.oulg.trace=1, at most every 250 ms): SHADE_STACK_GEOMETRY, the stack's own
     * placement state and every text row's layout top, translation, drawn height, top clip, target
     * state and on-screen y, so the region's origin at the acquisition is compared with the settled
     * rows (PR239 focal 14:21: region 4..1330 while the cards' text sat at y 980-2053).
     */
    private void logStackGeometry(ViewGroup stack, int[] xy, float translation, boolean anyVisible) {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - stackGeometryLoggedAt < 250) return;
        stackGeometryLoggedAt = now;
        Object ambient = Reflect.read(stack, "mAmbientState");
        StringBuilder sb = new StringBuilder();
        sb.append("stackY=").append(xy[1]).append(" ancestorTy=").append(Math.round(translation))
                .append(" pad=").append(stack.getPaddingTop())
                .append(" topPadding=").append(Reflect.read(stack, "mTopPadding"))
                .append(" gap=").append(Reflect.read(stack, "mPaddingBetweenElements"))
                .append(" amb.stackY=").append(ambient == null ? null : Reflect.read(ambient, "mStackY"))
                .append(" amb.topPadding=").append(ambient == null ? null : Reflect.read(ambient, "mTopPadding"))
                .append(" amb.stackTopMargin=").append(ambient == null ? null : Reflect.read(ambient, "mStackTopMargin"))
                .append(" anyVisible=").append(anyVisible).append(" rows=[");
        int[] at = new int[2];
        for (int i = 0; i < stack.getChildCount(); i++) {
            View c = stack.getChildAt(i);
            if (rowClass == null || !rowClass.isInstance(c) || c.getVisibility() == View.GONE) continue;
            Object state = null;
            try { state = Reflect.call(c, "getViewState"); } catch (ReflectiveOperationException | RuntimeException ignored) { }
            Object target = state == null ? null : Reflect.read(state, "mYTranslation");
            if (target == null && state != null) target = Reflect.read(state, "yTranslation");
            c.getLocationOnScreen(at);
            sb.append(i).append(':').append(c.getVisibility() == View.VISIBLE ? 'v' : 'i')
                    .append(" top=").append(c.getTop()).append(" ty=").append(Math.round(c.getTranslationY()))
                    .append(" h=").append(c.getHeight()).append(" actual=").append(Reflect.read(c, "mActualHeight"))
                    .append(" clipTop=").append(Reflect.read(c, "mClipTopAmount"))
                    .append(" target=").append(target).append(" screenY=").append(at[1])
                    .append(" media=").append(mediaRow(c)).append("; ");
        }
        Probe.log("SHADE_STACK_GEOMETRY", sb.append(']').toString());
    }

    /** R5i: SHADE_SPATIAL, the basis a decision was made on (once per decision). */
    private void logSpatial(String why, ShadePerceptualPolicy.Sample sample, Material material) {
        ShadePerceptualPolicy.Legibility l = sample.legibility();
        Probe.log("SHADE_SPATIAL", "generation=" + shadeOpens + " why=" + why + " captured=" + sample.captured()
                + " source=" + stackSource + " share=" + Tuning.get().shadeVeilShare + " " + (l == null ? "basis=whole" : "basis=stack " + l.describe())
                + " material=" + material.style() + "/" + Integer.toHexString(material.veil));
    }

    /**
     * The unlocked shade's refractive cards take no body light: one colour, from the whole screen's mean,
     * added alike over every card. Over a dark area of a mixed backdrop it is a grey veil (28/12/2026
     * captures: +15 to +20 codes on dark blue, none on the light areas).
     */
    private static boolean noBodyLight(Tuning t) { return t.shadeRefract && t.sfShadeRefract; }

    private ShadePerceptualPolicy.Model shadeModel() {
        Tuning t = Tuning.get();
        boolean lightInk = ShadeTone.lightText();
        int tint = lightInk ? (t.live ? spec.liveShadeDarkColor : spec.samsungDarkColor)
                : spec.samsungLightColor;
        if (t.semAlpha >= 0) tint = (t.semAlpha << 24) | (tint & 0x00ffffff);
        shadeHdrRatio = hdrSdrRatio();
        return new ShadePerceptualPolicy.Model(lightInk, tint, lightInk ? spec.shadeDarkFill : spec.shadeLightFill,
                t.shadeCap, t.shadeLift, t.veilMax, !lockedShadeOpening() && noBodyLight(t) ? 0f : t.shadeBodyLift, true, t.shadeBodyNeutralGain, t.shadeBodyChromaGain,
                t.shadeHdr ? ShadePerceptualPolicy.displayDim(shadeHdrRatio) : 1f);
    }

    /**
     * PR 235 R5: the gain a swapped-ink card body takes in this opening if the swapped palette is chosen.
     * The panel dim follows the swapped palette (adoptGrid -> panelDim), and refracting cards continue it
     * as profile 2's level 1 (1 - sf.srdim). Non-refracting cards do not take the panel's colour: 1.
     */
    private float acquireSwapGain() {
        Tuning t = Tuning.get();
        boolean dims = t.textSwap && t.panelDim > 0f;
        boolean refracting = t.shadeRefract && t.sfShadeRefract && !t.shadeRefractDiag;
        return dims && refracting ? 1f - t.sfShadeDim : 1f;
    }

    /** The last display HDR/SDR ratio the shade's model was built with (1: none or unknown). */
    private float shadeHdrRatio = 1f;
    /**
     * PR 235 R5 (HDR): the shade display's current HDR/SDR ratio (Display.getHdrSdrRatio, API 34), or 1
     * when unknown or not available. Read when the model is built (acquisition and each sample).
     */
    private float hdrSdrRatio() {
        if (android.os.Build.VERSION.SDK_INT < 34) return 1f;
        View v = panelHost == null ? null : panelHost.get();
        if (v == null && panelView != null) v = panelView.get();
        android.view.Display d = v == null ? null : v.getDisplay();
        try {
            if (d == null || !d.isHdrSdrRatioAvailable()) return 1f;
            float r = d.getHdrSdrRatio();
            return Float.isFinite(r) && r >= 1f ? r : 1f;
        } catch (RuntimeException e) { return 1f; }
    }

    /** The shade's clock with the detection cadence of debug.oulg.shadesample (round R2); confirmations unchanged. */
    static ShadePerceptualPolicy.Timing shadeTiming(long idleMs) {
        ShadePerceptualPolicy.Timing s = ShadePerceptualPolicy.SHADE;
        return new ShadePerceptualPolicy.Timing(s.persistentMs(), s.extremeMs(), s.relaxMs(), s.minSampleMs(), idleMs);
    }
    /** Round R2: the policy's rules for this sample (clock, optics tracking, re-weighing), from the tuning. */
    private void configureShadePolicy() {
        Tuning t = Tuning.get();
        shadePolicy.retime(shadeTiming(t.shadeSampleMs));
        shadePolicy.reweighOnRevision(t.shadeLightAdapt);
        shadePolicy.trackOptics(t.shadeLightAdapt);
        shadePolicy.preferInk(t.shadeInkPrefer);
    }
    /**
     * Round R2: the capture whose whole-viewport basis the cards' Body brightness was last taken
     * from outside an accepted revision (SHADE_OPTICS), and the policy's optical revision applied.
     */
    private ToneGrid shadeOpticsGrid;
    private int appliedOpticalRevision;
    /** Uptime of the last keyguard to unlocked-shade transition (the secure capture backoff window). */
    private long unlockedAt;
    /** A held palette may cover the opening only within this time of an unlock, or while capture is unavailable. */
    static final long UNLOCK_HOLD_MS = 2500;
    /**
     * Round R2: when the previous opening's palette may stand in for the first frames. The device
     * held it over a different backdrop of the same app (gen 95: held native/light at 89-92 ms,
     * then the opening's own dark capture at 231 ms), so it is kept for the cases it was made for:
     * capture unavailable, or the secure lockscreen's capture gap right after an unlock.
     */
    static boolean paletteHoldAllowed(boolean captureAvailable, long sinceUnlockMs) {
        return !captureAvailable || (sinceUnlockMs >= 0 && sinceUnlockMs <= UNLOCK_HOLD_MS);
    }

    private java.util.List<State> stateSnapshot() {
        java.util.List<State> snapshot = new ArrayList<>();
        for (WeakReference<State> ref : states.valuesSnapshot()) {
            State state = ref.get();
            if (state != null) snapshot.add(state);
        }
        return snapshot;
    }
    /** Draw-time evidence is independent of State so an unmodified Samsung layer is still counted. */
    private final WeakHashMap<View, LayerSample> layerSamples = new WeakHashMap<>();
    private long layerDrawOrder;
    private static final class LayerSample {
        int draws;
        long loggedAt;
        String last = "";
    }
    private final Set<Method> installed = Collections.newSetFromMap(new java.util.HashMap<>());
    private Class<?> rowClass;
    private Field backgroundField;
    private Field clipTopField, clipBottomField, actualHeightField, expandRunningField;
    private boolean drawHook;
    private boolean shadeHook;
    private QuickSettingsHooks quickSettings;
    /** SystemUI's independent icon views in the top status bar and collapsed notification shelf. */
    private NotificationCompactIconHooks compactIcons;
    /** Non-media live updates and toasts (laudo 02/11/2026); independent of notification state. */
    private io.github.igorcv88.oneuiliquidglass.hooks.ongoing.LiveSurfaceHooks ongoing;
    private final WeakHashMap<View, State> liveCardTones = new WeakHashMap<>();

    private boolean liveCardContrast(View root, View host, boolean shown, CardInk icon, String identityKey) {
        try {
            return updateLiveCardContrast(root, host, shown, icon, identityKey);
        } catch (RuntimeException | LinkageError e) {
            Probe.error("LIVE_CARD_CONTRAST_FAILED", e);
            return false;
        }
    }

    private boolean updateLiveCardContrast(View root, View host, boolean shown, CardInk icon, String identityKey) {
        Tuning t = Tuning.get();
        Drawable background = host.getBackground();
        io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable drawable =
                background instanceof io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable
                ? (io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable) background : null;
        State state = liveCardTones.get(root);
        boolean glassEnabled = drawable != null
                && barState != null && barState == Eligibility.BAR_SHADE && t.popupTone
                && io.github.igorcv88.oneuiliquidglass.config.ConfigClient.flag("surface.headsup.feature.tonemap.enabled");
        boolean attached = host.isAttachedToWindow();
        boolean active = shown && glassEnabled && attached && host.isShown()
                && host.getWidth() > 0 && host.getHeight() > 0;
        boolean identityChanged = state != null && !java.util.Objects.equals(state.liveCardIdentity, identityKey);
        boolean mustRestore = state != null && (state.background.get() != host || state.liveCardGlass != drawable
                || !glassEnabled || !attached || identityChanged);
        if (mustRestore) {
            // A retired fill can deliver its final callback after the replacement took ownership.
            if (!active && state.background.get() != host) return false;
            if (!identityChanged && state.sampledTone && state.liveCardIdentity != null && ongoing != null) {
                ongoing.handoff().recordCard(state.liveCardIdentity, state.lightBackdrop);
            }
            liveCardTones.remove(root);
            View previous = state.background.get();
            if (previous != null) previous.removeCallbacks(state.popupPoke);
            state.popupArrival++;
            state.toneSurface = null;
            state.liveCardGlass.setContrastVeil(0);
            state.setLiveCardIcon(null);
            state.setNative();
            state = null;
        }
        if (!active) {
            // Transient hide/zero-size during expand/collapse while attached and glass-enabled:
            // keep the last committed foreground intact instead of flashing native colors.
            if (state != null) {
                if (state.sampledTone && state.liveCardIdentity != null && ongoing != null) {
                    ongoing.handoff().recordCard(state.liveCardIdentity, state.lightBackdrop);
                }
                return true;
            }
            return false;
        }
        if (state == null) {
            Boolean seedLight = ongoing != null ? ongoing.handoff().seedForCard(identityKey) : null;
            if (seedLight == null) Foreground.apply(root, false, ShadeTone.lightText(), null);
            state = new State(host, root);
            state.liveCardGlass = drawable;
            state.liveCardIdentity = identityKey;
            liveCardTones.put(root, state);
            if (seedLight != null) state.seedPopupPolarity(host, seedLight);
        }
        state.setLiveCardIcon(icon);
        state.nativeTint = drawable.currentTint();
        if (!t.live) drawable.setContrastVeil(0);
        state.popupTone(host);
        if (state.sampledTone && identityKey != null && ongoing != null) {
            ongoing.handoff().recordCard(identityKey, state.lightBackdrop);
        }
        return true;
    }
    private boolean blurEnvironmentReported;
    private final boolean samsungBlur = SemBlurBridge.available();
    private final GlassSpec spec = new GlassSpec();
    private Boolean shadeExpanded;
    /** One SurfaceFlinger color-mode sample for the current shade transition, not for each frame. */
    private int shadeActiveColorMode = -1;
    // One listener for the default display, no per-card polling during OFF or DOZE.
    private android.hardware.display.DisplayManager wakeDisplayManager;
    private android.os.PowerManager wakePower;
    private int wakeDisplayState = android.view.Display.STATE_UNKNOWN;
    private int lockedP3Mode = -1, lockedP3Generation;
    private boolean lockedP3Pending;
    private final Runnable lockedP3Settle = () -> refreshLockedP3("settled", false);

    private boolean displayOn(View v) {
        android.view.Display d = v == null ? null : v.getDisplay();
        return d != null && d.getState() == android.view.Display.STATE_ON;
    }
    private boolean displaySleeping(View v) {
        android.view.Display d = v == null ? null : v.getDisplay();
        if (d == null) return false;
        int state = d.getState();
        return state == android.view.Display.STATE_OFF || state == android.view.Display.STATE_DOZE
                || state == android.view.Display.STATE_DOZE_SUSPEND
                || (wakePower != null && !wakePower.isInteractive());
    }
    /** When the default display last turned on (uptime ms): the wake fade window (Eligibility.untagMotion). */
    private volatile long displayOnAt = Long.MIN_VALUE / 2;
    private void installWakeDisplay(Context context) {
        if (wakeDisplayManager != null) return;
        try {
            android.hardware.display.DisplayManager dm =
                    context.getSystemService(android.hardware.display.DisplayManager.class);
            if (dm == null) return;
            wakePower = context.getSystemService(android.os.PowerManager.class);
            android.view.Display d = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
            wakeDisplayState = d == null ? android.view.Display.STATE_UNKNOWN : d.getState();
            dm.registerDisplayListener(new android.hardware.display.DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int id) { }
                @Override public void onDisplayRemoved(int id) { }
                @Override public void onDisplayChanged(int id) {
                    if (id != android.view.Display.DEFAULT_DISPLAY) return;
                    android.view.Display display = dm.getDisplay(id);
                    int next = display == null ? android.view.Display.STATE_UNKNOWN : display.getState();
                    if (next == wakeDisplayState) return;
                    wakeDisplayState = next;
                    resetLockedP3();
                    // uptime=: the same clock as KG_WAKE_FRAME and SurfaceFlinger's CLOCK_MONOTONIC;
                    // the header's t= is elapsedRealtime (it includes deep sleep).
                    Probe.log("KG_WAKE_DISPLAY", "state=" + next + " uptime=" + android.os.SystemClock.uptimeMillis()
                            + (next == android.view.Display.STATE_ON && Probe.trace ? " " + Probe.sfIdentity() : ""));
                    if (next == android.view.Display.STATE_ON) {
                        displayOnAt = android.os.SystemClock.uptimeMillis();
                        refreshLockedP3("displayOn", true);
                        for (State st : stateSnapshot()) {
                            if (st.wakeParked) {
                                View v = st.background.get();
                                if (v != null) st.resumeWake(v);
                                st.invalidate(); // re-record at the first eligible traversal
                            }
                        }
                    } else if (Eligibility.locked(barState)) {
                        for (State st : stateSnapshot()) {
                            View v = st.background.get();
                            if (v != null && st.glass != null && st.compBridge != null && !st.pill)
                                st.parkWake(v, displaySleeping(v));
                        }
                    }
                }
            }, main);
            wakeDisplayManager = dm;
            if (android.os.Build.VERSION.SDK_INT >= 34 && d != null) installHdrEdgeListener(d);
        } catch (RuntimeException | LinkageError e) { Probe.error("KG_WAKE_LISTENER_FAILED", e); }
    }
    private boolean hdrEdgeDisplayActive;

    @android.annotation.TargetApi(34)
    private void installHdrEdgeListener(android.view.Display display) {
        try {
            if (!display.isHdrSdrRatioAvailable()) return;
            display.registerHdrSdrRatioChangedListener(main::post, changed -> {
                float ratio = currentHdrRatio(changed);
                boolean active = ratio > 1.01f;
                if (active != hdrEdgeDisplayActive) {
                    hdrEdgeDisplayActive = active;
                    if (Probe.trace) Probe.log("HDR_EDGE_DISPLAY", "ratio=" + ratio);
                }
                for (State state : stateSnapshot()) {
                    View host = state.background.get();
                    android.view.Display current = host == null ? null : host.getDisplay();
                    if (current != null && current.getDisplayId() == changed.getDisplayId())
                        state.applyHdrEdge(ratio);
                }
            });
        } catch (RuntimeException | LinkageError e) { Probe.error("HDR_EDGE_LISTENER_FAILED", e); }
    }

    private static float currentHdrRatio(android.view.Display display) {
        if (android.os.Build.VERSION.SDK_INT < 34 || display == null) return 1f;
        try {
            return display.isHdrSdrRatioAvailable() ? display.getHdrSdrRatio() : 1f;
        } catch (RuntimeException | LinkageError e) { return 1f; }
    }

    private boolean p3Enabled(boolean pill) {
        return MaterialResolver.p3Surface(barState, pill) && P3DisplayProbe.edgeCompatEnabled();
    }
    /**
     * The single source of a card's compositor colour mode (MATERIAL_RESOLUTION.md, Chroma): the
     * locked sample on the lock screen and the locked shade (never a query per card there), the
     * shade opening's sample in the unlocked shade, else a live query. -1: not a P3 surface, off,
     * or unknown (fails closed to sRGB).
     *
     * @param live a heads-up lifecycle event: query the compositor even in the expanded shade
     */
    private int colorModeFor(View v, boolean pill, boolean live) {
        if (!p3Enabled(pill)) return -1;
        if (Eligibility.locked(barState)) return lockedP3Mode;
        if (!live && Boolean.TRUE.equals(shadeExpanded) && shadeActiveColorMode >= 0) return shadeActiveColorMode;
        return v == null ? -1 : P3DisplayProbe.activeColorMode(v.getContext());
    }

    private void resetLockedP3() {
        lockedP3Generation++;
        lockedP3Mode = -1;
        lockedP3Pending = false;
        main.removeCallbacks(lockedP3Settle);
    }
    /** Bounded transition samples; use the existing worker, never query for each locked card/frame. */
    private void refreshLockedP3(String phase, boolean settle) {
        if (!enabled || !Eligibility.locked(barState) || !P3DisplayProbe.edgeCompatEnabled()) return;
        View anchor = null;
        for (State st : stateSnapshot()) {
            View v = st.background.get();
            if (!st.pill && v != null && v.isAttachedToWindow() && displayOn(v)) { anchor = v; break; }
        }
        if (anchor == null) return;
        if (settle) {
            main.removeCallbacks(lockedP3Settle);
            main.postDelayed(lockedP3Settle, 120);
        }
        if (lockedP3Pending) return;
        Context context = anchor.getContext();
        int generation = lockedP3Generation;
        lockedP3Pending = true;
        p3PopupWorker.execute(() -> {
            int mode = P3DisplayProbe.activeColorMode(context);
            main.post(() -> {
                if (generation != lockedP3Generation) return;
                lockedP3Pending = false;
                if (!enabled || !Eligibility.locked(barState)
                        || wakeDisplayState != android.view.Display.STATE_ON) return;
                lockedP3Mode = mode;
                boolean compat = P3DisplayProbe.edgeCompatEnabled();
                for (State st : stateSnapshot()) {
                    if (st.glass != null) st.applyP3Mode(mode, phase, compat);
                }
                Probe.log("P3_LOCKED_SAMPLE", "phase=" + phase + " mode=" + mode + " barState=" + barState);
            });
        });
    }
    /** Counts shade openings: the generation of the backdrop tone (shadetone=3). */
    private int shadeOpens;
    /**
     * The backdrop of the current shade opening in luminance bands, from one capture asked for on
     * its first frame (ShadeTone.prefetch); null until it lands, and for any other generation.
     */
    private ToneGrid shadeGrid;
    /** The current opening's scene: its whole backdrop read as light; null until its capture lands. */
    private Boolean shadeScene;
    /** One committed foreground/material decision for every consumer in this shade opening. */
    private ShadePalette shadePalette;
    /** Retained across intermediate keyguard/nonadaptive openings, never used without an age cap. */
    private ShadePalette lastShadePalette;
    /** Bound the provisional hold through short lock/unlock transitions without a fresh capture. */
    private static final long SHADE_PALETTE_HOLD_MS = 30_000L;
    /** Body brightness: a measurement replaced this soon after the opening began eases over BodyRamp.OPENING_MS; its first one is taken at once. */
    private static final long BODY_OPENING_MS = 500L;


    private boolean shadeSwap() {
        return shadePalette != null && shadePalette.generation == shadeOpens && shadePalette.swap;
    }
    /** Uptime of the current opening's first frame, and its counters for SHADE_OPEN_END. */
    private long shadeOpenAt;
    private int shadeCards, shadeEarlyDraws;
    /**
     * A capture of the backdrop taken when a touch went down at the top edge with the shade closed,
     * the start of a pull-down (preOpen); a shade opening within PRE_OPEN_MAX_MS adopts it on its
     * first frame. The status-bar appearance used as the first-frame estimate in round 36 read a dark
     * toolbar over a white page as a dark backdrop (device log, 25/10) and is gone.
     */
    private ToneGrid preGrid;
    private long preRequestAt;
    /**
     * The touch gesture a pre-open capture belongs to (MotionEvent.getDownTime, the same for every
     * receiver that sees it), and the current gesture: its down time, whether it lifted and when.
     * A capture is adopted only by an opening that this same gesture drives (Eligibility.preOpenValid).
     */
    private long preGesture, preGridGesture;
    private volatile long gestureDown = Long.MIN_VALUE, gestureUpAt;
    private volatile boolean gestureUp;
    /** The shade panel view (NotificationPanelViewController.mView), the anchor of pre-open captures. */
    private WeakReference<View> panelView;
    private static final long PRE_OPEN_MAX_MS = 1500;
    /** How long after its finger lifts a gesture may still be the one opening the shade (a fling). */
    private static final long PRE_OPEN_LIFT_MS = 250;
    /** Fractions of the screen where a touch down starts a system gesture: the bottom strip, each side edge. */
    private static final float SYSTEM_BOTTOM = 0.045f, SYSTEM_SIDE = 0.04f;
    /** Fraction of the screen height from the top where a touch down may start a pull-down. */
    private static final float PRE_OPEN_EDGE = 0.06f;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    /** One worker for all visible heads-up rows; no compositor query on UI/draw frames. */
    private final ExecutorService p3PopupWorker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "OULG-P3-Popup");
        thread.setDaemon(true);
        return thread;
    });
    private final Runnable p3PopupTick = this::sampleP3PopupAsync;
    private boolean p3PopupWatching;
    private boolean p3PopupQueryInFlight;
    private int p3PopupWatchGeneration;
    private int p3PopupDiagnosticHz, p3PopupSamples;
    private long p3PopupStartedAt, p3PopupPreviousSampleAt, p3PopupQueryTotalUs;
    private long p3PopupQueryMaxUs, p3PopupGapTotalMs, p3PopupGapMaxMs;
    private long p3PopupWorkerCpuTotalUs, p3PopupWorkerCpuMaxUs;
    private long p3PopupMainCpuTotalUs, p3PopupMainCpuMaxUs;
    private int p3PopupWorkerCpuSamples, p3PopupMainCpuSamples;
    /** SystemUI's StatusBarState (0 shade, 1 keyguard, 2 shade over keyguard); null until first set. */
    private Integer barState;

    private State visibleP3Popup() {
        boolean compatEnabled = enabled && P3DisplayProbe.edgeCompatEnabled();
        boolean unlocked = barState != null && barState == Eligibility.BAR_SHADE;
        boolean collapsed = !Boolean.TRUE.equals(shadeExpanded);
        if (!compatEnabled || !unlocked || !collapsed) return null;
        for (State state : stateSnapshot()) {
            View v = state.background.get();
            if (P3EdgeSelection.watchPopup(compatEnabled, state.glass != null, state.pill,
                    state.isHeadsUp(), v != null && v.isAttachedToWindow(),
                    v != null && v.isShown(), collapsed, unlocked)) return state;
        }
        return null;
    }
    /**
     * The view the shared watcher samples the display through: a visible glass heads-up, else a
     * live card shown as a pop-up (P3ModeBus), under the same lifecycle guard (shade collapsed,
     * unlocked, compatibility enabled). Null stops the watcher.
     */
    private View p3WatchAnchor() {
        State popup = visibleP3Popup();
        View v = popup == null ? null : popup.background.get();
        if (v != null) return v;
        boolean compatEnabled = enabled && P3DisplayProbe.edgeCompatEnabled();
        boolean unlocked = barState != null && barState == Eligibility.BAR_SHADE;
        boolean collapsed = !Boolean.TRUE.equals(shadeExpanded);
        return compatEnabled && unlocked && collapsed ? P3ModeBus.watchAnchor() : null;
    }
    private long p3PopupInterval(long now) {
        if (p3PopupDiagnosticActive(now)) return P3EdgeSelection.diagnosticWatchInterval(p3PopupDiagnosticHz);
        return P3EdgeSelection.POPUP_WATCH_INTERVAL_MS;
    }
    private boolean p3PopupDiagnosticActive(long now) {
        return P3EdgeSelection.diagnosticWatchActive(now, p3PopupStartedAt, p3PopupDiagnosticHz);
    }
    private void startP3PopupWatch() {
        if (p3PopupWatching || p3WatchAnchor() == null) return;
        p3PopupWatching = true;
        p3PopupStartedAt = android.os.SystemClock.uptimeMillis();
        p3PopupDiagnosticHz = P3DisplayProbe.popupWatchDiagnosticHz();
        p3PopupSamples = 0;
        p3PopupPreviousSampleAt = p3PopupQueryTotalUs = p3PopupQueryMaxUs = 0;
        p3PopupGapTotalMs = p3PopupGapMaxMs = 0;
        p3PopupWorkerCpuTotalUs = p3PopupWorkerCpuMaxUs = 0;
        p3PopupMainCpuTotalUs = p3PopupMainCpuMaxUs = 0;
        p3PopupWorkerCpuSamples = p3PopupMainCpuSamples = 0;
        long interval = p3PopupInterval(p3PopupStartedAt);
        Probe.log("P3_POPUP_WATCH", "state=start intervalMs=" + interval
                + " defaultMs=" + P3EdgeSelection.POPUP_WATCH_INTERVAL_MS
                + " diagnosticHz=" + p3PopupDiagnosticHz);
        main.postDelayed(p3PopupTick, interval);
    }
    private void stopP3PopupWatch() {
        if (!p3PopupWatching) return;
        long elapsed = Math.max(1, android.os.SystemClock.uptimeMillis() - p3PopupStartedAt);
        long gaps = Math.max(1, p3PopupSamples - 1);
        Probe.log("P3_POPUP_WATCH_STATS", "diagnosticHz=" + p3PopupDiagnosticHz
                + " elapsedMs=" + elapsed + " samples=" + p3PopupSamples
                + " observedHz=" + String.format(java.util.Locale.ROOT, "%.1f", p3PopupSamples * 1000.0 / elapsed)
                + " avgGapMs=" + p3PopupGapTotalMs / gaps + " maxGapMs=" + p3PopupGapMaxMs
                + " avgQueryUs=" + p3PopupQueryTotalUs / Math.max(1, p3PopupSamples)
                + " maxQueryUs=" + p3PopupQueryMaxUs
                + " workerCpuSamples=" + p3PopupWorkerCpuSamples
                + " workerCpuAvgUs=" + p3PopupWorkerCpuTotalUs / Math.max(1, p3PopupWorkerCpuSamples)
                + " workerCpuMaxUs=" + p3PopupWorkerCpuMaxUs
                + " mainCpuSamples=" + p3PopupMainCpuSamples
                + " mainCpuAvgUs=" + p3PopupMainCpuTotalUs / Math.max(1, p3PopupMainCpuSamples)
                + " mainCpuMaxUs=" + p3PopupMainCpuMaxUs);
        p3PopupWatching = false;
        p3PopupQueryInFlight = false;
        p3PopupDiagnosticHz = 0;
        p3PopupWatchGeneration++;
        main.removeCallbacks(p3PopupTick);
        Probe.log("P3_POPUP_WATCH", "state=stop");
    }
    private void sampleP3PopupAsync() {
        if (!p3PopupWatching || p3PopupQueryInFlight) return;
        View v = p3WatchAnchor();
        if (v == null) { stopP3PopupWatch(); return; }
        Context context = v.getContext();
        int generation = p3PopupWatchGeneration;
        long sampleStarted = android.os.SystemClock.uptimeMillis();
        p3PopupQueryInFlight = true;
        p3PopupWorker.execute(() -> {
            long cpuStarted = android.os.Debug.threadCpuTimeNanos();
            long queryStarted = android.os.SystemClock.elapsedRealtimeNanos();
            int mode = P3DisplayProbe.activeColorMode(context);
            long queryUs = (android.os.SystemClock.elapsedRealtimeNanos() - queryStarted) / 1000;
            long cpuEnded = android.os.Debug.threadCpuTimeNanos();
            long workerCpuUs = cpuStarted >= 0 && cpuEnded >= cpuStarted
                    ? (cpuEnded - cpuStarted) / 1000 : -1;
            main.post(() -> {
                if (!p3PopupWatching || generation != p3PopupWatchGeneration) return;
                long mainCpuStarted = android.os.Debug.threadCpuTimeNanos();
                p3PopupQueryInFlight = false;
                long sampledAt = android.os.SystemClock.uptimeMillis();
                if (p3PopupPreviousSampleAt > 0) {
                    long gap = sampledAt - p3PopupPreviousSampleAt;
                    p3PopupGapTotalMs += gap;
                    p3PopupGapMaxMs = Math.max(p3PopupGapMaxMs, gap);
                }
                p3PopupPreviousSampleAt = sampledAt;
                p3PopupSamples++;
                p3PopupQueryTotalUs += queryUs;
                p3PopupQueryMaxUs = Math.max(p3PopupQueryMaxUs, queryUs);
                if (workerCpuUs >= 0) {
                    p3PopupWorkerCpuSamples++;
                    p3PopupWorkerCpuTotalUs += workerCpuUs;
                    p3PopupWorkerCpuMaxUs = Math.max(p3PopupWorkerCpuMaxUs, workerCpuUs);
                }
                try {
                    boolean compatEnabled = enabled && P3DisplayProbe.edgeCompatEnabled();
                    boolean collapsed = !Boolean.TRUE.equals(shadeExpanded);
                    boolean unlocked = barState != null && barState == Eligibility.BAR_SHADE;
                    boolean modeChanged = false;
                    for (State state : stateSnapshot()) {
                        View current = state.background.get();
                        if (P3EdgeSelection.watchPopup(compatEnabled,
                                state.glass != null, state.pill, state.isHeadsUp(),
                                current != null && current.isAttachedToWindow(),
                                current != null && current.isShown(),
                                collapsed, unlocked)) {
                            modeChanged |= state.p3LastMode != mode;
                            state.applyP3Mode(mode, "popupWatch", true);
                        }
                    }
                    // The same sample for live cards shown as pop-ups (no second poller).
                    P3ModeBus.publish(compatEnabled ? mode : -1);
                    if (modeChanged) {
                        long now = android.os.SystemClock.uptimeMillis();
                        Probe.log("P3_POPUP_TIMING", "mode=" + mode + " queryUs=" + queryUs
                                + " roundTripMs=" + (now - sampleStarted)
                                + " touchAgoMs=" + (now - BackdropMotion.lastActive())
                                + " taskAgoMs=" + (now - BackdropEvents.lastChange())
                                + " intervalMs=" + p3PopupInterval(now));
                    }
                } catch (RuntimeException | LinkageError e) {
                    Probe.error("P3_POPUP_WATCH_FAILED", e);
                    stopP3PopupWatch();
                    return;
                }
                View nextPopup = p3WatchAnchor();
                long mainCpuEnded = android.os.Debug.threadCpuTimeNanos();
                if (mainCpuStarted >= 0 && mainCpuEnded >= mainCpuStarted) {
                    long mainCpuUs = (mainCpuEnded - mainCpuStarted) / 1000;
                    p3PopupMainCpuSamples++;
                    p3PopupMainCpuTotalUs += mainCpuUs;
                    p3PopupMainCpuMaxUs = Math.max(p3PopupMainCpuMaxUs, mainCpuUs);
                }
                if (nextPopup == null) stopP3PopupWatch();
                else {
                    long now = android.os.SystemClock.uptimeMillis();
                    long remaining = p3PopupInterval(now) - (now - sampleStarted);
                    main.postDelayed(p3PopupTick,
                            Math.max(P3EdgeSelection.POPUP_WATCH_MIN_GAP_MS, remaining));
                }
            });
        });
    }
    // R5e edge addendum: the open unlocked shade's own colour-mode watcher (ShadeColorReconcile).
    // Same worker, signal and cadence as the heads-up watcher, which runs only collapsed; this
    // one runs only expanded, so they never run together and the heads-up path is unchanged.
    private final Runnable shadeColorTick = this::sampleShadeColorAsync;
    private boolean shadeColorWatching, shadeColorInFlight, shadeColorUnknown;
    private int shadeColorGeneration, shadeColorSamples, shadeColorFailures, shadeColorChanges;
    private long shadeColorStartedAt, shadeColorQueryMaxUs;

    private View shadeColorAnchor() {
        View panel = panelView == null ? null : panelView.get();
        if (panel != null && panel.isAttachedToWindow()) return panel;
        for (State s : stateSnapshot()) {
            View v = s.background.get();
            if (v != null && v.isAttachedToWindow()) return v;
        }
        return null;
    }
    private boolean shadeColorEligible() {
        return ShadeColorReconcile.watch(enabled && P3DisplayProbe.edgeCompatEnabled(),
                Boolean.TRUE.equals(shadeExpanded),
                barState != null && barState == Eligibility.BAR_SHADE, shadeColorAnchor() != null);
    }
    private void startShadeColorWatch() {
        if (shadeColorWatching || !shadeColorEligible()) return;
        shadeColorWatching = true;
        shadeColorInFlight = shadeColorUnknown = false;
        shadeColorSamples = shadeColorFailures = shadeColorChanges = 0;
        shadeColorQueryMaxUs = 0;
        shadeColorStartedAt = android.os.SystemClock.uptimeMillis();
        Probe.log("SHADE_COLOR_WATCH", "state=start generation=" + shadeColorGeneration
                + " mode=" + shadeActiveColorMode + " intervalMs=" + ShadeColorReconcile.INTERVAL_MS);
        main.postDelayed(shadeColorTick, ShadeColorReconcile.INTERVAL_MS);
    }
    private void stopShadeColorWatch(String why) {
        if (!shadeColorWatching) return;
        shadeColorWatching = false;
        shadeColorInFlight = false;
        shadeColorGeneration++;
        main.removeCallbacks(shadeColorTick);
        Probe.log("SHADE_COLOR_WATCH", "state=stop why=" + why
                + " elapsedMs=" + (android.os.SystemClock.uptimeMillis() - shadeColorStartedAt)
                + " samples=" + shadeColorSamples + " failures=" + shadeColorFailures
                + " changes=" + shadeColorChanges + " maxQueryUs=" + shadeColorQueryMaxUs
                + " mode=" + shadeActiveColorMode);
    }
    /** An event that may switch the display (a task change): sample now instead of at the tick. */
    private void kickShadeColor() {
        if (!shadeColorWatching || shadeColorInFlight) return;
        main.removeCallbacks(shadeColorTick);
        main.post(shadeColorTick);
    }
    private void sampleShadeColorAsync() {
        if (!shadeColorWatching || shadeColorInFlight) return;
        if (!shadeColorEligible()) { stopShadeColorWatch("ineligible"); return; }
        View anchor = shadeColorAnchor();
        Context context = anchor.getContext();
        int generation = shadeColorGeneration;
        long sampleStarted = android.os.SystemClock.uptimeMillis();
        shadeColorInFlight = true;
        p3PopupWorker.execute(() -> {
            long queryStarted = android.os.SystemClock.elapsedRealtimeNanos();
            int mode = P3DisplayProbe.activeColorMode(context);
            long queryUs = (android.os.SystemClock.elapsedRealtimeNanos() - queryStarted) / 1000;
            main.post(() -> {
                ShadeColorReconcile.Outcome outcome = ShadeColorReconcile.accept(
                        shadeColorWatching, generation, shadeColorGeneration, mode, shadeActiveColorMode);
                if (outcome == ShadeColorReconcile.Outcome.STALE) return;
                shadeColorInFlight = false;
                shadeColorSamples++;
                shadeColorQueryMaxUs = Math.max(shadeColorQueryMaxUs, queryUs);
                try {
                    if (outcome == ShadeColorReconcile.Outcome.UNKNOWN) {
                        shadeColorFailures++;
                        if (!shadeColorUnknown) Probe.log("SHADE_COLOR_UNKNOWN", "kept=" + shadeActiveColorMode
                                + " generation=" + generation + " queryUs=" + queryUs);
                        shadeColorUnknown = true;
                    } else {
                        shadeColorUnknown = false;
                        int previous = shadeActiveColorMode;
                        shadeActiveColorMode = ShadeColorReconcile.next(outcome, mode, previous);
                        boolean p3Enabled = P3DisplayProbe.edgeCompatEnabled();
                        // R5f: a sample that changes nothing (almost every one, 30 per second while
                        // the shade is open) builds no card wrappers: they are made only when a
                        // card's edge does not follow the mode.
                        List<State> snapshot = stateSnapshot();
                        boolean stale = false;
                        for (State s : snapshot) if (s.glass != null && s.p3LastMode != shadeActiveColorMode) { stale = true; break; }
                        List<ShadeColorReconcile.Card> cards = stale ? new ArrayList<>() : Collections.emptyList();
                        StringBuilder ids = new StringBuilder();
                        if (stale) for (State s : snapshot) {
                            cards.add(new ShadeColorReconcile.Card() {
                                @Override public boolean hasGlass() { return s.glass != null; }
                                @Override public int lastMode() { return s.p3LastMode; }
                                @Override public void apply(int m) {
                                    s.applyP3Mode(m, "shadeWatch", p3Enabled);
                                    View v = s.background.get();
                                    if (ids.length() < 160) ids.append(ids.length() == 0 ? "" : ",")
                                            .append(v == null ? "null" : Integer.toHexString(System.identityHashCode(v)));
                                }
                            });
                        }
                        int routed = ShadeColorReconcile.reconcile(cards, shadeActiveColorMode);
                        if (outcome == ShadeColorReconcile.Outcome.CHANGED || routed > 0) {
                            if (outcome == ShadeColorReconcile.Outcome.CHANGED) shadeColorChanges++;
                            long now = android.os.SystemClock.uptimeMillis();
                            View host = shadeColorAnchor();
                            Probe.log("SHADE_COLOR_RECONCILE", "previous=" + previous
                                    + " next=" + shadeActiveColorMode
                                    + " changed=" + (outcome == ShadeColorReconcile.Outcome.CHANGED)
                                    + " compat=" + MaterialResolver.p3Compat(barState, false, p3Enabled, shadeActiveColorMode)
                                    + " routed=" + routed + " views=" + ids
                                    + " generation=" + generation
                                    + " displayRatio=" + round2(currentHdrRatio(host == null ? null : host.getDisplay()))
                                    + " queryUs=" + queryUs + " roundTripMs=" + (now - sampleStarted)
                                    + " taskAgoMs=" + (now - BackdropEvents.lastChange()));
                        }
                    }
                } catch (RuntimeException | LinkageError e) {
                    Probe.error("SHADE_COLOR_WATCH_FAILED", e);
                    stopShadeColorWatch("error");
                    return;
                }
                if (!shadeColorEligible()) { stopShadeColorWatch("ineligible"); return; }
                long now = android.os.SystemClock.uptimeMillis();
                main.postDelayed(shadeColorTick, Math.max(ShadeColorReconcile.MIN_GAP_MS,
                        ShadeColorReconcile.INTERVAL_MS - (now - sampleStarted)));
            });
        });
    }

    /** When barState last changed (uptime ms), for the optics timeline. */
    private long barStateAt;
    /** Set once HybridBackdrop could not be built; heads-up rows then keep the plain compositor blur. */
    private boolean hybridFailed;
    /**
     * Set once ViewRootImpl's blur drawable factory or one of its setters is missing on this firmware:
     * cards then take the Samsung blur for the rest of the process instead of the drawable path.
     */
    private boolean drawableUnavailable;
    /** BLUR_FACTORY (the blur drawable factory works on this firmware) was reported. */
    private boolean reportedCapability;
    /** Last cross-window blur capability logged (BLUR_CAPABILITY_CHANGED), across all cards. */
    private Boolean lastCapability;
    /** enabled == null: preferences unreadable, resolve through the module's ConfigProvider. */
    public HeadsUpHooks(ClassLoader loader, Boolean enabled) {
        this.loader = loader; this.enabled = Boolean.TRUE.equals(enabled); this.configPending = enabled == null;
        // Live cards shown as pop-ups share this watcher (same cadence and lifecycle guard).
        P3ModeBus.setWatchStarter(this::startP3PopupWatch);
        ShadeTone.listen(snapshot -> {
            // The shared live capture belongs to the unlocked shade (an app behind it); a locked
            // opening takes only its own captures.
            if(!Boolean.TRUE.equals(shadeExpanded)||!shadeConfigEnabled()||!Tuning.get().shadeAdaptive
                    || barState==null||barState!=Eligibility.BAR_SHADE
                    || BackdropEvents.lastChange()>snapshot.grid.takenAt)return;
            ToneGrid grid=snapshot.grid.forGeneration(shadeOpens);
            if (shadeGrid != null) return; // In-session samples are admitted on the Shade's idle clock.
            boolean light=snapshot.body==io.github.igorcv88.oneuiliquidglass.glass.QsScene.Tone.LIGHT_SCENE;
            updateShadeGrid(grid, "shared-commit", light);
        });
    }
    private CardRadiusHooks cardRadius;
    private CardHeightHooks cardHeight;
    private String cardShape;
    /**
     * Cards made before the configuration arrived (the first ones after SystemUI starts) or before a
     * change have the shape of that moment: bring them to the current one.
     */
    private void refreshCardShape() {
        Tuning t = Tuning.get();
        String now = enabled + " height=" + t.cardMinHeight + " radius=" + t.cardRadius;
        if (now.equals(cardShape) || cardRadius == null || cardHeight == null) return;
        cardShape = now;
        Probe.log("CARD_SHAPE_REFRESH", "enabled=" + now + " radii=" + cardRadius.refresh() + " measured=" + cardHeight.refresh());
    }
    private void resolveConfig(android.content.Context context) {
        installWakeDisplay(context);
        io.github.igorcv88.oneuiliquidglass.config.ConfigClient.start(context, value -> {
            boolean shortcutPolicyChanged = enabled != value;
            enabled = value;
            if (shortcutPolicyChanged) shortcutBlur.refresh(value);
            main.post(this::refreshCardShape);
            if (quickSettings != null) quickSettings.refresh();
            if (ongoing != null) ongoing.refresh();
            if (!shadeConfigEnabled()) { panelDim(false); restoreHeader(); orphanTone(); }
            else if (shadeGrid != null && Tuning.get().shadeAdaptive
                    && Boolean.TRUE.equals(shadeExpanded)) adoptGrid(shadeGrid, "config");
            if (compactIcons != null) compactIcons.shadeToneChanged();
            for (State state : stateSnapshot()) {
                if (!enabled || !state.surfaceEnabled()) state.release();
                state.invalidate();
            }
        });
    }

    private Class<?> resolve(String name) {
        Class<?> c;
        try { c = Class.forName(name, false, loader); }
        catch (ClassNotFoundException | LinkageError | RuntimeException e) { Probe.log("CLASS_MISSING", "name=" + name); return null; }
        // Member probing can hit unresolvable field/parameter types; that must not hide a present class.
        try { Probe.resolved(c); } catch (LinkageError | RuntimeException e) { Probe.error("CLASS_PROBE_FAILED", e); }
        return c;
    }
    private boolean hook(Class<?> type, String name, XC_MethodHook callback) {
        if (type == null) return false;
        int count = 0, hooked = 0;
        // Never climb into framework classes: hooking e.g. Dialog.dismiss would fire for every SystemUI dialog.
        ClassLoader framework = View.class.getClassLoader();
        for (Class<?> c = type; c != null && c.getClassLoader() != framework; c = c.getSuperclass()) {
            Method[] methods;
            // Firmware classes can reference types absent from this build; skip this hook, not the whole install.
            try { methods = c.getDeclaredMethods(); }
            catch (RuntimeException | LinkageError e) {
                Probe.log("METHODS_UNREADABLE", "owner=" + c.getName() + " name=" + name + " error=" + e.getClass().getSimpleName());
                return hooked > 0;
            }
            for (Method m : methods) {
                if (!m.getName().equals(name)) continue;
                count++;
                if (!installed.add(m)) continue;
                try { XposedBridge.hookMethod(m, callback); hooked++; Probe.log("HOOK", "method=" + m.toGenericString()); }
                catch (RuntimeException | LinkageError e) { Probe.error("HOOK_FAILED", e); }
            }
            if (count > 0) break;
        }
        if (count == 0) Probe.log("METHOD_MISSING", "owner=" + type.getName() + " name=" + name);
        return hooked > 0;
    }
    public void install() {
        rowClass = resolve(ROW);
        Class<?> bg = resolve(BACKGROUND);
        if (bg != null) {
            backgroundField = Reflect.field(bg, "mBackground");
            clipTopField = Reflect.field(bg, "mClipTopAmount");
            clipBottomField = Reflect.field(bg, "mClipBottomAmount");
            actualHeightField = Reflect.field(bg, "mActualHeight");
            expandRunningField = Reflect.field(bg, "mExpandAnimationRunning");
            Probe.log("CLIP_FIELDS", "clipTop=" + (clipTopField != null) + " clipBottom=" + (clipBottomField != null)
                    + " actualHeight=" + (actualHeightField != null) + " expandRunning=" + (expandRunningField != null));
            // Require the exact onDraw(Canvas) contract; unknown implementations stay native.
            try {
                Method draw = bg.getDeclaredMethod("onDraw", Canvas.class);
                if (backgroundField != null && Drawable.class.isAssignableFrom(backgroundField.getType())) {
                    XposedBridge.hookMethod(draw, new DrawHook()); drawHook = true;
                    Probe.log("DRAW_HOOK", "method=" + draw.toGenericString());
                }
            } catch (NoSuchMethodException | RuntimeException | LinkageError e) { Probe.error("DRAW_HOOK_MISSING", e); }
            hook(bg, "setCustomBackground", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) { if (p.thisObject instanceof View) observeBackground((View) p.thisObject, "BACKGROUND_UPDATE"); }
            });
        }
        XC_MethodHook rowEvent = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                try {
                    if (rowClass != null && rowClass.isInstance(p.thisObject)) {
                        String name = ((Method) p.method).getName();
                        if ("startAppearAnimation".equals(name) || "onAppearAnimationFinished".equals(name)) exitEvent((View) p.thisObject, name, p.args);
                        observeRow((View) p.thisObject, name);
                        // A new row inflates when a notification arrives; survey windows while its pop-up is on screen.
                        if ("onFinishInflate".equals(name)) WindowSurvey.schedule("rowInflate");
                    }
                }
                catch (RuntimeException | LinkageError e) { Probe.error("ROW_PROBE_FAILED", e); }
            }
        };
        for (String n : new String[]{"onFinishInflate", "onNotificationUpdated", "setHeadsUp", "setPinned", "setHeadsUpAnimatingAway", "startAppearAnimation", "onAppearAnimationFinished", "setUserExpanded", "setOnKeyguard", "onAttachedToWindow"}) hook(rowClass, n, rowEvent);
        // The Samsung shelf's "N more notifications" label already follows this exact tone
        // decision in State.shelfTone(). Its separate StatusBarIconViews must use the same
        // decision; the status-bar/lockscreen views keep their native tint.
        compactIcons = new NotificationCompactIconHooks(loader, () -> enabled,
                () -> Boolean.TRUE.equals(shadeExpanded) && adaptiveShadeBar()
                        && shadeConfigEnabled() && Tuning.get().shadeAdaptive && shadePalette != null
                        && shadePalette.generation == shadeOpens ? shadePalette.ink : null);
        compactIcons.install();
        // A cancelled appear/disappear animation (AOSP ActivatableNotificationView.cancelAppearDrawing,
        // and the animator cancel it runs) may end without onAppearAnimationFinished: the card stops
        // leaving at once instead of at CardExit.MAX_EXIT_MS. It only ends the exit; it releases nothing.
        XC_MethodHook exitCancel = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                try { if (rowClass != null && rowClass.isInstance(p.thisObject)) exitEvent((View) p.thisObject, ((Method) p.method).getName(), p.args); }
                catch (RuntimeException | LinkageError e) { Probe.error("EXIT_CANCEL_FAILED", e); }
            }
        };
        for (String n : new String[]{"cancelAppearDrawing", "cancelAppearAnimation"}) hook(rowClass, n, exitCancel);
        cardRadius = new CardRadiusHooks(() -> enabled);
        cardRadius.install(loader);
        cardHeight = new CardHeightHooks(loader, rowClass, () -> enabled);
        cardHeight.install();
        new HeaderGapHooks(loader, rowClass, () -> enabled).install();
        // QS is an independent opt-in surface: no notification-state or drawing hooks are shared.
        quickSettings = new QuickSettingsHooks(loader, () -> enabled, this::resolveConfig);
        io.github.igorcv88.oneuiliquidglass.glass.CaptureHub.setQsAnimating(quickSettings::isAnimating);
        quickSettings.install();
        // Live update chip/card, Now Bar (AOD plugin) and toasts: own opt-ins, own failure budget.
        try {
            ongoing = new io.github.igorcv88.oneuiliquidglass.hooks.ongoing.LiveSurfaceHooks(loader, () -> enabled, this::resolveConfig);
            ongoing.setCardContrast(this::liveCardContrast);
            ongoing.install();
            compactIcons.setStatusBarInkListener((view, tint, primary) -> ongoing.statusBarInk(view, tint, primary));
        } catch (RuntimeException | LinkageError e) { ongoing = null; Probe.error("LIVE_INSTALL_FAILED", e); }
        // ConfigClient dispatches immediately, but Tuning publishes its new material on a
        // worker. Invalidating notifications at CONFIG_DISPATCH can therefore repaint with
        // the previous shadelightglass value and leave a stable, visible card unchanged until
        // its next unrelated pre-draw (DZIF PR84 trace, 28/10). Redraw after publication too.
        Tuning.onChanged(() -> {
            // ConfigClient arrives before the worker publishes Tuning. Rebuild only after that
            // publication too, including a provisional palette while secure capture is unavailable.
            if (Boolean.TRUE.equals(shadeExpanded) && adaptiveShadeBar() && shadeConfigEnabled() && Tuning.get().shadeAdaptive) {
                if (shadeGrid != null) adoptGrid(shadeGrid, "tuning");
                else if (shadePalette != null) {
                    ShadePalette old = shadePalette;
                    shadePalette = new ShadePalette(shadeOpens, old.sampledAt, old.luma, old.bright, old.scene,
                            ShadeTone.materialFor(old.luma, old.scene, true));
                }
            } else shadePalette = null;
            if (compactIcons != null) compactIcons.shadeToneChanged();
            // A saved panel knob also needs the last shade-window SemBlurInfo reasserted. Card
            // invalidation alone cannot update Samsung's own radius/colour adjustment.
            main.post(this::refreshPanelBlur);
            main.post(this::refreshCardShape);
            // The diagnostic level of a refracting shade card (shaderefractdiag) is a live switch.
            main.post(this::shadePanelChanged);
            int visible = 0;
            for (State state : stateSnapshot()) {
                View v = state.background.get();
                if (v == null || !v.isAttachedToWindow() || !v.isShown()) continue;
                state.invalidate();
                visible++;
            }
            Probe.log("SHADE_TUNING_APPLY", "generation=" + Tuning.generation
                    + " revision=" + io.github.igorcv88.oneuiliquidglass.config.ConfigClient.revision()
                    + " visibleInvalidated=" + visible + " repaint=unverified");
        });
        // A task change re-measures the shown surfaces at once (periodic sampling stays the fallback).
        BackdropEvents.install(loader);
        BackdropEvents.add(this::backdropChanged);
        installShade();
        installBarState();
        installScrimClamp();
        for (String manager : new String[]{"com.android.systemui.statusbar.notification.headsup.HeadsUpManagerImpl", "com.android.systemui.statusbar.policy.BaseHeadsUpManager", "com.android.systemui.statusbar.policy.HeadsUpManager"}) {
            Class<?> c = resolve(manager);
            for (String n : new String[]{"showNotification", "updateNotification", "removeNotification", "createHeadsUpEntry", "setEntryPinned"}) hook(c, n, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) { Probe.log("MANAGER_EVENT", "owner=" + owner(p) + " method=" + ((Method) p.method).getName()); }
            });
        }
        // Brief/Edge Lighting remains a separate discovery lane, not a notification row assumption.
        for (String name : new String[]{"com.android.systemui.edgelighting.effect.container.NotificationEffect", "com.android.systemui.edgelighting.effect.container.EdgeLightingDialog"}) {
            Class<?> c = resolve(name);
            for (String n : new String[]{"show", "dismiss", "onAttachedToWindow", "onDetachedFromWindow"}) hook(c, n, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) { Probe.log("BRIEF_EVENT", "owner=" + owner(p) + " method=" + ((Method) p.method).getName()); }
            });
        }
        WindowSurvey.installWindowHook();
        // Read-only media map (debug.oulg.mediaprobe=1); one property read per second when off.
        io.github.igorcv88.oneuiliquidglass.hooks.ongoing.LiveMediaSurvey.start();
        // Album art of the shade player and of the stack's media card over our glass (debug.oulg.mediaart).
        try { io.github.igorcv88.oneuiliquidglass.hooks.ongoing.MediaArtGlass.install(loader, this::rowDrawsGlass,
                this::mediaCompositionChanged, this::applyShadeMediaRim); }
        catch (RuntimeException | LinkageError e) { Probe.error("MEDIA_ART_INSTALL_FAILED", e); }
        installBlurGuard();
        BlurRegionOrder.install();
        installTouchSignal();
        installTextColorGuard();
        // A child row with its own glass keeps its own tone; one drawn inside its group's card
        // (no glass of its own) is walked with the group's.
        // In the open shade a child owns its tone only if its own card took this opening's tone: a
        // minimised group's child kept its glass but its background is not drawn, so its tone never
        // ran and its text stayed white on the group's light glass (TEXT_ROW app_name_text
        // ffffffff swapped=false, device log 26/10).
        Foreground.ownsLiveCardTone = liveCardTones::containsKey;
        Foreground.ownsLiveCardFill = (root, fill) -> {
            State state = liveCardTones.get(root);
            return state != null && state.background.get() == fill
                    && state.liveCardGlass == fill.getBackground() && state.liveCardGlass.showsGlass();
        };
        Foreground.ownsTone = child -> {
            boolean shade = Boolean.TRUE.equals(shadeExpanded);
            for (State st : stateSnapshot())
                if (st.row.get() == child && st.glass != null && (!shade || st.toneOpen == shadeOpens)) return true;
            return false;
        };
        // Shade state is only known once SystemUI constructs the controller, after this point.
        Probe.log("READY", "mode=" + (enabled ? "glass" : "probe") + " drawHook=" + drawHook + " shadeHook=" + shadeHook + " samsungBlur=" + samsungBlur);
        if (enabled && (!drawHook || !shadeHook)) Probe.log("GLASS_UNAVAILABLE", "drawHook=" + drawHook + " shadeHook=" + shadeHook);
    }
    /**
     * Touches seen by SystemUI's input receivers, its gesture-navigation monitor included, feed
     * BackdropMotion, which hides the captured lens band of LSPosed-only pop-ups while the content
     * behind them may move. Observation only: the event is not changed or consumed.
     */
    /**
     * Colour writes on views whose tone the module swapped (Foreground.redirect): SystemUI sets a
     * notification's text colour on bind, in the heads-up-to-shade transformation and, for one group
     * row, on every frame. Redirected in the same call instead of repaired a frame later. Only views
     * the module swapped (a lookup in a map that is empty while nothing is swapped) are affected;
     * every other call passes untouched.
     */
    private void installTextColorGuard() {
        try {
            Set<?> text = XposedBridge.hookAllMethods(android.widget.TextView.class, "setTextColor", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (Foreground.applying || !Foreground.tracking() || p.args.length != 1) return;
                    long started = Perf.start(Perf.TEXT_GUARD);
                    try {
                        Object a = p.args[0];
                        if (a instanceof Integer) {
                            Integer c = Foreground.interceptColor((android.widget.TextView) p.thisObject, (Integer) a);
                            if (c != null) p.args[0] = c;
                        } else if (a instanceof android.content.res.ColorStateList) {
                            android.content.res.ColorStateList c = Foreground.interceptList((View) p.thisObject, (android.content.res.ColorStateList) a);
                            if (c != null) p.args[0] = c;
                        }
                    } catch (RuntimeException | LinkageError e) { Probe.error("TEXT_GUARD_FAILED", e); }
                    finally { Perf.end(Perf.TEXT_GUARD, started); }
                }
            });
            Set<?> tint = XposedBridge.hookAllMethods(android.widget.ImageView.class, "setImageTintList", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (Foreground.applying || !Foreground.tracking() || p.args.length != 1) return;
                    try {
                        if (!(p.args[0] instanceof android.content.res.ColorStateList)) return;
                        android.content.res.ColorStateList c = Foreground.interceptList((View) p.thisObject, (android.content.res.ColorStateList) p.args[0]);
                        if (c != null) p.args[0] = c;
                    } catch (RuntimeException | LinkageError e) { Probe.error("TEXT_GUARD_FAILED", e); }
                }
            });
            XposedBridge.hookAllMethods(android.widget.ImageView.class,"setImageDrawable",new XC_MethodHook(){
                @Override protected void beforeHookedMethod(MethodHookParam p){
                    if(Foreground.applying||!Foreground.trackingChevrons()||p.args.length!=1)return;
                    if(p.args[0] instanceof android.graphics.drawable.Drawable)
                        Foreground.beforeChevronDrawable((android.widget.ImageView)p.thisObject,(android.graphics.drawable.Drawable)p.args[0]);
                }
            });
            Probe.log("TEXT_GUARD", "textHooks=" + text.size() + " tintHooks=" + tint.size());
        } catch (RuntimeException | LinkageError e) { Probe.error("TEXT_GUARD_INSTALL_FAILED", e); }
    }
    private void installTouchSignal() {
        try {
            Class<?> receiver = Class.forName("android.view.InputEventReceiver");
            Set<?> hooks = XposedBridge.hookAllMethods(receiver, "dispatchInputEvent", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    // Every input event of every SystemUI window passes here. The signal feeds the
                    // lens band, the pop-up tone and the pre-open capture, all off with the glass.
                    if (!enabled) return;
                    Object e = p.args.length > 1 ? p.args[1] : null;
                    if (!(e instanceof android.view.MotionEvent)) return;
                    long started = Perf.start(Perf.TOUCH);
                    try { touch(p, (android.view.MotionEvent) e); } finally { Perf.end(Perf.TOUCH, started); }
                }
                private void touch(MethodHookParam p, android.view.MotionEvent m) {
                    if (!m.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)) return;
                    // The middle of the screen with the shade closed belongs to the app below, not to SystemUI.
                    float h = android.content.res.Resources.getSystem().getDisplayMetrics().heightPixels;
                    boolean outside = barState != null && barState == Eligibility.BAR_SHADE && !Boolean.TRUE.equals(shadeExpanded)
                            && m.getRawY() > h * 0.30f && m.getRawY() < h * 0.80f;
                    int action = m.getActionMasked();
                    long down = m.getDownTime();
                    if (action == android.view.MotionEvent.ACTION_DOWN && down != gestureDown) {
                        gestureDown = down; gestureUp = false;
                    }
                    else if ((action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) && down == gestureDown && !gestureUp) {
                        gestureUp = true; gestureUpAt = android.os.SystemClock.uptimeMillis();
                    }
                    if (action == android.view.MotionEvent.ACTION_DOWN && m.getRawY() < h * PRE_OPEN_EDGE
                            && barState != null && barState == Eligibility.BAR_SHADE && !Boolean.TRUE.equals(shadeExpanded)) main.post(() -> preOpen(down));
                    boolean was = BackdropMotion.active();
                    // The bottom navigation strip and the side back edges: system gestures that move the whole app.
                    float w = android.content.res.Resources.getSystem().getDisplayMetrics().widthPixels;
                    boolean systemZone = m.getRawY() > h * (1f - SYSTEM_BOTTOM) || m.getRawX() < w * SYSTEM_SIDE || m.getRawX() > w * (1f - SYSTEM_SIDE);
                    BackdropMotion.onTouch(p.thisObject, p.thisObject.getClass().getName(), m.getActionMasked(), m.getRawX(), m.getRawY(),
                            android.os.SystemClock.uptimeMillis(), outside, systemZone, Tuning.get().lensTransition);
                    if (!was && BackdropMotion.active()) Probe.log("TOUCH_SIGNAL", "verified=true receiver=" + p.thisObject.getClass().getName());
                }
            });
            Set<?> disposals = XposedBridge.hookAllMethods(receiver, "dispose", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (BackdropMotion.onDisposed(p.thisObject)) Probe.log("TOUCH_SIGNAL", "verified=false reason=disposed receiver=" + p.thisObject.getClass().getName());
                }
            });
            // Without the disposal hook a monitor could die and leave the signal proven: no signal then.
            if (!hooks.isEmpty() && !disposals.isEmpty()) BackdropMotion.setHooked();
            Probe.log("TOUCH_SIGNAL", "hooked=" + !hooks.isEmpty() + " disposeHooked=" + !disposals.isEmpty());
        } catch (ClassNotFoundException | RuntimeException | LinkageError e) { Probe.error("TOUCH_SIGNAL_FAILED", e); }
    }
    private String lastPanelBlur;
    private final Set<String> foreignBlurLogged = new java.util.HashSet<>();
    private final Set<String> shelfTagLogged = new java.util.HashSet<>();
    /** Stack walks are costly on a per-frame path; provenance is only gathered for the first calls. */
    private int foreignBlurTraces = 200;
    /**
     * Another component (a Theme Park theme on One UI) can set its own Samsung blur on the same
     * notification views and replace ours: on device that left the blur in a band in the middle of
     * the card. Calls not made by SemBlurBridge are logged once per view class and caller, and
     * blocked on views whose material this module manages with the Samsung blur.
     */
    private void installBlurGuard() {
        try {
            XposedBridge.hookAllMethods(View.class, "semSetBlurInfo", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!(p.thisObject instanceof View)) return;
                    long started = Perf.start(Perf.BLUR_GUARD);
                    try { guard(p); } finally { Perf.end(Perf.BLUR_GUARD, started); }
                }
                private void guard(MethodHookParam p) {
                    if (SemBlurBridge.applying()) {
                        // A clear nested inside our own apply, on the view we are applying to.
                        if (p.args[0] == null && p.thisObject == SemBlurBridge.applyingHost()) {
                            if (nestedClears++ < 5) Probe.log("SEM_BLUR_NESTED_CLEAR", "view=" + p.thisObject.getClass().getName()
                                    + " blocked=true caller=" + nestedCaller());
                            p.setResult(null);
                        }
                        return;
                    }
                    try {
                        View v = (View) p.thisObject;
                        if (p.args.length == 1 && LockShortcutBlur.target(v)) {
                            p.args[0] = shortcutBlur.filter(v, p.args[0], enabled);
                            return;
                        }
                        // Samsung's clock blur under the module's clock glass (round 12).
                        if (p.args.length == 1 && io.github.igorcv88.oneuiliquidglass.clock.SamsungClockBlur.host(v)) {
                            p.args[0] = io.github.igorcv88.oneuiliquidglass.clock.SamsungClockBlur.filter(v, p.args[0]);
                            return;
                        }
                        // Remember SystemUI's own blur on notification views so a released material
                        // hands it back instead of clearing it.
                        if (registeredState(v) != null || (rowClass != null && rowClass.isInstance(v))
                                || BACKGROUND.equals(v.getClass().getName())) SemBlurBridge.recordNative(v, p.args[0]);
                        if (v.getRootView() == v && p.args[0] != null && barState != null && barState == Eligibility.BAR_KEYGUARD
                                && (Tuning.get().sfRefract || (enabled && Tuning.get().live)) && !Tuning.get().kgWinBlur && v.getClass().getName().endsWith("NotificationShadeWindowView")
                                && Reflect.read(p.args[0], "mBlurRadius") instanceof Integer && (Integer) Reflect.read(p.args[0], "mBlurRadius") <= 4) {
                            // On the idle lockscreen a touch makes the panel blur ramp the shade window to a
                            // radius of 1-3 and back, each step with the panel's dark color curve. Only radii
                            // up to 4 are dropped: a pull-down or the bouncer passes that within a few frames.
                            p.args[0] = null;
                        }
                        if (v.getRootView() == v && v.getClass().getName().endsWith("NotificationShadeWindowView")) {
                            if (p.args[0] != null) panelBlur(v, p.args[0]);
                            else if (panelEngaged && panelHost != null && panelHost.get() == v
                                    && Eligibility.locked(barState)) {
                                // A cancelled pull may end in null (including the idle-radius filter
                                // above), with no final zero-radius callback or bar transition.
                                panelInfo = null;
                                panelOwnRadius = 0;
                                setPanelEngaged(false);
                            }
                        }
                        if (Probe.trace && v.getRootView() == v) {
                            // The shade window's own blur, to match a card region to it before removal.
                            String panel = p.args[0] == null ? "null" : Probe.blurFields(p.args[0]);
                            if (!panel.equals(lastPanelBlur)) { lastPanelBlur = panel; Probe.log("PANEL_BLUR", "view=" + v.getClass().getSimpleName() + " " + panel); }
                        }
                        if (p.args[0] != null && v.getClass().getName().endsWith("NotificationShelfBackgroundView")) {
                            // The shelf under a collapsed stack keeps SystemUI's own blur, which a white
                            // app behind turned white: it gets the shade legibility tag too.
                            String done = SemBlurBridge.tagForeign(p.args[0]);
                            Tuning shelfT = Tuning.get();
                            if (shelfT.panelBlurCap >= 0 && shelfT.panelBlurCap <= io.github.igorcv88.oneuiliquidglass.glass.TopFeatherGradient.MAX_PANEL_BLUR_PX) {
                                Field rf = Reflect.field(p.args[0].getClass(), "mBlurRadius");
                                if (rf != null && rf.getType() == int.class) {
                                    try {
                                        int cur = rf.getInt(p.args[0]);
                                        int cap = shelfT.semRadius >= 10 ? shelfT.semRadius : 18;
                                        if (cur > cap) rf.setInt(p.args[0], cap);
                                    } catch (IllegalAccessException ignored) {}
                                }
                            }
                            if (shelfTagLogged.add(done.replaceAll("[0-9.]+", "#"))) Probe.log("SEM_BLUR_SHELF", "tag=" + done);
                            traceShelf(v);
                        }
                        boolean managed = compositorState(v) != null;
                        String caller = Probe.trace && foreignBlurTraces > 0 && foreignBlurLogged.size() < 40 ? blurCaller() : null;
                        if (caller != null) foreignBlurTraces--;
                        if (caller != null && foreignBlurLogged.add(v.getClass().getName() + "|" + caller + "|" + managed)) {
                            Probe.log("SEM_BLUR_FOREIGN", "view=" + v.getClass().getName() + " id=" + Integer.toHexString(System.identityHashCode(v))
                                    + " managed=" + managed + " blocked=" + managed + " caller=" + caller + " info=" + (p.args[0] == null ? "null" : "set"));
                        }
                        if (managed) p.setResult(null);
                    } catch (RuntimeException | LinkageError e) { Probe.error("BLUR_GUARD_FAILED", e); }
                }
            });
            Probe.log("BLUR_GUARD", "installed=true");
        } catch (RuntimeException | LinkageError e) { Probe.error("BLUR_GUARD_INSTALL_FAILED", e); }
        installBlurMutators();
    }
    private final Set<View> tracedShelves = Collections.newSetFromMap(new WeakHashMap<>());
    /** Per-frame state of the shelf's own blur, as ROW_FRAME does for rows (debug.oulg.trace only). */
    private void traceShelf(View shelf) {
        if (!tracedShelves.add(shelf)) return;
        // Registered while attached only: the window's observer outlives a shelf that is replaced.
        shelf.addOnAttachStateChangeListener(new ShelfTrace(shelf));
    }
    private static final class ShelfTrace implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
        private final View shelf;
        private ViewTreeObserver observer;
        private String last;
        ShelfTrace(View shelf) { this.shelf = shelf; if (shelf.isAttachedToWindow()) onViewAttachedToWindow(shelf); }
        @Override public void onViewAttachedToWindow(View v) {
            if (observer != null) return;
            observer = v.getViewTreeObserver(); observer.addOnPreDrawListener(this);
        }
        @Override public void onViewDetachedFromWindow(View v) {
            if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
            observer = null;
        }
        @Override public boolean onPreDraw() {
            if (!Probe.trace) return true;
            try {
                String line = FrameTrace.describe(shelf, null, null);
                if (!line.equals(last)) { last = line; FrameTrace.log("SHELF_FRAME", shelf, line); }
            } catch (RuntimeException | LinkageError e) { Probe.error("SHELF_TRACE_FAILED", e); }
            return true;
        }
    }
    /** The row state whose material drives this view's Samsung blur (Samsung or hybrid), if any. */
    /** A row inside a group's children container (drawn as a stacked sliver while the group is collapsed). */
    private static boolean groupChild(View row) {
        ViewParent p = row.getParent();
        return p != null && p.getClass().getName().endsWith("NotificationChildrenContainer");
    }
    /** Eligibility.childExposure of a group's child, against the lowest edge of the rows above it. */
    private static float childExposure(View row) {
        ViewGroup group = (ViewGroup) row.getParent();
        float top = row.getTranslationY(), above = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < group.getChildCount(); i++) {
            View c = group.getChildAt(i);
            if (c == row || c.getClass() != row.getClass() || c.getVisibility() != View.VISIBLE || c.getTranslationY() >= top) continue;
            above = Math.max(above, c.getTranslationY() + rowInt(c, "mActualHeight", c.getHeight()));
        }
        return Eligibility.childExposure(top, rowInt(row, "mActualHeight", row.getHeight()), rowInt(row, "mClipBottomAmount", 0), above);
    }
    private static int rowInt(View row, String field, int fallback) {
        Object v = Reflect.read(row, field);
        return v instanceof Integer ? (Integer) v : fallback;
    }
    private State compositorState(View v) {
        State s = registeredState(v);
        if (s == null && rowClass != null && rowClass.isInstance(v)) {
            Object bg = Reflect.read(v, "mBackgroundNormal");
            s = bg instanceof View ? registeredState((View) bg) : null;
        }
        return s != null && s.glass != null && (s.glassKind == Backdrop.Kind.SAMSUNG || s.glass.hybrid() || s.compBridge != null) ? s : null;
    }
    private final Set<String> mutatorLogged = new java.util.HashSet<>();
    /**
     * Event-driven repair instead of polling: every other View method that changes blur state
     * (whatever this firmware names them) is hooked once. They cost nothing until called; when one
     * touches a card whose blur this module drives, that card's blur is applied again once.
     */
    private void installBlurMutators() {
        java.util.List<String> names = new ArrayList<>();
        try {
            for (Method m : View.class.getDeclaredMethods()) {
                String n = m.getName();
                String lower = n.toLowerCase(java.util.Locale.ROOT);
                // Setter-like names only: a per-frame draw/update path would turn repair into polling.
                if (m.getReturnType() != void.class || n.equals("semSetBlurInfo") || !lower.contains("blur")
                        || !lower.matches("^(sem)?(set|clear|reset|remove|enable|disable).*")
                        || java.lang.reflect.Modifier.isAbstract(m.getModifiers())) continue;
                try {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            if (SemBlurBridge.applying() || !(p.thisObject instanceof View)) return;
                            long started = Perf.start(Perf.BLUR_MUTATOR);
                            try {
                                State s = compositorState((View) p.thisObject);
                                if (s == null) return;
                                if (mutatorLogged.size() < 40 && mutatorLogged.add(n + "|" + p.thisObject.getClass().getName())) {
                                    Probe.log("SEM_BLUR_MUTATED", "method=" + n + " view=" + p.thisObject.getClass().getName()
                                            + " caller=" + (Probe.trace ? caller(n) : "-"));
                                }
                                s.glass.reassertBackdrop();
                            } catch (RuntimeException | LinkageError e) { Probe.error("BLUR_MUTATOR_FAILED", e); }
                            finally { Perf.end(Perf.BLUR_MUTATOR, started); }
                        }
                    });
                    names.add(n);
                } catch (RuntimeException | LinkageError e) { Probe.error("BLUR_MUTATOR_HOOK_FAILED", e); }
            }
        } catch (RuntimeException | LinkageError e) { Probe.error("BLUR_MUTATORS_UNREADABLE", e); }
        Probe.log("BLUR_MUTATORS", "hooked=" + names);
    }
    /**
     * The code that called a hooked View method: the frames after its last frame (the hooked
     * method or its LSPosed stub). Matching hook classes by name failed: LSPosed obfuscates them.
     */
    private static String blurCaller() { return caller("semSetBlurInfo"); }
    private int nestedClears;
    /** Frames below the innermost semSetBlurInfo: who issued a clear nested inside our apply. */
    private static String nestedCaller() {
        StackTraceElement[] stack = new Throwable().getStackTrace();
        int first = -1;
        for (int i = 0; i < stack.length; i++) if ("semSetBlurInfo".equals(stack[i].getMethodName())) { first = i; break; }
        if (first < 0) return "unknown";
        StringBuilder out = new StringBuilder();
        for (int i = first + 1; i < Math.min(stack.length, first + 9); i++) {
            if (out.length() > 0) out.append('<');
            out.append(stack[i].getClassName()).append('.').append(stack[i].getMethodName());
        }
        return out.toString();
    }
    private static String caller(String method) {
        StackTraceElement[] stack = new Throwable().getStackTrace();
        int last = -1;
        for (int i = 0; i < stack.length; i++) if (method.equals(stack[i].getMethodName())) last = i;
        if (last < 0 || last + 1 >= stack.length) return "unknown";
        StringBuilder out = new StringBuilder();
        for (int i = last + 1; i < Math.min(stack.length, last + 4); i++) {
            if (out.length() > 0) out.append('<');
            out.append(stack[i].getClassName()).append('.').append(stack[i].getMethodName());
        }
        return out.toString();
    }
    private static String owner(XC_MethodHook.MethodHookParam p) {
        return p.thisObject != null ? p.thisObject.getClass().getName() : ((Method) p.method).getDeclaringClass().getName();
    }
    /**
     * A touch down at the top edge with the shade closed over an app: a pull-down may follow. The
     * backdrop is captured now, ~100 ms before the shade's first frame, so cards are born in the right
     * style. On the main thread; one request per gesture, bound to it.
     */
    private boolean shadeConfigEnabled() {
        return io.github.igorcv88.oneuiliquidglass.config.ProductFlags.shadeContrastEnabled(enabled,
                io.github.igorcv88.oneuiliquidglass.config.ConfigClient::flag);
    }
    private void preOpen(long gesture) {
        Tuning t = Tuning.get();
        if (!shadeConfigEnabled() || !t.shadeAdaptive || barState == null || barState != Eligibility.BAR_SHADE || Boolean.TRUE.equals(shadeExpanded)) return;
        // R5g: no longer skipped when the shared preview is current at touch-down. It is judged at the
        // opening, 100-300 ms later, against LIVE_MAX_AGE_MS: R5f's 10 EXIT openings all had preAge=-1,
        // and gen 19 opened with a 283 ms preview and nothing else ready before the first draw. The
        // opening keeps the newer of the two (beginShadeTone); one capture per top-edge touch-down.
        if (gesture == preGesture || gesture != gestureDown) return;
        View anchor = panelView == null ? null : panelView.get();
        if (anchor == null || !anchor.isAttachedToWindow()) return;
        long requested = android.os.SystemClock.uptimeMillis();
        preGesture = gesture; preRequestAt = requested;
        // A newer gesture's capture replaces an older one that was never adopted.
        preGrid = null;
        ShadeTone.prefetch(anchor, -1, grid -> {
            if (grid != null) Probe.log("SHADE_PRECAPTURE", "up=" + android.os.SystemClock.uptimeMillis()
                    + " requestMs=" + (android.os.SystemClock.uptimeMillis() - requested)
                    + " captured=" + grid.takenAt + " current=" + (gesture == preGesture)
                    + " opened=" + Boolean.TRUE.equals(shadeExpanded)
                    + " tFromOpen=" + (Boolean.TRUE.equals(shadeExpanded) && shadeOpenAt != 0 ? android.os.SystemClock.uptimeMillis() - shadeOpenAt : -1));
            if (grid == null || gesture != preGesture) return;
            // Opened by this gesture while the capture was in flight: adopted if the opening has none yet.
            if (Boolean.TRUE.equals(shadeExpanded)) {
                if (shadeOpenAt >= requested && (shadeGrid == null || shadeGrid.generation != shadeOpens) && preValid(gesture, grid))
                    adoptGrid(grid.forGeneration(shadeOpens), "preopen");
                return;
            }
            preGrid = grid; preGridGesture = gesture;
        });
    }
    private boolean preValid(long gesture, ToneGrid grid) {
        long now = android.os.SystemClock.uptimeMillis();
        return Eligibility.preOpenValid(gesture, gestureDown, gestureUp, now - gestureUpAt, now - grid.takenAt, PRE_OPEN_LIFT_MS, PRE_OPEN_MAX_MS);
    }
    private void adoptGrid(ToneGrid grid, String state) {
        Tuning t = Tuning.get();
        float whole = grid.whole();
        long now = android.os.SystemClock.uptimeMillis();
        // A new opening decides from its midpoint; a resample keeps the decided scene's hysteresis.
        boolean scene = ShadeTone.decision(grid).body == io.github.igorcv88.oneuiliquidglass.glass.QsScene.Tone.LIGHT_SCENE;
        sceneGate.reset(); sceneGate.offer(scene, now);
        adoptGrid(grid, state, scene);
    }
    private void adoptGrid(ToneGrid grid, String state, boolean scene) {
        adoptGrid(grid, state, scene, null);
    }

    private void adoptGrid(ToneGrid grid, String state, boolean scene, Material accepted) {
        io.github.igorcv88.oneuiliquidglass.glass.PanelScene.Snapshot snapshot=ShadeTone.decision(grid);
        grid=snapshot.grid.forGeneration(shadeOpens);
        if (!Float.isFinite(grid.whole()) || grid.whole() < 0f || grid.whole() > 1f) return;
        scene=snapshot.body==io.github.igorcv88.oneuiliquidglass.glass.QsScene.Tone.LIGHT_SCENE;
        shadeGrid = grid;
        shadeGridState = state;
        long now = android.os.SystemClock.uptimeMillis();
        if (openingDecidedGen != shadeOpens) {
            openingDecidedGen = shadeOpens; openingDecidedAt = now;
            openingDecision = state; openingCaptureAge = now - grid.takenAt;
        }
        // One decision for the whole stack (the scene); a card only departs from it where its own
        // bands are clearly light or dark (VeilMath.classify).
        float whole = grid.whole();
        Boolean previousScene = shadeScene;
        ShadePalette previousPalette = shadePalette;
        boolean lockedOpening = lockedOpenings == shadeOpens;
        if (!lockedOpening) {
            ShadeDecision previous = acceptedShadeDecision;
            shadeOpticsGrid = null;
            if (accepted == null && inkRoute()) {
                // PR239 WP3: the one foreground-first decision, identity material for both inks; the
                // perceptual policy only keeps tracking Body brightness (observe), never a veil or a dim.
                configureShadePolicy();
                ShadePerceptualPolicy.Sample sample = shadeSample(grid, stackRegion(grid));
                shadePolicy.panelDim(false, 1f);
                shadePolicy.start(sample, Material.ink(false, !ShadeTone.lightText()), shadeModel());
                // Shade contrast after #239: ONE plan per opening. A repeated adoption of the same
                // generation (tuning publication, config callback, a later palette commit) keeps it;
                // only a change of the ink-relevant configuration (inkConfigKey) re-plans, once, logged.
                String key = inkConfigKey();
                boolean replan = !inkState.planned(shadeOpens) || !key.equals(inkPlanKey);
                if (replan) {
                    String cause = inkState.planned(shadeOpens) ? "config:" + state : "opening:" + state;
                    float[] nativeInk = new float[2];
                    List<io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Card> cards = inkEvidence(grid, nativeInk);
                    io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Ink[] inks =
                            ShadeInkEvidence.inks(ShadeTone.lightText(), nativeInk[0], nativeInk[1]);
                    io.github.igorcv88.oneuiliquidglass.glass.ShadeBackdropBaseline baseline =
                            io.github.igorcv88.oneuiliquidglass.glass.ShadeBackdropBaseline.sample(grid, inkBaselineRect(grid));
                    // PR240: the kept ink is the native one, or the last endorsed one over an equivalent
                    // scene and population; the decision itself is always made on this opening's evidence.
                    io.github.igorcv88.oneuiliquidglass.glass.ShadeBackdropBaseline view =
                            io.github.igorcv88.oneuiliquidglass.glass.ShadeBackdropBaseline.sample(grid, inkMemoryRect(grid));
                    io.github.igorcv88.oneuiliquidglass.glass.ShadeInkMemory.Match memory =
                            io.github.igorcv88.oneuiliquidglass.glass.ShadeInkMemory.match(inkMemory, view,
                                    inkUnits(cards), key, ShadeTone.lightText(), android.os.SystemClock.uptimeMillis());
                    inkMemoryNote = (memory.use() ? "use " : "skip ") + memory.why();
                    endorsedLattice = null; endorsedUnits = 0;
                    // The scene the ink is judged on is the notifications' area; only the memory compares
                    // the whole viewport.
                    inkScene = baseline.scene();
                    // PR240 R3: the fresh decision from the native ink on this opening's scene; the
                    // memory can only keep an other ink that is still holdable here.
                    inkState.acquire(shadeOpens, cards, inks[0], inks[1], ShadeTone.lightText(), inkScene,
                            memory.use() ? inkMemory.light : null, grid.takenAt, baseline);
                    inkPlanKey = key;
                    inkPlaceQuality = inkPlaceQuality(grid);
                    fieldReady = usableFieldEvidence();
                    logInk("SHADE_INK_DECISION", grid, true, cause);
                } else if (Probe.trace) Probe.log("SHADE_INK_PLAN_KEPT", "generation=" + shadeOpens + " state=" + state
                        + " plan=" + inkState.planReason() + " revisions=" + inkState.revisions());
                boolean light = inkState.lightInk();
                accepted = Material.ink(light != ShadeTone.lightText(), !light);
                applyInkFloor();
                logSpatial("opening", sample, accepted);
            } else if (accepted == null) {
                configureShadePolicy();
                // R5i: both inks judged on the stack's predictable region (one decision for every card).
                ShadePerceptualPolicy.Sample sample = shadeSample(grid, stackRegion(grid));
                // R5: both inks judged on the opening's own sample (ShadePerceptualPolicy.acquire).
                Material proposed = ShadeTone.materialFor(whole, null, true);
                ShadePerceptualPolicy.Choice choice = ShadePerceptualPolicy.acquire(sample, proposed,
                        ShadeTone.oppositeFor(whole, proposed, true), shadeModel(), acquireSwapGain());
                accepted = choice.material();
                Probe.log("SHADE_ACQUIRE_CHOICE", "generation=" + shadeOpens + " luma=" + whole
                        + " p90=" + sample.bright() + " proposed=" + proposed.style() + "/" + Integer.toHexString(proposed.veil)
                        + " swapGain=" + acquireSwapGain() + " hdrRatio=" + shadeHdrRatio + " " + choice.describe());
                logSpatial("opening", sample, accepted);
                // R5d: the revisions judge with the same dim gain the acquisition did (bodyGain).
                shadePolicy.panelDim(io.github.igorcv88.oneuiliquidglass.glass.ShadePanelState.SHADE.dimmed(), acquireSwapGain());
                shadePolicy.start(sample, accepted, shadeModel());
            }
            appliedOpticalRevision = shadePolicy.opticalRevision();
            scene = accepted.light;
            acceptedShadeDecision = new ShadeDecision(grid, 0, 0, Collections.emptySet(), whole, accepted);
            if (Probe.trace) Probe.log("SHADE_OPTICAL_REVISION", "generation=" + shadeOpens
                    + " capture=" + grid.takenAt + " rows=0-0 reason=" + state + " source=fixed-viewport"
                    + " oldLuma=" + (previous == null || previous.grid.generation != shadeOpens ? Float.NaN : previous.luma)
                    + " luma=" + whole + " oldStyle=" + (previous == null || previous.grid.generation != shadeOpens
                    ? "none" : previous.material.style()) + " style=" + accepted.style()
                    + " baseline=" + String.format(java.util.Locale.ROOT, "%.4f", shadePolicy.baseline()));
        }
        shadeScene = scene;
        shadePalette = accepted == null ? new ShadePalette(shadeOpens, grid, scene)
                : new ShadePalette(shadeOpens, grid.takenAt, whole, ShadePalette.wholeBright(grid), scene, accepted);
        // A lock-screen opening measures the wallpaper, not the app the next unlocked opening
        // shows: it is never held for it, and Quick Settings (whose pages share the app) keep their
        // own state. Round 11: the header and the panel dim follow the unlocked shade.
        if (!lockedOpening) lastShadePalette = shadePalette;
        if (Probe.trace) Probe.log("SHADE_PALETTE_COMMIT", "generation=" + shadeOpens
                + " state=" + state + " swap=" + shadePalette.swap
                + " lightBackdrop=" + shadePalette.lightBackdrop
                + " material=" + shadePalette.material.style()
                + " luma=" + Math.round(shadePalette.luma * 100f));
        if (compactIcons != null && (previousPalette == null || previousPalette.generation != shadeOpens
                || !previousPalette.ink.equals(shadePalette.ink)))
            compactIcons.shadeToneChanged();
        // The adjacent QS page shares this underlying app. It can use this freshly sampled scene
        // during the lateral gesture instead of briefly drawing Samsung's native discs/ink.
        if (quickSettings != null && !lockedOpening) quickSettings.shadeBackdrop(whole,
                grid.luma(grid.top, grid.top + 4 * grid.band), grid.takenAt);
        Probe.log("SHADE_PREFETCH", "generation=" + grid.generation + " state=" + state + " tFromOpen=" + (now - shadeOpenAt)
                + " age=" + (now - grid.takenAt) + " earlyDraws=" + shadeEarlyDraws + " top=" + grid.top + " band=" + grid.band
                + " scene=" + (shadeScene ? "light" : "dark") + " sceneLuma=" + String.format(java.util.Locale.ROOT, "%.2f", whole)
                + " locked=" + lockedOpening + " bar=" + barState
                + " previousScene=" + (previousScene == null ? "none" : previousScene ? "light" : "dark"));
        if (Probe.trace && shadeScene) {
            // Theme-tone labels outside the rows (the minimized group's title, section headers),
            // once the shade has finished opening, when the shelf and the group headers are shown.
            View pv = panelView == null ? null : panelView.get();
            int gen = shadeOpens;
            if (pv != null) pv.postDelayed(() -> {
                if (gen != shadeOpens || !Boolean.TRUE.equals(shadeExpanded)) return;
                for (String d : Foreground.survey(pv.getRootView(), ShadeTone.lightText(), 30)) Probe.log("TEXT_OUTSIDE", d);
                for (State st : stateSnapshot()) {
                    View r = st.row.get();
                    if (r != null && r.isShown()) for (String d : Foreground.rowSurvey(r, ShadeTone.lightText(), 20))
                        Probe.log("TEXT_ROW", "rowId=" + Integer.toHexString(System.identityHashCode(r)) + " pill=" + st.pill + " " + d);
                }
            }, 700);
        }
        for (State st : stateSnapshot()) st.invalidate();
        orphanTone();
        View anchor = panelView == null ? null : panelView.get();
        int gen = shadeOpens;
        // Rows bound or shown after the capture (a group minimised meanwhile) get the same pass.
        if (anchor != null) for (long delay : new long[] { 300, 1000 })
            anchor.postDelayed(() -> { if (gen == shadeOpens) orphanTone(); }, delay);
        // Final round of PR 233: the panel dim (debug.oulg.paneldim) is the window's, decided with the
        // opening's first material and held for the opening. An in-session revision changes the cards
        // only: switching the whole panel's colour mid-session is an unanimated jump (panelDim sets the
        // blur info once), and switching it off never took effect before SystemUI set its blur again.
        // PR239 WP3: on the ink-only route the text polarity never turns the panel dim on.
        if (!lockedOpening && inkRoute()) needDim(inkEvidence(grid, new float[2]), "legibility".equals(state));
        else if (!"legibility".equals(state)) {
            dimByNeed = false;
            panelDim(shadeConfigEnabled() && Tuning.get().textSwap && shadeSwap());
        }
        // After the dim: the header is judged over the panel as it will be shown.
        headerTone(grid);
        scheduleResample(lockedOpening ? RESAMPLE_MS : unlockedResampleInterval(now));
    }
    /**
     * In-session resampling (SHADE_RESAMPLE). The opening's capture decides the first tone; while the
     * shade stays open, the backdrop is captured again every RESAMPLE_MS (one low-resolution
     * capture below the shade window, never per frame, never while the shade is hidden), so a real
     * change behind it (the app turning from white to black) reaches the header, the cards and their
     * text. The scene changes only through sceneGate: a different reading must be confirmed by the
     * next capture, taken CONFIRM_MS later; a single transient frame or sampling noise changes
     * nothing. Each capture also feeds the header's own gated decision for its band.
     */
    static final long RESAMPLE_MS = 900, ACTIVE_RESAMPLE_MS = 250, CONFIRM_MS = 150, SCENE_DWELL_MS = 600;
    /** Faster right after a touch (an app switch, a scroll may have changed what is behind). */
    static long resampleInterval(long now) {
        if (BackdropEvents.burst(now)) return BURST_RESAMPLE_MS;
        return now - BackdropMotion.lastActive() < POPUP_ACTIVE_MS ? ACTIVE_RESAMPLE_MS : RESAMPLE_MS;
    }
    /** Right after a task change the backdrop is still settling: sample this often for BackdropEvents.BURST_MS. */
    static final long BURST_RESAMPLE_MS = 100;
    /**
     * Final round of PR 233: the unlocked shade samples on the policy's clock (SAMPLE_MS idle, faster only
     * while a change awaits confirmation) and, after a task change, at BURST_RESAMPLE_MS for
     * BackdropEvents.BURST_MS. More samples never shorten a confirmation: the policy confirms on the
     * captures' timestamps (ShadePerceptualPolicy.confirmMs), not on how many samples arrived.
     */
    private long unlockedResampleInterval(long now) {
        return BackdropEvents.burst(now) ? BURST_RESAMPLE_MS : shadePolicy.nextSampleMs();
    }
    /**
     * Another task came to the front or the stack changed (BackdropEvents): the open shade captures
     * now, and every shown pop-up measures on its next frame, instead of waiting for their periodic
     * samples. Main thread.
     */
    private void backdropChanged() {
        if (lastShadePalette != null
                && BackdropEvents.foregroundChangedAt() > lastShadePalette.sampledAt)
            lastShadePalette = null;
        // A task switch gets one immediate async color-mode sample; in-task transitions
        // (Direct -> Feed) are still covered by the bounded visible-popup watcher.
        if (p3PopupWatching) {
            main.removeCallbacks(p3PopupTick);
            if (!p3PopupQueryInFlight) main.post(p3PopupTick);
        }
        // R5e edge addendum: the open shade samples at once too; its watcher still covers a
        // switch that comes later or inside the same app.
        kickShadeColor();
        shadePolicy.taskChanged(BackdropEvents.lastChange());
        // Final round of PR 233: the unlocked shade samples at once too (gen 94 of the device log
        // ignored every task change while its backdrop alternated under a fixed material).
        if (Boolean.TRUE.equals(shadeExpanded)) CaptureHub.retrySecure();
        if (Boolean.TRUE.equals(shadeExpanded) && shadeGrid != null && resampleCancel == null) {
            main.removeCallbacks(resample);
            resampleShade();
        }
        for (State st : stateSnapshot()) {
            View v = st.background.get();
            if (v == null || !SURFACE_POPUP.equals(st.toneSurface) || !v.isShown()) continue;
            st.popupMeasureAt = 0;
            v.removeCallbacks(st.popupPoke);
            v.postOnAnimation(st.popupPoke);
        }
    }
    private final io.github.igorcv88.oneuiliquidglass.glass.ToneGate sceneGate =
            new io.github.igorcv88.oneuiliquidglass.glass.ToneGate(CONFIRM_MS, SCENE_DWELL_MS);
    private final Runnable resample = this::resampleShade;
    private Runnable resampleCancel;
    private int resampleTicket;
    private void scheduleResample(long delay) {
        main.removeCallbacks(resample);
        if (!Boolean.TRUE.equals(shadeExpanded) || shadeGrid == null || resampleCancel != null) return;
        main.postDelayed(resample, Math.max(16, delay));
    }
    private void stopResample() {
        main.removeCallbacks(resample);
        resampleTicket++;
        if (resampleCancel != null) resampleCancel.run();
        resampleCancel = null;
    }
    private void resampleShade() {
        Tuning t = Tuning.get();
        if (!shadeConfigEnabled() || !t.shadeAdaptive || !Boolean.TRUE.equals(shadeExpanded) || shadeGrid == null
                || !adaptiveShadeBar()) return;
        View anchor = panelView == null ? null : panelView.get();
        if (anchor == null || !anchor.isAttachedToWindow()) return;
        if (!anchor.isShown()) { scheduleResample(RESAMPLE_MS); return; }
        // WP4: the QS alone holds the screen, the shade under it is hidden; no capture for it. The
        // tick keeps running, so leaving the QS for the shade captures on the next one (<= 250 ms).
        if (QsBackdrop.qsOnly()) { scheduleResample(RESAMPLE_MS); return; }
        ToneGrid shared=ShadeTone.live();
        // A locked opening may hold the clock's wallpaper measurement (older than the opening):
        // only a capture taken during this opening may replace it, never one of the app before.
        if (shared != null && lockedOpenings == shadeOpens && shared.takenAt < shadeOpenAt) shared = null;
        boolean locked = lockedOpenings == shadeOpens;
        if (shared != null && shared.takenAt > (locked ? shadeGrid.takenAt : shadePolicy.lastSeen())) {
            long now=android.os.SystemClock.uptimeMillis();
            offerGrid(shared.forGeneration(shadeOpens),now-shared.takenAt);
            boolean pending=sceneGate.pending()||headerInk.pending()||shadeHeaderGate.pending();
            long idle = locked ? resampleInterval(now) : unlockedResampleInterval(now);
            scheduleResample(locked && pending ? Math.max(CONFIRM_MS, Math.min(idle,
                    sceneGate.pending() ? sceneGate.confirmIn(now) : CONFIRM_MS)) : idle);
            return;
        }
        int generation = shadeOpens, ticket = ++resampleTicket;
        long requested = android.os.SystemClock.uptimeMillis();
        boolean[] landed = {false};
        Runnable cancel = ShadeTone.prefetch(anchor, generation, grid -> {
            landed[0] = true;
            if (ticket != resampleTicket) return; // Closed or superseded meanwhile: a late capture is dropped.
            resampleCancel = null;
            if (generation != shadeOpens || !Boolean.TRUE.equals(shadeExpanded) || shadeGrid == null) return;
            // No capture possible (secure content, capture unavailable): no loop for this opening.
            if (grid == null) {
                Probe.log("SHADE_RESAMPLE", "generation=" + generation + " state=unavailable");
                if (!locked) {
                    releaseShadeOptics();
                    scheduleResample(ShadePerceptualPolicy.SAMPLE_MS);
                }
                return;
            }
            long now = android.os.SystemClock.uptimeMillis();
            try { if (grid.takenAt >= shadeGrid.takenAt) offerGrid(grid, now - requested); }
            catch (RuntimeException | LinkageError e) {
                // One failed update must not end the loop: the cards would keep this backdrop until closed.
                Probe.error("SHADE_RESAMPLE_FAILED", e);
                scheduleResample(RESAMPLE_MS);
                return;
            }
            boolean pending = sceneGate.pending() || headerInk.pending() || shadeHeaderGate.pending();
            long idle = locked ? resampleInterval(now) : unlockedResampleInterval(now);
            scheduleResample(locked && pending ? Math.max(CONFIRM_MS, Math.min(idle, sceneGate.pending() ? sceneGate.confirmIn(now) : CONFIRM_MS)) : idle);
        });
        // A capture that cannot be taken answers synchronously: nothing is in flight then.
        if (!landed[0]) resampleCancel = cancel;
    }
    private void offerGrid(ToneGrid grid, long age) {
        long now = android.os.SystemClock.uptimeMillis();
        float whole = grid.whole();
        if (!Float.isFinite(whole) || whole < 0f || whole > 1f) return;
        // The shade may remain open for several seconds without changing its tone. Feed every
        // fresh sample to QS; adoptGrid() only runs when the shade's classification changes.
        if (quickSettings != null && lockedOpenings != shadeOpens) quickSettings.shadeBackdrop(whole,
                grid.luma(grid.top, grid.top + 4 * grid.band), grid.takenAt);
        boolean light=ShadeTone.decision(grid).body==io.github.igorcv88.oneuiliquidglass.glass.QsScene.Tone.LIGHT_SCENE;
        updateShadeGrid(grid, "shared-resample", light);

    }
    /** Rows given the scene's text tone by orphanTone, restored when the shade closes. */
    private final java.util.Set<State> orphans = Collections.newSetFromMap(new WeakHashMap<>());
    /**
     * Shown rows in the open shade whose own card took no tone this opening take the scene's text
     * tone: a minimised group's rows have no card drawn (radii 0), so their tone never ran and their
     * app_name_text stayed white on the group's light glass (oulg43: two rows, swapped=false). Every
     * card's tone comes from the same scene reading, so this is the tone they would have taken.
     */
    private void orphanTone() {
        if (shadeScene == null || !Boolean.TRUE.equals(shadeExpanded)) return;
        boolean swap = shadeConfigEnabled() && Tuning.get().textSwap && shadeSwap();
        int n = 0;
        for (State st : stateSnapshot()) {
            View r = st.row.get();
            if (r == null || st.pill || st.toneOpen == shadeOpens || !r.isShown()) continue;
            st.setForeground(swap);
            if (swap) orphans.add(st); else orphans.remove(st);
            n++;
        }
        if (n > 0) Probe.log("TEXT_ORPHAN", "rows=" + n + " swap=" + swap + " generation=" + shadeOpens);
    }
    /** The shade window's last blur info and its host, SystemUI's own colour on it, and the dim applied. */
    private WeakReference<View> panelHost;
    private Object panelInfo;
    private int panelOwnColor, panelApplied;
    private int panelOwnRadius, panelAppliedRadius;
    private Object panelOwnAdjustment, panelAppliedAdjustment;
    private String lastPanelPolicy;
    private boolean panelDim;
    /**
     * The shade window's blur darkened over a light app in the dark theme (debug.oulg.paneldim):
     * the light theme's panel sits at ~235 over a white app and its cards at ~250, so they stand
     * out; the dark theme's sat at ~250 under cards of ~249 and the cards dissolved into it
     * (device screenshots, 26/10). Called for every blur SystemUI sets on the shade window.
     */
    private void panelBlur(View v, Object info) {
        Field f = Reflect.field(info.getClass(), "mBackgroundBlurColor");
        if (f == null) return;
        try {
            int now = f.getInt(info);
            Field radius = Reflect.field(info.getClass(), "mBlurRadius");
            Field gray = Reflect.field(info.getClass(), "mBGColorAdjustment");
            int nativeRadius = radius == null ? -1 : radius.getInt(info);
            Object nativeAdjustment = gray == null ? null : gray.get(info);
            boolean fresh = info != panelInfo;
            if (!dimReapplying) panelNativeCallAt = android.os.SystemClock.uptimeMillis();
            if (fresh || now != panelApplied) panelOwnColor = now;
            if (radius != null && (fresh || nativeRadius != panelAppliedRadius)) panelOwnRadius = nativeRadius;
            if (gray != null && (fresh || nativeAdjustment != panelAppliedAdjustment)) panelOwnAdjustment = nativeAdjustment;
            panelHost = new WeakReference<>(v); panelInfo = info;
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) exitListen(v);
            setPanelEngaged(LockedShadeTone.engagedRadius(panelOwnRadius));
            Tuning tuning = Tuning.get();
            boolean shade = barState == Eligibility.BAR_SHADE || Boolean.TRUE.equals(shadeExpanded);
            needDimQs = QsBackdrop.qsShare();
            float dim = panelDimTarget();
            // R5e: while the cards leave a closing shade the panel's dim moves to the cards' level
            // (ShadeExitDim); at rest, and during the opening, exactly paneldim.
            float exitVisible = exitVisible();
            float panelDimNow = dimOpening != null && dimOpening.whole() && panelDim
                    ? io.github.igorcv88.oneuiliquidglass.glass.ShadeExitDim.panelDim(dim, dimByNeed ? 0f : tuning.sfShadeDim,
                            dimByNeed || tuning.sfShadeDim > 0f, exitVisible) : dim;
            int overlay = shade ? tuning.panelColor : 0;
            int color = overlay == 0 ? panelOwnColor : ShadeTone.overNative(overlay, panelOwnColor);
            // R5: the dim eases in from the decision (DimRamp), never as one step of the whole panel.
            // R5e: coupled to the native reveal when decided in time (DimRamp.Opening).
            if (shade && panelOwnRadius > openingPeakRadius) openingPeakRadius = panelOwnRadius;
            DimRamp.Opening opening = dimOpening;
            float dimLevel = panelDim && opening != null ? opening.level(android.os.SystemClock.uptimeMillis(),
                    DimRamp.reveal(panelOwnRadius, nativeFullRadius()), tuning.panelDimRampMs) : 0f;
            int dimAlpha = io.github.igorcv88.oneuiliquidglass.glass.DimRamp.alpha(panelDimNow, dimLevel);
            panelExitAlpha = panelDimNow < dim ? dimAlpha : -1;
            // The cards' own share of the need dim: at rest's level, since their row's fade already
            // takes it away as they leave (ShadeExitDim brings the panel to a card without it).
            needDimCards(dimByNeed ? DimRamp.alpha(dim, dimLevel) : 0);
            if (opening != null && opening.whole() && openingLoggedGen != shadeOpens) main.post(() -> logOpeningOptics("whole"));
            panelApplied = dimAlpha > 0 ? ShadeTone.overNative(dimAlpha << 24, color) : color;
            panelAppliedRadius = radius == null ? nativeRadius : shade
                    ? io.github.igorcv88.oneuiliquidglass.glass.PanelBlurPolicy.radius(panelOwnRadius, tuning.panelBlurCap)
                    : panelOwnRadius;
            panelAppliedAdjustment = gray == null || !shade || tuning.panelNativeGray ? panelOwnAdjustment : null;
            if (now != panelApplied) f.setInt(info, panelApplied);
            if (radius != null && nativeRadius != panelAppliedRadius) radius.setInt(info, panelAppliedRadius);
            if (gray != null && nativeAdjustment != panelAppliedAdjustment) gray.set(info, panelAppliedAdjustment);
            panelStruct(info, tuning);
            // Stage A2: what a refracting shade card must match of this panel (its blur's progress and
            // the module's dim). Only the expanded unlocked shade counts.
            shadePanel(panelAppliedRadius, tuning.panelBlurCap,
                    !dimByNeed && panelDim && dim > 0f && opening != null && opening.cardsDimmed(dimLevel) ? dim : 0f,
                    barState == Eligibility.BAR_SHADE && Boolean.TRUE.equals(shadeExpanded));
            updateTopFeather(v, barState == Eligibility.BAR_SHADE && Boolean.TRUE.equals(shadeExpanded),
                    tuning.panelBlurCap, DimRamp.reveal(panelOwnRadius, nativeFullRadius()));
            if (shadeOverLock()) {
                lockedPullFrame();
                main.removeCallbacks(lockedPanelSettle);
                main.postDelayed(lockedPanelSettle, LOCKED_SETTLE_MS);
            }
            if (Probe.trace) {
                String diag = "shade=" + shade + " bar=" + barState + " nativeRadius=" + panelOwnRadius + " appliedRadius=" + panelAppliedRadius
                        + " nativeAdjustment=" + (panelOwnAdjustment == null ? "none" : panelOwnAdjustment.toString())
                        + " appliedAdjustment=" + (panelAppliedAdjustment == null ? "none" : "native")
                        + " nativeColor=" + Integer.toHexString(panelOwnColor) + " appliedColor=" + Integer.toHexString(panelApplied)
                        + " overlay=" + Integer.toHexString(overlay) + " dim=" + dim;
                if (!diag.equals(lastPanelPolicy)) { lastPanelPolicy=diag; Probe.log("PANEL_BLUR_POLICY",diag); }
            }
        } catch (IllegalAccessException | RuntimeException e) { Probe.error("PANEL_DIM_FAILED", e); }
    }

    private WeakReference<View> topFeatherRef;
    private static final String TOP_FEATHER_TAG = "oulg_top_feather";
    /**
     * Duoasa/Liquid-Glass-Design-Spec §2.4: soft top-edge dark feather gradient behind bare
     * floating chrome when panel blur is zero/light. Leaves cards and lower backdrop sharp.
     */
    private void updateTopFeather(View host, boolean unlockedShade, int panelBlurCap, float reveal) {
        if (!(host instanceof android.view.ViewGroup)) return;
        boolean show = io.github.igorcv88.oneuiliquidglass.glass.TopFeatherGradient.shouldShow(
                unlockedShade, panelBlurCap, reveal);
        float alpha = show ? Math.max(0f, Math.min(1f, reveal)) : 0f;
        Runnable apply = () -> {
            try {
                android.view.ViewGroup group = (android.view.ViewGroup) host;
                View overlay = topFeatherRef == null ? null : topFeatherRef.get();
                if (overlay != null && overlay.getParent() != group) overlay = null;
                if (overlay == null) {
                    if (!show) return;
                    overlay = group.findViewWithTag(TOP_FEATHER_TAG);
                    if (overlay == null) {
                        overlay = new View(group.getContext()) {
                            private final android.graphics.Paint p = new android.graphics.Paint();
                            private int cachedH;
                            @Override protected void onDraw(android.graphics.Canvas c) {
                                int h = getHeight(), w = getWidth();
                                if (h <= 0 || w <= 0) return;
                                if (cachedH != h) {
                                    cachedH = h;
                                    float[] pos = io.github.igorcv88.oneuiliquidglass.glass.TopFeatherGradient.positions(
                                            io.github.igorcv88.oneuiliquidglass.glass.TopFeatherGradient.DEFAULT_STOPS,
                                            io.github.igorcv88.oneuiliquidglass.glass.TopFeatherGradient.DEFAULT_ANCHOR_FRAC,
                                            io.github.igorcv88.oneuiliquidglass.glass.TopFeatherGradient.DEFAULT_FEATHER_FRAC);
                                    int[] cols = io.github.igorcv88.oneuiliquidglass.glass.TopFeatherGradient.argbStops(
                                            pos,
                                            io.github.igorcv88.oneuiliquidglass.glass.TopFeatherGradient.DEFAULT_START_OPACITY,
                                            io.github.igorcv88.oneuiliquidglass.glass.TopFeatherGradient.DEFAULT_FLOOR_OPACITY,
                                            io.github.igorcv88.oneuiliquidglass.glass.TopFeatherGradient.DEFAULT_ANCHOR_FRAC,
                                            io.github.igorcv88.oneuiliquidglass.glass.TopFeatherGradient.DEFAULT_FEATHER_FRAC,
                                            io.github.igorcv88.oneuiliquidglass.glass.TopFeatherGradient.DEFAULT_EXPONENT);
                                    p.setShader(new android.graphics.LinearGradient(
                                            0f, 0f, 0f, h, cols, pos, android.graphics.Shader.TileMode.CLAMP));
                                }
                                c.drawRect(0f, 0f, w, h, p);
                            }
                        };
                        overlay.setTag(TOP_FEATHER_TAG);
                        overlay.setClickable(false);
                        overlay.setFocusable(false);
                        overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                        android.view.ViewGroup.LayoutParams lp = new android.view.ViewGroup.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT);
                        group.addView(overlay, 0, lp);
                    }
                    topFeatherRef = new WeakReference<>(overlay);
                }
                if (show) {
                    if (overlay.getVisibility() != View.VISIBLE) overlay.setVisibility(View.VISIBLE);
                    if (Math.abs(overlay.getAlpha() - alpha) > 0.01f) overlay.setAlpha(alpha);
                } else if (overlay.getVisibility() != View.GONE) {
                    overlay.setAlpha(0f);
                    overlay.setVisibility(View.GONE);
                }
            } catch (RuntimeException e) { Probe.error("TOP_FEATHER_FAILED", e); }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) apply.run();
        else main.post(apply);
    }

    /**
     * PR 235 R5: the panel's tag for the compositor's structure operator (sfhook/struct.h), set on the
     * info SystemUI (or this module) is applying. Only with sf.clear st:1; the gate is
     * PanelStructTag.reason (unlocked shade open, the Quick Settings panel known not to be on screen expanded,
     * cards refracting).
     */
    private PanelStructTag panelStructTag;
    private String lastPanelStruct;
    private WeakReference<Object> shadeController;
    private void panelStruct(Object info, Tuning tuning) {
        PanelStructTag tag = (tuning.sfShadeStruct || tuning.sfQsStruct) ? resolvePanelStruct(info) : panelStructTag;
        float ambient = ambientQs();
        PanelStructTag.Qs qs = PanelStructTag.qs(qsSurface());
        PanelStructTag.Owner owner = panelStructOwner(tuning, qs, ambient);
        String gate = owner == PanelStructTag.Owner.NONE ? panelStructReason(tuning, qs, ambient) : null;
        String now = "";
        boolean changed = false;
        if (tag != null) {
            try {
                changed = tag.apply(info, owner);
                // Read back only when the info changed: this runs on every blur info of every frame.
                if (changed) now = " now=" + java.util.Arrays.toString(tag.read(info));
            } catch (IllegalAccessException | RuntimeException e) { Probe.error("PANEL_STRUCT_FAILED", e); }
        }
        panelStructHold.reset();
        logPanelStruct(tuning, tag, gate, qs, ambient, " via=info owner=" + owner + " changed=" + changed + now);
        schedulePanelStructPoll(tag);
    }
    /**
     * One PANEL_STRUCT line per change of a discrete state (compiled, resolved, gate, tagged, bar,
     * expanded, the Quick Settings state, the ambient veto). R5b logged the raw expansion fractions in
     * the key: one line per frame of every opening (139 in two stages) on the main thread. The raw
     * values still ride on each line (qsSurface: shown, alpha, visible share, expansion).
     */
    private void logPanelStruct(Tuning tuning, PanelStructTag tag, String gate, PanelStructTag.Qs qs, float ambient, String extra) {
        String state = "compiled=" + tuning.sfShadeStruct + " panelSwitch=" + tuning.shadeStructPanel
                + " resolved=" + (tag != null ? "yes" : panelStructAttempts.used() == 0 ? "notTried" : "no:" + panelStructAttempts.used())
                + " gate=" + (gate == null ? "open" : gate) + " tagged=" + (tag != null && tag.tagged())
                + " bar=" + barState + " expanded=" + shadeExpanded + " qs=" + qs
                + " ambientQs=" + (ambient < 0f ? "unknown" : ambient > 0.001f ? "open" : "closed");
        if (state.equals(lastPanelStruct)) return;
        lastPanelStruct = state;
        float[] q = qsSurfaceValues;
        Probe.log("PANEL_STRUCT", state + " qsSurface=" + (q[0] < 0.5f ? "none" : "shown:" + (q[1] >= 0.5f)
                + ",alpha:" + round2(q[2]) + ",share:" + round2(q[3]) + ",expansion:" + round2(q[4]))
                + " ambient=" + round2(ambient) + extra + (tag == null ? "" : " " + tag.describe()));
    }
    private static String round2(float v) { return String.format(java.util.Locale.ROOT, "%.2f", v); }
    /**
     * R5c: while the unlocked shade is open (and the tag's field is known) the gate is read again every
     * PANEL_STRUCT_POLL_MS (reflective reads only, never per frame): Quick Settings can open over the
     * panel, or close, without SystemUI setting the panel's blur again. Removing the tag is immediate
     * (fail closed); putting it back needs the gate open on two polls in a row, so a page crossing
     * does not toggle it every poll. R5b polled only while tagged: a panel kept untagged by the gate at
     * the opening's first info was never tagged again until the shade closed.
     */
    private static final long PANEL_STRUCT_POLL_MS = 120;
    /** While an expanded Quick Settings holds the gate closed: its hand-off is read within ~2 frames. */
    private static final long PANEL_STRUCT_HANDOFF_POLL_MS = 33;
    private final PanelStructTag.Hold panelStructHold = new PanelStructTag.Hold();
    /** One poll in flight at most: callers (every shade update, every blur info) never postpone it. */
    private boolean panelStructPollPosted;
    private void schedulePanelStructPoll(PanelStructTag tag) {
        if (panelStructPollPosted || tag == null || barState == null || barState != Eligibility.BAR_SHADE
                || !Boolean.TRUE.equals(shadeExpanded)) return;
        panelStructPollPosted = true;
        main.postDelayed(panelStructPoll, panelStructHold.awaitingHandoff() ? PANEL_STRUCT_HANDOFF_POLL_MS : PANEL_STRUCT_POLL_MS);
    }
    private final Runnable panelStructPoll = () -> {
        panelStructPollPosted = false;
        PanelStructTag tag = panelStructTag;
        if (tag == null) return;
        Tuning t = Tuning.get();
        float ambient = ambientQs();
        PanelStructTag.Qs qs = PanelStructTag.qs(qsSurface());
        PanelStructTag.Owner owner = panelStructOwner(t, qs, ambient);
        String gate = owner == PanelStructTag.Owner.NONE ? panelStructReason(t, qs, ambient) : null;
        boolean ownerSwitched = owner != PanelStructTag.Owner.NONE && tag.owner() != PanelStructTag.Owner.NONE
                && owner != tag.owner();
        if (ownerSwitched || panelStructHold.refresh(gate, tag.tagged(), qs)) {
            logPanelStruct(t, tag, gate, qs, ambient, " via=poll owner=" + owner);
            refreshPanelStruct();
        }
        schedulePanelStructPoll(tag);
    };
    private boolean panelStructWanted(Tuning t) {
        return panelStructOwner(t, PanelStructTag.qs(qsSurface()), ambientQs()) != PanelStructTag.Owner.NONE;
    }
    private PanelStructTag.Owner panelStructOwner(Tuning t, PanelStructTag.Qs qs, float ambient) {
        boolean unlockedOpen = barState != null && barState == Eligibility.BAR_SHADE && Boolean.TRUE.equals(shadeExpanded);
        boolean qsEnabled = enabled && io.github.igorcv88.oneuiliquidglass.config.ConfigClient.flag(
                io.github.igorcv88.oneuiliquidglass.config.ProductFlags.QUICK_SETTINGS);
        return PanelStructTag.resolveOwner(t.sfShadeStruct, t.shadeStructPanel,
                t.shadeRefract && t.sfShadeRefract && shadeConfigEnabled(),
                t.sfQsStruct, PanelStructTag.qsStructEnabled(), qsEnabled, unlockedOpen, qs, ambient);
    }
    private String panelStructReason(Tuning t, PanelStructTag.Qs qs, float ambient) {
        boolean unlockedOpen = barState != null && barState == Eligibility.BAR_SHADE && Boolean.TRUE.equals(shadeExpanded);
        return PanelStructTag.reason(t.sfShadeStruct, t.shadeStructPanel,
                t.shadeRefract && t.sfShadeRefract && shadeConfigEnabled(), unlockedOpen, qs, ambient);
    }
    /** Applies the panel's last info again so a changed gate reaches the compositor now. */
    private void refreshPanelStruct() {
        View host = panelHost == null ? null : panelHost.get();
        if (host == null || panelInfo == null || !host.isAttachedToWindow()) return;
        try { semSetBlurInfo(host, panelInfo); }
        catch (ReflectiveOperationException | RuntimeException e) { Probe.error("PANEL_STRUCT_REFRESH_FAILED", e); }
    }
    /** AmbientState.mQsExpansionFraction through the shade controller (read-only); -1 unknown. */
    private float ambientQs() {
        Object controller = shadeController == null ? null : shadeController.get();
        Object ambient = Reflect.read(controller, "mAmbientState");
        Object f = Reflect.read(ambient, "mQsExpansionFraction");
        if (!(f instanceof Float)) f = Reflect.read(controller, "mQsExpansionFraction");
        return f instanceof Float && Float.isFinite((Float) f) ? (Float) f : -1f;
    }
    /** The Quick Settings root's presence (QuickSettingsEdgeLight.surface); null before the hooks exist. */
    private final float[] qsSurfaceValues = new float[5];
    private float[] qsSurface() {
        if (quickSettings == null) { qsSurfaceValues[0] = 0f; return qsSurfaceValues; }
        try { return quickSettings.surface(qsSurfaceValues); }
        catch (RuntimeException e) { qsSurfaceValues[0] = 0f; return qsSurfaceValues; }
    }
    /**
     * The info's corner storage, found through the firmware's own builder (PanelStructTag.discover /
     * discoverFour). R5 device run: the R4 resolver cached its first null for the whole SystemUI process,
     * logged before any collection, and nothing showed why. Now a success is kept for the process
     * (one SemBlurInfo class); a failure is tried again at most once per shade opening, at most
     * PANEL_STRUCT_ATTEMPTS times, never per frame; every attempt logs PANEL_STRUCT_FIELD with the step
     * reached, the setters the builder has, what each probe found, and the fields of the built infos and
     * of the panel's own info (PANEL_STRUCT_ABI).
     */
    static final int PANEL_STRUCT_ATTEMPTS = 3;
    private final PanelStructTag.Attempts panelStructAttempts = new PanelStructTag.Attempts(PANEL_STRUCT_ATTEMPTS);
    private PanelStructTag resolvePanelStruct(Object received) {
        if (panelStructTag != null) return panelStructTag;
        if (!panelStructAttempts.take(shadeOpens)) return null;
        String step = "class";
        StringBuilder d = new StringBuilder("attempt=" + panelStructAttempts.used() + "/" + PANEL_STRUCT_ATTEMPTS);
        try {
            Class<?> info = Class.forName("android.view.SemBlurInfo");
            Class<?> b = Class.forName("android.view.SemBlurInfo$Builder");
            StringBuilder setters = new StringBuilder();
            for (java.lang.reflect.Method m : b.getMethods())
                if (m.getName().toLowerCase(java.util.Locale.ROOT).contains("corner"))
                    setters.append(setters.length() == 0 ? "" : ";").append(m.getName()).append(java.util.Arrays.toString(m.getParameterTypes()).replace("class ", ""));
            d.append(" setters=").append(setters.length() == 0 ? "none" : setters);
            d.append(" receivedClass=").append(received == null ? "null" : received.getClass().getName());
            step = "mode";
            int mode = info.getField("BLUR_MODE_WINDOW").getInt(null);
            java.lang.reflect.Method single = null, four = null;
            try { single = b.getMethod("setBackgroundCornerRadius", float.class); } catch (NoSuchMethodException e) { /* absent */ }
            try { four = b.getMethod("setBackgroundCornerRadius", float.class, float.class, float.class, float.class); } catch (NoSuchMethodException e) { /* absent */ }
            PanelStructTag.Slot one = null, many = null;
            Object built1 = null, built4 = null;
            if (single != null) {
                step = "single";
                Object builder = panelStructBuilder(b, mode);
                single.invoke(builder, PanelStructTag.SENTINEL);
                built1 = b.getMethod("build").invoke(builder);
                one = PanelStructTag.discover(built1, PanelStructTag.SENTINEL);
            }
            if (four != null) {
                step = "four";
                Object builder = panelStructBuilder(b, mode);
                float[] s4 = PanelStructTag.SENTINELS4;
                four.invoke(builder, s4[0], s4[1], s4[2], s4[3]);
                built4 = b.getMethod("build").invoke(builder);
                many = PanelStructTag.discoverFour(built4, s4);
            }
            step = "reconcile";
            PanelStructTag.Slot slot = PanelStructTag.reconcile(one, many, single != null, four != null);
            // The slot must also exist on the class SystemUI hands the panel (not a subclass mismatch).
            if (slot != null && received != null) {
                java.lang.reflect.Field probe = slot.isArray() ? slot.array : slot.fields[0];
                if (!probe.getDeclaringClass().isInstance(received)) { d.append(" classMismatch=true"); slot = null; }
            }
            d.append(" single=").append(single == null ? "absent" : one == null ? "none" : one)
                    .append(" four=").append(four == null ? "absent" : many == null ? "none" : many)
                    .append(" result=").append(slot == null ? "none" : slot);
            if (slot != null) panelStructTag = new PanelStructTag(slot);
            Probe.log("PANEL_STRUCT_FIELD", d.toString());
            if (slot == null || panelStructAttempts.used() == 1) {
                Probe.log("PANEL_STRUCT_ABI", "built1=" + PanelStructTag.dump(built1));
                Probe.log("PANEL_STRUCT_ABI", "built4=" + PanelStructTag.dump(built4));
                Probe.log("PANEL_STRUCT_ABI", "received=" + PanelStructTag.dump(received));
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Probe.log("PANEL_STRUCT_FIELD", d + " result=failed");
            Probe.error("PANEL_STRUCT_FIELD_FAILED", step, e instanceof java.lang.reflect.InvocationTargetException
                    && e.getCause() != null ? e.getCause() : e);
        }
        return panelStructTag;
    }
    private static Object panelStructBuilder(Class<?> b, int mode) throws ReflectiveOperationException {
        try { return b.getConstructor(int.class).newInstance(mode); }
        catch (NoSuchMethodException e) {
            Object builder = b.getConstructor().newInstance();
            b.getMethod("setBlurMode", int.class).invoke(builder, mode);
            return builder;
        }
    }

    /** Re-evaluates the panel's settle once its radius has stopped moving (ShadePanelState.STABLE_MS). */
    private final Runnable shadePanelPoll = () -> {
        if (io.github.igorcv88.oneuiliquidglass.glass.ShadePanelState.SHADE.poll(android.os.SystemClock.uptimeMillis()))
            shadePanelChanged();
    };
    private void shadePanel(int appliedRadius, int cap, float dimAlpha, boolean expanded) {
        io.github.igorcv88.oneuiliquidglass.glass.ShadePanelState panel = io.github.igorcv88.oneuiliquidglass.glass.ShadePanelState.SHADE;
        boolean changed = panel.update(appliedRadius, cap, dimAlpha, expanded, android.os.SystemClock.uptimeMillis());
        main.removeCallbacks(shadePanelPoll);
        if (panel.pending()) main.postDelayed(shadePanelPoll, io.github.igorcv88.oneuiliquidglass.glass.ShadePanelState.STABLE_MS + 10);
        if (changed) {
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) shadePanelChanged();
            else main.post(this::shadePanelChanged);
        } else if (panel.departing()) {
            // R4: a held card's alpha follows the panel's blur, which moves without redrawing the rows.
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) shadeDepartureFrame(appliedRadius);
            else main.post(() -> shadeDepartureFrame(appliedRadius));
        }
    }
    /**
     * R4: redraws the cards that hold their refraction through the panel's departure (their pre-draw sets the alpha).
     * R5g: their region radius follows the panel's applied radius in the same frame (followDeparture).
     */
    private void shadeDepartureFrame(int panelPx) {
        for (State st : stateSnapshot()) {
            View v = st.background.get();
            if (v == null || st.compBridge == null || !st.compBridge.departHeld()) continue;
            try { st.compBridge.followDeparture(panelPx); }
            catch (ReflectiveOperationException | RuntimeException e) { Probe.error("SHADE_DEPARTURE_RADIUS_FAILED", e); }
            v.invalidate();
        }
    }
    /**
     * The firmware's radius for the shade resting open over the lock screen (0: not seen yet). Not
     * nativeSettledRadius: that one takes the peak of any opening, a pull let go half way included,
     * and a low value would end the cards' own blur early on the next pull.
     */
    private int lockedSettledRadius;
    private static final long LOCKED_SETTLE_MS = 300;
    private final Runnable lockedPanelSettle = this::lockedPanelSettled;
    private void lockedPanelSettled() {
        if (!shadeOverLock()) return;
        // A finger holding the panel still is not a resting shade.
        if (!gestureUp) { main.postDelayed(lockedPanelSettle, LOCKED_SETTLE_MS); return; }
        if (!LockedShadeTone.restsOpen(barState, panelOwnRadius) || lockedSettledRadius == panelOwnRadius) return;
        lockedSettledRadius = panelOwnRadius;
        Probe.log("LOCKED_PANEL_SETTLED", "nativeRadius=" + panelOwnRadius + " appliedRadius=" + panelAppliedRadius);
        lockedPullFrame();
    }
    /** The radius the panel opens to over the lock screen, as applied (panelblurcap over the firmware's own). */
    private int panelFullRadius() {
        return io.github.igorcv88.oneuiliquidglass.glass.PanelBlurPolicy.radius(
                lockedSettledRadius > 0 ? lockedSettledRadius : DimRamp.NATIVE_FULL_RADIUS, Tuning.get().panelBlurCap);
    }
    /** The panel's blur moved over the lock screen: the cards' own blur makes up the rest in this frame (LockedPullBlur). */
    private void lockedPullFrame() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { main.post(this::lockedPullFrame); return; }
        int full = panelFullRadius();
        for (State st : stateSnapshot()) {
            View v = st.background.get();
            if (v == null || st.compBridge == null) continue;
            try { if (st.compBridge.followLockedPull(full)) v.invalidate(); }
            catch (ReflectiveOperationException | RuntimeException e) { Probe.error("LOCKED_PULL_BLUR_FAILED", e); }
        }
    }
    /** The panel's blur settled or unsettled, or its dim changed: unlocked-shade cards follow it now. */
    private void shadePanelChanged() {
        if (!Tuning.get().shadeRefract) return;
        int rebuilt = 0;
        for (State st : stateSnapshot()) {
            View v = st.background.get();
            if (v == null) continue;
            boolean redraw = false;
            try {
                if (st.compBridge != null) redraw |= st.compBridge.refreshShadePanel();
                if (st.semBridge != null) redraw |= st.semBridge.refreshShadePanel();
            } catch (ReflectiveOperationException | RuntimeException e) { Probe.error("SHADE_PANEL_REFRESH_FAILED", e); }
            if (redraw) { v.invalidate(); rebuilt++; }
        }
        Probe.log("SHADE_PANEL_STATE", io.github.igorcv88.oneuiliquidglass.glass.ShadePanelState.SHADE.describe() + " rebuilt=" + rebuilt);
    }
    /** Push a saved shade-window parameter live, without reintroducing the blur on a closing panel. */
    private void refreshPanelBlur() {
        View host=panelHost==null?null:panelHost.get();
        if(host==null||panelInfo==null||!host.isAttachedToWindow()||!Boolean.TRUE.equals(shadeExpanded))return;
        try { semSetBlurInfo(host,panelInfo); }
        catch(ReflectiveOperationException|RuntimeException e){Probe.error("PANEL_BLUR_REFRESH_FAILED",e);}
    }
    /**
     * Turns the panel dim on for this opening's scene. R5: from this decision the dim eases in over
     * paneldimramp ms (DimRamp); the panel's blur is set again every frame until it is whole
     * (dimRampFrame), and SystemUI's own blur calls meanwhile take the same level.
     */
    private void panelDim(boolean on) {
        if (!on) dimByNeed = false;
        if (panelDim == on) return;
        panelDim = on;
        long now = android.os.SystemClock.uptimeMillis();
        int ramp = Tuning.get().panelDimRampMs;
        panelDimStart = now;
        float reveal = DimRamp.reveal(panelOwnRadius, nativeFullRadius());
        dimOpening = on ? new DimRamp.Opening(now, reveal, openingDrawnGen == shadeOpens && shadeOpenAt != 0) : null;
        Probe.log("PANEL_DIM", "on=" + on + " alpha=" + panelDimTarget() + " rampMs=" + ramp
                + " tFromOpen=" + (now - shadeOpenAt) + " nativeRadius=" + panelOwnRadius
                + (on ? " reveal=" + round2(reveal) + " coupled=" + dimOpening.coupled + " cardDrawn=" + (openingDrawnGen == shadeOpens) : ""));
        View host = panelHost == null ? null : panelHost.get();
        // Turned off only by the closing shade, whose own blur calls restore the colour: setting the
        // last (fully open) blur again there would flash it back. A ramp in progress just stops.
        if (!on) { needDimCards = 0; stopDimRamp("off"); return; }
        if (host == null || panelInfo == null) return;
        if (ramp <= 0) {
            try { semSetBlurInfo(host, panelInfo); }
            catch (ReflectiveOperationException | RuntimeException e) { Probe.error("PANEL_DIM_FAILED", e); }
            return;
        }
        dimRampFrames = 0;
        dimRampMidLogged = false;
        if (!dimRampRunning) { dimRampRunning = true; android.view.Choreographer.getInstance().postFrameCallback(dimRampFrame); }
    }
    private long panelDimStart;
    /** R5e: this opening's dim (null while off). */
    private DimRamp.Opening dimOpening;
    /**
     * R5e exit (ShadeExitDim): the cards' visibility, latched while none reports.
     * R5g: one progress for panel and cards, taken in the shade window's own pre-draw (exitFrame) from
     * the rows' alpha of the frame being drawn, and applied to the panel in that same pre-draw. R5f
     * accumulated a running max per animation time from each card's pre-draw and re-applied the panel
     * blur in a frame callback, i.e. on the next frame: device gen 19 drew nine cards withdrawn
     * (shown .0035) under a panel at 0x2a (42/255) for one frame, its value for visibility .94.
     */
    private float exitVisibleLatched = 1f;
    private static final float[] EXIT_MILESTONES = { 0.5f, 0.25f, 0.1f, 0.02f, 0f };
    /** The panel dim alpha applied below paneldim by the exit (-1: none), for SHADE_EXIT_DIM. */
    private int panelExitAlpha = -1, panelExitLogged = -2;
    /** The view tree the exit pre-draw listens on (the shade window's), and the listener. */
    private WeakReference<ViewTreeObserver> exitTree;
    private final ViewTreeObserver.OnPreDrawListener exitPreDraw = () -> { exitFrame(); return true; };
    /** Listens on the shade window's pre-draw once its view is known (panelBlur), moving with it. */
    private void exitListen(View host) {
        ViewTreeObserver tree = host.getViewTreeObserver();
        ViewTreeObserver old = exitTree == null ? null : exitTree.get();
        if (old == tree) return;
        if (old != null && old.isAlive()) old.removeOnPreDrawListener(exitPreDraw);
        if (!tree.isAlive()) { exitTree = null; return; }
        tree.addOnPreDrawListener(exitPreDraw);
        exitTree = new WeakReference<>(tree);
    }
    /**
     * R5g: the shade window is about to draw. The rows' highest alpha among the cards that steer the
     * exit (State.exitRowAlpha) is this frame's visibility; when it moved, the panel's blur info is
     * re-applied now, before the draw that also records (or withdraws) the cards' regions.
     */
    private void exitFrame() {
        if (dimOpening == null || !dimOpening.whole() || !panelDim) { exitVisibleLatched = 1f; return; }
        long now = android.os.SystemClock.uptimeMillis();
        java.util.List<State> states = stateSnapshot();
        if (exitRows.length < states.size()) exitRows = new float[states.size() * 2];
        int n = 0;
        for (State st : states) exitRows[n++] = st.exitRowAlpha(now);
        float v = io.github.igorcv88.oneuiliquidglass.glass.ShadeExitDim.frameVisible(exitVisibleLatched, exitRows, n);
        boolean qsMoved = dimByNeed && Math.abs(QsBackdrop.qsShare() - needDimQs) > 0.01f;
        if (Math.abs(v - exitVisibleLatched) < 0.5f / 255f && !qsMoved) return;
        exitVisibleLatched = v;
        exitReapplyNow();
    }
    private float[] exitRows = new float[16];
    private float exitVisible() { return exitVisibleLatched; }
    private void exitReset() { exitVisibleLatched = 1f; panelExitAlpha = -1; panelExitLogged = -2; }
    private void exitReapplyNow() {
        View host = panelHost == null ? null : panelHost.get();
        if (!panelDim || host == null || panelInfo == null || !host.isAttachedToWindow()) return;
        dimReapplying = true;
        try { semSetBlurInfo(host, panelInfo); }
        catch (ReflectiveOperationException | RuntimeException e) { Probe.error("PANEL_DIM_FAILED", e); }
        finally { dimReapplying = false; }
        if (Probe.trace && panelExitAlpha != panelExitLogged && (panelExitAlpha < 0 || panelExitLogged < 0
                || Math.abs(panelExitAlpha - panelExitLogged) >= 4)) {
            panelExitLogged = panelExitAlpha;
            Probe.log("SHADE_EXIT_DIM", "generation=" + shadeOpens + " visible=" + round2(exitVisibleLatched)
                    + " panelAlpha=" + (panelExitAlpha < 0 ? "rest" : String.valueOf(panelExitAlpha))
                    + " nativeRadius=" + panelOwnRadius + " sync=preDraw");
        }
    }
    /** R5g: View.semSetBlurInfo(SemBlurInfo), looked up once (it ran through getMethod/forName on every call). */
    private static java.lang.reflect.Method semSetBlurInfo;
    private static void semSetBlurInfo(View host, Object info) throws ReflectiveOperationException {
        java.lang.reflect.Method m = semSetBlurInfo;
        if (m == null) semSetBlurInfo = m = View.class.getMethod("semSetBlurInfo", Class.forName("android.view.SemBlurInfo"));
        m.invoke(host, info);
    }
    /** R5e: the last blur call SystemUI made (not this module's re-application), and the frame it covers. */
    private long panelNativeCallAt;
    private boolean dimReapplying;
    private static final long NATIVE_CALL_FRAME_MS = 20;
    /** R5e: the settled native shade radius learned from completed openings (0: none yet, use the reference). */
    private int nativeSettledRadius, openingPeakRadius;
    private int nativeFullRadius() { return nativeSettledRadius > 0 ? nativeSettledRadius : DimRamp.NATIVE_FULL_RADIUS; }
    /** R5e: the opening's decision and first drawn card, for OPENING_OPTICS (one line per opening). */
    private int openingDecidedGen = -1, openingDrawnGen = -1, openingLoggedGen = -1;
    private long openingDecidedAt, openingCaptureAge, openingDrawnAt;
    private String openingDecision, openingDrawnSource, openingDrawnStyle;
    private int openingDrawnDimAlpha;
    private float openingDrawnReveal;
    private boolean openingDrawnCardsDimmed;
    private boolean dimRampRunning, dimRampMidLogged;
    private int dimRampFrames;
    /** One frame of the dim's onset: the panel's blur set again at the current level, until it is whole. */
    private final android.view.Choreographer.FrameCallback dimRampFrame = frameNanos -> {
        dimRampRunning = false;
        View host = panelHost == null ? null : panelHost.get();
        if (!panelDim || host == null || panelInfo == null || !host.isAttachedToWindow() || !Boolean.TRUE.equals(shadeExpanded)) {
            stopDimRamp("cancelled");
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        Tuning t = Tuning.get();
        // R5e: while SystemUI itself sets the blur every frame (the native reveal), its calls carry the
        // level; this callback sets it again only once they stop (or never came).
        DimRamp.Opening opening = dimOpening;
        // The level this frame (latched once whole); the whole level is always set once more here.
        float level = opening == null ? 0f : opening.level(now, DimRamp.reveal(panelOwnRadius, nativeFullRadius()), t.panelDimRampMs);
        if (level >= 1f || now - panelNativeCallAt > NATIVE_CALL_FRAME_MS) {
            dimReapplying = true;
            try { semSetBlurInfo(host, panelInfo); }
            catch (ReflectiveOperationException | RuntimeException e) { Probe.error("PANEL_DIM_FAILED", e); stopDimRamp("failed"); return; }
            finally { dimReapplying = false; }
        }
        dimRampFrames++;
        if (!dimRampMidLogged && opening != null && !opening.coupled && DimRamp.cardsDimmed(level)) {
            dimRampMidLogged = true;
            Probe.log("PANEL_DIM_RAMP", "phase=cards t=" + (now - panelDimStart) + " level=" + String.format(java.util.Locale.ROOT, "%.2f", level)
                    + " appliedColor=" + Integer.toHexString(panelApplied) + " frames=" + dimRampFrames);
        }
        if (level >= 1f) {
            Probe.log("PANEL_DIM_RAMP", "phase=whole t=" + (now - panelDimStart) + " appliedColor=" + Integer.toHexString(panelApplied)
                    + " frames=" + dimRampFrames + " nativeRadius=" + panelOwnRadius + " coupled=" + (opening != null && opening.coupled));
            logOpeningOptics("whole");
            return;
        }
        dimRampRunning = true;
        android.view.Choreographer.getInstance().postFrameCallback(this.dimRampFrame);
    };
    private void stopDimRamp(String why) {
        if (dimRampRunning) {
            android.view.Choreographer.getInstance().removeFrameCallback(dimRampFrame);
            dimRampRunning = false;
            Probe.log("PANEL_DIM_RAMP", "phase=" + why + " t=" + (android.os.SystemClock.uptimeMillis() - panelDimStart) + " frames=" + dimRampFrames);
        }
    }
    private final HeaderToneController headerInk = new HeaderToneController();
    private void headerTone(ToneGrid grid) {
        View pv=panelView==null?null:panelView.get();
        Tuning t=Tuning.get();
        String headerFlag=io.github.igorcv88.oneuiliquidglass.config.ConfigClient.override("headertone");
        String textFlag=io.github.igorcv88.oneuiliquidglass.config.ConfigClient.override("textswap");
        boolean headerOn=headerFlag==null?t.headerTone:!"0".equals(headerFlag);
        boolean textOn=textFlag==null?t.textSwap:!"0".equals(textFlag);
        if(!shadeConfigEnabled()||!headerOn||!textOn){restoreHeader();return;}
        composeHeader(grid);
        if(pv!=null)headerInk.update(pv.getRootView(),grid,!panelDim?0f:dimByNeed?needDim.target():t.panelDim);
    }
    /** Republish on a material/configuration decision, never just because another sample arrived. */
    private void updateShadeGrid(ToneGrid grid, String source, boolean light) {
        if (lockedOpenings != shadeOpens) {
            ShadePalette current = shadePalette;
            // Round R2: no capture of this opening adopted yet (a held palette, or nothing): this sample is
            // the opening's acquisition, never a confirmation against the previous opening's policy state.
            boolean acquired = shadeGrid != null && shadeGrid.generation == shadeOpens;
            if (current == null || current.generation != shadeOpens || current.tuningGeneration != Tuning.generation
                    || current.nativeLightText != ShadeTone.lightText() || !acquired) {
                if (!acquired) Probe.log("SHADE_ACQUIRE", "generation=" + shadeOpens + " source=" + source
                        + " up=" + android.os.SystemClock.uptimeMillis() + " captured=" + grid.takenAt
                        + " ageMs=" + (android.os.SystemClock.uptimeMillis() - grid.takenAt)
                        + " tFromOpen=" + (shadeOpenAt == 0 ? -1 : android.os.SystemClock.uptimeMillis() - shadeOpenAt)
                        + " held=" + (current != null && current.generation == shadeOpens));
                adoptGrid(grid, source, light);
                return;
            }
            if (inkRoute()) { offerInk(grid, source); return; }
            // R5i: the same region rule as the opening, read live; never a card's own position.
            ShadePerceptualPolicy.Sample sample = shadeSample(grid, stackRegion(grid));
            ShadePerceptualPolicy.Model model = shadeModel();
            Material proposal = ShadePerceptualPolicy.initial(sample,
                    ShadeTone.materialFor(grid.whole(), current.lightBackdrop, true), model);
            Material opposite = ShadePerceptualPolicy.initial(sample,
                    ShadeTone.oppositeFor(grid.whole(), current.material, true), model);
            configureShadePolicy();
            shadePolicy.panelDim(io.github.igorcv88.oneuiliquidglass.glass.ShadePanelState.SHADE.dimmed(), acquireSwapGain());
            Material accepted = shadePolicy.offer(sample, proposal, opposite, model);
            ShadePerceptualPolicy.Trace trace = shadePolicy.lastTrace();
            if (Probe.trace && trace != null) Probe.log("SHADE_POLICY_SAMPLE", "generation=" + shadeOpens
                    + " source=" + source + " age=" + (android.os.SystemClock.uptimeMillis() - grid.takenAt)
                    + " up=" + android.os.SystemClock.uptimeMillis() + " " + trace.describe()
                    + " optics=" + shadePolicy.opticsNote() + " hdrRatio=" + shadeHdrRatio
                    + " dim=" + (shadePolicy.dimOn() ? "on" : "off") + " dimGain=" + shadePolicy.dimGain()
                    + " weight=" + String.format(java.util.Locale.ROOT, "%.3f", shadePolicy.bodyWeight()));
            if (accepted != null) { logSpatial("legibility", sample, accepted); adoptGrid(grid, "legibility", accepted.light, accepted); }
            else if (shadePolicy.opticalRevision() != appliedOpticalRevision) applyShadeOptics(grid);
            return;
        }
        Material next = ShadeTone.materialFor(grid.whole(), light, true);
        ShadePalette old = shadePalette;
        if (old == null || shadeGrid == null || old.generation != shadeOpens
                || old.scene != light
                || old.swap != next.swap || old.lightBackdrop != next.light
                || old.configRevision != io.github.igorcv88.oneuiliquidglass.config.ConfigClient.revision()
                || old.tuningGeneration != Tuning.generation || old.nativeLightText != ShadeTone.lightText()) {
            adoptGrid(grid, source, light);
        } else {
            shadeGrid = grid;
            headerTone(grid);
        }
    }

    /**
     * PR239 WP3: a fresh capture of the unlocked opening on the ink-only route. Body brightness keeps
     * its tracking (observe); the ink policy may confirm a polarity change (the material is re-adopted,
     * identity), the secondary opacity and the exceptional corrections the cards then read.
     */
    private void offerInk(ToneGrid grid, String source) {
        ShadePerceptualPolicy.Sample sample = shadeSample(grid, stackRegion(grid));
        // Body brightness keeps its own optical tracking; it is never evidence of a backdrop change.
        shadePolicy.observe(sample);
        long now = android.os.SystemClock.uptimeMillis();
        float[] nativeInk = new float[2];
        List<io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Card> cards = inkEvidence(grid, nativeInk);
        io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Ink[] inks =
                ShadeInkEvidence.inks(ShadeTone.lightText(), nativeInk[0], nativeInk[1]);
        io.github.igorcv88.oneuiliquidglass.glass.ShadeBackdropBaseline base = inkState.baseline();
        io.github.igorcv88.oneuiliquidglass.glass.ShadeBackdropBaseline lattice = base == null ? null
                : io.github.igorcv88.oneuiliquidglass.glass.ShadeBackdropBaseline.sample(grid, base.rect());
        // Reliable: fresh (R5g freshness), two-dimensional, of this opening, not the whole-capture fallback.
        boolean reliable = now - grid.takenAt <= io.github.igorcv88.oneuiliquidglass.glass.CardBasis.FRESH_MS
                && grid.spatial() && grid.generation == shadeOpens
                && !(cards.size() == 1 && cards.get(0).key() == 0);
        io.github.igorcv88.oneuiliquidglass.glass.ShadeBackdropBaseline whole =
                io.github.igorcv88.oneuiliquidglass.glass.ShadeBackdropBaseline.sample(grid, inkMemoryRect(grid));
        inkScene = io.github.igorcv88.oneuiliquidglass.glass.ShadeBackdropBaseline.sample(grid, inkBaselineRect(grid)).scene();
        boolean changed = inkState.offer(shadeOpens, cards, inks[0], inks[1], grid.takenAt, lattice, inkScene,
                reliable);
        if (reliable && !fieldReady) fieldReady = usableFieldEvidence();
        if (inkState.endorsedAt() == grid.takenAt) {
            endorsedLattice = whole;
            endorsedUnits = inkUnits(cards);
        }
        if (changed) {
            // Atomic: foreground polarity, its secondary floor and (identity) material in one commit.
            applyInkFloor();
            logInk("SHADE_INK_DECISION", grid, true, source);
            boolean light = inkState.lightInk();
            Material m = Material.ink(light != ShadeTone.lightText(), !light);
            logSpatial("legibility", sample, m);
            adoptGrid(grid, "legibility", m.light, m);
            return;
        }
        if (Probe.trace || inkState.switchPending()) logInk("SHADE_INK_SAMPLE", grid, false, source);
        if (shadePolicy.opticalRevision() != appliedOpticalRevision) applyShadeOptics(grid);
        else for (State st : stateSnapshot()) st.inkPass();
        if (reliable && !inkState.switchPending()) needDim(cards, false);
        // The header has its own band and decision: it follows every sample, not only a card change.
        headerTone(grid);
    }

    /** This opening's panel dim follows the light text's need (needDim), not the fixed paneldim. */
    private boolean dimByNeed;
    private final io.github.igorcv88.oneuiliquidglass.glass.ShadeNeedDim needDim =
            new io.github.igorcv88.oneuiliquidglass.glass.ShadeNeedDim();
    /** The need dim's alpha on the panel now; a refracting card draws the same over its own region. */
    private int needDimCards;
    private float needDimQs;
    /**
     * Ink-only route, unlocked: the last resort, once the ink policy kept the light text (the dark one
     * would not read on every notification). What that text needs under the notifications' own text
     * ({@code cards}, inkEvidence) darkens the panel, never a card by itself. paneldim is
     * the fixed minimum under it (0: only when needed). Dark text takes no black. {@code decided}: a
     * polarity change, applied without waiting for a second sample.
     */
    private void needDim(List<io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy.Card> cards, boolean decided) {
        Tuning t = Tuning.get();
        boolean light = shadeConfigEnabled() && Boolean.TRUE.equals(inkState.lightInk());
        float need = light && t.shadeExceptional && shadeHdrRatio <= 1f
                ? io.github.igorcv88.oneuiliquidglass.glass.ShadeNeedDim.need(cards) : 0f;
        float target = light ? Math.max(t.panelDim, need) : 0f;
        long now = android.os.SystemClock.uptimeMillis();
        float was = dimByNeed ? needDim.target() : 0f;
        boolean fresh = !dimByNeed;
        dimByNeed = true;
        if (fresh) {
            needDim.start(target);
            if (target > 0f) panelDim(true);
        } else {
            boolean moved = decided || target < t.panelDim || needDim.target() < t.panelDim
                    ? needDim.move(target, now) : needDim.offer(target, now);
            if (moved && !panelDim) {
                // The first dim of an opening that needed none: DimRamp eases it in.
                needDim.start(target);
                panelDim(true);
            } else if (moved && !needDimRunning) {
                needDimRunning = true;
                android.view.Choreographer.getInstance().postFrameCallback(needDimFrame);
            }
        }
        if (Probe.trace && was != needDim.target()) Probe.log("SHADE_NEED_DIM", "generation=" + shadeOpens + " cards=" + cards.size()
                + " need=" + round2(need) + " min=" + t.panelDim + " from=" + round2(was) + " to=" + round2(needDim.target())
                + " lightInk=" + light + " fresh=" + fresh);
    }
    private boolean needDimRunning;
    private final android.view.Choreographer.FrameCallback needDimFrame = nanos -> {
        needDimRunning = false;
        if (!dimByNeed || !panelDim || !Boolean.TRUE.equals(shadeExpanded)) return;
        exitReapplyNow();
        if (!needDim.moving(android.os.SystemClock.uptimeMillis())) return;
        needDimRunning = true;
        android.view.Choreographer.getInstance().postFrameCallback(this.needDimFrame);
    };
    /** The panel's dim at rest now: the need's (gone where Quick Settings takes the panel) or paneldim. */
    private float panelDimTarget() {
        return dimByNeed ? needDim.value(android.os.SystemClock.uptimeMillis()) * (1f - needDimQs) : Tuning.get().panelDim;
    }
    private void needDimCards(int alpha) {
        if (alpha == needDimCards) return;
        needDimCards = alpha;
        for (State st : stateSnapshot()) st.invalidate();
    }

    /**
     * Round R2: Body brightness follows a tracked optical change (ShadePerceptualPolicy.track)
     * without a polarity decision: each shade card takes the new whole-viewport basis (the basis
     * the material was decided on) and the policy's weight, and BodyRamp retargets from what is on
     * screen. The palette, the rows and the foreground are not touched.
     */
    private void applyShadeOptics(ToneGrid grid) {
        shadeOpticsQuick = shadePolicy.opticsFast();
        try { applyShadeOpticsNow(grid); } finally { shadeOpticsQuick = false; }
    }
    /** Set while a fast-confirmed optical change is handed to the cards: it eases over BodyRamp.OPENING_MS. */
    private boolean shadeOpticsQuick;
    /** How long a backdrop reading stands without a new capture while captures are refused. */
    static final long OPTICS_UNSEEN_MS = 1000;
    /**
     * Whether the last capture seen no longer speaks for the screen: a later one was refused as secure
     * (the content did change: an app's splash is the system's and is captured, its own window is
     * not), a task came after it, or it aged out.
     */
    static boolean opticsUnseen(boolean secureRefused, long lastSeen, long foregroundAt, long now) {
        return secureRefused || foregroundAt > lastSeen || now - lastSeen >= OPTICS_UNSEEN_MS;
    }
    /**
     * The backdrop cannot be captured any more (secure content, e.g. an app of a profile whose policy
     * forbids it; capture failures): the cards kept the last colour until the shade closed. They keep
     * the last luminance, so the ink does not move without evidence, and ease to a neutral light. The
     * next capture that lands is a change to confirm again.
     */
    private void releaseShadeOptics() {
        long now = android.os.SystemClock.uptimeMillis();
        if (shadeGrid == null || shadeGrid.generation != shadeOpens
                || !opticsUnseen(CaptureHub.secureRefused(), shadePolicy.lastSeen(), BackdropEvents.foregroundChangedAt(), now)
                || !shadePolicy.releaseOptics()) return;
        ToneGrid last = shadeOpticsGrid != null && shadeOpticsGrid.generation == shadeOpens ? shadeOpticsGrid : shadeGrid;
        applyShadeOptics(last.withoutColor(now));
    }
    private void applyShadeOpticsNow(ToneGrid grid) {
        appliedOpticalRevision = shadePolicy.opticalRevision();
        shadeOpticsGrid = grid;
        int cards = 0, hidden = 0;
        for (State st : stateSnapshot()) {
            int r = st.applyOptics(grid);
            if (r > 0) cards++; else if (r == 0) hidden++;
            // Not toned yet in this opening: its next draw reads shadeOpticsGrid, so it needs one.
            else if (st.glass != null) st.invalidate();
        }
        long now = android.os.SystemClock.uptimeMillis();
        float[] rgb = new float[3];
        if (!grid.wholeColor(rgb)) java.util.Arrays.fill(rgb, grid.whole());
        Probe.log("SHADE_OPTICS", "generation=" + shadeOpens + " up=" + now + " captured=" + grid.takenAt
                + " ageMs=" + (now - grid.takenAt) + " " + shadePolicy.opticsNote()
                + " mean=" + String.format(java.util.Locale.ROOT, "%.4f", grid.whole())
                + " p90=" + String.format(java.util.Locale.ROOT, "%.4f", grid.wholeBright())
                + " rgb=" + String.format(java.util.Locale.ROOT, "%.3f/%.3f/%.3f", rgb[0], rgb[1], rgb[2])
                + " cards=" + cards + " hiddenCards=" + hidden);
    }

    private void restoreHeader() {
        headerInk.clear();
        shadeHeaderGate.reset(); shadeHeaderLight = null;
        if (quickSettings != null) quickSettings.shadeHeader(null);
    }
    /**
     * The clock and date drawn over the notification shade are One UI 9's Compose header
     * (SecQuickSettingHeader), the same one the QS panel shows: its labels follow this decision,
     * from the top bands of the capture (where the header rests), while only the shade is open.
     */
    private final io.github.igorcv88.oneuiliquidglass.glass.ToneGate shadeHeaderGate =
            new io.github.igorcv88.oneuiliquidglass.glass.ToneGate(CONFIRM_MS, HeaderToneController.DWELL_MS);
    private Boolean shadeHeaderLight;
    private void composeHeader(ToneGrid grid) {
        if (quickSettings == null) return;
        float luma = grid.luma(grid.top, grid.top + 4 * grid.band);
        if (!Float.isFinite(luma) || luma < 0f || luma > 1f) return;
        boolean light=ShadeTone.decision(grid).header==io.github.igorcv88.oneuiliquidglass.glass.QsScene.Tone.LIGHT_SCENE;
        if(shadeHeaderLight!=null&&shadeHeaderLight==light)return;
        shadeHeaderLight=light;
        quickSettings.shadeHeader(light);
    }
    /**
     * First frame of a shade opening: the backdrop tone starts over. A pre-open capture younger than
     * PRE_OPEN_MAX_MS is adopted at once; otherwise one is asked for now, before the panel or any
     * card is visible, and applies only to this generation. Cards drawn before it lands keep their
     * theme's native look (no veil, no swap): over a white app the body stays light and only the
     * text tone changes when the capture lands, instead of a light card turning grey.
     */
    /**
     * Generation of the last opening that started over the lock screen (debug.oulg.lockedshadetone).
     * Its capture measures the wallpaper and feeds only the notification cards.
     */
    private int lockedOpenings = -1;
    /** Settled after the native expansion (~150 ms) and the 120/360 ms body ramps. */
    private static final long PRESENTED_PROBE_MS = 700L;
    /**
     * Trace only: the first glass card of a locked opening, captured below its window (what the
     * blur receives) and as presented (PresentedProbe), against the band the body was computed
     * from. Body rectangle: the drawn background (mActualHeight), inset 15 % so the rim, the edge
     * light and most of the text stay out; p50 is the robust figure.
     */
    private void schedulePresentedProbe(int generation) {
        View anchor = panelView == null ? null : panelView.get();
        if (anchor == null) return;
        anchor.postDelayed(() -> {
            if (shadeOpens != generation || lockedOpenings != generation || barState == null
                    || barState != Eligibility.BAR_SHADE_LOCKED) return;
            for (State state : stateSnapshot()) {
                View bg = state.background.get();
                if (bg == null || !bg.isShown() || state.glass == null || !SURFACE_SHADE.equals(state.toneSurface)) continue;
                int[] xy = new int[2];
                bg.getLocationOnScreen(xy);
                Object actual = Reflect.read(bg, "mActualHeight");
                int h = actual instanceof Integer && (Integer) actual > 0 ? Math.min((Integer) actual, bg.getHeight()) : bg.getHeight();
                int ix = bg.getWidth() * 15 / 100, iy = h * 15 / 100;
                android.graphics.Rect body = new android.graphics.Rect(xy[0] + ix, xy[1] + iy, xy[0] + bg.getWidth() - ix, xy[1] + h - iy);
                String card = "generation=" + generation + " viewId=" + Integer.toHexString(System.identityHashCode(bg))
                        + " rect=" + body.toShortString() + " viewH=" + bg.getHeight() + " drawnH=" + h
                        + " band{mean=" + state.fmt3(state.bodyMeanLuma) + " p90=" + state.fmt3(state.bodyBright)
                        + " rgb=" + state.fmt3(state.bodyBackdrop[0]) + "/" + state.fmt3(state.bodyBackdrop[1]) + "/" + state.fmt3(state.bodyBackdrop[2])
                        + " weight=" + state.fmt3(state.bodyWeight) + "} light=" + state.fmt3(state.glass.bodyLightLuma())
                        + " alpha=" + state.fmt3(bg.getAlpha());
                boolean started = io.github.igorcv88.oneuiliquidglass.glass.PresentedProbe.run(bg, body, (source, presented) ->
                        Probe.log("BODY_PRESENTED", card + " source=" + source.describe() + " presented=" + presented.describe()
                                + " presentedMinusSource=" + state.fmt3(presented.p50() - source.p50())
                                + " bar=" + barState + " tFromOpen=" + (shadeOpenAt == 0 ? -1 : android.os.SystemClock.uptimeMillis() - shadeOpenAt)));
                if (!started) Probe.log("BODY_PRESENTED", card + " state=notStarted");
                return;
            }
            Probe.log("BODY_PRESENTED", "generation=" + generation + " state=noGlassCard");
        }, PRESENTED_PROBE_MS);
    }
    /** How the opening's grid was adopted (SHADE_PREFETCH state: shared-live, preopen, sample, wallpaper, ...). */
    private String shadeGridState;
    /** Bars whose expanded shade takes the measured tone: the unlocked shade, and the locked one. */
    private boolean adaptiveShadeBar() {
        // Round 11: the pull over the lock screen (bar 1, panel engaged) is part of the locked opening.
        return LockedShadeTone.adaptiveBar(barState, Tuning.get().lockedShadeTone) || lockedShadeOpening();
    }
    /**
     * An expanded shade over the lock screen. The bar can still read KEYGUARD when the panel starts
     * expanding; that opening is picked up when the bar turns SHADE_LOCKED (BAR_STATE).
     */
    private boolean lockedShadeOpening() {
        return LockedShadeTone.lockedOpening(barState, shadeExpanded, Tuning.get().lockedShadeTone, panelEngaged);
    }
    /** Round 11: the bar a card's material is resolved for (BAR_SHADE while the shade is open over the lock screen). */
    Integer surfaceBar() {
        return LockedShadeTone.surfaceBar(barState, shadeExpanded, Tuning.get().lockedShadeTone, panelEngaged);
    }
    /** The shade is open over the lock screen and its cards take the unlocked shade's surface. */
    boolean shadeOverLock() { return Eligibility.locked(barState) && lockedShadeOpening(); }
    /** The panel's blur is engaged (a pull of the shade, see LockedShadeTone.PULL_RADIUS). */
    private boolean panelEngaged;
    private void setPanelEngaged(boolean engaged) {
        if (engaged != panelEngaged) {
            panelEngaged = engaged;
            // Kept through an unlock under the open shade: the cards are still listed before the panel.
            if (!engaged) BlurRegionOrder.setActive(false);
            // The blur can pass through 0 as the bar turns SHADE_LOCKED, with no card refreshed after it.
            else if (Eligibility.locked(barState)) BlurRegionOrder.setActive(true);
            // Synchronous: the clock moves in the pull's first frame (round 12).
            io.github.igorcv88.oneuiliquidglass.clock.ClockHooks.onShadeOverLock(LockedShadeTone.clockFrozen(barState, panelEngaged));
            main.post(this::panelEngagedChanged);
        }
    }
    /**
     * Round 11: the pull over the lock screen starts the locked opening at once (the unlocked
     * shade's tone from its first frame) and every card takes the shade's surface; a pull let go
     * returns them to the lock screen's.
     */
    private void panelEngagedChanged() {
        if (barState == null || barState != Eligibility.BAR_KEYGUARD) return;
        boolean opening = lockedShadeOpening();
        Probe.log("LOCKED_SHADE_SURFACE", "engaged=" + panelEngaged + " opening=" + opening + " generation=" + shadeOpens
                + " started=" + (lockedOpenings == shadeOpens));
        if (opening && lockedOpenings != shadeOpens && shadeConfigEnabled() && Tuning.get().shadeAdaptive) beginShadeTone(null);
        for (State st : stateSnapshot()) {
            if (st.glass != null) st.applyP3Mode(lockedP3Mode, "lockedShadeSurface", P3DisplayProbe.edgeCompatEnabled());
            st.refreshLens(); st.invalidate();
        }
    }
    private void beginShadeTone(Object controller) {
        stopResample();
        int generation = shadeOpens;
        ShadePalette prior = lastShadePalette;
        shadeGrid = null; shadeScene = null; shadePalette = null;
        shadeOpenAt = android.os.SystemClock.uptimeMillis(); shadeCards = 0; shadeEarlyDraws = 0;
        openingPeakRadius = 0;
        exitReset();
        Tuning t = Tuning.get();
        // Over the lock screen (debug.oulg.lockedshadetone) the opening measures its own backdrop
        // and never reuses an unlocked capture, a pre-open grid or a held palette.
        boolean locked = lockedShadeOpening();
        boolean adaptive = t.shadeAdaptive && (barState != null && barState == Eligibility.BAR_SHADE || locked);
        ToneGrid pre = preGrid;
        preGrid = null;
        long preAge = pre == null ? -1 : shadeOpenAt - pre.takenAt;
        boolean preOk = pre != null && preValid(preGridGesture, pre)
                && BackdropEvents.foregroundChangedAt() <= pre.takenAt;
        // Round R2: why no pre-open capture was ready (13/13 device openings had preValid=false
        // preAge=-1): the gesture's capture, when one was asked for, is reported in flight with its age.
        boolean preInFlight = pre == null && preGesture == gestureDown && preRequestAt > 0;
        Probe.log("SHADE_OPEN_BEGIN", "generation=" + generation + " adaptive=" + adaptive + " locked=" + locked
                + " bar=" + barState + " preAge=" + preAge + " preValid=" + preOk
                + " up=" + shadeOpenAt + " preInFlightMs=" + (preInFlight ? shadeOpenAt - preRequestAt : -1)
                + " previewAgeMs=" + ShadeTone.liveAge() + " capture=" + io.github.igorcv88.oneuiliquidglass.glass.CaptureHub.available()
                + " sinceUnlockMs=" + (unlockedAt == 0 ? -1 : shadeOpenAt - unlockedAt));
        if (!adaptive) return;
        if (locked) {
            lockedOpenings = generation;
            // The lock wallpaper as the clock last measured it, for this scene only: the cards are
            // drawn with it from the opening's first frame; the opening's own capture replaces it.
            View sceneView = panelView == null ? null : panelView.get();
            long now = android.os.SystemClock.uptimeMillis();
            String scene = null;
            try { if (sceneView != null) scene = io.github.igorcv88.oneuiliquidglass.clock.ClockHooks.lockSceneToken(sceneView.getContext()); }
            catch (RuntimeException | LinkageError e) { scene = null; }
            ToneGrid wallpaper = io.github.igorcv88.oneuiliquidglass.glass.LockWallpaperTone.grid(scene, generation, now);
            if (wallpaper != null) adoptGrid(wallpaper, "wallpaper");
            else Probe.log("SHADE_PREFETCH", "generation=" + generation + " state=wallpaperSkipped reason="
                    + io.github.igorcv88.oneuiliquidglass.glass.LockWallpaperTone.refusal(scene, now)
                    + " sceneNow=" + scene + " last={" + io.github.igorcv88.oneuiliquidglass.glass.LockWallpaperTone.describe(now) + "}");
            prefetchShade(controller, generation);
            if (Probe.trace) schedulePresentedProbe(generation);
            return;
        }
        ToneGrid current=ShadeTone.live();
        if(current!=null && BackdropEvents.lastChange()>current.takenAt)current=null;
        if(current!=null && (!preOk || current.takenAt>=pre.takenAt)) {
            adoptGrid(current.forGeneration(generation),"shared-live");
            return;
        }
        if (preOk) { adoptGrid(pre.forGeneration(generation), "preopen"); return; }
        boolean holdValid = prior != null && paletteHoldValid(prior.sampledAt, shadeOpenAt,
                BackdropEvents.foregroundChangedAt(), prior.configRevision,
                io.github.igorcv88.oneuiliquidglass.config.ConfigClient.revision(),
                prior.tuningGeneration, Tuning.generation, prior.nativeLightText, ShadeTone.lightText());
        boolean holdAllowed = paletteHoldAllowed(io.github.igorcv88.oneuiliquidglass.glass.CaptureHub.available(),
                unlockedAt == 0 ? -1 : shadeOpenAt - unlockedAt);
        if (holdValid && !holdAllowed) Probe.log("SHADE_PALETTE_HOLD", "generation=" + generation
                + " state=refused reason=captureAvailable ageMs=" + (shadeOpenAt - prior.sampledAt));
        if (holdValid && holdAllowed) {
            // A secure lockscreen can interrupt capture for ~2 seconds after unlock.
            // Hold the last complete palette instead of drawing native-white first
            // and moving text/icons asynchronously. A new capture replaces it at once.
            shadePalette = prior.heldFor(generation);
            shadeScene = shadePalette.scene;
            Probe.log("SHADE_PALETTE_HOLD", "generation=" + generation
                    + " ageMs=" + (shadeOpenAt - prior.sampledAt)
                    + " swap=" + shadePalette.swap);
            if (compactIcons != null) compactIcons.shadeToneChanged();
        }
        prefetchShade(controller, generation);
    }
    /** The opening's own capture (SHADE_PREFETCH), adopted unless a better one landed meanwhile. */
    private void prefetchShade(Object controller, int generation) {
        Object panel = controller == null ? (panelView == null ? null : panelView.get()) : Reflect.read(controller, "mView");
        View anchor = panel instanceof View && ((View) panel).isAttachedToWindow() ? (View) panel : null;
        for (State state : stateSnapshot()) {
            if (anchor != null) break;
            View v = state.background.get(); if (v != null && v.isAttachedToWindow()) anchor = v;
        }
        if (anchor == null) { Probe.log("SHADE_PREFETCH", "generation=" + generation + " state=unavailable reason=noView"); return; }
        int attempt = ++prefetchAttempt;
        long requested = android.os.SystemClock.uptimeMillis();
        prefetchCancel = ShadeTone.prefetch(anchor, generation, grid -> {
            long dt = android.os.SystemClock.uptimeMillis() - shadeOpenAt;
            if (attempt != prefetchAttempt) {
                Probe.log("SHADE_PREFETCH", "generation=" + generation + " state=superseded attempt=" + attempt + " tFromOpen=" + dt);
                return;
            }
            prefetchCancel = null;
            if (generation != shadeOpens || !Boolean.TRUE.equals(shadeExpanded)) {
                Probe.log("SHADE_PREFETCH", "generation=" + generation + " state=cancel tFromOpen=" + dt);
                return;
            }
            if (grid == null) { Probe.log("SHADE_PREFETCH", "generation=" + generation + " state=unavailable tFromOpen=" + dt); return; }
            // Every rejection is logged: generation 50 (device, 6/12) closed after 2 s with no
            // SHADE_PREFETCH line at all, so which of these returned could not be told.
            String reject = BackdropEvents.foregroundChangedAt() > grid.takenAt ? "foregroundChanged since=" + (grid.takenAt - BackdropEvents.foregroundChangedAt())
                    : !Tuning.get().shadeAdaptive ? "notAdaptive"
                    : !adaptiveShadeBar() && !lockedShadeOpening() ? "bar=" + barState
                    // A pre-open (or the lock wallpaper's) measurement adopted meanwhile is kept,
                    // except a lock wallpaper one, which this capture of the live screen replaces.
                    : shadeGrid != null && shadeGrid.generation == generation && !"wallpaper".equals(shadeGridState) ? "alreadyAdopted state=" + shadeGridState
                    : null;
            if (reject != null) {
                Probe.log("SHADE_PREFETCH", "generation=" + generation + " state=rejected reason=" + reject + " tFromOpen=" + dt
                        + " captureMs=" + (grid.takenAt - requested));
                return;
            }
            adoptGrid(grid, "sample");
        });
        // Watchdog: a capture that has not answered is reported with the hub's state and asked for
        // again (bounded), instead of leaving the opening unmeasured until it closes.
        main.removeCallbacks(prefetchWatch);
        prefetchWatchGeneration = generation;
        prefetchWatchTries = 0;
        main.postDelayed(prefetchWatch, PREFETCH_WATCH_MS[0]);
    }
    private int prefetchAttempt, prefetchWatchGeneration = -1, prefetchWatchTries;
    private Runnable prefetchCancel;
    /** When an unanswered opening capture is reported and asked for again (ms after the request). */
    private static final long[] PREFETCH_WATCH_MS = {250L, 400L, 700L, 1000L};
    private final Runnable prefetchWatch = this::prefetchWatch;
    private void prefetchWatch() {
        int generation = prefetchWatchGeneration;
        if (generation != shadeOpens || !Boolean.TRUE.equals(shadeExpanded) || shadeOpenAt == 0) return;
        boolean measured = shadeGrid != null && shadeGrid.generation == generation && !"wallpaper".equals(shadeGridState);
        if (measured) return;
        Probe.log("SHADE_PREFETCH", "generation=" + generation + " state=stalled try=" + prefetchWatchTries
                + " tFromOpen=" + (android.os.SystemClock.uptimeMillis() - shadeOpenAt)
                + " adopted=" + (shadeGrid != null && shadeGrid.generation == generation ? shadeGridState : "none")
                + " hub={" + io.github.igorcv88.oneuiliquidglass.glass.CaptureHub.state() + "}");
        if (prefetchWatchTries >= PREFETCH_WATCH_MS.length - 1) return;
        Runnable cancel = prefetchCancel;
        prefetchCancel = null;
        if (cancel != null) cancel.run();
        int tries = prefetchWatchTries + 1;
        prefetchShade(null, generation);
        prefetchWatchTries = tries;
        main.removeCallbacks(prefetchWatch);
        main.postDelayed(prefetchWatch, PREFETCH_WATCH_MS[tries]);
    }
    static boolean paletteHoldValid(long sampledAt, long now, long foregroundAt,
                                    long savedRevision, long revision, int savedTuning, int tuning,
                                    boolean savedLightText, boolean lightText) {
        return sampledAt <= now && now - sampledAt <= SHADE_PALETTE_HOLD_MS
                && foregroundAt <= sampledAt && savedRevision == revision
                && savedTuning == tuning && savedLightText == lightText;
    }

    private void endShadeTone() {
        if (shadeOpenAt == 0) return;
        // Withdraw before reconciliation, including direct lifecycle calls.
        shadePalette = null;
        shadeScene = null;
        // Closing withdraws the sole shade-ink owner; restore native shelf filters once.
        if (compactIcons != null) compactIcons.shadeToneChanged();
        Probe.log("SHADE_OPEN_END", "generation=" + shadeOpens + " durationMs=" + (android.os.SystemClock.uptimeMillis() - shadeOpenAt)
                + " cards=" + shadeCards + " earlyDraws=" + shadeEarlyDraws + " sampled=" + (shadeGrid != null) + " source=" + shadeGridState
                + " intercepted=" + Foreground.interceptions());
        logOpeningOptics("end");
        // R5e: an opening that reached the settled shade teaches the native settled radius.
        if (openingPeakRadius > LockedShadeTone.PULL_RADIUS && android.os.SystemClock.uptimeMillis() - shadeOpenAt >= 500)
            nativeSettledRadius = openingPeakRadius;
        openingPeakRadius = 0;
        exitReset();
        stopResample();
        shadeGrid = null; shadeOpenAt = 0; shadeGridState = null; shadeOpticsGrid = null;
        main.removeCallbacks(prefetchWatch);
        prefetchAttempt++;
        if (prefetchCancel != null) { Runnable c = prefetchCancel; prefetchCancel = null; c.run(); }
        restoreHeader();
        for (State st : new ArrayList<>(orphans)) st.setForeground(false);
        orphans.clear();
        panelDim(false);
    }
    /** R5e: a card of this opening is about to be drawn visibly for the first time (FIRST_VISIBLE_MATERIAL). */
    void openingDrawn(String source, String style) {
        if (openingDrawnGen == shadeOpens || shadeOpenAt == 0) return;
        openingDrawnGen = shadeOpens; openingDrawnAt = android.os.SystemClock.uptimeMillis();
        openingDrawnSource = source; openingDrawnStyle = style;
        openingDrawnDimAlpha = panelApplied >>> 24;
        openingDrawnReveal = DimRamp.reveal(panelOwnRadius, nativeFullRadius());
        DimRamp.Opening o = dimOpening;
        openingDrawnCardsDimmed = panelDim && o != null && o.cardsDimmed(0f);
    }
    /**
     * R5e: OPENING_OPTICS, one line per opening (when the dim is whole, or at the end): the decision
     * (state, time, capture age), the first drawn card (time, source, material, dim and reveal then,
     * card level), whether the decision preceded it, and when the dim became whole.
     */
    private void logOpeningOptics(String why) {
        int gen = shadeOpens;
        if (openingLoggedGen == gen || shadeOpenAt == 0) return;
        openingLoggedGen = gen;
        DimRamp.Opening o = dimOpening;
        boolean decided = openingDecidedGen == gen, drawn = openingDrawnGen == gen;
        Probe.log("OPENING_OPTICS", "generation=" + gen + " why=" + why
                + " decision=" + (decided ? openingDecision : "none")
                + " decisionT=" + (decided ? openingDecidedAt - shadeOpenAt : -1)
                + " captureAgeMs=" + (decided ? openingCaptureAge : -1)
                + " firstDrawnT=" + (drawn ? openingDrawnAt - shadeOpenAt : -1)
                + " firstSource=" + (drawn ? openingDrawnSource : "none") + " firstMaterial=" + (drawn ? openingDrawnStyle : "none")
                + " commitBeforeDrawn=" + (decided && (!drawn || openingDecidedAt <= openingDrawnAt))
                + " dimTarget=" + (panelDim ? DimRamp.alpha(panelDimTarget(), 1f) : 0)
                + " dimAtDrawn=" + (drawn ? openingDrawnDimAlpha : -1)
                + " revealAtDrawn=" + (drawn ? round2(openingDrawnReveal) : "na")
                + " cardLevelAtDrawn=" + (drawn && openingDrawnCardsDimmed ? "dimmed" : "plain")
                + " coupled=" + (o != null && o.coupled) + " revealAtDecision=" + (o == null ? "na" : round2(o.revealAtDecision))
                + " dimWholeT=" + (o != null && o.wholeAt() >= 0 ? o.wholeAt() - shadeOpenAt : -1)
                + " nativeFull=" + nativeFullRadius());
    }
    private void installShade() {
        Class<?> c = resolve("com.android.systemui.shade.NotificationPanelViewController");
        if (c == null) c = resolve("com.android.systemui.statusbar.phone.NotificationPanelViewController");
        if (c != null) {
            try { XposedBridge.hookAllConstructors(c, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) { updateShade(p.thisObject); }
            }); shadeHook = true; } catch (RuntimeException | LinkageError e) { Probe.error("SHADE_CONSTRUCTOR_FAILED", e); }
        }
        // This reads the controller's actual expanded height, rather than treating a row expansion as QS.
        if (hook(c, "setExpandedHeightInternal", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                updateShade(p.thisObject);
            }
        })) shadeHook = true;
    }
    /** Resource entry name of a view's id, or "" (scrims are told apart by their ids). */
    private static String idName(View v) {
        try { return v.getId() == View.NO_ID ? "" : v.getResources().getResourceEntryName(v.getId()); }
        catch (RuntimeException e) { return ""; }
    }
    private static boolean notificationsScrim(View v) { return idName(v).contains("notification"); }
    private final java.util.Set<View> notificationScrims = Collections.newSetFromMap(new WeakHashMap<>());
    /**
     * A partial pull-down on the lockscreen raises the notifications scrim (the tinted layer
     * SystemUI draws behind the stack) to full opacity, and it stays there after the shade springs
     * back until the next tap. Behind opaque native cards it never shows; behind glass it turned
     * lockscreen cards dark. On the keyguard state it is held at 0.
     */
    private void installScrimClamp() {
        Class<?> c = resolve("com.android.systemui.scrim.ScrimView");
        hook(c, "setViewAlpha", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (!(p.thisObject instanceof View) || !(p.args.length > 0 && p.args[0] instanceof Float)) return;
                View v = (View) p.thisObject;
                if (!notificationsScrim(v)) return;
                if (notificationScrims.add(v)) Probe.log("SCRIM_NOTIFICATIONS", "id=" + idName(v) + " view=" + Integer.toHexString(System.identityHashCode(v)));
                if (barState != null && barState == Eligibility.BAR_KEYGUARD && (Float) p.args[0] > 0f) p.args[0] = 0f;
            }
        });
    }
    private void clampNotificationScrims() {
        for (View v : new ArrayList<>(notificationScrims)) {
            try { v.getClass().getMethod("setViewAlpha", float.class).invoke(v, 0f); }
            catch (ReflectiveOperationException | RuntimeException e) { Probe.error("SCRIM_CLAMP_FAILED", e); }
        }
    }
    /** Trace-only independent lockscreen capture: never reuse the last shade/popup palette. */
    private void probeLockScene() {
        View anchor = null;
        for (State state : stateSnapshot()) {
            View view = state.background.get();
            if (view != null && view.isAttachedToWindow()) { anchor = view; break; }
        }
        if (anchor == null) {
            Probe.log("LOCK_TONE_PROBE", "stage=noAnchor bar=" + barState);
            return;
        }
        int lockBar = barState;
        View target = anchor;
        target.postDelayed(() -> {
            if (barState == null || barState != lockBar || !target.isAttachedToWindow()) return;
            ShadeTone.prefetch(target, -1, grid -> {
                if (barState == null || barState != lockBar) return;
                Probe.log("LOCK_TONE_PROBE", "stage=capture bar=" + lockBar
                        + " available=" + (grid != null)
                        + " whole=" + (grid == null ? -1 : grid.whole())
                        + " priorShade=" + shadeScene);
                if (grid == null) return;
                int seen = 0;
                for (State state : stateSnapshot()) {
                    View card = state.background.get();
                    if (card == null || !card.isShown()) continue;
                    int[] position = new int[2];
                    card.getLocationOnScreen(position);
                    Probe.log("LOCK_TONE_CARD", "id=" + Integer.toHexString(System.identityHashCode(card))
                            + " y=" + position[1] + " height=" + card.getHeight()
                            + " luma=" + grid.luma(position[1], position[1] + card.getHeight())
                            + " swapped=" + state.swapped + " veil=" + Integer.toHexString(state.measuredVeil)
                            + " surface=" + state.toneSurface);
                    if (++seen == 4) break;
                }
            });
        }, 300);
    }
    private void installBarState() {
        Class<?> c = resolve("com.android.systemui.statusbar.StatusBarStateControllerImpl");
        hook(c, "setState", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                Object state = Reflect.read(p.thisObject, "mState");
                if (!(state instanceof Integer) || state.equals(barState)) return;
                boolean stayedLocked = Eligibility.locked(barState) && Eligibility.locked((Integer) state);
                if (Eligibility.locked(barState) && Integer.valueOf(Eligibility.BAR_SHADE).equals(state))
                    unlockedAt = android.os.SystemClock.uptimeMillis();
                int previousLockedMode = lockedP3Mode;
                barState = (Integer) state;
                io.github.igorcv88.oneuiliquidglass.clock.ClockHooks.onStatusBarStateChanged(barState == Eligibility.BAR_SHADE);
                io.github.igorcv88.oneuiliquidglass.clock.ClockHooks.onShadeOverLock(LockedShadeTone.clockFrozen(barState, panelEngaged));
                resetLockedP3();
                if (stayedLocked) lockedP3Mode = previousLockedMode;
                shadeActiveColorMode = -1;
                barStateAt = android.os.SystemClock.uptimeMillis();
                Probe.log("BAR_STATE", "state=" + barState);
                // A group's drag let go before the panel's blur came leaves the order on (childExposure).
                if (barState == Eligibility.BAR_SHADE && !panelEngaged) BlurRegionOrder.setActive(false);
                // Every card's optics timeline starts over on a state change (OPTICS lines).
                for (State s : stateSnapshot()) { s.opticsLines = 0; s.finalSeen = false; s.lastOptics = null; }
                if (barState == Eligibility.BAR_KEYGUARD) clampNotificationScrims();
                // An opening that began before the bar turned SHADE_LOCKED (KEYGUARD, not adaptive)
                // starts its locked tone now; one unlocked under an open shade measures the app.
                switch (LockedShadeTone.onBarChange(barState, shadeExpanded, Tuning.get().lockedShadeTone,
                        shadeConfigEnabled() && Tuning.get().shadeAdaptive, lockedOpenings == shadeOpens)) {
                    case LOCKED: beginShadeTone(null); break;
                    case UNLOCKED: lockedOpenings = -1; beginShadeTone(null); break;
                    default: break;
                }
                if (Probe.trace && (barState == Eligibility.BAR_KEYGUARD
                        || barState == Eligibility.BAR_SHADE_LOCKED)) probeLockScene();
                if (Probe.trace && barState == Eligibility.BAR_KEYGUARD) {
                    // The overflow pill: every shelf, icon container or footer in the window once settled.
                    for (State s : stateSnapshot()) {
                        View v = s.background.get();
                        if (v == null || !v.isAttachedToWindow()) continue;
                        View root = v.getRootView();
                        v.postDelayed(() -> Probe.overflow(root), 1200);
                        break;
                    }
                }
                // The blur is a view property: a card SystemUI does not redraw (the shade springing
                // back to the lockscreen) would keep the expanded-shade blur. Re-decide now.
                for (State s : stateSnapshot()) {
                    if (s.glass != null) {
                        if (Eligibility.locked(barState))
                            s.applyP3Mode(lockedP3Mode, "barState", P3DisplayProbe.edgeCompatEnabled());
                        else if (s.isHeadsUp()) { s.sampleP3Mode("barState"); s.scheduleP3Settle(); }
                        else s.applyP3Mode(-1, "barState", false);
                        if (s.wakeParked && !Eligibility.locked(barState)) s.release();
                    }
                    s.refreshLens(); s.invalidate();
                }
                if (barState == Eligibility.BAR_SHADE) { startP3PopupWatch(); startShadeColorWatch(); }
                else { stopP3PopupWatch(); stopShadeColorWatch("barState"); refreshLockedP3("barState", true); }
                if (Probe.trace) {
                    // Scrims settle after the state change; snapshot them once the animation is done.
                    int at = barState;
                    for (State s : stateSnapshot()) {
                        View v = s.background.get();
                        if (v == null || !v.isAttachedToWindow()) continue;
                        View root = v.getRootView();
                        v.postDelayed(() -> Probe.scrims(root, "barState=" + at), 900);
                        break;
                    }
                }
            }
        });
    }
    private void updateShade(Object controller) {
        long started = Perf.start(Perf.SHADE);
        try { applyShade(controller); } finally { Perf.end(Perf.SHADE, started); }
    }
    private void applyShade(Object controller) {
        if (controller != null && (shadeController == null || shadeController.get() != controller)) shadeController = new WeakReference<>(controller);
        // R5/R5c: a shade update (Quick Settings opening over the panel, say) can close the panel-struct
        // gate without a blur call of SystemUI's: remove the tag now. Putting it back is the poll's
        // (two reads in a row), which this keeps running while the shade is open.
        if (panelStructTag != null && Boolean.TRUE.equals(shadeExpanded)) {
            if (panelStructTag.tagged() && !panelStructWanted(Tuning.get())) refreshPanelStruct();
            schedulePanelStructPoll(panelStructTag);
        }
        if (panelView == null || panelView.get() == null) {
            Object pv = Reflect.read(controller, "mView");
            if (pv instanceof View) {
                panelView = new WeakReference<>((View) pv);
                ShadeTone.observe((View)pv, this::shadeConfigEnabled);
            }
        }
        Object height = Reflect.read(controller, "mExpandedHeight");
        if (!(height instanceof Number)) height = Reflect.read(controller, "expandedHeight");
        if (!(height instanceof Number)) {
            try { height = Reflect.call(controller, "getExpandedHeight"); }
            catch (ReflectiveOperationException | RuntimeException ignored) { }
        }
        Boolean next = height instanceof Number && Float.isFinite(((Number) height).floatValue())
                ? ((Number) height).floatValue() > 0.5f : null;
        if (next != null && !next.equals(shadeExpanded)) {
            shadeExpanded = next; Probe.log("SHADE", "expanded=" + next);
            if (next) stopP3PopupWatch();
            // PR239 WP3: nothing of the opening's ink decision outlives it (secondary floor included).
            if (!next) {
                // PR240: what survives is only the ink the opening's resting evidence endorsed, with
                // the scene and population it was endorsed on (ShadeInkMemory), never the plan itself.
                rememberInk();
                inkState.reset(); inkPlanKey = ""; Foreground.textAlphaFloor = 0; stackSnapshot.clear();
            }
            // A shade can reuse existing card drawables; switch their edge path before their
            // next draw. The compositor query is once per transition, never on the draw path.
            View colorAnchor = panelView == null ? null : panelView.get();
            if (colorAnchor == null) {
                for (State s : stateSnapshot()) {
                    View v = s.background.get();
                    if (v != null && v.isAttachedToWindow()) { colorAnchor = v; break; }
                }
            }
            boolean p3Enabled = P3DisplayProbe.edgeCompatEnabled();
            shadeActiveColorMode = p3Enabled && colorAnchor != null && barState != null
                    && barState == Eligibility.BAR_SHADE
                    ? P3DisplayProbe.activeColorMode(colorAnchor.getContext()) : -1;
            if (Eligibility.locked(barState)) {
                int previousLockedMode = lockedP3Mode;
                resetLockedP3();
                lockedP3Mode = previousLockedMode;
                shadeActiveColorMode = lockedP3Mode;
                refreshLockedP3(next ? "lockedShadeOpen" : "lockedShadeClose", true);
            }
            boolean edgeCompat = MaterialResolver.p3Compat(barState, false, p3Enabled, shadeActiveColorMode);
            for (State s : stateSnapshot()) {
                if (s.glass != null) s.applyP3Mode(shadeActiveColorMode,
                        next ? "shadeOpen" : "shadeClose", p3Enabled);
            }
            Probe.log("P3_EDGE_ROUTE", "phase=" + (next ? "shadeOpen" : "shadeClose")
                    + " mode=" + shadeActiveColorMode + " compat=" + edgeCompat);
            if (next) {
                fieldReady = false;
                shadeOpens++;
                Tuning active = Tuning.get();
        Probe.log("SHADE_FIELD", "generation=" + shadeOpens
                        + " tm6=" + active.sfShadeField + " ink=" + active.shadeInkOnly
                        + " except=" + active.shadeExceptional + " sr=" + active.sfShadeRefract
                        + " trace=" + Probe.trace + " up=" + android.os.SystemClock.uptimeMillis());
                beginShadeTone(controller);
                startShadeColorWatch();
            }
            else { stopShadeColorWatch("close"); endShadeTone(); }
            if (Probe.trace && next) {
                // Every blur in the shade window once it has settled: finds blurs no hook knows about.
                for (State s : stateSnapshot()) {
                    View v = s.background.get();
                    if (v == null || !v.isAttachedToWindow()) continue;
                    View root = v.getRootView();
                    v.postDelayed(() -> Probe.blurCensus(root, "shadeOpen"), 1200);
                    break;
                }
            }
            for (State state : stateSnapshot()) {
                // Opening the shade is when cards were seen without their blur: apply it again.
                if (state.glass != null) state.glass.reassertBackdrop();
                state.refreshLens();
                state.invalidate();
            }
            if (!next) startP3PopupWatch();
            // The panel controller's own view works with an empty shade; a row is only the fallback.
            Object panel = Reflect.read(controller, "mView");
            View sample = panel instanceof View && ((View) panel).isAttachedToWindow() ? (View) panel : null;
            for (State state : stateSnapshot()) {
                if (sample != null) break;
                View v = state.background.get(); if (v != null && v.isAttachedToWindow()) sample = v;
            }
            if (sample != null) {
                P3DisplayProbe.onShadeChange(sample.getContext(), next);
                Probe.scrims(sample.getRootView(), next ? "shadeExpanded" : "shadeCollapsed");
            }
            else Probe.log("SHADE_PROBE_SKIPPED", "reason=noAttachedView");
        }
    }
    private void observeRow(View row, String event) {
        Object background = Reflect.read(row, "mBackgroundNormal");
        if (background instanceof View) {
            State state = state((View) background, row);
            state.event(event);
        } else Probe.log("BACKGROUND_MISSING", "row=" + row.getClass().getName());
    }
    /**
     * The card's disappear animation (One UI removes a card, or takes a heads-up away, through
     * startAppearAnimation(false) and ends it with onAppearAnimationFinished): its material is held
     * and its region follows the exit (CardExit). Without the isAppearing argument a removed row
     * counts as leaving. A heads-up animating away into the shade runs no disappear animation and
     * is not affected.
     */
    private void exitEvent(View row, String name, Object[] args) {
        long started = Perf.start(Perf.EXIT);
        try { exit(row, name, args); } finally { Perf.end(Perf.EXIT, started); }
    }
    private void exit(View row, String name, Object[] args) {
        Object background = Reflect.read(row, "mBackgroundNormal");
        if (!(background instanceof View)) return;
        // A cancel on a row with no state yet has nothing to end.
        State s = name.startsWith("cancel") ? registeredState((View) background) : state((View) background, row);
        if (s == null) return;
        long now = android.os.SystemClock.uptimeMillis();
        if ("onAppearAnimationFinished".equals(name)) { s.exitEnd(now, "finished"); return; }
        if (name.startsWith("cancel")) { s.exitEnd(now, "cancelled"); return; }
        Boolean appearing = CardExit.appearing(args);
        if (appearing == null) appearing = !Boolean.TRUE.equals(Reflect.bool(row, "isRemoved", "mRemoved"));
        if (appearing) s.exitEnd(now, "appear");
        else s.exitBegin(now, CardExit.appearing(args) != null ? "arg" : "removed");
    }
    private void observeBackground(View bg, String event) {
        View row = findRow(bg);
        if (row != null) {
            if (Probe.trace) {
                try { Probe.log("SHADE_LAYER_UPDATE", layerIdentity(bg, row)
                        + " event=" + event + " native=" + nativeLayer(bg)); }
                catch (RuntimeException | LinkageError e) { Probe.error("SHADE_LAYER_TRACE_FAILED", e); }
            }
            state(bg, row).event(event);
        }
    }

    private String layerIdentity(View bg, View row) {
        Object normal = Reflect.read(row, "mBackgroundNormal");
        Object dimmed = Reflect.read(row, "mBackgroundDimmed");
        return "rowId=" + Integer.toHexString(System.identityHashCode(row))
                + " bgId=" + Integer.toHexString(System.identityHashCode(bg))
                + " role=" + ShadeLayerTrace.role(bg, normal, dimmed)
                + " normalKnown=" + (normal instanceof View)
                + " dimmedKnown=" + (dimmed instanceof View);
    }

    private String nativeLayer(View bg) {
        Object nativeDrawable = Reflect.read(bg, "mBackground");
        return nativeDrawable instanceof Drawable
                ? nativeDrawable.getClass().getSimpleName() + "@" + ((Drawable) nativeDrawable).getAlpha()
                : nativeDrawable == null ? "null" : nativeDrawable.getClass().getSimpleName();
    }

    /** Called after the real onDraw, including layers not intercepted by the glass replacement. */
    private void traceLayerDraw(View bg, String render, boolean failed) {
        if (!Probe.trace || !bg.isShown()) return;
        try { traceLayerDrawSafe(bg, render, failed); }
        catch (RuntimeException | LinkageError e) { Probe.error("SHADE_LAYER_TRACE_FAILED", e); }
    }

    private void traceLayerDrawSafe(View bg, String render, boolean failed) {
        View row = findRow(bg);
        if (row == null) return;
        LayerSample sample = layerSamples.get(bg);
        if (sample == null) { sample = new LayerSample(); layerSamples.put(bg, sample); }
        sample.draws++;
        long order = ++layerDrawOrder;
        long now = android.os.SystemClock.uptimeMillis();
        State state = registeredState(bg);
        String signature = "render=" + render + " failed=" + failed
                + " rowAlpha=" + Math.round(row.getAlpha() * 20f)
                + " bgAlpha=" + Math.round(bg.getAlpha() * 20f)
                + " bgVisibility=" + bg.getVisibility()
                + " glassOwned=" + (state != null && state.glass != null)
                + " suspended=" + (state != null && state.stacked)
                + " native=" + nativeLayer(bg);
        if (!ShadeLayerTrace.emit(sample.draws, signature, sample.last, now, sample.loggedAt)) return;
        sample.last = signature;
        sample.loggedAt = now;
        Probe.log("SHADE_LAYER_DRAW", "order=" + order + " uptime=" + now
                + " " + layerIdentity(bg, row) + " " + signature
                + " shadeExpanded=" + shadeExpanded + " barState=" + barState);
    }
    private View findRow(View bg) {
        for (ViewParent p = bg.getParent(); p instanceof View; p = p.getParent()) {
            if (rowClass != null && rowClass.isInstance(p)) return (View) p;
        }
        return null;
    }
    private static boolean shelf(View v) { return v.getClass().getName().endsWith("NotificationShelf"); }
    private final Set<String> hostless = new java.util.HashSet<>();
    /**
     * The view whose material a notification background draws: its row, or the notification shelf
     * (on the lockscreen, the pill with the icons of notifications that do not fit). A background
     * under neither is logged once per class and chain and stays native.
     */
    private View findHost(View bg) {
        View row = findRow(bg);
        if (row != null) return row;
        StringBuilder chain = new StringBuilder();
        for (ViewParent p = bg.getParent(); p instanceof View; p = p.getParent()) {
            if (shelf((View) p)) return (View) p;
            if (chain.length() < 300) chain.append('<').append(p.getClass().getSimpleName());
        }
        if (hostless.size() < 20 && hostless.add(bg.getClass().getName() + chain)) {
            Probe.log("BACKGROUND_HOSTLESS", "view=" + bg.getClass().getName() + " chain=" + chain);
        }
        return null;
    }
    /**
     * Whether one of this row's backgrounds draws our glass now (MediaArtGlass, from a pre-draw).
     * The row's direct children only, no reflection: a state exists only for backgrounds whose
     * draw was hooked, and lastFallback is null exactly while glass is drawn.
     */
    private boolean rowDrawsGlass(View row) {
        return mediaGlassState(row) != null;
    }

    private State mediaGlassState(View row) {
        if (!enabled || !(row instanceof ViewGroup)) return null;
        ViewGroup g = (ViewGroup) row;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c.getVisibility() != View.VISIBLE) continue;
            State s = registeredState(c);
            if (s != null && s.glass != null && !s.failed && s.lastFallback == null) return s;
        }
        return null;
    }

    private void applyShadeMediaRim(View row, View art,
            io.github.igorcv88.oneuiliquidglass.hooks.ongoing.MediaArtRim rim) {
        State state = mediaGlassState(row);
        if (state != null) state.glass.applyMediaRim(row, state.background.get(), art, rim);
    }

    private void mediaCompositionChanged(View row) {
        if (!(row instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) row;
        for (int i = 0; i < group.getChildCount(); i++) {
            State state = registeredState(group.getChildAt(i));
            if (state != null && state.row.get() == row && state.liveCardGlass == null)
                state.setForeground(state.requestedMediaSwap);
        }
    }

    private State state(View bg, View row) {
        State existing = registeredState(bg);
        if (existing != null) return existing;
        State s = new State(bg, row);
        // Install the owning listener before exposing the non-owning registry entry.
        bg.addOnAttachStateChangeListener(s);
        states.put(bg, new WeakReference<>(s));
        if (bg.isAttachedToWindow()) s.onViewAttachedToWindow(bg);
        return s;
    }
    static boolean popupContrastRoute(boolean live, boolean sfRefract, boolean compositor,
                                      boolean samsung, boolean headsUpDrawable) {
        return (live && compositor) || (sfRefract && (samsung || (compositor && headsUpDrawable)));
    }

    /** How long a card stays untagged after it last scaled or faded. */
    private static final long SETTLE_MS = 300;
    /** How long a card's shade veil takes to move to a new measurement. */
    private static final long VEIL_RAMP_MS = 180;
    /**
     * Final round of PR 233: an in-session revision of the open shade's material (the policy's decision,
     * not the opening's first) ramps over BodyRamp.LATER_MS, the body lift's own ease on a settled
     * surface, so the veil, the body and the text swap at the veil's midpoint move together instead of
     * the veil finishing in half the body's time.
     */
    static final long REVISION_RAMP_MS = (long) io.github.igorcv88.oneuiliquidglass.glass.BodyRamp.LATER_MS;
    /** How often a shown pop-up measures the backdrop under it again (the app may scroll or change). */
    // A stationary heads-up still needs to notice a background app switch promptly. One second
    // missed the white -> dark change even when the outward direction happened immediately.
    private static final long POPUP_MEASURE_MS = 250;
    private static final long SWAP_WALK_MS = 500;
    /** More than CONTEST_DRIFTS drift repairs of one card within CONTEST_WINDOW_MS: a writer is contesting the colour. */
    private static final int CONTEST_DRIFTS = 6;
    private static final long CONTEST_WINDOW_MS = 500;
    /** View descriptions already logged as TEXT_TONE_DRIFT (class and id only). */
    private final Set<String> driftLogged = new java.util.HashSet<>();
    /** How recent a card's last measurement must be to stand for it at the start of a shade opening. */
    private static final long HOLD_MS = 1500;
    /** While a pop-up enters, how often the backdrop under it is measured again. */
    private static final long POPUP_ENTER_MS = 50;
    /** A pop-up's change of side needs a second measurement this much later, and this long since its last change. */
    // Symmetric confirmation in both directions; strong changes still pass immediately.
    private static final long POPUP_CONFIRM_MS = 100, POPUP_DWELL_MS = 220;
    /** How long after the last touch a shown pop-up keeps measuring at POPUP_ENTER_MS. */
    private static final long POPUP_ACTIVE_MS = 1500;
    private static final String SURFACE_SHADE = "shade", SURFACE_POPUP = "popup";
    /** The accumulated alpha of a view and its ancestors. */
    private static float shownAlpha(View v) {
        float a = 1f;
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) a *= ((View) p).getAlpha();
        return a;
    }
    /** The row's content views; the shown one carries the content alpha of a disappear animation. */
    private static final String[] EXIT_CONTENT = {"mPrivateLayout", "mChildrenContainer", "mPublicLayout"};
    /** EXIT_SIGNAL (which exit signals this firmware has) is logged once per process. */
    private boolean exitSignalLogged;
    private static String fmt(float v) { return String.format(java.util.Locale.ROOT, "%.2f", v); }
    /** The notification's key (NotificationEntry.getKey), to correlate a card with SystemUI's own logs (trace only). */
    private static String notificationKey(View row) {
        if (row == null) return "null";
        try {
            Object entry = Reflect.call(row, "getEntry");
            Object key = entry == null ? null : Reflect.call(entry, "getKey");
            return key == null ? "unknown" : String.valueOf(key);
        } catch (ReflectiveOperationException | RuntimeException e) { return "unknown"; }
    }
    private final class State implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
        final WeakReference<View> background;
        final WeakReference<View> row;
        /** Package-aware small icon source, with no additional timer or observer. */
        final NotificationIconTreatment notificationIcons = new NotificationIconTreatment();
        /** Only mBackgroundNormal owns a row's icons. Samsung creates several background
         * layers for the same row, with separate tone decisions; letting every layer replace
         * the icons makes black/white controllers overwrite one another every pre-draw. */
        boolean iconOwnerPreviously, iconOwnerLogged;
        InkAnimator.Timeline foregroundTimeline;
        boolean previousForegroundLight;
        CardInk liveCardIcon;
        ImageView liveIconView;
        Object liveIconBinding;
        int liveIconTarget, liveIconFrom;

        void setLiveCardIcon(CardInk next) {
            ImageView view = next == null ? null : next.currentTarget();
            Object binding = next == null ? null : next.binding();
            if (next == liveCardIcon && view == liveIconView && binding == liveIconBinding) return;
            boolean sameLease = next == liveCardIcon && liveIconView != null;
            if (liveCardIcon != null) InkAnimator.cancel(liveCardIcon);
            liveCardIcon = next;
            liveIconView = view;
            liveIconBinding = binding;
            if (view != null) {
                Foreground.releaseIconTone(view);
                liveIconTarget = next.shown();
                if (foregroundTimeline != null && foregroundTimeline.active()) {
                    next.show(sameLease ? liveIconFrom : previousForegroundLight ? 0xff000000 : 0xffffffff);
                    syncLiveCardIcon(true);
                }
            }
        }

        void syncLiveCardIcon(boolean join) {
            CardInk icon = liveCardIcon;
            ImageView view = liveIconView;
            if (icon == null || view == null) return;
            int desired = lightBackdrop ? 0xff000000 : 0xffffffff;
            if (liveIconTarget == desired && (icon.shown() == desired || InkAnimator.ownsShown(icon))) return;
            liveIconTarget = desired;
            liveIconFrom = icon.shown();
            Object binding = liveIconBinding;
            InkAnimator.Timeline ink = foregroundTimeline;
            InkAnimator.run(icon, new InkAnimator.Target() {
                @Override public int shown() { return icon.currentTarget() == view && icon.binding() == binding ? icon.shown() : ~icon.shown(); }
                @Override public void show(int color) { if (icon.currentTarget() == view && icon.binding() == binding) icon.show(color); }
            }, desired, ink != null && ink.active(), null, null, ink, join);
        }

        void syncNotificationIcons() {
            View r = row.get(), v = background.get();
            Object normal = r == null ? null : Reflect.read(r, "mBackgroundNormal");
            boolean owner = !pill && r != null && NotificationIconOwner.isNormal(v, normal);
            if (Probe.trace && (!iconOwnerLogged || owner != iconOwnerPreviously)
                    && r != null && v != null) {
                iconOwnerLogged = true;
                Probe.log("ICON_TREAT_ROW_OWNER", "rowId="
                        + Integer.toHexString(System.identityHashCode(r))
                        + " bgId=" + Integer.toHexString(System.identityHashCode(v))
                        + " role=" + (owner ? "normal" : "nonOwner")
                        + " hasNormal=" + (normal instanceof View));
            }
            if (owner) {
                boolean shared = Boolean.TRUE.equals(shadeExpanded) && adaptiveShadeBar()
                        && shadeConfigEnabled() && Tuning.get().shadeAdaptive
                        && shadePalette != null && shadePalette.generation == shadeOpens
                        && !Tuning.get().shadeLocal;
                boolean inkOnLight = shared ? shadePalette.lightBackdrop : lightBackdrop;
                notificationIcons.sync(enabled ? r : null, Tuning.get().iconMode, inkOnLight,
                        shared ? shadePalette.ink : null, shared ? null : foregroundTimeline,
                        previousForegroundLight);
            } else if (iconOwnerPreviously) {
                notificationIcons.restore();
            }
            iconOwnerPreviously = owner;
        }
        /** Positive control: exactly which path was drawn by the already approved notification. */
        final LiveRenderProbe renderControl = new LiveRenderProbe();
        GlassDrawable glass;
        /** The pop-up may retain this drawable through a later physical color-mode change. */
        int p3LastMode = -1;
        Boolean p3LastCompat;
        boolean p3SettlePosted;
        long p3LastSettleAt;
        private static final long P3_SETTLE_MS = 48;
        private final Runnable p3Settle = this::onP3Settle;
        private void onP3Settle() {
            p3SettlePosted = false;
            p3LastSettleAt = android.os.SystemClock.uptimeMillis();
            View v = background.get();
            if (v != null && v.isAttachedToWindow() && isHeadsUp()
                    && barState != null && barState == Eligibility.BAR_SHADE
                    && !Boolean.TRUE.equals(shadeExpanded) && glass != null)
                sampleP3Mode("headsUpSettled");
        }
        /** The Samsung blur behind glass, when glassKind is SAMSUNG. */
        SemBlurBridge semBridge;
        /** The lens-mode BackgroundBlurDrawable behind glass on the lockscreen (debug.oulg.kgblurpath). */
        BackgroundBlurBridge compBridge;
        io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable liveCardGlass;
        String liveCardIdentity;
        Backdrop.Kind glassKind;
        String glassSource;
        boolean materialReported;
        android.graphics.RenderNode scratch;
        WindowManager wm;
        Consumer<Boolean> blurListener;
        ViewTreeObserver observer;
        boolean blurEnabled;
        boolean failed;
        Boolean lastEligible;
        /** Surface and reason of the last DECISION line (reason null: glass). */
        String lastSurface, lastReason;
        /** Last reason the native background was drawn instead of the glass; null while glass draws. */
        String lastFallback;
        Boolean lastHeadsUp;
        /** Heads-up arrivals of this row (false to true), and the arrival popupTone last started from. */
        int popupArrival, popupToneArrival = -1;
        Boolean toneHeadsUp;
        int width = -1, height = -1;
        final float[] lastRadii = new float[8];
        final int[] location = new int[2], lastLocation = {Integer.MIN_VALUE, Integer.MIN_VALUE};
        int tuningGeneration;
        /** A material decision is logged once per published Tuning generation, not each draw. */
        int loggedMaterialGeneration = -1;
        /** The row is scaled into a collapsed group's stack (see onPreDraw). */
        boolean stacked;
        /** The shade opening whose backdrop this card's veil was taken from (shadetone=3). */
        int toneOpen = -1;
        /** Last shared palette consumed by this row; a fresh commit must replace a held opening. */
        ShadePalette appliedShadePalette;
        /** Which surface the veil was measured for (SHADE, POPUP) or null, and from what (native, grid, sample). */
        String toneSurface, toneSource;
        /** Uptime of the last pop-up measurement request, and the card's position and alpha then. */
        long popupMeasureAt;
        int popupMeasuredY;
        float popupMeasuredAlpha;
        /** The backdrop read as light at the last measurement (the style's hysteresis state). */
        boolean lightBackdrop;
        /** The style last logged (MATERIAL_STYLE), and the opening whose first visible draw was logged. */
        String loggedStyle;
        int firstVisibleOpen = -1;
        /** R5e: the next SHADE_EXIT_MILESTONE index of this card's current fade (0: whole). */
        int exitMilestone;
        /**
         * R5e: one line per card when its shown alpha first falls below .5, .25, .1, .02 and 0 in a
         * transition (reset once whole again): requested and sent alpha, the region (radius, tag, level),
         * the panel's applied dim and the exit visibility. Requested state, not presented pixels.
         * R5f: logged after this pre-draw's commit (scale, tag, fade), so regionState() and
         * submitted are what the coming draw records, not the previous frame's state.
         */
        void exitMilestone(View v, float shown, float fade) {
            if (shown >= 0.999f) { exitMilestone = 0; return; }
            if (!Probe.trace || exitMilestone >= EXIT_MILESTONES.length || shown > EXIT_MILESTONES[exitMilestone]) return;
            while (exitMilestone < EXIT_MILESTONES.length && shown <= EXIT_MILESTONES[exitMilestone]) exitMilestone++;
            Probe.log("SHADE_EXIT_MILESTONE", "viewId=" + Integer.toHexString(System.identityHashCode(v))
                    + " generation=" + shadeOpens + " below=" + EXIT_MILESTONES[exitMilestone - 1]
                    + " shown=" + String.format(java.util.Locale.ROOT, "%.4f", shown)
                    + " regionA=" + Math.round(255f * fade) + " submitted=" + compBridge.submittedAlpha()
                    + " recorded=" + compBridge.recorded() + " lastRecordedAgoMs=" + compBridge.recordedAgo() + " " + compBridge.regionState()
                    + " panelApplied=" + Integer.toHexString(panelApplied) + " exitVisible=" + round2(exitVisible())
                    + " uptime=" + android.os.SystemClock.uptimeMillis());
        }
        /** Whether this card's text and icons carry the swapped tone, and when its views were last walked. */
        boolean swapped;
        long swapAt;
        /** The views carrying the swapped tone (Foreground.drift checks them every pre-draw). */
        final ArrayList<View> swappedViews = new ArrayList<>();
        /** Uptime of the last measurement applied to this card (grid or sample), 0 before any. */
        long toneAt;
        /**
         * Whether this card already showed a sampled tone in the current surface session, and so
         * whether the next foreground change is a change (animated) or the first decision (at once:
         * the first contrast fix must not fade through low-contrast greys). Cleared by setNative.
         */
        boolean sampledTone, animateSwap;
        /** Poke that makes an entering pop-up draw (and measure) again: see popupTone. */
        final Runnable popupPoke = this::invalidate;
        final int[] toneXy = new int[2];
        /**
         * The card's material from the backdrop behind it. Shade cards: the opening's capture
         * (ToneGrid, possibly taken at the pull-down's first touch) under the card's current position;
         * before it lands, the theme's native look. Pop-ups over an app in LSPosed-only mode: native
         * on the first frame, then a capture under the card every POPUP_ENTER_MS while it enters
         * (fading in or moving) and every POPUP_MEASURE_MS once still. Any other surface carries no
         * pop-up veil and no swapped text.
         */
        /**
         * tone() isolated: a failure in the measurement, the veil or the text swap is logged and
         * leaves the card's glass alone. Called from onPreDraw and material(), an exception used to
         * mark the card failed (PREDRAW_FAILED / DRAW_SWAP_FAILED) and leave it on another material
         * for the rest of the process.
         */
        void safeTone(View v) {
            try { tone(v); }
            catch (RuntimeException | LinkageError e) {
                if (toneErrors++ >= 5) return;
                StringBuilder at = new StringBuilder();
                StackTraceElement[] st = e.getStackTrace();
                for (int i = 0; i < Math.min(4, st.length); i++) at.append(i == 0 ? "" : "<").append(st[i].getClassName().replaceAll(".*\\.", "")).append('.').append(st[i].getMethodName()).append(':').append(st[i].getLineNumber());
                Probe.log("TONE_FAILED", "error=" + e.getClass().getSimpleName() + " at=" + at);
            }
        }
        int toneErrors;
        boolean shelfIconSurveyed;
        int shelfIconSurveyAttempts;
        /**
         * The notification shelf in the expanded shade ("N more notifications" under a collapsed
         * stack) is not a row and keeps SystemUI's own blur, but sits among the cards: its text
         * follows the shade's scene, so it turns dark with them over a light app instead of staying
         * white (device video, 25/10). Restored when the shade closes or the scene is native.
         */
        void shelfTone() {
            try {
                if (Probe.trace && !shelfIconSurveyed) {
                    View root = row.get();
                    if (root instanceof ViewGroup) {
                        int[] count = {0};
                        surveyShelfIcons(root, 0, count);
                        shelfIconSurveyed = count[0] > 0 || ++shelfIconSurveyAttempts >= 3;
                    }
                }
                Tuning t = Tuning.get();
                boolean scope = shadeConfigEnabled() && t.textSwap && t.shadeAdaptive && Boolean.TRUE.equals(shadeExpanded)
                        && adaptiveShadeBar() && shadePalette != null;
                boolean on = scope && shadeSwap();
                // R5d: in the unlocked shade the footer's actions draw their own pills: their labels take
                // the ink of that fill (Foreground own-fill walk), not the scene's.
                ownFillScope = scope && barState != null && barState == Eligibility.BAR_SHADE && !lockedShadeOpening();
                ownFillBack = shadeGrid == null ? Float.NaN : shadeGrid.whole();
                if (ownFillScope != ownFillScopeShown) { ownFillScopeShown = ownFillScope; if (swapped) foregroundRebound = true; }
                setForeground(on);
            } catch (RuntimeException | LinkageError e) { if (toneErrors++ < 5) Probe.error("SHELF_TONE_FAILED", e); }
        }
        /** On unknown One UI shelf layouts, identify compact icon view classes without reading content. */
        void surveyShelfIcons(View root, int depth, int[] count) {
            if (depth > 12 || count[0] >= 10) return;
            if (root instanceof android.widget.ImageView) {
                count[0]++;
                Probe.log("ICON_TREAT_SHELF_VIEW", Foreground.describe(root));
            }
            if (root instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) root;
                for (int i = 0; i < g.getChildCount(); i++) surveyShelfIcons(g.getChildAt(i), depth + 1, count);
            }
        }
        void tone(View v) {
            plateTouched = false;
            try { toneInner(v); }
            finally { if (!plateTouched) clearPlate(); }
        }
        private void toneInner(View v) {
            if (!surfaceEnabled() || !feature("tonemap")) { setNative(); return; }
            Tuning t = Tuning.get();
            // The expanded shade over the lock screen takes the same measured tone as the unlocked
            // shade (debug.oulg.lockedshadetone, default 1; 0 restores the native locked shade).
            if (t.shadeAdaptive && lockedShadeOpening()) { shadeTone(v); return; }
            if (barState != null && (barState == Eligibility.BAR_KEYGUARD
                    || barState == Eligibility.BAR_SHADE_LOCKED)) {
                // The shade and the lockscreen are different backdrops. Returning only the
                // foreground to native left the last shade's measured veil on keyguard cards.
                if (toneSurface != null || measuredVeil != 0 || swapped || lightStyle) {
                    String previous = toneSurface;
                    int previousVeil = measuredVeil;
                    toneSurface = null;
                    toneSource = null;
                    setNative();
                    if (Probe.trace) Probe.log("LOCK_TONE_RESET", "previous=" + previous
                            + " veil=" + Integer.toHexString(previousVeil)
                            + " bar=" + barState + " view=" + Foreground.describe(v));
                } else {
                    setForeground(false);
                    setLightStyle(false);
                }
                return;
            }
            if (t.shadeAdaptive && Boolean.TRUE.equals(shadeExpanded) && barState != null && barState == Eligibility.BAR_SHADE) { shadeTone(v); return; }
            if (t.popupTone && popupSurface() && popupContrastRoute(t.live, t.sfRefract,
                    compBridge != null, semBridge != null, compBridge != null && compBridge.isHeadsUpLensRoute())) {
                popupTone(v);
                return;
            }
            // Unlocked, between surfaces (a pop-up handing over to the shade: heads-up animating away,
            // the shade not yet expanded): hold the material. Restoring here and applying it again a
            // few frames later flashed the text white-dark (TEXT_TONE swap=false, then true 50 ms
            // later, device log 25/10). A held pop-up veil reaches no shade card (own slot).
            if (barState != null && barState == Eligibility.BAR_SHADE) { setForeground(swapped); return; }
            if (SURFACE_POPUP.equals(toneSurface)) {
                if (veilRamp != null) { veilRamp.cancel(); veilRamp = null; }
                pushToneVeil(0);
                toneSurface = null; toneSource = null;
            }
            setForeground(false);
            setLightStyle(false);
        }
        void shadeTone(View v) {
            boolean newOpening = toneOpen != shadeOpens;
            boolean paletteChanged = shadePalette != null && shadePalette.generation == shadeOpens
                    && appliedShadePalette != shadePalette;
            boolean first = newOpening || paletteChanged;
            float luma;
            String source;
            ToneGrid grid = shadeGrid;
            ShadeDecision decision = null;
            if (grid != null && grid.generation == shadeOpens) {
                v.getLocationOnScreen(toneXy);
                if (LockedShadeTone.wallpaperBasis(lockedShadeOpening())) {
                    // Round 12: over the lock screen the backdrop is the wallpaper. One basis for
                    // the opening, the whole of it: a card, or a stack grown by a new arrival, over
                    // another part of the photo no longer changes the material, and a settled card
                    // is not lit again from its own rows.
                    luma = grid.whole();
                    if (luma < 0f) return;
                    source = "wallpaper";
                    measureBody(grid, luma, 0, 0);
                        if (Probe.trace) materialBasis(v, grid);
                } else {
                    decision = acceptedShadeDecision;
                    bandStill = false;
                    if (decision == null) return;
                    luma = decision.luma;
                    source = decision.spatial() ? "card" : "grid";
                    basisRows[0] = decision.first;
                    basisRows[1] = decision.last;
                    System.arraycopy(decision.color, 0, bodyBackdrop, 0, bodyBackdrop.length);
                    bodyMeasured = true;
                    bodyMeanLuma = luma;
                    bodyBright = decision.bright >= 0f ? decision.bright : Float.NaN;
                    // Round R2: a tracked optical basis newer than the decision lights the card.
                    ToneGrid optics = shadeOpticsGrid;
                    if (optics != null && optics.generation == shadeOpens && optics.takenAt > decision.grid.takenAt)
                        opticsBasis(optics);
                    if (bodyWeightOpen != shadeOpens || appliedShadeDecision != null
                            && (decision.config != appliedShadeDecision.config
                            || decision.material.swap != appliedShadeDecision.material.swap
                            || decision.material.light != appliedShadeDecision.material.light)) {
                        bodyWeightOpen = shadeOpens;
                        bodyWeight = Float.NaN;
                    }
                if (Probe.trace) materialBasis(v, grid);
                }
            } else if (first && shadePalette != null && shadePalette.generation == shadeOpens) {
                // A single provisional palette covers a temporarily secure/unavailable
                // capture, shared with the shelf and the regular notification icons.
                luma = shadePalette.luma;
                source = "heldPalette";
                measureBody(null, luma, 0, 0);
                // The held capture's p90 with its mean: the provisional weight's basis (BodyLift.provisionalWeight).
                bodyBright = shadePalette.bright;
            } else if (first) {
                luma = Float.NaN;
                source = "native";
                bodyMeasured = false;
            } else {
                if (v.isShown() && shownAlpha(v) > 0.01f) shadeEarlyDraws++;
                // Apply the global field before the first visible frame, including newly bound rows.
                if (inkRoute() && SURFACE_SHADE.equals(toneSurface) && toneOpen == shadeOpens) inkPass();
                firstVisible(v);
                return;
            }
            boolean changedSource = !source.equals(toneSource);
            boolean changedSurface = !SURFACE_SHADE.equals(toneSurface);
            if (newOpening) shadeCards++;
            toneOpen = shadeOpens; toneSurface = SURFACE_SHADE; toneSource = source;
            appliedShadePalette = shadePalette;
            // The shade slot may hold an older veil than the one the pop-up slot had.
            if (changedSurface) pushToneVeil();
            boolean applyShadeDecision = decision != appliedShadeDecision || changedSurface || newOpening
                    || shadeAppliedNativeTint != nativeTint;
            appliedShadeDecision = decision;
            if (source.equals("native")) setNative();
            else if (decision != null) {
                if (applyShadeDecision) {
                    shadeAppliedNativeTint = nativeTint;
                    setTone(luma, !newOpening && !changedSurface, decision.material);
                } else if (pendingSwap == null) setForeground(swapped);
            } else if (!Float.isNaN(luma)) setTone(luma, changedSource, null);
            else setForeground(swapped);
            pushBodyLift();
            if (changedSource && grid != null && source.equals("grid")) v.getLocationOnScreen(toneXy);
            if (changedSource) logTone("SHADE_TONE_APPLY", v, source, luma, Float.isFinite(bodyBright) ? bodyBright : -1f,
                    " generation=" + shadeOpens + " tFromOpen=" + (android.os.SystemClock.uptimeMillis() - shadeOpenAt)
                    + (source.equals("card") ? " basis=" + basisRows[0] + "-" + basisRows[1] : source.equals("grid") ? " basis=whole" : "")
                    + (grid != null && !source.equals("heldPalette") && !source.equals("native") ? " age=" + (android.os.SystemClock.uptimeMillis() - grid.takenAt) : ""));
            // WP3a: regional tonal operator directly on the optical material (replaces TextPlate).
            if (decision != null) updateRegionalTone(v, decision);
            firstVisible(v);
        }
        final int[] basisRows = new int[2];
        ShadeDecision appliedShadeDecision;
        int shadeAppliedNativeTint;
        boolean bandStill;

        // ---- WP3a: regional tonal operator (replaces TextPlate permanently) ----
        TextPlate plate;
        /** Set by updateRegionalTone during a tone pass; a pass that leaves it unset resets gain. */
        boolean plateTouched;
        long plateKey;

        float inkGain = 1f;
        /** A secondary opacity floor changed: the next foreground pass re-walks the swapped text. */
        boolean refloor;

        void updateRegionalTone(View v, ShadeDecision d) {
            plateTouched = true;
            if (plate != null) clearPlate();
            inkPass();
        }

        void inkPass() {
            View r = row.get(), b = background.get();
            boolean eligible = inkRoute() && !pill && r != null && b != null && SURFACE_SHADE.equals(toneSurface)
                    && toneOpen == shadeOpens && inkState.generation() == shadeOpens && !lockedShadeOpening()
                    && !mediaRow(r);
            Boolean light = inkState.lightInk();
            // Light text: the panel's own dim answers (needDim); the glass is never darkened by itself.
            float g = eligible && fieldReady && Boolean.FALSE.equals(light) && inkCorrectionAllowed() && shadeHdrRatio <= 1f
                    ? RegionalTone.FIELD_LIFT : 1f;
            if (refloor && swapped && pendingSwap == null) setForeground(true);
            applyRegionalGain(g);
        }

        private void applyRegionalGain(float g) {
            Tuning t = Tuning.get();
            boolean compositorPath = t.sfShadeField && compBridge != null && compBridge.shadeRefracting();
            float target = compositorPath ? g : 1f;
            if (target == inkGain && (compBridge == null || compBridge.regionalGain() == target)) return;
            float was = inkGain;
            int wasSlot = compBridge == null ? -1 : compBridge.encodedSlot();
            String wasName = compBridge == null ? "-" : compBridge.encodedName();
            inkGain = target;
            boolean sent = false;
            if (compBridge != null) {
                try { sent = compBridge.setRegionalGain(target); }
                catch (ReflectiveOperationException | RuntimeException e) { Probe.error("SHADE_INK_GAIN_FAILED", e); }
            }
            int slot = compBridge == null ? -1 : compBridge.encodedSlot();
            String name = compBridge == null ? "-" : compBridge.encodedName();
            if ((was == 1f) != (target == 1f) || slot != wasSlot || !name.equals(wasName)) {
                View v = background.get(), r = row.get();
                long key = r == null ? 0 : System.identityHashCode(r);
                Probe.log("SHADE_INK_CORRECTION", "viewId=" + Integer.toHexString(v == null ? 0 : System.identityHashCode(v))
                        + " row=" + Long.toHexString(key)
                        + " generation=" + shadeOpens + " up=" + android.os.SystemClock.uptimeMillis()
                        + " from=" + fmt3(was) + " to=" + fmt3(target)
                        + " slot=" + wasSlot + "->" + slot + " enc=" + wasName + "->" + name + " sent=" + sent
                        + " path=" + (compositorPath ? "compositor" : "none"));
            }
        }

        private void resetRegionalTone() {
            applyRegionalGain(1f);
        }

        void clearPlate() {
            plateKey = 0;
            resetRegionalTone();
            if (plate == null) return;
            View v = background.get();
            if (v != null) v.getOverlay().remove(plate);
            plate = null;
        }

        /** MATERIAL_BASIS: last opening and screen y logged (one line per position of the card). */
        int basisOpen = -1, basisY = Integer.MIN_VALUE;
        boolean basisStill;
        /**
         * Trace only. The shade's material rules on each spatial basis of the same capture: the
         * whole capture (an opening's provisional basis), the view's rows (the lift weight's basis
         * before round 8) and the rows the background actually draws (mActualHeight less its
         * clips), with the basis applied (CardBasis). Logs once per card position and per change
         * of stillness; changes nothing drawn (MaterialBasis).
         */
        void materialBasis(View v, ToneGrid grid) {
            int y = toneXy[1];
            if (basisOpen == shadeOpens && basisY == y && basisStill == bandStill) return;
            basisOpen = shadeOpens; basisY = y; basisStill = bandStill;
            int viewH = v.getHeight();
            int actual = intField(v, "mActualHeight", viewH), clipTop = intField(v, "mClipTopAmount", 0), clipBottom = intField(v, "mClipBottomAmount", 0);
            int[] rows = new int[2];
            CardBasis.drawnRows(y, viewH, actual, clipTop, clipBottom, rows);
            int d0 = rows[0], d1 = rows[1];
            Tuning tn = Tuning.get();
            boolean lightText = io.github.igorcv88.oneuiliquidglass.glass.ShadeTone.lightText();
            int[] layers = glass != null ? glass.bodyLayers() : new int[0];
            float[] whole = new float[3], view = new float[3], drawn = new float[3];
            boolean hasWhole = grid.wholeColor(whole), hasView = grid.color(y, y + viewH, view), hasDrawn = grid.color(d0, d1, drawn);
            float wholeP90 = grid.wholeBright();
            StringBuilder b = new StringBuilder("viewId=").append(Integer.toHexString(System.identityHashCode(v)))
                    .append(" generation=").append(shadeOpens).append(" bar=").append(barState)
                    .append(" y=").append(y).append(" viewH=").append(viewH).append(" drawn=").append(d0).append('-').append(d1)
                    .append(" actual=").append(actual).append(" clip=").append(clipTop).append('/').append(clipBottom)
                    .append(" lightText=").append(lightText).append(" scene=").append(shadeScene)
                    .append(" layers=").append(java.util.Arrays.toString(hexAll(layers)));
            b.append(io.github.igorcv88.oneuiliquidglass.glass.MaterialBasis.describe("whole", grid.whole(), wholeP90, hasWhole ? whole : null,
                    lightText, tn.shadeCap, tn.shadeLift, tn.styleLo, tn.styleHi, shadeScene, layers));
            b.append(io.github.igorcv88.oneuiliquidglass.glass.MaterialBasis.describe("view", grid.luma(y, y + viewH), grid.bright(y, y + viewH),
                    hasView ? view : null, lightText, tn.shadeCap, tn.shadeLift, tn.styleLo, tn.styleHi, shadeScene, layers));
            b.append(io.github.igorcv88.oneuiliquidglass.glass.MaterialBasis.describe("drawn", grid.luma(d0, d1), grid.bright(d0, d1),
                    hasDrawn ? drawn : null, lightText, tn.shadeCap, tn.shadeLift, tn.styleLo, tn.styleHi, shadeScene, layers));
            b.append(" applied=basis:").append(toneSource).append(toneSource != null && toneSource.equals("card") ? ":" + basisRows[0] + "-" + basisRows[1] : "")
                    .append(",still:").append(bandStill).append(",weight:").append(fmt3(bodyWeight)).append(",veil:").append(Integer.toHexString(measuredVeil))
                    .append(",swap:").append(swapped);
            Probe.log("MATERIAL_BASIS", b.toString());
        }
        private int intField(View v, String name, int fallback) {
            Object o = Reflect.read(v, name);
            return o instanceof Integer ? (Integer) o : fallback;
        }
        private String[] hexAll(int[] c) {
            String[] out = new String[c.length];
            for (int i = 0; i < c.length; i++) out[i] = Integer.toHexString(c[i]);
            return out;
        }
        /** FIRST_VISIBLE_MATERIAL: the material a card shows on its first visible draw of an opening. */
        void firstVisible(View v) {
            if (firstVisibleOpen == shadeOpens || !v.isShown() || shownAlpha(v) <= 0.01f) return;
            firstVisibleOpen = shadeOpens;
            openingDrawn(String.valueOf(toneSource), shadePalette == null ? "native" : shadePalette.material.style());
            // Recorded at pre-draw: the material this card's next draw is built with, not proof of
            // which frame reached the display (RenderThread and the compositor follow).
            logTone("FIRST_VISIBLE_MATERIAL", v, String.valueOf(toneSource), Float.NaN, -1f,
                    " generation=" + shadeOpens + " tFromOpen=" + (android.os.SystemClock.uptimeMillis() - shadeOpenAt) + " at=preDraw"
                    + " bodyMeasured=" + bodyMeasured + " bodyWeight=" + fmt3(bodyWeight)
                    + " bodyLight=" + (glass == null ? "nan" : String.format(java.util.Locale.ROOT, "%.4f", glass.bodyLightLuma())));
        }
        /**
         * Seeds an expanded Live Update card with the last valid polarity for its identity
         * (from the collapsed chip or prior card frame before a brief detach) so frame 0 does
         * not flash native colors while the first local backdrop sample is in flight.
         */
        void seedPopupPolarity(View v, boolean seedLightBackdrop) {
            popupToneArrival = popupArrival;
            toneSurface = SURFACE_POPUP;
            popupMeasureAt = 0;
            popupMeasuredAlpha = 0f;
            popupScene = seedLightBackdrop;
            popupGate.reset();
            popupPolicy.reset();
            popupMaterial = null;
            lightBackdrop = seedLightBackdrop;
            boolean wantSwap = seedLightBackdrop != !ShadeTone.lightText();
            sampledTone = true;
            animateSwap = false;
            toneSource = "handoff";
            setForeground(wantSwap);
            logTone("POPUP_CONTRAST", v, toneSource, Float.NaN, -1f, "");
        }

        void popupTone(View v) {
            long now = android.os.SystemClock.uptimeMillis();
            // A new heads-up arrival on this row starts over: its tone is measured afresh.
            if (!SURFACE_POPUP.equals(toneSurface) || popupToneArrival != popupArrival) {
                popupToneArrival = popupArrival;
                toneSurface = SURFACE_POPUP; popupMeasureAt = 0; popupMeasuredAlpha = 0f; popupScene = null; popupGate.reset();
                popupPolicy.reset(); popupMaterial = null;
                // The pop-up slot is empty or stale: write the current veil before any step from it.
                pushToneVeil();
                toneSource = "native";
                setNative();
                logTone("POPUP_CONTRAST", v, toneSource, Float.NaN, -1f, "");
            } else setForeground(swapped);
            // Stabilised (popuplock): after the first measurement of this arrival the pop-up keeps
            // its look until a later measurement reads the other side of the classifier and the next
            // one, POPUP_CONFIRM_MS on, confirms it (popupGate). Applying every measurement switched
            // between looks over moving content (device, 26/10); holding the first one for good left
            // a pop-up dark-on-dark after the app behind it turned black.
            if (!v.isShown()) return;
            v.getLocationOnScreen(toneXy);
            float alpha = shownAlpha(v);
            // While it enters (fading in, sliding down) the region under it is not yet the final one:
            // measure again every POPUP_ENTER_MS until it is opaque and still, then every second.
            boolean entering = popupMeasuredAlpha < 0.99f || Math.abs(toneXy[1] - popupMeasuredY) > 8;
            // A touch in the last POPUP_ACTIVE_MS may have changed the app behind (home, an app
            // launch): measure as often as while entering. Still for 1 s, the text stayed white on a
            // white app for ~270 ms after a launch (device video, 25/10).
            boolean active = now - BackdropMotion.lastActive() < POPUP_ACTIVE_MS || BackdropEvents.burst(now);
            long interval = entering || active ? POPUP_ENTER_MS : POPUP_MEASURE_MS;
            // A candidate change waits for its confirming measurement, which is taken early.
            if (popupGate.pending()) interval = Math.min(interval, Math.max(POPUP_ENTER_MS, popupGate.confirmIn(now)));
            boolean policyOn = Tuning.get().huPolicy && Tuning.get().popupLock;
            if (policyOn && popupPolicy.pending()) interval = Math.min(interval, Math.max(POPUP_ENTER_MS, popupPolicy.nextSampleMs()));
            if (now - popupMeasureAt < interval) {
                // Not due yet (the interval grew as the pop-up settled): keep the timer armed for the
                // rest of it, or the loop would stop once no other draw comes.
                v.removeCallbacks(popupPoke);
                v.postDelayed(popupPoke, interval - (now - popupMeasureAt));
                return;
            }
            popupMeasureAt = now; popupMeasuredY = toneXy[1]; popupMeasuredAlpha = alpha;
            // The entrance animates RenderNode properties without redrawing the card: without a poke
            // the next measurement waited for an unrelated draw (1.2 s on the device). One redraw per
            // interval keeps the cadence; still pop-ups are poked once a second.
            v.removeCallbacks(popupPoke);
            v.postDelayed(popupPoke, interval);
            long requested = now;
            int arrival = popupArrival;
            if (policyOn) { popupPolicySample(v, requested, arrival, !entering, alpha); return; }
            // The legacy gate owns the tone now: a later re-enable must reacquire what it displays.
            if (popupPolicy.started() || popupPolicy.acquired()) popupPolicy.reset();
            ShadeTone.measure(v, luma -> {
                if (!SURFACE_POPUP.equals(toneSurface) || arrival != popupArrival) return;
                if (liveCardGlass != null && (!v.isAttachedToWindow() || !v.isShown())) return;
                boolean firstSample = !"sample".equals(toneSource);
                Tuning tt = Tuning.get();
                float rawLuma = (float) luma;
                float inkLuma = tt.headsUpInkLuma(rawLuma);
                if (!firstSample && tt.popupLock) {
                    // Only a confirmed change of side moves a pop-up that already has its look;
                    // readings on the same side keep the veil it has (no creep over moving content).
                    long at = android.os.SystemClock.uptimeMillis();
                    boolean light = ShadeTone.lightBackdrop(inkLuma, popupScene);
                    boolean pendingBefore = popupGate.pending();
                    boolean strong = io.github.igorcv88.oneuiliquidglass.glass.ToneGate.strong(inkLuma, (tt.styleLo + tt.styleHi) * 0.5f);
                    boolean commit = popupGate.offer(light, at, strong) && popupScene != null && light != popupScene;
                    if (commit || popupGate.pending() != pendingBefore)
                        logTone("POPUP_CONTRAST_GATE", v, "sample", inkLuma, -1f, " reading=" + (light ? "light" : "dark")
                                + " decided=" + (popupScene == null ? "none" : popupScene ? "light" : "dark") + " commit=" + commit + " strong=" + strong
                                + " pending=" + popupGate.pending() + " sampleAgeMs=" + (at - requested)
                                + (inkLuma != rawLuma ? " rawLuma=" + String.format(java.util.Locale.ROOT, "%.2f", rawLuma) : ""));
                    if (!commit) { if (popupGate.pending()) { v.removeCallbacks(popupPoke); v.postDelayed(popupPoke, POPUP_CONFIRM_MS); } return; }
                } else if (firstSample) popupGate.offer(ShadeTone.lightBackdrop(inkLuma, popupScene), android.os.SystemClock.uptimeMillis());
                int before = measuredVeil;
                boolean wasSwapped = swapped;
                toneSource = "sample";
                setTone(inkLuma, firstSample);
                if (firstSample || before != measuredVeil || wasSwapped != swapped) logTone("POPUP_CONTRAST", v, "sample", inkLuma, -1f,
                        " age=" + (android.os.SystemClock.uptimeMillis() - requested) + " measuredAlpha=" + String.format(java.util.Locale.ROOT, "%.2f", alpha)
                        + (inkLuma != rawLuma ? " rawLuma=" + String.format(java.util.Locale.ROOT, "%.2f", rawLuma) : ""));
            });
        }
        /**
         * Stage 2 (hupolicy): one measurement of a pop-up whose revisions follow HeadsUpPerceptualPolicy.
         * The first sample and samples taken while it enters go through the existing acquisition (the
         * side gate); from the first still, opaque sample the policy decides. {@code settled}: the
         * pop-up neither faded nor moved since the previous measurement.
         */
        void popupPolicySample(View v, long requested, int arrival, boolean settled, float alpha) {
            ShadeTone.measureSample(v, reading -> {
                if (!SURFACE_POPUP.equals(toneSurface) || arrival != popupArrival) return;
                if (liveCardGlass != null && (!v.isAttachedToWindow() || !v.isShown())) return;
                long at = android.os.SystemClock.uptimeMillis();
                Tuning tt = Tuning.get();
                float rawLuma = reading[0];
                float luma = tt.headsUpInkLuma(rawLuma);
                float bright = tt.headsUpInkLuma(reading[1]);
                float[] rgb = new float[3];
                tt.headsUpInkRgb(new float[]{reading[2], reading[3], reading[4]}, rgb);
                ShadePerceptualPolicy.Sample sample = new ShadePerceptualPolicy.Sample(at, luma, bright,
                        rgb[0], rgb[1], rgb[2]);
                boolean firstSample = !"sample".equals(toneSource);
                if (!firstSample && (popupPolicy.started() || (settled && popupPolicy.acquired()))) {
                    ShadePerceptualPolicy.Model model = new ShadePerceptualPolicy.Model(ShadeTone.lightText(), 0, 0,
                            tt.shadeCap, tt.shadeLift, tt.veilMax, 0f, tt.live);
                    Material current = popupMaterial;
                    Material alternative = ShadeTone.materialFor(luma, popupScene, false);
                    Material opposite = current == null ? alternative : ShadeTone.oppositeFor(luma, current, false);
                    Material decision = popupPolicy.offer(sample, settled, alternative, opposite, model);
                    if (Probe.trace) logTone("HU_POLICY_SAMPLE", v, "sample", luma, bright, " settled=" + settled
                            + " sampleAgeMs=" + (at - requested) + " " + popupPolicy.describe()
                            + (luma != rawLuma ? " rawLuma=" + String.format(java.util.Locale.ROOT, "%.2f", rawLuma) : ""));
                    if (popupPolicy.pending()) { v.removeCallbacks(popupPoke); v.postDelayed(popupPoke, popupPolicy.nextSampleMs()); }
                    if (decision == null) return;
                    int before = measuredVeil;
                    boolean wasSwapped = swapped;
                    setTone(luma, false, decision);
                    if (before != measuredVeil || wasSwapped != swapped) logTone("POPUP_CONTRAST", v, "policy", luma, bright,
                            " age=" + (at - requested) + " measuredAlpha=" + String.format(java.util.Locale.ROOT, "%.2f", alpha)
                            + (luma != rawLuma ? " rawLuma=" + String.format(java.util.Locale.ROOT, "%.2f", rawLuma) : ""));
                    return;
                }
                // Acquisition: the existing first decision and side gate (ToneGate).
                if (!firstSample) {
                    boolean light = ShadeTone.lightBackdrop(luma, popupScene);
                    boolean pendingBefore = popupGate.pending();
                    boolean strong = io.github.igorcv88.oneuiliquidglass.glass.ToneGate.strong(luma, (tt.styleLo + tt.styleHi) * 0.5f);
                    boolean commit = popupGate.offer(light, at, strong) && popupScene != null && light != popupScene;
                    if (commit || popupGate.pending() != pendingBefore)
                        logTone("POPUP_CONTRAST_GATE", v, "sample", luma, -1f, " reading=" + (light ? "light" : "dark")
                                + " decided=" + (popupScene == null ? "none" : popupScene ? "light" : "dark") + " commit=" + commit + " strong=" + strong
                                + " pending=" + popupGate.pending() + " sampleAgeMs=" + (at - requested) + " phase=acquisition"
                                + (luma != rawLuma ? " rawLuma=" + String.format(java.util.Locale.ROOT, "%.2f", rawLuma) : ""));
                    if (!commit) {
                        // A sample on the acquired side refreshes the policy's reference sample.
                        if (popupMaterial != null && !popupGate.pending() && light == popupScene) popupPolicy.acquired(sample, popupMaterial);
                        if (popupGate.pending()) { v.removeCallbacks(popupPoke); v.postDelayed(popupPoke, POPUP_CONFIRM_MS); }
                        return;
                    }
                } else popupGate.offer(ShadeTone.lightBackdrop(luma, popupScene), at);
                int before = measuredVeil;
                boolean wasSwapped = swapped;
                toneSource = "sample";
                setTone(luma, firstSample);
                popupPolicy.acquired(sample, popupMaterial);
                if (firstSample || before != measuredVeil || wasSwapped != swapped) logTone("POPUP_CONTRAST", v, "sample", luma, bright,
                        " age=" + (at - requested) + " measuredAlpha=" + String.format(java.util.Locale.ROOT, "%.2f", alpha) + " phase=acquisition"
                        + (luma != rawLuma ? " rawLuma=" + String.format(java.util.Locale.ROOT, "%.2f", rawLuma) : ""));
            });
        }
        /** Stage 2: this arrival's perceptual policy (hupolicy) and the look it currently shows. */
        final io.github.igorcv88.oneuiliquidglass.glass.HeadsUpPerceptualPolicy popupPolicy =
                new io.github.igorcv88.oneuiliquidglass.glass.HeadsUpPerceptualPolicy();
        Material popupMaterial;
        void logTone(String event, View v, String source, float luma, float bright, String extra) {
            Probe.log(event, "viewId=" + Integer.toHexString(System.identityHashCode(v)) + " source=" + source
                    + " luma=" + (Float.isNaN(luma) ? "na" : String.format(java.util.Locale.ROOT, "%.2f", luma))
                    + (bright >= 0f ? " lumaP90=" + String.format(java.util.Locale.ROOT, "%.2f", bright) : "")
                    + " style=" + (swapped ? (lightBackdrop ? "light" : "dark") : "native") + " veil=" + Integer.toHexString(measuredVeil)
                    + " alpha=" + String.format(java.util.Locale.ROOT, "%.2f", shownAlpha(v)) + " shown=" + v.isShown() + extra);
        }
        /** The theme's own look: no veil, no swapped text; the hysteresis starts on the theme's side. */
        void setNative() {
            sampledTone = false; animateSwap = false;
            boolean wasTransitioning = foregroundTimeline != null && foregroundTimeline.active();
            foregroundTimeline = null;
            darkNativeFrost = false;
            if (glass != null) glass.setSharedDarkFrost(false);
            lightBackdrop = !ShadeTone.lightText();
            // At once, never ramped: a ramp would replay the previous opening's (or surface's) veil
            // for VEIL_RAMP_MS on a card that is starting over. Its pending text swap goes with it.
            pendingSwap = null; pendingLightStyle = null;
            if (veilRamp != null) { veilRamp.cancel(); veilRamp = null; }
            setForeground(false);
            if (wasTransitioning && !swapped && (liveCardGlass != null || !liveCardTones.containsKey(row.get())))
                Foreground.apply(row.get(), false, ShadeTone.lightText(), swappedViews, false, null, liveIconView);
            setLightStyle(false);
            if (measuredVeil != 0) { measuredVeil = 0; pushToneVeil(); invalidate(); }
            styleChanged("native");
        }
        /**
         * Moves the card to the material for {@code luma}. A small veil step of one colour (the card
         * sliding over the next band) applies directly, text included; any other change goes
         * through applyMeasuredVeil, which ramps between the two region colours on a visible card
         * (from the native tint when there was no veil) and switches at once on a hidden one. When
         * the text tone changes with it, the swap waits for the ramp's midpoint, where the glass is
         * between the two looks.
         */
        void setTone(float luma, boolean transition) {
            setTone(luma, transition, null);
        }

        void setTone(float luma, boolean transition, Material decision) {
            boolean shade = SURFACE_SHADE.equals(toneSurface);
            // The opening's palette is the whole capture's reading; a card read on its drawn rows
            // (source "card", CardBasis) takes the material of that reading instead.
            boolean palette = decision == null && shade && shadePalette != null && shadePalette.generation == shadeOpens
                    && !Tuning.get().shadeLocal && !"card".equals(toneSource);
            Material m = decision != null ? decision : palette
                    ? shadePalette.material : ShadeTone.materialFor(luma, shade ? shadeScene : popupScene, shade);
            if (shade) decidedLightSwap = m.swap && m.light;
            if (SURFACE_POPUP.equals(toneSurface)) popupMaterial = m;
            // The native dark shade does not swap text, and therefore never selected DARK_GLASS.
            // Use the per-card veil for increases above the approved default; unlike the native
            // Samsung tint, this survives the global semalpha=0 transparency override.
            // PR239 WP3: on the ink-only route the material is the theme's own for either ink (identity):
            // the native dark frost follows the theme, never the text polarity.
            boolean identity = inkIdentity();
            int darkNativeExtra = shade && (identity ? ShadeTone.lightText() : !m.swap && !m.light) && m.veil == 0
                    ? io.github.igorcv88.oneuiliquidglass.glass.MaterialMath.shadeDarkNativeExtra(Tuning.get().shadeDarkGlass) : 0;
            darkNativeFrost = darkNativeExtra != 0;
            if (glass != null) glass.setSharedDarkFrost(darkNativeFrost);
            if (shade && loggedMaterialGeneration != Tuning.generation) {
                loggedMaterialGeneration = Tuning.generation;
                View card = background.get();
                Probe.log("SHADE_MATERIAL_DECISION", "viewId="
                        + Integer.toHexString(card == null ? 0 : System.identityHashCode(card))
                        + " generation=" + loggedMaterialGeneration
                        + " revision=" + io.github.igorcv88.oneuiliquidglass.config.ConfigClient.revision()
                        + " style=" + m.style() + " veil=" + Integer.toHexString(m.veil)
                        + " shadelightglass=" + Tuning.get().shadeLightGlass
                        + " shadedarkglass=" + Tuning.get().shadeDarkGlass
                        + " darkNativeExtra=" + Integer.toHexString(darkNativeExtra)
                        + " changed=" + (m.veil != measuredVeil));
            }
            if (SURFACE_POPUP.equals(toneSurface) && sampledTone && (m.light != lightBackdrop || m.swap != swapped)) {
                View content = row.get();
                if (content != null && content.isShown() && shownAlpha(content) > 0.01f) {
                    previousForegroundLight = lightBackdrop;
                    foregroundTimeline = new InkAnimator.Timeline();
                }
            } else if (shade) foregroundTimeline = null;
            lightBackdrop = palette ? shadePalette.lightBackdrop : m.light;
            if (!shade) popupScene = m.light;
            toneAt = android.os.SystemClock.uptimeMillis();
            animateSwap = sampledTone;
            sampledTone = true;
            styleChanged(m.style());
            // A glass style replaces the tint; in the shade the native side's legibility veil darkens
            // it instead (the pop-up's look is left as approved, 26/10).
            int veil = m.swap || !shade ? m.veil : ShadeTone.overNative(m.veil, nativeTint);
            if (darkNativeExtra != 0) veil = darkNativeExtra;
            boolean swapLight = m.swap && m.light && !identity;
            if (identity && shade) {
                // Shade contrast after #239: the material is the same for both inks (identity), so a
                // change of ink is a pure foreground commit: at once, never held for a legacy veil
                // ramp's midpoint (pendingSwap) nor replayed from a superseded one.
                pendingSwap = null; pendingLightStyle = null;
                setForeground(m.swap); setLightStyle(swapLight);
            }
            int da = Math.abs((veil >>> 24) - (measuredVeil >>> 24));
            boolean sameColour = veil == 0 || measuredVeil == 0 || (veil & 0x00ffffff) == (measuredVeil & 0x00ffffff);
            if (veil == measuredVeil || (!transition && sameColour && da < 4 && m.swap == swapped)) {
                if (pendingSwap == null && pendingLightStyle == null) { setForeground(m.swap); setLightStyle(swapLight); }
                return;
            }
            // A superseded ramp must not change the outline of its replacement.
            if (veilRamp != null) { veilRamp.cancel(); veilRamp = null; }
            pendingLightStyle = null;
            if (!transition && sameColour && da <= 24 && m.swap == swapped) {
                measuredVeil = veil; pushToneVeil(); invalidate();
                setForeground(m.swap); setLightStyle(swapLight);
                return;
            }
            if (m.swap != swapped) { pendingSwap = m.swap; pendingLight = swapLight; }
            else { setForeground(m.swap); setLightStyle(swapLight); }
            // Only the policy's in-session revision ("legibility"); the opening's own commit keeps VEIL_RAMP_MS.
            boolean revision = shade && decision != null && transition && !lockedShadeOpening()
                    && "legibility".equals(shadeGridState);
            boolean ramped = applyMeasuredVeil(veil, revision ? REVISION_RAMP_MS : VEIL_RAMP_MS);
            // Stage 1 (shadelightadapt): the revision's Body brightness weight starts easing with the
            // veil, not at the ramp's midpoint where the light style follows the text.
            if (revision && Tuning.get().shadeLightAdapt) pushBodyLift();
            // The text moves with the start of the veil, not its midpoint: a decided change of side
            // shows at once (the ramp's midpoint held white text over a white app ~100 ms longer).
            // The glass's own light style (bright outline, stronger thickness shadow) still waits
            // for the midpoint, as before #80: switched at the ramp's start it jumped ahead of the veil.
            boolean text = pendingSwap != null;
            if (!ramped || !shade || lockedShadeOpening() || decision == null) flushPendingSwap();
            if (SURFACE_POPUP.equals(toneSurface)) {
                View pv = background.get();
                Probe.log("POPUP_TRANSITION", "viewId=" + Integer.toHexString(pv == null ? 0 : System.identityHashCode(pv))
                        + " first=" + !animateSwap + " veilRamp=" + ramped + " rampMs=" + (ramped ? VEIL_RAMP_MS : 0)
                        + " text=" + (text ? (animateSwap ? "animated" : "immediate") : "unchanged")
                        + " lightStyle=" + (pendingLightStyle == null ? "now" : "midpoint")
                        + " alpha=" + String.format(java.util.Locale.ROOT, "%.2f", pv == null ? 0f : shownAlpha(pv)));
            }
        }
        /** The glass light style a running ramp applies at its midpoint (null: none pending). */
        Boolean pendingLightStyle;
        void flushLightStyle() {
            if (pendingLightStyle == null) return;
            boolean l = pendingLightStyle;
            pendingLightStyle = null;
            setLightStyle(l);
        }
        /** The text tone a running ramp applies at its midpoint (null: none pending). */
        Boolean pendingSwap;
        boolean pendingLight;
        /** The pop-up's scene: its previous reading of the same backdrop; null at the start of a pop-up. */
        Boolean popupScene;
        /** Confirms a pop-up's change of side before its look moves (see popupTone). */
        final io.github.igorcv88.oneuiliquidglass.glass.ToneGate popupGate =
                new io.github.igorcv88.oneuiliquidglass.glass.ToneGate(POPUP_CONFIRM_MS, POPUP_DWELL_MS);
        /** The card's native region colour (what a veil of 0 shows), for the ramp's endpoints. */
        int nativeTint;
        void flushPendingSwap() {
            // No glass check: material() applies a tone before assigning glass, and release() and
            // setNative() already drop the pending swap and the ramp that would flush it.
            if (pendingSwap == null) return;
            boolean s = pendingSwap, l = pendingLight;
            pendingSwap = null;
            setForeground(s);
            if (veilRamp != null) pendingLightStyle = l; else { pendingLightStyle = null; setLightStyle(l); }
        }
        void styleChanged(String style) {
            if (style.equals(loggedStyle)) return;
            String from = loggedStyle;
            loggedStyle = style;
            View v = background.get();
            if (from == null || v == null) return;
            Probe.log("MATERIAL_STYLE", "viewId=" + Integer.toHexString(System.identityHashCode(v)) + " surface=" + toneSurface
                    + " from=" + from + " to=" + style + " source=" + toneSource + " alpha=" + String.format(java.util.Locale.ROOT, "%.2f", shownAlpha(v))
                    + (SURFACE_SHADE.equals(toneSurface) ? " generation=" + shadeOpens + " tFromOpen=" + (android.os.SystemClock.uptimeMillis() - shadeOpenAt) : ""));
        }
        /** Swapped text and icon tone; the views are walked again every SWAP_WALK_MS while it is on (new inflations). */
        void setForeground(boolean swap) {
            requestedMediaSwap = swap;
            if (liveCardGlass == null && liveCardTones.containsKey(row.get())) return;
            // Existing pre-draw/rebind path: cached identity checks only; decoding happens off-thread.
            // Notification symbols belong to the notification, not to the lifetime of its glass
            // background. Samsung temporarily falls back to its native material while opening the
            // shade; restoring icons in that transition made the original icon flash for a frame.
            if (liveCardGlass == null) syncNotificationIcons();
            else syncLiveCardIcon(false);
            boolean nativeMedia = liveCardGlass == null && MediaArtGlass.usesNativeShadeForeground(row.get());
            // R5d: a translucent art owns the media card's body; its ink is judged on the art composited
            // over the glass (SurfaceInk.media), not on the scene. Unlocked shade only.
            io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision media = mediaInk(nativeMedia);
            boolean mediaOwned = media != io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision.SCENE;
            if (nativeMedia) swap = false;
            else if (mediaOwned) swap = io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.swap(media, ShadeTone.lightText(), swap);
            long now = android.os.SystemClock.uptimeMillis();
            String reason = nativeMedia && !nativeMediaForeground ? "mediaNative"
                    : mediaOwned && media != mediaInkShown && swap != swapped ? "mediaInk"
                    : swap == swapped ? null : swap ? "style" : "restore";
            if (media != mediaInkShown) {
                Probe.log("MEDIA_INK", "rowId=" + Integer.toHexString(System.identityHashCode(row.get())) + " decision=" + media
                        + " from=" + mediaInkShown + " swap=" + swap + " art=" + fmt3(mediaArtLuma) + " alpha=" + fmt3(mediaArtAlpha)
                        + " glass=" + fmt3(mediaGlassLuma) + " scene=" + requestedMediaSwap);
                mediaInkShown = media;
            }
            // A child row that just got its own glass may still carry its group's swapped text
            // (Foreground.ownsTone): restore it once, or it kept the group's tone on its own glass.
            if (reason == null && !swap && inherited) reason = "inherited";
            inherited = false;
            if (reason == null && swap && foregroundRebound) reason = "notificationUpdated";
            if (reason == null && swap && refloor) { reason = "alphaFloor"; refloor = false; }
            if (reason == null && swap) {
                // Swapped already: walk again only if SystemUI changed a colour back (rebind) or
                // replaced the views; the periodic walk stays as a backstop for new views.
                reason = Foreground.drift(swappedViews);
                if (reason != null && !reason.equals("detached")) {
                    String d = Foreground.describe(Foreground.lastDrift);
                    if (driftLogged.size() < 40 && driftLogged.add(d)) Probe.log("TEXT_TONE_DRIFT", "rowId=" + Integer.toHexString(System.identityHashCode(row.get())) + " " + d);
                    // Repaired every frame means a writer the colour guard does not see: stop
                    // fighting it for CONTEST_MS instead of a walk per frame.
                    if (now - driftWindowAt > CONTEST_WINDOW_MS) { driftWindowAt = now; driftCount = 0; }
                    if (++driftCount > CONTEST_DRIFTS) {
                        if (driftCount == CONTEST_DRIFTS + 1) Probe.log("TEXT_CONTESTED", "rowId=" + Integer.toHexString(System.identityHashCode(row.get())) + " " + d);
                        reason = null;
                    }
                }
                if (reason == null && now - swapAt >= SWAP_WALK_MS) reason = "walk";
            }
            if (reason == null) return;
            long sinceSwap = now - swapAt;
            swapAt = now;
            try {
                // A tone change on a card the user is looking at moves its text over a short
                // transition; the first tone of a card and a hidden card change at once.
                View shown = row.get();
                boolean animate = !nativeMedia && ("style".equals(reason) || "restore".equals(reason)) && shown != null
                        && shown.isShown() && shownAlpha(shown) > 0.01f && animateSwap;
                InkAnimator.Timeline ink = foregroundTimeline;
                boolean sameTransition = !nativeMedia && ink != null && ink.active();
                int changed = Foreground.apply(shown, swap, ShadeTone.lightText(), swappedViews,
                        sameTransition || animate, sameTransition ? ink : null, liveIconView,
                        ownFillBack, pill && ownFillScope);
                // Recorded only once the walk went through: a failed restore is retried.
                swapped = swap;
                foregroundRebound = false;
                nativeMediaForeground = nativeMedia;
                if (sameTransition) ink.sealed = true;
                if (changed > 0 && (Probe.trace || animate || reason.equals("rebind") || reason.equals("detached"))) {
                    Probe.log("TEXT_REAPPLY", "rowId=" + Integer.toHexString(System.identityHashCode(row.get())) + " reason=" + reason
                            + " swap=" + swap + " views=" + changed + " animated=" + animate + " sinceLastWalk=" + sinceSwap + " surface=" + toneSurface
                            + " style=" + (swap ? (lightBackdrop ? "light" : "dark") : "native")
                            + (SURFACE_SHADE.equals(toneSurface) ? " generation=" + shadeOpens : ""));
                }
            } catch (RuntimeException e) { Probe.error("TEXT_TONE_FAILED", e); }
        }
        boolean nativeMediaForeground, requestedMediaSwap, foregroundRebound;
        /** R5d: shelf walk in the unlocked shade, where text views with their own fill take its ink. */
        boolean ownFillScope, ownFillScopeShown;
        float ownFillBack = Float.NaN;
        /** R5d: the media card's ink decision last applied (SCENE: not a media card, or the scene's tone). */
        io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision mediaInkShown = io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision.SCENE;
        float mediaArtLuma = Float.NaN, mediaArtAlpha = 1f, mediaGlassLuma = Float.NaN;
        /**
         * R5d: the media card's own ink. The art alpha and luma come from MediaArtGlass (read when its
         * image is bound); the glass under it is this card's measured backdrop (bodyBackdrop) at the
         * panel dim the refracting card draws with. Only in the unlocked shade, for a row MediaArtGlass
         * follows; everything else keeps the scene's decision.
         */
        io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision mediaInk(boolean nativeMedia) {
            io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision scene = io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision.SCENE;
            View r = row.get();
            if (liveCardGlass != null || r == null || nativeMedia || !SURFACE_SHADE.equals(toneSurface)
                    || barState == null || barState != Eligibility.BAR_SHADE || lockedShadeOpening()) return scene;
            float alpha = MediaArtGlass.shadeArtAlpha(r);
            // Shade contrast after #239: the player owns its foreground. While its art's alpha is not
            // (yet) translucent, the stack's polarity never reaches its title and controls.
            if (alpha >= .999f) return inkRoute() && mediaRow(r)
                    ? io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision.NATIVE : scene;
            mediaArtAlpha = alpha;
            mediaArtLuma = MediaArtGlass.shadeArtLumaNow(r);
            float glass = bodyMeasured ? io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.luma(bodyBackdrop[0], bodyBackdrop[1], bodyBackdrop[2]) : Float.NaN;
            if (Float.isFinite(glass) && io.github.igorcv88.oneuiliquidglass.glass.ShadePanelState.SHADE.dimmed()) glass *= acquireSwapGain();
            mediaGlassLuma = glass;
            return io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.media(mediaArtLuma, alpha, glass,
                    mediaInkShown == scene ? null : mediaInkShown);
        }
        int driftCount;
        long driftWindowAt;
        /** Set when this row's glass is built: its text may carry its group's tone until the next setForeground. */
        boolean inherited;
        /** Light glass: the edge's thickness shadow is drawn stronger (debug.oulg.lightedge) to define the card on white. */
        void setLightStyle(boolean on) {
            lightStyle = on;
            if (glass != null) { glass.setLightStyle(on, Tuning.get().lightEdge); glass.setOutline(outline()); }
            if (liveCardGlass != null) liveCardGlass.setContrastEdge(on, Tuning.get().lightEdge, outline());
            pushBodyLift();
        }
        /**
         * Measured mean colour behind this card at the current shade opening (BodyLift), from the
         * same source as its luma; bodyMeasured false while the card is native (no measurement).
         */
        final float[] bodyBackdrop = new float[3];
        boolean bodyMeasured;
        /**
         * Adaptive share of Body brightness (BodyLift.adaptiveWeight) from this card's own rows of
         * the capture, whatever shadelocal says (the decision is local by design), held by
         * BodyLift.hold; NaN until the first measurement of an opening. bodyBright: those rows' p90.
         */
        float bodyWeight = Float.NaN, bodyBright = Float.NaN, bodyMeanLuma = Float.NaN;
        int bodyWeightOpen = -1;
        /**
         * The body's reading on the same basis as the material (round 8): rows [y0, y1) of the
         * capture, or the whole capture when y1 <= y0 (an opening's provisional basis); colour, mean
         * and p90 never come from different rows again. The weight itself is taken in pushBodyLift,
         * once setTone has decided the material it depends on.
         */
        void measureBody(ToneGrid grid, float luma, int y0, int y1) {
            boolean band = y1 > y0;
            boolean color = grid != null && (band ? grid.color(y0, y1, bodyBackdrop) : grid.wholeColor(bodyBackdrop));
            if (!color) bodyBackdrop[0] = bodyBackdrop[1] = bodyBackdrop[2] = luma;
            bodyMeasured = luma >= 0f && !Float.isNaN(luma);
            float mean = luma, p90 = Float.NaN;
            if (grid != null) {
                float own = band ? grid.luma(y0, y1) : grid.whole(), hi = band ? grid.bright(y0, y1) : grid.wholeBright();
                if (own >= 0f) { mean = own; p90 = hi >= 0f ? hi : Float.NaN; }
            }
            if (bodyWeightOpen != shadeOpens) { bodyWeight = Float.NaN; bodyWeightOpen = shadeOpens; }
            bodyBright = p90;
            bodyMeanLuma = mean;
        }
        /** Round R2: the body's reading from {@code grid}'s whole viewport (the material's own basis). */
        void opticsBasis(ToneGrid grid) {
            float mean = grid.whole(), hi = grid.wholeBright();
            if (!grid.wholeColor(bodyBackdrop)) java.util.Arrays.fill(bodyBackdrop, mean);
            bodyMeasured = mean >= 0f;
            bodyMeanLuma = mean;
            bodyBright = hi >= 0f ? hi : Float.NaN;
        }
        /**
         * Round R2 (applyShadeOptics): a shade card of this opening with a decided material takes
         * the tracked basis and the policy's weight. 1: applied to a visible card, 0: applied while
         * hidden (prepared at once), -1: not a card of the decided unlocked shade.
         */
        int applyOptics(ToneGrid grid) {
            if (!SURFACE_SHADE.equals(toneSurface) || toneOpen != shadeOpens || appliedShadeDecision == null
                    || lockedShadeOpening() || glass == null) return -1;
            opticsBasis(grid);
            pushBodyLift();
            // WP3a: regional tonal operator follows the capture that now lights the card.
            View b = background.get();
            if (b != null) updateRegionalTone(b, appliedShadeDecision);
            return bodyVisibleReason() == null ? 1 : 0;
        }
        /** setTone's decision: light glass taken over a light backdrop (dark text), see BodyLift.weightFor. */
        boolean decidedLightSwap;
        /** BodyLift.weightFor on the body's basis and the decided material, held by BodyLift.hold. */
        void weighBody() {
            bodyWeight = bodyMeasured ? io.github.igorcv88.oneuiliquidglass.glass.BodyLift.hold(bodyWeight,
                    io.github.igorcv88.oneuiliquidglass.glass.BodyLift.weightFor(bodyMeanLuma, bodyBright, decidedLightSwap)) : Float.NaN;
        }
        /**
         * Body brightness of a shade card (debug.oulg.shadebodylift): the measured backdrop, the
         * text tone (light text holds the body under shadecap) and the lift; 0 on every other
         * surface and on a card without a measurement.
         */
        private final android.graphics.Rect visibleRect = new android.graphics.Rect();
        /** Null when this card's background is really on screen (BodyRamp.hiddenReason), else why not. */
        String bodyVisibleReason() {
            View b = background.get();
            if (b == null) return io.github.igorcv88.oneuiliquidglass.glass.BodyRamp.hiddenReason(false, false, false, false, 0f, false);
            boolean attached = b.isAttachedToWindow();
            boolean window = attached && b.getWindowVisibility() == View.VISIBLE;
            boolean shown = attached && b.isShown();
            float alpha = shown ? shownAlpha(b) : 0f;
            boolean onScreen = shown && b.getGlobalVisibleRect(visibleRect);
            return io.github.igorcv88.oneuiliquidglass.glass.BodyRamp.hiddenReason(true, attached, window, shown, alpha, onScreen);
        }
        String fmt3(float v) { return Float.isFinite(v) ? String.format(java.util.Locale.ROOT, "%.3f", v) : "nan"; }
        void pushBodyLift() {
            if (glass == null) return;
            Tuning tn = Tuning.get();
            boolean shade = SURFACE_SHADE.equals(toneSurface);
            boolean popup = popupSurface();
            boolean lock = !popup && !pill && lensSurface();
            float lift = io.github.igorcv88.oneuiliquidglass.glass.NotificationEdgeLineGain.selectBodyLift(
                    !pill, popup, lock, shade && bodyMeasured, tn.shadeBodyLift);
            // PR239 WP3: identity keeps the theme's own body rule (light text holds it under shadecap) for
            // either ink; the swapped text alone never changes the glass.
            boolean lightGlass = inkIdentity() ? !ShadeTone.lightText() : lightStyle || (!swapped && !ShadeTone.lightText());
            if (shade && appliedShadeDecision != null && !lockedShadeOpening()) bodyWeight = shadePolicy.bodyWeight();
            // Stage A2: before the policy's decision, the unlocked shade takes the weight the policy
            // starts from (BodyLift.provisionalWeight), never more than it will grant.
            else if (shade && !lockedShadeOpening()) bodyWeight = bodyMeasured
                    ? io.github.igorcv88.oneuiliquidglass.glass.BodyLift.provisionalWeight(bodyMeanLuma, bodyBright) : Float.NaN;
            else if (shade) weighBody();
            float max = lift;
            lift *= LockedShadeTone.bodyWeight(bodyWeight, shade && "wallpaper".equals(toneSource));
            // Round R3: the unlocked shade's neutral/colourful body gains (ShadeChroma), the same factor
            // the policy's model applies (ShadePerceptualPolicy.Model.bodyLift). Exactly 1 at defaults;
            // the lock screen's openings keep it (lockscreen -> locked shade equality).
            boolean unlockedShade = shade && !lockedShadeOpening();
            float chromaGain = unlockedShade ? io.github.igorcv88.oneuiliquidglass.glass.ShadeChroma.gain(bodyBackdrop,
                    tn.shadeBodyNeutralGain, tn.shadeBodyChromaGain) : 1f;
            lift *= chromaGain;
            if (unlockedShade && noBodyLight(tn) && !mediaRow(row.get())) lift = 0f;
            glass.setEdgeChromaGains(unlockedShade ? tn.shadeEdgeNeutralGain : 1f, unlockedShade ? tn.shadeEdgeChromaGain : 1f);
            long now = android.os.SystemClock.uptimeMillis();
            boolean opening = shade && shadeOpenAt != 0 && now - shadeOpenAt < BODY_OPENING_MS;
            // A measured shade card passes its backdrop even at lift 0, so a lift that falls to 0 eases.
            // Round R2: the ramp's visibility is this card's real state, not the drawable's last draw.
            String hidden = bodyVisibleReason();
            float ramp = glass.setBodyLift(lift, lift > 0f || (shade && bodyMeasured) ? bodyBackdrop : null, bodyBright,
                    !lightGlass, tn.shadeCap, opening || shadeOpticsQuick, hidden == null);
            // The premultiplied routes compensate the light against this card's measured backdrop
            // (MaterialResolver.exactLight); unmeasured, they assume DEFAULT_UNDER.
            // A held card is the lock screen's, which assumes it too.
            glass.setMeasuredUnder(shade && bodyMeasured && !holdsLock() ? bodyBackdrop : null);
            glass.setShadeBrightEdge(shade && bodyMeasured && !lockedShadeOpening() ? tn.shadeCap : 0f);
            boolean textOnly = ramp == io.github.igorcv88.oneuiliquidglass.glass.GlassDrawable.TEXT_ONLY;
            if ((ramp >= 0f || textOnly) && (shade || max > 0f)) {
                View b = background.get();
                Probe.log("BODY_LIFT", "viewId=" + (b == null ? "null" : Integer.toHexString(System.identityHashCode(b)))
                        + " glass=" + Integer.toHexString(System.identityHashCode(glass))
                        + " generation=" + shadeOpens + " tFromOpen=" + (shadeOpenAt == 0 ? -1 : now - shadeOpenAt)
                        + " source=" + toneSource + " measured=" + bodyMeasured
                        + " max=" + fmt3(max) + " weight=" + fmt3(bodyWeight) + " lift=" + fmt3(lift)
                        + " chroma=" + fmt3(io.github.igorcv88.oneuiliquidglass.glass.ShadeChroma.share(bodyBackdrop)) + " bodyGain=" + fmt3(chromaGain)
                        + " backdrop=" + fmt3(bodyBackdrop[0]) + "/" + fmt3(bodyBackdrop[1]) + "/" + fmt3(bodyBackdrop[2])
                        + " mean=" + fmt3(bodyMeanLuma) + " p90=" + fmt3(bodyBright) + " y=" + toneXy[1]
                        + " lightText=" + !lightGlass + " cap=" + fmt3(tn.shadeCap)
                        + " phase=" + (textOnly ? "text" : ramp == 0f ? (opening ? "opening-now" : "prepare") : opening ? "opening-ease" : shadeOpticsQuick ? "quick-ease" : "later-ease")
                        + " rampMs=" + (textOnly ? -1 : Math.round(ramp)) + " shownLight=" + String.format(java.util.Locale.ROOT, "%.4f", glass.bodyLightLuma())
                        + " visible=" + (hidden == null ? "yes" : hidden) + " up=" + now);
            }
        }
        /**
         * A shade or pop-up card whose glass is light (the light theme's own card, or light glass
         * over a white app in the dark theme) gets a brighter edge, light bent round its outer
         * contour (debug.oulg.lightoutline): white on white, the card's end was barely visible
         * (device screenshots, 26/10). The lockscreen keeps its look.
         */
        float outline() {
            if (toneSurface == null) return 0f;
            boolean light = inkIdentity() ? !ShadeTone.lightText() : lightStyle || (!swapped && !ShadeTone.lightText());
            return light ? Tuning.get().lightOutline : 0f;
        }
        /** PR239 WP3: this card is an unlocked shade card on the ink-only route (identity material). */
        boolean inkIdentity() {
            return SURFACE_SHADE.equals(toneSurface) && inkRoute() && appliedShadeDecision != null && !lockedShadeOpening();
        }
        boolean lightStyle;
        /** The veil measured for this card at the current shade opening (0: none needed). */
        int measuredVeil;
        boolean darkNativeFrost;
        /** The drawable path could not be built for this card: it keeps the Samsung blur. */
        boolean drawableFailed;
        void pushToneVeil() { pushToneVeil(measuredVeil); }
        void pushToneVeil(int veil) { pushToneVeil(veil, false); }
        void pushToneVeil(int veil, boolean ramping) {
            try {
                // Both SF lens routes keep their native region tint. The measured veil still
                // drives their shared text/edge transition; only Live draws it into the blur region.
                if (SURFACE_POPUP.equals(toneSurface)) {
                    if (liveCardGlass != null) liveCardGlass.setContrastVeil(Tuning.get().live ? veil : 0);
                    if (compBridge != null) compBridge.setPopupVeil(veil);
                    return;
                }
                // SharedBackdrop has no blur bridge: paint the light material over the panel's
                // existing blur. During a ramp the body follows every frame, even while the edge
                // light style is still awaiting its midpoint switch.
                if (glass != null && glassKind == Backdrop.Kind.SHARED) glass.setSharedVeil(veil, ramping);
                if (compBridge != null) compBridge.setToneVeil(veil);
                if (semBridge != null) semBridge.setToneVeil(veil);
            } catch (ReflectiveOperationException | RuntimeException e) { Probe.error("SHADE_TONE_APPLY_FAILED", e); }
        }
        android.animation.ValueAnimator veilRamp;
        /**
         * A measurement lands a few frames into the opening, while the card already shows the veil of
         * the previous opening: switched in one frame, the card jumped in colour. It now ramps over
         * VEIL_RAMP_MS when both veils darken (or both lighten); a switch between a dark and a light
         * veil (theme change) still applies at once.
         */
        /** Returns whether a visible ramp started (false: applied at once). */
        boolean applyMeasuredVeil(int veil, long duration) {
            int from = measuredVeil;
            measuredVeil = veil;
            if (veilRamp != null) { veilRamp.cancel(); veilRamp = null; }
            View v = background.get();
            // SharedBackdrop draws the body's native fill, not the Samsung region tint. Using
            // nativeTint here caused a visible jump as the ramp entered or left the native side.
            int rampBase = nativeTint;
            if (glassKind == Backdrop.Kind.SHARED && v != null) {
                boolean night = (v.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                        == Configuration.UI_MODE_NIGHT_YES;
                rampBase = night ? spec.shadeDarkFill : spec.shadeLightFill;
            }
            int[] ends = io.github.igorcv88.oneuiliquidglass.glass.VeilRamp.ends(from, veil, rampBase);
            if (Probe.trace && glassKind == Backdrop.Kind.SHARED && ends != null)
                Probe.log("SHADE_SHARED_RAMP_ENDPOINTS", "viewId=" + Integer.toHexString(System.identityHashCode(v))
                        + " from=" + Integer.toHexString(ends[0]) + " to=" + Integer.toHexString(ends[1])
                        + " nativeBody=" + Integer.toHexString(rampBase));
            // A card still fading in (the shade's first frames) takes the new veil at once: a ramp
            // would only replay the old veil under the fade.
            if (ends == null || v == null || !v.isShown() || shownAlpha(v) < 0.5f
                    || (compBridge == null && semBridge == null && liveCardGlass == null && glassKind != Backdrop.Kind.SHARED)) {
                pushToneVeil(); invalidate(); flushLightStyle(); return false;
            }
            android.animation.ValueAnimator a = android.animation.ValueAnimator.ofArgb(ends[0], ends[1]);
            a.setDuration(duration);
            a.addUpdateListener(an -> {
                pushToneVeil((Integer) an.getAnimatedValue(), true);
                if (an.getAnimatedFraction() >= 0.5f) { flushPendingSwap(); flushLightStyle(); }
                invalidate();
            });
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                private boolean cancelled;
                @Override public void onAnimationCancel(android.animation.Animator an) { cancelled = true; }
                @Override public void onAnimationEnd(android.animation.Animator an) {
                    // ValueAnimator also invokes onEnd after cancel. Finishing an obsolete ramp
                    // snapped the old colour back over a newer white/dark transition.
                    if (!cancelled) { pushToneVeil(); flushPendingSwap(); flushLightStyle(); invalidate(); }
                }
            });
            veilRamp = a;
            a.start();
            return true;
        }
        // Hiding the region until the new measurement arrived made every opening pop in late; the
        // card keeps the veil of the previous opening meanwhile (measuredVeil persists), which is
        // already right when the backdrop has not changed.
        /** Last frame the card was scaled or faded (uptime ms); see onPreDraw. */
        long lastMotion = Long.MIN_VALUE / 2;
        /** Redraws once the card has been still for SETTLE_MS, so the tag comes back. */
        final Runnable settle = this::settled;
        boolean settlePosted;
        void settled() {
            settlePosted = false;
            View v = background.get();
            if (v == null) return;
            long left = SETTLE_MS - (android.os.SystemClock.uptimeMillis() - lastMotion);
            if (left > 0) { settlePosted = true; v.postDelayed(settle, left + 20); }
            else v.invalidate();
        }
        /** Last ROW_FRAME line (debug.oulg.trace); logged again only when it changes. */
        String lastTrace;
        /** The background of the notification shelf, not of a row: the lockscreen's overflow pill. */
        final boolean pill;
        /** When this card's state was created (uptime ms): the arrival, for the optics timeline. */
        final long born = android.os.SystemClock.uptimeMillis();
        /** Draws of this card so far, glass or native (frame 1 is the first one on screen). */
        int frames;
        String lastOptics;
        boolean finalSeen;
        int opticsLines;
        /**
         * The optics timeline of a card on the lockscreen (bar state 1 or 2), one OPTICS line per draw
         * whose state differs from the previous one: what the compositor gets (path, tag profile,
         * region fade, ancestor scale) and the row state that decides it (heads-up, pinned, fallback
         * reason). OPTICS_FINAL marks the first draw in the final state (the lockscreen profile on
         * the drawable path, opaque and unscaled) with the time since the card's state was created;
         * firstFrame=true means it was born final. At most 60 lines per card.
         */
        void opticsTrace() {
            if (barState == null || (barState != Eligibility.BAR_KEYGUARD && barState != Eligibility.BAR_SHADE_LOCKED)) return;
            View v = background.get(), r = row.get();
            if (v == null || opticsLines >= 60) return;
            float a = 1f, sx = 1f, sy = 1f;
            for (Object p = v; p instanceof View; p = ((View) p).getParent()) {
                View pv = (View) p; a *= pv.getAlpha(); sx *= pv.getScaleX(); sy *= pv.getScaleY();
            }
            int tag = compBridge != null ? compBridge.tagSent : semBridge != null ? semBridge.tagSent : -1;
            String path = compBridge != null ? "drawable" : semBridge != null ? "samsung" : glass != null ? String.valueOf(glassKind) : "native";
            boolean scaled = Math.abs(sx - 1f) > 0.001f || Math.abs(sy - 1f) > 0.001f;
            int want = pill ? -1 : SemBlurBridge.tagProfile(true, true);
            boolean fin = glass != null && compBridge != null && tag == want && a >= 0.999f && !scaled;
            Boolean hu = r == null ? null : Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp");
            Boolean pinned = r == null ? null : Reflect.bool(r, "isPinned", "mIsPinned");
            String sig = "path=" + path + " tag=" + tag + " headsUp=" + hu + " pinned=" + pinned
                    + " alpha=" + (a >= 0.999f ? "1" : a <= 0.001f ? "0" : "partial") + " scaled=" + scaled
                    + " fallback=" + lastFallback + " stacked=" + stacked + " final=" + fin;
            long dt = android.os.SystemClock.uptimeMillis() - born;
            String id = Integer.toHexString(System.identityHashCode(v));
            if (!sig.equals(lastOptics)) {
                lastOptics = sig; opticsLines++;
                Probe.log("OPTICS", "viewId=" + id + " dt=" + dt + " sinceBar=" + (android.os.SystemClock.uptimeMillis() - barStateAt)
                        + " frame=" + frames + " barState=" + barState + (pill ? " pill=true" : "") + " " + sig
                        + (a < 0.999f ? " a=" + String.format(java.util.Locale.ROOT, "%.2f", a) : "")
                        + (scaled ? " s=" + String.format(java.util.Locale.ROOT, "%.3fx%.3f", sx, sy) : ""));
            }
            if (fin && !finalSeen) {
                finalSeen = true;
                Probe.log("OPTICS_FINAL", "viewId=" + id + " dt=" + dt + " sinceBar=" + (android.os.SystemClock.uptimeMillis() - barStateAt) + " frames=" + frames + " firstFrame=" + (frames <= 1) + (pill ? " pill=true" : ""));
            }
        }
        boolean pillReported;
        /** The card's exit and detach state: see CardExit. */
        final CardExit exit = new CardExit();
        /**
         * The window the glass was built in (its token, one per ViewRootImpl, whose blur regions the
         * material's drawables belong to): a held material survives a re-attach only there.
         */
        WeakReference<Object> glassWindow;
        WeakReference<Object> wakeRoot;
        int wakeSurfaceGeneration = -1;
        boolean wakeParked;
        Object viewRoot(View v) {
            try { return Reflect.call(v, "getViewRootImpl"); }
            catch (ReflectiveOperationException | RuntimeException e) { return null; }
        }
        int surfaceGeneration(Object root) {
            Object surface = Reflect.read(root, "mSurface");
            try {
                Object value = surface == null ? null : Reflect.call(surface, "getGenerationId");
                return value instanceof Integer ? (Integer) value : -1;
            } catch (ReflectiveOperationException | RuntimeException e) { return -1; }
        }
        boolean sameWakeWindow(View v) {
            Object token = glassWindow == null ? null : glassWindow.get();
            Object root = wakeRoot == null ? null : wakeRoot.get();
            return token != null && token == v.getWindowToken() && root != null && root == viewRoot(v);
        }
        boolean parkWake(View v, boolean sleeping) {
            View r = row.get();
            boolean reusable = !failed && glass != null && !glass.failed() && !glass.hasLens()
                    && compBridge != null && glassKind == Backdrop.Kind.COMPOSITOR && !pill
                    && v.isHardwareAccelerated() && kind() == glassKind;
            boolean leaving = r == null || exit.held() || exit.leaving(android.os.SystemClock.uptimeMillis())
                    || Boolean.TRUE.equals(Reflect.bool(r, "isRemoved", "mRemoved"));
            if (!Eligibility.parkWake(Eligibility.locked(barState), enabled && surfaceEnabled(),
                    v.isAttachedToWindow(), reusable && sameWakeWindow(v), reusable,
                    leaving, sleeping, wakeParked)) return false;
            if (wakeParked) return true;
            try {
                compBridge.parkForWake();
                wakeParked = true;
                if (veilRamp != null) { veilRamp.cancel(); veilRamp = null; }
                if (settlePosted) { v.removeCallbacks(settle); settlePosted = false; }
                Probe.log("KG_WAKE_MATERIAL", "state=park uptime=" + android.os.SystemClock.uptimeMillis() + " viewId=" + Integer.toHexString(System.identityHashCode(v)));
                return true;
            } catch (ReflectiveOperationException | RuntimeException e) {
                Probe.error("KG_WAKE_PARK_FAILED", e);
                return false;
            }
        }
        void resumeWake(View v) {
            if (!wakeParked || !displayOn(v) || !v.isShown()) return;
            int currentGeneration = surfaceGeneration(viewRoot(v));
            if (!sameWakeWindow(v) || (wakeSurfaceGeneration >= 0 && currentGeneration >= 0
                    && wakeSurfaceGeneration != currentGeneration)
                    || !eligible() || !parkWake(v, false)) {
                release(); return;
            }
            try {
                float fade = 1f;
                for (Object p = v; p instanceof View; p = ((View) p).getParent())
                    fade *= ((View) p).getAlpha();
                compBridge.resumeFromWake(stacked ? 0f : fade);
                wakeParked = false;
                sampleP3Mode("wakeResume");
                refreshLens();
                Probe.log("KG_WAKE_MATERIAL", "state=resume uptime=" + android.os.SystemClock.uptimeMillis() + " viewId=" + Integer.toHexString(System.identityHashCode(v)));
                wakeFrames = 0;
            } catch (ReflectiveOperationException | RuntimeException e) {
                Probe.error("KG_WAKE_RESUME_FAILED", e);
                release();
            }
        }
        /**
         * Pre-draws since the last wake resume, for KG_WAKE_FRAME (-1: none pending). The first
         * frames after the display turns on are where the reported flash sits; the trace records,
         * per frame, the fade the region took and the material the glass drew with, in uptime ms,
         * the clock of the compositor's SF_LIFT_USE lines (debug.oulg.trace=1 at SurfaceFlinger's
         * start). Bounded to WAKE_FRAME_TRACE frames per resume.
         */
        int wakeFrames = -1;
        static final int WAKE_FRAME_TRACE = 12;
        /** Releases a material held over a detach unless the card came back first (CardExit.detach). */
        final Runnable heldRelease = this::releaseHeld;
        /** The current exit, for EXIT_END: frames drawn, and when the content and the region went. */
        int exitFrames;
        long exitContentOff = -1, exitRegionOff = -1;
        String lastExitTrace;
        /** The kind and source a leaving card's material was last held against (MATERIAL_HELD once per change). */
        String heldFor;
        void exitBegin(long now, String signal) {
            if (!exit.begin(now)) return;
            if (wakeParked) release(false);
            exitFrames = 0; exitContentOff = -1; exitRegionOff = -1; lastExitTrace = null;
            View v = background.get(), r = row.get();
            Probe.log("EXIT_BEGIN", "viewId=" + (v == null ? "null" : Integer.toHexString(System.identityHashCode(v)))
                    + " rowId=" + (r == null ? "null" : Integer.toHexString(System.identityHashCode(r)))
                    // The key names the app: only in the opt-in trace (physical-test.md: no keys by default).
                    + (Probe.trace ? " key=" + notificationKey(r) : "")
                    + " signal=" + signal + " headsUp=" + (r == null ? null : Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp"))
                    + " pinned=" + (r == null ? null : Reflect.bool(r, "isPinned", "mIsPinned"))
                    + " animatingAway=" + (r == null ? null : Reflect.bool(r, "isHeadsUpAnimatingAway", "mHeadsUpAnimatingAway"))
                    + " glass=" + (glass == null ? "none" : glassKind + "/" + glassSource) + " shadeExpanded=" + shadeExpanded + " barState=" + barState);
            invalidate();
        }
        void exitEnd(long now, String why) {
            long took = exit.since(now);
            if (!exit.end()) return;
            View v = background.get();
            Probe.log("EXIT_END", "viewId=" + (v == null ? "null" : Integer.toHexString(System.identityHashCode(v))) + " reason=" + why
                    + " durationMs=" + took + " frames=" + exitFrames + " contentOffMs=" + exitContentOff + " regionOffMs=" + exitRegionOff
                    + " glass=" + (glass != null) + " shown=" + (v != null && v.isShown()));
            invalidate();
        }
        /** The deferred release of a material held over a detach (posted by onViewDetachedFromWindow). */
        void releaseHeld() {
            View v = background.get();
            if (!exit.deferredRelease(v != null && v.isAttachedToWindow())) return;
            release();
            // The shelf keeps its swapped text through release(); a detached shelf gives it back.
            if (pill) setForeground(false);
        }
        /**
         * The exit's own alpha for this card now: the alpha of the row's shown content views and the
         * appear fraction, whichever the firmware has (CardExit.exitAlpha). Read only while leaving.
         */
        float exitAlpha(View r) {
            float content = Float.NaN;
            for (String name : EXIT_CONTENT) {
                Object c = Reflect.read(r, name);
                if (c instanceof View && ((View) c).getVisibility() == View.VISIBLE)
                    content = Float.isNaN(content) ? ((View) c).getAlpha() : Math.max(content, ((View) c).getAlpha());
            }
            Object f = Reflect.read(r, "mAppearAnimationFraction");
            float fraction = f instanceof Float ? (Float) f : Float.NaN;
            if (!exitSignalLogged) {
                exitSignalLogged = true;
                Probe.log("EXIT_SIGNAL", "content=" + !Float.isNaN(content) + " fraction=" + (f instanceof Float) + " row=" + r.getClass().getName());
            }
            return CardExit.exitAlpha(content, fraction);
        }
        /**
         * R4 (debug.oulg.trace only): one SHADE_FADE_FRAME per change while an unlocked-shade card's
         * region is anything but whole and still, at most FADE_TRACE_MAX lines per transition (reset once
         * it is whole again). Row, content (exit) and ancestor alpha, what the region shows (mode, alpha,
         * radius, profile, the departure), the Java glass's alpha and the surface. Requested state, before
         * the compositor: not a measure of what was presented.
         */
        void fadeTrace(View v, View r, float ancestors, float exit, float shown, boolean continuous, float departure, float fade) {
            boolean quiet = fade >= 0.999f && shown >= 0.999f && !compBridge.departHeld();
            if (quiet) { fadeTraceLines = 0; lastFadeTrace = null; return; }
            if (fadeTraceLines >= FADE_TRACE_MAX) return;
            String line = "rowA=" + (r == null ? "na" : fmt(r.getAlpha())) + " a=" + fmt(ancestors)
                    + " exit=" + (Float.isNaN(exit) ? "na" : fmt(exit)) + " shown=" + fmt(shown)
                    + " mode=" + (continuous ? "continuous" : "cut") + " departure=" + fmt(departure)
                    + " regionA=" + compBridge.drawable.getAlpha() + " " + compBridge.shadeRefractState()
                    + " " + compBridge.regionState()
                    + " javaA=" + (glass != null ? glass.getAlpha() : -1)
                    + " isShown=" + v.isShown() + " panel=" + io.github.igorcv88.oneuiliquidglass.glass.ShadePanelState.SHADE.describe();
            if (line.equals(lastFadeTrace)) return;
            lastFadeTrace = line;
            fadeTraceLines++;
            Probe.log("SHADE_FADE_FRAME", "viewId=" + Integer.toHexString(System.identityHashCode(v)) + " n=" + fadeTraceLines + " " + line);
        }
        private static final int FADE_TRACE_MAX = 48;
        private int fadeTraceLines;
        private String lastFadeTrace;
        /** Per-frame state of a leaving card (debug.oulg.trace only), logged when it changes. */
        void exitTrace(View v, View r, float ancestors, float exitAlpha, String region) {
            if (!Probe.trace) return;
            Object f = Reflect.read(r, "mAppearAnimationFraction");
            String line = "dt=" + exit.since(android.os.SystemClock.uptimeMillis()) + " a=" + fmt(ancestors) + " exit=" + fmt(exitAlpha)
                    + " fraction=" + (f instanceof Float ? fmt((Float) f) : "na") + " rowTy=" + Math.round(r.getTranslationY())
                    + " rowTx=" + Math.round(r.getTranslationX()) + " shown=" + v.isShown()
                    + " headsUp=" + Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp")
                    + " animatingAway=" + Reflect.bool(r, "isHeadsUpAnimatingAway", "mHeadsUpAnimatingAway")
                    + " glass=" + (glass == null ? "none" : String.valueOf(glassKind)) + " region=" + region;
            if (line.equals(lastExitTrace)) return;
            lastExitTrace = line;
            Probe.log("EXIT_FRAME", "viewId=" + Integer.toHexString(System.identityHashCode(v)) + " " + line);
        }
        State(View background, View row) {
            this.background = new WeakReference<>(background); this.row = new WeakReference<>(row);
            pill = rowClass == null || !rowClass.isInstance(row);
        }
        void invalidate() { View v = background.get(); if (v != null) v.invalidate(); }
        /**
         * The unlocked fade cut of this card: shadefadecut, or hufadecut for a heads-up when set
         * (>= 0). The row is read only when the opt-in is set, so the default path is unchanged.
         */
        /**
         * R5g: this card's row alpha as the frame draws it (product of the ancestors' alpha), when it
         * steers the panel's exit dim: a shown refracting card of the unlocked shade with a continuous
         * fade, not scaled into a stack, not leaving (removal) and not swiped sideways (dismissal).
         * NaN otherwise. Read from the views themselves, so its value is this frame's whichever
         * pre-draw runs first (the panel's or the card's).
         */
        float exitRowAlpha(long now) {
            View v = background.get(), sr = row.get();
            if (v == null || sr == null || pill || compBridge == null || !compBridge.continuousFade()
                    || !v.isAttachedToWindow() || !v.isShown()) return Float.NaN;
            Integer fbar = cardBar();
            if (fbar == null || fbar != Eligibility.BAR_SHADE) return Float.NaN;
            if (groupChild(sr) && (Math.abs(sr.getScaleX() - 1f) > 0.005f || Math.abs(sr.getScaleY() - 1f) > 0.005f)) return Float.NaN;
            if (exit.leaving(now) || Math.abs(sr.getTranslationX()) >= 1f) return Float.NaN;
            float a = 1f;
            for (Object p = v; p instanceof View; p = ((View) p).getParent()) a *= ((View) p).getAlpha();
            return a;
        }
        float fadeCut(Tuning t) {
            return CardExit.fadeCut(t.shadeFadeCut, t.huFadeCut, t.huFadeCut >= 0f && isHeadsUp());
        }
        boolean isHeadsUp() {
            View r = row.get();
            return r != null && Boolean.TRUE.equals(Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp"));
        }
        /** Bound to the heads-up lifecycle, never called from draw() or onPreDraw(). */
        void sampleP3Mode(String phase) {
            View v = background.get();
            if (glass == null || v == null) return;
            boolean p3Enabled = p3Enabled(pill);
            int mode = colorModeFor(v, pill, true);
            if (p3Enabled && Eligibility.locked(barState) && mode < 0) refreshLockedP3(phase, false);
            applyP3Mode(mode, phase, p3Enabled);
        }
        void applyHdrEdge(float ratio) {
            if (glass != null && glass.setHdrEdgeRatio(MaterialResolver.hdrRatio(cardBar(), pill, ratio))) invalidate();
        }
        /**
         * The lock screen takes the shared premultiplied program in every colour mode, decided by
         * the surface alone, so a wake that switches the display 7 -> 9 changes nothing drawn.
         */
        boolean applySurfaceRoute() {
            if (glass == null) return false;
            boolean keyguard = MaterialResolver.surface(cardBar(), pill, isHeadsUp(), shadeExpanded)
                    == MaterialResolver.Surface.KEYGUARD;
            if (keyguard) glass.setMeasuredUnder(null);
            boolean changed = glass.setKeyguardSurface(keyguard);
            if (changed) invalidate();
            return changed;
        }
        void applyP3Mode(int mode, String phase, boolean p3Enabled) {
            if (glass == null) return;
            applySurfaceRoute();
            boolean compat = MaterialResolver.p3Compat(cardBar(), pill, p3Enabled, mode);
            // composeGlass draws this drawable by hand: the background View is its callback but
            // not a verified host, so invalidateSelf() is dropped. Re-record the owner in place
            // (R5 6.1: the edge of a visible pop-up never followed a 7 -> 9 switch).
            boolean changed = glass.setP3EdgeCompatibility(compat);
            if (changed) invalidate();
            View hdrHost = background.get();
            float displayRatio = currentHdrRatio(hdrHost == null ? null : hdrHost.getDisplay());
            applyHdrEdge(displayRatio);
            if ("headsUpSettled".equals(phase) || p3LastMode != mode
                    || p3LastCompat == null || p3LastCompat != compat) {
                View v = background.get();
                // One resolved route per change: the surface x chroma matrix read on the device.
                float ratio = MaterialResolver.hdrRatio(cardBar(), pill, displayRatio);
                MaterialResolver.Edge route = glass.edgeRouteForLog();
                Probe.log("MATERIAL_ROUTE", "phase=" + phase
                        + " surface=" + MaterialResolver.surface(cardBar(), pill, isHeadsUp(), shadeExpanded)
                        + " chroma=" + MaterialResolver.chroma(mode, ratio)
                        + " edge=" + route + " blend=" + route.blendName()
                        + " composition=" + route.composition + " barState=" + barState);
                Probe.log("P3_EDGE_ROUTE", "surface=HU phase=" + phase + " viewId="
                        + (v == null ? "null" : Integer.toHexString(System.identityHashCode(v)))
                        + " mode=" + mode + " compat=" + compat + " applied=" + glass.p3EdgeCompatibility()
                        + " invalidated=" + changed + " enabled=" + p3Enabled
                        + " headsUp=" + isHeadsUp() + " barState=" + barState);
            }
            p3LastMode = mode;
            p3LastCompat = compat;
        }
        /** One delayed reconciliation for a display-mode switch during the pop-up entrance. */
        void scheduleP3Settle() {
            if (p3SettlePosted || android.os.SystemClock.uptimeMillis() - p3LastSettleAt < 350) return;
            p3SettlePosted = true;
            main.postDelayed(p3Settle, P3_SETTLE_MS);
        }
        @Override public void onViewAttachedToWindow(View view) {
            long started = Perf.start(Perf.ATTACH);
            try { attached(view); } finally { Perf.end(Perf.ATTACH, started); }
        }
        private void attached(View view) {
            if (observer != null) return;
            if (exit.held()) {
                main.removeCallbacks(heldRelease);
                // Back in the window its material was built for (the stack re-adding a leaving row
                // as a transient view): the glass and its region carry on. Another window: the
                // region belongs to the old one, released now and built again on the next draw.
                Object then = glassWindow == null ? null : glassWindow.get(), now = view.getWindowToken();
                boolean keep = exit.attach(then != null && then == now);
                Perf.count(keep ? Perf.MATERIAL_KEPT : Perf.MATERIAL_REBUILT);
                Probe.log("MATERIAL_REATTACH", "viewId=" + Integer.toHexString(System.identityHashCode(view)) + " kept=" + keep
                        + (keep ? "" : " reason=" + (glass == null ? "noGlass" : then == null ? "noWindowThen" : now == null ? "noWindowNow" : "otherWindow"))
                        + " leaving=" + exit.leaving(android.os.SystemClock.uptimeMillis()) + " glass=" + (glass != null));
                if (!keep) release();
            }
            if (!blurEnvironmentReported) { blurEnvironmentReported = true; Probe.blurEnvironment(view.getContext()); }
            resolveConfig(view.getContext());
            observer = view.getViewTreeObserver(); observer.addOnPreDrawListener(this);
            try {
                wm = view.getContext().getSystemService(WindowManager.class);
                if (wm != null) {
                    blurEnabled = wm.isCrossWindowBlurEnabled();
                    blurListener = supported -> {
                        blurEnabled = supported;
                        // Every card has a listener: log once per change, not once per card.
                        if (lastCapability == null || lastCapability != supported) {
                            lastCapability = supported;
                            Probe.log("BLUR_CAPABILITY_CHANGED", "enabled=" + supported);
                        }
                        if (!supported && glassKind == Backdrop.Kind.COMPOSITOR && compBridge == null) release();
                        invalidate();
                    };
                    wm.addCrossWindowBlurEnabledListener(view.getContext().getMainExecutor(), blurListener);
                }
            } catch (RuntimeException e) { Probe.error("BLUR_LISTENER_FAILED", e); }
            Probe.hierarchy(view);
            event("ATTACH");
        }
        @Override public void onViewDetachedFromWindow(View view) {
            long started = Perf.start(Perf.DETACH);
            try { detached(view); } finally { Perf.end(Perf.DETACH, started); }
        }
        private void detached(View view) {
            if (wakeParked) release(false); // never lease a sleeping region across a detach
            // A row leaving the stack is removed and, in the same message, added back as a transient
            // view for its disappear animation. Released here, its glass came back a frame later
            // and its region two frames later at full alpha (the flash, device log 27/10): the
            // material is held until this message is done, and released then unless re-attached.
            if (exit.detach(glass != null)) { main.removeCallbacks(heldRelease); main.post(heldRelease); }
            else {
                release();
                // The shelf keeps its swapped text through release(); a detached shelf gives it back.
                if (pill) setForeground(false);
            }
            // The view is leaving this window; release its icon lease, not every time its glass
            // changes backing drawable. A reattached row will be rebound on its next event.
            notificationIcons.restore();
            if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
            observer = null;
            if (wm != null && blurListener != null) {
                try { wm.removeCrossWindowBlurEnabledListener(blurListener); }
                catch (RuntimeException e) { Probe.error("BLUR_LISTENER_REMOVE_FAILED", e); }
            }
            wm = null; blurListener = null; lastEligible = null;
            Probe.view("DETACH", view);
        }
        @Override public boolean onPreDraw() {
            long started = Perf.start(Perf.PREDRAW);
            try {
                View v = background.get(); if (v == null) return true;
                // Glass off (the app's switch): a card with nothing of the module's left on it (no
                // glass, no swapped text, no native blur owed, no held material) skips the per-frame
                // reflection, eligibility and tone work. The first pre-draw after a detach or a
                // config change runs in full (lastEligible), and turning the glass on invalidates
                // every card (resolveConfig), which then takes the full path again.
                if (minimal()) return true;
                if (wakeParked) {
                    if (!parkWake(v, false)) release();
                    else if (!displayOn(v)) return true;
                    else resumeWake(v);
                }
                if (glass != null && Eligibility.locked(barState) && !displayOn(v)
                        && parkWake(v, displaySleeping(v))) return true;
                // A row scaled into the stack under a collapsed group: its blur region reaches the
                // compositor at a fractional, elliptical size that drops the corner tag (white behind
                // groups over a white app). Such rows carry no region; the glass draws the sliver.
                View sr = row.get();
                // The shade scales every top-level row while it closes, and the lock screen the row under
                // the finger: suspending those turned their region off and on (Eligibility.suspendScaled).
                Integer sbar = cardBar();
                boolean stacked = !pill && sr != null
                        && Eligibility.suspendScaled(groupChild(sr), sbar, sr.getScaleX(), sr.getScaleY());
                // A child coming out from under its group's card on the lock screen: its lens grows with what
                // is out of it. Suspended until the bar changed, it had none for the whole drag and then all
                // of it in one frame (28/12/2026 recording).
                float exposure = 1f;
                if (compBridge != null && !pill && sr != null && sbar != null && sbar == Eligibility.BAR_KEYGUARD
                        && groupChild(sr) && lockLensOrdered()) {
                    exposure = childExposure(sr);
                    if (exposure > 0f) stacked = false;
                    if (exposure > 0f && exposure < 1f) BlurRegionOrder.setActive(true);
                }
                if (stacked != this.stacked) {
                    this.stacked = stacked;
                    Probe.log("ROW_STACKED", "viewId=" + Integer.toHexString(System.identityHashCode(v)) + " stacked=" + stacked);
                    if (semBridge != null) semBridge.setSuspended(stacked);
                }
                if (compBridge != null || semBridge != null) {
                    // Ancestor alpha (a pull up from the lockscreen, or one that closes the shade)
                    // fades the drawn glass but not the compositor's blur region, which stayed
                    // behind as a ghost of the card. Ancestor scale (the stack shrinks as the shade
                    // closes) makes the region's size and radius fractional.
                    float a = 1f, sx = 1f, sy = 1f;
                    for (Object p = v; p instanceof View; p = ((View) p).getParent()) {
                        View pv = (View) p; a *= pv.getAlpha(); sx *= pv.getScaleX(); sy *= pv.getScaleY();
                    }
                    // A leaving card (CardExit) fades its content and folds its outline, not its view
                    // alpha: its region takes the exit's own alpha too, or it stayed whole and slid
                    // away as an empty frosted card (the ghost of a removal, device log 27/10).
                    long now = android.os.SystemClock.uptimeMillis();
                    boolean leaving = exit.leaving(now) && sr != null;
                    float exitAlpha = leaving ? exitAlpha(sr) : 1f;
                    float shown = CardExit.shown(a, leaving, exitAlpha);
                    // In the unlocked shade a partly transparent region turned whiter, not fainter (a
                    // white pill as the card faded): there it is whole or gone (shadefadecut).
                    Integer fbar = cardBar();
                    float cut = fbar != null && fbar == Eligibility.BAR_SHADE ? fadeCut(Tuning.get()) : 0f;
                    // R4: a refracting card's region fades with the card, and through the panel's departure.
                    boolean continuous = fbar != null && fbar == Eligibility.BAR_SHADE && compBridge != null && compBridge.continuousFade();
                    float departure = compBridge != null ? compBridge.regionDeparture() : 1f;
                    float fade = CardExit.regionFade(shown, cut, continuous, departure) * exposure;
                    // R5e (ShadeExitDim): a closing card's region goes at exactly 0 with its content, and the
                    // rows' visibility (not a sideways dismissal, not a removal) steers the panel's exit dim.
                    if (continuous) {
                        fade = io.github.igorcv88.oneuiliquidglass.glass.ShadeExitDim.regionFade(fade);
                    }
                    // The Samsung region does not take its drawable's alpha: a leaving card's is
                    // whole or gone even where the shade has no cut.
                    float semCut = CardExit.samsungCut(cut, leaving);
                    // The tag cannot survive a scaled region; with the finger nearly still the scale
                    // wobbled between 1 and 0.999 and the tag switched every frame. Once the card
                    // scales or fades it stays untagged until it has been still for SETTLE_MS.
                    // R18: on the lock screen just after the display turns on, Samsung fades the cards
                    // in. Their region keeps its size, so the refraction tag stays: untagging made the
                    // blurred body show first and the edge/refraction 300 ms after the fade (R17c).
                    boolean uniformBounce = Math.abs(sx - sy) <= 0.005f
                            && Math.min(sx, sy) >= 0.85f && Math.max(sx, sy) <= 1.15f;
                    boolean keepBounceTag = compBridge != null && compBridge.scaleStableTag() && uniformBounce;
                    boolean scaledMotion = (Math.abs(sx - 1f) > 0.001f || Math.abs(sy - 1f) > 0.001f) && !keepBounceTag;
                    boolean fadeMotion = a < 0.999f && !keepBounceTag;
                    if (Eligibility.untagMotion(scaledMotion, fadeMotion,
                            Eligibility.locked(barState), now - displayOnAt < Eligibility.WAKE_FADE_MS)) {
                        lastMotion = now;
                        // One pending redraw, moved forward when it fires (settled): a remove and a
                        // post on the main queue for every moving card on every frame cost more.
                        if (!settlePosted) { settlePosted = true; v.postDelayed(settle, SETTLE_MS + 20); }
                    }
                    boolean untag = now - lastMotion < SETTLE_MS;
                    if (compBridge != null) {
                        // Before setScaled: a lock screen lens card keeps its tag through the wake zoom
                        // by riding on a radius that fits the scaled rectangle (BackgroundBlurBridge).
                        try { if (compBridge.setAncestorScale(Math.min(sx, sy))) v.invalidate(); }
                        catch (ReflectiveOperationException e) { Probe.error("BLUR_TAG_CAP_FAILED", e); }
                        try { compBridge.setScaled(untag); }
                        catch (ReflectiveOperationException e) { Probe.error("BLUR_DRAWABLE_SCALE_FAILED", e); }
                        if (compBridge.setRegionFade(stacked ? 0f : fade)) v.invalidate();
                        if (continuous) exitMilestone(v, shown, stacked ? 0f : fade);
                    }
                    if (semBridge != null) {
                        try { semBridge.setScaled(untag); }
                        catch (ReflectiveOperationException e) { Probe.error("SEM_BLUR_SCALE_FAILED", e); }
                        semBridge.setFadeCut(semCut > 0f && shown < semCut);
                        // Posted, the region would leave a frame after the content crossed the cut;
                        // pre-draw runs before this frame's draw, so a leaving card's goes now.
                        if (leaving) semBridge.flush();
                        if (semBridge.setRegionFade(semCut > 0f ? 1f : shown)) v.invalidate();
                    }
                    if (Probe.trace && wakeFrames >= 0 && wakeFrames < WAKE_FRAME_TRACE && compBridge != null) {
                        Probe.log("KG_WAKE_FRAME", "viewId=" + Integer.toHexString(System.identityHashCode(v))
                                + " frame=" + wakeFrames + " uptime=" + now + " sinceOn=" + (now - displayOnAt)
                                + " sx=" + fmt3(sx) + " sy=" + fmt3(sy)
                                + " a=" + fmt(a) + " fade=" + fmt(stacked ? 0f : fade) + " untag=" + untag
                                + " stacked=" + stacked + " ty=" + (sr != null ? Math.round(sr.getTranslationY()) : -1)
                                + " " + compBridge.regionState()
                                + (glass != null ? " " + glass.materialState() : " glass=null"));
                    }
                    if (wakeFrames >= 0 && ++wakeFrames >= WAKE_FRAME_TRACE) wakeFrames = -1;
                    if (Probe.trace && compBridge != null && fbar != null && fbar == Eligibility.BAR_SHADE)
                        fadeTrace(v, sr, a, leaving ? exitAlpha : Float.NaN, shown, continuous, departure, stacked ? 0f : fade);
                    if (leaving) {
                        exitFrames++;
                        long dt = exit.since(now);
                        if (exitAlpha <= 0.01f && exitContentOff < 0) exitContentOff = dt;
                        boolean regionOff = compBridge != null ? stacked || fade <= 0.004f : semBridge.regionOff();
                        if (regionOff && exitRegionOff < 0) exitRegionOff = dt;
                        exitTrace(v, sr, a, exitAlpha, compBridge != null ? "drawable@" + fmt(stacked ? 0f : fade) : "samsung:" + semBridge.regionState());
                    }
                }
                if (Probe.trace) {
                    Object nd = null;
                    try { nd = backgroundField != null ? backgroundField.get(v) : null; } catch (IllegalAccessException ignored) { }
                    String line = FrameTrace.describe(v, sr, nd instanceof Drawable ? (Drawable) nd : null)
                            + " glass=" + (glass != null) + " suspended=" + stacked
                            + " path=" + (compBridge != null ? "drawable" : semBridge != null ? "samsung" : "-")
                            + " tag=" + (compBridge != null ? compBridge.tagSent : semBridge != null ? semBridge.tagSent : -1)
                            + " scaled=" + (compBridge != null ? compBridge.scaled() : semBridge != null && semBridge.scaled())
                            + (compBridge != null ? " drawableA=" + compBridge.drawable.getAlpha() : "");
                    if (!line.equals(lastTrace)) { lastTrace = line; FrameTrace.log("ROW_FRAME", v, line); }
                }
                boolean eligible = eligible();
                // Only a card that draws glass this frame takes a veil or swapped text: with the module
                // disabled, or a card going back to its native background (ineligible, failed), its
                // text is left as SystemUI drew it.
                View r = row.get();
                Boolean headsUp = r == null ? null : Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp");
                // Counted before the tone, so a new arrival's first frame is measured, not the last one's tone.
                if (Boolean.TRUE.equals(headsUp) && !Boolean.TRUE.equals(toneHeadsUp)) popupArrival++;
                toneHeadsUp = headsUp;
                if (!pill) {
                    if (Eligibility.textTone(enabled, glass != null, glass != null && glass.failed(), eligible)) safeTone(v);
                    else if (Tuning.get().orphanDraw && surfaceEnabled() && feature("tonemap") && enabled && Boolean.TRUE.equals(shadeExpanded) && shadeScene != null && toneOpen != shadeOpens
                            && cardBar() != null && cardBar() == Eligibility.BAR_SHADE) {
                        // A row with no card of its own (a minimised group's) takes the scene's tone at
                        // its own first draw: orphanTone only reaches rows shown when the capture
                        // lands, and these appeared later and stayed white until its 300 ms pass.
                        boolean swap = Tuning.get().textSwap && shadeSwap();
                        setForeground(swap);
                        if (swap) orphans.add(this); else orphans.remove(this);
                    }
                    // A row drawn inside its group's glass (orphanTone) keeps the scene's tone: this
                    // restore undid it at the next traversal, and round 43's walk from the group too.
                    else setForeground(feature("tonemap") && surfaceEnabled() && orphans.contains(this) && enabled && Boolean.TRUE.equals(shadeExpanded) && shadeScene != null
                            && shadeSwap());
                } else shelfTone();
                String reason = reason();
                if (headsUp != null && !headsUp.equals(lastHeadsUp)) {
                    lastHeadsUp = headsUp;
                    Probe.log("HEADSUP", "viewId=" + Integer.toHexString(System.identityHashCode(v)) + " headsUp=" + headsUp
                            + " pinned=" + Reflect.bool(r, "isPinned", "mIsPinned") + " shown=" + v.isShown()
                            + " nativeBlur=" + Reflect.bool(v, "isBlurEnabled", "mBlurEnabled"));
                }
                String surface = Eligibility.surface(headsUp, r == null ? null : Reflect.bool(r, "isOnKeyguard", "mOnKeyguard"), shadeExpanded);
                // Compared field by field: a concatenated key was a new string per card per frame.
                if (!surface.equals(lastSurface) || !java.util.Objects.equals(reason, lastReason)) {
                    lastSurface = surface; lastReason = reason;
                    Probe.log("DECISION", "viewId=" + Integer.toHexString(System.identityHashCode(v)) + " surface=" + surface
                            + (reason == null ? " glass=true backdrop=" + kind() : " glass=false reason=" + reason));
                }
                if (tuningGeneration != Tuning.generation) {
                    // A debug.oulg.* knob changed: redraw so the material (and Samsung blur) rebuilds now.
                    tuningGeneration = Tuning.generation; v.invalidate();
                }
                if (glassKind == Backdrop.Kind.SAMPLED || (glass != null && glass.hasLens())) {
                    // Slide and stack animations move the row through RenderNode properties without
                    // re-recording; the sampled backdrop must follow the screen position every frame.
                    v.getLocationOnScreen(location);
                    if (location[0] != lastLocation[0] || location[1] != lastLocation[1]) {
                        lastLocation[0] = location[0]; lastLocation[1] = location[1]; v.invalidate();
                    }
                }
                if (lastEligible == null || lastEligible != eligible) {
                    lastEligible = eligible;
                    event("ELIGIBILITY");
                    if (!eligible && !parkWake(v, displaySleeping(v))) release();
                    invalidate();
                }
                if (width != v.getWidth() || height != v.getHeight()) {
                    width = v.getWidth(); height = v.getHeight(); Probe.view("GEOMETRY", v);
                }
            } catch (RuntimeException | LinkageError e) { failed = true; release(); Probe.error("PREDRAW_FAILED", e); }
            finally { Perf.end(Perf.PREDRAW, started); }
            return true;
        }
        /** Whether this card is in the disabled state with nothing to restore (see onPreDraw). */
        boolean minimal() {
            return !enabled && !Probe.trace && glass == null && !swapped && !nativePending && !exit.held()
                    && veilRamp == null && Boolean.FALSE.equals(lastEligible);
        }
        private boolean lockFlag(String name) {
            return io.github.igorcv88.oneuiliquidglass.config.ConfigClient.flag(
                    "surface." + MaterialResolver.configKey(MaterialResolver.Surface.KEYGUARD) + name);
        }
        /** This card stays the lock screen's while the shade is pulled or open over it (LockedShadeTone.holdsLock). */
        boolean holdsLock() {
            return !pill && shadeOverLock() && lockLensOrdered();
        }
        /** The lock screen's compositor lens is on for this row and its regions can be put in order. */
        private boolean lockLensOrdered() {
            Tuning t = Tuning.get();
            return LockedShadeTone.holdsLock(true, false, mediaRow(row.get()), lockFlag(".enabled"),
                    lockFlag(".feature.lens.enabled"), t.live,
                    t.sfRefract && t.sfOptics > 0 && BlurRegionOrder.installed());
        }
        /** The bar this card's material is resolved for (HeadsUpHooks.surfaceBar, or the lock screen's while held). */
        Integer cardBar() { return LockedShadeTone.heldBar(holdsLock(), surfaceBar()); }
        /** The row's keyguard flag as this card's material reads it. */
        Boolean rowKeyguard(View r) {
            return LockedShadeTone.heldRow(holdsLock(), Reflect.bool(r, "isOnKeyguard", "mOnKeyguard"), shadeOverLock());
        }
        String configSurface() { return MaterialResolver.configKey(backdropSurface()); }
        boolean surfaceEnabled() { return io.github.igorcv88.oneuiliquidglass.config.ConfigClient.flag("surface." + configSurface() + ".enabled"); }
        boolean feature(String name) { return io.github.igorcv88.oneuiliquidglass.config.ConfigClient.flag("surface." + configSurface() + ".feature." + name + ".enabled"); }
        boolean eligible() {
            View v = background.get(), r = row.get();
            if (v == null || r == null || failed || !drawHook || !v.isShown() || v.getWidth() <= 0 || v.getHeight() <= 0) return false;
            if (pill && !pillSurface()) return false;
            return Eligibility.glass(enabled && surfaceEnabled(), v.isAttachedToWindow(), v.isHardwareAccelerated());
        }
        /** Diagnostic mirror of eligible() plus the compositor capability checked in material(). */
        String reason() {
            View v = background.get(), r = row.get();
            if (v == null || r == null) return "collected";
            if (failed) return "failed";
            if (!drawHook) return "drawHook=false";
            if (!v.isShown()) return "hidden";
            if (v.getWidth() <= 0 || v.getHeight() <= 0) return "empty";
            if (pill && !pillSurface()) return "pill=off";
            String policy = Eligibility.reason(enabled, v.isAttachedToWindow(), v.isHardwareAccelerated());
            if (policy != null) return policy;
            return kind() != null ? null : "blur=unavailable";
        }
        Backdrop.Kind kind() {
            Backdrop.Kind k = Backdrop.choose(blurEnabled, samsungBlur, sharedBackdrop(), sampledRow());
            return k == Backdrop.Kind.SAMSUNG && drawablePath() && !drawableFailed && !drawableUnavailable ? Backdrop.Kind.COMPOSITOR : k;
        }
        /**
         * Lockscreen cards (and the shade over the lockscreen) take their blur from a
         * BackgroundBlurDrawable drawn with the glass, whatever cross-window blur reports (always
         * false on One UI 9, where Samsung's own blur still works). The Samsung blur installed on
         * the view covered the view's bounds, not the card's, and lagged it by a frame.
         */
        boolean drawablePath() {
            Tuning t = Tuning.get();
            // LSPosed-only: one path on every surface. A heads-up on the Samsung path got its region
            // a traversal late (applied after the draw that requested it) and swapped material when
            // it turned into a shade card.
            if (t.live) return true;
            Integer sb = cardBar();
            if (t.kgBlurPath == 1 && t.sfRefract && sb != null
                    && (sb == Eligibility.BAR_KEYGUARD || sb == Eligibility.BAR_SHADE_LOCKED)) return true;
            if (huDrawablePath()) return true;
            // Expanded shade, unlocked: the Samsung region ignored the card's fade (a ghost of every
            // card on a pull up); the drawable's region takes it. Heads-up cards keep the Samsung path.
            View r = row.get();
            return t.shadeBlurPath == 1 && r != null && Eligibility.shadeDrawable(sb, shadeExpanded,
                    Boolean.TRUE.equals(Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp")), shadeOverLock());
        }
        /**
         * Opt-in (debug.oulg.hublurpath=1): an unlocked heads-up with the compositor lens takes its
         * blur from a BackgroundBlurDrawable drawn with the glass, whose region alpha this module
         * sets (255 at rest), instead of the Samsung blur installed on the view, whose region does
         * not follow its drawable's alpha. The tag profile (0) and the radius (semradiuslens) are
         * those of the Samsung path, so a comparison isolates the route.
         */
        boolean huDrawablePath() {
            Tuning t = Tuning.get();
            if (t.huBlurPath != 1 || !t.sfRefract || t.live || barState == null || barState != Eligibility.BAR_SHADE) return false;
            View r = row.get();
            return r != null && Boolean.TRUE.equals(Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp"));
        }
        /**
         * Rows whose background can be sampled and refracted, never in LSPosed-only mode (so with
         * debug.oulg.backdrop=hybrid, liveblur=0, capture or grid, and without sfrefract):
         * lockscreen rows refract the still wallpaper (redrawn on the GPU every
         * frame, no lag), heads-up rows a captured rim band. The app behind a heads-up lives in
         * another process and can only be captured periodically, which visibly lags behind motion.
         */
        boolean sampledRow() {
            View r = row.get(), v = background.get();
            if (r == null || v == null || sharedBackdrop() || !feature("lens")) return false;
            String mode = Tuning.get().backdrop;
            if (mode.equals("off") || !GlassDrawable.refractionAvailable()) return false;
            // The compositor refracts these cards itself: keep the live Samsung blur, no capture.
            // LSPosed-only: a capture lands frames late, so the rim lagged motion behind the card.
            if (Tuning.get().sfRefract || Tuning.get().live) return false;
            Boolean keyguard = rowKeyguard(r);
            if (!Eligibility.captureSurface(Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp"), keyguard, shadeExpanded)) return false;
            switch (mode) {
                case "grid": return true;
                case "capture": return CaptureHub.available();
                default:
                    // Lockscreen: the still wallpaper, else a slow capture (the keyguard barely moves).
                    if (Boolean.TRUE.equals(keyguard)) return WallpaperBackdrop.available(v.getContext()) || CaptureHub.available();
                    // Heads-up: live compositor body plus a captured lens band; needs both halves.
                    return samsungBlur && !hybridFailed && CaptureHub.available() && SemBlurBridge.supports(Reflect.read(v, "mCornerRadii"));
            }
        }
        /**
         * The shelf takes glass only as the lockscreen's overflow pill, through the drawable path
         * (its region follows the pill's fade like the cards'); in the shade it keeps SystemUI's own.
         */
        boolean pillSurface() {
            Tuning t = Tuning.get();
            return t.pillGlass && barState != null && barState == Eligibility.BAR_KEYGUARD && drawablePath() && !drawableFailed && !drawableUnavailable;
        }
        boolean onKeyguard() { View r = row.get(); return r != null && Boolean.TRUE.equals(Reflect.bool(r, "isOnKeyguard", "mOnKeyguard")); }
        /** Which sampled source this row wants now; a change replaces the material. */
        String sampledSource(View v) {
            String mode = Tuning.get().backdrop;
            if (mode.equals("grid")) return "grid";
            if (mode.equals("capture")) return onKeyguard() ? "capture-keyguard" : "capture";
            if (onKeyguard()) return WallpaperBackdrop.available(v.getContext()) ? "wallpaper" : "capture-keyguard";
            return "hybrid";
        }
        Backdrop sampledBackdrop(View v, String source) throws ReflectiveOperationException {
            switch (source) {
                case "grid": return new GridBackdrop(v);
                case "wallpaper": return new WallpaperBackdrop(v);
                case "capture-keyguard": return new CaptureBackdrop(v, true);
                case "hybrid":
                    try { return new HybridBackdrop(v); }
                    catch (ReflectiveOperationException | RuntimeException e) {
                        // Never fall back to a full-surface capture here: that is the lagging body
                        // the hybrid exists to avoid. Plain compositor blur, and no hybrid again.
                        hybridFailed = true;
                        Probe.error("HYBRID_FAILED", e);
                        return SemBlurBridge.create(v);
                    }
                default: return new CaptureBackdrop(v, false);
            }
        }
        void event(String event) {
            long started = Perf.start(Perf.EVENT);
            try { onEvent(event); } finally { Perf.end(Perf.EVENT, started); }
        }
        private void onEvent(String event) {
            View v = background.get(), r = row.get(); if (v == null || r == null) return;
            if (swapped && "onNotificationUpdated".equals(event)) foregroundRebound = true;
            // Pre-resolve when SystemUI inflates/binds the row, usually while the shade is still
            // closed. In particular, do not wait for the first visible glass pre-draw to start
            // the PackageManager lookup and bitmap work on the worker thread.
            if (enabled && !pill) syncNotificationIcons();
            if ("setHeadsUp".equals(event) && !isHeadsUp()) {
                if (p3SettlePosted) { main.removeCallbacks(p3Settle); p3SettlePosted = false; }
                p3LastSettleAt = 0;
                if (visibleP3Popup() == null) stopP3PopupWatch();
            }
            if (enabled && !pill && P3EdgeSelection.popupRefreshEvent(event, isHeadsUp(),
                    !Boolean.TRUE.equals(shadeExpanded), barState != null && barState == Eligibility.BAR_SHADE)) {
                if (glass != null) sampleP3Mode("headsUp:" + event);
                scheduleP3Settle();
                startP3PopupWatch();
            }
            // A leaving card's region is driven by its exit (onPreDraw): applying the last blur
            // again on startAppearAnimation re-set a region about to be cut.
            if (glass != null && !wakeParked && !exit.leaving(android.os.SystemClock.uptimeMillis())) glass.reassertBackdropIfLost();
            // Glass off: nothing to repair or report per event; the lifecycle stays in the opt-in trace.
            if (!enabled && !Probe.trace) return;
            Probe.view("ROW_EVENT", v);
            Probe.log("LIFECYCLE", "callback=" + event + " rowId=" + Integer.toHexString(System.identityHashCode(r))
                    + " headsUp=" + Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp") + " keyguard=" + Reflect.read(r, "mOnKeyguard")
                    + " pinned=" + Reflect.bool(r, "isPinned", "mIsPinned") + " animatingAway=" + Reflect.bool(r, "isHeadsUpAnimatingAway", "mHeadsUpAnimatingAway")
                    + " nativeBlur=" + Reflect.bool(v, "isBlurEnabled", "mBlurEnabled")
                    + " tint=" + Reflect.read(v, "mTintColor") + " radii=" + java.util.Arrays.toString(shape())
                    + " shadeExpanded=" + shadeExpanded + " crossBlur=" + blurEnabled);
            // Once per process: each report builds a blur drawable from the window, and it ran on
            // every attach (46 times in one 35 s log, 27/10).
            if (v.isAttachedToWindow() && !reportedCapability) {
                reportedCapability = true;
                try {
                    BackgroundBlurBridge bridge = BackgroundBlurBridge.create(v);
                    Probe.log("BLUR_FACTORY", "available=true drawable=" + bridge.drawable.getClass().getName()); bridge.release();
                } catch (ReflectiveOperationException | RuntimeException e) { Probe.error("BLUR_FACTORY_FAILED", e); }
            }
        }
        float[] shape() {
            View v = background.get(); Object shape = Reflect.read(v, "mCornerRadii");
            if (shape instanceof float[] && ((float[]) shape).length == 8) {
                float[] radii = (float[]) shape;
                for (int i = 0; i < 8; i++) lastRadii[i] = Float.isFinite(radii[i]) ? Math.max(0, radii[i]) : 0;
            }
            return lastRadii;
        }
        GlassDrawable material(Drawable original) throws ReflectiveOperationException {
            View v = background.get();
            Backdrop.Kind kind = kind();
            if (v != null && wakeParked) {
                resumeWake(v);
                if (wakeParked) {
                    if (parkWake(v, displaySleeping(v))) return fallback("hidden");
                    release();
                }
            }
            if (v == null || !eligible() || kind == null) {
                if (v == null || !parkWake(v, displaySleeping(v))) release();
                return fallback(v == null ? "collected" : kind == null ? "noBackdrop" : reason());
            }
            boolean pressed = false;
            for (int state : original.getState()) if (state == android.R.attr.state_pressed) pressed = true;
            if (glass != null && glass.failed()) { failed = true; release(); return fallback("glassFailed"); }
            String source = kind == Backdrop.Kind.SAMPLED ? sampledSource(v) : null;
            if (glass != null && (glassKind != kind || glass.stale() || !java.util.Objects.equals(source, glassSource))) {
                // A leaving card keeps the material it leaves with: the heads-up flag or the shade
                // state changing under its disappear animation rebuilt it (a new region, a frame
                // late, on a card about to go).
                if (CardExit.keepMaterial(exit.leaving(android.os.SystemClock.uptimeMillis()), true, glass.stale())) {
                    if (!(kind + "|" + source).equals(heldFor)) {
                        heldFor = kind + "|" + source;
                        Probe.log("MATERIAL_HELD", "viewId=" + Integer.toHexString(System.identityHashCode(v)) + " reason=leaving from="
                                + glassKind + "/" + glassSource + " to=" + kind + "/" + source);
                    }
                    kind = glassKind; source = glassSource;
                } else release();
            }
            if (!CornerGeometry.supported(Reflect.read(v, "mCornerRadii"))) {
                // Not sticky: a shape seen mid-animation must not leave the row native for its lifetime.
                release(); return fallback("geometry");
            }
            if (kind == Backdrop.Kind.SAMSUNG && !SemBlurBridge.supports(Reflect.read(v, "mCornerRadii"))) {
                // Corner order is only known for top/bottom-symmetric shapes; others stay native this frame.
                release(); return fallback("corners");
            }
            if (glass == null) {
                nativePending = false;
                Backdrop backdrop;
                if (kind == Backdrop.Kind.COMPOSITOR && drawablePath()) {
                    try {
                        backdrop = compBridge = BackgroundBlurBridge.create(v, true);
                        if (huDrawablePath()) compBridge.useLensRadius();
                    }
                    catch (ReflectiveOperationException | RuntimeException e) {
                        // The drawable path is the default on every surface in LSPosed-only mode and
                        // was never exercised on the pop-up: if it cannot be built, this card keeps
                        // the Samsung blur for its lifetime (never per frame, which would flash). A
                        // missing factory or setter holds for the whole process.
                        if (e instanceof ReflectiveOperationException) drawableUnavailable = true;
                        drawableFailed = true;
                        Probe.error("BLUR_DRAWABLE_FALLBACK", e);
                        if (pill || !samsungBlur || !SemBlurBridge.supports(Reflect.read(v, "mCornerRadii"))) {
                            release(); return fallback("drawableFailed");
                        }
                        kind = Backdrop.Kind.SAMSUNG;
                        backdrop = semBridge = SemBlurBridge.create(v);
                    }
                } else {
                    backdrop = kind == Backdrop.Kind.SHARED ? new SharedBackdrop()
                            : kind == Backdrop.Kind.SAMPLED ? sampledBackdrop(v, source)
                            : kind == Backdrop.Kind.SAMSUNG ? (semBridge = SemBlurBridge.create(v))
                            : BackgroundBlurBridge.create(v);
                }
                if (compBridge != null) { SemBlurBridge.clearNative(v); compBridge.setInvalidator(this::invalidate); }
                if (compBridge != null && pill) compBridge.setPill(true);
                // A new bridge takes the veil measured for this opening; a pop-up its native look or
                // measurement now, so its first frame is not drawn with the plain tint.
                pushToneVeil();
                if (compBridge != null && !pill) safeTone(v);
                if (semBridge != null) semBridge.setSuspended(stacked);
                glass = new GlassDrawable(backdrop, v.getResources().getDisplayMetrics().density, spec);
                // composeGlass draws it by hand: its invalidateSelf() never reaches this View.
                glass.setBodyInvalidator(() -> { View b = background.get(); if (b != null) b.postInvalidateOnAnimation(); });
                // Heads-up cards can appear while the shade is closed, so an opening-only probe
                // is insufficient. A new card samples the live compositor mode exactly once.
                boolean p3Enabled = p3Enabled(pill);
                int p3Mode = colorModeFor(v, pill, false);
                if (p3Enabled && Eligibility.locked(barState) && p3Mode < 0)
                    refreshLockedP3("cardCreate", true);
                boolean p3Compat = MaterialResolver.p3Compat(cardBar(), pill, p3Enabled, p3Mode);
                applyP3Mode(p3Mode, "cardCreate", p3Enabled);
                glassWindow = new WeakReference<>(v.getWindowToken());
                Object root = compBridge == null ? null : viewRoot(v);
                wakeRoot = new WeakReference<>(root);
                wakeSurfaceGeneration = surfaceGeneration(root);
                heldFor = null;
                glass.setLightStyle(lightStyle, Tuning.get().lightEdge);
                glass.setSharedDarkFrost(darkNativeFrost);
                if (kind == Backdrop.Kind.SHARED) glass.setSharedVeil(measuredVeil, false);
                glass.setOutline(outline());
                inherited = true;
                glassKind = kind;
                glassSource = source;
                glass.setCallback(v);
                if (isHeadsUp()) startP3PopupWatch();
                Probe.log("GLASS_APPLIED", "viewId=" + Integer.toHexString(System.identityHashCode(v)) + " source=" + backdrop.name()
                        + " optics=" + (kind == Backdrop.Kind.SAMPLED ? "refraction" : "edge_shader")
                        + " edgeMode=" + MaterialResolver.edge(Tuning.get().edgePremulMode, p3Compat).mode
                        + " leaving=" + exit.leaving(android.os.SystemClock.uptimeMillis()));
                // Route changes are logged by applyP3Mode, including drawable reuse.
                materialReported = false;
                Probe.painters(row.get());
            }
            boolean dark = (v.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            int fill = kind == Backdrop.Kind.SHARED ? (dark ? spec.shadeDarkFill : spec.shadeLightFill) : (dark ? spec.darkFill : spec.lightFill);
            glass.setLockFill(dark ? spec.darkFill : spec.lightFill);
            boolean live = Tuning.get().live && compBridge != null;
            // Pop-ups in the dark theme: the region colour and the black fill of the look approved on
            // 24/10 (livedarkalpha, livedarkfill); light glass keeps no fill. Lockscreen cards keep the
            // look approved before round 39 (liveDarkColor, no fill): applied there too, the darker
            // body and the doubled contour brought the second arc back (device screenshot, 25/10).
            boolean popup = popupSurface();
            // Lockscreen cards (dark theme) take the pop-up's scheme with their own values: a
            // clearer, darker body and a brighter outer line (kgdarkalpha, kgdarkfill, kgrim), with
            // the corner glint lowered (kgglint): at glint 1 the brighter rim of round 39 showed the
            // second arc again. The user found them milky next to the wallpaper (25/10).
            boolean lock = !popup && !pill && lensSurface();
            Tuning tn = Tuning.get();
            glass.setNotificationLineGain(NotificationEdgeLineGain.select(!pill, popup, lock,
                    tn.popupLineGain, tn.lockscreenLineGain, tn.shadeLineGain));
            glass.setNotificationLineBase(NotificationEdgeLineGain.selectBase(!pill, popup, lock,
                    tn.popupLineBase, tn.lockscreenLineBase, tn.shadeLineBase));
            // The player keeps its approved contour.
            glass.setCardContour(!pill && !mediaRow(row.get()));
            pushBodyLift();
            if (live && dark) fill = popup && !lightStyle ? tn.liveDarkFill << 24 : lock ? tn.kgDarkFill << 24 : 0;
            int tone = live && dark ? (popup ? (tn.liveDarkAlpha << 24 | 0xffffff) : lock ? (tn.kgDarkAlpha << 24 | 0xffffff)
                    : io.github.igorcv88.oneuiliquidglass.glass.MaterialMath.shadeDarkOpacity(spec.liveShadeDarkColor, tn.shadeDarkGlass))
                    : glass.hybrid() || kind == Backdrop.Kind.SAMSUNG || compBridge != null ? (dark ? spec.samsungDarkColor : spec.samsungLightColor)
                    : kind == Backdrop.Kind.SAMPLED ? (dark ? spec.captureDarkTint : spec.captureLightTint)
                    : dark ? spec.darkBlurColor : spec.lightBlurColor;
            // Unlocked shade with the refractive material: no black fill of the card's own. 4 % black
            // darkened every backdrop, needed or not (28/12/2026 captures).
            boolean shadeGlass = kind != Backdrop.Kind.SHARED && !popup && !lock && !pill && tn.shadeRefract && tn.sfShadeRefract
                    && !mediaRow(row.get());
            if (shadeGlass && dark) fill = 0;
            glass.setEdgeEnabled(feature("edge"));
            glass.setPressed(pressed);
            refreshLens();
            // Shade cards tagged for profile 2 (sfrefract + shadetone 1) diffuse in the compositor; so
            // does a card the shade refraction tagged while the compositor draws its rim (optics 29),
            // read after refreshLens() so the admission it just decided is the one used.
            boolean cardRefracting = compBridge != null ? compBridge.shadeRefracting()
                    : semBridge != null && semBridge.shadeRefracting();
            // Its region replaces the panel's colour: the panel's need dim goes on over it, unchanged.
            // A card that does not refract already shows the dimmed panel.
            if (shadeGlass && cardRefracting && needDimCards > 0) fill = needDimCards << 24;
            glass.setEdgeDiffusion(NotificationEdgeLineGain.selectDiffusion(!pill, popup, lock,
                    NotificationEdgeLineGain.compositorShadeLight(tn.sfRefract, tn.shadeTone, tn.sfShadeRim, cardRefracting),
                    tn.shadeDiffuse), tn.shadeDiffReach);
            // What the region actually shows for a veil of 0: the bridges replace the alpha when
            // debug.oulg.semalpha is set, and the ramp must start or end on that colour.
            int semAlpha = Tuning.get().semAlpha;
            nativeTint = semAlpha >= 0 && (compBridge != null || semBridge != null) ? (tone & 0x00ffffff) | (semAlpha << 24) : tone;
            // Unlike compositor blur regions, SharedBackdrop is drawn directly in the row.
            // Its native resting alpha is Theme Park-dependent, so only a verified exit fade
            // may attenuate the glass independently of the Android View alpha.
            boolean shadeLeaving = kind == Backdrop.Kind.SHARED && exit.leaving(android.os.SystemClock.uptimeMillis());
            View shadeRow = row.get();
            float shadeExitAlpha = shadeLeaving ? (shadeRow == null ? 0f : exitAlpha(shadeRow)) : Float.NaN;
            glass.configure(original, shape(), fill, tone, shadeExitAlpha);
            if (kind == Backdrop.Kind.SHARED && Probe.trace) {
                String signal = original.getAlpha() + ":" + glass.getAlpha() + ":" + shadeLeaving;
                if (!signal.equals(lastSharedAlpha)) {
                    lastSharedAlpha = signal;
                    Probe.log("SHADE_SHARED_ALPHA", "native=" + original.getAlpha()
                            + " glass=" + glass.getAlpha() + " leaving=" + shadeLeaving);
                }
            }
            if (live) {
                glass.setGlint(!feature("glint") ? 0f : popup ? tn.liveGlint : lock ? tn.kgGlint : !lensSurface() ? tn.shadeGlint : 1f);
                glass.setRimGain(popup ? tn.liveRim : lock ? tn.kgRim : 1f);
                updateLens(v); liveState(v, fill);
            }
            if (lastFallback != null) { lastFallback = null; Probe.log("NATIVE_FALLBACK", "viewId=" + Integer.toHexString(System.identityHashCode(v)) + " reason=none"); }
            if (pill && !pillReported) {
                pillReported = true;
                View sh = row.get();
                Probe.log("PILL_GLASS", "bg=" + v.getClass().getName() + " shelf=" + (sh == null ? "null" : sh.getClass().getName())
                        + " size=" + v.getWidth() + "x" + v.getHeight() + " radii=" + java.util.Arrays.toString(shape())
                        + " nativeAlpha=" + original.getAlpha() + " native=" + original.getClass().getName() + " blur=" + Tuning.get().pillBlur);
            }
            if (!materialReported) {
                materialReported = true;
                Probe.material(v, row.get(), original, String.valueOf(kind), fill, tone);
            }
            return glass;
        }
        /** The native background draws this frame; logged when the reason changes. */
        GlassDrawable fallback(String why) {
            why = String.valueOf(why);
            if (!why.equals("hidden")) restorePendingNative();
            if (!why.equals(lastFallback)) {
                lastFallback = why;
                View v = background.get(), r = row.get();
                Probe.log("NATIVE_FALLBACK", "viewId=" + (v == null ? "null" : Integer.toHexString(System.identityHashCode(v))) + " reason=" + why
                        + " headsUp=" + (r == null ? null : Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp")) + " shadeExpanded=" + shadeExpanded
                        + " radii=" + java.util.Arrays.toString(shape()));
            }
            return null;
        }
        /** See {@link Eligibility#sharedBackdrop}. */
        boolean sharedBackdrop() {
            View r = row.get();
            if (r == null || Tuning.get().shadeBlur && feature("per_card_blur")) return false;
            return Eligibility.sharedBackdrop(shadeExpanded,
                    rowKeyguard(r), cardBar());
        }
        /** Whether the card is a pop-up or lockscreen card (lens surface) rather than a shade card. */
        /** This card's backdrop surface, the one owner of its per-surface parameters (MaterialResolver). */
        MaterialResolver.Surface backdropSurface() {
            View r = row.get();
            return MaterialResolver.backdropSurface(cardBar(), pill, shadeExpanded,
                    r == null ? null : rowKeyguard(r));
        }
        boolean lensSurface() {
            MaterialResolver.Surface s = backdropSurface();
            return s == MaterialResolver.Surface.POPUP || s == MaterialResolver.Surface.KEYGUARD;
        }
        /** A pop-up over an app: a lens surface outside the lockscreen. */
        boolean popupSurface() { return backdropSurface() == MaterialResolver.Surface.POPUP; }
        /**
         * A pop-up over an app (not the shade, not the lockscreen) in LSPosed-only mode carries the
         * gated lens band (debug.oulg.livelens); every other surface, or a band whose capture became
         * unavailable, does not.
         */
        void updateLens(View v) {
            View r = row.get();
            Boolean keyguard = r == null ? null : rowKeyguard(r);
            Boolean headsUp = r == null ? null : Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp");
            boolean want = feature("lens") && Tuning.get().liveLens && !pill && !Boolean.TRUE.equals(keyguard)
                    && barState != null && barState == Eligibility.BAR_SHADE
                    && Eligibility.captureSurface(headsUp, keyguard, shadeExpanded)
                    && CaptureHub.available() && GlassDrawable.lensAvailable() && !glass.lensUnavailable();
            if (want == glass.hasLens()) return;
            // Frames are requested only while the band could show (BackdropMotion.wantsFrames): no
            // capture during motion or without a verified signal.
            int[] xy = new int[2];
            android.graphics.Rect card = new android.graphics.Rect();
            if (want) glass.setLens(new CaptureBackdrop(v, false, () -> {
                v.getLocationOnScreen(xy);
                card.set(xy[0], xy[1], xy[0] + v.getWidth(), xy[1] + v.getHeight());
                Tuning t = Tuning.get();
                return BackdropMotion.wantsFrames(card, android.os.SystemClock.uptimeMillis(), t.lensSettle, t.lensDirectional()) ? t.rimHz : 0;
            }));
            else glass.dropLens();
            Probe.log("LENS_BAND", "viewId=" + Integer.toHexString(System.identityHashCode(v)) + " on=" + glass.hasLens()
                    + " signal=" + BackdropMotion.active());
        }
        /** Last LIVE_STATE line of this card; logged again only when the material it describes changes. */
        String lastLiveState;
        /** Theme Park-dependent native alpha vs the shade's effective shared-glass alpha. */
        String lastSharedAlpha;
        /** Keyguard-to-shade routing changes, without per-frame logging. */
        String lastLockedShadeRoute;
        /** Transition-only trace of the experimental Java optical owner on KG rows. */
        Boolean lastKgSharedEdge;
        /**
         * What an LSPosed-only card asks the compositor for: the surface, the radius and colour sent to
         * the blur region, the fill, the cross-window capability (false on One UI 9 even when the blur
         * renders). Fades are left out: they change every frame of an animation. It says what was requested, not what reached the screen.
         */
        void liveState(View v, int fill) {
            int px = compBridge.requestedPx(), tint = compBridge.requestedTint();
            String surface = pill ? "pill" : lensSurface() ? (barState != null && barState != Eligibility.BAR_SHADE ? "lockscreen" : "popup") : "shade";
            String line = "surface=" + surface + " radius=" + px + " tint=" + Integer.toHexString(tint) + " fill=" + Integer.toHexString(fill)
                    + " veil=" + Integer.toHexString(measuredVeil) + " crossBlur=" + blurEnabled + " lens=" + (glass != null && glass.hasLens());
            if (line.equals(lastLiveState)) return;
            lastLiveState = line;
            Tuning t = Tuning.get();
            Probe.log("LIVE_STATE", "viewId=" + Integer.toHexString(System.identityHashCode(v)) + " " + line
                    + " live=" + t.live + " liveradius=" + t.liveRadius + " liveshaderadius=" + t.liveShadeRadius + " liveoptics=" + t.liveOptics);
        }
        void refreshLens() {
            View r = row.get();
            Boolean keyguard = rowKeyguard(r);
            Integer sb = cardBar();
            // The pill is plain light glass: no lens, no compositor material.
            // Round 11: over the lock screen with the shade open, the unlocked shade's (surfaceBar).
            boolean kgSurface = !pill && Eligibility.keyguardOptics(sb,
                    Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp"), shadeExpanded);
            boolean lens = feature("lens") && !pill && Eligibility.lens(sb, shadeExpanded, keyguard);
            boolean pull = !pill && !lens && shadeOverLock() && lockFlag(".feature.lens.enabled");
            boolean held = holdsLock();
            if (held) BlurRegionOrder.setActive(true);
            if (barState != null && (barState == Eligibility.BAR_KEYGUARD || barState == Eligibility.BAR_SHADE_LOCKED)) {
                String route = "bar=" + barState + " surfaceBar=" + sb + " expanded=" + shadeExpanded + " rowKeyguard=" + keyguard
                        + " lens=" + lens + " lockOptics=" + kgSurface + " held=" + held + " shared=" + sharedBackdrop();
                if (!route.equals(lastLockedShadeRoute)) {
                    lastLockedShadeRoute = route;
                    Probe.log("SHADE_LOCKED_ROUTE", "viewId=" + Integer.toHexString(r == null ? 0 : System.identityHashCode(r)) + " " + route);
                }
            }
            // The edge shader steps back only for a card the compositor demonstrably lights: profile
            // 1 requested, a tag that survives every program (radius and shape), and confirmed SF
            // optics. kgsharedoptics is the opt-in exception: the Java edge stays like Now Bar's.
            if (glass != null) {
                applySurfaceRoute();
                float[] radii = shape();
                boolean tagged = SemBlurBridge.tagProfile(lens, kgSurface) == 1 && SemBlurBridge.reliableTag(radii[0])
                        && (compBridge != null || (semBridge != null && semBridge.tagsShape(radii)));
                Tuning tuning = Tuning.get();
                boolean compositorOwns = Eligibility.compositorOwnsEdge(tagged, tuning.sfOptics >= 9,
                        kgSurface, lens, tuning.kgSharedOptics);
                glass.setCompositorLit(compositorOwns);
                if (kgSurface && (lastKgSharedEdge == null || lastKgSharedEdge != tuning.kgSharedOptics)) {
                    lastKgSharedEdge = tuning.kgSharedOptics;
                    Probe.log("KG_EDGE_OWNER", "javaExperiment=" + tuning.kgSharedOptics
                            + " tagged=" + tagged + " lens=" + lens
                            + " compositorOwns=" + compositorOwns);
                }
            }
            // Unlocked-shade refraction (debug.oulg.shaderefract) is limited to the expanded shade of an
            // unlocked device: the raw bar state, not surfaceBar(), which also reports the shade for the
            // expanded locked shade (round 11), a protected surface; heads-up cards are lens cards.
            boolean unlockedShade = !pill && barState != null && barState == Eligibility.BAR_SHADE
                    && Boolean.TRUE.equals(shadeExpanded) && !Boolean.TRUE.equals(Reflect.bool(r, "isHeadsUpState", "mIsHeadsUp"));
            if (compBridge != null) {
                try {
                    compBridge.setUnlockedShade(unlockedShade);
                    compBridge.setLockedPull(pull, panelFullRadius());
                    compBridge.setLockHeld(held);
                    compBridge.setOptics(kgSurface, lens);
                }
                catch (ReflectiveOperationException | RuntimeException e) { Probe.error("BLUR_DRAWABLE_LENS_FAILED", e); }
                return;
            }
            if (semBridge == null) return;
            try { semBridge.setUnlockedShade(unlockedShade); semBridge.setOptics(kgSurface, lens); }
            catch (ReflectiveOperationException | RuntimeException e) { Probe.error("SEM_BLUR_LENS_FAILED", e); }
        }
        void release() {
            View v = background.get();
            release(v == null || v.isShown());
        }
        /**
         * restore=false (the card is being hidden) clears the blur instead of handing SystemUI's own
         * back: the compositor keeps a blur region for a frame or two after its view stops drawing,
         * and the native radius-180 blur would show on the card for those frames. The native blur
         * is handed back later if the card is shown without glass.
         */
        void release(boolean restore) {
            clearPlate();
            wakeParked = false; wakeRoot = null; wakeSurfaceGeneration = -1;
            if (p3SettlePosted) { main.removeCallbacks(p3Settle); p3SettlePosted = false; }
            p3LastMode = -1;
            p3LastCompat = null;
            // Every path to the native background (hidden, ineligible, failed draw or compose)
            // passes here: the text gets its own colours back in the same frame. A ramp still running
            // must not apply its pending swap to a card that is going native.
            boolean restoringInk = foregroundTimeline != null && foregroundTimeline.active() && !swapped;
            foregroundTimeline = null;
            animateSwap = false;
            pendingSwap = null; pendingLightStyle = null;
            if (veilRamp != null) { veilRamp.cancel(); veilRamp = null; }
            // The shelf's text follows the shade's scene, not its glass: in the shade its native
            // background is drawn through material() -> release() on every frame, and restoring
            // here undid shelfTone() each redraw. shelfTone() restores it when the shade closes.
            if (!pill) {
                setForeground(false);
                if (restoringInk && !liveCardTones.containsKey(row.get()))
                    Foreground.apply(row.get(), false, ShadeTone.lightText(), swappedViews);
            }
            if (glass == null) return;
            // The blur guard also blocked calls aimed at the row while this material was managed.
            boolean compositor = glassKind == Backdrop.Kind.SAMSUNG || glass.hybrid() || compBridge != null;
            boolean drawable = compBridge != null;
            if (!restore && semBridge != null) semBridge.clearOnRelease();
            glass.release(); glass = null; glassKind = null; glassSource = null; semBridge = null; compBridge = null; glassWindow = null;
            if (visibleP3Popup() == null) stopP3PopupWatch();
            View released = background.get();
            Probe.log("GLASS_RELEASED", "native=" + restore + " viewId=" + (released == null ? "null" : Integer.toHexString(System.identityHashCode(released)))
                    + " leaving=" + exit.leaving(android.os.SystemClock.uptimeMillis()) + " attached=" + (released != null && released.isAttachedToWindow()));
            View r = row.get(), bg = background.get();
            if (restore && compositor && r != null) SemBlurBridge.restoreNative(r);
            // The Samsung blur was taken off the background itself for the drawable path.
            if (restore && drawable && bg != null) SemBlurBridge.restoreNative(bg);
            nativePending = compositor && !restore;
        }
        /** The native blur was cleared on a hidden release and is still owed if no glass comes back. */
        boolean nativePending;
        void restorePendingNative() {
            if (!nativePending) return;
            nativePending = false;
            View v = background.get(), r = row.get();
            if (v != null) SemBlurBridge.restoreNative(v);
            if (r != null) SemBlurBridge.restoreNative(r);
        }
    }
    /**
     * The native onDraw records into a throwaway RenderNode so it still computes the drawable's
     * bounds; the glass is then drawn on the real canvas with those bounds and the native clip.
     * The private background field is never written: on One UI 9 it is typed SeslRecoilDrawable.
     */
    private final class DrawHook extends XC_MethodHook {
        private boolean reported;
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            if (!(p.thisObject instanceof View) || backgroundField == null || !(p.args[0] instanceof Canvas)) return;
            View v = (View) p.thisObject;
            if (!reported) { reported = true; Probe.log("DRAW_HOOK_CALLED", "view=" + v.getClass().getName()); }
            if (!enabled) {
                // Glass off: no host walk or state for a card that never had glass; a card that has
                // glass or owes its native blur still goes through material(), which restores it.
                State known = registeredState(v);
                if (known == null || known.minimal()) return;
            }
            long started = Perf.start(Perf.DRAW_BEFORE);
            try {
                View row = findHost(v); if (row == null) return;
                State s = state(v, row);
                Object current = backgroundField.get(v); if (!(current instanceof Drawable)) return;
                s.frames++;
                GlassDrawable glass = s.material((Drawable) current);
                s.opticsTrace();
                if (glass == null) return;
                if (s.scratch == null) s.scratch = new android.graphics.RenderNode("oulg-native-bounds");
                Canvas scratch = s.scratch.beginRecording(Math.max(1, v.getWidth()), Math.max(1, v.getHeight()));
                p.setObjectExtra("oulgCanvas", p.args[0]);
                p.setObjectExtra("oulgGlass", glass);
                p.args[0] = scratch;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                State s = registeredState(v); if (s != null) { s.failed = true; s.release(); }
                Probe.error("DRAW_SWAP_FAILED", e);
            } finally { Perf.end(Perf.DRAW_BEFORE, started); }
        }
        @Override protected void afterHookedMethod(MethodHookParam p) {
            Object real = p.getObjectExtra("oulgCanvas");
            boolean replaced = real instanceof Canvas;
            if (replaced) {
                long started = Perf.start(Perf.DRAW_AFTER);
                try { composeGlass(p, (Canvas) real); } finally { Perf.end(Perf.DRAW_AFTER, started); }
            }
            if (!replaced && p.thisObject instanceof View) {
                View v = (View) p.thisObject;
                State s = registeredState(v);
                if (s != null && s.renderControl.changed("NATIVE"))
                    Probe.log("LIVE_RENDER_CONTROL", "mode=NATIVE " + LiveRenderProbe.view(v));
            }
            // ROW_FRAME describes the hierarchy, not which normal/dimmed sibling is drawn.
            // Report both the replaced and still-native paths, in actual draw order.
            if (Probe.trace && p.thisObject instanceof View) {
                Object result = p.getObjectExtra("oulgRendered");
                String render = result instanceof String ? (String) result : replaced ? "not-rendered" : "native";
                traceLayerDraw((View) p.thisObject, render, p.hasThrowable());
            }
        }
        private void composeGlass(MethodHookParam p, Canvas real) {
            View v = (View) p.thisObject;
            State s = registeredState(v);
            if (s != null && s.scratch != null) { s.scratch.endRecording(); s.scratch.discardDisplayList(); }
            p.args[0] = real;
            Canvas canvas = real;
            if (p.hasThrowable()) {
                if (s != null) { s.failed = true; s.release(); }
                Probe.error("NATIVE_DRAW_FAILED", p.getThrowable());
                try {
                    p.setResult(XposedBridge.invokeOriginalMethod(p.method, p.thisObject, p.args));
                    p.setObjectExtra("oulgRendered", "native-recovered");
                    Probe.log("NATIVE_DRAW_RECOVERED", "glassDisabled=true");
                } catch (ReflectiveOperationException | RuntimeException e) { Probe.error("NATIVE_DRAW_RECOVERY_FAILED", e); }
                return;
            }
            try {
                Drawable current = (Drawable) backgroundField.get(v);
                GlassDrawable glass = (GlassDrawable) p.getObjectExtra("oulgGlass");
                android.graphics.Rect bounds = current.getBounds();
                if (bounds.isEmpty()) { p.setObjectExtra("oulgRendered", "empty-bounds"); return; }
                int save = canvas.save();
                try {
                    clipLikeNative(v, canvas);
                    glass.setBounds(bounds);
                    glass.draw(canvas);
                    p.setObjectExtra("oulgRendered", "glass");
                    if (s != null) {
                        String path = String.valueOf(s.glassKind) + "/" + canvas.isHardwareAccelerated();
                        if (s.renderControl.changed(path))
                            Probe.log("LIVE_RENDER_CONTROL", "mode=GLASS path=" + s.glassKind
                                    + " hwCanvas=" + canvas.isHardwareAccelerated()
                                    + " bounds=" + bounds.width() + "x" + bounds.height()
                                    + " compBridge=" + (s.compBridge != null)
                                    + " semBridge=" + (s.semBridge != null)
                                    + " " + LiveRenderProbe.view(v));
                    }
                } finally { canvas.restoreToCount(save); }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                if (s != null) { s.failed = true; s.release(); }
                Probe.error("GLASS_COMPOSE_FAILED", e);
                // The real canvas received nothing this frame; redraw natively.
                v.invalidate();
            }
        }
    }
    /** AOSP NotificationBackgroundView clips to [clipTop, actualHeight - clipBottom] unless expanding. */
    private void clipLikeNative(View v, Canvas canvas) throws IllegalAccessException {
        if (clipTopField == null || clipBottomField == null || actualHeightField == null) return;
        if (expandRunningField != null && expandRunningField.getBoolean(v)) return;
        int top = clipTopField.getInt(v), bottom = actualHeightField.getInt(v) - clipBottomField.getInt(v);
        canvas.clipRect(0, top, v.getWidth(), Math.max(top, bottom));
    }
}


