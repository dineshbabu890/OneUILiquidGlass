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

    private final ClassLoader loader;
    private final String providerName, captureName;

    ObjectCaptureContract(ClassLoader loader) {
        this(loader, PROVIDER, CAPTURE);
    }

    ObjectCaptureContract(ClassLoader loader, String providerName, String captureName) {
        this.loader = loader;
        this.providerName = providerName;
        this.captureName = captureName;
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

    /** Runs one segmentation; the SDK instance is always released. */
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
        Object instance = call("sdk", getInstance, null, context);
        if (instance == null) throw new Failure("sdk", "getInstance returned null", null);
        try {
            if (!Boolean.TRUE.equals(call("sdk", supported, instance))) throw new Failure("sdk", "unsupported", null);
            call("init", init, instance);
            Object result = call("capture", run, instance, image);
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
                release.invoke(instance);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // Released with the process otherwise.
            }
        }
    }
}
