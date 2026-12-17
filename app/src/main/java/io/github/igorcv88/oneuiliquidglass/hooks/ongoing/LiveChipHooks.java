package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import io.github.igorcv88.oneuiliquidglass.config.NotificationIconPolicy;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.hooks.Reflect;

/**
 * L1: compact live update chip at the top of the unlocked screen (OngoingChipAdapter). Samsung's
 * onBindViewHolder calls setChipBg, which builds a new GradientDrawable, sets it as background
 * and tints it: that writer is what removed any earlier glass. Each setChipBg inside a bind is
 * attributed to the data bound at that position; at the end of the bind every chip view of the
 * holder (written now or in an earlier bind, i.e. recycled) is classified against <i>this</i>
 * bind's data. A media flag does not force the native gradient: Samsung's index may describe a
 * different item from the one displayed when its media list changes. Unknown data and automation
 * still stay native. A setChipBg outside a bind (recolour) reasserts only a classified chip.
 */
final class LiveChipHooks {
    static final String ADAPTER = "com.android.systemui.statusbar.phone.ongoingactivity.ongoingchip.OngoingChipAdapter";
    static final Predicate<Object> RECHECK = d -> LiveEligibility.ongoing(d).ok();

    /** The data bound at a position (DZIF: OngoingActivityDataHelper.getDataByIndex). */
    interface Locator { Object at(Object adapter, int position); }

    private static final class Frame {
        final Object adapter, holder, data;
        final int position;
        final List<View> written = new ArrayList<>();
        Frame(Object adapter, Object holder, int position, Object data) {
            this.adapter = adapter; this.holder = holder; this.position = position; this.data = data;
        }
    }
    /** Package-level fail-closed gate; never flatten user icon packs in the default mode. */
    static boolean shouldTreatChipPackage(String pkg, int mode) {
        return pkg != null && mode != NotificationIconPolicy.OFF
                && (mode == NotificationIconPolicy.ALL
                || NotificationIconPolicy.systemService(pkg, false)
                || "com.sec.android.app.clockpackage".equals(pkg));
    }

    private final ArrayDeque<Frame> frames = new ArrayDeque<>();
    private final java.util.WeakHashMap<Object, String> lastBindTrace = new java.util.WeakHashMap<>();
    private final java.util.WeakHashMap<View, ChipIcon> icons = new java.util.WeakHashMap<>();

    /** The actual capsule app icon is outside the notification row's icon hook. */
    private static final class ChipIcon {
        final NowBarIconLease lease = new NowBarIconLease();
        final LiveGlass.Options options = new LiveGlass.Options();
        /** P0A: text and tinted monochrome icon polarity over the composed backdrop. */
        final LiveChipInk ink;
        WeakReference<ImageView> image = new WeakReference<>(null);
        String packageName;
        ChipIcon(LiveGlass glass) {
            ink = new LiveChipInk(glass, this::iconLeased);
            options.onShown = this::syncAll;
            options.onSync = options.onShown;
        }
        void bind(Object data) {
            Object pkg = Reflect.read(data, "mPackageName");
            packageName = pkg instanceof String ? (String) pkg : null;
            ink.owner(data);
        }
        /** The icon belongs to the Now Bar icon lease (its own contrast) for this package. */
        boolean iconLeased() { return shouldTreatChipPackage(packageName, Tuning.get().iconMode); }
        void syncAll(View host, boolean shown) {
            sync(host, shown);
            ink.sync(host, shown);
        }
        void sync(View host, boolean shown) {
            int mode = Tuning.get().iconMode;
            boolean eligible = shouldTreatChipPackage(packageName, mode);
            ImageView target = image.get();
            if (eligible && (target == null || !within(target, host))) {
                View found = NativeIds.find(host, "capsule_item_app_icon");
                target = found instanceof ImageView ? (ImageView) found : null;
                image = new WeakReference<>(target);
            }
            lease.sync(target, shown && eligible, eligible ? packageName : null);
            ink(host, shown);
        }
    }

    /**
     * The chip's label keeps the colour Samsung chose for its own opaque fill; on the glass that fill
     * is gone, so the label follows the status bar's ink instead (the tint the clock of the same
     * window receives from Samsung's DarkIconDispatcher), and gets its own colour back when the glass
     * leaves. No ink known yet: the label is left as Samsung set it.
     */
    private static final java.util.WeakHashMap<View, Integer> inks = new java.util.WeakHashMap<>();
    private static final java.util.WeakHashMap<TextView, android.content.res.ColorStateList> labels = new java.util.WeakHashMap<>();

    static void ink(View host, boolean shown) {
        Integer ink = inks.get(host.getRootView());
        List<TextView> found = new ArrayList<>();
        texts(host, found, 0);
        for (TextView t : found) {
            if (shown && ink != null) {
                if (!labels.containsKey(t)) labels.put(t, t.getTextColors());
                if (t.getCurrentTextColor() != ink) t.setTextColor(ink);
            } else {
                android.content.res.ColorStateList own = labels.remove(t);
                if (own != null) t.setTextColor(own);
            }
        }
    }

    private static void texts(View v, List<TextView> out, int depth) {
        if (v instanceof TextView) { out.add((TextView) v); return; }
        if (!(v instanceof ViewGroup) || depth > 6) return;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) texts(g.getChildAt(i), out, depth + 1);
    }

    /** After the status bar clock's onDarkChanged: its tint is this window's ink. */
    void statusInk(View clock, int tint) {
        View root = clock.getRootView();
        Integer was = inks.put(root, tint);
        if (was != null && was == tint) return;
        for (View h : glass.hosts(LiveSurface.CHIP))
            if (h.getRootView() == root && glass.applied(h)) ink(h, true);
        if (Probe.trace) Probe.log("LIVE_DETAIL_CHIP_INK", "tint=" + Integer.toHexString(tint));
    }
    private final LiveGlass glass;
    private Locator locator;

    LiveChipHooks(LiveGlass glass) {
        this.glass = glass;
        DataLocator lists = new DataLocator(LiveEligibility.DATA);
        locator = lists::at;
    }
    /** The helper Samsung's adapter itself uses; without it only an unambiguous data list is accepted. */
    void setLocator(Locator l) { locator = l; }

    /** Before OngoingChipAdapter.onBindViewHolder(holder, position). */
    void bindStart(Object adapter, Object holder, int position) {
        // A bind whose end was never seen (it threw before our after callback) is dropped.
        while (frames.size() >= 4) frames.removeLast();
        frames.push(new Frame(adapter, holder, position, locator.at(adapter, position)));
    }

    /** After OngoingChipAdapter.setChipBg(ViewGroup, ColorStateList). */
    void chipBackground(Object adapter, View chip) {
        if (chip == null || glass.writing()) return;
        Frame f = frames.peek();
        if (f != null && f.adapter == adapter) { if (!f.written.contains(chip)) f.written.add(chip); return; }
        if (glass.tracked(chip)) {
            LiveGlass.Outcome outcome = glass.rewrite(chip);
            if (Probe.trace) {
                android.graphics.drawable.Drawable background = chip.getBackground();
                Probe.log("LIVE_DETAIL_CHIP_WRITER", "view=" + Integer.toHexString(System.identityHashCode(chip))
                        + " outcome=" + outcome + " background="
                        + (background == null ? "null" : background.getClass().getSimpleName()));
                Probe.liveSurfaceLater(chip, "CHIP", 250);
            }
        }
    }

    /** A task change: every shown chip reads its backdrop now (P0A ink). */
    void backdropChanged() {
        for (ChipIcon icon : new ArrayList<>(icons.values())) if (icon != null) icon.ink.backdropChanged();
    }

    /** Test access to the ink lease of a host. */
    LiveChipInk inkForTest(View host) { ChipIcon icon = icons.get(host); return icon == null ? null : icon.ink; }

    /** After onBindViewHolder; {@code threw}: the original failed, nothing is classified. */
    void bindEnd(Object adapter, Object holder, boolean threw) {
        Frame f = null;
        while (!frames.isEmpty()) {
            Frame top = frames.pop();
            if (top.adapter == adapter && top.holder == holder) { f = top; break; }
        }
        if (f == null) return;
        // The data the holder itself keeps, when it keeps one, is the item actually shown: it
        // wins over the helper index (whose list may hold items the chip adapter does not show,
        // or may reorder independently while Samsung animates its pill).
        Object held = heldData(holder);
        Object data = held != null ? held : f.data;
        LiveEligibility.Verdict verdict = LiveEligibility.ongoing(data);
        // Without it, the data must still be the one at the bound position when the bind ends: a
        // list that changed during the bind gives no trustworthy owner.
        if (threw || (held == null && locator.at(adapter, f.position) != f.data)) verdict = LiveEligibility.Verdict.NO_DATA;
        Set<View> hosts = new LinkedHashSet<>(f.written);
        View item = itemView(holder);
        if (item != null) for (View h : glass.hosts(LiveSurface.CHIP)) if (within(h, item)) hosts.add(h);
        for (View h : hosts) {
            ChipIcon icon = icons.get(h);
            if (icon == null) { icon = new ChipIcon(glass); icons.put(h, icon); }
            icon.bind(verdict.ok() ? data : null);
            glass.offer(h, LiveSurface.CHIP, data, verdict, RECHECK, icon.options);
            if (!glass.applied(h)) icon.syncAll(h, false);
        }
        if (Probe.trace) {
            String signature = verdict + "/" + (held != null ? "holder" : "index")
                    + "/" + System.identityHashCode(data) + "/" + hosts.size();
            if (!signature.equals(lastBindTrace.put(holder, signature)))
                Probe.log("LIVE_DETAIL_CHIP_BIND", "position=" + f.position + " holder="
                        + Integer.toHexString(System.identityHashCode(holder)) + " owner="
                        + Integer.toHexString(System.identityHashCode(data)) + " source="
                        + (held != null ? "holder" : "index") + " verdict=" + verdict + " hosts=" + hosts.size());
            if (item != null) Probe.liveSurfaceLater(item, "CHIP", 300);
        }
    }

    private static final Object NONE = new Object();
    private final java.util.Map<Class<?>, Object> holderFields = new java.util.WeakHashMap<>();
    /**
     * The OngoingActivityData the holder keeps in its single field of that type (resolved once per
     * holder class), or its itemView's tag; null when it keeps none or more than one.
     */
    Object heldData(Object holder) {
        if (holder == null) return null;
        Object member;
        synchronized (holderFields) {
            member = holderFields.get(holder.getClass());
            if (member == null) { member = dataField(holder.getClass()); holderFields.put(holder.getClass(), member); }
        }
        if (member instanceof java.lang.reflect.Field) {
            try {
                Object v = ((java.lang.reflect.Field) member).get(holder);
                if (v != null && LiveEligibility.DATA.equals(v.getClass().getName())) return v;
            } catch (IllegalAccessException | RuntimeException ignored) { }
        }
        View item = itemView(holder);
        Object tag = item == null ? null : item.getTag();
        return tag != null && LiveEligibility.DATA.equals(tag.getClass().getName()) ? tag : null;
    }
    private static Object dataField(Class<?> type) {
        java.lang.reflect.Field found = null;
        for (Class<?> c = type; c != null && !DataLocator.framework(c); c = c.getSuperclass()) {
            java.lang.reflect.Field[] fields;
            try { fields = c.getDeclaredFields(); } catch (LinkageError | RuntimeException e) { continue; }
            for (java.lang.reflect.Field f : fields) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || !LiveEligibility.DATA.equals(f.getType().getName())) continue;
                if (found != null) return NONE;
                found = f;
            }
        }
        if (found == null) return NONE;
        // Access can be refused (hidden-API policy, module/loader rules): then the holder is not
        // read and the helper path stays in charge, as without a data field.
        try { found.setAccessible(true); }
        catch (RuntimeException | LinkageError e) { return NONE; }
        return found;
    }

    static View itemView(Object holder) {
        Object v = Reflect.read(holder, "itemView");
        return v instanceof View ? (View) v : null;
    }
    /** Whether {@code v} is {@code root} or inside it. */
    static boolean within(View v, View root) {
        Object p = v;
        for (int i = 0; i < 32 && p instanceof View; i++) {
            if (p == root) return true;
            p = ((View) p).getParent();
        }
        return false;
    }
    static boolean isGroup(Object o) { return o instanceof ViewGroup; }
}
