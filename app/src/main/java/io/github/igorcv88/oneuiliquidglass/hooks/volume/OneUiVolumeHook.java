package io.github.igorcv88.oneuiliquidglass.hooks.volume;

import android.animation.TimeAnimator;
import android.animation.ValueAnimator;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class OneUiVolumeHook {
    private static final String TAG_REPLACED = "oneui_glass_vol_v14";
    private static final int TAG_WINDOW_SHIFTED = 0x7f0e0088;
    private static final int TAG_AUTO_HIDE = 0x7f0e008a;
    private static final int TAG_AUTO_HIDE_GEN = 0x7f0e008b;
    private static final int TAG_TOUCH_LOCK = 0x7f0e0021;
    private static final long AUTO_HIDE_MS = 2600L;
    private static final long EXPANDED_HIDE_MS = 4500L;
    private static final int STEPS = 50;
    private static final int STREAM_BLUETOOTH_SCO = 6;
    private static final int STREAM_ASSISTANT = 11;
    private static volatile int lastBroadcastStream = -1;
    private static volatile long lastBroadcastMs = 0L;
    private static final int MODE_SPEAKER = 0;
    private static final int MODE_BT = 1;
    private static final int MODE_WIRED = 2;
    private static boolean installed;
    private static Dialog activeExpandedDialog;

    private OneUiVolumeHook() {}

    public static synchronized void install(ClassLoader cl) {
        if (installed) return;
        installed = true;
        try {
            Class<?> volCls = Class.forName(
                    "com.android.systemui.volume.view.standard.VolumePanelView", false, cl);
            Method attachHook = null;
            for (String m : new String[]{"onAttachedToWindow", "onFinishInflate"}) {
                try { attachHook = volCls.getDeclaredMethod(m); break; } catch (Throwable ignored) {}
            }
            if (attachHook == null) return;

            XposedBridge.hookMethod(attachHook, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof ViewGroup)) return;
                    ViewGroup root = (ViewGroup) param.thisObject;
                    replaceVolumePanel(root);
                    View stack = root.findViewWithTag(TAG_REPLACED);
                    if (stack != null && Gate.volume()) {
                        root.setVisibility(View.VISIBLE);
                        stack.setVisibility(View.VISIBLE);
                        animateCollapsedIn(stack);
                    }
                    scheduleAutoHide(root);
                }
            });

            Method drawChild = findMethodInHierarchy(volCls, "drawChild", Canvas.class, View.class, long.class);
            if (drawChild != null) {
                XposedBridge.hookMethod(drawChild, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!volCls.isInstance(param.thisObject)) return;
                        ViewGroup root = (ViewGroup) param.thisObject;
                        View stack = root.findViewWithTag(TAG_REPLACED);
                        if (stack == null || !Gate.volume()) return;
                        View child = (View) param.args[1];
                        if (child != stack) {
                            param.setResult(Boolean.FALSE);
                        }
                    }
                });
            }

            Method dispatch = findMethodInHierarchy(volCls, "dispatchTouchEvent", MotionEvent.class);
            if (dispatch != null) {
                XposedBridge.hookMethod(dispatch, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!volCls.isInstance(param.thisObject)) return;
                        ViewGroup root = (ViewGroup) param.thisObject;
                        View stack = root.findViewWithTag(TAG_REPLACED);
                        if (stack == null || !Gate.volume()) return;
                        MotionEvent ev = (MotionEvent) param.args[0];
                        int[] loc = new int[2];
                        stack.getLocationOnScreen(loc);
                        float rx = ev.getRawX();
                        float ry = ev.getRawY();
                        boolean inside = rx >= loc[0] && rx <= loc[0] + stack.getWidth()
                                && ry >= loc[1] && ry <= loc[1] + stack.getHeight();
                        if (inside || Boolean.TRUE.equals(stack.getTag(TAG_TOUCH_LOCK))) {
                            int act = ev.getActionMasked();
                            if (act == MotionEvent.ACTION_DOWN) {
                                stack.setTag(TAG_TOUCH_LOCK, Boolean.TRUE);
                                cancelAutoHide(root);
                            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                                stack.setTag(TAG_TOUCH_LOCK, Boolean.FALSE);
                                scheduleAutoHide(root);
                            }
                            MotionEvent copy = MotionEvent.obtain(ev);
                            copy.setLocation(rx - loc[0], ry - loc[1]);
                            boolean handled = stack.dispatchTouchEvent(copy);
                            copy.recycle();
                            if (handled) {
                                param.setResult(Boolean.TRUE);
                            }
                        }
                    }
                });
            }
            Method dispatchKey = findMethodInHierarchy(volCls, "dispatchKeyEvent", KeyEvent.class);
            if (dispatchKey != null) {
                XposedBridge.hookMethod(dispatchKey, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!volCls.isInstance(param.thisObject) || !Gate.volume()) return;
                        KeyEvent ke = (KeyEvent) param.args[0];
                        if (ke != null && (ke.getKeyCode() == KeyEvent.KEYCODE_VOLUME_UP
                                || ke.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN
                                || ke.getKeyCode() == KeyEvent.KEYCODE_VOLUME_MUTE)) {
                            scheduleAutoHide((ViewGroup) param.thisObject);
                        }
                    }
                });
            }
            L.i("One UI Volume Panel v15 hooked (Material 3 Expressive + 50 steps + unified morph)");
        } catch (Throwable t) {
            L.w("OneUiVolumeHook skipped: " + t);
        }
    }

    private static void animateCollapsedIn(View stack) {
        Object prevAnim = stack.getTag(0x7f0e008c);
        if (prevAnim instanceof TimeAnimator) ((TimeAnimator) prevAnim).cancel();
        stack.animate().cancel();

        Context ctx = stack.getContext();
        int preset = getAnimPreset(ctx);
        final float stiffness = (preset == PRESET_BOUNCY) ? 320f : (preset == PRESET_SNAPPY ? 460f : 260f);
        final float damping = (preset == PRESET_BOUNCY) ? 18.5f : (preset == PRESET_SNAPPY ? 34.0f : 28.0f);
        final float mass = (preset == PRESET_SNAPPY) ? 0.9f : 1.0f;

        final float[] st = {0f, 0f}; // [pos, vel]
        final float dx = dp(ctx, 28);
        stack.setTranslationX(dx);
        stack.setScaleX(0.84f);
        stack.setScaleY(0.84f);
        stack.setAlpha(0f);

        TimeAnimator anim = new TimeAnimator();
        stack.setTag(0x7f0e008c, anim);
        anim.setTimeListener((a, totalTime, deltaTime) -> {
            float dt = Math.min(0.033f, Math.max(0.001f, deltaTime / 1000f));
            float disp = st[0] - 1f;
            float accel = (-stiffness * disp - damping * st[1]) / mass;
            st[1] += accel * dt;
            st[0] += st[1] * dt;
            float p = st[0];
            stack.setTranslationX(dx * (1f - p));
            float sc = 0.84f + 0.16f * p;
            stack.setScaleX(sc);
            stack.setScaleY(sc);
            stack.setAlpha(clamp01(p * 2.4f));

            if (Math.abs(disp) < 0.0008f && Math.abs(st[1]) < 0.002f) {
                stack.setTranslationX(0f);
                stack.setScaleX(1f);
                stack.setScaleY(1f);
                stack.setAlpha(1f);
                a.cancel();
                stack.invalidate();
                if (stack instanceof ViewGroup) {
                    ViewGroup vg = (ViewGroup) stack;
                    for (int i = 0; i < vg.getChildCount(); i++) vg.getChildAt(i).invalidate();
                }
            }
        });
        anim.start();
    }

    private static void animateCollapsedOutAndDismiss(ViewGroup root, int expectedGen) {
        View stack = root.findViewWithTag(TAG_REPLACED);
        if (stack == null || !stack.isShown()) {
            dismissVolumePanel(root);
            return;
        }
        Object prevAnim = stack.getTag(0x7f0e008c);
        if (prevAnim instanceof TimeAnimator) ((TimeAnimator) prevAnim).cancel();
        stack.animate().cancel();

        Context ctx = root.getContext();
        int preset = getAnimPreset(ctx);
        final float stiffness = (preset == PRESET_BOUNCY) ? 320f : (preset == PRESET_SNAPPY ? 460f : 260f);
        final float damping = (preset == PRESET_BOUNCY) ? 18.5f : (preset == PRESET_SNAPPY ? 34.0f : 28.0f);
        final float mass = (preset == PRESET_SNAPPY) ? 0.9f : 1.0f;

        final float[] st = {1f, 0f}; // [pos, vel] -> target 0
        final float dx = dp(ctx, 26);

        TimeAnimator anim = new TimeAnimator();
        stack.setTag(0x7f0e008c, anim);
        anim.setTimeListener((a, totalTime, deltaTime) -> {
            Integer curGen = (Integer) root.getTag(TAG_AUTO_HIDE_GEN);
            if (curGen != null && curGen != expectedGen) {
                a.cancel();
                stack.setAlpha(1f);
                stack.setTranslationX(0f);
                stack.setScaleX(1f);
                stack.setScaleY(1f);
                return;
            }
            float dt = Math.min(0.033f, Math.max(0.001f, deltaTime / 1000f));
            float disp = st[0]; // target is 0
            float accel = (-stiffness * disp - damping * st[1]) / mass;
            st[1] += accel * dt;
            st[0] += st[1] * dt;
            float p = st[0];
            stack.setTranslationX(dx * (1f - p));
            float sc = 0.86f + 0.14f * p;
            stack.setScaleX(sc);
            stack.setScaleY(sc);
            stack.setAlpha(clamp01(p * 1.6f));

            if (p <= 0.02f) {
                a.cancel();
                dismissVolumePanel(root);
                stack.setAlpha(1f);
                stack.setTranslationX(0f);
                stack.setScaleX(1f);
                stack.setScaleY(1f);
            }
        });
        anim.start();
    }

    private static int bumpAutoHideGen(ViewGroup root) {
        Integer prev = (Integer) root.getTag(TAG_AUTO_HIDE_GEN);
        int next = (prev == null ? 0 : prev) + 1;
        root.setTag(TAG_AUTO_HIDE_GEN, next);
        return next;
    }

    private static void cancelAutoHide(ViewGroup root) {
        bumpAutoHideGen(root);
        Object r = root.getTag(TAG_AUTO_HIDE);
        if (r instanceof Runnable) root.removeCallbacks((Runnable) r);
        View stack = root.findViewWithTag(TAG_REPLACED);
        if (stack != null && stack.getAlpha() < 1f) {
            stack.animate().cancel();
            stack.setAlpha(1f);
            stack.setTranslationX(0f);
            stack.setScaleX(1f);
            stack.setScaleY(1f);
        }
    }

    private static void scheduleAutoHide(ViewGroup root) {
        Object prev = root.getTag(TAG_AUTO_HIDE);
        if (prev instanceof Runnable) root.removeCallbacks((Runnable) prev);
        int gen = bumpAutoHideGen(root);
        View stack = root.findViewWithTag(TAG_REPLACED);
        if (stack != null && stack.getAlpha() < 1f) {
            stack.animate().cancel();
            stack.setAlpha(1f);
            stack.setTranslationX(0f);
            stack.setScaleX(1f);
            stack.setScaleY(1f);
        }
        if (!Gate.volume()) return;
        Runnable r = () -> {
            if (!root.isAttachedToWindow()) return;
            Integer curGen = (Integer) root.getTag(TAG_AUTO_HIDE_GEN);
            if (curGen != null && curGen != gen) return;
            animateCollapsedOutAndDismiss(root, gen);
        };
        root.setTag(TAG_AUTO_HIDE, r);
        root.postDelayed(r, AUTO_HIDE_MS);
    }

    private static void dismissVolumePanel(ViewGroup root) {
        try {
            for (Field f : root.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                Object val = f.get(root);
                if (val instanceof Dialog) {
                    Dialog d = (Dialog) val;
                    if (d.isShowing()) { d.dismiss(); return; }
                }
            }
        } catch (Throwable ignored) {}
        try {
            View decor = root.getRootView();
            if (decor != null) {
                long now = SystemClock.uptimeMillis();
                MotionEvent out = MotionEvent.obtain(now, now, MotionEvent.ACTION_OUTSIDE, -10f, -10f, 0);
                decor.dispatchTouchEvent(out);
                out.recycle();
                return;
            }
        } catch (Throwable ignored) {}
        try {
            View decor = root.getRootView();
            if (decor != null) {
                decor.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
                decor.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK));
            }
        } catch (Throwable ignored) {}
    }

    private static Method findMethodInHierarchy(Class<?> cls, String name, Class<?>... params) {
        Class<?> cur = cls;
        while (cur != null && cur != Object.class) {
            try { return cur.getDeclaredMethod(name, params); } catch (Throwable ignored) {}
            cur = cur.getSuperclass();
        }
        return null;
    }

    private static int sysColor(Context ctx, int resId, int fallback) {
        try {
            return ctx.getResources().getColor(resId, ctx.getTheme());
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (color & 0x00ffffff);
    }

    /** Material 3 Expressive dynamic palette read from Android's system monet tokens. */
    private static int rimPx(Context ctx, float dpVal) {
        return Gate.rimEnabled(ctx) ? dp(ctx, dpVal) : 0;
    }

    private static int accentPrimary(Context ctx) {
        return sysColor(ctx, android.R.color.system_accent1_500, 0xFF6750A4);
    }

    private static int accentPrimaryContainer(Context ctx) {
        return sysColor(ctx, android.R.color.system_accent1_100, 0xFFE8DEF8);
    }

    private static int accentOnPrimaryContainer(Context ctx) {
        return sysColor(ctx, android.R.color.system_accent1_900, 0xFF21005D);
    }

    private static int accentSecondary(Context ctx) {
        return sysColor(ctx, android.R.color.system_accent2_500, 0xFF625B71);
    }

    private static int accentTertiary(Context ctx) {
        return sysColor(ctx, android.R.color.system_accent3_500, 0xFF7D5260);
    }

    private static int accentTertiaryContainer(Context ctx) {
        return sysColor(ctx, android.R.color.system_accent3_100, 0xFFFFD8E4);
    }

    private static boolean isLandscape(Context ctx) {
        if (ctx == null) return false;
        Configuration cfg = ctx.getResources().getConfiguration();
        if (cfg.orientation == Configuration.ORIENTATION_LANDSCAPE) return true;
        return ctx.getResources().getDisplayMetrics().widthPixels
                > ctx.getResources().getDisplayMetrics().heightPixels;
    }

    private static void shiftDialogWindowInward(ViewGroup root) {
        try {
            View decor = root.getRootView();
            if (decor == null) return;
            if (!(decor.getLayoutParams() instanceof WindowManager.LayoutParams)) return;
            boolean land = isLandscape(root.getContext());
            Integer prevOrient = (Integer) decor.getTag(TAG_WINDOW_SHIFTED);
            int curOrient = land ? 2 : 1;
            if (prevOrient != null && prevOrient == curOrient) return;
            WindowManager wm = (WindowManager) root.getContext().getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) decor.getLayoutParams();
            if (prevOrient == null) {
                lp.x += dp(root.getContext(), 10);
            }
            if (land) {
                // Force true vertical centering on the right edge in landscape regardless of stock y-offset
                lp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
                lp.y = 0;
                lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            }
            decor.setTag(TAG_WINDOW_SHIFTED, curOrient);
            wm.updateViewLayout(decor, lp);
        } catch (Throwable ignored) {}
    }

    private static void replaceVolumePanel(ViewGroup root) {
        try {
            Context ctx = root.getContext();
            boolean land = isLandscape(ctx);
            View existing = root.findViewWithTag(TAG_REPLACED);
            if (existing != null) {
                Object tagLand = existing.getTag(0x7f0e0089);
                if (tagLand instanceof Boolean && ((Boolean) tagLand) == land) return;
                root.removeView(existing);
            }

            LinearLayout stack = new LinearLayout(ctx);
            stack.setTag(TAG_REPLACED);
            stack.setTag(0x7f0e0089, land);
            stack.setOrientation(LinearLayout.VERTICAL);
            stack.setGravity(Gravity.CENTER_HORIZONTAL);
            stack.setClipChildren(false);
            stack.setClipToPadding(false);
            stack.setElevation(dp(ctx, 24));
            int pad = dp(ctx, land ? 6 : 8);
            stack.setPadding(pad, pad, pad, pad);

            int pillW = dp(ctx, land ? 58 : 64);
            int pillH = dp(ctx, land ? 160 : 224);
            int expandH = dp(ctx, land ? 28 : 32);
            int btnH = dp(ctx, land ? 40 : 46);

            GlassSliderView slider = new GlassSliderView(ctx, AudioManager.STREAM_MUSIC, true,
                    () -> cancelAutoHide(root),
                    () -> scheduleAutoHide(root),
                    null);
            slider.setOnSwipeExpand(() -> morphToExpandedPanel(root, stack, slider));
            GradientDrawable sliderBg = new GradientDrawable();
            sliderBg.setColor(Gate.trackColor(ctx));
            sliderBg.setCornerRadius(pillW / 2f);
            sliderBg.setStroke(rimPx(ctx, 1), Gate.rimColor(ctx));
            slider.setBackground(sliderBg);
            stack.addView(slider, new LinearLayout.LayoutParams(pillW, pillH));

            IconPillView expandBtn = new IconPillView(ctx, IconPillView.KIND_EXPAND,
                    () -> cancelAutoHide(root), null,
                    () -> morphToExpandedPanel(root, stack, slider),
                    () -> showAnimPresetPicker(root, stack));
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(pillW, expandH);
            elp.topMargin = dp(ctx, land ? 5 : 8);
            stack.addView(expandBtn, elp);

            IconPillView soundBtn = new IconPillView(ctx, IconPillView.KIND_SOUND,
                    () -> cancelAutoHide(root), () -> scheduleAutoHide(root), null, null);
            LinearLayout.LayoutParams blp1 = new LinearLayout.LayoutParams(pillW, btnH);
            blp1.topMargin = dp(ctx, land ? 5 : 8);
            stack.addView(soundBtn, blp1);

            IconPillView dndBtn = new IconPillView(ctx, IconPillView.KIND_DND,
                    () -> cancelAutoHide(root), () -> scheduleAutoHide(root), null, null);
            LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(pillW, btnH);
            blp2.topMargin = dp(ctx, land ? 5 : 8);
            stack.addView(dndBtn, blp2);

            if (root instanceof FrameLayout) {
                FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        land ? (Gravity.CENTER_VERTICAL | Gravity.END) : Gravity.CENTER);
                root.addView(stack, flp);
            } else {
                root.addView(stack, new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            if (root instanceof ViewGroup) {
                root.setClipChildren(false);
                root.setClipToPadding(false);
            }
            stack.bringToFront();
            root.post(() -> {
                shiftDialogWindowInward(root);
                // Ensure stock parent height/gravity never pushes our taller stack to the bottom in landscape
                if (land && root.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                    FrameLayout.LayoutParams rlp = (FrameLayout.LayoutParams) root.getLayoutParams();
                    rlp.gravity = Gravity.CENTER_VERTICAL | Gravity.END;
                    rlp.topMargin = 0;
                    rlp.bottomMargin = 0;
                    root.setLayoutParams(rlp);
                }
                slider.invalidate();
                expandBtn.invalidate();
                soundBtn.invalidate();
                dndBtn.invalidate();
            });

            root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                private boolean wasShown = false;
                @Override
                public boolean onPreDraw() {
                    if (!root.isAttachedToWindow()) {
                        root.getViewTreeObserver().removeOnPreDrawListener(this);
                        cancelAutoHide(root);
                        return true;
                    }
                    boolean customOn = Gate.volume();
                    stack.setVisibility(customOn ? View.VISIBLE : View.GONE);
                    for (int i = 0; i < root.getChildCount(); i++) {
                        View c = root.getChildAt(i);
                        if (c == stack) continue;
                        if (!customOn) {
                            if (c.getAlpha() != 1f) c.setAlpha(1f);
                            if (Boolean.TRUE.equals(c.getTag(SemBlurBlocker.TAG_BLOCK_SEM_BLUR))) {
                                SemBlurBlocker.unblockSemBlur(c);
                            }
                        } else {
                            if (c.getAlpha() != 0f) c.setAlpha(0f);
                            if (!Boolean.TRUE.equals(c.getTag(SemBlurBlocker.TAG_BLOCK_SEM_BLUR))) {
                                SemBlurBlocker.clearAndBlockSemBlur(c);
                            }
                        }
                    }
                    boolean shownNow = root.isShown() && root.getVisibility() == View.VISIBLE;
                    if (customOn && shownNow && !wasShown) {
                        sliderBg.setColor(Gate.trackColor(ctx));
                        sliderBg.setStroke(rimPx(ctx, 1), Gate.rimColor(ctx));
                        expandBtn.refreshTheme();
                        soundBtn.refreshTheme();
                        dndBtn.refreshTheme();
                        animateCollapsedIn(stack);
                        scheduleAutoHide(root);
                    }
                    wasShown = shownNow;
                    if (customOn) slider.pollIfChanged();
                    return true;
                }
            });

            Region.reap();
            ViewGlass.attach(slider, Gate::volume, v -> Gate.fill(), "oneui-vol-slider").shadowless();
            ViewGlass.attach(expandBtn, Gate::volume, v -> Gate.fill(), "oneui-vol-expand").shadowless();
            ViewGlass.attach(soundBtn, Gate::volume, v -> Gate.fill(), "oneui-vol-sound").shadowless();
            ViewGlass.attach(dndBtn, Gate::volume, v -> Gate.fill(), "oneui-vol-dnd").shadowless();
        } catch (Throwable e) {
            L.once("oneui-vol-v13", "volume replacement failed", e);
        }
    }

    private static float springExpand(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        double e = Math.exp(-7.5 * t);
        return (float) (1.0 - e * (Math.cos(9.2 * t) + 0.30 * Math.sin(9.2 * t)));
    }

    private static final String PREFS_NAME = "oneui_volume_glass_prefs";
    private static final String KEY_ANIM_PRESET = "anim_preset";
    private static final int PRESET_SILKY = 0;
    private static final int PRESET_BOUNCY = 1;
    private static final int PRESET_SNAPPY = 2;

    private static int getAnimPreset(Context ctx) {
        try {
            SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            return sp.getInt(KEY_ANIM_PRESET, PRESET_SILKY);
        } catch (Throwable ignored) {
            return PRESET_SILKY;
        }
    }

    private static void setAnimPreset(Context ctx, int preset) {
        try {
            ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putInt(KEY_ANIM_PRESET, preset).apply();
        } catch (Throwable ignored) {}
    }

    private static void showAnimPresetPicker(ViewGroup collapsedRoot, View anchorStack) {
        try {
            cancelAutoHide(collapsedRoot);
            Context ctx = collapsedRoot.getContext();
            int winType = 2020;
            try {
                View decor = collapsedRoot.getRootView();
                if (decor != null && decor.getLayoutParams() instanceof WindowManager.LayoutParams) {
                    winType = ((WindowManager.LayoutParams) decor.getLayoutParams()).type;
                }
            } catch (Throwable ignored) {}

            Dialog picker = new Dialog(ctx);
            picker.requestWindowFeature(Window.FEATURE_NO_TITLE);
            picker.setCanceledOnTouchOutside(true);

            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.VERTICAL);
            int p = dp(ctx, 12);
            box.setPadding(p, dp(ctx, 12), p, dp(ctx, 12));
            int pickerInk = Gate.primaryInk(ctx);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Gate.cardColor(ctx));
            bg.setCornerRadius(dp(ctx, 22));
            bg.setStroke(rimPx(ctx, 1), Gate.rimColor(ctx));
            box.setBackground(bg);

            TextView hdr = new TextView(ctx);
            hdr.setText("Spring Feel");
            hdr.setTextColor(pickerInk);
            hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            hdr.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            hdr.setPadding(dp(ctx, 6), 0, dp(ctx, 6), dp(ctx, 8));
            box.addView(hdr);

            int cur = getAnimPreset(ctx);
            String[] names = {"Silky", "Bouncy", "Snappy"};
            String[] subs = {"Critically damped, smooth", "Lively spring overshoot", "Fast, crisp response"};
            int[] ids = {PRESET_SILKY, PRESET_BOUNCY, PRESET_SNAPPY};

            for (int i = 0; i < ids.length; i++) {
                final int id = ids[i];
                boolean selected = (cur == id);
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8));
                SquircleDrawable rowBg = new SquircleDrawable();
                rowBg.setColor(selected ? Gate.pillOnColor(ctx) : Gate.pillOffColor(ctx));
                rowBg.setCornerRadius(dp(ctx, 14));
                if (selected) rowBg.setStroke(rimPx(ctx, 1), Gate.rimColor(ctx));
                row.setBackground(rowBg);

                int rowInk = selected ? Gate.pillOnInk(ctx) : Gate.pillOffInk(ctx);
                TextView t1 = new TextView(ctx);
                t1.setText((selected ? "✓  " : "") + names[i]);
                t1.setTextColor(rowInk);
                t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                t1.setTypeface(Typeface.create("sans-serif-medium", selected ? Typeface.BOLD : Typeface.NORMAL));
                row.addView(t1);

                TextView t2 = new TextView(ctx);
                t2.setText(subs[i]);
                t2.setTextColor(withAlpha(rowInk, 0xBB));
                t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                row.addView(t2);

                row.setOnClickListener(v -> {
                    tickHaptic(v, true);
                    setAnimPreset(ctx, id);
                    picker.dismiss();
                    scheduleAutoHide(collapsedRoot);
                });

                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        dp(ctx, 190), ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) rlp.topMargin = dp(ctx, 6);
                box.addView(row, rlp);
            }

            picker.setContentView(box);
            Window w = picker.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                WindowManager.LayoutParams wlp = w.getAttributes();
                wlp.type = winType;
                wlp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
                wlp.x = dp(ctx, 84);
                wlp.width = WindowManager.LayoutParams.WRAP_CONTENT;
                wlp.height = WindowManager.LayoutParams.WRAP_CONTENT;
                wlp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_DIM_BEHIND;
                wlp.dimAmount = 0f;
                w.setAttributes(wlp);
                w.getDecorView().setOnTouchListener((v, ev) -> {
                    if (ev.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                        picker.dismiss();
                        scheduleAutoHide(collapsedRoot);
                        return true;
                    }
                    return false;
                });
            }

            Region.reap();
            ViewGlass.attach(box, Gate::volume, v -> Gate.fill(), "oneui-vol-preset").shadowless();
            box.setScaleX(0.86f);
            box.setScaleY(0.86f);
            box.setAlpha(0f);
            picker.show();
            box.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(180L)
                    .setInterpolator(new PathInterpolator(0.16f, 1f, 0.3f, 1f)).start();
        } catch (Throwable e) {
            L.once("oneui-vol-picker", "preset picker failed", e);
        }
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    // fluid_volume_panel_transition_v2.html Damped Harmonic Oscillator spring physics
    private static void morphToExpandedPanel(ViewGroup collapsedRoot, View stack, View collapsedSlider) {
        cancelAutoHide(collapsedRoot);
        int[] stackLoc = new int[2];
        stack.getLocationOnScreen(stackLoc);
        float collapsedRightX = stackLoc[0] + stack.getWidth();
        float collapsedCenterY = stackLoc[1] + stack.getHeight() * 0.5f;
        float collapsedW = Math.max(1f, stack.getWidth());
        float collapsedH = Math.max(1f, stack.getHeight());

        stack.animate().cancel();
        stack.setAlpha(0f);
        stack.setScaleX(1f);
        stack.setScaleY(1f);
        stack.setTranslationX(0f);
        openCustomExpandedPanel(collapsedRoot, collapsedRightX, collapsedCenterY, collapsedW, collapsedH);
        stack.postDelayed(() -> stack.setAlpha(1f), 260L);
    }

    private static void openCustomExpandedPanel(ViewGroup collapsedRoot,
            float collapsedRightX, float collapsedCenterY, float collapsedW, float collapsedH) {
        try {
            cancelAutoHide(collapsedRoot);
            Context ctx = collapsedRoot.getContext();
            boolean land = isLandscape(ctx);
            int winType = 2020;
            try {
                View decor = collapsedRoot.getRootView();
                if (decor != null && decor.getLayoutParams() instanceof WindowManager.LayoutParams) {
                    winType = ((WindowManager.LayoutParams) decor.getLayoutParams()).type;
                }
            } catch (Throwable ignored) {}

            dismissVolumePanel(collapsedRoot);

            if (activeExpandedDialog != null && activeExpandedDialog.isShowing()) {
                try { activeExpandedDialog.dismiss(); } catch (Throwable ignored) {}
            }

            Dialog dlg = new Dialog(ctx);
            dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dlg.setCanceledOnTouchOutside(true);

            final Runnable[] autoDismiss = new Runnable[1];
            int cp = dp(ctx, land ? 14 : 16);
            int vTop = dp(ctx, land ? 12 : 18);
            int vBot = dp(ctx, land ? 12 : 16);

            int sw = dp(ctx, land ? 44 : 52);
            int sh = dp(ctx, land ? 130 : 204);
            int colW = dp(ctx, land ? 52 : 58);
            int gap = dp(ctx, 8);
            AudioManager expAm = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            boolean inCall = isInCall(expAm);
            boolean inAssist = !inCall && lastBroadcastStream == STREAM_ASSISTANT
                    && (SystemClock.uptimeMillis() - lastBroadcastMs) < 10000L;
            int[] streams = {
                    AudioManager.STREAM_MUSIC,
                    AudioManager.STREAM_RING,
                    AudioManager.STREAM_NOTIFICATION,
                    inCall ? AudioManager.STREAM_VOICE_CALL : (inAssist ? STREAM_ASSISTANT : AudioManager.STREAM_SYSTEM),
                    AudioManager.STREAM_ALARM
            };
            String[] labels = {"Media", "Ringtone", "Alerts", inCall ? "Call" : (inAssist ? "Assist" : "System"), "Alarm"};
            int contentW = streams.length * colW + (streams.length - 1) * gap;
            int cardW = contentW + cp * 2;

            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setClipChildren(false);
            card.setClipToPadding(false);
            card.setPadding(cp, vTop, cp, vBot);
            int cardInk = Gate.primaryInk(ctx);
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(Gate.cardColor(ctx));
            float endCorner = dp(ctx, land ? 26 : 34);
            cardBg.setCornerRadius(endCorner);
            cardBg.setStroke(rimPx(ctx, 1), Gate.rimColor(ctx));
            card.setBackground(cardBg);
            card.setClickable(true);

            final LinearLayout topRow = new LinearLayout(ctx);
            final View[] sliderCols = new View[streams.length];
            final LinearLayout actionsRow = new LinearLayout(ctx);

            // Spring physics state from fluid_volume_panel_transition_v3.html
            int preset = getAnimPreset(ctx);
            final float stiffness = (preset == PRESET_BOUNCY) ? 320f : (preset == PRESET_SNAPPY ? 460f : 260f);
            final float damping = (preset == PRESET_BOUNCY) ? 18.5f : (preset == PRESET_SNAPPY ? 34.0f : 28.0f);
            final float mass = (preset == PRESET_SNAPPY) ? 0.9f : 1.0f;

            final float[] springState = {0f, 0f, 1f}; // [pos, vel, target]
            final boolean[] dismissing = {false};
            final TimeAnimator springAnim = new TimeAnimator();

            Runnable stopTimer = () -> {
                if (autoDismiss[0] != null) card.removeCallbacks(autoDismiss[0]);
            };
            Runnable dismissAnimated = () -> {
                if (!dlg.isShowing() || dismissing[0]) return;
                dismissing[0] = true;
                stopTimer.run();
                springState[2] = 0f; // target = 0 (reverse spring back!)
                if (!springAnim.isRunning()) springAnim.start();
            };
            Runnable resetTimer = () -> {
                stopTimer.run();
                autoDismiss[0] = dismissAnimated;
                card.postDelayed(autoDismiss[0], EXPANDED_HIDE_MS);
            };

            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);
            topRow.setPadding(dp(ctx, 4), 0, dp(ctx, 4), dp(ctx, land ? 10 : 14));

            TextView title = new TextView(ctx);
            title.setText("Volume");
            title.setTextColor(cardInk);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, land ? 14 : 15);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            topRow.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView closeBtn = new TextView(ctx);
            closeBtn.setText("Done");
            closeBtn.setTextColor(Gate.pillOnInk(ctx));
            closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            closeBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            closeBtn.setPadding(dp(ctx, 12), dp(ctx, 5), dp(ctx, 12), dp(ctx, 5));
            SquircleDrawable closeBg = new SquircleDrawable();
            closeBg.setColor(Gate.pillOnColor(ctx));
            closeBg.setCornerRadius(dp(ctx, 12));
            closeBtn.setBackground(closeBg);
            closeBtn.setOnClickListener(v -> {
                tickHaptic(v, true);
                dismissAnimated.run();
            });
            topRow.addView(closeBtn);
            card.addView(topRow, new LinearLayout.LayoutParams(
                    contentW, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout slidersRow = new LinearLayout(ctx);
            slidersRow.setOrientation(LinearLayout.HORIZONTAL);
            slidersRow.setGravity(Gravity.CENTER_HORIZONTAL);
            slidersRow.setClipChildren(false);
            slidersRow.setClipToPadding(false);

            for (int i = 0; i < streams.length; i++) {
                LinearLayout col = new LinearLayout(ctx);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER_HORIZONTAL);
                col.setClipChildren(false);
                col.setClipToPadding(false);

                GlassSliderView sv = new GlassSliderView(ctx, streams[i], false,
                        stopTimer, resetTimer, null);
                GradientDrawable sb = new GradientDrawable();
                sb.setColor(Gate.trackColor(ctx));
                sb.setCornerRadius(sw / 2f);
                sb.setStroke(rimPx(ctx, 1), Gate.rimColor(ctx));
                sv.setBackground(sb);
                col.addView(sv, new LinearLayout.LayoutParams(sw, sh));

                TextView lbl = new TextView(ctx);
                lbl.setText(labels[i]);
                lbl.setTextColor(withAlpha(cardInk, 0xE0));
                lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                lbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                lbl.setSingleLine(true);
                lbl.setGravity(Gravity.CENTER);
                lbl.setPadding(0, dp(ctx, land ? 5 : 7), 0, 0);
                col.addView(lbl, new LinearLayout.LayoutParams(
                        colW, ViewGroup.LayoutParams.WRAP_CONTENT));

                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        colW, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) clp.leftMargin = gap;
                slidersRow.addView(col, clp);
                sliderCols[i] = col;
            }
            card.addView(slidersRow, new LinearLayout.LayoutParams(
                    contentW, ViewGroup.LayoutParams.WRAP_CONTENT));

            actionsRow.setOrientation(LinearLayout.HORIZONTAL);
            actionsRow.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams arp = new LinearLayout.LayoutParams(
                    contentW, ViewGroup.LayoutParams.WRAP_CONTENT);
            arp.topMargin = dp(ctx, land ? 10 : 14);

            IconPillView bSound = new IconPillView(ctx, IconPillView.KIND_SOUND, stopTimer, resetTimer, null, null);
            IconPillView bDnd = new IconPillView(ctx, IconPillView.KIND_DND, stopTimer, resetTimer, null, null);
            IconPillView bSettings = new IconPillView(ctx, IconPillView.KIND_SETTINGS, stopTimer, resetTimer, () -> {
                dismissAnimated.run();
                try {
                    Intent intent = new Intent("android.settings.SOUND_SETTINGS");
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(intent);
                } catch (Throwable ignored) {}
            }, null);

            int bh = dp(ctx, land ? 36 : 44);
            LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, bh, 1f);
            LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, bh, 1f);
            p2.leftMargin = dp(ctx, 10);
            LinearLayout.LayoutParams p3 = new LinearLayout.LayoutParams(0, bh, 1f);
            p3.leftMargin = dp(ctx, 10);
            actionsRow.addView(bSound, p1);
            actionsRow.addView(bDnd, p2);
            actionsRow.addView(bSettings, p3);
            card.addView(actionsRow, arp);

            int endXMargin = dp(ctx, 18);
            FrameLayout overlayRoot = new FrameLayout(ctx);
            overlayRoot.setClipChildren(false);
            overlayRoot.setClipToPadding(false);
            overlayRoot.setBackgroundColor(Color.TRANSPARENT);
            overlayRoot.setOnClickListener(v -> dismissAnimated.run());

            FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                    cardW, ViewGroup.LayoutParams.WRAP_CONTENT,
                    land ? (Gravity.END | Gravity.CENTER_VERTICAL) : Gravity.CENTER);
            if (land) cardLp.rightMargin = endXMargin;
            overlayRoot.addView(card, cardLp);

            dlg.setContentView(overlayRoot, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            Window win = dlg.getWindow();
            if (win != null) {
                win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                WindowManager.LayoutParams wlp = win.getAttributes();
                wlp.type = winType;
                wlp.gravity = Gravity.FILL;
                wlp.x = 0;
                wlp.y = 0;
                wlp.width = WindowManager.LayoutParams.MATCH_PARENT;
                wlp.height = WindowManager.LayoutParams.MATCH_PARENT;
                wlp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED;
                wlp.dimAmount = 0f;
                win.setAttributes(wlp);
                View decor = win.getDecorView();
                decor.setOnTouchListener((v, ev) -> {
                    if (ev.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                        dismissAnimated.run();
                        return true;
                    }
                    return false;
                });
            }

            dlg.setOnDismissListener(d -> {
                springAnim.cancel();
                stopTimer.run();
                if (activeExpandedDialog == dlg) activeExpandedDialog = null;
            });

            Region.reap();
            ViewGlass.attach(card, Gate::volume, v -> Gate.fill(), "oneui-vol-exp-card").shadowless();

            card.measure(
                    View.MeasureSpec.makeMeasureSpec(cardW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            float cardH = Math.max(1f, card.getMeasuredHeight());
            float screenW = ctx.getResources().getDisplayMetrics().widthPixels;
            float screenH = ctx.getResources().getDisplayMetrics().heightPixels;
            float targetRightX = land ? (screenW - endXMargin) : (screenW * 0.5f + cardW * 0.5f);
            float targetCenterY = screenH * 0.5f;

            float maxShift = dp(ctx, 44);
            float startTx = Math.max(-maxShift, Math.min(maxShift, (collapsedRightX - targetRightX) * 0.45f));
            float startTy = Math.max(-maxShift, Math.min(maxShift, (collapsedCenterY - targetCenterY) * 0.35f));
            float startSx = 0.84f;
            float startSy = 0.88f;

            card.setPivotX(cardW * 0.5f);
            card.setPivotY(cardH * 0.5f);

            final Runnable applyMorphFrame = () -> {
                float p = springState[0];
                card.setScaleX(startSx + (1f - startSx) * p);
                card.setScaleY(startSy + (1f - startSy) * p);
                card.setTranslationX(startTx * (1f - p));
                card.setTranslationY(startTy * (1f - p));
                card.setAlpha(clamp01(p * 2.8f));
                overlayRoot.setBackgroundColor(Color.argb(Math.round(0x40 * clamp01(p)), 0, 0, 0));

                // Header glide (p: 0.25 -> 0.90)
                float headerT = clamp01((p - 0.25f) / 0.65f);
                topRow.setAlpha(headerT);
                topRow.setTranslationX((1f - headerT) * dp(ctx, 12));

                // Directional Right-to-Left Radial Stagger (Alarm -> Media)
                for (int i = 0; i < sliderCols.length; i++) {
                    int staggerIdx = (sliderCols.length - 1) - i; // 0 (Alarm) to 4 (Media)
                    float startThreshold = 0.22f + staggerIdx * 0.055f;
                    float localT = clamp01((p - startThreshold) / (1f - startThreshold * 0.78f));
                    float overshoot = Math.max(0f, p - 1f) * (0.85f + staggerIdx * 0.08f);
                    float effT = localT + overshoot;
                    sliderCols[i].setAlpha(clamp01(localT * 1.35f));
                    sliderCols[i].setTranslationX((1f - effT) * dp(ctx, 10 + staggerIdx * 3.5f));
                    sliderCols[i].setTranslationY((1f - effT) * dp(ctx, 18));
                    sliderCols[i].setScaleY(0.88f + 0.12f * effT);
                }

                // Bottom 3 mode pills glide (p: 0.35 -> 0.95)
                float modesT = clamp01((p - 0.35f) / 0.60f);
                float effModes = modesT + Math.max(0f, p - 1f) * 0.6f;
                actionsRow.setAlpha(clamp01(modesT * 1.4f));
                actionsRow.setTranslationY((1f - effModes) * dp(ctx, 14));
                float ms = 0.94f + 0.06f * effModes;
                actionsRow.setScaleX(ms);
                actionsRow.setScaleY(ms);
            };

            applyMorphFrame.run();
            activeExpandedDialog = dlg;
            dlg.show();

            springAnim.setTimeListener((animation, totalTime, deltaTime) -> {
                float dt = Math.min(0.033f, Math.max(0.001f, deltaTime / 1000f));
                float disp = springState[0] - springState[2];
                float force = -stiffness * disp - damping * springState[1];
                float accel = force / mass;
                springState[1] += accel * dt;
                springState[0] += springState[1] * dt;

                applyMorphFrame.run();

                if (dismissing[0] && springState[0] <= 0.02f) {
                    animation.cancel();
                    try { dlg.dismiss(); } catch (Throwable ignored) {}
                    return;
                }
                if (Math.abs(disp) < 0.0008f && Math.abs(springState[1]) < 0.002f) {
                    springState[0] = springState[2];
                    springState[1] = 0f;
                    applyMorphFrame.run();
                    animation.cancel();
                }
            });
            springAnim.start();

            resetTimer.run();
        } catch (Throwable e) {
            L.once("oneui-vol-expanded", "custom expanded panel failed", e);
        }
    }

    private static void tickHaptic(View v, boolean strong) {
        try {
            Vibrator vib = (Vibrator) v.getContext().getSystemService(Context.VIBRATOR_SERVICE);
            if (vib != null && vib.hasVibrator()) {
                vib.vibrate(VibrationEffect.createPredefined(
                        strong ? VibrationEffect.EFFECT_CLICK : VibrationEffect.EFFECT_TICK));
                return;
            }
        } catch (Throwable ignored) {}
        try { v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); } catch (Throwable ignored) {}
    }

    private static boolean isInCall(AudioManager am) {
        if (am == null) return false;
        try {
            int mode = am.getMode();
            return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final class GlassSliderView extends View {
        private int stream;
        private final boolean dynamicStream;
        private final Runnable onTouchStart, onTouchEnd;
        private Runnable onSwipeExpand;
        private final AudioManager am;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint backWavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pctPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path clipPath = new Path();
        private final Path wavePath = new Path();
        private final Path backWavePath = new Path();
        private Method semSetFine4, semSetFine3, semGetFine;
        private float targetFraction;
        private float displayFraction;
        private float waveAmp;
        private float targetWaveAmp;
        private float wavePhase;
        private float dangerBlend;
        private float pctAlpha;
        private long lastFrameMs;
        private int lastVol = -1;
        private int lastStep = -1;
        private int outputMode = MODE_SPEAKER;
        private boolean dragging;
        private boolean swipeTriggered;
        private float downX, downY;
        private boolean registered;

        private final BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (dragging) return;
                if (intent != null && "android.media.VOLUME_CHANGED_ACTION".equals(intent.getAction())) {
                    int changedStream = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1);
                    if (changedStream >= 0) {
                        lastBroadcastStream = changedStream;
                        lastBroadcastMs = SystemClock.uptimeMillis();
                        if (dynamicStream) {
                            if (changedStream != stream) {
                                stream = changedStream;
                                lastVol = -1;
                            }
                        } else if (changedStream != stream) {
                            return;
                        }
                    }
                }
                syncState(true);
                if (onTouchEnd != null) onTouchEnd.run();
            }
        };

        GlassSliderView(Context ctx, int stream, boolean dynamicStream,
                Runnable onTouchStart, Runnable onTouchEnd, Runnable unused) {
            super(ctx);
            this.dynamicStream = dynamicStream;
            this.onTouchStart = onTouchStart;
            this.onTouchEnd = onTouchEnd;
            am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            this.stream = dynamicStream ? resolveActiveStream() : stream;
            try { semSetFine4 = AudioManager.class.getMethod("semSetFineVolume", int.class, int.class, int.class, int.class); } catch (Throwable ignored) {}
            try { semSetFine3 = AudioManager.class.getMethod("semSetFineVolume", int.class, int.class, int.class); } catch (Throwable ignored) {}
            try { semGetFine = AudioManager.class.getMethod("semGetFineVolume", int.class); } catch (Throwable ignored) {}

            fillPaint.setStyle(Paint.Style.FILL);
            backWavePaint.setStyle(Paint.Style.FILL);
            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeWidth(dp(ctx, 2.0f));
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            iconPaint.setStrokeJoin(Paint.Join.ROUND);
            pctPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 11.5f, ctx.getResources().getDisplayMetrics()));
            pctPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            pctPaint.setTextAlign(Paint.Align.CENTER);
            syncState(false);
            displayFraction = targetFraction;
        }

        void setOnSwipeExpand(Runnable r) {
            this.onSwipeExpand = r;
        }

        private int resolveActiveStream() {
            if (am == null) return AudioManager.STREAM_MUSIC;
            try {
                int mode = am.getMode();
                if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) {
                    if (am.isBluetoothScoOn()) return STREAM_BLUETOOTH_SCO;
                    return AudioManager.STREAM_VOICE_CALL;
                }
                if (mode == AudioManager.MODE_RINGTONE) {
                    return AudioManager.STREAM_RING;
                }
            } catch (Throwable ignored) {}
            if (lastBroadcastStream >= 0 && (SystemClock.uptimeMillis() - lastBroadcastMs) < 4000L) {
                return lastBroadcastStream;
            }
            return AudioManager.STREAM_MUSIC;
        }

        private void exciteWave(float strength) {
            float maxAmp = dp(getContext(), 4.6f);
            targetWaveAmp = Math.min(maxAmp, Math.max(targetWaveAmp, dp(getContext(), strength)));
            if (lastFrameMs == 0L) lastFrameMs = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (dynamicStream) stream = resolveActiveStream();
            syncState(false);
            displayFraction = targetFraction;
            if (!registered) {
                IntentFilter f = new IntentFilter();
                f.addAction("android.media.VOLUME_CHANGED_ACTION");
                f.addAction(Intent.ACTION_HEADSET_PLUG);
                f.addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED");
                f.addAction("android.media.ACTION_AUDIO_BECOMING_NOISY");
                try {
                    getContext().registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
                    registered = true;
                } catch (Throwable t) {
                    try {
                        getContext().registerReceiver(receiver, f);
                        registered = true;
                    } catch (Throwable ignored) {}
                }
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (registered) {
                try { getContext().unregisterReceiver(receiver); } catch (Throwable ignored) {}
                registered = false;
            }
        }

        private boolean useFine() {
            return stream == AudioManager.STREAM_MUSIC && semGetFine != null;
        }

        private int readCurrentIndex() {
            if (am == null) return 0;
            if (useFine()) {
                try {
                    int fine = (int) semGetFine.invoke(am, stream);
                    if (fine >= 0 && fine <= 150) return fine;
                } catch (Throwable ignored) {}
            }
            return am.getStreamVolume(stream);
        }

        private void applyStepVolume(int step) {
            if (am == null) return;
            if (stream == AudioManager.STREAM_MUSIC) {
                int fineIdx = Math.round((step / (float) STEPS) * 150f);
                if (semSetFine4 != null) {
                    try {
                        semSetFine4.invoke(am, stream, fineIdx, 0, 0);
                        lastVol = fineIdx;
                        return;
                    } catch (Throwable ignored) {}
                }
                if (semSetFine3 != null) {
                    try {
                        semSetFine3.invoke(am, stream, fineIdx, 0);
                        lastVol = fineIdx;
                        return;
                    } catch (Throwable ignored) {}
                }
            }
            int max = Math.max(1, am.getStreamMaxVolume(stream));
            int target = Math.round((step / (float) STEPS) * max);
            lastVol = target;
            try { am.setStreamVolume(stream, target, 0); } catch (Throwable ignored) {}
        }

        void pollIfChanged() {
            if (am == null || dragging) return;
            boolean streamSwitched = false;
            if (dynamicStream) {
                boolean inCall = isInCall(am);
                int mode = AudioManager.MODE_NORMAL;
                try { mode = am.getMode(); } catch (Throwable ignored) {}
                if (inCall) {
                    int callStream = AudioManager.STREAM_VOICE_CALL;
                    try { if (am.isBluetoothScoOn()) callStream = STREAM_BLUETOOTH_SCO; } catch (Throwable ignored) {}
                    if (stream != callStream) {
                        stream = callStream;
                        lastVol = -1;
                        streamSwitched = true;
                    }
                } else if (mode == AudioManager.MODE_RINGTONE && stream != AudioManager.STREAM_RING) {
                    stream = AudioManager.STREAM_RING;
                    lastVol = -1;
                    streamSwitched = true;
                } else if (mode == AudioManager.MODE_NORMAL
                        && (stream == AudioManager.STREAM_VOICE_CALL
                        || stream == STREAM_BLUETOOTH_SCO
                        || stream == AudioManager.STREAM_RING)) {
                    // Exiting call/ringtone: fall back to recent broadcast stream or media
                    stream = resolveActiveStream();
                    lastVol = -1;
                    streamSwitched = true;
                }
            }
            int cur = readCurrentIndex();
            int mode = (stream == AudioManager.STREAM_MUSIC) ? detectOutputMode() : MODE_SPEAKER;
            if (streamSwitched || cur != lastVol || mode != outputMode) {
                boolean volChanged = streamSwitched || cur != lastVol;
                syncState(volChanged);
                if (volChanged && onTouchEnd != null) onTouchEnd.run();
            }
        }

        private void syncState(boolean animateWave) {
            if (am == null) return;
            int prev = lastVol;
            int cur = readCurrentIndex();
            lastVol = cur;
            if (useFine() && cur <= 150) {
                targetFraction = Math.max(0f, Math.min(1f, cur / 150f));
            } else {
                int max = Math.max(1, am.getStreamMaxVolume(stream));
                targetFraction = Math.max(0f, Math.min(1f, cur / (float) max));
            }
            lastStep = Math.round(targetFraction * STEPS);
            outputMode = (stream == AudioManager.STREAM_MUSIC) ? detectOutputMode() : MODE_SPEAKER;
            if (animateWave && prev != -1 && cur != prev) {
                exciteWave(3.8f);
            } else if (!animateWave) {
                displayFraction = targetFraction;
            }
            postInvalidateOnAnimation();
        }

        private int detectOutputMode() {
            if (am == null) return MODE_SPEAKER;
            try {
                AudioDeviceInfo[] devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
                for (AudioDeviceInfo d : devices) {
                    int t = d.getType();
                    if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                            || t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                            || t == AudioDeviceInfo.TYPE_BLE_HEADSET
                            || t == AudioDeviceInfo.TYPE_BLE_SPEAKER) {
                        return MODE_BT;
                    }
                    if (t == AudioDeviceInfo.TYPE_WIRED_HEADSET
                            || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                            || t == AudioDeviceInfo.TYPE_USB_HEADSET) {
                        return MODE_WIRED;
                    }
                }
            } catch (Throwable ignored) {}
            return MODE_SPEAKER;
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            getParent().requestDisallowInterceptTouchEvent(true);
            float topZone = dp(getContext(), 8);
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                if (onTouchStart != null) onTouchStart.run();
                downX = ev.getRawX();
                downY = ev.getRawY();
                swipeTriggered = false;
                dragging = true;
                animate().cancel();
                animate().scaleX(1.08f).scaleY(1.03f)
                        .setDuration(200L)
                        .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f))
                        .start();
                if (getBackground() instanceof GradientDrawable) {
                    ((GradientDrawable) getBackground()).setStroke(rimPx(getContext(), 1.5f), Gate.rimColor(getContext()));
                }
            }
            if (act == MotionEvent.ACTION_MOVE && !dragging) return true;

            if (act == MotionEvent.ACTION_MOVE && onSwipeExpand != null && !swipeTriggered) {
                float dx = ev.getRawX() - downX;
                float dy = ev.getRawY() - downY;
                if (dx < -dp(getContext(), 28) && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                    swipeTriggered = true;
                    dragging = false;
                    animate().cancel();
                    animate().scaleX(1f).scaleY(1f).setDuration(150L).start();
                    if (getBackground() instanceof GradientDrawable) {
                        ((GradientDrawable) getBackground()).setStroke(rimPx(getContext(), 1), Gate.rimColor(getContext()));
                    }
                    tickHaptic(this, true);
                    onSwipeExpand.run();
                    return true;
                }
            }

            if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
                if (!dragging) return true;
                float h = Math.max(1f, getHeight() - topZone);
                float relY = Math.max(0f, ev.getY() - topZone);
                float nextFrac = Math.max(0f, Math.min(1f, 1f - (relY / h)));
                if (Math.abs(nextFrac - targetFraction) > 0.004f) {
                    exciteWave(3.8f);
                }
                targetFraction = nextFrac;
                int step = Math.round(targetFraction * STEPS);
                if (step != lastStep) {
                    lastStep = step;
                    tickHaptic(this, step == 0 || step == STEPS);
                    applyStepVolume(step);
                }
                postInvalidateOnAnimation();
                return true;
            }
            if (act == MotionEvent.ACTION_UP) {
                animate().cancel();
                animate().scaleX(1f).scaleY(1f)
                        .setDuration(210L)
                        .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f))
                        .start();
                if (getBackground() instanceof GradientDrawable) {
                    ((GradientDrawable) getBackground()).setStroke(rimPx(getContext(), 1), Gate.rimColor(getContext()));
                }
                if (dragging) {
                    dragging = false;
                    targetFraction = lastStep / (float) STEPS;
                    postInvalidateOnAnimation();
                    if (onTouchEnd != null) onTouchEnd.run();
                }
                return true;
            }
            if (act == MotionEvent.ACTION_CANCEL) {
                animate().cancel();
                animate().scaleX(1f).scaleY(1f)
                        .setDuration(180L)
                        .setInterpolator(new DecelerateInterpolator(1.4f))
                        .start();
                if (getBackground() instanceof GradientDrawable) {
                    ((GradientDrawable) getBackground()).setStroke(rimPx(getContext(), 1), Gate.rimColor(getContext()));
                }
                dragging = false;
                if (onTouchEnd != null) onTouchEnd.run();
                return true;
            }
            return true;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            long now = SystemClock.uptimeMillis();
            float dt = (lastFrameMs == 0L) ? 0.016f : Math.max(0.004f, Math.min(0.033f, (now - lastFrameMs) / 1000f));
            lastFrameMs = now;

            boolean animating = false;
            float diff = targetFraction - displayFraction;
            if (Math.abs(diff) > 0.0015f) {
                float alpha = 1f - (float) Math.exp(-22f * dt);
                displayFraction += diff * alpha;
                animating = true;
            } else {
                displayFraction = targetFraction;
            }

            // Smooth spring-like envelope for liquid wave amplitude
            float attack = 1f - (float) Math.exp(-18f * dt);
            waveAmp += (targetWaveAmp - waveAmp) * attack;
            float decayRate = dragging ? 3.2f : 5.5f;
            targetWaveAmp *= (float) Math.exp(-decayRate * dt);
            if (targetWaveAmp < 0.05f) targetWaveAmp = 0f;
            if (waveAmp < 0.08f && targetWaveAmp == 0f) {
                waveAmp = 0f;
            } else {
                wavePhase += dt * 7.8f;
                animating = true;
            }

            float w = getWidth(), h = getHeight();
            float r = w / 2f;
            float frac = displayFraction;
            Context ctx = getContext();
            float dangerTarget = 0f;
            if (stream == AudioManager.STREAM_MUSIC && outputMode != MODE_SPEAKER && frac > 0.70f) {
                dangerTarget = clamp01((frac - 0.70f) / 0.30f);
            }
            if (Math.abs(dangerTarget - dangerBlend) > 0.005f) {
                dangerBlend += (dangerTarget - dangerBlend) * (1f - (float) Math.exp(-14f * dt));
                animating = true;
            } else {
                dangerBlend = dangerTarget;
            }

            int qsFill = Gate.sliderFillColor(ctx);
            int qsBackWave = withAlpha(qsFill, Math.min(0x66, Math.max(0x24, ((qsFill >>> 24) & 0xFF) / 2)));
            fillPaint.setColor(blendColor(qsFill, 0xD4FF3B30, dangerBlend));
            backWavePaint.setColor(blendColor(qsBackWave, 0x66FF3B30, dangerBlend));

            clipPath.reset();
            rect.set(0, 0, w, h);
            clipPath.addRoundRect(rect, r, r, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clipPath);

            float top = h * (1f - frac);
            if (frac > 0.002f) {
                if (waveAmp > 0.15f && frac < 0.985f) {
                    buildWavePath(backWavePath, w, h, top, waveAmp * 0.72f, wavePhase + 2.0f);
                    canvas.drawPath(backWavePath, backWavePaint);
                    buildWavePath(wavePath, w, h, top, waveAmp, wavePhase);
                    canvas.drawPath(wavePath, fillPaint);
                } else {
                    canvas.drawRect(0, top, w, h, fillPaint);
                }
            }
            canvas.restore();

            // Live percentage HUD while dragging
            float pctTarget = dragging ? 1f : 0f;
            if (Math.abs(pctTarget - pctAlpha) > 0.01f) {
                pctAlpha += (pctTarget - pctAlpha) * (1f - (float) Math.exp(-16f * dt));
                animating = true;
            } else {
                pctAlpha = pctTarget;
            }
            if (pctAlpha > 0.02f) {
                float pctY = dp(ctx, 22);
                boolean pctOverFill = pctY >= top;
                int pctBaseCol = Gate.sliderInk(ctx, pctOverFill);
                if (pctOverFill && dangerBlend > 0.5f) pctBaseCol = Color.WHITE;
                pctPaint.setColor(withAlpha(pctBaseCol, Math.round(240 * pctAlpha)));
                canvas.drawText(Math.round(frac * 100f) + "%", w * 0.5f, pctY, pctPaint);
            }

            float cx = w * 0.5f;
            float cy = h - dp(getContext(), 22);
            boolean overFill = cy >= top;
            int normalIconColor = Gate.sliderInk(ctx, overFill);
            int dangerIconColor = overFill ? Color.WHITE : 0xFFFF3B30;
            iconPaint.setColor(blendColor(normalIconColor, dangerIconColor, dangerBlend));

            float s = dp(getContext(), 10.0f);
            drawStreamIcon(canvas, cx, cy, s, frac, overFill, dangerBlend);

            if (animating) postInvalidateOnAnimation();
        }

        private void drawStreamIcon(Canvas c, float cx, float cy, float s, float frac, boolean overFill, float dangerBlend) {
            int baseInk = Gate.sliderInk(getContext(), overFill);
            int accentTone = blendColor(baseInk, 0xFFFF3B30, dangerBlend);
            int softFill = withAlpha(accentTone, overFill ? 0x36 : 0x24);
            if (stream == AudioManager.STREAM_VOICE_CALL || stream == STREAM_BLUETOOTH_SCO) {
                drawM3CallIcon(c, cx, cy, s, iconPaint, softFill);
                if (frac <= 0.001f) c.drawLine(cx - s * 0.88f, cy - s * 0.88f, cx + s * 0.88f, cy + s * 0.88f, iconPaint);
            } else if (stream == STREAM_ASSISTANT) {
                drawM3AssistantIcon(c, cx, cy, s, iconPaint, softFill);
                if (frac <= 0.001f) c.drawLine(cx - s * 0.88f, cy - s * 0.88f, cx + s * 0.88f, cy + s * 0.88f, iconPaint);
            } else if (stream == AudioManager.STREAM_RING) {
                drawM3BellIcon(c, cx, cy, s, iconPaint, softFill);
                if (frac <= 0.001f) c.drawLine(cx - s * 0.88f, cy - s * 0.88f, cx + s * 0.88f, cy + s * 0.88f, iconPaint);
            } else if (stream == AudioManager.STREAM_NOTIFICATION) {
                Path bubble = new Path();
                float l = cx - s * 0.82f, t = cy - s * 0.65f, r = cx + s * 0.82f, b = cy + s * 0.42f;
                float cr = s * 0.30f;
                bubble.moveTo(l + cr, t);
                bubble.lineTo(r - cr, t);
                bubble.quadTo(r, t, r, t + cr);
                bubble.lineTo(r, b - cr);
                bubble.quadTo(r, b, r - cr, b);
                bubble.lineTo(cx - s * 0.14f, b);
                bubble.lineTo(cx - s * 0.50f, cy + s * 0.82f);
                bubble.lineTo(cx - s * 0.46f, b);
                bubble.lineTo(l + cr, b);
                bubble.quadTo(l, b, l, b - cr);
                bubble.lineTo(l, t + cr);
                bubble.quadTo(l, t, l + cr, t);
                bubble.close();
                int saved = iconPaint.getColor();
                iconPaint.setStyle(Paint.Style.FILL);
                iconPaint.setColor(softFill);
                c.drawPath(bubble, iconPaint);
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setColor(saved);
                c.drawPath(bubble, iconPaint);
                if (frac <= 0.001f) c.drawLine(cx - s * 0.88f, cy - s * 0.88f, cx + s * 0.88f, cy + s * 0.88f, iconPaint);
            } else if (stream == AudioManager.STREAM_SYSTEM) {
                float y1 = cy - s * 0.36f, y2 = cy + s * 0.36f;
                float k1 = cx - s * 0.28f, k2 = cx + s * 0.28f;
                float kr = s * 0.25f;
                c.drawLine(cx - s * 0.82f, y1, k1 - kr, y1, iconPaint);
                c.drawLine(k1 + kr, y1, cx + s * 0.82f, y1, iconPaint);
                int saved = iconPaint.getColor();
                iconPaint.setStyle(Paint.Style.FILL);
                iconPaint.setColor(softFill);
                c.drawCircle(k1, y1, kr, iconPaint);
                c.drawCircle(k2, y2, kr, iconPaint);
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setColor(saved);
                c.drawCircle(k1, y1, kr, iconPaint);
                c.drawLine(cx - s * 0.82f, y2, k2 - kr, y2, iconPaint);
                c.drawLine(k2 + kr, y2, cx + s * 0.82f, y2, iconPaint);
                c.drawCircle(k2, y2, kr, iconPaint);
            } else if (stream == AudioManager.STREAM_ALARM) {
                float ay = cy + s * 0.08f;
                int saved = iconPaint.getColor();
                iconPaint.setStyle(Paint.Style.FILL);
                iconPaint.setColor(softFill);
                c.drawCircle(cx, ay, s * 0.74f, iconPaint);
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setColor(saved);
                c.drawCircle(cx, ay, s * 0.74f, iconPaint);
                c.drawLine(cx, ay, cx, ay - s * 0.42f, iconPaint);
                c.drawLine(cx, ay, cx + s * 0.34f, ay + s * 0.18f, iconPaint);
                c.drawLine(cx - s * 0.84f, cy - s * 0.62f, cx - s * 0.46f, cy - s * 0.92f, iconPaint);
                c.drawLine(cx + s * 0.84f, cy - s * 0.62f, cx + s * 0.46f, cy - s * 0.92f, iconPaint);
                c.drawLine(cx - s * 0.46f, ay + s * 0.66f, cx - s * 0.62f, ay + s * 0.88f, iconPaint);
                c.drawLine(cx + s * 0.46f, ay + s * 0.66f, cx + s * 0.62f, ay + s * 0.88f, iconPaint);
            } else if (outputMode == MODE_BT) {
                Path p = new Path();
                p.moveTo(cx - s * 0.42f, cy - s * 0.42f);
                p.lineTo(cx + s * 0.42f, cy + s * 0.42f);
                p.lineTo(cx, cy + s * 0.88f);
                p.lineTo(cx, cy - s * 0.88f);
                p.lineTo(cx + s * 0.42f, cy - s * 0.42f);
                p.lineTo(cx - s * 0.42f, cy + s * 0.42f);
                c.drawPath(p, iconPaint);
                if (frac <= 0.001f) c.drawLine(cx - s * 0.88f, cy - s * 0.88f, cx + s * 0.88f, cy + s * 0.88f, iconPaint);
            } else if (outputMode == MODE_WIRED) {
                c.drawArc(cx - s * 0.82f, cy - s * 0.82f, cx + s * 0.82f, cy + s * 0.82f, 180, 180, false, iconPaint);
                int saved = iconPaint.getColor();
                iconPaint.setStyle(Paint.Style.FILL);
                iconPaint.setColor(softFill);
                c.drawRoundRect(cx - s * 0.92f, cy + s * 0.05f, cx - s * 0.52f, cy + s * 0.78f, 4, 4, iconPaint);
                c.drawRoundRect(cx + s * 0.52f, cy + s * 0.05f, cx + s * 0.92f, cy + s * 0.78f, 4, 4, iconPaint);
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setColor(saved);
                c.drawRoundRect(cx - s * 0.92f, cy + s * 0.05f, cx - s * 0.52f, cy + s * 0.78f, 4, 4, iconPaint);
                c.drawRoundRect(cx + s * 0.52f, cy + s * 0.05f, cx + s * 0.92f, cy + s * 0.78f, 4, 4, iconPaint);
                if (frac <= 0.001f) c.drawLine(cx - s * 0.88f, cy - s * 0.88f, cx + s * 0.88f, cy + s * 0.88f, iconPaint);
            } else {
                drawM3SpeakerIcon(c, cx, cy, s, frac, softFill);
            }
        }

        private void buildWavePath(Path p, float w, float h, float top, float amp, float phase) {
            p.reset();
            int segments = 36;
            for (int i = 0; i <= segments; i++) {
                float t = i / (float) segments;
                float x = t * w;
                float y = top + (float) (Math.sin(t * Math.PI * 2.0 + phase) * amp
                        + Math.cos(t * Math.PI * 1.15 - phase * 0.65) * (amp * 0.30));
                if (i == 0) p.moveTo(x, y);
                else p.lineTo(x, y);
            }
            p.lineTo(w, h);
            p.lineTo(0, h);
            p.close();
        }

        private void drawM3AssistantIcon(Canvas c, float cx, float cy, float s, Paint p, int softFill) {
            // Material 3 Expressive 4-point Gemini/Assistant sparkle + accent star
            Path star = new Path();
            float r = s * 0.86f;
            float in = s * 0.22f;
            star.moveTo(cx, cy - r);
            star.quadTo(cx + in * 0.35f, cy - in * 0.35f, cx + r, cy);
            star.quadTo(cx + in * 0.35f, cy + in * 0.35f, cx, cy + r);
            star.quadTo(cx - in * 0.35f, cy + in * 0.35f, cx - r, cy);
            star.quadTo(cx - in * 0.35f, cy - in * 0.35f, cx, cy - r);
            star.close();

            int saved = p.getColor();
            p.setStyle(Paint.Style.FILL);
            p.setColor(softFill);
            c.drawPath(star, p);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(saved);
            c.drawPath(star, p);
        }

        private void drawM3CallIcon(Canvas c, float cx, float cy, float s, Paint p, int softFill) {
            // Material 3 Expressive rounded phone handset
            Path phone = new Path();
            phone.moveTo(cx - s * 0.72f, cy - s * 0.52f);
            phone.quadTo(cx - s * 0.78f, cy - s * 0.78f, cx - s * 0.50f, cy - s * 0.78f);
            phone.lineTo(cx - s * 0.24f, cy - s * 0.78f);
            phone.quadTo(cx - s * 0.14f, cy - s * 0.78f, cx - s * 0.14f, cy - s * 0.52f);
            phone.lineTo(cx - s * 0.22f, cy - s * 0.30f);
            phone.quadTo(cx - s * 0.02f, cy + s * 0.02f, cx + s * 0.30f, cy + s * 0.22f);
            phone.lineTo(cx + s * 0.52f, cy + s * 0.14f);
            phone.quadTo(cx + s * 0.78f, cy + s * 0.14f, cx + s * 0.78f, cy + s * 0.24f);
            phone.lineTo(cx + s * 0.78f, cy + s * 0.50f);
            phone.quadTo(cx + s * 0.78f, cy + s * 0.78f, cx + s * 0.52f, cy + s * 0.72f);
            phone.cubicTo(cx - s * 0.22f, cy + s * 0.52f, cx - s * 0.52f, cy + s * 0.22f, cx - s * 0.72f, cy - s * 0.52f);
            phone.close();
            int saved = p.getColor();
            p.setStyle(Paint.Style.FILL);
            p.setColor(softFill);
            c.drawPath(phone, p);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(saved);
            c.drawPath(phone, p);
        }

        private void drawM3SpeakerIcon(Canvas c, float cx, float cy, float s, float level, int softFill) {
            // Material 3 Expressive rounded speaker body + progressive sound waves
            float sx = cx - s * 0.42f;
            Path cone = new Path();
            cone.moveTo(sx - s * 0.56f, cy - s * 0.28f);
            cone.quadTo(sx - s * 0.56f, cy - s * 0.40f, sx - s * 0.42f, cy - s * 0.40f);
            cone.lineTo(sx - s * 0.14f, cy - s * 0.40f);
            cone.lineTo(sx + s * 0.30f, cy - s * 0.78f);
            cone.quadTo(sx + s * 0.44f, cy - s * 0.86f, sx + s * 0.44f, cy - s * 0.68f);
            cone.lineTo(sx + s * 0.44f, cy + s * 0.68f);
            cone.quadTo(sx + s * 0.44f, cy + s * 0.86f, sx + s * 0.30f, cy + s * 0.78f);
            cone.lineTo(sx - s * 0.14f, cy + s * 0.40f);
            cone.lineTo(sx - s * 0.42f, cy + s * 0.40f);
            cone.quadTo(sx - s * 0.56f, cy + s * 0.40f, sx - s * 0.56f, cy + s * 0.28f);
            cone.close();

            int saved = iconPaint.getColor();
            iconPaint.setStyle(Paint.Style.FILL);
            iconPaint.setColor(softFill);
            c.drawPath(cone, iconPaint);
            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setColor(saved);
            c.drawPath(cone, iconPaint);

            if (level <= 0.001f) {
                c.drawLine(cx + s * 0.28f, cy - s * 0.36f, cx + s * 0.94f, cy + s * 0.36f, iconPaint);
                c.drawLine(cx + s * 0.94f, cy - s * 0.36f, cx + s * 0.28f, cy + s * 0.36f, iconPaint);
            } else {
                c.drawArc(sx + s * 0.12f, cy - s * 0.42f, sx + s * 0.92f, cy + s * 0.42f, -45, 90, false, iconPaint);
                if (level > 0.33f) {
                    c.drawArc(sx - s * 0.08f, cy - s * 0.70f, sx + s * 1.24f, cy + s * 0.70f, -45, 90, false, iconPaint);
                }
                if (level > 0.66f) {
                    c.drawArc(sx - s * 0.28f, cy - s * 0.98f, sx + s * 1.56f, cy + s * 0.98f, -45, 90, false, iconPaint);
                }
            }
        }
    }

    private static void drawM3BellIcon(Canvas c, float cx, float cy, float s, Paint p, int softFill) {
        Path bell = new Path();
        bell.moveTo(cx - s * 0.56f, cy - s * 0.14f);
        bell.cubicTo(cx - s * 0.56f, cy - s * 0.62f, cx - s * 0.28f, cy - s * 0.78f, cx, cy - s * 0.78f);
        bell.cubicTo(cx + s * 0.28f, cy - s * 0.78f, cx + s * 0.56f, cy - s * 0.62f, cx + s * 0.56f, cy - s * 0.14f);
        bell.cubicTo(cx + s * 0.56f, cy + s * 0.22f, cx + s * 0.78f, cy + s * 0.42f, cx + s * 0.84f, cy + s * 0.46f);
        bell.lineTo(cx - s * 0.84f, cy + s * 0.46f);
        bell.cubicTo(cx - s * 0.78f, cy + s * 0.42f, cx - s * 0.56f, cy + s * 0.22f, cx - s * 0.56f, cy - s * 0.14f);
        bell.close();

        if (softFill != 0) {
            int saved = p.getColor();
            p.setStyle(Paint.Style.FILL);
            p.setColor(softFill);
            c.drawPath(bell, p);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(saved);
        }
        c.drawPath(bell, p);
        c.drawLine(cx, cy - s * 0.78f, cx, cy - s * 0.92f, p);
        c.drawArc(cx - s * 0.22f, cy + s * 0.36f, cx + s * 0.22f, cy + s * 0.78f, 0, 180, false, p);
    }

    private static int blendColor(int from, int to, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int a = Math.round(((from >>> 24) & 0xff) + (((to >>> 24) & 0xff) - ((from >>> 24) & 0xff)) * t);
        int r = Math.round(((from >>> 16) & 0xff) + (((to >>> 16) & 0xff) - ((from >>> 16) & 0xff)) * t);
        int g = Math.round(((from >>> 8) & 0xff) + (((to >>> 8) & 0xff) - ((from >>> 8) & 0xff)) * t);
        int b = Math.round((from & 0xff) + ((to & 0xff) - (from & 0xff)) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static final class IconPillView extends View {
        static final int KIND_SOUND = 0;
        static final int KIND_DND = 1;
        static final int KIND_SETTINGS = 2;
        static final int KIND_EXPAND = 3;

        private final int kind;
        private final Runnable onStart, onEnd, customClick, customLongClick;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final GradientDrawable bg = new GradientDrawable();
        private final Camera dndCam = new Camera();
        private final Matrix dndMat = new Matrix();
        private long animStartMs;
        private long dndFlipStartMs;
        private int animKind; // 0=none, 1=swing, 2=vibrate, 3=slash
        private float dndBlend;
        private boolean dndTarget;
        private int soundColorCur = 0x32FFFFFF;
        private int soundStrokeCur = 0x26FFFFFF;
        private int lastSoundMode = -1;
        private boolean longPressTriggered;
        private final Runnable longPressTask;

        IconPillView(Context ctx, int kind, Runnable onStart, Runnable onEnd,
                Runnable customClick, Runnable customLongClick) {
            super(ctx);
            this.kind = kind;
            this.onStart = onStart;
            this.onEnd = onEnd;
            this.customClick = customClick;
            this.customLongClick = customLongClick;
            this.longPressTask = () -> {
                longPressTriggered = true;
                tickHaptic(this, true);
                animate().cancel();
                animate().scaleX(1f).scaleY(1f).setDuration(170L)
                        .setInterpolator(new OvershootInterpolator(1.5f)).start();
                if (this.customLongClick != null) this.customLongClick.run();
            };
            setClickable(true);
            setFocusable(true);
            bg.setColor(Gate.pillOffColor(ctx));
            bg.setCornerRadius(dp(ctx, kind == KIND_EXPAND ? 11 : 15));
            bg.setStroke(rimPx(ctx, 1), Gate.rimColor(ctx));
            setBackground(bg);
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(ctx, 1.9f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            fillPaint.setStyle(Paint.Style.FILL);
            if (kind == KIND_DND) {
                NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                dndTarget = nm != null && nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL;
                dndBlend = dndTarget ? 1f : 0f;
                applyDndPillColors(dndBlend);
            } else if (kind == KIND_SOUND) {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                int mode = am == null ? AudioManager.RINGER_MODE_NORMAL : am.getRingerMode();
                lastSoundMode = mode;
                soundColorCur = soundBgColor(ctx, mode);
                soundStrokeCur = soundStrokeColor(ctx, mode);
                bg.setColor(soundColorCur);
                bg.setStroke(rimPx(ctx, 1), soundStrokeCur);
            }
        }

        void refreshTheme() {
            Context ctx = getContext();
            if (kind == KIND_DND) {
                applyDndPillColors(dndBlend);
            } else if (kind == KIND_SOUND) {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                int mode = am == null ? AudioManager.RINGER_MODE_NORMAL : am.getRingerMode();
                soundColorCur = soundBgColor(ctx, mode);
                soundStrokeCur = soundStrokeColor(ctx, mode);
                bg.setColor(soundColorCur);
                bg.setStroke(rimPx(ctx, 1), soundStrokeCur);
            } else {
                bg.setColor(Gate.pillOffColor(ctx));
                bg.setStroke(rimPx(ctx, 1), Gate.rimColor(ctx));
            }
            invalidate();
        }

        private static int soundBgColor(Context ctx, int mode) {
            if (mode == AudioManager.RINGER_MODE_VIBRATE) return Gate.pillOnColor(ctx);
            if (mode == AudioManager.RINGER_MODE_SILENT) return 0x66B91C1C;
            return Gate.pillOffColor(ctx);
        }

        private static int soundStrokeColor(Context ctx, int mode) {
            if (mode == AudioManager.RINGER_MODE_SILENT) return 0x66FCA5A5;
            return Gate.rimColor(ctx);
        }

        private static int soundIconColor(Context ctx, int mode) {
            if (mode == AudioManager.RINGER_MODE_VIBRATE) return Gate.pillOnInk(ctx);
            if (mode == AudioManager.RINGER_MODE_SILENT) return 0xFFFEE2E2;
            return Gate.pillOffInk(ctx);
        }

        private void applyDndPillColors(float blend) {
            Context ctx = getContext();
            int offBg = Gate.pillOffColor(ctx);
            int onBg = Gate.pillOnColor(ctx);
            int stroke = Gate.rimColor(ctx);
            bg.setColor(blendColor(offBg, onBg, blend));
            bg.setStroke(rimPx(ctx, 1), stroke);
        }

        private void triggerDndIconFlip() {
            dndFlipStartMs = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            getParent().requestDisallowInterceptTouchEvent(true);
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                longPressTriggered = false;
                if (onStart != null) onStart.run();
                animate().cancel();
                animate().scaleX(0.90f).scaleY(0.90f).setDuration(80L)
                        .setInterpolator(new DecelerateInterpolator(1.4f)).start();
                if (customLongClick != null) {
                    removeCallbacks(longPressTask);
                    postDelayed(longPressTask, 420L);
                }
            } else if (act == MotionEvent.ACTION_UP) {
                removeCallbacks(longPressTask);
                if (longPressTriggered) {
                    longPressTriggered = false;
                    return true;
                }
                tickHaptic(this, true);
                animate().cancel();
                animate().scaleX(1f).scaleY(1f).setDuration(190L)
                        .setInterpolator(new OvershootInterpolator(1.55f)).start();
                if (customClick != null) {
                    customClick.run();
                } else if (kind == KIND_SOUND) {
                    cycleSoundMode(getContext());
                    AudioManager am = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
                    int mode = am == null ? AudioManager.RINGER_MODE_NORMAL : am.getRingerMode();
                    animKind = (mode == AudioManager.RINGER_MODE_VIBRATE) ? 2
                            : (mode == AudioManager.RINGER_MODE_SILENT) ? 3 : 1;
                    animStartMs = SystemClock.uptimeMillis();
                } else if (kind == KIND_DND) {
                    toggleDnd(getContext());
                    NotificationManager nm = (NotificationManager) getContext().getSystemService(Context.NOTIFICATION_SERVICE);
                    dndTarget = nm != null && nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL;
                    triggerDndIconFlip();
                }
                postInvalidateOnAnimation();
                if (onEnd != null) onEnd.run();
            } else if (act == MotionEvent.ACTION_CANCEL) {
                removeCallbacks(longPressTask);
                longPressTriggered = false;
                animate().cancel();
                animate().scaleX(1f).scaleY(1f).setDuration(120L).start();
                if (onEnd != null) onEnd.run();
            }
            return true;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            Context ctx = getContext();
            float cx = getWidth() * 0.5f, cy = getHeight() * 0.5f;
            float r = dp(ctx, 10.2f);
            long now = SystemClock.uptimeMillis();
            boolean keepAnimating = false;

            if (kind == KIND_EXPAND) {
                float dotR = dp(ctx, 2.5f);
                float gap = dp(ctx, 7.2f);
                fillPaint.setColor(Gate.pillOffInk(ctx));
                canvas.drawCircle(cx - gap, cy, dotR, fillPaint);
                canvas.drawCircle(cx, cy, dotR, fillPaint);
                canvas.drawCircle(cx + gap, cy, dotR, fillPaint);
                return;
            }

            if (kind == KIND_SOUND) {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                int mode = am == null ? AudioManager.RINGER_MODE_NORMAL : am.getRingerMode();
                if (mode != lastSoundMode) {
                    lastSoundMode = mode;
                }
                int targetBg = soundBgColor(ctx, mode);
                int targetStroke = soundStrokeColor(ctx, mode);
                if (soundColorCur != targetBg || soundStrokeCur != targetStroke) {
                    soundColorCur = blendColor(soundColorCur, targetBg, 0.22f);
                    soundStrokeCur = blendColor(soundStrokeCur, targetStroke, 0.22f);
                    bg.setColor(soundColorCur);
                    bg.setStroke(rimPx(ctx, 1), soundStrokeCur);
                    if (soundColorCur != targetBg) keepAnimating = true;
                }

                float rot = 0f, tx = 0f, slashT = (mode == AudioManager.RINGER_MODE_SILENT) ? 1f : 0f;
                if (animStartMs > 0L) {
                    float elapsed = (now - animStartMs) / 1000f;
                    if (elapsed < 0.38f) {
                        keepAnimating = true;
                        float p = elapsed / 0.38f;
                        float env = (float) Math.exp(-4.5f * p);
                        if (animKind == 1) {
                            rot = (float) Math.sin(p * Math.PI * 3.0) * 16f * env;
                        } else if (animKind == 2) {
                            tx = (float) Math.sin(p * Math.PI * 5.0) * dp(ctx, 2.2f) * env;
                        } else if (animKind == 3) {
                            slashT = Math.min(1f, p * 2.2f);
                        }
                    } else {
                        animStartMs = 0L;
                    }
                }
                int iconCol = soundIconColor(ctx, mode);
                paint.setColor(iconCol);
                canvas.save();
                canvas.translate(tx, 0f);
                canvas.rotate(rot, cx, cy - r * 0.5f);
                if (mode == AudioManager.RINGER_MODE_VIBRATE) {
                    // Material 3 Expressive Vibrate icon (pill body + side arcs)
                    float bw = r * 0.44f, bh = r * 0.72f;
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(withAlpha(iconCol, 0x45));
                    canvas.drawRoundRect(cx - bw, cy - bh, cx + bw, cy + bh, r * 0.25f, r * 0.25f, paint);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setColor(iconCol);
                    canvas.drawRoundRect(cx - bw, cy - bh, cx + bw, cy + bh, r * 0.25f, r * 0.25f, paint);
                    canvas.drawArc(cx - r * 1.10f, cy - r * 0.50f, cx - r * 0.62f, cy + r * 0.50f, 135, 90, false, paint);
                    canvas.drawArc(cx + r * 0.62f, cy - r * 0.50f, cx + r * 1.10f, cy + r * 0.50f, -45, 90, false, paint);
                } else {
                    drawM3BellIcon(canvas, cx, cy, r, paint, withAlpha(iconCol, 0x40));
                    if (mode == AudioManager.RINGER_MODE_SILENT && slashT > 0.02f) {
                        float x1 = cx - r * 0.88f, y1 = cy - r * 0.88f;
                        float x2 = x1 + (r * 1.76f) * slashT;
                        float y2 = y1 + (r * 1.76f) * slashT;
                        canvas.drawLine(x1, y1, x2, y2, paint);
                    }
                }
                canvas.restore();
                paint.setColor(Color.WHITE);
            } else if (kind == KIND_DND) {
                NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                boolean on = nm != null && nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL;
                dndTarget = on;
                float target = on ? 1f : 0f;
                if (Math.abs(target - dndBlend) > 0.01f) {
                    dndBlend += (target - dndBlend) * 0.24f;
                    applyDndPillColors(dndBlend);
                    keepAnimating = true;
                } else if (dndBlend != target) {
                    dndBlend = target;
                    applyDndPillColors(dndBlend);
                }

                // Icon-only 3D Y-axis flip (button stays stationary!)
                float flipDeg = 0f;
                if (dndFlipStartMs > 0L) {
                    float p = (now - dndFlipStartMs) / 280f;
                    if (p < 1f) {
                        keepAnimating = true;
                        float eased = new PathInterpolator(0.2f, 0f, 0f, 1f).getInterpolation(p);
                        flipDeg = (eased < 0.5f) ? (eased * 180f) : ((eased - 1f) * 180f);
                    } else {
                        dndFlipStartMs = 0L;
                    }
                }

                canvas.save();
                if (flipDeg != 0f) {
                    dndCam.save();
                    dndCam.rotateY(flipDeg);
                    dndCam.getMatrix(dndMat);
                    dndCam.restore();
                    dndMat.preTranslate(-cx, -cy);
                    dndMat.postTranslate(cx, cy);
                    canvas.concat(dndMat);
                }

                // Clean upright Crescent Moon icon for Do Not Disturb
                Path moon = new Path();
                float mr = r * 0.84f;
                moon.addArc(cx - mr, cy - mr, cx + mr, cy + mr, -70f, 240f);
                moon.arcTo(cx - mr * 0.10f, cy - mr * 1.10f, cx + mr * 1.10f, cy + mr * 0.15f, 155f, -155f, false);
                moon.close();

                int dndInk = blendColor(Gate.pillOffInk(ctx), Gate.pillOnInk(ctx), dndBlend);
                int moonFill = blendColor(withAlpha(dndInk, 0x20), dndInk, dndBlend);
                fillPaint.setColor(moonFill);
                canvas.drawPath(moon, fillPaint);

                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(dndInk);
                canvas.drawPath(moon, paint);

                if (dndBlend > 0.35f) {
                    fillPaint.setColor(withAlpha(dndInk, Math.round(255 * dndBlend)));
                    canvas.drawCircle(cx + mr * 0.56f, cy - mr * 0.52f, dp(ctx, 1.7f), fillPaint);
                }
                paint.setColor(Color.WHITE);
                canvas.restore();
            } else {
                // Expressive gear icon
                float outerR = r * 0.94f, innerR = r * 0.66f;
                Path gear = new Path();
                int teeth = 8;
                for (int i = 0; i < teeth; i++) {
                    double a0 = (i * 2.0 * Math.PI) / teeth;
                    double a1 = a0 + Math.PI / (teeth * 2.2);
                    double a2 = a0 + Math.PI / teeth - Math.PI / (teeth * 2.2);
                    double a3 = a0 + Math.PI / teeth;
                    float x0 = cx + (float) Math.cos(a0) * innerR, y0 = cy + (float) Math.sin(a0) * innerR;
                    float x1 = cx + (float) Math.cos(a1) * outerR, y1 = cy + (float) Math.sin(a1) * outerR;
                    float x2 = cx + (float) Math.cos(a2) * outerR, y2 = cy + (float) Math.sin(a2) * outerR;
                    float x3 = cx + (float) Math.cos(a3) * innerR, y3 = cy + (float) Math.sin(a3) * innerR;
                    if (i == 0) gear.moveTo(x0, y0);
                    else gear.lineTo(x0, y0);
                    gear.lineTo(x1, y1);
                    gear.lineTo(x2, y2);
                    gear.lineTo(x3, y3);
                }
                gear.close();
                paint.setColor(Gate.pillOffInk(ctx));
                canvas.drawPath(gear, paint);
                canvas.drawCircle(cx, cy, r * 0.30f, paint);
                paint.setColor(Color.WHITE);
            }

            if (keepAnimating) postInvalidateOnAnimation();
        }
    }

    private static void cycleSoundMode(Context ctx) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        int cur = am.getRingerMode();
        int next = (cur == AudioManager.RINGER_MODE_NORMAL) ? AudioManager.RINGER_MODE_VIBRATE
                : (cur == AudioManager.RINGER_MODE_VIBRATE) ? AudioManager.RINGER_MODE_SILENT
                : AudioManager.RINGER_MODE_NORMAL;
        try {
            Method internal = AudioManager.class.getMethod("setRingerModeInternal", int.class);
            internal.invoke(am, next);
            return;
        } catch (Throwable ignored) {}
        try { am.setRingerMode(next); } catch (Throwable ignored) {}
    }

    private static void toggleDnd(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        boolean on = nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL;
        int targetZen = on ? 0 : 1;
        try {
            Method setZen = NotificationManager.class.getMethod("setZenMode", int.class, Uri.class, String.class);
            setZen.invoke(nm, targetZen, null, "OneUiGlassVolume");
            return;
        } catch (Throwable ignored) {}
        try {
            nm.setInterruptionFilter(on
                    ? NotificationManager.INTERRUPTION_FILTER_ALL
                    : NotificationManager.INTERRUPTION_FILTER_PRIORITY);
        } catch (Throwable ignored) {}
    }

    private static int dp(Context ctx, float dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    /** Continuous-curvature squircle (superellipse) drawable with Outline support for ViewGlass. */
    private static final class SquircleDrawable extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float cornerRadius;
        private float strokeWidth;
        private int alpha = 255;

        SquircleDrawable() {
            fill.setStyle(Paint.Style.FILL);
            stroke.setStyle(Paint.Style.STROKE);
        }

        void setColor(int color) {
            fill.setColor(color);
            invalidateSelf();
        }

        void setStroke(int widthPx, int color) {
            if (widthPx <= 0) { stroke.setStrokeWidth(0); stroke.setColor(0); invalidateSelf(); return; }
            strokeWidth = widthPx;
            stroke.setStrokeWidth(widthPx);
            stroke.setColor(color);
            invalidateSelf();
        }

        void setCornerRadius(float radiusPx) {
            cornerRadius = radiusPx;
            rebuildPath();
            invalidateSelf();
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            rebuildPath();
        }

        private void rebuildPath() {
            Rect b = getBounds();
            path.reset();
            float w = b.width();
            float h = b.height();
            if (w <= 0f || h <= 0f) return;

            float c = Math.min(cornerRadius * 1.08f, Math.min(w, h) * 0.5f);
            float k = c * 0.45f;
            float l = b.left, t = b.top, r = b.right, bt = b.bottom;

            path.moveTo(l + c, t);
            path.lineTo(r - c, t);
            path.cubicTo(r - k, t, r, t + k, r, t + c);
            path.lineTo(r, bt - c);
            path.cubicTo(r, bt - k, r - k, bt, r - c, bt);
            path.lineTo(l + c, bt);
            path.cubicTo(l + k, bt, l, bt - k, l, bt - c);
            path.lineTo(l, t + c);
            path.cubicTo(l, t + k, l + k, t, l + c, t);
            path.close();
        }

        @Override
        public void draw(Canvas canvas) {
            if (path.isEmpty()) return;
            int prevF = fill.getAlpha();
            fill.setAlpha(Math.round(prevF * (alpha / 255f)));
            canvas.drawPath(path, fill);
            fill.setAlpha(prevF);

            if (strokeWidth > 0f) {
                int prevS = stroke.getAlpha();
                stroke.setAlpha(Math.round(prevS * (alpha / 255f)));
                canvas.drawPath(path, stroke);
                stroke.setAlpha(prevS);
            }
        }

        @Override
        public void getOutline(Outline outline) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float r = Math.min(cornerRadius, Math.min(b.width(), b.height()) * 0.5f);
            outline.setRoundRect(b, r);
        }

        @Override
        public void setAlpha(int alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }

        @Override
        public int getAlpha() {
            return alpha;
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            fill.setColorFilter(colorFilter);
            stroke.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
