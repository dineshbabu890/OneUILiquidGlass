package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import android.content.res.ColorStateList;
import android.graphics.PorterDuff;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable;
import io.github.igorcv88.oneuiliquidglass.glass.ShadeTone;

/**
 * P0A: foreground lease of one unlocked live-update chip on its own region (L1). Native colours are
 * Samsung's (dark #252525 on a light declared fill, InstallerX/Core Patch device log 14/12): over a
 * dark app the region shows the app, not the fill, and that ink vanished. The text and a tinted
 * monochrome app icon get the opposite pole together when {@link LiveChipContrast} says the native
 * ink fails over the composed backdrop, and get their exact native ColorStateLists back otherwise.
 *
 * <ul>
 * <li>Only neutral foregrounds are leased: a coloured text or tint (a recording dot, a branded
 * timer) and untinted/multicolour icons are never touched. An icon held by the chip's
 * {@link NowBarIconLease} stays with that lease.</li>
 * <li>Sampling is a fresh one-shot capture that excludes the status bar window (the pill never
 * measures itself): on the first frame shown, on a task change, and at most once per
 * {@link #PERIOD_MS} while shown. Never per frame.</li>
 * <li>Samsung recreates the TextView between binds and may write colours late; while the opposite
 * ink is leased each frame re-checks the few views of the chip, re-saving any colour Samsung wrote
 * as the new native one.</li>
 * <li>Restored on hide, native fallback, gate off, detach, owner change and failure. Without a
 * reading the native ink stays (today's behaviour), never a guessed one.</li>
 * </ul>
 * Logs carry luminance, contrast and counts only, never notification text.
 */
final class LiveChipInk {
    /** Fresh capture of the area behind the host, {mean, p90, r, g, b}; returns a cancel. */
    interface Sampler { Runnable sample(View host, Consumer<float[]> reading); }

    static final long PERIOD_MS = 1000;
    /** Period once the same decision held for {@link #STABLE_READINGS} readings in a row. */
    static final long SETTLED_PERIOD_MS = 3000;
    static final int STABLE_READINGS = 3;
    /** A hide shorter than this re-shows with the last decision until the fresh reading lands. */
    static final long CARRY_MS = 3000;
    private static final long RETRY_MS = 48;
    static final String ICON_ID = "capsule_item_app_icon";

    private final LiveGlass glass;
    private final Sampler sampler;
    private final BooleanSupplier iconOwned;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    /** Samsung's capsule icon by resource entry name; replaceable in tests (no SystemUI ids there). */
    java.util.function.Function<View, View> iconLookup = v -> NativeIds.find(v, ICON_ID);
    private WeakReference<View> host = new WeakReference<>(null);
    private WeakReference<Object> owner = new WeakReference<>(null);
    private LiveGlassDrawable drawable;
    private boolean shown;
    /** Opposite ink leased now. Null: no reading yet. */
    private Boolean swapped;
    private long nextSample;
    private int generation, stable;
    /** Last committed decision of a hidden chip (same owner), to avoid a native-ink flash on re-show. */
    private boolean carried;
    private long carriedAt = Long.MIN_VALUE / 2;
    private WeakReference<Object> carriedOwner = new WeakReference<>(null);
    private Runnable cancel;
    private final Map<TextView, TextLease> texts = new WeakHashMap<>();
    private final Map<ImageView, IconLease> icons = new WeakHashMap<>();

    private static final class TextLease {
        final ColorStateList nativeColors;
        int applied;
        TextLease(ColorStateList nativeColors, int applied) { this.nativeColors = nativeColors; this.applied = applied; }
    }
    private static final class IconLease {
        final ColorStateList nativeTint;
        ColorStateList applied;
        IconLease(ColorStateList nativeTint) { this.nativeTint = nativeTint; }
    }

    LiveChipInk(LiveGlass glass, BooleanSupplier iconOwned) {
        this(glass, iconOwned, ShadeTone::measureSampleTransient);
    }

    LiveChipInk(LiveGlass glass, BooleanSupplier iconOwned, Sampler sampler) {
        this.glass = glass;
        this.iconOwned = iconOwned;
        this.sampler = sampler;
    }

    /** The bound data; a different owner starts from native with a fresh reading. */
    void owner(Object data) {
        if (owner.get() == data) return;
        owner = new WeakReference<>(data);
        View v = host.get();
        stop();
        carried = false;
        if (v != null && shown) sync(v, true);
    }

    /** LiveGlass onShown/onSync: every frame of a classified chip, so this stays cheap. */
    void sync(View v, boolean glassShown) {
        LiveGlassDrawable g = glass.glassOf(v);
        shown = glassShown;
        if (!active(v, g)) { stop(); return; }
        if (host.get() != v || drawable != g) {
            stop();
            host = new WeakReference<>(v);
            drawable = g;
            shown = glassShown;
            if (carried && carriedOwner.get() == owner.get() && carriedOwner.get() != null
                    && SystemClock.uptimeMillis() - carriedAt < CARRY_MS) swapped = Boolean.TRUE;
            carried = false;
        }
        if (Boolean.TRUE.equals(swapped)) enforce(v);
        if (SystemClock.uptimeMillis() >= nextSample) sample();
    }

    /** A task change moved what is behind the chip: read it now instead of at the next period. */
    void backdropChanged() {
        View v = host.get();
        if (!active(v, drawable)) return;
        nextSample = 0;
        stable = 0;
        main.removeCallbacks(tick);
        main.post(tick);
    }

    boolean swappedForTest() { return Boolean.TRUE.equals(swapped); }

    private boolean active(View v, LiveGlassDrawable g) {
        return v != null && g != null && shown && glass.glassOf(v) == g && g.showsGlass()
                && v.isAttachedToWindow() && v.isShown() && glass.allows(LiveSurface.CHIP);
    }

    private void tick() {
        View v = host.get();
        if (!active(v, drawable)) { stop(); return; }
        sample();
    }

    private void sample() {
        View v = host.get();
        if (!active(v, drawable)) { stop(); return; }
        main.removeCallbacks(tick);
        if (v.getWidth() <= 0 || v.getHeight() <= 0 || LiveGlass.accumulatedAlpha(v) < .2f) {
            nextSample = SystemClock.uptimeMillis() + RETRY_MS;
            main.postDelayed(tick, RETRY_MS);
            return;
        }
        if (cancel != null) cancel.run();
        long period = stable >= STABLE_READINGS ? SETTLED_PERIOD_MS : PERIOD_MS;
        nextSample = SystemClock.uptimeMillis() + period;
        final int request = ++generation;
        cancel = sampler.sample(v, reading -> {
            View current = host.get();
            if (request != generation || current != v || !active(current, drawable)) return;
            decide(current, reading);
        });
        // The status bar need not redraw when the app under it changes: the period is a timer.
        main.postDelayed(tick, period);
    }

    private void decide(View v, float[] reading) {
        Integer ink = nativeInk(v);
        if (ink == null) { release(); return; }
        int tint = drawable.currentTint();
        float[] composed = LiveChipContrast.composed(reading, tint);
        Boolean before = swapped;
        boolean swap = LiveChipContrast.swap(ink, composed, Boolean.TRUE.equals(before));
        if (composed == null) {
            if (Probe.trace) Probe.log("LIVE_CHIP_INK", "host=" + Integer.toHexString(System.identityHashCode(v))
                    + " reading=unusable kept=" + swap);
        } else {
            stable = Boolean.valueOf(swap).equals(before) ? stable + 1 : 0;
            swapped = swap;
        }
        if (swap) enforce(v);
        else release();
        if (Probe.trace && composed != null && !Boolean.valueOf(swap).equals(before))
            Probe.log("LIVE_CHIP_INK", "host=" + Integer.toHexString(System.identityHashCode(v))
                    + String.format(Locale.ROOT, " meanY=%.3f brightY=%.3f tintA=%d", composed[0], composed[1], tint >>> 24)
                    + " native=" + (LiveChipContrast.light(ink) ? "light" : "dark")
                    + String.format(Locale.ROOT, " own=%.2f other=%.2f",
                            LiveChipContrast.worst(ink, composed), LiveChipContrast.worst(LiveChipContrast.opposite(ink), composed))
                    + " swapped=" + swap + " texts=" + texts.size() + " icon=" + !icons.isEmpty());
    }

    /** Native ink of the chip: its first neutral text, else its tinted icon. Null: nothing to lease. */
    private Integer nativeInk(View v) {
        Integer[] found = {null};
        visitTexts(v, t -> {
            if (found[0] != null) return;
            int c = nativeTextColor(t);
            if (LiveChipContrast.neutral(c)) found[0] = c;
        });
        if (found[0] != null) return found[0];
        ImageView icon = icon(v);
        if (icon == null) return null;
        ColorStateList tint = nativeTint(icon);
        return tint == null ? null : tint.getDefaultColor();
    }

    private int nativeTextColor(TextView t) {
        TextLease s = texts.get(t);
        if (s != null && t.getCurrentTextColor() == s.applied) return s.nativeColors.getDefaultColor();
        return t.getCurrentTextColor();
    }
    private ColorStateList nativeTint(ImageView icon) {
        IconLease s = icons.get(icon);
        if (s != null && s.applied != null && icon.getImageTintList() == s.applied) return s.nativeTint;
        return icon.getImageTintList();
    }

    /** Lease the opposite ink on every eligible view; re-save a colour Samsung wrote meanwhile. */
    private void enforce(View v) {
        Integer ink = nativeInk(v);
        if (ink == null) { release(); return; }
        boolean nativeLight = LiveChipContrast.light(ink);
        int target = LiveChipContrast.opposite(ink);
        visitTexts(v, t -> {
            TextLease s = texts.get(t);
            if (s == null || t.getCurrentTextColor() != s.applied) {
                // First lease, or Samsung wrote after us: what is there now is native.
                int c = t.getCurrentTextColor();
                if (!LiveChipContrast.neutral(c) || LiveChipContrast.light(c) != nativeLight) {
                    texts.remove(t);
                    return;
                }
                s = new TextLease(t.getTextColors(), target);
                texts.put(t, s);
            }
            s.applied = target;
            if (t.getCurrentTextColor() != target) t.setTextColor(target);
        });
        ImageView icon = icon(v);
        if (icon != null) {
            IconLease s = icons.get(icon);
            if (s == null || s.applied == null || icon.getImageTintList() != s.applied) {
                ColorStateList tint = icon.getImageTintList();
                if (tint == null || !LiveChipContrast.neutral(tint.getDefaultColor())
                        || LiveChipContrast.light(tint.getDefaultColor()) != nativeLight) {
                    icons.remove(icon);
                    icon = null;
                } else {
                    s = new IconLease(tint);
                    icons.put(icon, s);
                }
            }
            if (icon != null && (s.applied == null || s.applied.getDefaultColor() != target)) {
                ColorStateList mine = ColorStateList.valueOf(target);
                s.applied = mine;
                icon.setImageTintList(mine);
            }
        }
    }

    /** A tinted monochrome app icon not held by the chip's icon lease, or null. */
    private ImageView icon(View v) {
        if (iconOwned.getAsBoolean()) return null;
        View found = iconLookup.apply(v);
        if (!(found instanceof ImageView)) return null;
        ImageView image = (ImageView) found;
        Drawable d = image.getDrawable();
        if (d == null || d instanceof AdaptiveIconDrawable || d instanceof BitmapDrawable) return null;
        ColorStateList tint = nativeTint(image);
        if (tint == null || !LiveChipContrast.neutral(tint.getDefaultColor())) return null;
        PorterDuff.Mode mode = image.getImageTintMode();
        if (mode != null && mode != PorterDuff.Mode.SRC_IN && mode != PorterDuff.Mode.SRC_ATOP) return null;
        return image;
    }

    private static void visitTexts(View v, Consumer<TextView> visit) {
        if (v instanceof TextView) { visit.accept((TextView) v); return; }
        if (!(v instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) visitTexts(g.getChildAt(i), visit);
    }

    /** Native ColorStateLists back, unless Samsung wrote another colour after us. */
    private void release() {
        for (Map.Entry<TextView, TextLease> e : texts.entrySet()) {
            TextView t = e.getKey();
            TextLease s = e.getValue();
            if (t != null && t.getCurrentTextColor() == s.applied) t.setTextColor(s.nativeColors);
        }
        texts.clear();
        for (Map.Entry<ImageView, IconLease> e : icons.entrySet()) {
            ImageView i = e.getKey();
            IconLease s = e.getValue();
            if (i != null && s.applied != null && i.getImageTintList() == s.applied) i.setImageTintList(s.nativeTint);
        }
        icons.clear();
    }

    /** Ends the lease: no pending reading, native colours, the next show samples at once. */
    void stop() {
        if (Boolean.TRUE.equals(swapped) && host.get() != null) {
            carried = true;
            carriedAt = SystemClock.uptimeMillis();
            carriedOwner = new WeakReference<>(owner.get());
        }
        stable = 0;
        generation++;
        main.removeCallbacks(tick);
        if (cancel != null) { cancel.run(); cancel = null; }
        release();
        swapped = null;
        nextSample = 0;
        drawable = null;
        host.clear();
    }
}
