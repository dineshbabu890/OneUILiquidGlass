package io.github.igorcv88.oneuiliquidglass.diagnostics;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Window discovery restricted to the Settings activities launched by the two connectivity actions. */
public final class ConnectivityDialogProbe {
    private static boolean installed;

    private ConnectivityDialogProbe() {}

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        try {
            XposedBridge.hookMethod(Activity.class.getDeclaredMethod("onPostResume"), new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable()) return;
                    Activity activity = (Activity) p.thisObject;
                    Intent intent = activity.getIntent();
                    String action = intent == null ? null : intent.getAction();
                    String owner = activity.getClass().getName();
                    if (!"com.samsung.android.settings.bluetooth.BluetoothScanDialog".equals(owner)
                            && !"com.samsung.android.settings.wifi.WifiPickerDialog".equals(owner)) return;
                    Window window = activity.getWindow();
                    View decor = window == null ? null : window.peekDecorView();
                    if (decor == null) return;
                    ViewTreeObserver observer = decor.getViewTreeObserver();
                    if (!observer.isAlive()) return;
                    observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                        @Override public boolean onPreDraw() {
                            if (activity.isFinishing()) {
                                if (observer.isAlive()) observer.removeOnPreDrawListener(this);
                                return true;
                            }
                            if (decor.getWidth() <= 0 || decor.getHeight() <= 0 || !decor.isAttachedToWindow()) return true;
                            if (observer.isAlive()) observer.removeOnPreDrawListener(this);
                            report(activity, window, decor, action);
                            return true;
                        }
                    });
                }
            });
            Probe.log("CONNECTIVITY_DIALOG_HOOK", "installed=true");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Probe.error("CONNECTIVITY_DIALOG_DISCOVERY_FAILED", e);
        }
    }

    private static void report(Activity activity, Window window, View decor, String action) {
        Drawable background = decor.getBackground();
        WindowManager.LayoutParams attrs = window.getAttributes();
        StringBuilder shape = new StringBuilder();
        Drawable fill = background;
        if (fill instanceof InsetDrawable) fill = ((InsetDrawable) fill).getDrawable();
        if (fill instanceof GradientDrawable)
            shape.append(" radius=").append(((GradientDrawable) fill).getCornerRadius());
        if (background != null) {
            Outline outline = new Outline();
            background.getOutline(outline);
            Rect bounds = new Rect();
            if (outline.getRect(bounds)) shape.append(" outline=").append(bounds.toShortString());
        }
        View panel = decor.findViewById(android.R.id.content);
        Probe.log("CONNECTIVITY_DIALOG_DISCOVERY", "action=" + action + " activity=" + activity.getClass().getName()
                + " window=" + window.getClass().getName() + " type=" + attrs.type + " dim=" + attrs.dimAmount
                + " decor=" + decor.getClass().getName() + " size=" + decor.getWidth() + "x" + decor.getHeight()
                + " clip=" + decor.getClipToOutline() + " background="
                + (background == null ? "none" : background.getClass().getName()) + " fill="
                + (fill == null ? "none" : fill.getClass().getName()) + " content="
                + (panel == null ? "none" : panel.getClass().getName()) + shape + " surfaces=" + surfaces(decor, 0, new int[]{18}));
    }
    private static String surfaces(View view, int depth, int[] budget) {
        if (depth > 5 || budget[0]-- <= 0 || view.getWidth() <= 0 || view.getHeight() <= 0) return "";
        Drawable bg = view.getBackground();
        String out = "";
        if (bg != null) {
            Outline outline = new Outline();
            bg.getOutline(outline);
            Rect bounds = new Rect();
            out = view.getClass().getSimpleName() + "/" + bg.getClass().getSimpleName() + "/"
                    + view.getWidth() + "x" + view.getHeight() + "/" + view.getClipToOutline()
                    + (outline.getRect(bounds) ? "/" + bounds.toShortString() + "/r" + outline.getRadius() : "") + ";";
        }
        if (view instanceof android.view.ViewGroup group) {
            for (int i = 0; i < group.getChildCount() && budget[0] > 0; i++)
                out += surfaces(group.getChildAt(i), depth + 1, budget);
        }
        return out;
    }
}
