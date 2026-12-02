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

    /** The clock route state reported by SystemUI (strings and one boolean, all bounded). */
    private static void storeClock(Context context, Intent intent) {
        try {
            SharedPreferences.Editor e = context.getSharedPreferences("engine_status", Context.MODE_PRIVATE).edit();
            for (String key : new String[] {io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.TIER,
                    io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.ROUTE,
                    io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.GEOMETRY,
                    io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.FAILURE}) {
                String v = intent.getStringExtra(key);
                if (v != null && v.length() <= 120) e.putString(key, v);
            }
            e.putBoolean(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.REFRACTION,
                    intent.getBooleanExtra(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.REFRACTION, false));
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
