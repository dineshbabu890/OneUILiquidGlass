package io.github.igorcv88.oneuiliquidglass.clock;

import android.view.View;
import android.widget.TextView;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Apple-inspired adaptive clock on the Samsung stretch clock, applied at the OEM font setter
 * (visible and offscreen measurement owners) and at the slot Typeface build.
 *
 * <p>AOD 8.9.67.3 stretch routing (DigitalHorizontalClockView/DigitalVerticalClockView.g0):
 * rl2.u(type) (0/800/801/802) draws slot type 801/802 (OneUISansClockHRd, converter t35) and
 * rl2.t(type) (803/804/805) draws 804/805 (9_One_Stretch_Clock_H, converter p35). The data of a
 * 0/800/801/802 clock is moved to 804/805 so Samsung computes HEGT with p35; weight, RNDN request and
 * per-slot heights are kept. Then, after ClockNonePaddingTextView.i() builds the slot Typeface, the
 * same variation string is applied to {@link AdaptiveFont} (OULG Adaptive Clock, original outlines,
 * OFL), whose HEGT axis reproduces the 804/805 height contract. Manual and automatic expansion,
 * per-digit heights, palette colour and the stretch animator stay native.</p>
 */
final class AdaptiveClock {
    private static final String TX = "oulg.clock.font";
    /** The selected data already follows the 804/805 HEGT contract: only the slot font is replaced. */
    static final int SAME_FAMILY = -1;
    private final ThreadLocal<Scope> providerScope = new ThreadLocal<>();
    private final Map<View, FontState> owners = new WeakHashMap<>();
    private final ClassLoader loader;
    private final Class<?> horizontal, vertical;
    private final Method setFont, getType, getPath, getHeights, getWeight, getCorners, admitted, clockType,
            category;
    private final Class<?> digit, clock;
    private final Method rebuild, applyTypeface;
    private FontProbe.Fingerprint target;
    private boolean targetResolved;
    private final Method create, prepare, measure;
    private final Constructor<?> fontData;
    private final Field currentData, slotType, slotAxes, variable;
    private final List<ClockHooks.HookHandle> installedHooks = new ArrayList<>();
    private boolean lastEnabled;
    private boolean primed;
    private volatile boolean disposed;

    AdaptiveClock(ClassLoader loader, Class<?> provider, Class<?> clock, Class<?> horizontal,
            Class<?> vertical, Class<?> digit, Method category) throws ReflectiveOperationException {
        this.loader = loader;
        this.horizontal = horizontal;
        this.vertical = vertical;
        this.category = category;
        Class<?> data = ClockContract.api(loader, "com.samsung.android.clockpack.plugins.clock.ClockFontData");
        Class<?> pair = Class.forName("kotlin.Pair", false, loader);
        Method getData = ClockContract.method(provider, "getClockFontData", data);
        getType = ClockContract.method(data, "getFontType", int.class);
        getPath = ClockContract.method(data, "getFontPath", String.class);
        getHeights = ClockContract.method(data, "getFontHeights", List.class);
        getWeight = ClockContract.method(data, "getFontWeight", Integer.class);
        getCorners = ClockContract.method(data, "getFontRoundedCorners", Integer.class);
        this.digit = digit;
        this.clock = clock;
        // ClockNonePaddingTextView.i(): rebuilds the slot Typeface from b0/d0 (fixFontType, settings).
        rebuild = ClockContract.method(digit, "i", void.class);
        applyTypeface = ClockContract.method(digit.getSuperclass(), "setTypeface", void.class,
                android.graphics.Typeface.class);
        admitted = ClockContract.method(provider, "canApplyStretchFont", boolean.class, Integer.class, int.class);
        clockType = ClockContract.method(clock, "getClockType", int.class);
        fontData = data.getDeclaredConstructor(int.class, String.class, Integer.class, Integer.class, List.class);
        setFont = ClockContract.method(clock, "setFontType", void.class, data);
        currentData = ClockContract.field(clock, "T0", data);
        slotType = ClockContract.field(digit, "b0", int.class);
        slotAxes = ClockContract.field(digit, "d0", String.class);
        variable = ClockContract.field(digit.getSuperclass(), "G", boolean.class);
        create = ClockContract.method(provider, "getClockView", clock, int.class);
        prepare = ClockContract.method(provider, "getClockView", clock, int.class, boolean.class);
        measure = ClockContract.method(provider, "measureClockSize", pair, int.class);
        List<ClockHooks.HookHandle> hooks = new ArrayList<>();
        try {
            hooks.add(ClockHooks.hookMethod(create, () -> scope("visible")));
            hooks.add(ClockHooks.hookMethod(prepare, () -> scope("prepare")));
            hooks.add(ClockHooks.hookMethod(measure, () -> scope("measure")));
            hooks.add(ClockHooks.hookMethod(getData, () -> new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Scope scope = providerScope.get();
                    if (scope == null || scope.provider != p.thisObject) return;
                    scope.log("CLOCK_FONT_DATA_INTERCEPTED", "stage=providerGet data=" + (p.getResult() != null));
                }
            }));
            hooks.add(ClockHooks.hookMethod(rebuild, () -> new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!p.hasThrowable()) adaptiveTypeface((TextView) p.thisObject);
                }
            }));
            hooks.add(ClockHooks.hookMethod(setFont, () -> new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    prepareFont(p);
                }

                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!(p.getObjectExtra(TX) instanceof FontRequest request)) return;
                    if (p.hasThrowable()) {
                        log("CLOCK_PRESET_REJECTED", request, "reason=nativeSetter");
                        return;
                    }
                    try {
                        Object actual = currentData.get(p.thisObject);
                        if (actual == null || (int) getType.invoke(actual) != request.dataType) {
                            log("CLOCK_PRESET_REJECTED", request, "reason=nativeFontData");
                            return;
                        }
                        synchronized (owners) {
                            FontState s = owners.get(p.thisObject);
                            if (s != null && s.nativeData == request.original) s.applied = request;
                        }
                        log("CLOCK_PRESET_SELECTED", request, "type=" + request.dataType + " slot=" + request.slotType
                                + " font=OULGAdaptiveClock");
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                        log("CLOCK_PRESET_REJECTED", request, "reason=" + e.getClass().getSimpleName());
                    }
                }
            }));
            installedHooks.addAll(hooks);
        } catch (RuntimeException | LinkageError e) {
            for (ClockHooks.HookHandle hook : hooks) {
                try {
                    hook.unhook();
                } catch (RuntimeException ignored) {
                }
            }
            throw e;
        }
    }

    synchronized void dispose() {
        if (disposed) return;
        disposed = true;
        for (ClockHooks.HookHandle hook : installedHooks) {
            try {
                hook.unhook();
            } catch (RuntimeException ignored) {
            }
        }
        installedHooks.clear();
        synchronized (owners) {
            owners.clear();
        }
    }

    private XC_MethodHook scope(String role) {
        return new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (!active()) return;
                Scope outer = providerScope.get();
                String effectiveRole = outer != null && "measure".equals(outer.role) ? outer.role : role;
                Scope scope = new Scope(p.thisObject, effectiveRole,
                        outer == null ? ClockHooks.nextTraceId() : outer.id);
                p.setObjectExtra(TX, scope);
                p.setObjectExtra(TX + ".previous", outer);
                providerScope.set(scope);
                scope.log("CLOCK_PROVIDER_SCOPE_ENTER", "entry=" + role);
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.getObjectExtra(TX) == null) return;
                Scope outer = (Scope) p.getObjectExtra(TX + ".previous");
                if (outer == null) providerScope.remove();
                else providerScope.set(outer);
            }
        };
    }

    private void prepareFont(XC_MethodHook.MethodHookParam p) {
        Object owner = p.thisObject;
        if (owner.getClass() != horizontal && owner.getClass() != vertical) return;
        Object input = p.args[0];
        if (input == null || !ClockHooks.loaderActive(loader)) return;
        try {
            Object role = category.invoke(owner);
            if (!(role instanceof Enum<?>) || !"LOCK_SCREEN".equals(((Enum<?>) role).name())) return;
            View view = (View) owner;
            FontState state;
            synchronized (owners) {
                state = owners.computeIfAbsent(view, ignored -> new FontState());
                state.remember(input);
            }
            if (!active()) return;
            Scope scope = providerScope.get();
            long id = scope == null ? ClockHooks.nextTraceId() : scope.id;
            int selected = (int) getType.invoke(input);
            String path = (String) getPath.invoke(input);
            int rounded = roundedType(selected, owner.getClass() == vertical, path);
            boolean sameData = rounded == SAME_FAMILY;
            int slot = owner.getClass() == vertical ? 805 : 804;
            String context = "fontTx=" + id + " owner=" + Integer.toHexString(System.identityHashCode(owner))
                    + " family=" + owner.getClass().getSimpleName()
                    + " role=" + (scope == null ? "direct" : scope.role);
            ClockHooks.trace("CLOCK_FONT_DATA_INTERCEPTED", context, "stage=nativeSetter type=" + selected
                    + " providerScope=" + (scope != null));
            Object heights = getHeights.invoke(input);
            String rejection = rejection(sameData ? slot : rounded, path, heights);
            // When the same native provider is on the stack, also verify Samsung's stretch gate.
            // Outside the provider scope the untouched height payload is already the OEM policy result.
            if (rejection == null && heights instanceof List<?> values && !values.isEmpty() && scope != null
                    && !Boolean.TRUE.equals(admitted.invoke(scope.provider, sameData ? selected : rounded,
                            clockType.invoke(owner)))) {
                rejection = "canApplyStretchFont";
            }
            if (rejection != null) {
                ClockHooks.trace("CLOCK_PRESET_REJECTED", context, "reason=" + rejection);
                return;
            }
            if (!sameData) {
                p.args[0] = roundedData(fontData, rounded, (Integer) getWeight.invoke(input),
                        (Integer) getCorners.invoke(input), (List<?>) heights);
            }
            p.setObjectExtra(TX, new FontRequest(id, sameData ? selected : rounded, slot, input, context));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_PRESET_REJECTED", "reason=" + e.getClass().getSimpleName());
        }
    }

    /**
     * After Samsung built the slot Typeface: on a lock-screen owner with the 804/805 contract, the
     * same variation string (wght, RNDN, HEGT computed by qn1.D with the p35 converter) is applied to
     * the OULG Adaptive Clock font instead. NonePaddingTextView.setTypeface keeps M/D in step, so the
     * measurement and the draw use one Typeface.
     */
    private void adaptiveTypeface(TextView slot) {
        if (!active()) return;
        try {
            int type = slotType.getInt(slot);
            if (type != 804 && type != 805) return;
            View owner = owner(slot);
            if (owner == null) return;
            Object role = category.invoke(owner);
            if (!(role instanceof Enum<?>) || !"LOCK_SCREEN".equals(((Enum<?>) role).name())) return;
            applyTypeface.invoke(slot, AdaptiveFont.typeface((String) slotAxes.get(slot)));
        } catch (ReflectiveOperationException | java.io.IOException | RuntimeException e) {
            ClockHooks.event("CLOCK_PRESET_REJECTED", "reason=adaptiveFont:" + e.getClass().getSimpleName());
        }
    }

    private View owner(View slot) {
        for (android.view.ViewParent parent = slot.getParent(); parent instanceof View view; parent = view.getParent()) {
            if (clock.isInstance(view)) return view;
        }
        return null;
    }

    /** Re-runs the native Typeface build on every digit slot so a toggle takes effect immediately. */
    private void refreshSlots(View owner) {
        List<View> pending = new ArrayList<>(List.of(owner));
        while (!pending.isEmpty()) {
            View view = pending.remove(pending.size() - 1);
            if (view instanceof android.view.ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) pending.add(group.getChildAt(i));
            } else if (digit.isInstance(view)) {
                try {
                    rebuild.invoke(view);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    ClockHooks.event("CLOCK_PRESET_REJECTED", "reason=slotRefresh");
                }
            }
        }
        owner.requestLayout();
        owner.invalidate();
    }

    private boolean active() {
        return !disposed && ClockHooks.loaderActive(loader) && ClockHooks.enabled(ProductFlags.CLOCK_ADAPTIVE);
    }

    void prime() {
        if (primed) return;
        primed = true;
        // The body is large, but a compiled caller can still bypass the hook's method entry.
        ClockHooks.deoptimize(setFont);
        ClockHooks.deoptimize(rebuild);
        ClockHooks.deoptimize(create);
        ClockHooks.deoptimize(prepare);
        ClockHooks.deoptimize(measure);
    }

    void configurationChanged() {
        boolean on = active();
        if (lastEnabled == on) return;
        lastEnabled = on;
        List<View> snapshot;
        synchronized (owners) { snapshot = new ArrayList<>(owners.keySet()); }
        for (View view : snapshot) {
            Object original;
            synchronized (owners) {
                FontState state = owners.get(view);
                original = state == null ? null : state.nativeData;
            }
            if (original == null) continue;
            try {
                setFont.invoke(view, original);
                // Same data (803-805) returns early in AbsClockView.setFontType: rebuild the slots anyway.
                refreshSlots(view);
                // The OEM setter rebuilds the slot Typeface synchronously (ClockNonePaddingTextView.h -> i).
                if (!on) ClockHooks.trace("CLOCK_PRESET_RESTORED",
                        "owner=" + Integer.toHexString(System.identityHashCode(view)),
                        "source=nativeData " + slotSummary(view));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                ClockHooks.event("CLOCK_PRESET_REJECTED", "reason=configurationReplay");
            }
        }
    }

    /**
     * Visible draw: corroborates the preset with the font that actually shapes the slot. Re-runs
     * whenever the slot's Typeface object changes, so a later OEM rewrite is reported.
     */
    void observe(View owner, TextView slot, String slotContext) {
        if (owner == null) return;
        synchronized (owners) {
            FontState state = owners.get(owner);
            if (state == null || state.applied == null) return;
            android.graphics.Typeface typeface = slot.getPaint().getTypeface();
            if (state.verified.get(slot.getId()) == typeface) return;
            state.verified.put(slot.getId(), typeface);
            try {
                int type = slotType.getInt(slot);
                FontProbe.Fingerprint rendered = FontProbe.rendered(slot.getPaint(), slot.getText());
                String rejection = type != state.applied.slotType ? "renderFontType"
                        : FontProbe.effectiveRejection(rendered, target(slot));
                String requested = (String) slotAxes.get(slot);
                String detail = "type=" + type + " variable=" + variable.getBoolean(slot)
                        + " requestedHegt=" + (requested != null && requested.contains("HEGT")) + " "
                        + (rendered == null ? "font=none" : rendered.describe());
                // HEGT animation rebuilds the Typeface per frame: log only a change of file or verdict.
                String verdict = (rejection == null ? "applied" : rejection) + "/"
                        + (rendered == null ? "none" : Long.toHexString(rendered.crc()));
                if (verdict.equals(state.verdicts.put(slot.getId(), verdict))) return;
                if (rejection != null) {
                    ClockHooks.trace("CLOCK_PRESET_RENDER_MISMATCH", slotContext + " fontTx=" + state.applied.id,
                            "reason=" + rejection + " " + detail);
                    return;
                }
                ClockHooks.trace("CLOCK_PRESET_RENDER_APPLIED", slotContext + " fontTx=" + state.applied.id,
                        "effective=true " + detail);
            } catch (IllegalAccessException | RuntimeException e) {
                ClockHooks.event("CLOCK_PRESET_REJECTED", "reason=renderInspection");
            }
        }
    }

    private FontProbe.Fingerprint target(TextView slot) {
        if (!targetResolved) {
            targetResolved = true;
            try {
                target = AdaptiveFont.fingerprint();
            } catch (java.io.IOException | RuntimeException e) {
                ClockHooks.event("CLOCK_PRESET_REJECTED", "reason=targetAsset");
            }
        }
        return target;
    }

    /** Counts visible digit slots shaped by the rounded file versus another file. */
    private String slotSummary(View owner) {
        int rounded = 0, other = 0, unknown = 0;
        List<View> pending = new ArrayList<>(List.of(owner));
        while (!pending.isEmpty()) {
            View view = pending.remove(pending.size() - 1);
            if (view instanceof android.view.ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) pending.add(group.getChildAt(i));
            } else if (digit.isInstance(view) && view.getVisibility() == View.VISIBLE) {
                TextView slot = (TextView) view;
                FontProbe.Fingerprint rendered;
                try {
                    rendered = FontProbe.rendered(slot.getPaint(), slot.getText());
                } catch (RuntimeException e) {
                    rendered = null;
                }
                FontProbe.Fingerprint wanted = target(slot);
                if (rendered == null || wanted == null) unknown++;
                else if (rendered.sameFile(wanted)) rounded++;
                else other++;
            }
        }
        return "adaptiveSlots=" + rounded + " otherSlots=" + other + " unknownSlots=" + unknown;
    }

    /** Same OEM payload with the family switched: weight, RNDN request and per-slot heights preserved. */
    static Object roundedData(Constructor<?> constructor, int rounded, Integer weight, Integer corners,
            List<?> heights) throws ReflectiveOperationException {
        return constructor.newInstance(rounded, "", weight, corners,
                heights == null ? null : new ArrayList<>(heights));
    }

    /**
     * Horizontal 804 / vertical 805 select fonts/9_One_Stretch_Clock_H.ttf through rl2.o, whose HEGT
     * contract the adaptive font reproduces. Apple style is independent of the Samsung font chosen
     * before: every digital font type (0, 800-802, the 803-805 stretch family, and others such as
     * 503 or 814 seen on device, or a downloaded font path) is moved to that contract; the
     * original data is remembered and restored when the style is switched back.
     */
    static int roundedType(int selected, boolean vertical) {
        return switch (selected) {
            case 803, 804, 805 -> SAME_FAMILY;
            default -> vertical ? 805 : 804;
        };
    }

    /** Same-family data is kept only when it does not point at a downloaded font file. */
    static int roundedType(int selected, boolean vertical, String path) {
        int rounded = roundedType(selected, vertical);
        return rounded == SAME_FAMILY && path != null && !path.isEmpty() ? (vertical ? 805 : 804) : rounded;
    }

    static String rejection(int rounded, String path, Object heights) {
        return validHeights(heights) ? null : "fontHeights";
    }

    static boolean validHeights(Object raw) {
        if (raw == null) return true;
        if (!(raw instanceof List<?> heights) || heights.size() > 5) return false;
        for (Object item : heights) {
            if (!(item instanceof Float height) || !Float.isFinite(height) || height < 1f) return false;
        }
        return true;
    }

    private static void log(String event, FontRequest r, String message) {
        ClockHooks.trace(event, r.context, message);
    }

    static final class FontState {
        Object nativeData;
        FontRequest applied;
        /** Slot id -> Typeface already verified for the current request. */
        final Map<Integer, Object> verified = new java.util.HashMap<>();
        /** Slot id -> last logged verdict for the current request. */
        final Map<Integer, String> verdicts = new java.util.HashMap<>();

        void remember(Object data) {
            nativeData = data;
            applied = null;
            verified.clear();
            verdicts.clear();
        }
    }

    private record FontRequest(long id, int dataType, int slotType, Object original, String context) {}
    private record Scope(Object provider, String role, long id) {
        void log(String event, String message) {
            ClockHooks.trace(event, "fontTx=" + id + " role=" + role, message);
        }
    }
}
