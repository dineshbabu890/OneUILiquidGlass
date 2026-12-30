package io.github.igorcv88.oneuiliquidglass.hooks;

import android.app.Notification;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.config.NotificationIconPolicy;
import io.github.igorcv88.oneuiliquidglass.config.NotificationIconStore;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * One card's notification small-icon lease. Resource lookup and PNG decoding run off the main
 * thread; the hot pre-draw path compares only view/drawable identity and the current ink colour.
 * Never walks or replaces a conversation avatar, media art or large notification picture.
 */
final class NotificationIconTreatment {
    private static final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1,
            0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), r -> {
        Thread t = new Thread(r, "OULG-notification-icons"); t.setDaemon(true); return t;
    });
    /** Lazy so pure alpha/source tests do not instantiate the Android main looper. */
    private static final class MainThread {
        static final Handler handler = new Handler(Looper.getMainLooper());
    }
    private static final Set<ImageView> managed = Collections.newSetFromMap(new WeakHashMap<>());
    private static final java.util.Set<String> reported = new java.util.HashSet<>();
    private static final Set<String> entryProbed = Collections.synchronizedSet(new java.util.HashSet<>());
    private static final int SIZE = 128, SAMPLE = 24;
    private static final int CACHE_LIMIT = 48;
    private static final java.util.LinkedHashMap<String, Resolved> sourceCache =
            new java.util.LinkedHashMap<String, Resolved>(CACHE_LIMIT, .75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Resolved> eldest) {
                    return size() > CACHE_LIMIT;
                }
            };
    private static final long SOURCE_RECHECK_MS = 250;
    /**
     * Cards waiting for a source key (main thread only). The status-bar icon of the same
     * notification resolves the same key on the compact worker, and it is bound when the entry is
     * created, before the heads-up row inflates: a card whose own lookup is still queued adopts
     * that result as soon as it is published, instead of showing the original icon until its own
     * task finishes. Weak: an abandoned card never stays reachable through this index.
     */
    private static final java.util.HashMap<String, List<WeakReference<NotificationIconTreatment>>> waiting = new java.util.HashMap<>();
    static int waitingKeysForTest() { return waiting.size(); }
    private static final String[] ENTRY_FIELDS = {"mEntry", "mNotificationEntry", "notificationEntry", "entry"};
    private static final String[] ENTRY_METHODS = {"getEntry", "getNotificationEntry"};
    private static final String[] SBN_METHODS = {"getSbn", "getStatusBarNotification"};
    private static final String[] SBN_FIELDS = {"mSbn", "sbn", "mStatusBarNotification", "statusBarNotification"};

    static boolean managed(ImageView image) { return managed.contains(image); }

    static final class Lease {
        final WeakReference<ImageView> view;
        final Drawable nativeDrawable, background;
        final ColorStateList tint;
        final Drawable installed;
        final ShelfIconTint inkLease = new ShelfIconTint();
        Drawable suppressedBackground;
        int suppressedAlpha;
        int shownInk, targetInk;

        Lease(ImageView v, Drawable replacement, int ink) {
            view = new WeakReference<>(v);
            nativeDrawable = v.getDrawable();
            background = v.getBackground();
            tint = v.getImageTintList();
            installed = replacement;
            v.setImageTintList(null);
            v.setImageDrawable(replacement);
            suppressBackground();
            managed.add(v);
            // Expansion can update ImageView's filter or tint the same drawable in place.
            // Reuse the lease that checks both, including installation's inherited native filter.
            shownInk = targetInk = ink;
            inkLease.apply(v, ink);
        }

        /** Samsung can rebind the white icon disc without replacing the icon drawable. */
        void suppressBackground() {
            ImageView v = view.get();
            if (v == null || v.getDrawable() != installed) return;
            Drawable current = v.getBackground();
            if (current != suppressedBackground) {
                restoreSuppressedBackground();
                suppressedBackground = current;
                suppressedAlpha = current == null ? 255 : current.getAlpha();
            }
            if (current != null && current.getAlpha() != 0) {
                if (Probe.trace) Probe.log("ICON_TREAT_BG_REBOUND", "view=" + Foreground.describe(v)
                        + " alpha=" + current.getAlpha() + " replaced=" + (current != background));
                current.mutate().setAlpha(0);
            }
        }

        private void restoreSuppressedBackground() {
            if (suppressedBackground != null && suppressedBackground.getAlpha() == 0)
                suppressedBackground.setAlpha(suppressedAlpha);
        }

        boolean current() {
            ImageView v = view.get();
            return v != null && v.getDrawable() == installed;
        }

        void tone(int ink) { tone(ink, null, false); }

        void tone(int ink, InkAnimator.Timeline timeline, boolean join) {
            ImageView v = view.get();
            if (v == null || v.getDrawable() != installed) return;
            boolean intact = inkLease.intact(v);
            if (intact && targetInk == ink && (shownInk == ink || timeline != null && timeline.active() && InkAnimator.running(v))) return;
            if (!intact) inkLease.apply(v, shownInk);
            targetInk = ink;
            InkAnimator.run(v, new InkAnimator.Target() {
                @Override public int shown() { return inkLease.intact(v) ? shownInk : ~shownInk; }
                @Override public void show(int color) {
                    inkLease.apply(v, color);
                    shownInk = color;
                }
            }, ink, timeline != null && timeline.active(), null, null, timeline, join);
        }

        void scale(float fraction) {
            if (installed instanceof NotificationGlyphDrawable)
                ((NotificationGlyphDrawable) installed).scale(fraction);
        }

        void restore() {
            ImageView v = view.get();
            if (v == null) return;
            InkAnimator.cancel(v);
            inkLease.restore(v);
            managed.remove(v);
            if (v.getDrawable() == installed) {
                v.setImageDrawable(nativeDrawable);
                if (v.getImageTintList() == null) v.setImageTintList(tint);
            }
            restoreSuppressedBackground();
            suppressedBackground = null;
        }
    }

    /** Samsung's dummy backing view has no icon drawable, so the normal glyph lease skips it. */
    private static final class DummyBackgroundLease {
        final WeakReference<ImageView> view;
        Drawable background;
        int alpha;

        DummyBackgroundLease(ImageView image) { view = new WeakReference<>(image); suppress(); }

        void suppress() {
            ImageView image = view.get();
            if (image == null) return;
            Drawable current = image.getBackground();
            if (current != background) {
                restore();
                background = current;
                alpha = current == null ? 255 : current.getAlpha();
            }
            if (current != null && current.getAlpha() != 0) {
                if (Probe.trace) Probe.log("ICON_TREAT_DUMMY_BG", "view=" + Foreground.describe(image)
                        + " alpha=" + current.getAlpha());
                current.mutate().setAlpha(0);
            }
        }

        void restore() {
            if (background != null && background.getAlpha() == 0) background.setAlpha(alpha);
        }
    }

    static boolean dummyIconBackgroundId(String resourcePackage, String name) {
        return "android".equals(resourcePackage) && "insignificant_icon_dummy_bg".equals(name);
    }

    private static boolean dummyIconBackground(ImageView view) {
        try {
            return dummyIconBackgroundId(view.getResources().getResourcePackageName(view.getId()),
                    view.getResources().getResourceEntryName(view.getId()));
        } catch (RuntimeException e) { return false; }
    }

    static final class Resolved {
        final Bitmap bitmap;
        final String source;
        final boolean officialMatched;
        Resolved(Bitmap bitmap, String source, boolean officialMatched) {
            this.bitmap = bitmap; this.source = source; this.officialMatched = officialMatched;
        }
    }

    private final List<Lease> active = new ArrayList<>();
    private final List<DummyBackgroundLease> dummyBackgrounds = new ArrayList<>();
    private final List<WeakReference<ImageView>> candidates = new ArrayList<>();
    // A row layout/reinflation is the trigger for discovering new icon views. Avoid walking the
    // entire notification view tree on every pre-draw when a template contains no small icon.
    private final View.OnLayoutChangeListener layoutObserver = (view, left, top, right, bottom,
            oldLeft, oldTop, oldRight, oldBottom) -> candidatesDirty = true;
    private boolean candidatesDirty;
    private WeakReference<View> bound = new WeakReference<>(null);
    private Object entry;
    private Object notificationIdentity;
    private String pkg;
    private int selectedMode = -1;
    private long configRevision = -1;
    private boolean pending;
    private Runnable sourceTask;
    /** The key this card's pending lookup resolves (null when not pending). */
    private String pendingKey;
    private Resolved resolved;
    private volatile long revision;
    private String lastSkip;
    private boolean candidatesReported;
    private WeakReference<View> missingRow = new WeakReference<>(null);
    private long nextSourceCheck;
    private final IconRebindGuard rebindGuard = new IconRebindGuard();
    private WeakReference<View> protectedRow = new WeakReference<>(null);
    private long nextGuardRecheck;

    private void skip(String reason) {
        if (Probe.trace && !reason.equals(lastSkip))
            Probe.log("ICON_TREAT_SKIP", "reason=" + reason + " pkg=" + pkg + " mode=" + selectedMode);
        lastSkip = reason;
    }

    /** Called as part of the existing row's pre-draw, without installing an extra watcher. */
    void sync(View row, int mode, boolean lightBackdrop) {
        sync(row, mode, lightBackdrop, null);
    }

    void sync(View row, int mode, boolean lightBackdrop, Integer sharedInk) {
        sync(row, mode, lightBackdrop, sharedInk, null, lightBackdrop);
    }

    void sync(View row, int mode, boolean lightBackdrop, Integer sharedInk,
              InkAnimator.Timeline timeline, boolean previousLight) {
        if (row == null || mode == NotificationIconPolicy.OFF) {
            rebindGuard.reset();
            protectedRow.clear();
            nextGuardRecheck = 0;
            restore(); skip("inactive"); return;
        }
        // Fail closed if Samsung repeatedly replaces our drawable on the same row. On some
        // builds that produces thousands of ImageView writes per second on the UI thread.
        if (protectedRow.get() != row) {
            rebindGuard.reset();
            protectedRow = new WeakReference<>(row);
            nextGuardRecheck = 0;
        }
        long now = SystemClock.uptimeMillis();
        if (rebindGuard.tripped()) {
            // The guard must continue protecting this notification, but Samsung can recycle the
            // same ExpandableNotificationRow for a different key. Recheck only once a second;
            // otherwise a previous notification permanently disables every future icon here.
            if (now < nextGuardRecheck) return;
            nextGuardRecheck = now + 1000;
            Object current = findEntry(row);
            StatusBarNotification latest = findSbn(current);
            if (latest == null) latest = findSbn(row);
            if (latest == null || !rebindGuard.bindNotification(latest.getKey())) return;
            nextSourceCheck = 0;
            if (Probe.trace) Probe.log("ICON_TREAT_REARM", "reason=newNotification pkg=" + latest.getPackageName());
        }
        long currentRevision = ConfigClient.revision();
        if (missingRow.get() == row && now < nextSourceCheck
                && configRevision == -1) return;
        boolean refreshSource = bound.get() != row || selectedMode != mode
                || configRevision != currentRevision || now >= nextSourceCheck;
        Object currentEntry = entry;
        Object currentIdentity = notificationIdentity;
        StatusBarNotification sbn = null;
        if (refreshSource) {
            nextSourceCheck = now + SOURCE_RECHECK_MS;
            currentEntry = findEntry(row);
            sbn = findSbn(currentEntry);
            if (sbn == null) sbn = findSbn(row);
            if (currentEntry == null && sbn == null) {
                restore(); missingRow = new WeakReference<>(row);
                skip("entryUnavailable"); probeEntry(row);
                return;
            }
            if (sbn == null || sbn.getNotification() == null) {
                restore(); missingRow = new WeakReference<>(row);
                skip("sbnUnavailable"); probeEntry(row); return;
            }
            missingRow.clear();
            // Retained rows/entries may receive a different Notification and small icon.
            currentIdentity = sbn.getNotification();
        }
        if (bound.get() != row || entry != currentEntry || selectedMode != mode
                || configRevision != currentRevision || notificationIdentity != currentIdentity) {
            restore();
            bound = new WeakReference<>(row);
            entry = currentEntry;
            notificationIdentity = currentIdentity;
            selectedMode = mode;
            configRevision = currentRevision;
            pkg = sbn.getPackageName();
            rebindGuard.bindNotification(sbn.getKey());
            lastSkip = null;
            candidatesReported = false;
            row.addOnLayoutChangeListener(layoutObserver);
            findCandidates(row);
            schedule(row, sbn, mode);
        }
        if (resolved == null && pending && pendingKey != null) {
            // Another worker (the status-bar icon of this notification) may have published it.
            Resolved shared;
            synchronized (sourceCache) { shared = sourceCache.get(pendingKey); }
            if (shared != null) adopt(shared, "cache", false);
        }
        if (resolved == null) { if (!pending) skip("noSource"); return; }
        if (resolved.bitmap == null) { skip("existingMono"); return; }
        io.github.igorcv88.oneuiliquidglass.glass.Tuning tuning = io.github.igorcv88.oneuiliquidglass.glass.Tuning.get();
        int ink = sharedInk != null ? sharedInk : inkFor(lightBackdrop, tuning);
        int initialInk = timeline != null && timeline.active() ? inkFor(previousLight, tuning) : ink;
        boolean stale = false;
        int rebindings = 0;
        for (Lease l : active) if (!l.current()) { l.restore(); stale = true; rebindings++; }
        if (stale) active.removeIf(l -> !l.current());
        if (rebindGuard.record(now, rebindings)) {
            String offending = pkg;
            restore();
            Probe.log("ICON_TREAT_CIRCUIT_BREAKER", "pkg=" + offending
                    + " rebinds=" + rebindGuard.count() + " windowMs=" + IconRebindGuard.WINDOW_MS);
            return;
        }
        if (candidatesDirty || !candidates.isEmpty() && allCandidatesGone()) findCandidates(row);
        if (candidates.isEmpty()) { skip("noIconView"); return; }
        for (WeakReference<ImageView> ref : candidates) {
            ImageView image = ref.get();
            if (image == null || !image.isAttachedToWindow()) continue;
            if (image.getDrawable() == null && dummyIconBackground(image)) {
                DummyBackgroundLease found = null;
                for (DummyBackgroundLease lease : dummyBackgrounds)
                    if (lease.view.get() == image) { found = lease; break; }
                if (found == null) dummyBackgrounds.add(new DummyBackgroundLease(image));
                else found.suppress();
                continue;
            }
            if (image.getDrawable() == null) continue;
            Lease found = null;
            for (Lease l : active) if (l.view.get() == image) { found = l; break; }
            if (found != null) {
                found.suppressBackground();
                found.tone(ink, timeline, false);
                found.scale(tuning.notificationIconScale);
                continue;
            }
            // A new SystemUI rebind: foreground's old swapped record must not leak into our lease.
            Foreground.glyph(image, false, false);
            NotificationGlyphDrawable replacement = new NotificationGlyphDrawable(resolved.bitmap,
                    tuning.notificationIconScale, image.getDrawable());
            Lease lease = new Lease(image, replacement, initialInk);
            active.add(lease);
            lease.tone(ink, timeline, true);
            if (Probe.trace) Probe.log("ICON_TREAT_APPLIED", "pkg=" + pkg + " source=" + resolved.source
                    + " " + Foreground.describe(image) + " ink=" + Integer.toHexString(ink));
        }
    }

    private static int inkFor(boolean lightBackdrop, io.github.igorcv88.oneuiliquidglass.glass.Tuning tuning) {
        if (tuning.notificationIconInkMode == 1) return tuning.notificationIconFixedInk;
        if (tuning.notificationIconInkMode == 2)
            return lightBackdrop ? tuning.notificationIconLightInk : tuning.notificationIconDarkInk;
        return lightBackdrop ? Color.BLACK : Color.WHITE;
    }

    /** Samsung variants differ in whether their row exposes a field or a getter. */
    static Object findEntry(Object row) {
        for (String name : ENTRY_FIELDS) {
            Object value = Reflect.read(row, name);
            if (value != null) return value;
        }
        for (String name : ENTRY_METHODS) {
            Object value = callOrNull(row, name);
            if (value != null) return value;
        }
        // One UI 9 uses an entry-adapter-backed row. The adapter itself exposes the SBN;
        // the row no longer provides mEntry/getEntry, as confirmed by the device trace.
        Object adapter = Reflect.read(row, "mEntryAdapter");
        if (adapter != null) return adapter;
        return null;
    }

    private static Object callOrNull(Object value, String name) {
        if (value == null) return null;
        // Asked per card several times a second for names this firmware does not have: no exception for a miss.
        java.lang.reflect.Method method = Reflect.method(value.getClass(), name);
        if (method == null) return null;
        try { return method.invoke(value); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { return null; }
    }

    /** A few firmware rows expose SBN directly; prefer it even when an entry wrapper is absent. */
    private static StatusBarNotification findSbn(Object value) {
        if (value instanceof StatusBarNotification) return (StatusBarNotification) value;
        for (String name : SBN_METHODS) {
            Object result = callOrNull(value, name);
            if (result instanceof StatusBarNotification) return (StatusBarNotification) result;
        }
        for (String name : SBN_FIELDS) {
            Object result = Reflect.read(value, name);
            if (result instanceof StatusBarNotification) return (StatusBarNotification) result;
        }
        return null;
    }

    /** Only class/member names, once per firmware row class while trace is explicitly enabled. */
    private static void probeEntry(View row) {
        if (!Probe.trace || !entryProbed.add(row.getClass().getName())) return;
        StringBuilder names = new StringBuilder();
        for (Class<?> c = row.getClass(); c != null && names.length() < 500; c = c.getSuperclass()) {
            try {
                for (Field field : c.getDeclaredFields()) {
                    String name = field.getName().toLowerCase(Locale.ROOT);
                    if (name.contains("entry") || name.contains("sbn") || name.contains("notif")) {
                        if (names.length() > 0) names.append(',');
                        names.append(field.getName());
                        if (names.length() >= 500) break;
                    }
                }
            } catch (RuntimeException | LinkageError ignored) { }
        }
        Probe.log("ICON_TREAT_ENTRY_PROBE", "row=" + row.getClass().getName()
                + " mEntry=" + (Reflect.field(row.getClass(), "mEntry") != null)
                + " getEntry=" + (Reflect.method(row.getClass(), "getEntry") != null)
                + " fields=" + names);
        Object adapter = Reflect.read(row, "mEntryAdapter");
        if (adapter != null) {
            // Restricted to type/member names. An adapter's private fields may differ by build.
            StringBuilder methods = new StringBuilder();
            for (String name : SBN_METHODS) if (Reflect.method(adapter.getClass(), name) != null) {
                if (methods.length() > 0) methods.append(',');
                methods.append(name);
            }
            StringBuilder fields = new StringBuilder();
            for (String name : SBN_FIELDS) if (Reflect.field(adapter.getClass(), name) != null) {
                if (fields.length() > 0) fields.append(',');
                fields.append(name);
            }
            Probe.log("ICON_TREAT_ADAPTER_PROBE", "type=" + adapter.getClass().getName()
                    + " sbnMethods=" + methods + " sbnFields=" + fields);
        }
    }

    private boolean allCandidatesGone() {
        for (WeakReference<ImageView> ref : candidates) {
            ImageView v = ref.get();
            if (v != null && v.isAttachedToWindow()) return false;
        }
        return true;
    }

    private void findCandidates(View root) {
        candidatesDirty = false;
        candidates.clear();
        find(root, root, 0);
        if (Probe.trace && !candidatesReported) {
            candidatesReported = true;
            Probe.log("ICON_TREAT_CANDIDATES", "pkg=" + pkg + " count=" + candidates.size()
                    + " row=" + root.getClass().getSimpleName());
            // Inspect native icon discs without modifying them. Some Samsung notification
            // templates use a background on the icon's parent, not the ImageView itself.
            // Once per binding only; no notification text or bitmap pixels are collected.
            int shown = 0;
            for (WeakReference<ImageView> ref : candidates) {
                ImageView image = ref.get();
                if (image == null || shown++ >= 4) break;
                View parent = image.getParent() instanceof View ? (View) image.getParent() : null;
                Drawable background = image.getBackground();
                Drawable parentBg = parent == null ? null : parent.getBackground();
                Drawable icon = image.getDrawable();
                Probe.log("ICON_TREAT_ROW_ICON_VISUAL", "pkg=" + pkg + " view=" + Foreground.describe(image)
                        + " drawable=" + typeName(icon) + " tint=" + (image.getImageTintList() != null)
                        + " filter=" + (image.getColorFilter() != null)
                        + " background=" + typeName(background)
                        + " bgAlpha=" + (background == null ? -1 : background.getAlpha())
                        + " parentBackground=" + typeName(parentBg)
                        + " parentBgAlpha=" + (parentBg == null ? -1 : parentBg.getAlpha()));
            }
            if (candidates.isEmpty()) surveyImages(root, root, 0, new int[] {0});
        }
    }

    private static String typeName(Drawable drawable) {
        return drawable == null ? "null" : drawable.getClass().getSimpleName();
    }

    private void find(View root, View child, int depth) {
        if (depth > 18 || candidates.size() >= 12) return;
        if (child != root && child.getClass().getName().endsWith("ExpandableNotificationRow")) return;
        if (child instanceof ImageView && Foreground.notificationIconCandidate(child,
                root.getContext().getPackageName()))
            candidates.add(new WeakReference<>((ImageView) child));
        if (child instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) child;
            for (int i = 0; i < g.getChildCount(); i++) find(root, g.getChildAt(i), depth + 1);
        }
    }

    /** Trace-only bounded inventory of resource ids, never bitmap or message contents. */
    private void surveyImages(View root, View child, int depth, int[] count) {
        if (depth > 18 || count[0] >= 12) return;
        if (child != root && child.getClass().getName().endsWith("ExpandableNotificationRow")) return;
        if (child instanceof ImageView) {
            count[0]++;
            Probe.log("ICON_TREAT_VIEW", Foreground.describe(child));
        }
        if (child instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) child;
            for (int i = 0; i < group.getChildCount(); i++)
                surveyImages(root, group.getChildAt(i), depth + 1, count);
        }
    }

    private void schedule(View row, StatusBarNotification sbn, int mode) {
        final String targetPkg = sbn.getPackageName();
        if (!NotificationIconStore.validPackage(targetPkg)) return;
        pkg = targetPkg;
        final Icon smallIcon = sbn.getNotification().getSmallIcon();
        final String cacheKey = sourceKey(targetPkg, sbn.getNotification(), mode, configRevision);
        Resolved cached;
        synchronized (sourceCache) { cached = sourceCache.get(cacheKey); }
        if (cached != null) {
            resolved = cached;
            if (Probe.trace) Probe.log("ICON_TREAT_CACHE", "pkg=" + targetPkg + " source=" + cached.source);
            return;
        }
        // Capture the native icon pixels only on a miss, before the drawable can be rebound.
        int[] shown = null;
        for (WeakReference<ImageView> ref : candidates) {
            ImageView v = ref.get();
            if (v != null && v.getDrawable() != null) { shown = pixels(v.getDrawable(), SAMPLE); break; }
        }
        final int[] snapshot = shown;
        final Context context = row.getContext().getApplicationContext();
        final long ticket = ++revision;
        pending = true;
        pendingKey = cacheKey;
        awaitKey(cacheKey);
        sourceTask = () -> {
            if (revision != ticket) return;
            Resolved next = null;
            boolean eligible = false;
            Resolved early;
            synchronized (sourceCache) { early = sourceCache.get(cacheKey); }
            if (early != null) { MainThread.handler.post(() -> { if (revision == ticket) adopt(early, "cache", true); }); return; }
            try {
                PackageManager pm = context.getPackageManager();
                ApplicationInfo info = pm.getApplicationInfo(targetPkg, 0);
                boolean system = NotificationIconPolicy.systemService(targetPkg,
                        (info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0);
                Drawable official = pm.getApplicationIcon(info);
                boolean match = snapshot != null && sameOfficial(snapshot, pixels(official, SAMPLE));
                // A user's explicitly imported PNG is an opt-in for this specific package,
                // even when the package is not installed as a system application.
                Bitmap user = local(context, targetPkg);
                eligible = user != null || NotificationIconPolicy.eligible(mode, system, match);
                if (user != null) next = new Resolved(user, "user", match);
                else if (eligible) next = resolve(context, targetPkg, official, smallIcon, snapshot, match);
            } catch (PackageManager.NameNotFoundException | RuntimeException | LinkageError e) {
                if (Probe.trace) Probe.log("ICON_TREAT_SOURCE_FAILED", "pkg=" + targetPkg + " error=" + e.getClass().getSimpleName());
            }
            boolean report = eligible && next == null;
            if (revision != ticket) return;
            if (report) reportMissing(context, targetPkg);
            Resolved answer = next;
            if (answer != null && revision == ticket) publish(cacheKey, answer);
            MainThread.handler.post(() -> {
                if (revision != ticket) return;
                sourceTask = null;
                pending = false;
                unwait();
                resolved = answer;
                if (Probe.trace) Probe.log("ICON_TREAT_ROUTE", "pkg=" + targetPkg + " mode=" + mode
                        + " source=" + (answer == null ? report ? "missing" : "preserve" : answer.source)
                        + " officialMatch=" + (answer != null && answer.officialMatched));
                View target = bound.get();
                if (answer != null && target != null) target.invalidate();
            });
        };
        worker.execute(sourceTask);
    }

    static String sourceKey(String pkg, Notification notification, int mode, long configRevision) {
        return pkg + ':' + mode + ':' + configRevision + ':'
                + (notification.getSmallIcon() == null ? "none" : notification.getSmallIcon().toString());
    }

    /** Shared source policy for Samsung's separate status-bar and collapsed-shelf icon views.
     * Must be called on the icon worker, never in a hook or pre-draw callback. */
    static Resolved resolveCompact(Context context, String pkg, Icon smallIcon, int mode,
                                   int[] nativeArtwork, String key) {
        if (!NotificationIconStore.validPackage(pkg)) return null;
        synchronized (sourceCache) {
            Resolved hit = sourceCache.get(key);
            if (hit != null) return hit;
        }
        try {
            PackageManager pm = context.getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            boolean system = NotificationIconPolicy.systemService(pkg,
                    (info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0);
            Drawable official = pm.getApplicationIcon(info);
            boolean match = nativeArtwork != null && sameOfficial(nativeArtwork, pixels(official, SAMPLE));
            Bitmap custom = local(context, pkg);
            Resolved answer = custom != null ? new Resolved(custom, "user", match)
                    : NotificationIconPolicy.eligible(mode, system, match)
                    ? resolve(context, pkg, official, smallIcon, nativeArtwork, match) : null;
            if (answer != null) publish(key, answer);
            return answer;
        } catch (PackageManager.NameNotFoundException | RuntimeException | LinkageError e) {
            if (Probe.trace) Probe.log("ICON_TREAT_COMPACT_SOURCE_FAILED", "pkg=" + pkg
                    + " error=" + e.getClass().getSimpleName());
            return null;
        }
    }

    private static void reportMissing(Context context, String pkg) {
        synchronized (reported) { if (!reported.add(pkg)) return; }
        try { context.getContentResolver().call(Uri.parse("content://" + Config.AUTHORITY),
                "reportMissingNotificationIcon", pkg, null); }
        catch (RuntimeException e) { if (Probe.trace) Probe.error("ICON_TREAT_REPORT_FAILED", e); }
    }

    /** Official mono, small-icon glyph, native transparent glyph, then the bundled library. */
    private static Resolved resolve(Context context, String pkg, Drawable official,
                                    Icon smallIcon, int[] shown, boolean matched) {
        if (official instanceof AdaptiveIconDrawable) {
            Drawable mono = ((AdaptiveIconDrawable) official).getMonochrome();
            if (mono != null) {
                Bitmap mask = mask(mono, false);
                if (mask != null) return new Resolved(mask, "officialMono", matched);
            }
        }
        if (smallIcon != null) {
            try {
                Drawable small = smallIcon.loadDrawable(context);
                Bitmap mask = mask(small, true);
                if (mask != null) return new Resolved(mask, "smallIcon", matched);
            } catch (RuntimeException | LinkageError e) {
                if (Probe.trace) Probe.log("ICON_TREAT_SMALL_FAILED", "pkg=" + pkg + " error=" + e.getClass().getSimpleName());
            }
        }
        if (shown != null && Foreground.oneColourGlyph(shown) != 0) {
            // Existing transparent glyph: already well integrated. No replacement and no missing report.
            return new Resolved(null, "existingMono", matched);
        }
        Bitmap bundled = builtIn(context, pkg);
        return bundled == null ? null : new Resolved(bundled, "library", matched);
    }

    private static Bitmap local(Context context, String pkg) {
        try (InputStream in = context.getContentResolver().openInputStream(NotificationIconStore.uri(Config.AUTHORITY, pkg))) {
            return in == null ? null : bitmapMask(in);
        } catch (IOException | RuntimeException e) { return null; }
    }

    private static Bitmap builtIn(Context context, String pkg) {
        try {
            Context app = context.createPackageContext("io.github.igorcv88.oneuiliquidglass", 0);
            try (InputStream in = app.getAssets().open("notification_icons/" + pkg + ".png")) { return bitmapMask(in); }
        } catch (PackageManager.NameNotFoundException | IOException | RuntimeException e) { return null; }
    }

    private static Bitmap bitmapMask(InputStream in) {
        Bitmap original = BitmapFactory.decodeStream(in);
        if (original == null) return null;
        try {
            Bitmap scaled = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
            float factor = Math.min(SIZE / (float) original.getWidth(),
                    SIZE / (float) original.getHeight());
            float width = original.getWidth() * factor, height = original.getHeight() * factor;
            Canvas canvas = new Canvas(scaled);
            canvas.drawBitmap(original, null, new android.graphics.RectF((SIZE - width) / 2,
                    (SIZE - height) / 2, (SIZE + width) / 2, (SIZE + height) / 2),
                    new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
            Bitmap normalized = whiteMask(scaled);
            scaled.recycle();
            return normalized;
        } finally { original.recycle(); }
    }

    private static Bitmap mask(Drawable d, boolean requireSmallSilhouette) {
        if (d == null) return null;
        int[] px = pixels(d, SIZE);
        if (px == null || requireSmallSilhouette && !silhouette(px)) return null;
        return whiteMask(px, SIZE);
    }

    private static Bitmap whiteMask(Bitmap source) {
        int[] px = new int[source.getWidth() * source.getHeight()];
        source.getPixels(px, 0, source.getWidth(), 0, 0, source.getWidth(), source.getHeight());
        return whiteMask(px, source.getWidth());
    }

    private static Bitmap whiteMask(int[] pixels, int width) {
        int[] mono = new int[pixels.length];
        for (int i = 0; i < pixels.length; i++) mono[i] = (pixels[i] & 0xff000000) | 0x00ffffff;
        return Bitmap.createBitmap(mono, width, pixels.length / width, Bitmap.Config.ARGB_8888);
    }

    private static int[] pixels(Drawable d, int size) {
        if (d == null) return null;
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Drawable copy = d.getConstantState() == null ? d : d.getConstantState().newDrawable().mutate();
        android.graphics.Rect bounds = copy.copyBounds();
        try {
            copy.setBounds(0, 0, size, size);
            copy.draw(new Canvas(b));
            int[] px = new int[size * size];
            b.getPixels(px, 0, size, 0, 0, size, size);
            return px;
        } catch (RuntimeException | LinkageError e) { return null; }
        finally { copy.setBounds(bounds); b.recycle(); }
    }

    /** Reject opaque backgrounds and circular full-disc icons (no useful alpha silhouette). */
    static boolean silhouette(int[] pixels) {
        if (pixels == null || pixels.length == 0) return false;
        int clear = 0, covered = 0;
        for (int c : pixels) { if ((c >>> 24) < 26) clear++; if ((c >>> 24) >= 128) covered++; }
        return clear * 100 >= pixels.length * 15 && covered * 100 >= pixels.length * 3
                && covered * 100 <= pixels.length * 65;
    }

    /** High-confidence exact-source comparison: uncertain matches leave user icon packs alone. */
    static boolean sameOfficial(int[] shown, int[] official) {
        if (shown == null || official == null || shown.length != official.length) return false;
        long difference = 0;
        for (int i = 0; i < shown.length; i++) {
            int a = shown[i], b = official[i];
            difference += Math.abs((a >>> 24) - (b >>> 24));
            difference += Math.abs((a >> 16 & 255) - (b >> 16 & 255));
            difference += Math.abs((a >> 8 & 255) - (b >> 8 & 255));
            difference += Math.abs((a & 255) - (b & 255));
        }
        return difference <= shown.length * 4L * 5L;
    }

    /** Worker side: cache the answer and hand it to every card waiting for the key. */
    static void publish(String key, Resolved answer) {
        synchronized (sourceCache) { sourceCache.put(key, answer); }
        try { MainThread.handler.post(() -> deliver(key, answer)); }
        catch (RuntimeException | LinkageError ignored) { /* no main looper (host tests) */ }
    }
    /** Main thread: every card still waiting for the key takes the answer and redraws once. */
    static void deliver(String key, Resolved answer) {
        List<WeakReference<NotificationIconTreatment>> list = waiting.remove(key);
        if (list == null) return;
        for (WeakReference<NotificationIconTreatment> ref : list) {
            NotificationIconTreatment t = ref.get();
            if (t != null && t.pending && key.equals(t.pendingKey)) t.adopt(answer, "published", true);
        }
    }
    private void awaitKey(String key) {
        List<WeakReference<NotificationIconTreatment>> list = waiting.get(key);
        if (list == null) waiting.put(key, list = new java.util.ArrayList<>(2));
        list.removeIf(r -> r.get() == null || r.get() == this);
        list.add(new WeakReference<>(this));
    }
    private void unwait() {
        String key = pendingKey;
        pendingKey = null;
        if (key == null) return;
        List<WeakReference<NotificationIconTreatment>> list = waiting.get(key);
        if (list == null) return;
        list.removeIf(r -> r.get() == null || r.get() == this);
        if (list.isEmpty()) waiting.remove(key);
    }
    /** Tests: this card waits for {@code key} as schedule() leaves it on a cache miss. */
    void pendForTest(String key) { revision++; pending = true; pendingKey = key; awaitKey(key); }
    boolean pendingForTest() { return pending; }
    Resolved resolvedForTest() { return resolved; }
    /** A source another lookup produced: this card's own queued lookup is dropped. */
    private void adopt(Resolved answer, String how, boolean redraw) {
        revision++;
        if (sourceTask != null) worker.remove(sourceTask);
        sourceTask = null;
        pending = false;
        unwait();
        resolved = answer;
        if (Probe.trace) Probe.log("ICON_TREAT_ADOPTED", "pkg=" + pkg + " source=" + answer.source + " via=" + how);
        View target = redraw ? bound.get() : null;
        if (target != null) target.invalidate();
    }

    void restore() {
        if (entry == null && bound.get() == null && active.isEmpty() && dummyBackgrounds.isEmpty() && !pending) return;
        revision++;
        if (sourceTask != null) worker.remove(sourceTask);
        sourceTask = null;
        unwait();
        for (Lease lease : active) lease.restore();
        for (DummyBackgroundLease lease : dummyBackgrounds) lease.restore();
        dummyBackgrounds.clear();
        active.clear(); candidates.clear();
        View root = bound.get();
        if (root != null) root.removeOnLayoutChangeListener(layoutObserver);
        candidatesDirty = false;
        bound.clear(); entry = null; notificationIdentity = null; pkg = null;
        selectedMode = -1; configRevision = -1; resolved = null; pending = false;
    }
}
