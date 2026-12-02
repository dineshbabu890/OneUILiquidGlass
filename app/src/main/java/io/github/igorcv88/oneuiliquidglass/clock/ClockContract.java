package io.github.igorcv88.oneuiliquidglass.clock;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

public final class ClockContract {
    static final String FINGERPRINT =
            "samsung/pa3qxxx/pa3q:17/CP2A.260605.016/S938BXXUCDZIF_OWOCDZIF:user/release-keys";
    static final String AOD = "com.samsung.android.app.aodservice";
    static final long AOD_VERSION = 896703000;
    static final String WIDGET = "com.samsung.android.uniform.widget.";
    static final String PROVIDER = "com.samsung.android.app.facewidget.utils.KeyguardClockProvider";
    static final String ABS = WIDGET + "clock.AbsClockView";

    public static boolean supportedDevice() {
        return supports(android.os.Build.MODEL, android.os.Build.FINGERPRINT, android.os.Build.VERSION.SDK_INT);
    }

    static boolean supports(String model, String fingerprint, int sdk) {
        return sdk == 37 && "SM-S938B".equals(model) && FINGERPRINT.equals(fingerprint);
    }

    static Class<?> owned(ClassLoader loader, String name) throws ClassNotFoundException {
        Class<?> type = Class.forName(name, false, loader);
        if (type.getClassLoader() != loader) throw new ClassNotFoundException(name);
        return type;
    }

    /**
     * The clockpack plugin API (Category, ClockFontData, ...), as the plugin resolves it. SystemUI's
     * plugin loader owns these classes; Dressroom's ClockManager loader delegates the
     * {@code com.samsung.android.clockpack.plugins} namespace to Dressroom's own copy. Either way it
     * is the class the plugin code itself uses.
     */
    static Class<?> api(ClassLoader loader, String name) throws ClassNotFoundException {
        if (!name.startsWith("com.samsung.android.clockpack.plugins.")) return owned(loader, name);
        return Class.forName(name, false, loader);
    }

    /**
     * R20: the one declared, non-bridge, non-synthetic method with this exact signature, whatever
     * its (obfuscated) name. Dressroom's {@code ql.h} declares {@code h(Region, Size)} and a bridge
     * {@code d(Object, Object)}; jadx printed the typed method as {@code d}, which does not exist
     * in the bytecode (R18/R19 bound nothing). Ambiguous or absent: NoSuchMethodException.
     */
    static Method bySignature(Class<?> owner, Class<?> result, Class<?>... parameters) throws NoSuchMethodException {
        Method match = null;
        for (Method method : owner.getDeclaredMethods()) {
            if (method.getReturnType() != result || method.isSynthetic() || method.isBridge()
                    || !Arrays.equals(method.getParameterTypes(), parameters)) continue;
            if (match != null) throw new NoSuchMethodException(owner.getName() + " (ambiguous signature)");
            match = method;
        }
        if (match == null) throw new NoSuchMethodException(owner.getName() + " (no such signature)");
        match.setAccessible(true);
        return match;
    }

    static Method method(Class<?> owner, String name, Class<?> result, Class<?>... parameters)
            throws NoSuchMethodException {
        Method match = null;
        for (Method method : owner.getDeclaredMethods()) {
            if (!method.getName().equals(name) || method.getReturnType() != result
                    || method.isSynthetic() || method.isBridge()
                    || !Arrays.equals(method.getParameterTypes(), parameters)) continue;
            if (match != null) throw new NoSuchMethodException(name + " (ambiguous)");
            match = method;
        }
        if (match == null) throw new NoSuchMethodException(owner.getName() + "#" + name);
        match.setAccessible(true);
        return match;
    }

    static Field field(Class<?> owner, String name, Class<?> type) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        if (field.getType() != type) throw new NoSuchFieldException(owner.getName() + "#" + name);
        field.setAccessible(true);
        return field;
    }

    private ClockContract() {}
}
