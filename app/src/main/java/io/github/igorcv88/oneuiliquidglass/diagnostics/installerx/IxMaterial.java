package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.graphics.*;
import android.view.View;
import io.github.igorcv88.oneuiliquidglass.glass.BackgroundBlurBridge;
import io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;
import io.github.igorcv88.oneuiliquidglass.hooks.InstallerDialogGlass;
import io.github.igorcv88.oneuiliquidglass.hooks.QsCapsuleOptics;
import java.lang.reflect.Field;
import java.util.*;

/** Records the material in the same display list as the fill, before drawContent. */
final class IxMaterial {
    private final IxWindows.Win win;
    private final QsCapsuleOptics optics = new QsCapsuleOptics();
    private final RectF box = new RectF();
    private final Rect bounds = new Rect();
    private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Map<Class<?>, Optional<Field>> colors = new HashMap<>();
    private final float[] corners = new float[8];
    private BackgroundBlurBridge body, edge;
    private Object target, layout;
    private float sent = -1;
    /** The region blur sent with the dialog lens tag; -1 while the edge-region material is used. */
    private int sentBlur = -1;
    private int reports, owners, fills, buttons, lastWidth, lastHeight, covered;
    private final Set<Object> actionNodes = Collections.newSetFromMap(new WeakHashMap<>());
    private final Paint separator = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean started, failed, ready;
    private String phase = "optic";
    private IxLook look;
    private boolean dimmed;
    /** Foreground decision of this dialog (IxInk), from SystemUI's reading of the plate on screen. */
    int ink = IxInk.UNKNOWN;
    private boolean asked, glassed;
    private long askNonce;
    /** The composite reading (plate as shown, after the entry animation). */
    static final long COMPOSITE_AT = 1200;
    /** How long text is held while the early reading is on its way; then it shows native. */
    static final long HOLD_MS = 250;
    private long holdUntil;
    private boolean early;
    /** Luma of the app's own fill (the tint colour), -1 until the plate was drawn. */
    private float fillLuma = -1f;

    IxMaterial(IxWindows.Win win) { this.win = win; }

    // A packed Compose Color, alpha and a shape interface. Check the actual color at draw time.
    private Optional<Field> colorField(Class<?> c) {
        Field color = null;
        boolean alpha = false, shape = false;
        for (Field f : c.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            if (f.getType() == long.class && (color == null || f.getName().equals("color"))) color = f;
            if (f.getType() == float.class) alpha = true;
            if (f.getType().isInterface()) shape = true;
        }
        if (color == null || !alpha || !shape) return Optional.empty();
        color.setAccessible(true);
        return Optional.of(color);
    }

    void discover(IxTree tree) {
        // Once per host. Later lazy-list items use the same class hook and resolve their owner live.
        ArrayDeque<Object> q = new ArrayDeque<>();
        Object root = tree.root();
        if (root == null) return;
        q.add(root);
        for (int i = 0; !q.isEmpty() && i < 512; i++) {
            Object n = q.remove();
            for (Object m : tree.abi.modifiers(n)) {
                Class<?> c = m.getClass();
                if (colors.computeIfAbsent(c, this::colorField).isPresent()) {
                    IxDraw.watchDrawClass(c);
                    if (IxNames.current.is(c, IxProbe.BACKGROUND_NODE)) return;
                }
            }
            q.addAll(tree.abi.children(n));
        }
    }

    void start() {
        if (started) return;
        started = true;
        ready = Tuning.quickToolsCompositorReady();
        if (IxGate.validation) {
            String initial = IxGate.read(IxGate.REGION);
            if ("native".equals(initial)) phase = initial;
            win.root.post(poll);
        }
    }

    // Manual phase changes only. A stationary dialog otherwise has no reason to re-record.
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (win.removed || failed) return;
            String next = IxGate.read(IxGate.REGION);
            if (next != null && Arrays.asList("native","veil","body","edge","optic").contains(next)
                    && !next.equals(phase)) {
                phase = next;
                reports = 0;
                drop();
                // The native reference must not inherit the glass dim; the next glass fill lowers it again.
                if (dimmed && phase.equals("native")) { dimmed = false; win.restoreDim(); }
                if (layout != null || !win.trees.isEmpty()) {
                    boolean invalidated = IxComposeHost.invalidate(layout);
                    if (!invalidated) for (IxTree t : win.trees) invalidated |= t.invalidateAll();
                    if (!invalidated) IxLog.line("IX_INVALIDATE", "w=" + win.id + " fallback=view");
                    win.root.invalidate();
                }
                IxLog.line("IX_PHASE", "w=" + win.id + " phase=" + phase);
            }
            win.root.postDelayed(this, 250);
        }
    };

    // ------------------------------------------------------------------ Miuix sheet (IxSheet)

    /** The plate of this window is the Miuix sheet. */
    private boolean sheet;
    private int sheetFill, scrims, sheetSearches;
    private boolean sheetSeen;
    /** Actions the periodic check found recorded with their fill. */
    private int restored;
    /** The sheet's own dim at its strongest, for ix.dim = native. */
    private float scrimDim;
    /** Draw nodes of the sheet whose fill stays the app's: what they hold keeps its colours too. */
    private final Set<Object> kept = Collections.newSetFromMap(new WeakHashMap<>());
    private final Rect clip = new Rect();

    /** Draw nodes of the sheet's actions, whose fill is left out: {accent fill, enabled}. */
    private final java.util.Map<Object, boolean[]> engraved = new WeakHashMap<>();
    /** Their layout nodes, the only ones the sheet's separators divide. */
    private final Set<Object> engravedNodes = Collections.newSetFromMap(new WeakHashMap<>());
    /** Action-shaped surfaces last recorded with their fill, because a lower one was there. */
    private final Set<Object> plainNodes = Collections.newSetFromMap(new WeakHashMap<>());
    private float[] sheetLines = new float[0];

    /** The label colour of the action being drawn, or null when the draw is not in one. */
    Integer actionText(Iterable<Object> drawing, int argb) {
        if (engraved.isEmpty() || !sheet()) return null;
        for (Object n : drawing) {
            boolean[] s = engraved.get(n);
            if (s != null) return IxSheet.actionText(textInk(), sheetFill, argb, s[0], s[1]);
        }
        return null;
    }

    /** Whether this text is a badge's label: small and coloured, on the sheet. */
    boolean badge(Paint text) {
        // The app's accent can sit right at IxInk's neutral limit (48 on the device), hence half of it.
        return sheet() && IxSheet.chroma(text.getColor()) >= IxInk.CHROMA / 2
                && text.getTextSize() <= 1 + android.util.TypedValue.applyDimension(
                        android.util.TypedValue.COMPLEX_UNIT_SP, IxSheet.BADGE_SP, win.root.getResources().getDisplayMetrics());
    }

    /**
     * Whether this surface is one of the sheet's actions: the shape of the Material dialog's, in the
     * sheet's bottom row (IxSheet.actionRow). Rows and cards elsewhere keep their film.
     */
    private boolean action(ComposeAbi a, Object ln, float w, float h, float d) {
        if (!clickable(a, ln) || !IxSurface.action(w, h, lastWidth, d)) return false;
        List<Object> nodes = new ArrayList<>();
        for (int i : IxSheet.actionRow(sheetActions(a, layout, plateCoord(a), lastWidth, d, nodes)))
            if (nodes.get(i) == ln) return true;
        plainNodes.add(ln);
        return false;
    }

    /** The action-shaped clickables of the sheet; nodes receives their layout nodes, in the same order. */
    private List<IxSheet.Action> sheetActions(ComposeAbi a, Object container, Object coord, float w, float d, List<Object> nodes) {
        List<IxSheet.Action> actions = new ArrayList<>();
        collectActions(a, container, coord, w, d, nodes, new ArrayList<>());
        long origin = offset(a, coord);
        for (Object n : nodes) {
            ArrayList<Object> path = new ArrayList<>();
            for (Object p = n; p != null && p != container && path.size() < 64; p = a.parent(p)) path.add(0, p);
            int[][] boxes = new int[path.size()][];
            for (int i = 0; i < boxes.length; i++) {
                Object outer = a.outer(path.get(i));
                long at = offset(a, outer);
                int[] size = a.size(outer);
                int x = (int) (at >> 32) - (int) (origin >> 32), y = (int) at - (int) origin;
                boxes[i] = new int[]{x, y, x + size[0], y + size[1]};
            }
            actions.add(new IxSheet.Action(path.toArray(), boxes));
        }
        return actions;
    }

    private Object plateCoord(ComposeAbi a) { return a.modCoordinator(target); }

    /** The separators of the sheet's engraved actions, as they are laid out now. */
    private float[] sheetLines(ComposeAbi a, Object container, Object coord, float w, float d) {
        List<Object> nodes = new ArrayList<>();
        List<int[]> rects = new ArrayList<>();
        List<IxSheet.Action> actions = sheetActions(a, container, coord, w, d, nodes);
        for (int i : IxSheet.topRow(actions)) if (engravedNodes.contains(nodes.get(i))) rects.add(actions.get(i).rect());
        return IxSurface.separators(rects.toArray(new int[0][]), d, w);
    }

    /**
     * The plate is recorded before the actions on it, and a step of the sheet can change them without
     * re-recording it: redraws it when its separators are not those of the current actions, or when
     * an action recorded with its fill is in the bottom row now.
     */
    private void checkActions() {
        if (!sheet() || win.removed || target == null || layout == null) return;
        try {
            for (IxTree tree : win.trees) {
                Object coord = plateCoord(tree.abi);
                if (coord == null || tree.abi.coordinatorNode(coord) != layout) continue;
                float d = win.root.getResources().getDisplayMetrics().density;
                boolean stale = !Arrays.equals(sheetLines, sheetLines(tree.abi, layout, coord, lastWidth, d));
                if (!plainNodes.isEmpty()) {
                    List<Object> nodes = new ArrayList<>();
                    for (int i : IxSheet.actionRow(sheetActions(tree.abi, layout, coord, lastWidth, d, nodes)))
                        if (plainNodes.remove(nodes.get(i))) { stale = true; restored++; }
                }
                if (stale) redraw();
                return;
            }
        } catch (RuntimeException | LinkageError e) { fail(e); }
    }

    boolean sheet() { return sheet && glassed && !failed && !phase.equals("native"); }

    /** Whether a surface on the draw stack kept its own fill (and so the colours over it). */
    boolean keepsColours(Iterable<Object> drawing) {
        if (kept.isEmpty()) return false;
        for (Object n : drawing) if (kept.contains(n)) return true;
        return false;
    }

    /**
     * Finds the sheet in a newly shown window and hooks the draw classes of its surface and dim, by
     * structure (a draw modifier whose box has the sheet's or the host's geometry), so an obfuscated
     * build needs no symbol for them. Runs before the first frame records; retried a few times.
     */
    void discoverSheet() {
        if (sheetSeen || sheetSearches >= 10 || !"dialog".equals(win.kind) || !IxSurface.operation(win.owner)) return;
        for (IxTree tree : win.trees) {
            sheetSearches++;
            ComposeAbi a = tree.abi;
            int hw = tree.view.getWidth(), hh = tree.view.getHeight();
            float d = tree.view.getResources().getDisplayMetrics().density;
            Object root = tree.root();
            if (root == null) continue;
            List<Class<?>> found = new ArrayList<>();
            boolean surface = false;
            ArrayDeque<Object> q = new ArrayDeque<>();
            q.add(root);
            for (int i = 0; !q.isEmpty() && i < 96; i++) {
                Object n = q.remove();
                for (Object m : a.modifiers(n)) {
                    if (ComposeAbi.drawMethod(m.getClass()) == null) continue;
                    Object c = a.modCoordinator(m);
                    if (c == null) continue;
                    int[] s = a.size(c);
                    long at = offset(a, c);
                    boolean plate = IxSheet.surface((int) (at >> 32), (int) at, s[0], s[1], hw, hh, d);
                    if (plate || s[0] == hw && s[1] == hh) found.add(m.getClass());
                    surface |= plate;
                }
                q.addAll(a.children(n));
            }
            if (!surface) continue;
            sheetSeen = true;
            for (Class<?> c : found) IxDraw.watchDrawClass(c);
            IxLog.line("IX_SHEET", "w=" + win.id + " found=1 host=" + hw + "x" + hh + " classes=" + found.size());
        }
    }

    /** A plain rect of the window: the Miuix sheet's dim, its surface, or a surface on it. */
    private boolean rect(Object node, Canvas canvas, Object[] args, Paint paint) throws ReflectiveOperationException {
        if (!sheetSeen || !"dialog".equals(win.kind) || !started || failed || win.removed || !ready
                || phase.equals("native") || paint.getStyle() != Paint.Style.FILL || paint.getShader() != null
                || !IxSurface.operation(win.owner)) return false;
        float w = (float) args[2], h = (float) args[3];
        if ((float) args[0] != 0 || (float) args[1] != 0 || !(w > 0) || !(h > 0)) return false;
        float d = win.root.getResources().getDisplayMetrics().density, r = IxSheet.CORNER_DP * d;
        if (QuickSettingsGlass.edgeTag(r) < 0) return false;
        int color = paint.getColor();
        for (IxTree tree : win.trees) {
            ComposeAbi a = tree.abi;
            Object coord = a.modCoordinator(node), ln = a.coordinatorNode(coord);
            if (ln == null) continue;
            int[] size = IxComposeHost.size(coord, a);
            if (Math.abs(size[0] - w) > 1 || Math.abs(size[1] - h) > 1) continue;
            Object root = ln;
            for (int i = 0; a.parent(root) != null && i < 64; i++) root = a.parent(root);
            if (root != tree.root()) continue;
            int hw = tree.view.getWidth(), hh = tree.view.getHeight();
            if (IxSheet.scrim(w, h, hw, hh, color)) {
                // The lens undoes a dim under the window (sf.ixundim); one inside the window would
                // instead lie over the glass. The system's dim replaces it once the sheet is glass.
                scrimDim = Math.max(scrimDim, Color.alpha(color) / 255f);
                return sheet() || ++scrims <= 3;
            }
            if (paint.getAlpha() < 224) return false;
            if (node == target) return plate(node, canvas, paint, a, coord, ln, w, h, r, d);
            boolean inside = layout != null && descendant(a, ln, layout);
            if (!inside) {
                long at = offset(a, coord);
                if (IxSheet.surface((int) (at >> 32), (int) at, w, h, hw, hh, d))
                    return plate(node, canvas, paint, a, coord, ln, w, h, r, d);
                if (sheet() && IxSheet.overscroll(w, h, lastWidth, d, color, sheetFill)) {
                    // Its first dp lies under the sheet, which carries its own tint.
                    tint.setColor(color);
                    tint.setAlpha(look.tint);
                    canvas.drawRect(0, d, w, h, tint);
                    return true;
                }
                return false;
            }
            if (!sheet()) return false;
            if (action(a, ln, w, h, d)) {
                // As the Material dialog's: no fill, the label on the glass, the plate's separators.
                kept.remove(node);
                engraved.put(node, new boolean[]{!IxSheet.neutral(color, sheetFill), !disabledClick(a, ln)});
                engravedNodes.add(ln);
                plainNodes.remove(ln);
                buttons++;
                win.root.post(this::checkActions);
                return true;
            }
            engraved.remove(node);
            engravedNodes.remove(ln);
            if (!IxSheet.neutral(color, sheetFill)) { kept.add(node); return false; }
            kept.remove(node);
            tint.setColor(IxSheet.film(ink, sheetFill, clickable(a, ln)));
            canvas.drawRect(0, 0, w, h, tint);
            return true;
        }
        return false;
    }

    private boolean plate(Object node, Canvas canvas, Paint paint, ComposeAbi a, Object coord, Object ln,
            float w, float h, float r, float d) throws ReflectiveOperationException {
        if (target != node) {
            if (target != null) drop();
            owners++;
            reports = 0;
            target = node;
        }
        layout = ln;
        lastWidth = Math.round(w);
        lastHeight = Math.round(h);
        containerRadius = r;
        sheetFill = paint.getColor();
        fillLuma = IxSheet.luma(sheetFill);
        if (look == null) look = IxLook.read();
        boolean lens = look.ix && IxLook.ixTag(r) > 0;
        int below = IxSheet.below(r, d);
        // A sheet over 2048 px is painted in bands, each under its own clip: one region, with the first.
        boolean first = !canvas.getClipBounds(clip) || clip.top <= 0;
        bounds.set(0, 0, lastWidth, lastHeight + below);
        if (first && !phase.equals("veil")) regions(canvas, r, lens);
        tint.setColor(sheetFill);
        tint.setAlpha(look.tint);
        canvas.drawRect(0, 0, w, h, tint);
        if (phase.equals("optic") && !lens) {
            int save = canvas.save();
            try {
                canvas.clipRect(0, 0, w, h);
                if (!optics.draw(node, canvas, 0, 0, w, h + below, r, d, fillLuma > .6f)) { drop(); return false; }
            } finally { canvas.restoreToCount(save); }
        }
        fills++;
        sheet = true;
        sheetLines = sheetLines(a, ln, coord, w, d);
        engrave(canvas, sheetLines, sheetFill, d);
        if (!dimmed) {
            dimmed = true;
            win.sheetDim(Float.isNaN(look.dim) ? scrimDim : look.dim, win.outerRadius(look));
        }
        if (!glassed) { glassed = true; startRefresh(); }
        if (!asked) {
            asked = true;
            // askEarly guessed a centred dialog; the sheet's place is known now, and still empty.
            askBackdrop(a, coord, w, h, 0);
            askBackdrop(a, coord, w, h, COMPOSITE_AT);
        }
        if (IxGate.validation && reports++ < 24)
            IxLog.line("IX_MATERIAL", "w=" + win.id + " role=miuixSheet phase=" + phase + " size=" + w + "x" + h + " r=" + r
                    + " below=" + below + " look=" + look + " lens=" + lens + " first=" + first);
        return true;
    }

    boolean draw(Object node, Canvas canvas, Object[] args, Paint paint) throws ReflectiveOperationException {
        if (args.length == 5 && args[0] instanceof Float) return rect(node, canvas, args, paint);
        if (!"dialog".equals(win.kind) || !started || failed || win.removed || paint.getStyle() != Paint.Style.FILL || paint.getAlpha() < 224
                || paint.getShader() != null) return false;
        if (args.length == 2 && !(args[0] instanceof Path)) return false; // drawRect(RectF or Rect, Paint)
        if (sheet) return false; // the Miuix sheet's surfaces are rects (rect below)
        if (!IxComposeHost.installer(win.root) && !IxSurface.operation(win.owner)) return false;
        Path path = null;
        float r;
        if (args[0] instanceof Path) {
            path = (Path) args[0];
            if (!path.isConvex()) return false;
            path.computeBounds(box, true);
            r = 0;
        } else if (args[0] instanceof RectF) {
            box.set((RectF) args[0]);
            r = (float) args[1];
        } else if (args.length == 7) {
            box.set((float) args[0], (float) args[1], (float) args[2], (float) args[3]);
            r = (float) args[4];
        } else return false;
        if (box.left != 0 || box.top != 0 || box.isEmpty()) return false;
        Field color = colors.computeIfAbsent(node.getClass(), this::colorField).orElse(null);
        if (color == null || (int)(color.getLong(node) >>> 32) != paint.getColor()) return false;
        float density = win.root.getResources().getDisplayMetrics().density;
        float w = box.width(), h = box.height();
        for (IxTree tree : win.trees) {
            ComposeAbi a = tree.abi;
            Object coord = a.modCoordinator(node), ln = a.coordinatorNode(coord);
            if (ln == null) continue;
            int[] size = IxComposeHost.size(coord,a);
            if (Math.abs(size[0]-w)>1 || Math.abs(size[1]-h)>1) continue;
            Object root = ln;
            int depth = 0;
            while (a.parent(root) != null && depth < 64) { root = a.parent(root); depth++; }
            if (root != tree.root()) continue;
            String role = IxSurface.role(win.kind, depth, w, h, tree.view.getWidth(), density, r, path != null);
            boolean installer = IxComposeHost.installer(win.root);
            boolean dialog = "dialog".equals(role);
            if (dialog && installer) {
                if (depth > 5 || w < .90f*tree.view.getWidth()) return false;
                role = "positionDialog";
            }
            boolean button = false;
            if (role == null) {
                if (!installer || layout == null || !descendant(a,ln,layout)) return false;
                if (IxSurface.action(w,h,lastWidth,density) && enabledClick(a,ln)) {
                    button = true;
                    role = "action";
                } else if (Math.abs(w-lastWidth)<=1 && Math.abs(h-lastHeight)<=1
                        && r > 0 && Math.abs(r-containerRadius)<=1 && !clickable(a,ln)) {
                    // A second matching background in the same subtree would paint the
                    // original opaque fill back over the already recorded glass.
                    if (phase.equals("native")) return false;
                    covered++;
                    return true;
                } else return false;
            }
            if (dialog) {
                if (target != node) {
                    // Outgoing AnimatedContent may keep its coordinator until the end
                    // of the transition. Compare actual ownership, not nullness.
                    if (layout != null && ln != layout && descendant(a,ln,layout)) {
                        if (Math.abs(w-lastWidth)<=1 && Math.abs(h-lastHeight)<=1
                                && Math.abs(r-containerRadius)<=1 && !clickable(a,ln)
                                && !phase.equals("native")) { covered++; return true; }
                        return false;
                    }
                    if (target != null) drop();
                    owners++;
                    reports = 0;
                }
                target = node;
                layout = ln;
                lastWidth = Math.round(w);
                lastHeight = Math.round(h);
                containerRadius = r;
            }
            if (IxGate.validation && reports < 24)
                IxLog.line("IX_SELECT", "w="+win.id+" role="+role+" dn="+IxFormat.id(node)+" ln="+IxFormat.id(ln)
                        +" depth="+depth+" size="+w+"x"+h+" r="+r+" phase="+phase);
            if (phase.equals("native")) { reports++; return false; }
            if (button) {
                // Suppress just the opaque fill. Compose still draws text, indication and content;
                // the shared separators belong to the container (drawn with the plate below).
                buttons++;
                if (IxGate.validation && actionNodes.add(node)) IxLog.line("IX_ACTION","w="+win.id+" fill=suppressed");
                return true;
            }
            box.round(bounds);
            boolean local = !dialog || !ready || QuickSettingsGlass.edgeTag(r) < 0;
            if (look == null) look = IxLook.read();
            // The dialog's own compositor lens (sf.clear ix:1): one tagged region over the whole
            // surface; the compositor then owns the refraction and the edge light.
            boolean lens = !local && look.ix && IxLook.ixTag(r) > 0;
            if (!local && !phase.equals("veil")) regions(canvas, r, lens);
            tint.setColor(paint.getColor());
            if (dialog) { int f = paint.getColor(); fillLuma = (0.2126f*Color.red(f) + 0.7152f*Color.green(f) + 0.0722f*Color.blue(f)) / 255f; }
            tint.setAlpha(local ? 172 : look.tint);
            int save = canvas.save();
            boolean shader = false;
            try {
                if (path != null) { canvas.clipPath(path); canvas.drawPath(path, tint); }
                else canvas.drawRoundRect(box, r, r, tint);
                if (phase.equals("optic") && !lens) {
                    boolean light = Color.red(tint.getColor()) > 150;
                    shader = path == null ? optics.draw(node, canvas, 0, 0, w, h, r, density, light)
                            : asymmetric(node, canvas, path, w, h, density, light);
                    if (!shader) { if (dialog) drop(); return false; }
                }
            } finally { canvas.restoreToCount(save); }
            if (dialog) {
                fills++;
                if (!dimmed && !local) { dimmed = true; win.lowerDim(look.dim, win.outerRadius(look)); }
                if (!local && !glassed) { glassed = true; startRefresh(); }
                else if (!local) glassed = true;
                if (!asked && !local) { asked = true; askBackdrop(a, coord, w, h, COMPOSITE_AT); }
                separators(canvas, a, ln, coord, w, density, paint.getColor());
            }
            if (IxGate.validation && reports++ < 24)
                IxLog.line("IX_MATERIAL", "w="+win.id+" role="+role+" phase="+phase+" alpha="+tint.getAlpha()
                        +" local="+local+" look="+look+" ixTag="+(lens?IxFormat.f(IxLook.ixTag(r)):"-")+" edgeK="+(edge==null||sent<0?"-":IxFormat.f(IxLook.strength(corners[0]-(float)Math.floor(corners[0]))))+" body="+(dialog && body!=null)+" edge="+(dialog && edge!=null)+" agsl="+shader);
            return true;
        }
        return false;
    }

    /**
     * The action group's separators, recorded in the plate's own display list so each line is one
     * continuous stroke across the group instead of per-button segments clipped by every button.
     */
    private void separators(Canvas canvas, ComposeAbi a, Object container, Object coord, float w, float d, int fill) {
        List<int[]> group = actionGroup(a, container, coord, w, d);
        float[] lines = IxSurface.separators(group.toArray(new int[0][]), d, w);
        if (IxGate.validation && reports < 24)
            IxLog.line("IX_SEPARATORS","w="+win.id+" actions="+group.size()+" lines="+lines.length/4
                    +" first="+(lines.length >= 4 ? (int) lines[1] + "@" + (int) lines[0] + "-" + (int) lines[2] : "-"));
        engrave(canvas, lines, fill, d);
    }

    private void engrave(Canvas canvas, float[] lines, int fill, float d) {
        if (lines.length == 0) return;
        separator.setColor(IxInk.separator(ink, fill));
        separator.setStrokeWidth(Math.max(1f, d*.45f));
        separator.setStrokeCap(Paint.Cap.BUTT);
        canvas.drawLines(lines, separator);
    }

    /** Clickable action-shaped nodes under the plate, with their rects relative to its draw origin. */
    private void collectActions(ComposeAbi a, Object container, Object coord, float w, float d, List<Object> nodes, List<int[]> rects) {
        long origin = offset(a, coord);
        ArrayDeque<Object> q = new ArrayDeque<>(a.children(container));
        for (int i = 0; !q.isEmpty() && i < 600; i++) {
            Object n = q.remove();
            Object outer = a.outer(n);
            int[] size = a.size(outer);
            if (clickable(a, n) && IxSurface.action(size[0], size[1], w, d)) {
                long at = offset(a, outer);
                int x = (int) (at >> 32) - (int) (origin >> 32), y = (int) at - (int) origin;
                nodes.add(n);
                rects.add(new int[]{x, y, x + size[0], y + size[1]});
                continue;
            }
            q.addAll(a.children(n));
        }
    }

    /**
     * Clickable action-shaped nodes under the plate, restricted to the one group that tightly wraps
     * the lowest action (the dialog's button column): list rows or chips elsewhere in the content are
     * never mistaken for actions. Rects are relative to the plate's draw origin.
     */
    private List<int[]> actionGroup(ComposeAbi a, Object container, Object coord, float w, float d) {
        List<Object> nodes = new ArrayList<>();
        List<int[]> rects = new ArrayList<>();
        long origin = offset(a, coord);
        collectActions(a, container, coord, w, d, nodes, rects);
        if (rects.isEmpty()) return Collections.emptyList();
        int last = 0;
        for (int i = 1; i < rects.size(); i++) if (rects.get(i)[3] > rects.get(last)[3]) last = i;
        float slack = 8 * d;
        List<int[]> best = Collections.emptyList();
        Object g = nodes.get(last);
        for (int level = 0; level < 3; level++) {
            g = a.parent(g);
            if (g == null || g == container) break;
            Object outer = a.outer(g);
            long at = offset(a, outer);
            int[] size = a.size(outer);
            int gx = (int) (at >> 32) - (int) (origin >> 32), gy = (int) at - (int) origin;
            List<int[]> inside = new ArrayList<>();
            int top = Integer.MAX_VALUE, bottom = Integer.MIN_VALUE, left = Integer.MAX_VALUE, right = Integer.MIN_VALUE;
            for (int i = 0; i < nodes.size(); i++) {
                if (!descendant(a, nodes.get(i), g)) continue;
                int[] r = rects.get(i);
                inside.add(r);
                top = Math.min(top, r[1]); bottom = Math.max(bottom, r[3]);
                left = Math.min(left, r[0]); right = Math.max(right, r[2]);
            }
            boolean tight = Math.abs(gy - top) <= slack && Math.abs(gy + size[1] - bottom) <= slack
                    && gx >= left - slack && gx + size[0] <= right + slack;
            if (!tight) break;
            if (inside.size() >= best.size()) best = inside;
        }
        return best;
    }

    /**
     * Asks SystemUI for the plate's luminance once the opening has settled (the frame behind is
     * static while the dialog is up). The reply sets {@link #ink} and redraws the plate if it changed.
     */
    @android.annotation.TargetApi(34)
    private void askBackdrop(ComposeAbi a, Object coord, float w, float h, long delay) {
        int[] xy = new int[2];
        // The host view, not the window: a widened window pads the content away from its origin.
        View hostView = win.hostOf(target);
        if (hostView == null) hostView = win.root;
        hostView.getLocationOnScreen(xy);
        long at = offset(a, coord);
        int left = xy[0] + (int) (at >> 32), top = xy[1] + (int) at;
        int[] rect = {left, top, left + Math.round(w), top + Math.round(h)};
        win.root.postDelayed(() -> {
            if (win.removed || failed) {
                IxLog.line("IX_BACKDROP", "w=" + win.id + " skipped removed=" + win.removed + " failed=" + failed + " at=" + delay);
                return;
            }
            send(rect, delay == 0, "at=" + delay);
        }, delay);
    }

    /**
     * The early reading, at the window's addition: the dialog is not on screen yet, so SystemUI reads
     * the bare backdrop where the dialog will sit (centred, as its gravity places it), and the plate
     * is predicted from it with the look's dim and tint. Text is held meanwhile, up to HOLD_MS.
     */
    void askEarly() {
        if (early || android.os.Build.VERSION.SDK_INT < 34) return;
        early = true;
        android.graphics.Rect d = win.root.getContext().getSystemService(android.view.WindowManager.class)
                .getCurrentWindowMetrics().getBounds();
        int w = d.width() * 2 / 3, h = d.width() / 2;
        int[] rect = {d.centerX() - w / 2, d.centerY() - h / 2, d.centerX() + w / 2, d.centerY() + h / 2};
        holdUntil = android.os.SystemClock.uptimeMillis() + HOLD_MS;
        ink = IxInk.PENDING;
        send(rect, true, "early");
        win.root.postDelayed(() -> {
            if (win.removed || ink != IxInk.PENDING) return;
            ink = IxInk.UNKNOWN;
            IxLog.line("IX_INK", "w=" + win.id + " hold=expired ink=unknown");
            redraw();
        }, HOLD_MS);
    }

    @android.annotation.TargetApi(34)
    private void send(int[] rect, boolean predicted, String label) {
        long nonce = ++askNonce; // the latest reading decides; an earlier late reply is dropped
        // SystemUI identifies the sender by the broadcast's shared identity (API 34).
        if (android.os.Build.VERSION.SDK_INT < 34) { IxLog.line("IX_BACKDROP", "w=" + win.id + " skipped sdk"); return; }
        try {
            android.content.Context ctx = win.root.getContext();
            android.os.ResultReceiver reply = new android.os.ResultReceiver(new android.os.Handler(android.os.Looper.getMainLooper())) {
                @Override protected void onReceiveResult(int code, android.os.Bundle data) { onBackdrop(nonce, code, data, predicted); }
            };
            android.content.Intent i = new android.content.Intent(IxBackdropContract.ACTION).setPackage("com.android.systemui")
                    .putExtra(IxBackdropContract.EXTRA_RECT, rect).putExtra(IxBackdropContract.EXTRA_NONCE, nonce)
                    .putExtra(IxBackdropContract.EXTRA_REPLY, reply);
            android.app.BroadcastOptions o = android.app.BroadcastOptions.makeBasic();
            o.setShareIdentityEnabled(true);
            ctx.sendBroadcast(i, null, o.toBundle());
            IxLog.line("IX_BACKDROP", "w=" + win.id + " asked rect=" + rect[0] + "," + rect[1] + "," + rect[2] + "," + rect[3]
                    + " " + label);
        } catch (RuntimeException | LinkageError e) { IxLog.error("IX_BACKDROP_FAILED", e); }
    }

    private void onBackdrop(long nonce, int code, android.os.Bundle data, boolean predicted) {
        if (win.removed || nonce != askNonce) { IxLog.line("IX_BACKDROP", "w=" + win.id + " late code=" + code); return; }
        float[] stats = data == null ? null : data.getFloatArray(IxBackdropContract.KEY_STATS);
        float luma = -1f;
        if (code == IxBackdropContract.OK && stats != null && stats.length > 0) {
            if (look == null) look = IxLook.read();
            luma = predicted ? IxInk.plate(stats[0], look.dim, undim(), look.tint, fillLuma) : stats[0];
        }
        int prior = ink;
        // A failed reading never drops a decision; near the threshold a later one keeps it.
        int next = IxInk.revise(prior, luma);
        IxLog.line("IX_INK", "w=" + win.id + " code=" + code + (predicted ? " predicted=1" : " composite=1")
                + (stats == null ? "" : " median=" + IxFormat.f(stats[0]) + " p10=" + IxFormat.f(stats[2]) + " p90=" + IxFormat.f(stats[3]))
                + " plate=" + IxFormat.f(luma) + " ink=" + IxInk.name(next) + (next == prior ? " unchanged" : "")
                + " ms=" + (android.os.SystemClock.uptimeMillis() - win.added));
        if (next == prior) return;
        ink = next;
        redraw();
    }

    /**
     * The compositor re-blurs what is under the dialog only when the dialog's own layer changes: a
     * static dialog kept showing the backdrop of the moment it last drew (the installer's progress
     * sheet that had already left). The dialog is redrawn, its blur region re-sent, every
     * REFRESH_FAST ms while the screen behind it settles, then every REFRESH_SLOW ms while shown.
     * debug.oulg.ix.refresh=0 turns it off (comparison).
     */
    static final long REFRESH_FAST = 100, REFRESH_SETTLE = 2500, REFRESH_SLOW = 1000;
    private int refreshes;

    private void startRefresh() {
        if ("0".equals(IxGate.read("debug.oulg.ix.refresh"))) { IxLog.line("IX_REFRESH", "w=" + win.id + " off"); return; }
        long start = android.os.SystemClock.uptimeMillis();
        Runnable tick = new Runnable() {
            @Override public void run() {
                if (win.removed || failed) return;
                refreshes++;
                sent = -1; // re-send the blur region with the next draw
                win.root.invalidate();
                checkActions();
                long age = android.os.SystemClock.uptimeMillis() - start;
                win.root.postDelayed(this, age < REFRESH_SETTLE ? REFRESH_FAST : REFRESH_SLOW);
            }
        };
        win.root.postDelayed(tick, REFRESH_FAST);
    }

    /** The dim the compositor undoes inside the lens (sf.ixundim as published; 0 when absent or no lens). */
    private float undim() {
        if (look == null || !look.ix) return 0f;
        try { float u = Float.parseFloat(IxGate.read("debug.oulg.sf.ixundim")); return u >= 0f && u <= 0.95f ? u : 0f; }
        catch (RuntimeException e) { return 0f; }
    }

    /**
     * The ink this window's text is drawn with: the decision, only once the plate is glass here
     * (never on the local fallback, never on another surface).
     */
    int textInk() {
        if (failed) return IxInk.UNKNOWN;
        if (ink == IxInk.PENDING) return android.os.SystemClock.uptimeMillis() < holdUntil ? IxInk.PENDING : IxInk.UNKNOWN;
        return glassed ? ink : IxInk.UNKNOWN;
    }

    /**
     * Re-records the dialog after a decision change. Text sits in every layer of the dialog
     * (animated content has its own), so the whole tree is invalidated, not only the plate's node.
     */
    private void redraw() {
        if (layout == null && win.trees.isEmpty()) return;
        boolean plate = IxComposeHost.invalidate(layout), tree = false;
        for (IxTree t : win.trees) tree |= t.invalidateAll();
        IxLog.line("IX_INVALIDATE", "w=" + win.id + " reason=ink plate=" + plate + " tree=" + tree
                + " route=" + (tree ? "compose-tree" : plate ? "compose" : "view"));
        IxDraw.textRuns = 0; IxDraw.textKept = 0;
        int decided = ink;
        win.root.postDelayed(() -> IxLog.line("IX_TEXT", "w=" + win.id + " ink=" + IxInk.name(decided)
                + " inked=" + IxDraw.textRuns + " kept=" + IxDraw.textKept), 600);
        win.root.invalidate();
    }

    /** Offset of a coordinator from the Compose root, packed x<<32|y, summing every wrapper. */
    private static long offset(ComposeAbi a, Object c) {
        long x = 0, y = 0;
        for (int i = 0; c != null && i < 512; i++) {
            int[] p = a.position(c);
            x += p[0]; y += p[1];
            c = a.wrappedBy(c);
        }
        return (x << 32) | (y & 0xffffffffL);
    }

    private float containerRadius;

    private static boolean descendant(ComposeAbi a, Object node, Object ancestor) {
        for (int i=0; node!=null && i<64; i++) {
            node=a.parent(node);
            if (node==ancestor) return true;
        }
        return false;
    }

    static final String CLICKABLE = "androidx.compose.foundation.ClickableNode";
    static final String CLICKABLE_ENABLED = "androidx.compose.foundation.AbstractClickableNode#enabled";

    private static Object clickNode(ComposeAbi a, Object ln) {
        for (Object modifier : a.modifiers(ln))
            if (IxNames.current.is(modifier.getClass(), CLICKABLE)) return modifier;
        return null;
    }

    private static boolean clickable(ComposeAbi a, Object ln) { return clickNode(a,ln)!=null; }

    private static boolean enabledClick(ComposeAbi a, Object ln) { return Boolean.TRUE.equals(clickState(a, ln)); }

    /** Proven disabled: a build whose field is not found reads as enabled. */
    private static boolean disabledClick(ComposeAbi a, Object ln) { return Boolean.FALSE.equals(clickState(a, ln)); }

    private static Boolean clickState(ComposeAbi a, Object ln) {
        Object click=clickNode(a,ln);
        if (click==null) return null;
        try {
            Field enabled=IxNames.current.fieldOf(click.getClass().getClassLoader(), CLICKABLE_ENABLED);
            return enabled != null && enabled.getDeclaringClass().isInstance(click) ? enabled.getBoolean(click) : null;
        } catch (ReflectiveOperationException | RuntimeException ignored) { return null; }
    }

    // Unequal sheet corners are emitted as a convex Path. Recover tangent distances at each
    // horizontal edge and clip each shader pass to its quarter and the original path.
    private boolean asymmetric(Object node, Canvas c, Path path, float w, float h, float d, boolean light) {
        float[] p = path.approximate(.25f);
        float[] radii = {w,w,w,w};
        for (int i=1; i<p.length; i+=3) {
            float x=p[i], y=p[i+1];
            if (Math.min(y,h-y) > .01f) continue;
            int k=(y>h/2 ? 2 : 0)+(x>w/2 ? 1 : 0);
            radii[k]=Math.min(radii[k], Math.min(x,w-x));
        }
        for (int k=0; k<4; k++) {
            int save=c.save();
            try {
                float x=(k%2)*w/2, y=(k/2)*h/2;
                c.clipRect(x,y,x+w/2,y+h/2);
                float radius=Math.max(1,Math.min(radii[k],Math.min(w,h)/2));
                if (!optics.draw(node,c,0,0,w,h,radius,d,light)) return false;
            } finally { c.restoreToCount(save); }
        }
        return true;
    }

    private void regions(Canvas c, float radius, boolean lens) throws ReflectiveOperationException {
        if (body == null) body = BackgroundBlurBridge.create(win.root);
        if (lens) {
            if (edge != null) { edge.release(); edge = null; sent = -1; }
            // The outer blur is the layer's background blur, drawn before every region; the card's
            // region samples the backdrop from before it (one snapshot per layer) and covers it, so
            // the card's blur is the region's alone, whatever the outer one is.
            boolean outer = refreshOuter();
            int region = IxLook.cardRegion(look.blur);
            if (sentBlur != region && IxGate.probe())
                IxLog.line("IX_BLUR", "w=" + win.id + " card=" + look.blur + " outer=" + win.outerRadius(look)
                        + " outerDrawn=" + (outer ? 1 : 0) + " wide=" + (win.wide ? 1 : 0) + " region=" + region);
            if (sent != radius || sentBlur != region) {
                Arrays.fill(corners, IxLook.ixTag(radius));
                body.update(region, 0, corners);
                sent = radius;
                sentBlur = region;
            }
            body.draw(c, bounds);
            return;
        }
        if (sentBlur >= 0) { sent = -1; sentBlur = -1; }
        if (edge == null && (phase.equals("edge") || phase.equals("optic"))) edge = BackgroundBlurBridge.create(win.root);
        if (sent != radius) {
            Arrays.fill(corners, (float)Math.floor(radius));
            body.update(InstallerDialogGlass.BODY_BLUR_PX, 0, corners);
            if (edge != null) {
                Arrays.fill(corners, IxLook.edgeTag(radius, look == null || look.highLens));
                edge.update(InstallerDialogGlass.EDGE_INPUT_PX, 0, corners);
            }
            sent = radius;
        }
        body.draw(c,bounds);
        if (edge != null) edge.draw(c,bounds);
    }

    /**
     * The outer blur (ix.outblur) of a widened window: the background blur of the window's own layer
     * (SurfaceControl backgroundBlurRadius), over the whole widened window. SurfaceFlinger's
     * RenderEngine draws a layer's background blur first and its blur regions after it (AOSP
     * SkiaRenderEngine::drawLayers), so the card's region always lies on top: no region order, no
     * identity hashes, no cut-out around the card, nothing concave at its corners.
     */
    private Object outerSurface;
    private int outerSent = -1;
    private int outerW = -1, outerH = -1;
    private boolean outerFailed;

    /** Whether the outer blur is this window's own (so the app's blur-behind must not run under the card). */
    boolean ownsOuter() {
        return glassed && !failed && !outerFailed && !phase.equals("native") && look != null && look.ix;
    }

    /** Applies, updates or removes the outer blur; whether one is drawn. */
    boolean refreshOuter() {
        if (look != null && win.outerRadius(look) > 0 && win.wide && !failed && !win.removed && outer(win.outerRadius(look))) return true;
        if (outerSurface != null) clearOuter();
        return false;
    }

    private boolean outer(int radius) {
        if (outerFailed) return false;
        try {
            Object vri = win.root.getClass().getMethod("getViewRootImpl").invoke(win.root);
            Object sc = vri == null ? null : vri.getClass().getMethod("getSurfaceControl").invoke(vri);
            if (sc == null || !(Boolean) sc.getClass().getMethod("isValid").invoke(sc)) return false;
            int rw = win.root.getWidth(), rh = win.root.getHeight();
            if (sc != outerSurface || outerSent != radius || rw != outerW || rh != outerH) {
                backgroundBlur(sc, radius);
                IxLog.line("IX_BLUR", "w=" + win.id + " outer=layer radius=" + radius + " window=" + rw + "x" + rh
                        + (sc != outerSurface ? " surface=new" : ""));
                outerSurface = sc;
                outerSent = radius;
                outerW = rw;
                outerH = rh;
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            outerFailed = true;
            IxLog.error("IX_BLUR_OUTER", e);
            return false;
        }
    }

    private static void backgroundBlur(Object sc, int radius) throws ReflectiveOperationException {
        Class<?> tc = Class.forName("android.view.SurfaceControl$Transaction");
        Object t = tc.getConstructor().newInstance();
        tc.getMethod("setBackgroundBlurRadius", sc.getClass(), int.class).invoke(t, sc, radius);
        tc.getMethod("apply").invoke(t);
    }

    private void clearOuter() {
        Object sc = outerSurface;
        outerSurface = null;
        outerSent = -1;
        outerW = outerH = -1;
        if (sc == null) return;
        try {
            if ((Boolean) sc.getClass().getMethod("isValid").invoke(sc)) backgroundBlur(sc, 0);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            IxLog.error("IX_BLUR_OUTER", e);
        }
    }

    private void drop() {
        clearOuter();
        if (edge != null) { edge.release(); edge = null; }
        if (body != null) { body.release(); body = null; }
        sent = -1;
        sentBlur = -1;
    }

    void fail(Throwable e) { failed = true; IxLog.error("IX_MATERIAL_FAILED", e); close();
        if (sheet) { win.restoreDim(); win.root.post(this::redraw); } // the sheet's own dim and fill come back
    }
    void close() {
        if (IxGate.glass) IxLog.line("IX_FINAL","w="+win.id+" owners="+owners+" fills="+fills
                +" last="+lastWidth+"x"+lastHeight+" ln="+IxFormat.id(layout)+" restored="+restored+" actions="+buttons
                +" overlays="+covered+" refreshes="+refreshes+" failed="+failed);
        win.root.removeCallbacks(poll);
        drop();
        target = layout = null;
    }
}
