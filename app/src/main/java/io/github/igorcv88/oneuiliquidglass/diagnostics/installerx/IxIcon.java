package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Looper;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The operation dialog's app icon in the dialog's ink, render-only, the same rule as the text.
 *
 * <p>The icon reaches the dialog as a Bitmap that the icon loader (and on Samsung, the package
 * manager's own icon processing) painted from the app's AdaptiveIconDrawable on software canvases.
 * Every such painting is followed here: when an adaptive icon is drawn into a bitmap, its
 * monochrome layer (or, failing that, a foreground that is a glyph on transparency, not full-bleed
 * art) is drawn the same way, with the same canvas matrix, clip and bounds, into a shadow bitmap of
 * the same size; when a bitmap with a shadow is copied, scaled or composed into another bitmap, the
 * same draw is replayed on the shadows. The shadow therefore lines up pixel for pixel with the icon
 * the dialog finally draws, whichever path produced it (installed app or APK file, any cache), and
 * no package or recency guess is involved.
 *
 * <p>In the glass dialog window, a drawBitmap of a bitmap with a shadow draws the shadow instead,
 * tinted with the ink by SRC_IN on a copied Paint. Without a shadow (an icon with no adaptive
 * layers, or full-bleed art only) the original colour icon is drawn.
 */
final class IxIcon {
    private IxIcon() {}

    /** A foreground covering more of the icon mask than this is artwork, not a glyph: kept in colour. */
    static final float GLYPH_COVERAGE = 0.55f;
    /** Smallest bitmap side taken for an app icon in the dialog. */
    static final int MIN_SIDE = 48;
    private static final int PROBE = 64;

    /** Software canvas -> the bitmap it paints. */
    private static final Map<Canvas, Bitmap> TARGET = Collections.synchronizedMap(new WeakHashMap<>());
    /** Icon bitmap -> its single-colour shadow (alpha is the glyph). */
    private static final Map<Bitmap, Bitmap> SHADOW = Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<Boolean> BUSY = ThreadLocal.withInitial(() -> false);
    /** Created on first use (main thread): unit tests load this class without android.graphics. */
    private static Paint tinted;
    private static int adaptiveDraws, shadows, replays, swaps;
    private static final Map<Bitmap, Boolean> LOGGED = Collections.synchronizedMap(new WeakHashMap<>());

    static void install() {
        if (Build.VERSION.SDK_INT < 33) { IxLog.line("IX_ICON", "available=0 sdk=" + Build.VERSION.SDK_INT); return; }
        // debug.oulg.ix.icon=0: no icon hooks at all (read at InstallerX process start).
        if ("0".equals(IxGate.read("debug.oulg.ix.icon"))) { IxLog.line("IX_ICON", "available=0 reason=off"); return; }
        int targets = 0, adaptive = 0, draws = 0;
        try {
            for (Constructor<?> c : Canvas.class.getDeclaredConstructors()) {
                Class<?>[] p = c.getParameterTypes();
                if (p.length == 1 && p[0] == Bitmap.class) { XposedBridge.hookMethod(c, TARGET_CTOR); targets++; }
            }
            XposedBridge.hookMethod(Canvas.class.getMethod("setBitmap", Bitmap.class), TARGET_SET);
            targets++;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { IxLog.error("IX_ICON_HOOK", e); }
        try {
            XposedBridge.hookMethod(AdaptiveIconDrawable.class.getMethod("draw", Canvas.class), ADAPTIVE);
            adaptive++;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { IxLog.error("IX_ICON_HOOK", e); }
        for (String name : new String[]{"android.graphics.Canvas", "android.graphics.BaseCanvas",
                "android.graphics.BaseRecordingCanvas", "android.graphics.RecordingCanvas"}) {
            Class<?> c;
            try { c = Class.forName(name); } catch (ClassNotFoundException e) { continue; }
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals("drawBitmap") || Modifier.isStatic(m.getModifiers()) || !Modifier.isPublic(m.getModifiers())
                        || Modifier.isAbstract(m.getModifiers())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length < 3 || p[0] != Bitmap.class || p[p.length - 1] != Paint.class) continue;
                try { XposedBridge.hookMethod(m, DRAW); draws++; }
                catch (Throwable t) { IxLog.line("IX_ICON", "draw=" + m + " error=" + t.getClass().getSimpleName()); }
            }
        }
        IxLog.line("IX_ICON", "available=1 targetHooks=" + targets + " adaptiveHooks=" + adaptive + " drawHooks=" + draws);
    }

    private static final XC_MethodHook TARGET_CTOR = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.args[0] instanceof Bitmap) TARGET.put((Canvas) p.thisObject, (Bitmap) p.args[0]);
        }
    };
    private static final XC_MethodHook TARGET_SET = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.hasThrowable()) return;
            if (p.args[0] instanceof Bitmap) TARGET.put((Canvas) p.thisObject, (Bitmap) p.args[0]);
            else TARGET.remove(p.thisObject);
        }
    };

    /** The bitmap a software canvas paints, or null (hardware canvases and unknown targets). */
    private static Bitmap target(Canvas c) {
        if (c == null || c.isHardwareAccelerated()) return null;
        Bitmap b = TARGET.get(c);
        return b == null || b.isRecycled() || b.getConfig() == Bitmap.Config.HARDWARE ? null : b;
    }

    private static Bitmap shadowOf(Bitmap target) {
        Bitmap s = SHADOW.get(target);
        if (s != null && !s.isRecycled()) return s;
        s = Bitmap.createBitmap(target.getWidth(), target.getHeight(), Bitmap.Config.ARGB_8888);
        SHADOW.put(target, s);
        return s;
    }

    /** A canvas over the shadow with the original canvas's matrix and clip. */
    private static Canvas mirror(Canvas original, Bitmap shadow) {
        Canvas m = new Canvas(shadow);
        TARGET.remove(m);
        m.setMatrix(original.getMatrix());
        Rect clip = new Rect();
        if (original.getClipBounds(clip)) m.clipRect(clip);
        return m;
    }

    private static final XC_MethodHook ADAPTIVE = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.hasThrowable() || BUSY.get()) return;
            Canvas canvas = (Canvas) p.args[0];
            Bitmap t = target(canvas);
            if (t == null) return;
            BUSY.set(true);
            try {
                AdaptiveIconDrawable icon = (AdaptiveIconDrawable) p.thisObject;
                adaptiveDraws++;
                String kind = "mono";
                Drawable layer = monochrome(icon);
                if (layer == null) { layer = icon.getForeground(); kind = "foreground"; }
                float coverage = layer == null ? 1f : kind.equals("mono") ? 0f : coverage(layer);
                boolean use = layer != null && coverage <= GLYPH_COVERAGE;
                IxLog.line("IX_ICON", "adaptive target=" + t.getWidth() + "x" + t.getHeight() + " layer=" + (layer == null ? "none" : kind)
                        + " coverage=" + IxFormat.f(coverage) + " shadow=" + (use ? 1 : 0));
                if (!use) { SHADOW.remove(t); return; }
                Canvas m = mirror(canvas, shadowOf(t));
                AdaptiveIconDrawable glyph = new AdaptiveIconDrawable(new ColorDrawable(Color.TRANSPARENT), copy(layer));
                glyph.setBounds(icon.getBounds());
                glyph.draw(m);
                shadows++;
            } catch (RuntimeException | LinkageError e) {
                IxLog.error("IX_ICON_SHADOW", e);
            } finally { BUSY.set(false); }
        }
    };

    @TargetApi(33)
    private static Drawable monochrome(AdaptiveIconDrawable a) {
        try { return a.getMonochrome(); } catch (RuntimeException | LinkageError e) { return null; }
    }

    private static Drawable copy(Drawable d) {
        Drawable.ConstantState s = d.getConstantState();
        return s == null ? d : s.newDrawable().mutate();
    }

    /** The share of the icon mask the layer covers (alpha over one half), on a small probe. */
    static float coverage(Drawable layer) {
        Bitmap probe = Bitmap.createBitmap(PROBE, PROBE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(probe);
        TARGET.remove(c);
        AdaptiveIconDrawable glyph = new AdaptiveIconDrawable(new ColorDrawable(Color.TRANSPARENT), copy(layer));
        glyph.setBounds(0, 0, PROBE, PROBE);
        glyph.draw(c);
        Bitmap mask = Bitmap.createBitmap(PROBE, PROBE, Bitmap.Config.ARGB_8888);
        Canvas mc = new Canvas(mask);
        TARGET.remove(mc);
        AdaptiveIconDrawable full = new AdaptiveIconDrawable(new ColorDrawable(Color.BLACK), new ColorDrawable(Color.TRANSPARENT));
        full.setBounds(0, 0, PROBE, PROBE);
        full.draw(mc);
        int[] g = new int[PROBE * PROBE], k = new int[PROBE * PROBE];
        probe.getPixels(g, 0, PROBE, 0, 0, PROBE, PROBE);
        mask.getPixels(k, 0, PROBE, 0, 0, PROBE, PROBE);
        probe.recycle();
        mask.recycle();
        return IxInk.coverage(g, k);
    }

    private static final XC_MethodHook DRAW = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            if (BUSY.get()) return;
            Canvas canvas = (Canvas) p.thisObject;
            if (canvas.isHardwareAccelerated()) swap(p, canvas);
        }

        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.hasThrowable() || BUSY.get()) return;
            Canvas canvas = (Canvas) p.thisObject;
            Bitmap src = (Bitmap) p.args[0];
            if (src == null || canvas.isHardwareAccelerated()) return;
            Bitmap shadow = SHADOW.get(src);
            Bitmap t = target(canvas);
            if (shadow == null || t == null || t == src) return;
            BUSY.set(true);
            try {
                Canvas m = mirror(canvas, shadowOf(t));
                Paint paint = p.args[p.args.length - 1] instanceof Paint ? new Paint((Paint) p.args[p.args.length - 1]) : new Paint(Paint.FILTER_BITMAP_FLAG);
                paint.setColorFilter(null);
                replay(m, shadow, p.args, paint);
                replays++;
            } catch (RuntimeException | LinkageError e) {
                IxLog.error("IX_ICON_REPLAY", e);
            } finally { BUSY.set(false); }
        }
    };

    /** The same drawBitmap call with the shadow in place of the bitmap. */
    private static void replay(Canvas c, Bitmap shadow, Object[] a, Paint paint) {
        if (a.length == 4 && a[1] instanceof Float) c.drawBitmap(shadow, (Float) a[1], (Float) a[2], paint);
        else if (a.length == 3 && a[1] instanceof Matrix) c.drawBitmap(shadow, (Matrix) a[1], paint);
        else if (a.length == 4 && a[2] instanceof RectF) c.drawBitmap(shadow, (Rect) a[1], (RectF) a[2], paint);
        else if (a.length == 4 && a[2] instanceof Rect) c.drawBitmap(shadow, (Rect) a[1], (Rect) a[2], paint);
    }

    /** In the glass dialog: the shadow in the ink instead of the colour icon. */
    private static void swap(XC_MethodHook.MethodHookParam p, Canvas canvas) {
        if (Looper.myLooper() != Looper.getMainLooper()) return;
        IxWindows.Win w = IxDraw.current;
        if (w == null || !"dialog".equals(w.kind) || w.material == null) return;
        Bitmap b = (Bitmap) p.args[0];
        if (b == null || b.isRecycled() || b.getWidth() != b.getHeight() || b.getWidth() < MIN_SIDE) return;
        int ink = w.material.textInk();
        Bitmap s = SHADOW.get(b);
        if (LOGGED.put(b, Boolean.TRUE) == null)
            IxLog.line("IX_ICON", "dialog w=" + w.id + " size=" + b.getWidth() + " shadow=" + (s != null ? 1 : 0)
                    + " ink=" + IxInk.name(ink) + " adaptiveDraws=" + adaptiveDraws + " shadows=" + shadows + " replays=" + replays);
        if (s == null || ink == IxInk.UNKNOWN) return;
        Paint native_ = p.args[p.args.length - 1] instanceof Paint ? (Paint) p.args[p.args.length - 1] : null;
        if (tinted == null) tinted = new Paint();
        if (native_ != null) tinted.set(native_); else tinted.reset();
        tinted.setAntiAlias(true);
        tinted.setFilterBitmap(true);
        int color = ink == IxInk.PENDING ? 0 : IxInk.text(ink, 0xffe6e1e5) | 0xff000000;
        tinted.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
        if (ink == IxInk.PENDING) tinted.setAlpha(0);
        BUSY.set(true);
        try {
            replay(canvas, s, p.args, tinted);
            p.setResult(null);
            swaps++;
        } catch (RuntimeException e) {
            IxLog.error("IX_ICON_DRAW", e);
        } finally { BUSY.set(false); }
    }
}
