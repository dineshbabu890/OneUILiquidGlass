package io.github.igorcv88.oneuiliquidglass.clock;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;

/**
 * Production {@link ObjectCaptureContract.Ownership} for the Dressroom process. Observes, never
 * alters: Activity start/stop through Instrumentation, and the SDK implementation's init, capture
 * (both overloads) and release from non-module threads. Until both observers are installed the gate
 * reports the engine as busy, so the module refuses to segment rather than guess.
 */
final class DressroomEngineGate {
    static final String SRIB_IMPL = "com.samsung.android.app.sdk.deepsky.objectcapture.impl.SribObjectCaptureImpl";
    private static final String TAG = "OULG_CLOCK";
    private static final EngineOwnership OWNER = new EngineOwnership();
    private static final Set<Class<?>> OBSERVED = new HashSet<>();
    private static volatile boolean lifecycle;
    private static boolean installed;

    /** Refuses (busy) until lifecycle and the engine class are both observed. */
    static final ObjectCaptureContract.Ownership OWNERSHIP = new ObjectCaptureContract.Ownership() {
        @Override public boolean nativeBusy() {
            return !lifecycle || !observedAny() || OWNER.nativeBusy();
        }

        @Override public long nativeEpoch() {
            return OWNER.nativeEpoch();
        }

        @Override public void module(boolean on) {
            OWNER.module(on);
        }
    };

    static synchronized void install(ClassLoader loader) {
        if (installed) return;
        installed = true;
        try {
            XC_MethodHook start = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    OWNER.activityStarted(p.args[0]);
                }
            };
            XC_MethodHook stop = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    OWNER.activityStopped(p.args[0]);
                }
            };
            XposedBridge.hookMethod(Instrumentation.class.getMethod("callActivityOnCreate", Activity.class, Bundle.class), start);
            XposedBridge.hookMethod(Instrumentation.class.getMethod("callActivityOnStart", Activity.class), start);
            XposedBridge.hookMethod(Instrumentation.class.getMethod("callActivityOnStop", Activity.class), stop);
            XposedBridge.hookMethod(Instrumentation.class.getMethod("callActivityOnDestroy", Activity.class), stop);
            lifecycle = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.i(TAG, "CLOCK_DEPTH_GUARD lifecycle=unavailable " + e.getClass().getSimpleName());
        }
        try {
            observe(Class.forName(SRIB_IMPL, false, loader));
        } catch (ClassNotFoundException | LinkageError e) {
            Log.i(TAG, "CLOCK_DEPTH_GUARD srib=absent");
        }
        try {
            // Another implementation (ArcSoft) is observed when the provider first hands it out.
            Class<?> provider = Class.forName(ObjectCaptureContract.PROVIDER, false, loader);
            XposedBridge.hookMethod(provider.getMethod("getInstance", Context.class), new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object r = p.getResult();
                    if (r != null) observe(r.getClass());
                }
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.i(TAG, "CLOCK_DEPTH_GUARD provider=unobserved " + e.getClass().getSimpleName());
        }
        Log.i(TAG, "CLOCK_DEPTH_GUARD lifecycle=" + lifecycle + " observed=" + OBSERVED.size());
    }

    private static synchronized boolean observedAny() {
        return !OBSERVED.isEmpty();
    }

    /** Hooks every public init/capture/release declared by the implementation; all or nothing. */
    private static synchronized void observe(Class<?> type) {
        if (OBSERVED.contains(type)) return;
        java.util.List<XC_MethodHook.Unhook> hooks = new java.util.ArrayList<>();
        XC_MethodHook native_ = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (OWNER.nativeEnter()) p.setObjectExtra("oulg.engine.native", Boolean.TRUE);
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.getObjectExtra("oulg.engine.native") != null) OWNER.nativeExit();
            }
        };
        try {
            int count = 0;
            for (Method m : type.getDeclaredMethods()) {
                String n = m.getName();
                if (!Modifier.isPublic(m.getModifiers()) || Modifier.isStatic(m.getModifiers())) continue;
                if (!n.equals("init") && !n.equals("capture") && !n.equals("release")) continue;
                hooks.add(XposedBridge.hookMethod(m, native_));
                count++;
            }
            if (count < 3) throw new NoSuchMethodException(type.getSimpleName() + " hooks=" + count);
            OBSERVED.add(type);
            Log.i(TAG, "CLOCK_DEPTH_GUARD observed=" + type.getSimpleName() + " methods=" + count);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            for (XC_MethodHook.Unhook h : hooks) h.unhook();
            Log.i(TAG, "CLOCK_DEPTH_GUARD unobserved=" + type.getSimpleName() + " " + e.getClass().getSimpleName());
        }
    }

    static String describe() {
        return "lifecycle=" + lifecycle + " observed=" + observedAny() + " " + OWNER.describe();
    }

    private DressroomEngineGate() {}
}
