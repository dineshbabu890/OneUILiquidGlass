package io.github.igorcv88.oneuiliquidglass;

import android.content.*;
import io.github.igorcv88.oneuiliquidglass.config.EnergyGovernor;
import io.github.igorcv88.oneuiliquidglass.config.EnergyReport;

/**
 * STATUS_BAR permission on the manifest receiver restricts acknowledgements to privileged senders.
 * Two actions: CONFIG_READ (SystemUI read the snapshot) and ENERGY_STATE (the energy policy state).
 */
public final class ConfigReadReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (EnergyGovernor.ACTION_ENERGY_STATE.equals(action)) {
            storeEnergy(context, intent);
            return;
        }
        if (io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.ACTION.equals(action)) {
            storeClock(context, intent);
            return;
        }
        if (!"io.github.igorcv88.oneuiliquidglass.CONFIG_READ".equals(action)) return;
        String value = intent.getStringExtra("generation");
        try {
            long generation = Long.parseLong(value);
            if (generation < 0) return;
            context.getSharedPreferences("engine_status", Context.MODE_PRIVATE)
                    .edit()
                    .putLong("readGeneration", generation)
                    .putLong("readAt", System.currentTimeMillis())
                    .apply();
        } catch (RuntimeException ignored) {
        }
    }

    /** The clock route and binding state reported by SystemUI (bounded scalars only). */
    private static void storeClock(Context context, Intent intent) {
        try {
            SharedPreferences.Editor e = context.getSharedPreferences("engine_status", Context.MODE_PRIVATE).edit();
            for (String key : new String[] {io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.TIER,
                    io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.ROUTE,
                    io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.GEOMETRY,
                    io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.FAILURE,
                    io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.BINDING,
                    io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.SUPPORTED_VERSIONS,
                    io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.REASON,
                    io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.PROCESS}) {
                String v = intent.getStringExtra(key);
                if (v != null && v.length() <= 120) e.putString(key, v);
            }
            String capabilities = intent.getStringExtra(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.CAPABILITIES);
            if (capabilities != null && capabilities.length() <= 240) {
                e.putString(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.CAPABILITIES, capabilities);
            }
            e.putBoolean(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.REFRACTION,
                    intent.getBooleanExtra(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.REFRACTION, false));
            if (intent.hasExtra(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.AOD_VERSION)) {
                e.putLong(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.AOD_VERSION,
                        intent.getLongExtra(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.AOD_VERSION, -1L));
            }
            if (intent.hasExtra(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.GENERATION)) {
                e.putLong(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.GENERATION,
                        intent.getLongExtra(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.GENERATION, 0L));
            }
            if (intent.hasExtra(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.CONFIRMED_DRAW)) {
                e.putBoolean(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.CONFIRMED_DRAW,
                        intent.getBooleanExtra(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.CONFIRMED_DRAW, false));
            }
            if (intent.hasExtra(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.CONFIRMED_AT)) {
                e.putLong(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.CONFIRMED_AT,
                        intent.getLongExtra(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.CONFIRMED_AT, 0L));
            }
            e.putLong(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.AT, System.currentTimeMillis()).apply();
        } catch (RuntimeException ignored) {
            // A malformed report is dropped.
        }
    }

    /** Invalid reports are dropped whole; the last valid one stays. */
    private static void storeEnergy(Context context, Intent intent) {
        try {
            EnergyReport report = EnergyReport.fromIntent(intent);
            if (report == null) return;
            report.write(context.getSharedPreferences("engine_status", Context.MODE_PRIVATE).edit()).apply();
        } catch (RuntimeException ignored) {
            // A malformed extras bundle is a dropped report, not a crash.
        }
    }
}
