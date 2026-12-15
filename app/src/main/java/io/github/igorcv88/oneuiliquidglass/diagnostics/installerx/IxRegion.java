package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import io.github.igorcv88.oneuiliquidglass.glass.BackgroundBlurBridge;
import io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;
import io.github.igorcv88.oneuiliquidglass.hooks.InstallerDialogGlass;
import java.util.ArrayList;
import java.util.List;

/**
 * EXPERIMENTAL, isolated and reversible (debug.oulg.ixregion=cycle, dialog windows only): proves on
 * pixels whether the compositor's optical shader runs for a region this process submits, which the
 * region's mere existence does not. On one Compose dialog it steps through, 3 s each:
 * <ol>
 * <li>native: nothing changed (reference);</li>
 * <li>veil: the container's own fill drawn at alpha 0x40 (what lets a region show at all);</li>
 * <li>body: veil + an untagged region, BODY_BLUR_PX with whole-pixel corners;</li>
 * <li>optic: body + the tagged edge region (EDGE_INPUT_PX, QS edge tag) of the native installer;</li>
 * <li>restored: regions released, fill back to native.</li>
 * </ol>
 * The body/optic difference along the rim is the shader's own contribution; the submitted regions are
 * logged by IX_BLUR_TX, the compositor's view by the script's SurfaceFlinger snapshots. No AGSL overlay
 * and no glaze are drawn, so the pixels are the compositor's alone.
 */
final class IxRegion {
    static final long PHASE_MS = 3000L;
    static final String[] PHASES = {"native", "veil", "body", "optic", "restored"};

    final IxWindows.Win win;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean collecting, started, finished;
    private IxTree tree;
    private Object drawNode, layoutNode, coordinator;
    private float radius = -1f;
    private int phase = -1;
    private BackgroundBlurBridge body, edge;
    private RegionDrawable drawable;
    private final Rect bounds = new Rect();

    IxRegion(IxWindows.Win win) { this.win = win; }

    boolean waiting() { return !started && !finished && !collecting; }

    /** Collects the fills of the window's next full frame to choose the container. */
    Collector collector() {
        collecting = true;
        return new Collector(win, this);
    }

    static final class Candidate {
        String op; Object node; float w, h, rx; int alpha, color;
    }

    static final class Collector {
        final IxWindows.Win window;
        final IxRegion region;
        final List<Candidate> candidates = new ArrayList<>();
        Collector(IxWindows.Win window, IxRegion region) { this.window = window; this.region = region; }

        void offer(String op, Object node, Object[] args, Paint paint, Canvas canvas) {
            if (candidates.size() >= 64) return;
            Candidate c = new Candidate();
            c.op = op; c.node = node; c.alpha = paint.getAlpha(); c.color = paint.getColor();
            if ((op.equals("drawRoundRect") || op.equals("drawRect")) && args.length >= 5 && args[0] instanceof Float) {
                c.w = (Float) args[2] - (Float) args[0];
                c.h = (Float) args[3] - (Float) args[1];
                c.rx = op.equals("drawRoundRect") && args[4] instanceof Float ? (Float) args[4] : 0f;
            } else if (op.equals("drawPath") && args[0] instanceof android.graphics.Path) {
                android.graphics.RectF r = new android.graphics.RectF();
                ((android.graphics.Path) args[0]).computeBounds(r, true);
                c.w = r.width(); c.h = r.height(); c.rx = -1f;
            } else return;
            candidates.add(c);
        }

        void done() { region.choose(candidates); }
    }

    /**
     * The container is the shallowest layout node whose own draw node fills its coordinator's whole
     * box with an opaque rounded shape. Structure first (depth, draw-node ownership, coordinator
     * size); the paint only has to be opaque. Every candidate is logged with the decision.
     */
    void choose(List<Candidate> candidates) {
        collecting = false;
        if (finished) return;
        Candidate best = null;
        IxTree bestTree = null;
        int bestDepth = Integer.MAX_VALUE;
        StringBuilder all = new StringBuilder();
        for (Candidate c : candidates) {
            Object owner;
            synchronized (IxTree.MOD_OWNER) { owner = IxTree.MOD_OWNER.get(c.node); }
            IxTree t = win.treeOf(owner);
            if (owner == null || t == null) continue;
            int[] info = t.bounds(owner);
            Object coord = t.abi.modCoordinator(c.node);
            int[] size = t.abi.size(coord);
            boolean fills = Math.abs(c.w - size[0]) <= 2f && Math.abs(c.h - size[1]) <= 2f;
            boolean rounded = c.rx != 0f;
            if (all.length() < 2400)
                all.append(' ').append(IxFormat.id(c.node)).append('/').append(IxFormat.id(owner)).append(":d")
                        .append(info == null ? -1 : info[4]).append(':').append(c.op).append(':').append(IxFormat.f(c.w))
                        .append('x').append(IxFormat.f(c.h)).append(":c").append(size[0]).append('x').append(size[1])
                        .append(":r").append(IxFormat.f(c.rx)).append(":a").append(c.alpha).append(":fills").append(fills ? 1 : 0);
            if (!fills || !rounded || c.alpha < 0xe0 || info == null) continue;
            if (info[4] < bestDepth) { bestDepth = info[4]; best = c; bestTree = t; }
        }
        if (best == null) {
            finished = true;
            IxLog.line("IX_REGION_TARGET", "w=" + win.id + " chosen=none candidates=" + candidates.size() + all);
            return;
        }
        tree = bestTree;
        drawNode = best.node;
        synchronized (IxTree.MOD_OWNER) { layoutNode = IxTree.MOD_OWNER.get(drawNode); }
        coordinator = tree.abi.modCoordinator(drawNode);
        radius = best.rx;
        IxLog.line("IX_REGION_TARGET", "w=" + win.id + " chosen=" + IxFormat.id(drawNode) + ":" + drawNode.getClass().getName()
                + " layoutNode=" + IxFormat.id(layoutNode) + " depth=" + bestDepth + " radius=" + IxFormat.f(radius)
                + " fill=" + Integer.toHexString(best.color) + " candidates=" + candidates.size() + all);
        started = true;
        handler.post(() -> step(0));
    }

    private void step(int next) {
        if (finished || win.removed) { release("window-gone"); return; }
        if (!IxGate.regionCycle() && next < PHASES.length - 1) { release("switched-off"); return; }
        phase = next;
        String name = PHASES[next];
        String detail = "";
        try {
            switch (name) {
                case "veil":
                    IxDraw.veilNode = drawNode;
                    tree.invalidateAll();
                    break;
                case "body":
                    ensureDrawable();
                    body = BackgroundBlurBridge.create(win.root);
                    float whole = (float) Math.floor(effectiveRadius());
                    body.update(InstallerDialogGlass.BODY_BLUR_PX, 0, fill(whole));
                    detail = " bodyPx=" + InstallerDialogGlass.BODY_BLUR_PX + " corners=" + IxFormat.f(whole);
                    win.root.invalidate();
                    break;
                case "optic":
                    float r = effectiveRadius();
                    float tag = QuickSettingsGlass.edgeTag(r);
                    if (tag < 0f) { detail = " tag=unavailable radius=" + IxFormat.f(r); break; }
                    edge = BackgroundBlurBridge.create(win.root);
                    edge.update(InstallerDialogGlass.EDGE_INPUT_PX, 0, fill(tag));
                    detail = " edgePx=" + InstallerDialogGlass.EDGE_INPUT_PX + " tag=" + IxFormat.f(tag);
                    win.root.invalidate();
                    break;
                case "restored":
                    release("cycle-complete");
                    return;
                default:
                    break;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            IxLog.error("IX_REGION_FAILED", e);
            IxLog.line("IX_REGION_PHASE", "w=" + win.id + " phase=" + name + " failed=" + e.getClass().getSimpleName()
                    + " experimental=1");
        }
        updateBounds();
        IxLog.line("IX_REGION_PHASE", "w=" + win.id + " phase=" + name + " index=" + next + " experimental=1"
                + " bounds=" + bounds.toShortString() + " radius=" + IxFormat.f(effectiveRadius()) + detail
                + " compositorReady=" + Tuning.quickToolsCompositorReady() + " uptime=" + SystemClock.uptimeMillis());
        handler.postDelayed(() -> { if (phase == next && !finished) IxWindows.shot(win, "region-" + name, true); }, PHASE_MS / 2);
        handler.postDelayed(() -> step(next + 1), PHASE_MS);
    }

    private static float[] fill(float r) {
        float[] a = new float[8];
        java.util.Arrays.fill(a, r);
        return a;
    }

    float effectiveRadius() {
        int w = bounds.width(), h = bounds.height();
        if (radius > 0f && w > 0 && h > 0) return QuickSettingsGlass.opticalRadius(radius, w, h);
        return radius;
    }

    private void ensureDrawable() {
        if (drawable != null) return;
        drawable = new RegionDrawable();
        updateBounds();
        win.root.getOverlay().add(drawable);
    }

    /** Called on every draw of the window while the stage runs: the region follows the container. */
    void onDraw() {
        if (!started || finished) return;
        Rect before = new Rect(bounds);
        updateBounds();
        if (drawable != null && !before.equals(bounds)) {
            drawable.setBounds(bounds);
            IxLog.line("IX_REGION_BOUNDS", "w=" + win.id + " phase=" + PHASES[Math.max(0, phase)] + " bounds=" + bounds.toShortString());
        }
    }

    private void updateBounds() {
        if (tree == null || layoutNode == null) return;
        int[] b = tree.coordinatorBounds(layoutNode, coordinator);
        if (b == null) return;
        bounds.set(b[0], b[1], b[0] + b[2], b[1] + b[3]);
        if (drawable != null) drawable.setBounds(bounds);
    }

    void release(String reason) {
        if (finished) return;
        finished = true;
        handler.removeCallbacksAndMessages(null);
        if (IxDraw.veilNode == drawNode) IxDraw.veilNode = null;
        if (drawable != null) { win.root.getOverlay().remove(drawable); drawable = null; }
        if (edge != null) { edge.release(); edge = null; }
        if (body != null) { body.release(); body = null; }
        if (tree != null) tree.invalidateAll();
        win.root.invalidate();
        IxLog.line("IX_REGION_PHASE", "w=" + win.id + " phase=restored reason=" + reason + " experimental=1 uptime="
                + SystemClock.uptimeMillis());
        if (!win.removed) handler.postDelayed(() -> IxWindows.shot(win, "region-restored", true), 600L);
    }

    private final class RegionDrawable extends Drawable {
        @Override public void draw(Canvas canvas) {
            if (finished || bounds.isEmpty()) return;
            try {
                if (body != null) body.draw(canvas, bounds);
                if (edge != null) edge.draw(canvas, bounds);
            } catch (RuntimeException e) {
                IxLog.error("IX_REGION_DRAW_FAILED", e);
                handler.post(() -> release("draw-failed"));
            }
        }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter colorFilter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

}
