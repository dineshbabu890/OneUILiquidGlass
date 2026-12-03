package io.github.igorcv88.oneuiliquidglass.clock;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Samsung deepsky ObjectCapture SDK 8.5.13 as shipped inside Dressroom (DZIF), resolved against
 * the bytecode, not the decompiler's names:
 *
 * <ul>
 *   <li>{@code ObjectCaptureProvider.getInstance(Context)} (static, {@code @JvmStatic}) returns
 *   {@code base.ObjectCapture}: {@code SribObjectCaptureImpl} or {@code ArcSoftObjectCaptureImpl}.</li>
 *   <li>Interface {@code base.ObjectCapture}: {@code boolean isObjectCaptureSupported()},
 *   {@code void init()} (Dressroom runs it off the main thread and catches IllegalStateException),
 *   {@code ObjectResult capture(Bitmap)}, {@code void release()}. Methods are called through the
 *   interface, never the implementation class.</li>
 *   <li>{@code ObjectResult} is a Kotlin data class: the property getter is {@code isCaptured()};
 *   {@code getIsCaptured()} is only jadx's label for {@code component1()} and does not exist (the
 *   seventh/ninth-round NoSuchMethodException). {@code getOutput()}, {@code getObjects()}.</li>
 *   <li>{@code ObjectInfo}: {@code getObjBitmap()} (the subject cut-out, alpha = coverage) and
 *   {@code getBoundRect()} (its place in the input bitmap).</li>
 * </ul>
 * Every reflective step names its stage, class and signature when it fails.
 */
final class ObjectCaptureContract {
    static final String PROVIDER = "com.samsung.android.app.sdk.deepsky.objectcapture.ObjectCaptureProvider";
    static final String CAPTURE = "com.samsung.android.app.sdk.deepsky.objectcapture.base.ObjectCapture";

    /** A failure with the stage it happened in: sdk, init, method, capture, noSubject, invalidMask. */
    static final class Failure extends Exception {
        final String stage;

        Failure(String stage, String detail, Throwable cause) {
            super(stage + ":" + detail, cause);
            this.stage = stage;
        }
    }

    record Subject(Bitmap cutout, Rect bounds) {}

    /**
     * Who else uses the engine. SribObjectCaptureImpl keeps its state process-wide (static
     * CLASS_LOCK, static AtomicBoolean IS_INIT_STATE; init() returns early when already set,
     * release() deinits whoever initialized): a finished init() never proves the module owns it.
     */
    interface Ownership {
        /** A Samsung editor or native SDK session is active: the module must not touch the engine. */
        boolean nativeBusy();

        /** Increments on every native init(); a change during module work forbids the release. */
        long nativeEpoch();

        /** Marks the current thread as the module's, so lifecycle observers ignore its calls. */
        void module(boolean on);

    }

    private final ClassLoader loader;
    private final String providerName, captureName;
    private final Ownership ownership;

    /** Production: Dressroom's observed lifecycle decides; refuses until the observers are in place. */
    ObjectCaptureContract(ClassLoader loader) {
        this(loader, PROVIDER, CAPTURE, DressroomEngineGate.OWNERSHIP);
    }

    ObjectCaptureContract(ClassLoader loader, String providerName, String captureName, Ownership ownership) {
        this.loader = loader;
        this.providerName = providerName;
        this.captureName = captureName;
        this.ownership = ownership;
    }

    /** The engine's process-wide static state, or a "busy" failure when it cannot be verified. */
    private static Object staticField(Class<?> type, String name) throws Failure {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(null);
            } catch (NoSuchFieldException ignored) {
                // Superclass.
            } catch (ReflectiveOperationException | RuntimeException e) {
                break;
            }
        }
        throw new Failure("busy", "ownershipUnverified:" + type.getSimpleName() + "#" + name, null);
    }

    /** First method that exists among {@code names} with {@code params}, else a "method" failure. */
    static Method method(Class<?> owner, Class<?>[] params, String... names) throws Failure {
        for (String name : names) {
            try {
                return owner.getMethod(name, params);
            } catch (NoSuchMethodException ignored) {
                // Next candidate.
            }
        }
        StringBuilder sig = new StringBuilder(owner.getName()).append('#').append(String.join("|", names)).append('(');
        for (int i = 0; i < params.length; i++) sig.append(i == 0 ? "" : ",").append(params[i].getSimpleName());
        throw new Failure("method", sig.append(')').toString(), null);
    }

    private static Object call(String stage, Method m, Object target, Object... args) throws Failure {
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new Failure(stage, m.getDeclaringClass().getSimpleName() + "#" + m.getName() + " threw "
                    + cause.getClass().getSimpleName(), cause);
        } catch (IllegalAccessException | RuntimeException e) {
            throw new Failure(stage, m.getDeclaringClass().getSimpleName() + "#" + m.getName() + " "
                    + e.getClass().getSimpleName(), e);
        }
    }

    /**
     * Runs one segmentation only on an engine nobody else initialized, abandoning it as soon as
     * Samsung shows up. Races, all against the SDK's static CLASS_LOCK / IS_INIT_STATE:
     *
     * <ul>
     *   <li>check vs init: the check and init() run in one CLASS_LOCK section (init takes the same
     *   lock reentrantly), so a native init either precedes it (engine in use: refuse) or waits and
     *   then finds the module's engine (epoch bump: the module never releases it).</li>
     *   <li>init vs capture: before capture, still under the lock, the module re-checks the epoch and
     *   IS_INIT_STATE; any native call or started activity since init abandons the capture.</li>
     *   <li>native release during capture: SDK capture reads IS_INIT_STATE before taking the lock,
     *   so a release could slip between them and Execute would run on a deinitialized engine. The
     *   module therefore holds CLASS_LOCK across its capture; a native release waits for it.</li>
     *   <li>capture vs release: release only when no native call is in flight, no activity started
     *   and the epoch is unchanged; otherwise the initialized engine is left to Samsung, whose own
     *   GetObjectProcess init() then finds it ready.</li>
     * </ul>
     * Lock holds are the SDK's own (init, Execute) plus the SDK's result conversion inside capture;
     * nothing of the module (mask building, IPC) runs under the lock.
     */
    List<Subject> segment(Context context, Bitmap image) throws Failure {
        Class<?> provider, capture;
        try {
            provider = Class.forName(providerName, true, loader);
            capture = Class.forName(captureName, false, loader);
        } catch (ClassNotFoundException | LinkageError e) {
            throw new Failure("sdk", "classes " + e.getClass().getSimpleName(), e);
        }
        Method getInstance = method(provider, new Class<?>[] {Context.class}, "getInstance");
        Method supported = method(capture, new Class<?>[0], "isObjectCaptureSupported");
        Method init = method(capture, new Class<?>[0], "init");
        Method run = method(capture, new Class<?>[] {Bitmap.class}, "capture");
        Method release = method(capture, new Class<?>[0], "release");
        if (ownership.nativeBusy()) throw new Failure("busy", "native", null);
        Object instance = call("sdk", getInstance, null, context);
        if (instance == null) throw new Failure("sdk", "getInstance returned null", null);
        Object lock = staticField(instance.getClass(), "CLASS_LOCK");
        if (!(staticField(instance.getClass(), "IS_INIT_STATE") instanceof java.util.concurrent.atomic.AtomicBoolean state)
                || lock == null) throw new Failure("busy", "ownershipUnverified", null);
        boolean owned = false;
        long epoch = 0;
        ownership.module(true);
        try {
            if (!Boolean.TRUE.equals(call("sdk", supported, instance))) throw new Failure("sdk", "unsupported", null);
            synchronized (lock) {
                // Epoch first, then busy: a native call that starts between the two is seen by the
                // busy check, and one that starts after both bumps the epoch checked before capture
                // and before release (review of 17b: read the other way round, a native init could
                // slip in unnoticed between the two reads).
                epoch = ownership.nativeEpoch();
                if (state.get() || ownership.nativeBusy()) throw new Failure("busy", "engineInUse", null);
                call("init", init, instance);
                owned = state.get();
            }
            Object result;
            synchronized (lock) {
                if (!owned || !state.get() || ownership.nativeBusy() || ownership.nativeEpoch() != epoch)
                    throw new Failure("busy", "nativeArrived", null);
                result = call("capture", run, instance, image);
            }
            if (result == null) throw new Failure("noSubject", "nullResult", null);
            Class<?> resultClass = result.getClass();
            Method captured = method(resultClass, new Class<?>[0], "isCaptured", "getIsCaptured");
            if (!Boolean.TRUE.equals(call("capture", captured, result))) throw new Failure("noSubject", "notCaptured", null);
            Method output = method(resultClass, new Class<?>[0], "getOutput");
            Method objects = method(resultClass, new Class<?>[0], "getObjects");
            List<Object> infos = new ArrayList<>();
            Object main = call("capture", output, result);
            if (main != null) infos.add(main);
            else if (call("capture", objects, result) instanceof List<?> list) infos.addAll(list);
            List<Subject> subjects = new ArrayList<>();
            for (Object info : infos) {
                if (info == null) continue;
                Method bitmap = method(info.getClass(), new Class<?>[0], "getObjBitmap");
                Method bounds = method(info.getClass(), new Class<?>[0], "getBoundRect");
                Object b = call("capture", bitmap, info), r = call("capture", bounds, info);
                if (b instanceof Bitmap cut && r instanceof Rect rect && !rect.isEmpty()) subjects.add(new Subject(cut, rect));
            }
            if (subjects.isEmpty()) throw new Failure("invalidMask", "noCutout", null);
            return subjects;
        } finally {
            try {
                if (owned) {
                    synchronized (lock) {
                        if (!ownership.nativeBusy() && ownership.nativeEpoch() == epoch) release.invoke(instance);
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // Never retried: the engine may now be Samsung's.
            } finally {
                ownership.module(false);
            }
        }
    }
}
