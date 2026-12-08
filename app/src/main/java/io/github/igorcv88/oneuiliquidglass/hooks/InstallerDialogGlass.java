package io.github.igorcv88.oneuiliquidglass.hooks;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ContentResolver;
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
import android.view.ViewTreeObserver;

import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.BackgroundBlurBridge;
import io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;

/** A background lease for a factory-owned framework installer dialog. */
public final class InstallerDialogGlass {
    private static final String FRAGMENTS = "com.android.packageinstaller.v2.ui.fragments.";
    private static final int EDGE_INPUT_PX = 6;
    private static final int BODY_BLUR_PX = 52;

    private InstallerDialogGlass() {}

    static boolean ownsFlow(String owner) {
        return (FRAGMENTS + "InstallationFragment").equals(owner)
                || (FRAGMENTS + "UninstallationFragment").equals(owner);
    }

    public static void install(Dialog dialog, String owner, View decor) {
        if (!ownsFlow(owner) || dialog.getClass() != AlertDialog.class
                || !decor.isAttachedToWindow() || !decor.isHardwareAccelerated()
                || decor.getBackground() instanceof Material) return;
        Drawable original = decor.getBackground();
        if (!(original instanceof InsetDrawable)) return;
        Drawable inner = ((InsetDrawable) original).getDrawable();
        if (!(inner instanceof GradientDrawable)) return;
        GradientDrawable fill = (GradientDrawable) inner;
        if (fill.getShape() != GradientDrawable.RECTANGLE || fill.getCornerRadii() != null
                || fill.getCornerRadius() <= 0f || fill.getColor() == null
                || fill.getColor().isStateful() || !Tuning.quickToolsCompositorReady()) return;
        ContentResolver resolver = decor.getContext().getContentResolver();
        if (!enabled(resolver)) return;
        Material material = null;
        try {
            material = new Material(decor, (InsetDrawable) original, fill, resolver);
            decor.setBackground(material);
            original.setCallback(material);
            material.start();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            if (material != null) material.release();
            Probe.error("INSTALLER_GLASS_FAILED", e);
        }
    }

    private static boolean enabled(ContentResolver resolver) {
        try (Cursor cursor = resolver.query(Config.INSTALLER_CONFIG, null, null, null, null)) {
            return cursor != null && cursor.moveToFirst() && cursor.getInt(0) == 1;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static final class Material extends DrawableWrapper implements View.OnAttachStateChangeListener {
        private final View decor;
        private final InsetDrawable original;
        private final GradientDrawable inner;
        private final ContentResolver resolver;
        private final BackgroundBlurBridge blur, body;
        private final QsCapsuleOptics optics = new QsCapsuleOptics();
        private final GradientDrawable glaze = new GradientDrawable();
        private final Rect bounds = new Rect();
        private final float[] taggedCorners = new float[8];
        private final float[] bodyCorners = new float[8];
        private final float density;
        private final ContentObserver observer;
        private final ViewTreeObserver.OnPreDrawListener preDraw;
        private ViewTreeObserver traversal;
        private boolean observing, released, failed, drawn;
        private float sent = -1f, bodyRadius = -1f;

        Material(View decor, InsetDrawable original, GradientDrawable inner, ContentResolver resolver)
                throws ReflectiveOperationException {
            super(original);
            this.decor = decor;
            this.original = original;
            this.inner = inner;
            this.resolver = resolver;
            density = decor.getResources().getDisplayMetrics().density;
            int nativeColor = inner.getColor().getDefaultColor();
            glaze.setColor((nativeColor & 0x00ffffff) | 0x40000000);
            blur = BackgroundBlurBridge.create(decor);
            try { body = BackgroundBlurBridge.create(decor); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                blur.release();
                throw e;
            }
            observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override public void onChange(boolean selfChange) {
                    if (!enabled(resolver)) release();
                }
            };
            preDraw = () -> {
                if (failed || decor.getBackground() != this) release();
                return true;
            };
        }

        void start() {
            decor.addOnAttachStateChangeListener(this);
            traversal = decor.getViewTreeObserver();
            traversal.addOnPreDrawListener(preDraw);
            resolver.registerContentObserver(Uri.parse("content://" + Config.AUTHORITY), true, observer);
            observing = true;
        }

        @Override public void draw(Canvas canvas) {
            if (released || failed || !canvas.isHardwareAccelerated()) {
                original.draw(canvas);
                return;
            }
            inner.copyBounds(bounds);
            float radius = QuickSettingsGlass.opticalRadius(inner.getCornerRadius(), bounds.width(), bounds.height());
            float tag = QuickSettingsGlass.edgeTag(radius);
            if (bounds.isEmpty()) { original.draw(canvas); return; }
            if (tag < 0f) { failed = true; original.draw(canvas); decor.invalidate(); return; }
            try {
                if (tag != sent) {
                    java.util.Arrays.fill(taggedCorners, tag);
                    blur.update(EDGE_INPUT_PX, 0, taggedCorners);
                    sent = tag;
                }
                if (radius != bodyRadius) {
                    // Whole-pixel corners leave the main blur outside the tagged profile.
                    java.util.Arrays.fill(bodyCorners, (float) Math.floor(radius));
                    body.update(BODY_BLUR_PX, 0, bodyCorners);
                    glaze.setCornerRadius(radius);
                    bodyRadius = radius;
                }
                body.draw(canvas, bounds);
                blur.draw(canvas, bounds);
                glaze.setBounds(bounds);
                glaze.draw(canvas);
                if (!optics.draw(this, canvas, bounds.left, bounds.top, bounds.width(), bounds.height(),
                        radius, density, false)) {
                    failed = true;
                    blur.release();
                    body.release();
                    original.draw(canvas);
                    decor.invalidate();
                    return;
                }
                if (!drawn) {
                    drawn = true;
                    Probe.log("INSTALLER_GLASS_APPLIED", "bounds=" + bounds.toShortString() + " tag=" + tag);
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                failed = true;
                blur.release();
                body.release();
                original.draw(canvas);
                decor.invalidate();
                Probe.error("INSTALLER_GLASS_DRAW_FAILED", e);
            }
        }

        void release() {
            if (released) return;
            released = true;
            decor.removeOnAttachStateChangeListener(this);
            if (traversal != null && traversal.isAlive()) traversal.removeOnPreDrawListener(preDraw);
            if (observing) resolver.unregisterContentObserver(observer);
            blur.release();
            body.release();
            if (decor.getBackground() == this) decor.setBackground(original);
        }

        @Override public void onViewAttachedToWindow(View view) {}
        @Override public void onViewDetachedFromWindow(View view) { release(); }
    }
}
