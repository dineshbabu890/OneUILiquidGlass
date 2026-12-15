package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The operation dialog's app icon in the dialog's ink, render-only, when the app ships a monochrome
 * layer (adaptive icon, API 33): the same rule as the text. Without one, the original colour icon.
 *
 * <p>InstallerX turns the icon into a Bitmap with its icon loader, which reads the drawable through
 * the framework's PackageItemInfo.loadUnbadgedIcon (not minified, for installed apps and APKs
 * alike). That call records the package's monochrome layer; the first icon-sized square bitmap the
 * dialog then draws is matched to it when exactly one package was loaded recently (a list of
 * several apps keeps its colour icons). At draw time the bitmap is swapped for the layer, tinted
 * with the ink by SRC_IN, and the call's own Paint is never modified.
 */
final class IxIcon {
    private IxIcon() {}

    /** A loaded icon counts as the dialog's for this long. */
    static final long RECENT_MS = 30_000;
    /** Smallest bitmap side taken for an app icon (the loader renders 512 px by default). */
    static final int MIN_SIDE = 96;

    private static final class Loaded {
        final String pkg;
        final AdaptiveIconDrawable icon;
        final long at;
        Loaded(String pkg, AdaptiveIconDrawable icon, long at) { this.pkg = pkg; this.icon = icon; this.at = at; }
    }

    private static final List<Loaded> loaded = new ArrayList<>();
    /** Original icon bitmap -> its monochrome rendering, or NONE when it has none / is ambiguous. */
    private static final Map<Bitmap, Bitmap> mono = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Bitmap NONE = Bitmap.createBitmap(1, 1, Bitmap.Config.ALPHA_8);
    private static final Paint tinted = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private static boolean drawing;

    static void install() {
        if (Build.VERSION.SDK_INT < 33) { IxLog.line("IX_ICON", "available=0 sdk=" + Build.VERSION.SDK_INT); return; }
        int load = 0, draw = 0;
        try {
            Method m = android.content.pm.PackageItemInfo.class.getMethod("loadUnbadgedIcon", android.content.pm.PackageManager.class);
            XposedBridge.hookMethod(m, LOAD);
            load++;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { IxLog.error("IX_ICON_HOOK", e); }
        for (String name : new String[]{"android.graphics.Canvas", "android.graphics.BaseRecordingCanvas",
                "android.graphics.RecordingCanvas"}) {
            Class<?> c;
            try { c = Class.forName(name); } catch (ClassNotFoundException e) { continue; }
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals("drawBitmap") || Modifier.isStatic(m.getModifiers()) || !Modifier.isPublic(m.getModifiers())
                        || Modifier.isAbstract(m.getModifiers())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 4 || p[0] != Bitmap.class || p[1] != Rect.class || (p[2] != Rect.class && p[2] != RectF.class)) continue;
                try { XposedBridge.hookMethod(m, DRAW); draw++; }
                catch (Throwable t) { IxLog.line("IX_ICON", "draw=" + m + " error=" + t.getClass().getSimpleName()); }
            }
        }
        IxLog.line("IX_ICON", "available=1 loadHooks=" + load + " drawHooks=" + draw);
    }

    private static final XC_MethodHook LOAD = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            Object r = p.getResult();
            if (!(p.thisObject instanceof android.content.pm.ApplicationInfo)) return;
            String pkg = ((android.content.pm.ApplicationInfo) p.thisObject).packageName;
            if (pkg == null || pkg.equals(currentPackage())) return;
            AdaptiveIconDrawable a = r instanceof AdaptiveIconDrawable ? (AdaptiveIconDrawable) r : null;
            boolean has = a != null && monochrome(a) != null;
            synchronized (loaded) {
                long now = SystemClock.uptimeMillis();
                loaded.removeIf(l -> now - l.at > RECENT_MS || l.pkg.equals(pkg));
                loaded.add(new Loaded(pkg, has ? a : null, now));
            }
            IxLog.line("IX_ICON", "loaded adaptive=" + (a != null ? 1 : 0) + " monochrome=" + (has ? 1 : 0));
        }
    };

    @TargetApi(33)
    private static Drawable monochrome(AdaptiveIconDrawable a) {
        try { return a.getMonochrome(); } catch (RuntimeException | LinkageError e) { return null; }
    }

    private static String currentPackage() {
        try {
            Object app = Class.forName("android.app.ActivityThread").getMethod("currentPackageName").invoke(null);
            return app instanceof String ? (String) app : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { return null; }
    }

    private static final XC_MethodHook DRAW = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            if (drawing || Looper.myLooper() != Looper.getMainLooper()) return;
            IxWindows.Win w = IxDraw.current;
            if (w == null || !"dialog".equals(w.kind) || w.material == null) return;
            int ink = w.material.textInk();
            if (ink == IxInk.UNKNOWN) return;
            Bitmap b = (Bitmap) p.args[0];
            if (b == null || b.isRecycled() || b.getWidth() != b.getHeight() || b.getWidth() < MIN_SIDE) return;
            Bitmap m = monoOf(b);
            if (m == null || m == NONE) return;
            Paint native_ = (Paint) p.args[3];
            Canvas canvas = (Canvas) p.thisObject;
            tinted.set(native_ == null ? new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG) : native_);
            int color = ink == IxInk.PENDING ? 0 : IxInk.text(ink, 0xffe6e1e5);
            tinted.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
            if (ink == IxInk.PENDING) tinted.setAlpha(0);
            Rect src = (Rect) p.args[1];
            Rect s = src == null ? null : new Rect(src.left * m.getWidth() / b.getWidth(), src.top * m.getHeight() / b.getHeight(),
                    src.right * m.getWidth() / b.getWidth(), src.bottom * m.getHeight() / b.getHeight());
            drawing = true;
            try {
                if (p.args[2] instanceof RectF) canvas.drawBitmap(m, s, (RectF) p.args[2], tinted);
                else canvas.drawBitmap(m, s, (Rect) p.args[2], tinted);
                p.setResult(null);
            } catch (RuntimeException e) {
                IxLog.error("IX_ICON_DRAW", e);
            } finally { drawing = false; }
        }
    };

    /** The monochrome rendering matched to this icon bitmap, rendered once; NONE when there is none. */
    private static Bitmap monoOf(Bitmap b) {
        Bitmap m = mono.get(b);
        if (m != null) return m;
        AdaptiveIconDrawable icon = null;
        int candidates;
        synchronized (loaded) {
            long now = SystemClock.uptimeMillis();
            loaded.removeIf(l -> now - l.at > RECENT_MS);
            candidates = loaded.size();
            if (candidates == 1) icon = loaded.get(0).icon;
        }
        m = icon == null ? NONE : render(icon, b.getWidth());
        mono.put(b, m);
        IxLog.line("IX_ICON", "matched size=" + b.getWidth() + " candidates=" + candidates
                + " monochrome=" + (m != NONE ? 1 : 0));
        return m;
    }

    /**
     * The monochrome layer drawn where an adaptive icon draws its layers: the icon's bounds grown by
     * the extra inset on every side (the layers are 108 dp for a 72 dp visible icon).
     */
    @TargetApi(33)
    private static Bitmap render(AdaptiveIconDrawable icon, int size) {
        try {
            Drawable layer = icon.getMonochrome();
            if (layer == null) return NONE;
            layer = layer.getConstantState() == null ? layer : layer.getConstantState().newDrawable().mutate();
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            int inset = Math.round(size * AdaptiveIconDrawable.getExtraInsetFraction());
            layer.setBounds(-inset, -inset, size + inset, size + inset);
            layer.draw(c);
            return out;
        } catch (RuntimeException | LinkageError e) {
            IxLog.error("IX_ICON_RENDER", e);
            return NONE;
        }
    }
}
