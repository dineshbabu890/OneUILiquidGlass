package io.github.igorcv88.oneuiliquidglass.clock;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Who uses Dressroom's ObjectCapture engine, as seen by observers that never change arguments,
 * results or exceptions (see {@link DressroomEngineGate}). Samsung always wins:
 *
 * <ul>
 *   <li>a started Dressroom activity (editor, picker, preview) makes the engine Samsung's;</li>
 *   <li>a native init/capture/release in flight makes it Samsung's;</li>
 *   <li>every native call bumps the epoch, so a module session that saw one never releases.</li>
 * </ul>
 *
 * Samsung's GetObjectProcess (d7.l) keeps its own "initialized" flag and skips init() when set;
 * the engine's IS_INIT_STATE is process-wide. A module release after any native call could leave
 * that flag true over a deinitialized engine ("init api must be called first" on save/analysis).
 */
final class EngineOwnership implements ObjectCaptureContract.Ownership {
    private final Set<Object> started = Collections.newSetFromMap(new IdentityHashMap<>());
    private final ThreadLocal<Boolean> module = new ThreadLocal<>();
    private int inFlight;
    private long epoch;

    synchronized void activityStarted(Object activity) {
        started.add(activity);
        epoch++;
    }

    synchronized void activityStopped(Object activity) {
        started.remove(activity);
    }

    /** Before a native engine call; false when the call is the module's own. */
    boolean nativeEnter() {
        if (isModule()) return false;
        synchronized (this) {
            inFlight++;
            epoch++;
        }
        return true;
    }

    synchronized void nativeExit() {
        if (inFlight > 0) inFlight--;
    }

    boolean isModule() {
        return Boolean.TRUE.equals(module.get());
    }

    @Override public synchronized boolean nativeBusy() {
        return !started.isEmpty() || inFlight > 0;
    }

    @Override public synchronized long nativeEpoch() {
        return epoch;
    }

    @Override public void module(boolean on) {
        if (on) module.set(true);
        else module.remove();
    }

    synchronized String describe() {
        return "activities=" + started.size() + " inFlight=" + inFlight + " epoch=" + epoch;
    }
}
