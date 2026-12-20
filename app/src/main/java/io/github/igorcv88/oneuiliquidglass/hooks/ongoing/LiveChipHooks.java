package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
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

    private final WeakHashMap<View, Integer> statusInks = new WeakHashMap<>();
    private final WeakHashMap<View, Boolean> primaryInkSeen = new WeakHashMap<>();

    /** The actual capsule app icon is outside the notification row's icon hook. */
    private final class ChipIcon {
        final NowBarIconLease lease = new NowBarIconLease();
        final LiveGlass.Options options = new LiveGlass.Options();
        WeakReference<ImageView> image = new WeakReference<>(null);
        String packageName;
        String identityKey;
        final Map<TextView, TextLease> texts = new WeakHashMap<>();
        final Map<ImageView, IconTintLease> tintedIcons = new WeakHashMap<>();

        ChipIcon() {
            options.onShown = this::syncAll;
            options.onSync = options.onShown;
        }
        void bind(Object data) {
            Object pkg = Reflect.read(data, "mPackageName");
            packageName = pkg instanceof String ? (String) pkg : null;
            identityKey = LiveForegroundHandoff.identityKey(data);
        }
        void syncAll(View host, boolean shown) {
            Integer ink = shown ? statusInkFor(host) : null;
            if (shown && ink != null && handoff != null && identityKey != null) {
                handoff.recordChip(identityKey, ink);
            }
            int mode = Tuning.get().iconMode;
            boolean eligible = shouldTreatChipPackage(packageName, mode);
            ImageView target = findIcon(host);
            if (shown && eligible) {
                int targetInk = ink != null ? ink : Color.WHITE;
                if (lease.currentTarget() == target) {
                    releaseIconTints();
                    lease.syncExternalInk(target, true, packageName, targetInk);
                } else if (tintedIcons.containsKey(target) && lease.isRejected(target, packageName)) {
                    syncTintedIcon(target, true, ink);
                } else {
                    releaseIconTint(target);
                    lease.syncExternalInk(target, true, packageName, targetInk);
                    if (lease.currentTarget() == target) {
                        releaseIconTints();
                    } else {
                        syncTintedIcon(target, true, ink);
                    }
                }
            } else {
                lease.restore();
                syncTintedIcon(target, shown, ink);
            }
            syncTexts(host, shown, ink);
        }
        private ImageView findIcon(View host) {
            ImageView target = image.get();
            if (target == null || !within(target, host)) {
                View found = NativeIds.find(host, "capsule_item_app_icon");
                target = found instanceof ImageView ? (ImageView) found : null;
                image = new WeakReference<>(target);
            }
            return target;
        }
        private void syncTexts(View host, boolean shown, Integer ink) {
            if (!shown || ink == null) {
                releaseTexts();
                return;
            }
            List<TextView> found = new ArrayList<>();
            collectTexts(host, found, 0);
            for (TextView t : found) {
                TextLease s = texts.get(t);
                if (s == null || t.getCurrentTextColor() != s.applied) {
                    int c = t.getCurrentTextColor();
                    if (!isNeutralColor(c)) {
                        texts.remove(t);
                        continue;
                    }
                    s = new TextLease(t.getTextColors(), ink);
                    texts.put(t, s);
                }
                s.applied = ink;
                if (t.getCurrentTextColor() != ink) t.setTextColor(ink);
            }
        }
        private void syncTintedIcon(ImageView target, boolean shown, Integer ink) {
            if (!shown || ink == null || target == null) {
                releaseIconTints();
                return;
            }
            Drawable d = target.getDrawable();
            if (d == null || d instanceof AdaptiveIconDrawable || d instanceof BitmapDrawable) {
                releaseIconTint(target);
                return;
            }
            PorterDuff.Mode mode = target.getImageTintMode();
            if (mode != null && mode != PorterDuff.Mode.SRC_IN && mode != PorterDuff.Mode.SRC_ATOP) {
                releaseIconTint(target);
                return;
            }
            IconTintLease s = tintedIcons.get(target);
            if (s == null || s.applied == null || target.getImageTintList() != s.applied) {
                ColorStateList tint = target.getImageTintList();
                if (tint == null || !isNeutralColor(tint.getDefaultColor())) {
                    tintedIcons.remove(target);
                    return;
                }
                s = new IconTintLease(tint);
                tintedIcons.put(target, s);
            }
            if (s.applied == null || s.applied.getDefaultColor() != ink) {
                ColorStateList mine = ColorStateList.valueOf(ink);
                s.applied = mine;
                target.setImageTintList(mine);
            }
        }
        private void releaseTexts() {
            for (Map.Entry<TextView, TextLease> e : texts.entrySet()) {
                TextView t = e.getKey();
                TextLease s = e.getValue();
                if (t != null && t.getCurrentTextColor() == s.applied) t.setTextColor(s.nativeColors);
            }
            texts.clear();
        }
        private void releaseIconTints() {
            for (Map.Entry<ImageView, IconTintLease> e : tintedIcons.entrySet()) {
                ImageView i = e.getKey();
                IconTintLease s = e.getValue();
                if (i != null && s.applied != null && i.getImageTintList() == s.applied) i.setImageTintList(s.nativeTint);
            }
            tintedIcons.clear();
        }
        private void releaseIconTint(ImageView target) {
            IconTintLease s = tintedIcons.remove(target);
            if (s != null && s.applied != null && target.getImageTintList() == s.applied)
                target.setImageTintList(s.nativeTint);
        }
    }

    private static final class TextLease {
        final ColorStateList nativeColors;
        int applied;
        TextLease(ColorStateList nativeColors, int applied) {
            this.nativeColors = nativeColors;
            this.applied = applied;
        }
    }

    private static final class IconTintLease {
        final ColorStateList nativeTint;
        ColorStateList applied;
        IconTintLease(ColorStateList nativeTint) { this.nativeTint = nativeTint; }
    }

    /** Neutral (achromatic) colours follow status bar ink; semantic/branded colours are preserved. */
    static boolean isNeutralColor(int color) {
        int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) <= 28;
    }

    static void collectTexts(View v, List<TextView> out, int depth) {
        if (v instanceof TextView) { out.add((TextView) v); return; }
        if (!(v instanceof ViewGroup) || depth > 6) return;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) collectTexts(g.getChildAt(i), out, depth + 1);
    }

    Integer statusInkFor(View host) {
        return host == null ? null : statusInks.get(host.getRootView());
    }

    /** Effective status bar ink received from DarkIconDispatcher (QSClockIndicatorView, Clock, etc.). */
    void statusInk(View source, int tint, boolean primary) {
        if (source == null || (tint >>> 24) == 0) return;
        View root = source.getRootView();
        if (primary) primaryInkSeen.put(root, Boolean.TRUE);
        else if (Boolean.TRUE.equals(primaryInkSeen.get(root))) return;
        Integer was = statusInks.put(root, tint);
        if (was != null && was == tint) return;
        for (View h : glass.hosts(LiveSurface.CHIP)) {
            if (h.getRootView() == root && glass.applied(h)) {
                ChipIcon icon = icons.get(h);
                if (icon != null) icon.syncAll(h, true);
            }
        }
        if (Probe.trace) Probe.log("LIVE_DETAIL_CHIP_INK", "tint=" + Integer.toHexString(tint) + " primary=" + primary);
    }

    private final LiveGlass glass;
    private final LiveForegroundHandoff handoff;
    private Locator locator;

    LiveChipHooks(LiveGlass glass) {
        this(glass, null);
    }

    LiveChipHooks(LiveGlass glass, LiveForegroundHandoff handoff) {
        this.glass = glass;
        this.handoff = handoff;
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
            ChipIcon icon = icons.get(chip);
            if (icon != null) {
                io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable g = glass.glassOf(chip);
                icon.syncAll(chip, g != null && g.showsGlass());
            }
            if (Probe.trace) {
                android.graphics.drawable.Drawable background = chip.getBackground();
                Probe.log("LIVE_DETAIL_CHIP_WRITER", "view=" + Integer.toHexString(System.identityHashCode(chip))
                        + " outcome=" + outcome + " background="
                        + (background == null ? "null" : background.getClass().getSimpleName()));
                Probe.liveSurfaceLater(chip, "CHIP", 250);
            }
        }
    }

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
            if (icon == null) { icon = new ChipIcon(); icons.put(h, icon); }
            icon.bind(verdict.ok() ? data : null);
            glass.offer(h, LiveSurface.CHIP, data, verdict, RECHECK, icon.options);
            io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable g = glass.glassOf(h);
            icon.syncAll(h, g != null && g.showsGlass());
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
