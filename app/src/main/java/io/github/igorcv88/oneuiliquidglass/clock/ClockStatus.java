package io.github.igorcv88.oneuiliquidglass.clock;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import io.github.igorcv88.oneuiliquidglass.Config;

/**
 * Route, binding, capability and material state reported from SystemUI to the app (Clock page), on
 * change only. Reuses the existing explicit, STATUS_BAR-permission receiver. No pixels, no clock
 * content, no personal data. Editor (Dressroom) never writes here so SystemUI state stays isolated.
 */
public final class ClockStatus {
    public static final String ACTION = "io.github.igorcv88.oneuiliquidglass.CLOCK_STATE";
    public static final String PREFS = "engine_status";
    public static final String TIER = "clock.tier", ROUTE = "clock.route", REFRACTION = "clock.refraction",
            GEOMETRY = "clock.geometry", FAILURE = "clock.failure", AT = "clock.at";
    public static final String BINDING = "clock.binding", AOD_VERSION = "clock.aodVersion",
            SUPPORTED_VERSIONS = "clock.supportedVersions", REASON = "clock.reason",
            CAPABILITIES = "clock.capabilities", GENERATION = "clock.generation",
            CONFIRMED_DRAW = "clock.confirmedDraw", CONFIRMED_AT = "clock.confirmedAt",
            PROCESS = "clock.process";

    public static final String STATE_UNBOUND = "unbound";
    public static final String STATE_BOUND = "bound";
    public static final String STATE_DISCONNECTED = "disconnected";
    public static final String STATE_FALLBACK = "fallback";

    private static String last;
    private static String tier = "native", route = "none", geometry = "none", failure = "none";
    private static boolean refraction;
    private static String bindingState = STATE_UNBOUND;
    private static long aodVersion = -1L;
    private static String supportedVersions = ClockContract.supportedAodVersionsText();
    private static String reason = "none";
    private static String capabilities = "none";
    private static long generation;
    private static boolean confirmedDraw;
    private static long confirmedAt;

    static synchronized void binding(Context context, String state, long observedVersion,
            String reasonCode, String capabilitySummary, long gen) {
        bindingState = state == null ? STATE_UNBOUND : state;
        aodVersion = observedVersion;
        supportedVersions = ClockContract.supportedAodVersionsText();
        reason = reasonCode == null ? "none" : reasonCode;
        capabilities = capabilitySummary == null ? "none" : capabilitySummary;
        generation = gen;
        // Binding or config alone NEVER counts as visual draw confirmation.
        confirmedDraw = false;
        confirmedAt = 0L;
        if (!STATE_BOUND.equals(bindingState)) {
            tier = "native";
            route = "none";
            refraction = false;
            geometry = "none";
        }
        send(context);
    }

    static synchronized void drawConfirmed(Context context, long gen) {
        if (gen <= 0 || gen != generation || !STATE_BOUND.equals(bindingState)) return;
        if (confirmedDraw) return;
        confirmedDraw = true;
        confirmedAt = System.currentTimeMillis();
        send(context);
    }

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

    /** Pure classification of SystemUI clock status: distinguishes missing, stale, fallback, disconnected, bound-unconfirmed, and confirmed draw. */
    public static String classify(String bindingState, long reportedAodVersion, long installedAodVersion,
            boolean confirmedDraw, long reportedAt) {
        if (reportedAt <= 0L && (bindingState == null || bindingState.isEmpty())) return "missing";
        if (installedAodVersion > 0L && reportedAodVersion > 0L && installedAodVersion != reportedAodVersion) {
            return "stale";
        }
        if (STATE_FALLBACK.equals(bindingState)) return "fallback";
        if (STATE_DISCONNECTED.equals(bindingState)) return "disconnected";
        if (STATE_BOUND.equals(bindingState)) {
            return confirmedDraw ? "confirmed" : "bound_unconfirmed";
        }
        return "missing";
    }

    static synchronized void failure(Context context, String nextFailure) {
        failure = nextFailure == null ? "none" : nextFailure;
        send(context);
    }

    static synchronized void resetForTest() {
        last = null;
        tier = "native";
        route = "none";
        geometry = "none";
        failure = "none";
        refraction = false;
        bindingState = STATE_UNBOUND;
        aodVersion = -1L;
        supportedVersions = ClockContract.supportedAodVersionsText();
        reason = "none";
        capabilities = "none";
        generation = 0L;
        confirmedDraw = false;
        confirmedAt = 0L;
    }

    private static void send(Context context) {
        String state = tier + "|" + route + "|" + refraction + "|" + geometry + "|" + failure
                + "|" + bindingState + "|" + aodVersion + "|" + supportedVersions + "|" + reason
                + "|" + capabilities + "|" + generation + "|" + confirmedDraw;
        if (context == null || state.equals(last)) return;
        last = state;
        try {
            context.sendBroadcast(new Intent(ACTION)
                    .setComponent(new ComponentName(Config.PACKAGE, Config.PACKAGE + ".ConfigReadReceiver"))
                    .putExtra(TIER, tier).putExtra(ROUTE, route).putExtra(REFRACTION, refraction)
                    .putExtra(GEOMETRY, geometry).putExtra(FAILURE, failure)
                    .putExtra(BINDING, bindingState).putExtra(AOD_VERSION, aodVersion)
                    .putExtra(SUPPORTED_VERSIONS, supportedVersions).putExtra(REASON, reason)
                    .putExtra(CAPABILITIES, capabilities).putExtra(GENERATION, generation)
                    .putExtra(CONFIRMED_DRAW, confirmedDraw).putExtra(CONFIRMED_AT, confirmedAt)
                    .putExtra(PROCESS, "systemui")
                    .putExtra(AT, System.currentTimeMillis()));
        } catch (RuntimeException ignored) {
            // The app may be stopped; the next change reports again.
        }
    }

    private ClockStatus() {}
}
