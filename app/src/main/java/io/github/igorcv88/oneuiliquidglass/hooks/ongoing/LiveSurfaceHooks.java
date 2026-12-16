package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import android.content.Context;
import android.content.res.ColorStateList;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import java.lang.reflect.Method;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.BackgroundBlurBridge;

/**
 * Installs the four ongoing surfaces (laudo 02/11/2026) from HeadsUpHooks, which already owns the
 * SystemUI entry and the config client; no second registration. Each surface resolves its own
 * exact members and installs independently: a missing member or a failing callback keeps that
 * surface native without touching the others. ToastPresenter is scoped to classified text toasts.
 */
public final class LiveSurfaceHooks {
    /** Failures of one surface's callbacks before it is put back to native for the process. */
    static final int FAILURE_BUDGET = 3;

    private final ClassLoader loader;
    private final BooleanSupplier master;
    private final Consumer<Context> config;
    private final HookSite site;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<LiveSurface, Integer> failures = new EnumMap<>(LiveSurface.class);
    private final Set<LiveSurface> broken = EnumSet.noneOf(LiveSurface.class);
    private final Set<LiveSurface> available = EnumSet.noneOf(LiveSurface.class);
    final LiveGlass glass;
    final LiveChipHooks chips;
    final LiveCardHooks cards;
    final NowBarHooks nowBar;
    final ToastHooks toasts;
    final LiveRemovalDiagnostics removals;
    final LiveAdmissionDiagnostics admissions;
    private boolean environment;

    public LiveSurfaceHooks(ClassLoader loader, BooleanSupplier master, Consumer<Context> config) {
        this(loader, master, config, new XposedHookSite(), null, null);
    }

    LiveSurfaceHooks(ClassLoader loader, BooleanSupplier master, Consumer<Context> config, HookSite site,
                     LiveGlass.Blur blur, LiveGlass.Policy policy) {
        this.loader = loader;
        this.master = master;
        this.config = config;
        this.site = site;
        glass = new LiveGlass(blur != null ? blur : new CompositorBlur(), this::allows, policy != null ? policy : LiveSurfaceHooks::glassAllowed);
        chips = new LiveChipHooks(glass);
        cards = new LiveCardHooks(glass);
        nowBar = new NowBarHooks(glass, site);
        toasts = new ToastHooks(glass);
        removals = new LiveRemovalDiagnostics(loader, site, glass, nowBar, main);
        admissions = new LiveAdmissionDiagnostics(loader, site);
        nowBar.setInstaller(this::installPlugin);
    }

    @FunctionalInterface public interface CardContrast {
        boolean update(View root, View host, boolean shown, CardInk icon);
    }

    /** The Clock card's existing verified monochrome lease, driven by the card tone. */
    public interface CardInk {
        android.widget.ImageView currentTarget();
        Object binding();
        int shown();
        void show(int color);
    }

    public void setCardContrast(CardContrast contrast) { cards.setContrast(contrast); }

    boolean allows(LiveSurface s) {
        return !broken.contains(s) && master.getAsBoolean() && ConfigClient.flag(s.flag);
    }
    boolean broken(LiveSurface s) { return broken.contains(s); }
    boolean available(LiveSurface s) { return available.contains(s); }

    /** SystemUI reported a task change (BackdropEvents): backdrop-dependent foregrounds re-read now. */
    public void backdropChanged() {
        guard(LiveSurface.CHIP, chips::backdropChanged);
    }

    /** Config changed (master or one of the opt-ins): every surface applies or restores. */
    public void refresh() {
        for (LiveSurface s : LiveSurface.values()) guard(s, () -> glass.refresh(s));
        // Now Bar cards on a CardView get (or lose) their glass layer here, not only on a writer.
        guard(LiveSurface.NOWBAR, nowBar::refreshAll);
    }

    public void install() {
        installChips();
        installCards();
        installToasts();
        installNowBarBootstrap();
        removals.install();
        admissions.install();
        Probe.log("LIVE_READY", "available=" + available + " optIn=" + ConfigClient.flag(LiveSurface.CHIP.flag)
                + "/" + ConfigClient.flag(LiveSurface.NOWBAR.flag) + "/" + ConfigClient.flag(LiveSurface.TOAST.flag));
    }

    // ---- L1 --------------------------------------------------------------------------------

    void installChips() {
        Class<?> adapter = HookSite.type(LiveChipHooks.ADAPTER, loader);
        Class<?> holder = HookSite.type("androidx.recyclerview.widget.RecyclerView$ViewHolder", loader);
        Method bind = HookSite.exact(adapter, "onBindViewHolder", void.class, holder, int.class);
        Method writer = HookSite.exact(adapter, "setChipBg", void.class, ViewGroup.class, ColorStateList.class);
        if (bind == null || writer == null) { unavailable(LiveSurface.CHIP, "adapter=" + (adapter != null) + " bind=" + (bind != null) + " setChipBg=" + (writer != null)); return; }
        OngoingDataSource source = OngoingDataSource.resolve(loader);
        if (source != null) chips.setLocator(source::at);
        Probe.log("LIVE_CHIP_DATA", "source=" + (source == null ? "list-fallback" : source.helper.getName() + (source.isStatic() ? "#static" : "#instance")));
        boolean ok = site.hook(bind, new HookSite.Callback() {
            @Override public void before(HookSite.Param p) {
                guard(LiveSurface.CHIP, () -> chips.bindStart(p.thisObject, p.args[0], (Integer) p.args[1]));
            }
            @Override public void after(HookSite.Param p) {
                guard(LiveSurface.CHIP, () -> {
                    ensure(LiveChipHooks.itemView(p.args[0]));
                    chips.bindEnd(p.thisObject, p.args[0], p.threw);
                });
            }
        });
        ok &= site.hook(writer, new HookSite.Callback() {
            @Override public void after(HookSite.Param p) {
                if (p.threw || !(p.args[0] instanceof View)) return;
                guard(LiveSurface.CHIP, () -> chips.chipBackground(p.thisObject, (View) p.args[0]));
            }
        });
        if (ok) available.add(LiveSurface.CHIP);
        // The label ink: optional, the chip keeps working (with Samsung's label colour) without it.
        Class<?> clock = HookSite.type("com.android.systemui.statusbar.policy.Clock", loader);
        Method dark = clock == null ? null : HookSite.exact(clock, "onDarkChanged", void.class, java.util.ArrayList.class, float.class, int.class);
        if (dark == null) Probe.log("LIVE_CHIP_INK", "unavailable clock=" + (clock != null));
        else site.hook(dark, new HookSite.Callback() {
            @Override public void after(HookSite.Param p) {
                if (p.threw || !(p.thisObject instanceof View) || !(p.args[2] instanceof Integer)) return;
                guard(LiveSurface.CHIP, () -> chips.statusInk((View) p.thisObject, (Integer) p.args[2]));
            }
        });
    }

    // ---- L2 --------------------------------------------------------------------------------

    void installCards() {
        Class<?> adapter = HookSite.type(LiveCardHooks.ADAPTER, loader);
        Class<?> stack = HookSite.type(LiveCardHooks.STACK, loader);
        Method getView = HookSite.exact(adapter, "getView", View.class, int.class, View.class, ViewGroup.class);
        Method bindView = HookSite.exact(adapter, "bindView", void.class, View.class, int.class);
        Method initNormal = HookSite.exact(adapter, "initNormalNotificationView", void.class, View.class);
        Method changeBg = HookSite.exact(stack, "changeCardBg", void.class, View.class, int.class);
        Method blurBg = HookSite.exact(stack, "setBlurBG", void.class, View.class, int.class);
        Method itemBg = HookSite.exact(stack, "updateItemBg", void.class);
        if (getView == null && bindView == null) {
            unavailable(LiveSurface.CARD, "adapter=" + (adapter != null) + " getView=" + (getView != null) + " bindView=" + (bindView != null));
            return;
        }
        cards.setHelper(OngoingDataSource.resolve(loader));
        boolean ok = true;
        if (getView != null) ok &= site.hook(getView, after(LiveSurface.CARD, p -> {
            if (p.result instanceof View) { ensure((View) p.result); cards.cardBound(p.thisObject, (View) p.result, (Integer) p.args[0]); }
        }));
        if (bindView != null) ok &= site.hook(bindView, after(LiveSurface.CARD, p -> {
            if (p.args[0] instanceof View) { ensure((View) p.args[0]); cards.cardBound(p.thisObject, (View) p.args[0], (Integer) p.args[1]); }
        }));
        HookSite.Callback writer = after(LiveSurface.CARD, p -> { if (p.args[0] instanceof View) cards.cardWriter((View) p.args[0], false); });
        HookSite.Callback fillWriter = after(LiveSurface.CARD, p -> { if (p.args[0] instanceof View) cards.cardWriter((View) p.args[0], true); });
        if (initNormal != null) site.hook(initNormal, writer);
        if (changeBg != null) site.hook(changeBg, fillWriter);
        if (blurBg != null) site.hook(blurBg, writer);
        if (itemBg != null) site.hook(itemBg, after(LiveSurface.CARD, p -> { if (p.thisObject instanceof View) cards.stackUpdated((View) p.thisObject); }));
        Probe.log("LIVE_CARD_WRITERS", "changeCardBg=" + (changeBg != null) + " setBlurBG=" + (blurBg != null)
                + " updateItemBg=" + (itemBg != null) + " initNormal=" + (initNormal != null));
        if (ok) available.add(LiveSurface.CARD);
    }

    // ---- T1 --------------------------------------------------------------------------------

    void installToasts() {
        Class<?> factory = HookSite.type(ToastHooks.FACTORY, loader);
        Class<?> toast = HookSite.type(ToastHooks.TOAST, loader);
        Method create = HookSite.exact(factory, "createToast", toast, Context.class, Context.class, CharSequence.class, String.class, int.class, int.class);
        Method getView = HookSite.exact(toast, "getView", View.class);
        if (create == null || getView == null) { unavailable(LiveSurface.TOAST, "createToast=" + (create != null) + " getView=" + (getView != null)); return; }
        toasts.setGetView(getView);
        toasts.installPresenter(site, HookSite.type(ToastHooks.PRESENTER, loader));
        if (site.hook(create, after(LiveSurface.TOAST, p -> { View v = toasts.created(p.result); if (v != null) ensure(v); })))
            available.add(LiveSurface.TOAST);
    }

    // ---- L3 --------------------------------------------------------------------------------

    void installNowBarBootstrap() {
        Class<?> instance = HookSite.type(NowBarHooks.PLUGIN_INSTANCE, loader);
        Method load = HookSite.exact(instance, "loadPlugin", void.class);
        if (load == null) { unavailable(LiveSurface.NOWBAR, "pluginInstance=" + (instance != null) + " loadPlugin=false"); return; }
        if (site.hook(load, after(LiveSurface.NOWBAR, p -> nowBar.pluginLoaded(p.thisObject)))) available.add(LiveSurface.NOWBAR);
    }

    /** The hooks of one verified plugin ABI; every callback filters the exact ongoing class first. */
    void installPlugin(NowBarHooks.Abi abi) {
        HookSite.Callback bound = after(LiveSurface.NOWBAR, p -> {
            // N/U also run on the media card (shared base): a second entry if its constructor was missed.
            if (p.thisObject instanceof View && LockMediaGlass.media(p.thisObject)) { ensure((View) p.thisObject); nowBar.media.watch((View) p.thisObject); }
            if (abi.admits(p.thisObject)) {
                ensure((View) p.thisObject);
                nowBar.cardBound(abi, (View) p.thisObject, p.args.length > 0 && abi.item.isInstance(p.args[0]) ? p.args[0] : null);
            }
        });
        HookSite.Callback restyled = after(LiveSurface.NOWBAR, p -> {
            if (abi.admits(p.thisObject)) nowBar.cardBound(abi, (View) p.thisObject, null);
        });
        HookSite.Callback stack = after(LiveSurface.NOWBAR, p -> {
            if (!(p.thisObject instanceof View)) return;
            if (p.method == abi.expandedState && p.args.length == 1 && p.args[0] instanceof Boolean)
                nowBar.media.expandedState((View) p.thisObject, (Boolean) p.args[0]);
            nowBar.stackChanged((View) p.thisObject);
        });
        for (Method m : new Method[]{abi.d0, abi.e0, abi.n, abi.u}) if (m != null) site.hook(m, bound);
        for (Method m : new Method[]{abi.viewMode, abi.expandedColor}) if (m != null) site.hook(m, restyled);
        for (Method m : new Method[]{abi.stackRefresh, abi.expandedState}) if (m != null) site.hook(m, stack);
        if (abi.gradientVisible != null) site.hook(abi.gradientVisible, new HookSite.Callback() {
            @Override public void before(HookSite.Param p) {
                if (!(p.thisObject instanceof View) || !(p.args[0] instanceof Boolean)) return;
                guard(LiveSurface.NOWBAR, () -> p.args[0] = nowBar.gradientVisible((View) p.thisObject, (Boolean) p.args[0]));
            }
        });
        for (Class<?> variant : new Class<?>[]{abi.call, abi.external}) {
            if (variant == null || !abi.base.isAssignableFrom(variant)) continue;
            site.hookConstructors(variant, after(LiveSurface.NOWBAR, p -> {
                if (!abi.admits(p.thisObject)) return;
                View card = (View) p.thisObject;
                ensure(card);
                card.post(() -> guard(LiveSurface.NOWBAR, () -> nowBar.cardBound(abi, card, null)));
            }));
        }
        // Lockscreen media capsule: caught at construction, before its first frame.
        Class<?> media = HookSite.type(LockMediaGlass.MEDIA, abi.loader);
        boolean constructors = site.hookConstructors(media, after(LiveSurface.NOWBAR, p -> {
            if (p.thisObject instanceof View) { ensure((View) p.thisObject); nowBar.media.watch((View) p.thisObject); }
        }));
        Probe.log("LOCK_MEDIA_GLASS", "install media=" + (media != null) + " constructors=" + constructors);
        main.post(() -> guard(LiveSurface.NOWBAR, () -> glass.refresh(LiveSurface.NOWBAR)));
    }

    // ---- shared ----------------------------------------------------------------------------

    private interface Body { void run(HookSite.Param p); }
    private HookSite.Callback after(LiveSurface s, Body body) {
        return new HookSite.Callback() {
            @Override public void after(HookSite.Param p) { if (!p.threw) guard(s, () -> body.run(p)); }
        };
    }

    /** Runs a callback of one surface; its failures count against that surface only. */
    void guard(LiveSurface s, Runnable r) {
        if (broken.contains(s)) return;
        try { r.run(); }
        catch (RuntimeException | LinkageError e) {
            int n = failures.getOrDefault(s, 0) + 1;
            failures.put(s, n);
            Probe.error("LIVE_CALLBACK_FAILED", s.name(), e);
            if (n >= FAILURE_BUDGET) {
                broken.add(s);
                try { glass.restoreAll(s, "failure"); } catch (RuntimeException | LinkageError ignored) { }
                Probe.log("LIVE_SURFACE_DISABLED", "surface=" + s + " failures=" + n + " fallback=native");
            }
        }
    }

    private void unavailable(LiveSurface s, String detail) {
        Probe.log("LIVE_UNAVAILABLE", "surface=" + s + " " + detail + " fallback=native");
    }

    /** First host with a Context: config client, blur capability and display listeners, once. */
    private void ensure(View v) {
        if (environment || v == null) return;
        environment = true;
        Context c = v.getContext();
        try { config.accept(c); } catch (RuntimeException | LinkageError e) { Probe.error("LIVE_CONFIG_FAILED", e); }
        try {
            WindowManager wm = c.getSystemService(WindowManager.class);
            if (wm != null) wm.addCrossWindowBlurEnabledListener(main::post, on -> {
                Probe.log("LIVE_BLUR_CAPABILITY", "crossWindow=" + on + " used=false");
                glass.syncAll();
            });
        } catch (RuntimeException | LinkageError e) { Probe.error("LIVE_BLUR_LISTENER_FAILED", e); }
        try {
            DisplayManager dm = c.getSystemService(DisplayManager.class);
            if (dm != null) dm.registerDisplayListener(new DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int id) { }
                @Override public void onDisplayRemoved(int id) { }
                @Override public void onDisplayChanged(int id) { glass.syncAll(); }
            }, main);
        } catch (RuntimeException | LinkageError e) { Probe.error("LIVE_DISPLAY_LISTENER_FAILED", e); }
    }

    /** Now Bar keeps its native drawing in doze/AOD and with the display off: no region, no wakeup. */
    static boolean glassAllowed(LiveSurface s, View host) {
        if (s != LiveSurface.NOWBAR) return true;
        Display d = host.getDisplay();
        if (d == null) return false;
        int state = d.getState();
        return state == Display.STATE_ON || state == Display.STATE_VR;
    }

    /**
     * Production region: ViewRootImpl's BackgroundBlurDrawable, the region the approved pop-up and
     * shade glass use in APK-only mode (HeadsUpHooks.drawablePath) and the one Samsung's own
     * CardStackView installs. DZIF reports isCrossWindowBlurEnabled()=false
     * (ro.surface_flinger.supports_background_blur is empty: every approved card logs
     * crossBlur=false) while Samsung's compositor still renders these regions, so that flag is not
     * the capability. The glass stands down where the system itself drops window blurs (the
     * "disable window blurs" setting) and where the user's energy policy suspends the surface
     * (EnergyGovernor masks the product flag). Battery Saver is no gate: Samsung's blur keeps
     * working under it. Then the host draws its opaque native background, never a translucent pane
     * without blur.
     */
    static final class CompositorBlur implements LiveGlass.Blur {
        @Override public BackgroundBlurBridge create(View host) throws ReflectiveOperationException {
            return create(host, LiveSurface.CARD);
        }
        @Override public BackgroundBlurBridge create(View host, LiveSurface surface) throws ReflectiveOperationException {
            BackgroundBlurBridge region = BackgroundBlurBridge.create(host, true);
            region.setOptics(surface == LiveSurface.NOWBAR, true);
            // The live card carries the heads-up's optical profile (tag 0): it takes the heads-up's
            // native radius too (semradiuslens), not the lockscreen's kgblurradius (parity audit
            // 17/11, docs/clear-glass/LIVE_HU_PARITY.md).
            if (surface == LiveSurface.CARD) region.useLensRadius();
            if (surface == LiveSurface.NOWBAR) region.useNowBarProfileTag();
            return region;
        }
        @Override public boolean enabled(View host) {
            Context c = host.getContext();
            String disabled = null;
            try { disabled = android.provider.Settings.Global.getString(c.getContentResolver(), "disable_window_blurs"); }
            catch (RuntimeException ignored) { }
            return allowed(disabled);
        }
    }
    /** Pure policy of {@link CompositorBlur#enabled}, for tests. */
    static boolean allowed(String disableWindowBlurs) {
        return !"1".equals(disableWindowBlurs);
    }
}

