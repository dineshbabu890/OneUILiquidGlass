package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Canvas;
import android.graphics.Path;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

public final class ClockContract {
    static final String FINGERPRINT =
            "samsung/pa3qxxx/pa3q:17/CP2A.260605.016/S938BXXUCDZIF_OWOCDZIF:user/release-keys";
    static final String FOLD8_FINGERPRINT =
            "samsung/h8qxins/h8q:17/CP2A.260605.016/F971BXXS4AZK5_OXM4AZK5:user/release-keys";
    public static final String AOD = "com.samsung.android.app.aodservice";
    static final long FOLD8_AOD_VERSION = 895803000L;
    static final long AOD_VERSION_896703000 = 896703000L;
    static final long AOD_VERSION_896810000 = 896810000L;
    /** Explicit allowlist of audited AOD versionCodes. Unknown versions (including factory 896590000) fall back to OEM. */
    static final List<Long> SUPPORTED_AOD_VERSIONS = List.of(FOLD8_AOD_VERSION, AOD_VERSION_896703000, AOD_VERSION_896810000);
    static final String WIDGET = "com.samsung.android.uniform.widget.";
    static final String PLUGIN = "com.samsung.android.app.facewidget.plugin.PluginKeyguardStatusViewImpl";
    static final String PROVIDER = "com.samsung.android.app.facewidget.utils.KeyguardClockProvider";
    static final String ABS = WIDGET + "clock.AbsClockView";
    static final String HORIZONTAL = WIDGET + "clock.DigitalHorizontalClockView";
    static final String VERTICAL = WIDGET + "clock.DigitalVerticalClockView";
    static final String NO_PADDING = WIDGET + "ClockNonePaddingTextView";
    static final String NONE_PADDING_PARENT = WIDGET + "NonePaddingTextView";
    static final String BASIC = WIDGET + "ClockTextView";
    static final String CATEGORY = "com.samsung.android.clockpack.plugins.Category";
    static final String POSITION_ALGORITHM = "com.samsung.android.app.facewidget.SecKeyguardClockPositionAlgorithm";

    public static boolean supportedDevice() {
        return supports(android.os.Build.MODEL, android.os.Build.FINGERPRINT, android.os.Build.VERSION.SDK_INT);
    }

    static boolean supports(String model, String fingerprint, int sdk) {
        if (sdk != 37) return false;
        return ("SM-S938B".equals(model) && FINGERPRINT.equals(fingerprint))
                || ("SM-F971B".equals(model) && FOLD8_FINGERPRINT.equals(fingerprint));
    }

    static boolean supportsAod(long version) {
        return supportsAodVersion(version);
    }

    public static boolean supportsAodVersion(long version) {
        return profileFor(version) != null;
    }

    public static String supportedAodVersionsText() {
        return FOLD8_AOD_VERSION + "," + AOD_VERSION_896703000 + "," + AOD_VERSION_896810000;
    }

    /**
     * Explicit per-version AOD plugin contract profile. Symbols are never guessed across versions;
     * every supported versionCode maps to an audited profile, and any unknown version returns null.
     */
    record AodVersionProfile(
            long versionCode,
            String versionName,
            String pluginClass,
            String providerClass,
            String absClass,
            String horizontalClass,
            String verticalClass,
            String noPaddingClass,
            String nonePaddingParentClass,
            String basicClass,
            String solverClass,
            String solverResultClass,
            String managerClass,
            String triggerEnumClass,
            String areaClass,
            String screenClass,
            String clockAreaClass,
            String saverClass,
            String saverContextClass,
            String springClass,
            String positionAlgorithmClass,
            String movableResolverClass) {}

    private static final AodVersionProfile PROFILE_895803000 = new AodVersionProfile(
            FOLD8_AOD_VERSION, "8.9.58.3",
            PLUGIN, PROVIDER, ABS, HORIZONTAL, VERTICAL, NO_PADDING, NONE_PADDING_PARENT, BASIC,
            "aod.fa6", "aod.rt0", "aod.ys3", "aod.r97", "aod.bt2", "aod.gf6", "aod.gq0",
            "aod.yc6", "aod.q49", "aod.nr0", POSITION_ALGORITHM, "aod.gs0");

    private static final AodVersionProfile PROFILE_896703000 = new AodVersionProfile(
            AOD_VERSION_896703000, "8.9.67.3",
            PLUGIN, PROVIDER, ABS, HORIZONTAL, VERTICAL, NO_PADDING, NONE_PADDING_PARENT, BASIC,
            "aod.fa6", "aod.rt0", "aod.ys3", "aod.r97", "aod.bt2", "aod.gf6", "aod.gq0",
            "aod.yc6", "aod.q49", "aod.nr0", POSITION_ALGORITHM, "aod.gs0");

    private static final AodVersionProfile PROFILE_896810000 = new AodVersionProfile(
            AOD_VERSION_896810000, "8.9.68.10",
            PLUGIN, PROVIDER, ABS, HORIZONTAL, VERTICAL, NO_PADDING, NONE_PADDING_PARENT, BASIC,
            "aod.fa6", "aod.rt0", "aod.ys3", "aod.r97", "aod.bt2", "aod.gf6", "aod.gq0",
            "aod.yc6", "aod.q49", "aod.nr0", POSITION_ALGORITHM, "aod.gs0");

    static AodVersionProfile profileFor(long version) {
        if (version == FOLD8_AOD_VERSION) return PROFILE_895803000;
        if (version == AOD_VERSION_896703000) return PROFILE_896703000;
        if (version == AOD_VERSION_896810000) return PROFILE_896810000;
        return null;
    }

    /** Structured contract mismatch carrying the exact failing class or member target. */
    static final class ContractException extends ReflectiveOperationException {
        final String target;

        ContractException(String target, Throwable cause) {
            super(target + (cause == null ? "" : ": " + cause.getClass().getSimpleName()), cause);
            this.target = target;
        }

        ContractException(String target, String message) {
            super(target + ": " + message);
            this.target = target;
        }
    }

    /** Validated core renderer contract resolved before any hook is installed. */
    record CoreContract(
            Class<?> abs,
            Class<?> horizontal,
            Class<?> vertical,
            Class<?> noPadding,
            Class<?> basic,
            Class<?> parent,
            Field dozing,
            Field dozeAmount,
            Field blur,
            Field mediaExpanded,
            Field paddingMode,
            Field rotate,
            Field stroked,
            Field nativeOutline,
            Field translateX,
            Field translateY,
            Method category,
            Method noPaddingPath,
            Method basicPath,
            Method parentDraw,
            Method glyphDraw,
            Method plainDraw) {}

    /**
     * Preflight all mandatory core renderer classes, hierarchy, fields and methods before any
     * Xposed hook is registered. Throws {@link ContractException} identifying the failing target.
     */
    static CoreContract preflightCore(ClassLoader loader, AodVersionProfile profile, boolean requirePluginClass)
            throws ContractException {
        String step = profile.pluginClass();
        try {
            if (requirePluginClass) owned(loader, profile.pluginClass());
            step = profile.absClass();
            Class<?> abs = owned(loader, profile.absClass());
            step = profile.horizontalClass();
            Class<?> horizontal = owned(loader, profile.horizontalClass());
            step = profile.verticalClass();
            Class<?> vertical = owned(loader, profile.verticalClass());
            step = profile.noPaddingClass();
            Class<?> noPadding = owned(loader, profile.noPaddingClass());
            step = profile.basicClass();
            Class<?> basic = owned(loader, profile.basicClass());
            step = profile.nonePaddingParentClass();
            Class<?> parent = owned(loader, profile.nonePaddingParentClass());
            if (noPadding.getSuperclass() != parent || basic.getSuperclass() != TextView.class) {
                throw new ContractException("rendererLineage",
                        "noPadding.super=" + noPadding.getSuperclass() + " basic.super=" + basic.getSuperclass());
            }
            step = CATEGORY;
            Class<?> type = api(loader, CATEGORY);
            step = "AbsClockView#getCategory";
            Method category = method(abs, "getCategory", type);
            step = "AbsClockView#s0:boolean";
            Field dozing = field(abs, "s0", boolean.class);
            step = "AbsClockView#t0:float";
            Field dozeAmount = field(abs, "t0", float.class);
            step = "AbsClockView#u:Boolean";
            Field blur = field(abs, "u", Boolean.class);
            step = "AbsClockView#d1:boolean";
            Field mediaExpanded = field(abs, "d1", boolean.class);
            step = "NonePaddingTextView#o:boolean";
            Field paddingMode = field(parent, "o", boolean.class);
            step = "NonePaddingTextView#A:boolean";
            Field rotate = field(parent, "A", boolean.class);
            step = "NonePaddingTextView#S:boolean";
            Field stroked = field(parent, "S", boolean.class);
            step = "NonePaddingTextView#U:Path";
            Field nativeOutline = field(parent, "U", Path.class);
            step = "NonePaddingTextView#O:float";
            Field translateX = field(parent, "O", float.class);
            step = "NonePaddingTextView#P:float";
            Field translateY = field(parent, "P", float.class);
            step = "ClockNonePaddingTextView#getPathForBlur";
            Method noPaddingPath = method(noPadding, "getPathForBlur", Path.class);
            step = "ClockTextView#getPathForBlur";
            Method basicPath = method(basic, "getPathForBlur", Path.class);
            step = "NonePaddingTextView#onDraw";
            Method parentDraw = method(parent, "onDraw", void.class, Canvas.class);
            step = "ClockNonePaddingTextView#onDraw";
            Method glyphDraw = method(noPadding, "onDraw", void.class, Canvas.class);
            step = "ClockTextView#onDraw";
            Method plainDraw = method(basic, "onDraw", void.class, Canvas.class);
            return new CoreContract(abs, horizontal, vertical, noPadding, basic, parent,
                    dozing, dozeAmount, blur, mediaExpanded, paddingMode, rotate, stroked, nativeOutline,
                    translateX, translateY, category, noPaddingPath, basicPath, parentDraw, glyphDraw, plainDraw);
        } catch (ContractException e) {
            throw e;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            throw new ContractException(step, e);
        }
    }

    static Class<?> owned(ClassLoader loader, String name) throws ClassNotFoundException {
        if (loader == null) throw new ClassNotFoundException(name);
        Class<?> type = Class.forName(name, false, loader);
        if (type.getClassLoader() != loader) throw new ClassNotFoundException(name);
        return type;
    }

    static Class<?> api(ClassLoader loader, String name) throws ClassNotFoundException {
        if (loader == null) throw new ClassNotFoundException(name);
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
