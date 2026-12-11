package io.github.igorcv88.oneuiliquidglass.hooks;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.BackgroundBlurBridge;
import io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;

/**
 * Window-local Liquid Glass material for Samsung's native Settings Wi-Fi and Bluetooth selector
 * modal dialogs ({@code WifiPickerDialog} and {@code BluetoothScanDialog}).
 *
 * <p>Scoped strictly to the {@code TYPE_APPLICATION} modal dialog decor added by those two verified
 * activities, preserving window dim, inset outline/padding, dynamic list resizing, and reversibly
 * neutralizing the inner {@code LinearLayout}'s opaque native {@code BackgroundBlurDrawable} so
 * blur and dark color curves are never duplicated.
 */
public final class ConnectivityDialogGlass {
    static final String WIFI_DIALOG = "com.samsung.android.settings.wifi.WifiPickerDialog";
    static final String BLUETOOTH_DIALOG = "com.samsung.android.settings.bluetooth.BluetoothScanDialog";
    private static final String NATIVE_BLUR_CLASS =
            "com.android.internal.graphics.drawable.BackgroundBlurDrawable";
    private static final String ADMISSION = ConnectivityDialogGlass.class.getName() + ".admission";
    private static final int EDGE_INPUT_PX = 6;
    private static final int BODY_BLUR_PX = 52;
    private static final int DARK_FALLBACK_RGB = 0x00252528;
    private static final int LIGHT_FALLBACK_RGB = 0x00fcfcff;
    private static boolean installed;

    private ConnectivityDialogGlass() {}

    public static boolean admits(String pkg, String process) {
        return Config.SETTINGS_PACKAGE.equals(pkg) && Config.SETTINGS_PACKAGE.equals(process);
    }

    public static boolean ownsActivity(String className) {
        return WIFI_DIALOG.equals(className) || BLUETOOTH_DIALOG.equals(className);
    }

    static boolean admitsWindowType(
            String activityClass,
            boolean finishing,
            boolean destroyed,
            WindowManager.LayoutParams attrs) {
        return ownsActivity(activityClass)
                && !finishing
                && !destroyed
                && attrs != null
                && attrs.type == WindowManager.LayoutParams.TYPE_APPLICATION;
    }

    static Activity unwrapActivity(Context context) {
        Context current = context;
        for (int hop = 0; hop < 16 && current instanceof ContextWrapper; hop++) {
            if (current instanceof Activity) return (Activity) current;
            Context base = ((ContextWrapper) current).getBaseContext();
            if (base == current) return null;
            current = base;
        }
        return current instanceof Activity ? (Activity) current : null;
    }

    public static synchronized void install(ClassLoader loader) {
        if (installed) return;
        installed = true;
        try {
            Class<?> manager = Class.forName("android.view.WindowManagerImpl", false, loader);
            XposedBridge.hookMethod(
                    manager.getMethod("addView", View.class, ViewGroup.LayoutParams.class),
                    new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            if (p.hasThrowable()
                                    || !(p.args[0] instanceof View)
                                    || !(p.args[1] instanceof WindowManager.LayoutParams)) return;
                            View decor = (View) p.args[0];
                            WindowManager.LayoutParams attrs = (WindowManager.LayoutParams) p.args[1];
                            Activity activity = unwrapActivity(decor.getContext());
                            if (activity == null || !admitsWindowType(
                                    activity.getClass().getName(),
                                    activity.isFinishing(),
                                    activity.isDestroyed(),
                                    attrs)) return;
                            attach(activity, decor);
                        }
                    });
            Probe.log("CONNECTIVITY_GLASS_HOOK", "installed=true");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Probe.error("CONNECTIVITY_GLASS_HOOK_FAILED", e);
        }
    }

    private static void attach(Activity activity, View decor) {
        if (decor.getBackground() instanceof Material
                || XposedHelpers.getAdditionalInstanceField(decor, ADMISSION) != null) return;
        Admission admission = new Admission(activity, decor);
        XposedHelpers.setAdditionalInstanceField(decor, ADMISSION, admission);
        admission.start();
    }

    interface BridgeFactory {
        BackgroundBlurBridge create() throws ReflectiveOperationException;
    }

    interface OpticsDrawer {
        boolean draw(Object token, Canvas canvas, float x, float y, float w, float h,
                float radius, float density, boolean lightScene);
    }

    interface Session {
        void recheckConfig();
        void release();
    }

    static Session installForTest(
            View decor,
            String owner,
            Supplier<String> configSupplier,
            BridgeFactory bridgeFactory,
            OpticsDrawer opticsDrawer,
            Predicate<Drawable> nativeBlurDetector) throws ReflectiveOperationException {
        if (!ownsActivity(owner)) return null;
        InsetDrawable original = extractInset(decor);
        GradientDrawable fill = original == null ? null : extractGradient(original);
        if (decor.getWidth() <= 0 || decor.getHeight() <= 0 || fill == null || !supportedGradient(fill))
            return null;
        syncDecorBounds(decor, original);
        if (fill.getBounds().isEmpty()) return null;
        if (!"enabled".equals(configSupplier.get())) return null;
        Material material = new Material(
                decor,
                owner,
                original,
                fill,
                decor.getContext().getContentResolver(),
                configSupplier,
                bridgeFactory,
                opticsDrawer,
                nativeBlurDetector,
                false);
        decor.setBackground(material);
        syncDecorBounds(decor, material);
        original.setCallback(material);
        material.start();
        return material;
    }

    private static void syncDecorBounds(View decor, Drawable target) {
        int w = decor.getWidth(), h = decor.getHeight();
        if (w <= 0 || h <= 0) return;
        Rect current = target.getBounds();
        if (current.left != 0 || current.top != 0 || current.right != w || current.bottom != h) {
            target.setBounds(0, 0, w, h);
        }
    }

    private static InsetDrawable extractInset(View decor) {
        Drawable bg = decor.getBackground();
        return bg instanceof InsetDrawable ? (InsetDrawable) bg : null;
    }

    private static GradientDrawable extractGradient(InsetDrawable inset) {
        Drawable inner = inset.getDrawable();
        return inner instanceof GradientDrawable ? (GradientDrawable) inner : null;
    }

    private static boolean supportedGradient(GradientDrawable fill) {
        ColorStateList color = fill.getColor();
        return fill.getShape() == GradientDrawable.RECTANGLE
                && fill.getCornerRadii() == null
                && fill.getCornerRadius() > 0f
                && (color == null || !color.isStateful());
    }

    static boolean isDefaultNativeBlur(Drawable d) {
        return d != null && NATIVE_BLUR_CLASS.equals(d.getClass().getName());
    }

    private static String queryConfigStatus(ContentResolver resolver) {
        try (Cursor cursor = resolver.query(Config.CONNECTIVITY_CONFIG, null, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst() || cursor.getColumnCount() < 2)
                return "config-empty";
            if (cursor.getInt(0) != 1) return "master-off";
            return cursor.getInt(1) == 1 ? "enabled" : "qs-off";
        } catch (SecurityException e) {
            return "config-denied";
        } catch (RuntimeException e) {
            return "config-" + e.getClass().getSimpleName();
        }
    }

    private static final class Admission implements View.OnAttachStateChangeListener,
            View.OnLayoutChangeListener, ViewTreeObserver.OnPreDrawListener {
        final Activity activity;
        final View decor;
        final String owner;
        final BooleanSupplier compositorReady = Tuning::quickToolsCompositorReady;
        ViewTreeObserver traversal;
        String lastReason;
        boolean stopped;

        Admission(Activity activity, View decor) {
            this.activity = activity;
            this.decor = decor;
            this.owner = activity.getClass().getName();
        }

        void start() {
            decor.addOnAttachStateChangeListener(this);
            decor.addOnLayoutChangeListener(this);
            if (decor.isAttachedToWindow()) watch();
            else report("await-attach");
        }

        void watch() {
            ViewTreeObserver current = decor.getViewTreeObserver();
            if (current == traversal || !current.isAlive()) return;
            if (traversal != null && traversal.isAlive()) traversal.removeOnPreDrawListener(this);
            traversal = current;
            traversal.addOnPreDrawListener(this);
        }

        void stop() {
            if (stopped) return;
            stopped = true;
            if (traversal != null && traversal.isAlive()) traversal.removeOnPreDrawListener(this);
            decor.removeOnLayoutChangeListener(this);
            decor.removeOnAttachStateChangeListener(this);
            XposedHelpers.removeAdditionalInstanceField(decor, ADMISSION);
        }

        void report(String reason) {
            if (reason.equals(lastReason)) return;
            lastReason = reason;
            Probe.log("CONNECTIVITY_GLASS_ADMISSION", "owner=" + owner + " reason=" + reason);
        }

        @Override public void onViewAttachedToWindow(View view) { watch(); }
        @Override public void onViewDetachedFromWindow(View view) { report("closed"); stop(); }
        @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                int oldL, int oldT, int oldR, int oldB) { if (!stopped) watch(); }

        @Override public boolean onPreDraw() {
            if (activity.isFinishing() || activity.isDestroyed()) { report("closed"); stop(); return true; }
            if (!decor.isAttachedToWindow()) { report("await-attach"); return true; }
            if (!decor.isHardwareAccelerated()) { report("await-hardware"); return true; }
            if (decor.getWindowToken() == null) { report("await-token"); return true; }
            InsetDrawable original = extractInset(decor);
            if (original == null) { report("await-inset-background"); return true; }
            GradientDrawable fill = extractGradient(original);
            if (fill == null) { report("await-gradient"); return true; }
            if (decor.getWidth() <= 0 || decor.getHeight() <= 0) {
                report("await-layout");
                return true;
            }
            syncDecorBounds(decor, original);
            if (fill.getBounds().isEmpty()) {
                report("await-layout");
                return true;
            }
            if (!supportedGradient(fill)) { report("unsupported-gradient"); stop(); return true; }
            if (!compositorReady.getAsBoolean()) { report("compositor-unavailable"); stop(); return true; }
            ContentResolver resolver = decor.getContext().getContentResolver();
            String config = queryConfigStatus(resolver);
            if (!"enabled".equals(config)) { report(config); stop(); return true; }
            Material material = null;
            try {
                QsCapsuleOptics capsuleOptics = new QsCapsuleOptics();
                material = new Material(
                        decor,
                        owner,
                        original,
                        fill,
                        resolver,
                        () -> queryConfigStatus(resolver),
                        () -> BackgroundBlurBridge.create(decor),
                        capsuleOptics::draw,
                        ConnectivityDialogGlass::isDefaultNativeBlur,
                        true);
                stop();
                decor.setBackground(material);
                syncDecorBounds(decor, material);
                original.setCallback(material);
                material.start();
                report("installed");
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                if (material != null) material.release();
                report("blur-factory-or-background-failed");
                stop();
                Probe.error("CONNECTIVITY_GLASS_FAILED", e);
            }
            return true;
        }
    }

    private static final class ChildBlurLease {
        final View view;
        final Drawable drawable;
        final int savedAlpha;
        final boolean savedVisible;
        final int padL, padT, padR, padB;

        ChildBlurLease(View view, Drawable drawable) {
            this.view = view;
            this.drawable = drawable;
            this.savedAlpha = drawable.getAlpha();
            this.savedVisible = drawable.isVisible();
            this.padL = view.getPaddingLeft();
            this.padT = view.getPaddingTop();
            this.padR = view.getPaddingRight();
            this.padB = view.getPaddingBottom();
        }

        void suppress() {
            drawable.setAlpha(0);
            drawable.setVisible(false, false);
            view.setBackground(null);
            view.setPadding(padL, padT, padR, padB);
        }

        void restore() {
            if (view.getBackground() == null) {
                view.setBackground(drawable);
                view.setPadding(padL, padT, padR, padB);
            }
            drawable.setVisible(savedVisible || view.isShown(), false);
            drawable.setAlpha(savedAlpha);
            view.invalidate();
        }
    }

    private static final class Material extends DrawableWrapper
            implements View.OnAttachStateChangeListener, View.OnLayoutChangeListener, Session {
        private final View decor;
        private final String owner;
        private final InsetDrawable original;
        private final GradientDrawable inner;
        private final ContentResolver resolver;
        private final Supplier<String> configSupplier;
        private final OpticsDrawer optics;
        private final Predicate<Drawable> nativeBlurDetector;
        private final boolean registerResolverObserver;
        private final BackgroundBlurBridge blur, body;
        private final GradientDrawable glaze = new GradientDrawable();
        private final List<ChildBlurLease> childBlurs = new ArrayList<>(2);
        private final Rect bounds = new Rect();
        private final float[] taggedCorners = new float[8];
        private final float[] bodyCorners = new float[8];
        private final float density;
        private final ContentObserver observer;
        private final ViewTreeObserver.OnPreDrawListener preDraw;
        private ViewTreeObserver traversal;
        private boolean observing, released, failed, drawn;
        private float sent = -1f, bodyRadius = -1f;

        Material(
                View decor,
                String owner,
                InsetDrawable original,
                GradientDrawable inner,
                ContentResolver resolver,
                Supplier<String> configSupplier,
                BridgeFactory bridgeFactory,
                OpticsDrawer optics,
                Predicate<Drawable> nativeBlurDetector,
                boolean registerResolverObserver)
                throws ReflectiveOperationException {
            super(original);
            this.decor = decor;
            this.owner = owner;
            this.original = original;
            this.inner = inner;
            this.resolver = resolver;
            this.configSupplier = configSupplier;
            this.optics = optics;
            this.nativeBlurDetector = nativeBlurDetector;
            this.registerResolverObserver = registerResolverObserver;
            density = decor.getResources().getDisplayMetrics().density;
            glaze.setShape(GradientDrawable.RECTANGLE);
            blur = bridgeFactory.create();
            try {
                body = bridgeFactory.create();
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                blur.release();
                throw e;
            }
            blur.setNeutralCurve(true);
            body.setNeutralCurve(true);
            observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override public void onChange(boolean selfChange) { recheckConfig(); }
            };
            preDraw = () -> {
                if (failed || decor.getBackground() != this) {
                    release();
                } else {
                    suppressChildBlurs(decor, 0, new int[] {48});
                }
                return true;
            };
        }

        void start() {
            suppressChildBlurs(decor, 0, new int[] {48});
            decor.addOnAttachStateChangeListener(this);
            decor.addOnLayoutChangeListener(this);
            traversal = decor.getViewTreeObserver();
            if (traversal.isAlive()) traversal.addOnPreDrawListener(preDraw);
            if (registerResolverObserver) {
                resolver.registerContentObserver(
                        Uri.parse("content://" + Config.AUTHORITY), true, observer);
                observing = true;
            }
        }

        @Override public void recheckConfig() {
            if (!"enabled".equals(configSupplier.get())) release();
        }

        private void suppressChildBlurs(View current, int depth, int[] budget) {
            if (released || failed || depth > 7 || budget[0]-- <= 0) return;
            if (current != decor) {
                Drawable bg = current.getBackground();
                if (bg != null && nativeBlurDetector.test(bg)) {
                    ChildBlurLease lease = new ChildBlurLease(current, bg);
                    lease.suppress();
                    childBlurs.add(lease);
                }
            }
            if (current instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) current;
                for (int i = 0; i < group.getChildCount() && budget[0] > 0; i++) {
                    suppressChildBlurs(group.getChildAt(i), depth + 1, budget);
                }
            }
        }

        private void restoreChildBlurs() {
            for (int i = childBlurs.size() - 1; i >= 0; i--) {
                childBlurs.get(i).restore();
            }
            childBlurs.clear();
        }

        static boolean isLightTheme(View decor, GradientDrawable fill) {
            ColorStateList color = fill.getColor();
            if (color != null) {
                int argb = color.getDefaultColor();
                if ((argb >>> 24) != 0) {
                    int r = (argb >> 16) & 0xff, g = (argb >> 8) & 0xff, b = argb & 0xff;
                    return (0.2126f * r + 0.7152f * g + 0.0722f * b) > 127.5f;
                }
            }
            int night = decor.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            return night == Configuration.UI_MODE_NIGHT_NO;
        }

        static int glazeColor(GradientDrawable fill, boolean lightTheme) {
            ColorStateList color = fill.getColor();
            int rgb = color == null ? 0 : (color.getDefaultColor() & 0x00ffffff);
            if (rgb == 0) rgb = lightTheme ? LIGHT_FALLBACK_RGB : DARK_FALLBACK_RGB;
            else if (lightTheme) {
                int r = (rgb >> 16) & 0xff, g = (rgb >> 8) & 0xff, b = rgb & 0xff;
                if ((0.2126f * r + 0.7152f * g + 0.0722f * b) < 127.5f) rgb = LIGHT_FALLBACK_RGB;
            }
            return rgb | (lightTheme ? 0x54000000 : 0x40000000);
        }

        @Override public void draw(Canvas canvas) {
            if (released || failed || !canvas.isHardwareAccelerated()) {
                original.draw(canvas);
                return;
            }
            suppressChildBlurs(decor, 0, new int[] {48});
            syncDecorBounds(decor, this);
            inner.copyBounds(bounds);
            if (bounds.isEmpty()) {
                original.draw(canvas);
                return;
            }
            float radius = QuickSettingsGlass.opticalRadius(
                    inner.getCornerRadius(), bounds.width(), bounds.height());
            float tag = QuickSettingsGlass.edgeTag(radius);
            if (tag < 0f) {
                failAndFallback(canvas, null);
                return;
            }
            try {
                if (tag != sent) {
                    java.util.Arrays.fill(taggedCorners, tag);
                    blur.update(EDGE_INPUT_PX, 0, taggedCorners);
                    sent = tag;
                }
                if (radius != bodyRadius) {
                    java.util.Arrays.fill(bodyCorners, (float) Math.floor(radius));
                    body.update(BODY_BLUR_PX, 0, bodyCorners);
                    glaze.setCornerRadius(radius);
                    bodyRadius = radius;
                }
                boolean lightTheme = isLightTheme(decor, inner);
                glaze.setColor(glazeColor(inner, lightTheme));
                body.draw(canvas, bounds);
                blur.draw(canvas, bounds);
                glaze.setBounds(bounds);
                glaze.draw(canvas);
                if (!optics.draw(this, canvas, bounds.left, bounds.top,
                        bounds.width(), bounds.height(), radius, density, lightTheme)) {
                    failAndFallback(canvas, null);
                    return;
                }
                if (!drawn) {
                    drawn = true;
                    Probe.log("CONNECTIVITY_GLASS_APPLIED", "owner=" + owner
                            + " bounds=" + bounds.toShortString()
                            + " tag=" + tag + " light=" + lightTheme
                            + " childBlurs=" + childBlurs.size());
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                failAndFallback(canvas, e);
            }
        }

        private void failAndFallback(Canvas canvas, Throwable error) {
            failed = true;
            release();
            original.draw(canvas);
            decor.invalidate();
            if (error != null) Probe.error("CONNECTIVITY_GLASS_DRAW_FAILED", error);
        }

        @Override public void release() {
            if (released) return;
            released = true;
            decor.removeOnAttachStateChangeListener(this);
            decor.removeOnLayoutChangeListener(this);
            if (traversal != null && traversal.isAlive()) traversal.removeOnPreDrawListener(preDraw);
            if (observing) {
                observing = false;
                resolver.unregisterContentObserver(observer);
            }
            blur.release();
            body.release();
            restoreChildBlurs();
            if (decor.getBackground() == this) decor.setBackground(original);
            decor.invalidate();
        }

        @Override public void onViewAttachedToWindow(View view) {}
        @Override public void onViewDetachedFromWindow(View view) { release(); }
        @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                int oldL, int oldT, int oldR, int oldB) {
            if (!released && !failed) suppressChildBlurs(decor, 0, new int[] {48});
        }
    }
}
