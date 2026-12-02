package io.github.igorcv88.oneuiliquidglass.clock;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import io.github.igorcv88.oneuiliquidglass.Config;

/**
 * Route and material state reported from SystemUI to the app (Clock page), on change only: route
 * tier (A direct, D capture, B Samsung blur body without refraction, native), whether a texture is
 * available, provisional or exact geometry, and the last relevant failure. Same explicit,
 * privileged-sender receiver as the config acknowledgement. No pixels, no clock content.
 */
public final class ClockStatus {
    public static final String ACTION = "io.github.igorcv88.oneuiliquidglass.CLOCK_STATE";
    public static final String PREFS = "engine_status";
    public static final String TIER = "clock.tier", ROUTE = "clock.route", REFRACTION = "clock.refraction",
            GEOMETRY = "clock.geometry", FAILURE = "clock.failure", AT = "clock.at";

    private static String last;
    private static String tier = "native", route = "none", geometry = "none", failure = "none";
    private static boolean refraction;

    static synchronized void route(Context context, String nextTier, String nextRoute, boolean nextRefraction) {
        tier = nextTier;
        route = nextRoute;
        refraction = nextRefraction;
        send(context);
    }

    static synchronized void geometry(Context context, String state) {
        geometry = state;
        send(context);
    }

    static synchronized void failure(Context context, String reason) {
        failure = reason == null ? "none" : reason;
        send(context);
    }

    private static void send(Context context) {
        String state = tier + "|" + route + "|" + refraction + "|" + geometry + "|" + failure;
        if (context == null || state.equals(last)) return;
        last = state;
        try {
            context.sendBroadcast(new Intent(ACTION)
                    .setComponent(new ComponentName(Config.PACKAGE, Config.PACKAGE + ".ConfigReadReceiver"))
                    .putExtra(TIER, tier).putExtra(ROUTE, route).putExtra(REFRACTION, refraction)
                    .putExtra(GEOMETRY, geometry).putExtra(FAILURE, failure)
                    .putExtra(AT, System.currentTimeMillis()));
        } catch (RuntimeException ignored) {
            // The app may be stopped; the next change reports again.
        }
    }

    private ClockStatus() {}
}
