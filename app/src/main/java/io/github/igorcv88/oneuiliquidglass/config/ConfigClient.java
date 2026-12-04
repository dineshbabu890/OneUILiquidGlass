package io.github.igorcv88.oneuiliquidglass.config;

import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import io.github.igorcv88.oneuiliquidglass.clock.ClockHooks;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.EnergyPolicy;

import java.util.*;

/** One worker per SystemUI process. Binder and provider startup never occur from onDraw. */
public final class ConfigClient {
    private static volatile Map<String, String> current = Collections.emptyMap();
    private static volatile long revision;
    private static Handler worker;
    private static int failedReads;
    /** Surfaces the energy policy currently suspends (EnergyPolicy bits); only the governor writes it. */
    static volatile int energyMask;
    private static EnergyGovernor governor;

    public static String override(String key) {
        return current.get(key);
    }

    public static boolean flag(String key) {
        // The governor suspends a surface by masking its flag, never by writing the saved value.
        if (EnergyGovernor.suspended(energyMask, key)) return false;
        String value = current.get(key);
        return value == null ? ProductFlags.defaultEnabled(key) : !"0".equals(value);
    }

    public static long revision() {
        return revision;
    }

    /** A diagnostic composition change is not a material, scene or layout change. */
    static boolean landscapeOnly(Map<String, String> before, Map<String, String> after) {
        String key = ClockSettings.LANDSCAPE_EXPERIMENT;
        if (Objects.equals(before.get(key), after.get(key))) return false;
        Set<String> keys = new HashSet<>(before.keySet());
        keys.addAll(after.keySet());
        keys.remove(key);
        keys.remove("generation");
        for (String k : keys) if (!Objects.equals(before.get(k), after.get(k))) return false;
        return true;
    }

    private static boolean readOnly;

    /**
     * Another hooked process (Dressroom's lock-screen editor): reads and observes the same snapshot,
     * but never acknowledges reads, runs the energy policy or reports state: SystemUI owns those.
     */
    public static synchronized void startReadOnly(Context context) {
        if (worker != null) return;
        readOnly = true;
        start(context, on -> { });
    }

    public static synchronized void start(
            Context context, java.util.function.Consumer<Boolean> onEnabled) {
        if (worker != null) return;
        Context app = context.getApplicationContext();
        HandlerThread thread = new HandlerThread("oulg-config");
        thread.start();
        worker = new Handler(thread.getLooper());
        Handler main = new Handler(Looper.getMainLooper());
        governor = new EnergyGovernor(ConfigClient::override, new EnergyPublisher(app, main, onEnabled));
        boolean[] observerTriggered = {false}; // Accessed only by the worker handler.
        Runnable refresh =
                new Runnable() {
                    @Override
                    public void run() {
                        boolean observed = observerTriggered[0];
                        observerTriggered[0] = false;
                        try (Cursor c =
                                app.getContentResolver()
                                        .query(ConfigRepository.SNAPSHOT, null, null, null, null)) {
                            if (c != null) {
                                Map<String, String> next = new LinkedHashMap<>();
                                while (c.moveToNext()) {
                                    String key = c.getString(0), value = c.getString(1);
                                    SettingSpec spec = SettingsRegistry.get(key);
                                    if (spec != null
                                            && spec.applyMode == SettingSpec.ApplyMode.LIVE
                                            && !spec.helperOwned())
                                        next.put(key, spec.validate(value));
                                    else if (ProductFlags.known(key)
                                            && (value.equals("1") || value.equals("0")))
                                        next.put(key, value);
                                    else if (ClockSettings.known(key)) {
                                        try { next.put(key, ClockSettings.validate(key, value)); }
                                        catch (IllegalArgumentException ignored) { }
                                    }
                                    else if (key.equals("enabled")
                                            || key.equals("schemaVersion")
                                            || key.equals("generation")) next.put(key, value);
                                }
                                if (!"1".equals(next.get("schemaVersion")))
                                    throw new IllegalArgumentException("schema");
                                boolean changed = !next.equals(current);
                                if (changed) {
                                    boolean onlyLandscape = landscapeOnly(current, next);
                                    int oldEnergyMask = energyMask;
                                    current = Collections.unmodifiableMap(next);
                                    // The policy may follow this change (mode, limit, master switch):
                                    // evaluate before the dispatch so one refresh sees the new mask.
                                    governor.reevaluate();
                                    final boolean compositionOnly = onlyLandscape && oldEnergyMask == energyMask;
                                    revision++;
                                    final long published = revision;
                                    final boolean on = "1".equals(next.get("enabled"));
                                    Probe.log("CONFIG_RECEIVED", "revision=" + published
                                            + " keys=" + next.size() + " enabled=" + on
                                            + " source=" + (observed ? "observer" : "poll"));
                                    main.post(
                                            () -> {
                                                try {
                                                    if (compositionOnly && revision == published) {
                                                        ClockHooks.landscapeExperimentChanged();
                                                    } else {
                                                        onEnabled.accept(on);
                                                        ClockHooks.onConfigChanged();
                                                    }
                                                    // Callback completed; not proof that a visible
                                                    // Compose/notification node has been repainted.
                                                    Probe.log("CONFIG_DISPATCH", "revision=" + published
                                                            + " delivered=true");
                                                } catch (RuntimeException | LinkageError e) {
                                                    Probe.error("CONFIG_DISPATCH_FAILED", e);
                                                }
                                            });
                                }
                                // Acknowledges the read, not optical fidelity, surface eligibility
                                // or shader execution.
                                android.content.Intent ack =
                                        new android.content.Intent(
                                                        "io.github.igorcv88.oneuiliquidglass.CONFIG_READ")
                                                .setComponent(
                                                        new android.content.ComponentName(
                                                                io.github.igorcv88.oneuiliquidglass
                                                                        .Config.PACKAGE,
                                                                io.github.igorcv88.oneuiliquidglass
                                                                                .Config.PACKAGE
                                                                        + ".ConfigReadReceiver"))
                                                .putExtra("generation", next.get("generation"));
                                if (!readOnly) app.sendBroadcast(ack);
                                if (observed) Probe.log("CONFIG_OBSERVER_READ", "changed=" + changed
                                        + " revision=" + revision);
                            }
                        } catch (RuntimeException e) {
                            // Keep the snapshot; the first few failures should be diagnosable
                            // instead of silently looking like a delayed/impossible live setting.
                            if (failedReads++ < 3) {
                                Probe.error("CONFIG_READ_FAILED", e);
                                // The editor's clock runs on defaults (all off) until a read works:
                                // say so in the clock's own log, metadata only.
                                if (readOnly) ClockHooks.event("CLOCK_EDITOR_CONFIG",
                                        "readFailed=" + e.getClass().getSimpleName());
                            }
                        }
                        worker.removeCallbacks(this);
                        worker.postDelayed(this, 10000);
                    }
                };
        worker.post(
                () -> {
                    try {
                        app.getContentResolver()
                                .registerContentObserver(
                                        ConfigRepository.SNAPSHOT,
                                        false,
                                        new ContentObserver(worker) {
                                            @Override
                                            public void onChange(boolean self) {
                                                observerTriggered[0] = true;
                                                worker.removeCallbacks(refresh);
                                                worker.post(refresh);
                                            }
                                        });
                        Probe.log("CONFIG_OBSERVER_READY", "registered=true fallbackPollMs=10000");
                    } catch (RuntimeException e) {
                        Probe.error("CONFIG_OBSERVER_FAILED", e);
                        // 10s polling remains.
                    }
                    refresh.run();
                    // After the first read, so the policy starts from the user's saved settings.
                    if (!readOnly) governor.start(app, worker);
                });
    }

    /** Publishes the mask like a config change and reports the state to the app. */
    private static final class EnergyPublisher implements EnergyGovernor.Publisher {
        private final Context app;
        private final Handler main;
        private final java.util.function.Consumer<Boolean> onEnabled;

        EnergyPublisher(Context app, Handler main, java.util.function.Consumer<Boolean> onEnabled) {
            this.app = app;
            this.main = main;
            this.onEnabled = onEnabled;
        }

        @Override
        public void maskChanged(int mask) {
            energyMask = mask;
            revision++;
            final boolean on = "1".equals(current.get("enabled"));
            // Same path as a config change: pop-up state released, QS and live surfaces refreshed.
            main.post(
                    () -> {
                        try {
                            onEnabled.accept(on);
                            ClockHooks.onConfigChanged();
                        } catch (RuntimeException | LinkageError e) {
                            Probe.error("ENERGY_DISPATCH_FAILED", e);
                        }
                    });
        }

        @Override
        public void report(EnergyPolicy.Decision decision, EnergyPolicy.Input input) {
            if (readOnly) return;
            Probe.log("ENERGY_STATE", "reason=" + decision.reason + " mask=" + decision.suspendedMask
                    + " level=" + input.level + " charging=" + input.charging);
            try {
                app.sendBroadcast(
                        new android.content.Intent(EnergyGovernor.ACTION_ENERGY_STATE)
                                .setComponent(
                                        new android.content.ComponentName(
                                                io.github.igorcv88.oneuiliquidglass.Config.PACKAGE,
                                                io.github.igorcv88.oneuiliquidglass.Config.PACKAGE
                                                        + ".ConfigReadReceiver"))
                                .putExtra("reason", decision.reason.name())
                                .putExtra("mask", decision.suspendedMask)
                                .putExtra("level", input.level)
                                .putExtra("charging", input.charging)
                                .putExtra("at", System.currentTimeMillis()));
            } catch (RuntimeException e) {
                Probe.error("ENERGY_REPORT_FAILED", e);
            }
        }
    }

    private ConfigClient() {}
}
