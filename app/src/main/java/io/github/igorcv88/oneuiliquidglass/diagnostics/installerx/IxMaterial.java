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

    boolean draw(Object node, Canvas canvas, Object[] args, Paint paint) throws ReflectiveOperationException {
        if (!"dialog".equals(win.kind) || !started || failed || win.removed || paint.getStyle() != Paint.Style.FILL || paint.getAlpha() < 224
                || paint.getShader() != null) return false;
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
            if (!local && !phase.equals("veil")) regions(canvas, r, lens, node, a, coord, w, h);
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
                if (!dimmed && !local) { dimmed = true; win.lowerDim(look.dim, look.outBlur); }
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
        if (lines.length == 0) return;
        separator.setColor(IxInk.separator(ink, fill));
        separator.setStrokeWidth(Math.max(1f, d*.45f));
        separator.setStrokeCap(Paint.Cap.BUTT);
        canvas.drawLines(lines, separator);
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
        View hostView = host != null && hostNode == target ? host : null;
        if (hostView == null) hostView = win.hostOf(target);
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
            send(rect, false, "at=" + delay);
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

    private static boolean enabledClick(ComposeAbi a, Object ln) {
        Object click=clickNode(a,ln);
        if (click==null) return false;
        try {
            Field enabled=IxNames.current.fieldOf(click.getClass().getClassLoader(), CLICKABLE_ENABLED);
            return enabled != null && enabled.getDeclaringClass().isInstance(click) && enabled.getBoolean(click);
        } catch (ReflectiveOperationException | RuntimeException ignored) { return false; }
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

    private void regions(Canvas c, float radius, boolean lens, Object node, ComposeAbi a, Object coord, float w, float h) throws ReflectiveOperationException {
        if (body == null) body = BackgroundBlurBridge.create(win.root);
        if (lens) {
            if (edge != null) { edge.release(); edge = null; sent = -1; }
            // The outer blur is a region of this same layer, under the card's: both sample the
            // backdrop as it was before the dialog, so the card's blur is its own (no compensation).
            boolean outer = look.outBlur > 0 && win.wide && outer(c, node, a, coord, w, h, radius);
            int region = IxLook.cardRegion(look.blur, 0, true);
            if (sentBlur != region && IxGate.probe())
                IxLog.line("IX_BLUR", "w=" + win.id + " card=" + look.blur + " outer=" + look.outBlur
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

    /** The outer blur (ix.outblur) of a widened window: regions cut around the card (IxOuter). */
    private final List<android.graphics.drawable.Drawable> outerRegions = new java.util.ArrayList<>();
    private int outerSent = -1;
    private boolean outerFailed;
    private final float[] outerKey = new float[5];
    private View host;
    private Object hostNode;
    static final int OUTER_ORDER_TRIES = 64;

    /**
     * The compositor draws a layer's blur regions in the order of the window's aggregator (an
     * ArraySet of the drawables, by identity hash), each sampling what was composed before it. With
     * the corner squares (IxOuter.cover) the device showed a higher hash drawn after the card: the
     * squares covered its corners. The outer regions are therefore created until their hash sorts
     * below the card's, so they are drawn first; the card's lens keeps its corner samples off them
     * (sf.ixcorner). debug.oulg.ix.outerorder=1 restores the previous rule (hash above the card's).
     */
    private boolean outer(Canvas c, Object node, ComposeAbi a, Object coord, float w, float h, float radius) {
        if (outerFailed) return false;
        try {
            if (hostNode != node || host == null) {
                host = win.hostOf(node);
                hostNode = node;
            }
            if (host == null) {
                outerFailed = true;
                IxLog.line("IX_BLUR", "w=" + win.id + " outer=no-host trees=" + win.trees.size());
                return false;
            }
            int[] hostAt = new int[2], rootAt = new int[2];
            host.getLocationInWindow(hostAt);
            win.root.getLocationInWindow(rootAt);
            long at = offset(a, coord);
            // The card's box in the window, and the canvas origin (the card's top-left) in it.
            float x = hostAt[0] - rootAt[0] + (int) (at >> 32), y = hostAt[1] - rootAt[1] + (int) at;
            float r = (float) Math.floor(radius);
            float[] key = {x - box.left, y - box.top, w, h, r};
            if (!java.util.Arrays.equals(key, outerKey) || outerRegions.isEmpty()) {
                List<float[]> rects = IxOuter.cover(win.root.getWidth(), win.root.getHeight(), x, y, w, h, r);
                if (!ensureOuter(rects.size())) return false;
                for (int i = 0; i < outerRegions.size(); i++) {
                    float[] q = rects.get(i);
                    outerRegions.get(i).setBounds(Math.round(q[0] - x + box.left), Math.round(q[1] - y + box.top), Math.round(q[2] - x + box.left), Math.round(q[3] - y + box.top));
                }
                System.arraycopy(key, 0, outerKey, 0, 5);
                IxLog.line("IX_BLUR", "w=" + win.id + " outerRegions=" + rects.size() + " card=" + Math.round(x) + "," + Math.round(y)
                        + " " + Math.round(w) + "x" + Math.round(h) + " r=" + Math.round(r) + " window=" + win.root.getWidth() + "x" + win.root.getHeight());
            }
            if (outerSent != look.outBlur) {
                for (android.graphics.drawable.Drawable d : outerRegions)
                    d.getClass().getMethod("setBlurRadius", int.class).invoke(d, look.outBlur);
                outerSent = look.outBlur;
            }
            for (android.graphics.drawable.Drawable d : outerRegions) d.draw(c);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            outerFailed = true;
            IxLog.error("IX_BLUR_OUTER", e);
            return false;
        }
    }

    /** Exactly n outer drawables, each ordered against the card's (see outer). */
    private boolean ensureOuter(int n) throws ReflectiveOperationException {
        while (outerRegions.size() > n) retire(outerRegions.remove(outerRegions.size() - 1));
        if (outerRegions.size() == n) return true;
        boolean below = !"1".equals(IxGate.read("debug.oulg.ix.outerorder"));
        int card = System.identityHashCode(body.drawable);
        Object vri = win.root.getClass().getMethod("getViewRootImpl").invoke(win.root);
        java.lang.reflect.Method make = vri.getClass().getMethod("createBackgroundBlurDrawable");
        while (outerRegions.size() < n) {
            android.graphics.drawable.Drawable found = null;
            for (int i = 0; i < OUTER_ORDER_TRIES && found == null; i++) {
                Object d = make.invoke(vri);
                int hash = System.identityHashCode(d);
                if (d instanceof android.graphics.drawable.Drawable && (below ? hash < card : hash > card))
                    found = (android.graphics.drawable.Drawable) d;
            }
            if (found == null) {
                outerFailed = true;
                IxLog.line("IX_BLUR", "w=" + win.id + " outer=unordered tries=" + OUTER_ORDER_TRIES + " below=" + below);
                return false;
            }
            found.getClass().getMethod("setColor", int.class).invoke(found, 0);
            found.getClass().getMethod("setCornerRadius", float.class).invoke(found, 0f);
            outerRegions.add(found);
        }
        outerSent = -1;
        return true;
    }

    private static void retire(android.graphics.drawable.Drawable d) {
        try { d.getClass().getMethod("setBlurRadius", int.class).invoke(d, 0); }
        catch (ReflectiveOperationException | RuntimeException ignored) { }
        d.setVisible(false, false);
        d.setAlpha(0);
    }

    private void drop() {
        for (android.graphics.drawable.Drawable d : outerRegions) retire(d);
        outerRegions.clear();
        outerSent = -1;
        java.util.Arrays.fill(outerKey, 0f);
        if (edge != null) { edge.release(); edge = null; }
        if (body != null) { body.release(); body = null; }
        sent = -1;
        sentBlur = -1;
    }

    void fail(Throwable e) { failed = true; IxLog.error("IX_MATERIAL_FAILED", e); close(); }
    void close() {
        if (IxGate.glass) IxLog.line("IX_FINAL","w="+win.id+" owners="+owners+" fills="+fills
                +" last="+lastWidth+"x"+lastHeight+" ln="+IxFormat.id(layout)+" actions="+buttons
                +" overlays="+covered+" refreshes="+refreshes+" failed="+failed);
        win.root.removeCallbacks(poll);
        drop();
        target = layout = null;
    }
}
