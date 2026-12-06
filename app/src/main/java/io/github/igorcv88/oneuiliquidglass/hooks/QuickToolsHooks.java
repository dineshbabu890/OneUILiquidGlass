package io.github.igorcv88.oneuiliquidglass.hooks;

import android.database.Cursor;
import android.graphics.Point;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;

/** Admits the native blur region and scopes the optical material to the verified panel. */
public final class QuickToolsHooks {
    private static final String PANEL = Config.QUICK_TOOLS_PACKAGE + ".controlpanel.SGPControlPanelView";
    private static final long SUPPORTED_VERSION = 942300000L;
    private static final int CONTAINER = 0x7f0900ef;
    private static final int CORNER_RESOURCE = 0x7f070071;
    private static final int MEDIA = 0x7f090211;
    private static final int STROKE = 0x7f090081;
    private static final int WINDOW_TYPE = 2280;
    private static final String TAGGED = QuickToolsHooks.class.getName() + ".tagged";
    private static final String MATERIAL = QuickToolsHooks.class.getName() + ".material";
    static final int INPUT_BLUR_PX = 32;
    private static final String REPORT = QuickToolsHooks.class.getName() + ".report";
    private static final ThreadLocal<Update> UPDATING = new ThreadLocal<>();

    private static final class Update {
        final int corners;
        boolean tagged;

        Update(int corners) { this.corners = corners; }
    }

    static float carrier(float supplied, int resourcePx) {
        return resourcePx > 0 && supplied == resourcePx ? supplied * (9f / 8f) : supplied;
    }

    public static boolean admits(String pkg, String process) {
        return Config.QUICK_TOOLS_PACKAGE.equals(pkg) && pkg.equals(process);
    }

    public static void install(ClassLoader loader) {
        try {
            Class<?> panel = Class.forName(PANEL, false, loader);
            Class<?> builder = Class.forName("android.view.SemBlurInfo$Builder", false, loader);
            Method update = panel.getDeclaredMethod("e");
            Method open = panel.getDeclaredMethod("c", int.class, Point.class, Point.class);
            Method attach = panel.getDeclaredMethod("onAttachedToWindow");
            Method corner = builder.getDeclaredMethod("setBackgroundCornerRadius", float.class);
            Method blurRadius;
            try { blurRadius = builder.getMethod("setRadius", int.class); }
            catch (NoSuchMethodException ignored) { blurRadius = builder.getMethod("setBlurRadius", int.class); }
            Method setRadius = blurRadius;
            if (update.getReturnType() != void.class || open.getReturnType() != void.class
                    || corner.getReturnType() != builder) {
                Probe.log("QUICK_TOOLS_ABI", "unsupported method signatures");
                return;
            }
            update.setAccessible(true);
            XposedBridge.hookMethod(corner, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    Update state = UPDATING.get();
                    if (state == null) return;
                    float input = (float) p.args[0];
                    float tagged = carrier(input, state.corners);
                    if (tagged == input) return;
                    try {
                        // Smaller preblur keeps detail available for the real compositor lens.
                        setRadius.invoke(p.thisObject, INPUT_BLUR_PX);
                        p.args[0] = tagged;
                        state.tagged = true;
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        Probe.error("QUICK_TOOLS_INPUT_BLUR_FAILED", e);
                    }
                }
            });
            XposedBridge.hookMethod(update, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    p.setObjectExtra(TAGGED, UPDATING.get());
                    View root = (View) p.thisObject;
                    String gate = eligibility(root);
                    Update state = allowed(gate) ? new Update(
                            root.getResources().getDimensionPixelSize(CORNER_RESOURCE)) : null;
                    p.setObjectExtra(REPORT, gate);
                    UPDATING.set(state);
                }

                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Update state = UPDATING.get();
                    Update previous = (Update) p.getObjectExtra(TAGGED);
                    if (previous == null) UPDATING.remove();
                    else UPDATING.set(previous);
                    boolean tagged = state != null && state.tagged && !p.hasThrowable();
                    View root = (View) p.thisObject;
                    XposedHelpers.setAdditionalInstanceField(root, TAGGED, tagged);
                    report(root, (String) p.getObjectExtra(REPORT), state, tagged);
                    applyMaterial(root, tagged);
                }
            });
            XposedBridge.hookMethod(attach, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable()) return;
                    if (allowed(eligibility((View) p.thisObject)) || Boolean.TRUE.equals(
                            XposedHelpers.getAdditionalInstanceField(p.thisObject, TAGGED))) {
                        refresh(update, p.thisObject);
                    }
                }
            });
            XposedBridge.hookMethod(open, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    boolean enabled = allowed(eligibility((View) p.thisObject));
                    boolean tagged = Boolean.TRUE.equals(
                            XposedHelpers.getAdditionalInstanceField(p.thisObject, TAGGED));
                    if (enabled != tagged) refresh(update, p.thisObject);
                }

                @Override protected void afterHookedMethod(MethodHookParam p) {
                    View root = (View) p.thisObject;
                    applyMaterial(root, !p.hasThrowable()
                            && Boolean.TRUE.equals(XposedHelpers.getAdditionalInstanceField(root, TAGGED)));
                }
            });
            QuickToolsMaterial.installStrokeHook();
            Probe.log("QUICK_TOOLS_INSTALL", "Optics 20: e/c/attach/builder hooks registered");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Probe.error("QUICK_TOOLS_INSTALL_FAILED", e);
        }
    }

    private static void applyMaterial(View root, boolean tagged) {
        View host = root.findViewById(CONTAINER);
        if (host == null) return;
        QuickToolsMaterial current = (QuickToolsMaterial)
                XposedHelpers.getAdditionalInstanceField(host, MATERIAL);
        View stroke = root.findViewById(STROKE);
        View media = root.findViewById(MEDIA);
        if (current != null && (!tagged || !current.owns(host, stroke, media))) {
            current.release();
            clearMaterial(host, current);
            current = null;
        }
        if (!tagged) return;
        try {
            int radius = root.getResources().getDimensionPixelSize(CORNER_RESOURCE);
            float corner = carrier(radius, radius);
            if (current != null) current.update(corner);
            else XposedHelpers.setAdditionalInstanceField(host, MATERIAL,
                    new QuickToolsMaterial(host, stroke, media, corner));
        } catch (RuntimeException | LinkageError e) {
            if (current != null) {
                current.release();
                clearMaterial(host, current);
            }
            Probe.error("QUICK_TOOLS_MATERIAL_FAILED", e);
        }
    }

    static void clearMaterial(View host, QuickToolsMaterial material) {
        if (XposedHelpers.getAdditionalInstanceField(host, MATERIAL) == material)
            XposedHelpers.removeAdditionalInstanceField(host, MATERIAL);
    }

    private static void refresh(Method update, Object panel) {
        try {
            update.invoke(panel);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Probe.error("QUICK_TOOLS_REFRESH_FAILED", e);
        }
    }

    private static boolean allowed(String gate) { return "eligible".equals(gate); }

    private static String eligibility(View panel) {
        try {
            if (!PANEL.equals(panel.getClass().getName())) return "class";
            if (!(panel.getLayoutParams() instanceof WindowManager.LayoutParams)) return "window-params";
            WindowManager.LayoutParams window = (WindowManager.LayoutParams) panel.getLayoutParams();
            if (window.type != WINDOW_TYPE || !"ThumbsUpControlPanel".contentEquals(window.getTitle()))
                return "window-identity";
            if (!(panel.findViewById(CONTAINER) instanceof FrameLayout)) return "host";
            var context = panel.getContext();
            if (context.getPackageManager().getPackageInfo(Config.QUICK_TOOLS_PACKAGE, 0)
                    .getLongVersionCode() != SUPPORTED_VERSION) return "version";
            if (panel.getResources().getDimensionPixelSize(CORNER_RESOURCE) <= 0) return "radius-resource";
            if (!Tuning.quickToolsCompositorReady()) return "compositor";
            try (Cursor cursor = context.getContentResolver().query(
                    Config.QUICK_TOOLS_CONFIG, null, null, null, null)) {
                if (cursor == null || !cursor.moveToFirst()) return "config-unavailable";
                return cursor.getInt(0) == 1 ? "eligible" : "master-off";
            }
        } catch (Exception | LinkageError e) {
            return "error:" + e.getClass().getSimpleName();
        }
    }

    private static void report(View root, String gate, Update state, boolean tagged) {
        String result = gate + "/" + tagged + "/" + (state == null ? 0 : state.corners);
        if (result.equals(XposedHelpers.getAdditionalInstanceField(root, REPORT))) return;
        XposedHelpers.setAdditionalInstanceField(root, REPORT, result);
        View outer = root.findViewById(CONTAINER);
        View stroke = root.findViewById(STROKE);
        Probe.log("QUICK_TOOLS_REGION", "gate=" + gate + " tagged=" + tagged
                + " radiusLocal=" + (state == null ? 0 : state.corners)
                + " carrierLocal=" + (tagged ? carrier(state.corners, state.corners) : 0f)
                + " inputBlur=" + (tagged ? INPUT_BLUR_PX : "native")
                + " outer=" + fillInfo(outer) + " media=" + fillInfo(root.findViewById(MEDIA))
                + " strokeVisibility=" + (stroke == null ? "missing" : stroke.getVisibility()));
    }

    private static String fillInfo(View view) {
        if (view == null || view.getBackground() == null) return "none";
        if (!(view.getBackground() instanceof GradientDrawable))
            return view.getBackground().getClass().getSimpleName();
        GradientDrawable fill = (GradientDrawable) view.getBackground();
        return fill.getColor() == null ? "gradient" : Integer.toHexString(fill.getColor().getDefaultColor());
    }

    private QuickToolsHooks() {}
}
