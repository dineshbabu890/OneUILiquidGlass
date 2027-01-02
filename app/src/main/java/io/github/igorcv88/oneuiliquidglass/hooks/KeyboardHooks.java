package io.github.igorcv88.oneuiliquidglass.hooks;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableContainer;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.ImageView;
import android.widget.PopupWindow;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.config.ConfigRepository;
import io.github.igorcv88.oneuiliquidglass.hooks.keyboard.KeyboardGlassKeyDrawable;
import io.github.igorcv88.oneuiliquidglass.hooks.keyboard.KeyboardGlassShader;
import io.github.igorcv88.oneuiliquidglass.hooks.keyboard.KeyboardGlassSpring;
import io.github.igorcv88.oneuiliquidglass.hooks.keyboard.KeyboardSuggestionAnimator;
import io.github.igorcv88.oneuiliquidglass.ui.GboardSheet;
import io.github.igorcv88.oneuiliquidglass.ui.KeyboardSheet;

/**
 * Applies real-time compositor blur (ViewRootImpl.createBackgroundBlurDrawable) + customizable
 * Liquid Glass panel tint, key tint, accent key tint, reflection, and rim to Samsung Keyboard
 * and Gboard / Gboard Samsung.
 */
public final class KeyboardHooks {
    public static final String PACKAGE = "com.samsung.android.honeyboard";
    public static final String GBOARD_SAMSUNG_PACKAGE = "gboardsamsung.com.google.android.inputmethod.latin";
    public static final String GBOARD_PACKAGE = "com.google.android.inputmethod.latin";

    private static final String SERVICE = "com.samsung.android.honeyboard.service.HoneyBoardService";
    private static final String HONEY_BOARD_LAYOUT = "com.samsung.android.honeyboard.keyboard.view.HoneyBoardLayout";
    private static final String TOOLBAR_ENTRY = "beehive_primary_constraint_layout";
    private static final String TAG = "OULG_KB: ";
    private static final float TOP_RADIUS_DP = 24f;

    private static volatile boolean installed;
    private static volatile boolean isGboard;
    private static volatile String lastSummary = "";
    private static volatile String lastHoneyDumpKey = "";
    private static final Set<View> trackedDecors = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<View> preDrawBoards = Collections.newSetFromMap(new WeakHashMap<>());
    private static final WeakHashMap<View, List<WeakReference<View>>> boardStrips = new WeakHashMap<>();
    private static final WeakHashMap<View, Drawable> blurDrawables = new WeakHashMap<>();
    private static final WeakHashMap<View, Object> blurVris = new WeakHashMap<>();
    private static final WeakHashMap<View, Integer> originalPanelColors = new WeakHashMap<>();
    private static final WeakHashMap<View, Drawable> originalKeyBgs = new WeakHashMap<>();
    private static final WeakHashMap<View, Drawable> originalFgs = new WeakHashMap<>();
    private static final SparseArray<View> downKeys = new SparseArray<>();
    private static final long PREFS_TTL_MS = 400L;
    private static volatile XSharedPreferences cachedXPrefs;
    private static volatile Prefs cachedPrefs;
    private static volatile boolean cachedDark;
    private static volatile long cachedPrefsAt;

    public static boolean admits(String packageName) {
        return PACKAGE.equals(packageName)
                || GBOARD_SAMSUNG_PACKAGE.equals(packageName)
                || GBOARD_PACKAGE.equals(packageName);
    }

    private static final class Prefs {
        boolean enabled = true;
        boolean followProfile = false;
        boolean lensEnabled = KeyboardSheet.DEF_LENS_ENABLED;
        boolean jellyEnabled = KeyboardSheet.DEF_JELLY_ENABLED;
        boolean tiltLight = KeyboardSheet.DEF_TILT_LIGHT;
        boolean popupOpacityEnabled = KeyboardSheet.DEF_POPUP_OPACITY_ENABLED;
        int panelColorOverride = 0;
        int panelTint = KeyboardSheet.DEF_PANEL_TINT;
        int keyTint = KeyboardSheet.DEF_KEY_TINT;
        int accentTint = KeyboardSheet.DEF_ACCENT_TINT;
        int blur = KeyboardSheet.DEF_BLUR;
        int reflection = KeyboardSheet.DEF_REFLECTION;
        int rim = KeyboardSheet.DEF_RIM;
        int popupOpacity = KeyboardSheet.DEF_POPUP_OPACITY;
        int thickness = KeyboardSheet.DEF_THICKNESS;
        int depth = KeyboardSheet.DEF_DEPTH;
        int refraction = KeyboardSheet.DEF_REFRACTION;
        int pressSquish = KeyboardSheet.DEF_PRESS_SQUISH;
        int dispersion = KeyboardSheet.DEF_DISPERSION;
        boolean smoothSuggestions = KeyboardSuggestionAnimator.DEF_ENABLED;
        int smoothSuggestionsStyle = KeyboardSuggestionAnimator.DEF_STYLE;
    }

    private static final class BoardViews {
        View board;
        View toolbar;
        View keyboardHolder;
        boolean genericGboard;
        final List<View> keys = new ArrayList<>();
    }

    private KeyboardHooks() {}

    public static void install(ClassLoader cl) { install(cl, PACKAGE); }

    public static void install(ClassLoader cl, String packageName) {
        isGboard = !PACKAGE.equals(packageName);
        synchronized (KeyboardHooks.class) {
            if (installed) return;
            installed = true;
        }
        try {
            XC_MethodHook onService = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof InputMethodService) {
                        onStartInput((InputMethodService) param.thisObject);
                    }
                }
            };
            XC_MethodHook onHidden = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!isGboard && param.thisObject instanceof InputMethodService) {
                        onWindowHidden((InputMethodService) param.thisObject);
                    }
                }
            };
            try {
                Class<?> imsCls = XposedHelpers.findClass("android.inputmethodservice.InputMethodService", cl);
                XposedBridge.hookAllMethods(imsCls, "onCreateInputView", onService);
                XposedBridge.hookAllMethods(imsCls, "onStartInputView", onService);
                XposedBridge.hookAllMethods(imsCls, "onStartCandidatesView", onService);
                XposedBridge.hookAllMethods(imsCls, "setCandidatesView", onService);
                XposedBridge.hookAllMethods(imsCls, "onWindowShown", onService);
                XposedBridge.hookAllMethods(imsCls, "onWindowHidden", onHidden);
            } catch (Throwable t) {
                XposedBridge.log(TAG + "IMS hook err: " + t);
            }
            // HoneyBoard-specific hooks (silently skipped when loaded in Gboard / Gboard Samsung)
            Class<?> hbService = XposedHelpers.findClassIfExists(SERVICE, cl);
            if (hbService != null) {
                try {
                    XposedBridge.hookAllMethods(hbService, "onCreateInputView", onService);
                    XposedBridge.hookAllMethods(hbService, "onStartInputView", onService);
                    XposedBridge.hookAllMethods(hbService, "onStartCandidatesView", onService);
                    XposedBridge.hookAllMethods(hbService, "onWindowShown", onService);
                    XposedBridge.hookAllMethods(hbService, "onWindowHidden", onHidden);
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "HoneyBoardService hook err: " + t);
                }
            }
            Class<?> layoutCls = XposedHelpers.findClassIfExists(HONEY_BOARD_LAYOUT, cl);
            if (layoutCls != null) {
                try {
                    XposedBridge.hookAllMethods(layoutCls, "onAttachedToWindow", new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            View v = (View) param.thisObject;
                            v.post(() -> track(v.getRootView()));
                        }
                    });
                    XposedBridge.hookAllMethods(layoutCls, "onDetachedFromWindow", new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            View v = (View) param.thisObject;
                            KeyboardGlassSpring.cancel(v);
                            KeyboardGlassShader.setTiltLightActive(v, v.getContext(), false);
                        }
                    });
                    XposedBridge.hookAllMethods(layoutCls, "dispatchTouchEvent", new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            if (isGboard || param.args == null || param.args.length == 0
                                    || !(param.args[0] instanceof MotionEvent)) return;
                            onBoardTouch((View) param.thisObject, (MotionEvent) param.args[0]);
                        }
                    });
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "HoneyBoardLayout hook err: " + t);
                }
            }
            if (!isGboard) {
                hookPopupWindows();
            }
            XposedBridge.log(TAG + "hooks installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "install failed: " + t);
        }
    }

    private static void hookPopupWindows() {
        try {
            XC_MethodHook onShow = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (isGboard || !(param.thisObject instanceof PopupWindow)) return;
                    PopupWindow pw = (PopupWindow) param.thisObject;
                    View content = pw.getContentView();
                    if (content == null) return;
                    try { pw.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT)); } catch (Throwable ignored) {}
                    stylePopupView(content);
                }

                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (isGboard || !(param.thisObject instanceof PopupWindow)) return;
                    PopupWindow pw = (PopupWindow) param.thisObject;
                    View content = pw.getContentView();
                    if (content == null) return;
                    clearOpaqueAncestors(content);
                    stylePopupView(content);
                }
            };
            XposedBridge.hookAllMethods(PopupWindow.class, "showAsDropDown", onShow);
            XposedBridge.hookAllMethods(PopupWindow.class, "showAtLocation", onShow);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "PopupWindow hook err: " + t);
        }
    }

    private static Prefs readPrefs(boolean dark) {
        long now = SystemClock.uptimeMillis();
        Prefs existing = cachedPrefs;
        if (existing != null && cachedDark == dark && (now - cachedPrefsAt) < PREFS_TTL_MS) {
            return existing;
        }
        Prefs out = new Prefs();
        try {
            XSharedPreferences prefs = cachedXPrefs;
            if (prefs == null) {
                prefs = new XSharedPreferences(Config.PACKAGE, Config.PREFS);
                cachedXPrefs = prefs;
            }
            prefs.reload();
            if (prefs.getFile().canRead()) {
                boolean master = prefs.getBoolean(Config.KEY_ENABLED, true);
                boolean gb = isGboard;
                out.enabled = master && prefs.getBoolean(gb ? GboardSheet.KEY_ENABLED : KeyboardSheet.KEY_ENABLED, true);
                out.followProfile = prefs.getBoolean(gb ? GboardSheet.KEY_FOLLOW_PROFILE : KeyboardSheet.KEY_FOLLOW_PROFILE, false);
                if (!gb) {
                    out.lensEnabled = prefs.getBoolean(KeyboardSheet.KEY_LENS_ENABLED, KeyboardSheet.DEF_LENS_ENABLED);
                    out.jellyEnabled = prefs.getBoolean(KeyboardSheet.KEY_JELLY_ENABLED, KeyboardSheet.DEF_JELLY_ENABLED);
                    out.tiltLight = prefs.getBoolean(KeyboardSheet.KEY_TILT_LIGHT, KeyboardSheet.DEF_TILT_LIGHT);
                    out.popupOpacityEnabled = prefs.getBoolean(KeyboardSheet.KEY_POPUP_OPACITY_ENABLED, KeyboardSheet.DEF_POPUP_OPACITY_ENABLED);
                    out.popupOpacity = clamp(prefs.getInt(KeyboardSheet.KEY_POPUP_OPACITY, KeyboardSheet.DEF_POPUP_OPACITY));
                    out.thickness = clamp(prefs.getInt(KeyboardSheet.KEY_THICKNESS, KeyboardSheet.DEF_THICKNESS));
                    out.depth = clamp(prefs.getInt(KeyboardSheet.KEY_DEPTH, KeyboardSheet.DEF_DEPTH));
                    out.refraction = clamp(prefs.getInt(KeyboardSheet.KEY_REFRACTION, KeyboardSheet.DEF_REFRACTION));
                    out.pressSquish = clamp(prefs.getInt(KeyboardSheet.KEY_PRESS_SQUISH, KeyboardSheet.DEF_PRESS_SQUISH));
                    out.dispersion = clamp(prefs.getInt(KeyboardSheet.KEY_DISPERSION, KeyboardSheet.DEF_DISPERSION));
                    out.smoothSuggestions = prefs.getBoolean(KeyboardSheet.KEY_SMOOTH_SUGGESTIONS, KeyboardSuggestionAnimator.DEF_ENABLED);
                    out.smoothSuggestionsStyle = KeyboardSuggestionAnimator.normalizeStyle(
                            prefs.getInt(KeyboardSheet.KEY_SMOOTH_SUGGESTIONS_STYLE, KeyboardSuggestionAnimator.DEF_STYLE));
                }
                if (out.followProfile) {
                    int panelArgb = readDesiredRgba(prefs, "panelcolor", dark ? 0x240A0E14 : 0x38F2F5FA);
                    int keyArgb = readDesiredRgba(prefs, dark ? "qs.tiledarkon" : "qs.tilelighton", dark ? 0x5812151A : 0x58FFFFFF);
                    int accArgb = readDesiredRgba(prefs, dark ? "qs.sliderdarkcolor" : "qs.sliderlightcolor", 0x7812151A);
                    out.panelColorOverride = panelArgb;
                    out.panelTint = clamp(Math.round(Color.alpha(panelArgb) * 100f / 255f));
                    out.keyTint = clamp(Math.round(Color.alpha(keyArgb) * 100f / 255f));
                    out.accentTint = clamp(Math.round(Color.alpha(accArgb) * 100f / 255f));

                    float blurCap = readDesiredFloat(prefs, "panelblurcap", -1f);
                    float blurVal = blurCap > 0f ? blurCap : readDesiredFloat(prefs, "blur", 8f) * 2f;
                    out.blur = clamp(Math.round(blurVal));

                    float glint = readDesiredFloat(prefs, "qs.glint", readDesiredFloat(prefs, "shadeglint", 0.08f));
                    out.reflection = clamp(Math.round(glint * 150f));

                    float rim = readDesiredFloat(prefs, dark ? "qs.darkrim" : "qs.lightrim", 0.26f);
                    out.rim = clamp(Math.round(rim * 100f));
                } else {
                    out.panelTint = clamp(prefs.getInt(gb ? GboardSheet.KEY_PANEL_TINT : KeyboardSheet.KEY_PANEL_TINT,
                            gb ? GboardSheet.DEF_PANEL_TINT : KeyboardSheet.DEF_PANEL_TINT));
                    out.keyTint = clampRange(prefs.getInt(gb ? GboardSheet.KEY_KEY_TINT : KeyboardSheet.KEY_KEY_TINT,
                            gb ? GboardSheet.DEF_KEY_TINT : KeyboardSheet.DEF_KEY_TINT), gb ? 0 : KeyboardSheet.MIN_BODY_TINT, 100);
                    out.accentTint = clamp(prefs.getInt(gb ? GboardSheet.KEY_ACCENT_TINT : KeyboardSheet.KEY_ACCENT_TINT,
                            gb ? GboardSheet.DEF_ACCENT_TINT : KeyboardSheet.DEF_ACCENT_TINT));
                    out.blur = clamp(prefs.getInt(gb ? GboardSheet.KEY_BLUR : KeyboardSheet.KEY_BLUR,
                            gb ? GboardSheet.DEF_BLUR : KeyboardSheet.DEF_BLUR));
                    out.reflection = clamp(prefs.getInt(gb ? GboardSheet.KEY_REFLECTION : KeyboardSheet.KEY_REFLECTION,
                            gb ? GboardSheet.DEF_REFLECTION : KeyboardSheet.DEF_REFLECTION));
                    out.rim = clampRange(prefs.getInt(gb ? GboardSheet.KEY_RIM : KeyboardSheet.KEY_RIM,
                            gb ? GboardSheet.DEF_RIM : KeyboardSheet.DEF_RIM), gb ? 0 : KeyboardSheet.MIN_EDGE_GLARE, 100);
                }
            }
        } catch (Throwable ignored) {}
        cachedPrefs = out;
        cachedDark = dark;
        cachedPrefsAt = now;
        return out;
    }

    private static float readDesiredFloat(XSharedPreferences prefs, String key, float def) {
        try {
            String raw = prefs.getString(ConfigRepository.PREFIX + key, null);
            if (raw != null && !raw.trim().isEmpty()) return Float.parseFloat(raw.trim());
        } catch (Throwable ignored) {}
        return def;
    }

    private static int readDesiredRgba(XSharedPreferences prefs, String key, int defArgb) {
        try {
            String raw = prefs.getString(ConfigRepository.PREFIX + key, null);
            if (raw == null) return defArgb;
            String s = raw.trim();
            if (s.startsWith("#")) s = s.substring(1);
            if (s.length() == 8) {
                int r = Integer.parseInt(s.substring(0, 2), 16);
                int g = Integer.parseInt(s.substring(2, 4), 16);
                int b = Integer.parseInt(s.substring(4, 6), 16);
                int a = Integer.parseInt(s.substring(6, 8), 16);
                return Color.argb(a, r, g, b);
            }
        } catch (Throwable ignored) {}
        return defArgb;
    }

    private static int clamp(int v) { return Math.max(0, Math.min(100, v)); }
    private static int clampRange(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }

    private static void onWindowHidden(InputMethodService ims) {
        if (ims == null) return;
        try {
            downKeys.clear();
            Dialog d = ims.getWindow();
            View decor = d != null && d.getWindow() != null ? d.getWindow().getDecorView() : null;
            KeyboardGlassSpring.cancel(decor);
            KeyboardGlassShader.setTiltLightActive(decor, decor != null ? decor.getContext() : ims, false);
        } catch (Throwable ignored) {}
    }

    private static final WeakHashMap<View, Runnable> pendingStripRefresh = new WeakHashMap<>();

    private static void scheduleSuggestionRefresh(View board, boolean dark, Prefs p) {
        if (isGboard || !p.enabled || board == null) return;
        Runnable prev = pendingStripRefresh.get(board);
        if (prev != null) board.removeCallbacks(prev);
        Runnable task = () -> {
            if (!board.isAttachedToWindow() || !board.isShown()) return;
            try {
                boolean nowDark = (board.getResources().getConfiguration().uiMode
                        & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
                Prefs nowP = readPrefs(nowDark);
                if (!nowP.enabled) return;
                List<WeakReference<View>> strips = boardStrips.get(board);
                if (strips != null && !strips.isEmpty()) {
                    for (int i = 0; i < strips.size(); i++) {
                        View s = strips.get(i).get();
                        if (s != null && s.isShown()) {
                            makeTransparent(s);
                            styleToolbarAndSuggestions(s, nowDark, nowP);
                        }
                    }
                } else if (board instanceof ViewGroup) {
                    float dp = board.getResources().getDisplayMetrics().density;
                    List<View> found = new ArrayList<>();
                    collectAndStyleHoneyStrips((ViewGroup) board, board, board.getWidth(),
                            board.getHeight(), dp, nowDark, nowP, found, 0);
                    if (!found.isEmpty()) updateBoardStrips(board, found);
                }
            } catch (Throwable ignored) {}
        };
        pendingStripRefresh.put(board, task);
        board.postDelayed(task, 120L);
    }

    private static void onBoardTouch(View board, MotionEvent ev) {
        if (board == null || ev == null || !board.isShown()) return;
        try {
            boolean dark = (board.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            Prefs p = readPrefs(dark);
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
                scheduleSuggestionRefresh(board, dark, p);
            }
            if (!p.enabled || !p.jellyEnabled) {
                if (downKeys.size() > 0) {
                    downKeys.clear();
                    KeyboardGlassSpring.cancel(board);
                }
                return;
            }
            float dispFactor = p.dispersion / 100f;
            float refractionFactor = KeyboardGlassShader.refractionFactor(p.refraction);
            float squishFactor = KeyboardGlassShader.squishFactor(p.pressSquish);
            int[] rootLoc = new int[2];
            board.getLocationOnScreen(rootLoc);
            float rawDeltaX = ev.getRawX() - ev.getX();
            float rawDeltaY = ev.getRawY() - ev.getY();
            int idx = ev.getActionIndex();
            int id = ev.getPointerId(idx);

            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                float rx = (ev.getX(idx) + rawDeltaX) - rootLoc[0];
                float ry = (ev.getY(idx) + rawDeltaY) - rootLoc[1];
                View k = findHoneyKeyAt(board, rx, ry);
                if (action == MotionEvent.ACTION_DOWN) {
                    for (int i = 0; i < downKeys.size(); i++) {
                        View old = downKeys.valueAt(i);
                        if (old != null && old != k) KeyboardGlassSpring.up(old);
                    }
                    downKeys.clear();
                }
                View prev = downKeys.get(id);
                if (prev != null && prev != k) KeyboardGlassSpring.up(prev);
                downKeys.put(id, k);
                if (k != null) {
                    KeyboardGlassSpring.down(board, k, rx, ry, p.lensEnabled,
                            dispFactor, refractionFactor, squishFactor);
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
                View k = downKeys.get(id);
                downKeys.remove(id);
                if (k != null) KeyboardGlassSpring.up(k);
            } else if (action == MotionEvent.ACTION_MOVE) {
                for (int i = 0; i < ev.getPointerCount(); i++) {
                    View k = downKeys.get(ev.getPointerId(i));
                    if (k != null) {
                        float rx = (ev.getX(i) + rawDeltaX) - rootLoc[0];
                        float ry = (ev.getY(i) + rawDeltaY) - rootLoc[1];
                        KeyboardGlassSpring.move(board, k, rx, ry, p.lensEnabled,
                                dispFactor, refractionFactor, squishFactor);
                    }
                }
            } else if (action == MotionEvent.ACTION_CANCEL) {
                for (int i = 0; i < downKeys.size(); i++) {
                    View k = downKeys.valueAt(i);
                    if (k != null) KeyboardGlassSpring.up(k);
                }
                downKeys.clear();
            }
        } catch (Throwable ignored) {}
    }

    private static View findHoneyKeyAt(View v, float rx, float ry) {
        if (v == null || !v.isShown() || v.getWidth() <= 0 || v.getHeight() <= 0) return null;
        if (rx < v.getLeft() || rx > v.getRight() || ry < v.getTop() || ry > v.getBottom()) return null;
        String cls = v.getClass().getName();
        if (cls.endsWith("HoneyTeaKeyView")) return v;
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            float cx = rx - v.getLeft() + v.getScrollX();
            float cy = ry - v.getTop() + v.getScrollY();
            for (int i = vg.getChildCount() - 1; i >= 0; i--) {
                View found = findHoneyKeyAt(vg.getChildAt(i), cx, cy);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void stylePopupView(View content) {
        if (content == null) return;
        try {
            boolean dark = (content.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            Prefs p = readPrefs(dark);
            if (!p.enabled) return;
            float density = content.getResources().getDisplayMetrics().density;
            float radius = 16f * density;
            stripInnerFills(content, 0);
            stripKeyForeground(content);
            Drawable bg = content.getBackground();
            if (bg instanceof KeyboardGlassKeyDrawable) {
                KeyboardGlassKeyDrawable kd = (KeyboardGlassKeyDrawable) bg;
                kd.updateConfig(dark, false, p.rim, p.keyTint, p.dispersion, p.thickness, p.depth,
                        p.refraction, p.reflection, false, false);
                kd.setPopupPanelMode(p.popupOpacityEnabled, p.popupOpacity, radius);
            } else {
                KeyboardGlassKeyDrawable kd = new KeyboardGlassKeyDrawable(content, dark, false,
                        p.rim, p.keyTint, p.dispersion, p.thickness, p.depth,
                        p.refraction, p.reflection, false, false);
                kd.setPopupPanelMode(p.popupOpacityEnabled, p.popupOpacity, radius);
                content.setBackground(kd);
            }
            if (content.getBackgroundTintList() != null) {
                content.setBackgroundTintList(null);
            }
        } catch (Throwable ignored) {}
    }

    private static void onStartInput(InputMethodService ims) {
        if (ims == null) return;
        try {
            Dialog d = ims.getWindow();
            if (d == null || d.getWindow() == null) return;
            Window w = d.getWindow();
            w.setFormat(PixelFormat.TRANSLUCENT);
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            try { w.setNavigationBarColor(Color.TRANSPARENT); } catch (Throwable ignored) {}
            View decor = w.getDecorView();
            if (decor == null) return;
            decor.post(() -> track(decor));
        } catch (Throwable t) {
            XposedBridge.log(TAG + "onStartInput failed: " + t);
        }
    }

    private static void track(View decor) {
        if (decor == null) return;
        if (trackedDecors.add(decor)) {
            decor.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                @Override public void onGlobalLayout() {
                    scan(decor);
                }
            });
        }
        scan(decor);
    }

    private static void scan(View decor) {
        if (decor == null || !decor.isAttachedToWindow() || decor.getWidth() <= 0) return;
        boolean dark = (decor.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        Prefs p = readPrefs(dark);
        if (!p.enabled) {
            if (!isGboard) {
                KeyboardGlassShader.setTiltLightActive(decor, decor.getContext(), false);
                KeyboardGlassSpring.cancel(decor);
                restoreSamsungKeys();
            }
            return;
        }

        BoardViews bv = new BoardViews();
        findBoard(decor, bv);
        if (bv.board == null) {
            findGboard(decor, bv);
        }
        if (bv.board == null || !bv.board.isShown() || bv.board.getHeight() <= 0) return;

        if (!bv.genericGboard) {
            KeyboardGlassShader.setTiltLightActive(bv.board, bv.board.getContext(), p.tiltLight);
        }

        clearOpaqueAncestors(bv.board);

        float topRadiusPx = TOP_RADIUS_DP * bv.board.getResources().getDisplayMetrics().density;
        boolean blurOk = false;

        if (bv.genericGboard) {
            blurOk = attachPanel(bv.board, topRadiusPx, true, dark, p);
            if (bv.board instanceof ViewGroup) {
                clearGboardOpaqueChildren((ViewGroup) bv.board, bv.board.getWidth(), bv.board.getHeight(), bv.keys, 0);
            }
            for (View key : bv.keys) {
                attachGboardKey(key, dark, p);
            }
        } else {
            List<View> detectedStrips = new ArrayList<>();
            float dp = bv.board.getResources().getDisplayMetrics().density;

            // Check siblings/containers ABOVE HoneyBoardLayout (e.g. candidatesArea / toolbar wrapper).
            List<View> externalStrips = findExternalSuggestionStrips(decor, bv.board, dp);
            boolean hasExternalStrip = !externalStrips.isEmpty();

            // Single seamless glass slab behind the whole board (if an external strip sits above it,
            // give that strip the rounded top corners and keep the board flush underneath).
            blurOk = attachPanel(bv.board, hasExternalStrip ? 0f : topRadiusPx, !hasExternalStrip, dark, p);

            for (View ext : externalStrips) {
                makeTransparent(ext);
                attachPanel(ext, topRadiusPx, true, dark, p);
                styleToolbarAndSuggestions(ext, dark, p);
                detectedStrips.add(ext);
            }

            if (bv.toolbar != null && bv.toolbar.isShown()
                    && bv.toolbar.getWidth() > 0 && bv.toolbar.getHeight() > 0) {
                makeTransparent(bv.toolbar);
                styleToolbarAndSuggestions(bv.toolbar, dark, p);
                detectedStrips.add(bv.toolbar);
            }

            if (bv.keyboardHolder != null && bv.keyboardHolder.getWidth() > 0 && bv.keyboardHolder.getHeight() > 0) {
                makeTransparent(bv.keyboardHolder);
                if (bv.keyboardHolder instanceof ViewGroup) {
                    clearOpaqueFullBleedChildren((ViewGroup) bv.keyboardHolder,
                            bv.keyboardHolder.getWidth(), bv.keyboardHolder.getHeight(), dp, 0);
                }
            }

            // Recursively locate & clear any suggestion/toolbar/candidate bars inside HoneyBoardLayout
            // by BOTH class/resource name AND top-band geometry.
            if (bv.board instanceof ViewGroup) {
                collectAndStyleHoneyStrips((ViewGroup) bv.board, bv.board, bv.board.getWidth(),
                        bv.board.getHeight(), dp, dark, p, detectedStrips, 0);
            }

            for (View key : bv.keys) {
                attachKey(key, dark, p);
            }

            updateBoardStrips(bv.board, detectedStrips);
            installPreDrawGuard(bv.board);
            dumpHoneyBoardOnce(decor, bv, externalStrips, dp);
        }

        if (bv.genericGboard && lastSummary.isEmpty() && bv.board instanceof ViewGroup) {
            dumpGboardTop((ViewGroup) bv.board, bv.board.getHeight(), 0);
        }
        String summary = "scan mode=" + (bv.genericGboard ? "gboard" : "honeyboard")
                + " follow=" + p.followProfile
                + " keys=" + bv.keys.size() + " blurOk=" + blurOk
                + " pTint=" + p.panelTint + " blur=" + p.blur + " rim=" + p.rim + " refl=" + p.reflection;
        if (!summary.equals(lastSummary)) {
            lastSummary = summary;
            XposedBridge.log(TAG + summary);
        }
    }

    private static void dumpGboardTop(ViewGroup g, int boardH, int depth) {
        if (depth > 9) return;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c == null || !c.isShown() || c.getWidth() <= 0 || c.getHeight() <= 0) continue;
            int[] loc = new int[2];
            c.getLocationOnScreen(loc);
            Drawable bg = c.getBackground();
            String bgName = bg == null ? "null" : bg.getClass().getSimpleName();
            String entry = entryName(c);
            if (c.getTop() < boardH * 0.35f || entry.contains("header") || entry.contains("access") || entry.contains("toolbar")) {
                XposedBridge.log(TAG + "d=" + depth + " " + c.getClass().getSimpleName()
                        + " id=" + entry + " " + c.getWidth() + "x" + c.getHeight()
                        + " bg=" + bgName + (c.getBackgroundTintList() != null ? "+tint" : ""));
            }
            if (c instanceof ViewGroup) dumpGboardTop((ViewGroup) c, boardH, depth + 1);
        }
    }

    private static void findGboard(View decor, BoardViews out) {
        View inputArea = decor.findViewById(android.R.id.inputArea);
        if (inputArea == null || !inputArea.isShown() || inputArea.getWidth() <= 0 || inputArea.getHeight() <= 0) {
            return;
        }
        int decorH = decor.getHeight();
        int decorW = decor.getWidth();
        int maxBoardH = Math.round(decorH * 0.65f);
        int minBoardH = Math.round(decor.getResources().getDisplayMetrics().density * 140f);
        int minBoardW = Math.round(decorW * 0.45f);

        // Find the outermost non-fullscreen visible keyboard container inside inputArea.
        // Never attach glass to inputArea or any MATCH_PARENT fullscreen wrapper, or it will
        // cover the app above the keyboard.
        View candidate = findGboardPanel(inputArea, minBoardW, minBoardH, maxBoardH, 0);
        if (candidate == null) return;
        out.board = candidate;
        out.genericGboard = true;
    }

    private static View findGboardPanel(View v, int minW, int minH, int maxH, int depth) {
        if (v == null || !v.isShown() || depth > 8) return null;
        int w = v.getWidth(), h = v.getHeight();
        if (w < minW || h <= 0) return null;

        // If this view is a realistic keyboard panel (not fullscreen) and contains keys or
        // keyboard sub-views, use it directly as the glass panel.
        if (h >= minH && h <= maxH && v instanceof ViewGroup) {
            String entry = entryName(v).toLowerCase(Locale.ROOT);
            if (entry.contains("keyboard_holder") || entry.contains("keyboard_area")
                    || entry.contains("keyboard_ui") || entry.contains("host")
                    || hasDescendantKeys((ViewGroup) v, 0)) {
                return v;
            }
        }

        // Otherwise (e.g. fullscreen MATCH_PARENT wrapper), descend into its children.
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            View best = null;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View found = findGboardPanel(vg.getChildAt(i), minW, minH, maxH, depth + 1);
                if (found != null) {
                    if (best == null || found.getHeight() > best.getHeight()) {
                        best = found;
                    }
                }
            }
            return best;
        }
        return null;
    }

    private static boolean hasDescendantKeys(ViewGroup g, int depth) {
        if (depth > 7) return false;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c == null || !c.isShown()) continue;
            String cls = c.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            String entry = entryName(c).toLowerCase(Locale.ROOT);
            if (cls.contains("softkeyview") || cls.contains("keyview")
                    || cls.contains("softkeyboardview") || entry.startsWith("key_pos_")
                    || entry.contains("keyboard_body")) {
                return true;
            }
            if (c instanceof ViewGroup && hasDescendantKeys((ViewGroup) c, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    private static void clearGboardOpaqueChildren(ViewGroup group, int boardW, int boardH, List<View> keys, int depth) {
        if (depth > 14) return;
        for (int i = 0; i < group.getChildCount(); i++) {
            View c = group.getChildAt(i);
            if (c == null || !c.isShown() || c.getWidth() <= 0 || c.getHeight() <= 0) continue;
            String cls = c.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            String entry = entryName(c).toLowerCase(Locale.ROOT);

            if (cls.contains("popup") || cls.contains("bubble") || cls.contains("preview")
                    || entry.contains("popup") || entry.contains("tooltip")) {
                continue;
            }
            boolean namedKey = cls.contains("softkeyview") || cls.contains("keyview") || entry.startsWith("key_pos_");
            boolean keySized = c.getWidth() >= boardW * 0.035f && c.getWidth() <= boardW * 0.56f
                    && c.getHeight() >= boardH * 0.035f && c.getHeight() <= boardH * 0.24f;
            boolean fullWide = c.getWidth() >= boardW * 0.72f;
            boolean tallPanel = c.getHeight() >= boardH * 0.14f;
            boolean bgLikeName = entry.contains("background") || entry.contains("keyboard_holder")
                    || entry.contains("keyboard_area") || entry.contains("header")
                    || entry.contains("body") || entry.contains("host") || entry.contains("frame");

            if (c instanceof ImageView) {
                if ((fullWide && c.getHeight() >= boardH * 0.55f) || (fullWide && entry.contains("background"))) {
                    if (c.getAlpha() > 0.01f) c.setAlpha(0f);
                    continue;
                }
                if (keySized) {
                    Drawable bg = c.getBackground();
                    if (bg != null && !(bg instanceof GlassSlabDrawable)
                            && !(bg instanceof ColorDrawable && ((ColorDrawable) bg).getAlpha() == 0)) {
                        keys.add(c);
                    } else if (entry.contains("background") || entry.contains("bg")
                            || entry.contains("pill") || entry.contains("circle")) {
                        keys.add(c);
                    }
                }
                continue;
            }
            if (namedKey) {
                keys.add(c);
                collectKeyBgChildren(c, keys, 0);
                continue;
            }
            if (keySized) {
                Drawable bg = c.getBackground();
                if (bg != null && !(bg instanceof GlassSlabDrawable)
                        && !(bg instanceof ColorDrawable && ((ColorDrawable) bg).getAlpha() == 0)) {
                    keys.add(c);
                }
            }

            if ((fullWide && tallPanel) || (fullWide && bgLikeName)) {
                Drawable bg = c.getBackground();
                if (bg != null && !(bg instanceof GlassSlabDrawable)
                        && !(bg instanceof ColorDrawable && ((ColorDrawable) bg).getAlpha() == 0)) {
                    c.setBackground(new ColorDrawable(Color.TRANSPARENT));
                }
            }

            if (c instanceof ViewGroup) {
                clearGboardOpaqueChildren((ViewGroup) c, boardW, boardH, keys, depth + 1);
            }
        }
    }

    private static boolean containsView(View parent, View target) {
        if (parent == null || target == null) return false;
        if (parent == target) return true;
        if (parent instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) parent;
            for (int i = 0; i < vg.getChildCount(); i++) {
                if (containsView(vg.getChildAt(i), target)) return true;
            }
        }
        return false;
    }

    private static void clearOpaqueFullBleedChildren(ViewGroup group, int panelW, int panelH, float dp, int depth) {
        if (depth > 5) return;
        for (int i = 0; i < group.getChildCount(); i++) {
            View c = group.getChildAt(i);
            if (c == null || !c.isShown()) continue;
            String cls = c.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            if (cls.contains("keyview") || cls.contains("button") || cls.contains("bubble") || cls.contains("popup")) {
                continue;
            }
            boolean wideBand = c.getWidth() >= panelW * 0.65f
                    && (c.getHeight() >= Math.round(16f * dp) || c.getHeight() <= Math.round(4f * dp));
            if (wideBand) {
                makeTransparent(c);
            }
            if (c instanceof ViewGroup) {
                clearOpaqueFullBleedChildren((ViewGroup) c, panelW, panelH, dp, depth + 1);
            }
        }
    }

    private static boolean isStripName(View v) {
        String entry = entryName(v).toLowerCase(Locale.ROOT);
        String cls = v.getClass().getName().toLowerCase(Locale.ROOT);
        return entry.contains("toolbar") || entry.contains("beehive")
                || entry.contains("candidate") || entry.contains("suggestion")
                || entry.contains("prediction") || entry.contains("header")
                || entry.contains("nudge") || entry.contains("inline")
                || entry.contains("quick_option") || entry.contains("strip")
                || cls.contains("candidate") || cls.contains("suggestion")
                || cls.contains("toolbar") || cls.contains("beehive")
                || cls.contains("smartcandidate") || cls.contains("textboard");
    }

    private static boolean hasHoneyKeyDescendant(View v, int depth) {
        if (v == null || depth > 6) return false;
        if (v.getClass().getName().endsWith("HoneyTeaKeyView")) return true;
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                if (hasHoneyKeyDescendant(vg.getChildAt(i), depth + 1)) return true;
            }
        }
        return false;
    }

    /** Finds suggestion/toolbar strips placed OUTSIDE/ABOVE HoneyBoardLayout (e.g. candidatesArea siblings). */
    private static List<View> findExternalSuggestionStrips(View decor, View board, float dp) {
        List<View> found = new ArrayList<>();
        if (decor == null || board == null) return found;
        int[] boardLoc = new int[2];
        board.getLocationOnScreen(boardLoc);
        int boardTop = boardLoc[1];
        int boardW = board.getWidth();
        int minH = Math.round(24f * dp);
        int maxH = Math.round(120f * dp);

        // 1. Direct Android candidatesArea container if visible.
        View candArea = decor.findViewById(android.R.id.candidatesArea);
        if (candArea != null && candArea.isShown() && candArea.getHeight() >= minH
                && candArea != board && !containsView(candArea, board)) {
            found.add(candArea);
        }

        // 2. Any sibling/uncle immediately above HoneyBoardLayout matching width & strip height.
        ViewParent p = board.getParent();
        int hops = 0;
        while (p instanceof ViewGroup && hops++ < 4) {
            ViewGroup pg = (ViewGroup) p;
            for (int i = 0; i < pg.getChildCount(); i++) {
                View sib = pg.getChildAt(i);
                if (sib == null || !sib.isShown() || sib == board || containsView(sib, board)) continue;
                int w = sib.getWidth(), h = sib.getHeight();
                if (w < boardW * 0.65f || h < minH || h > maxH) continue;
                int[] loc = new int[2];
                sib.getLocationOnScreen(loc);
                int bottom = loc[1] + h;
                if (bottom >= boardTop - Math.round(12f * dp) && bottom <= boardTop + Math.round(20f * dp)) {
                    if (!found.contains(sib) && !hasHoneyKeyDescendant(sib, 0)) {
                        found.add(sib);
                    }
                }
            }
            p = pg.getParent();
        }
        return found;
    }

    /** Recursively finds and styles toolbar/suggestion strips inside HoneyBoardLayout by name or top-band geometry. */
    private static void collectAndStyleHoneyStrips(
            ViewGroup group, View board, int boardW, int boardH, float dp,
            boolean dark, Prefs p, List<View> outStrips, int depth) {
        if (depth > 6) return;
        int[] boardLoc = new int[2];
        board.getLocationOnScreen(boardLoc);
        int boardTop = boardLoc[1];
        int topBandMaxY = boardTop + Math.round(boardH * 0.34f);
        int minStripH = Math.round(24f * dp);
        int maxStripH = Math.round(110f * dp);

        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null || !child.isShown() || child.getWidth() <= 0 || child.getHeight() <= 0) continue;
            if (child.getClass().getName().endsWith("HoneyTeaKeyView")) continue;

            int w = child.getWidth(), h = child.getHeight();
            int[] loc = new int[2];
            child.getLocationOnScreen(loc);
            boolean inTopBand = loc[1] < topBandMaxY && (loc[1] + h) <= topBandMaxY + Math.round(16f * dp);
            boolean wide = w >= boardW * 0.65f;
            boolean stripHeight = h >= minStripH && h <= maxStripH;
            boolean hasKeys = hasHoneyKeyDescendant(child, 0);

            if (wide && !hasKeys && (isStripName(child) || (inTopBand && stripHeight))) {
                makeTransparent(child);
                styleToolbarAndSuggestions(child, dark, p);
                outStrips.add(child);
                continue;
            }
            if (wide) {
                makeTransparent(child);
            }
            if (child instanceof ViewGroup) {
                collectAndStyleHoneyStrips((ViewGroup) child, board, boardW, boardH, dp, dark, p, outStrips, depth + 1);
            }
        }
    }

    private static void updateBoardStrips(View board, List<View> strips) {
        List<WeakReference<View>> refs = new ArrayList<>(strips.size());
        for (View s : strips) refs.add(new WeakReference<>(s));
        boardStrips.put(board, refs);
    }

    /** Ultra-lightweight pre-draw guard so Samsung cannot flash a black slab/strip for 1 frame on keypress. */
    private static void installPreDrawGuard(View board) {
        if (!preDrawBoards.add(board)) return;
        board.getViewTreeObserver().addOnPreDrawListener(() -> {
            if (!board.isAttachedToWindow() || !board.isShown()) return true;
            try {
                Drawable bg = board.getBackground();
                if (bg != null && !(bg instanceof GlassSlabDrawable)) {
                    Prefs p = cachedPrefs;
                    if (p != null && p.enabled) {
                        float topRadiusPx = TOP_RADIUS_DP * board.getResources().getDisplayMetrics().density;
                        attachPanel(board, topRadiusPx, true, cachedDark, p);
                    }
                }
                List<WeakReference<View>> strips = boardStrips.get(board);
                if (strips != null) {
                    for (int i = 0; i < strips.size(); i++) {
                        View s = strips.get(i).get();
                        if (s == null || !s.isShown()) continue;
                        Drawable sbg = s.getBackground();
                        if (sbg != null && !(sbg instanceof GlassSlabDrawable)
                                && !(sbg instanceof KeyboardGlassKeyDrawable)
                                && !(sbg instanceof ColorDrawable && ((ColorDrawable) sbg).getAlpha() == 0)) {
                            s.setBackground(new ColorDrawable(Color.TRANSPARENT));
                        }
                        if (s.getBackgroundTintList() != null) s.setBackgroundTintList(null);
                    }
                }
            } catch (Throwable ignored) {}
            return true;
        });
    }

    private static void dumpHoneyBoardOnce(View decor, BoardViews bv, List<View> extStrips, float dp) {
        String key = bv.board.getWidth() + "x" + bv.board.getHeight()
                + ":tb=" + (bv.toolbar != null ? entryName(bv.toolbar) : "null")
                + ":ext=" + extStrips.size() + ":keys=" + bv.keys.size();
        if (key.equals(lastHoneyDumpKey)) return;
        lastHoneyDumpKey = key;
        int[] logged = { 0 };
        XposedBridge.log(TAG + "hb dump " + key);
        int[] boardLoc = new int[2];
        bv.board.getLocationOnScreen(boardLoc);
        int topBandMaxY = boardLoc[1] + Math.round(bv.board.getHeight() * 0.36f);
        ViewParent p = bv.board.getParent();
        if (p instanceof ViewGroup) {
            ViewGroup pg = (ViewGroup) p;
            for (int i = 0; i < pg.getChildCount() && logged[0] < 16; i++) {
                logHbView("sib", pg.getChildAt(i), dp, logged);
            }
        }
        if (bv.board instanceof ViewGroup) {
            dumpHbTop((ViewGroup) bv.board, topBandMaxY, dp, 0, logged);
        }
    }

    private static void dumpHbTop(ViewGroup g, int maxY, float dp, int depth, int[] logged) {
        if (depth > 6 || logged[0] >= 55) return;
        for (int i = 0; i < g.getChildCount() && logged[0] < 55; i++) {
            View c = g.getChildAt(i);
            if (c == null || !c.isShown() || c.getWidth() <= 0 || c.getHeight() <= 0) continue;
            if (c.getClass().getName().endsWith("HoneyTeaKeyView")) continue;
            int[] loc = new int[2];
            c.getLocationOnScreen(loc);
            if (loc[1] < maxY) {
                logHbView("d" + depth, c, dp, logged);
                if (c instanceof ViewGroup) dumpHbTop((ViewGroup) c, maxY, dp, depth + 1, logged);
            }
        }
    }

    private static void logHbView(String prefix, View v, float dp, int[] logged) {
        if (v == null || logged[0] >= 55) return;
        logged[0]++;
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        Drawable bg = v.getBackground();
        String bgInfo = bg == null ? "null" : bg.getClass().getSimpleName();
        if (bg instanceof ColorDrawable) bgInfo += "#" + Integer.toHexString(((ColorDrawable) bg).getColor());
        String fgInfo = v.getForeground() == null ? "" : " fg=" + v.getForeground().getClass().getSimpleName();
        String extra = v instanceof TextView ? " txtLen=" + ((TextView) v).length() : "";
        XposedBridge.log(TAG + "hb " + prefix + " " + v.getClass().getSimpleName()
                + " id=" + entryName(v) + " " + v.getWidth() + "x" + v.getHeight()
                + "@" + loc[0] + "," + loc[1] + " bg=" + bgInfo + fgInfo + extra);
    }

    private static void findBoard(View view, BoardViews out) {
        if (view == null) return;
        if (HONEY_BOARD_LAYOUT.equals(view.getClass().getName())) {
            if (view.getWidth() > 0 && view.getHeight() > 0) {
                out.board = view;
                collectBoardChildren(view, out);
                return;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                findBoard(vg.getChildAt(i), out);
                if (out.board != null) return;
            }
        }
    }

    private static void collectBoardChildren(View view, BoardViews out) {
        if (view == null) return;
        String cls = view.getClass().getName();
        String entry = entryName(view);
        if (TOOLBAR_ENTRY.equals(entry) && view.getWidth() > 0 && view.getHeight() > 0) {
            out.toolbar = view;
        } else if (cls.endsWith("HoneyTeaKeyboardViewHolder") && view.getWidth() > 0 && view.getHeight() > 0) {
            out.keyboardHolder = view;
        } else if (cls.endsWith("HoneyTeaKeyView") && view.getWidth() > 0 && view.getHeight() > 0) {
            out.keys.add(view);
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                collectBoardChildren(vg.getChildAt(i), out);
            }
        }
    }

    private static String entryName(View v) {
        int id = v.getId();
        if (id == View.NO_ID) return "";
        try { return v.getResources().getResourceEntryName(id); } catch (Throwable ignored) { return ""; }
    }

    private static void clearOpaqueAncestors(View view) {
        ViewParent p = view.getParent();
        int depth = 0;
        while (p instanceof View && depth++ < 8) {
            View v = (View) p;
            Drawable bg = v.getBackground();
            if (bg != null && !(bg instanceof ColorDrawable && ((ColorDrawable) bg).getAlpha() == 0)) {
                v.setBackground(new ColorDrawable(Color.TRANSPARENT));
            }
            p = v.getParent();
        }
    }

    private static boolean attachPanel(View panel, float topRadiusPx, boolean drawTopRim, boolean dark, Prefs p) {
        try {
            Drawable currentBg = panel.getBackground();
            if (!(currentBg instanceof GlassSlabDrawable)) {
                int baseColor = extractColor(panel, dark ? 0xFF141820 : 0xFFF2F5FA);
                originalPanelColors.put(panel, baseColor);
            }
            int baseColor = originalPanelColors.containsKey(panel)
                    ? originalPanelColors.get(panel)
                    : (dark ? 0xFF141820 : 0xFFF2F5FA);

            int blurPx = isGboard
                    ? Math.round(p.blur * 1.6f)
                    : KeyboardGlassShader.blurRadiusPx(p.blur, panel.getResources().getDisplayMetrics().density);
            Drawable blur = blurPx > 0 ? blurOf(panel, blurPx, topRadiusPx) : null;
            int tintColor;
            if (p.followProfile && p.panelColorOverride != 0) {
                tintColor = p.panelColorOverride;
            } else {
                int tintAlpha = Math.round(p.panelTint * 2.2f);
                tintColor = (baseColor & 0x00FFFFFF) | (clampByte(tintAlpha) << 24);
            }

            if (currentBg instanceof GlassSlabDrawable) {
                ((GlassSlabDrawable) currentBg).update(blur, tintColor, topRadiusPx, drawTopRim, dark, p.reflection, p.rim);
            } else {
                panel.setBackground(new GlassSlabDrawable(blur, tintColor, topRadiusPx, drawTopRim, dark, p.reflection, p.rim));
            }
            return blur != null;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "attachPanel failed: " + t);
            return false;
        }
    }

    private static Drawable blurOf(View view, int blurPx, float topRadiusPx) {
        Object vri = null;
        try {
            Method getVri = View.class.getMethod("getViewRootImpl");
            vri = getVri.invoke(view);
        } catch (Throwable ignored) {}

        Drawable blur = blurDrawables.get(view);
        if (blur == null || (vri != null && blurVris.get(view) != vri)) {
            if (vri != null) {
                try {
                    Method create = vri.getClass().getMethod("createBackgroundBlurDrawable");
                    Object created = create.invoke(vri);
                    if (created instanceof Drawable) {
                        blur = (Drawable) created;
                        blurDrawables.put(view, blur);
                        blurVris.put(view, vri);
                    }
                } catch (Throwable ignored) {}
            }
        }
        if (blur != null) {
            float r = io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass.unifiedBlurRadius(topRadiusPx);
            try { blur.getClass().getMethod("setBlurRadius", int.class).invoke(blur, blurPx); } catch (Throwable ignored) {}
            try {
                blur.getClass().getMethod("setCornerRadius", float.class, float.class, float.class, float.class)
                        .invoke(blur, r, r, 0f, 0f);
            } catch (Throwable e) {
                try { blur.getClass().getMethod("setCornerRadius", float.class).invoke(blur, r); } catch (Throwable ignored) {}
            }
        }
        return blur;
    }

    private static void collectKeyBgChildren(View v, List<View> keys, int depth) {
        if (!(v instanceof ViewGroup) || depth > 5) return;
        ViewGroup vg = (ViewGroup) v;
        for (int i = 0; i < vg.getChildCount(); i++) {
            View c = vg.getChildAt(i);
            if (c == null || !c.isShown()) continue;
            Drawable bg = c.getBackground();
            if (bg != null && !(bg instanceof GlassSlabDrawable)
                    && !(bg instanceof ColorDrawable && ((ColorDrawable) bg).getAlpha() == 0)) {
                keys.add(c);
            }
            collectKeyBgChildren(c, keys, depth + 1);
        }
    }

    private static void attachGboardKey(View key, boolean dark, Prefs p) {
        try {
            boolean accent = isAccent(key);
            int pct = accent ? p.accentTint : p.keyTint;
            int alpha = clampByte(Math.round(pct * 2.55f));

            Drawable bg = key.getBackground();
            if (bg == null && key instanceof ImageView) {
                Drawable src = ((ImageView) key).getDrawable();
                if (src != null) applyDrawableAlpha(src.mutate(), alpha, p.rim == 0);
                return;
            }
            if (bg == null || bg instanceof GlassSlabDrawable) return;
            applyDrawableAlpha(bg.mutate(), alpha, p.rim == 0);

            ColorStateList tint = key.getBackgroundTintList();
            if (tint != null) {
                int def = tint.getDefaultColor();
                if (Color.alpha(def) > alpha) {
                    key.setBackgroundTintList(tint.withAlpha(alpha));
                }
            }

            if (p.reflection > 0 || p.rim > 0) {
                float kr = 8f * key.getResources().getDisplayMetrics().density;
                if (bg instanceof GradientDrawable) {
                    float gr = ((GradientDrawable) bg).getCornerRadius();
                    if (gr > 0) kr = gr;
                }
                Drawable fg = key.getForeground();
                if (fg instanceof KeyGlassOverlay) {
                    ((KeyGlassOverlay) fg).update(kr, dark, p.reflection, p.rim);
                } else {
                    key.setForeground(new KeyGlassOverlay(kr, dark, p.reflection, p.rim));
                }
            } else if (key.getForeground() instanceof KeyGlassOverlay) {
                key.setForeground(null);
            }
        } catch (Throwable ignored) {}
    }

    private static void applyDrawableAlpha(Drawable d, int alpha, boolean stripBorder) {
        if (d == null) return;
        d.setAlpha(alpha);
        if (stripBorder && d instanceof GradientDrawable) {
            try { ((GradientDrawable) d).setStroke(0, Color.TRANSPARENT); } catch (Throwable ignored) {}
        }
        if (d instanceof LayerDrawable) {
            LayerDrawable ld = (LayerDrawable) d;
            for (int i = 0; i < ld.getNumberOfLayers(); i++) {
                applyDrawableAlpha(ld.getDrawable(i), alpha, stripBorder);
            }
        } else if (d instanceof DrawableWrapper) {
            applyDrawableAlpha(((DrawableWrapper) d).getDrawable(), alpha, stripBorder);
        } else if (d instanceof DrawableContainer) {
            DrawableContainer dc = (DrawableContainer) d;
            applyDrawableAlpha(dc.getCurrent(), alpha, stripBorder);
            Drawable.ConstantState cs = dc.getConstantState();
            if (cs instanceof DrawableContainer.DrawableContainerState) {
                Drawable[] children = ((DrawableContainer.DrawableContainerState) cs).getChildren();
                if (children != null) {
                    for (Drawable child : children) {
                        if (child != null) applyDrawableAlpha(child, alpha, stripBorder);
                    }
                }
            }
        }
    }

    private static void makeTransparent(View v) {
        if (v == null) return;
        try {
            Drawable bg = v.getBackground();
            if (!(bg instanceof GlassSlabDrawable) && !(bg instanceof KeyboardGlassKeyDrawable)) {
                if (bg != null && !(bg instanceof ColorDrawable && ((ColorDrawable) bg).getAlpha() == 0)) {
                    if (!originalKeyBgs.containsKey(v)) originalKeyBgs.put(v, bg);
                    v.setBackground(new ColorDrawable(Color.TRANSPARENT));
                }
                if (v.getBackgroundTintList() != null) {
                    v.setBackgroundTintList(null);
                }
            }
            stripKeyForeground(v);
        } catch (Throwable ignored) {}
    }

    private static void stripInnerFills(View view, int depth) {
        if (!(view instanceof ViewGroup) || depth > 5) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null) continue;
            if (!(child instanceof TextView) && !(child instanceof ImageView)) {
                Drawable bg = child.getBackground();
                if (bg != null && !(bg instanceof GlassSlabDrawable)
                        && !(bg instanceof KeyboardGlassKeyDrawable)
                        && !(bg instanceof ColorDrawable && ((ColorDrawable) bg).getAlpha() == 0)) {
                    if (!originalKeyBgs.containsKey(child)) originalKeyBgs.put(child, bg);
                    child.setBackground(new ColorDrawable(Color.TRANSPARENT));
                }
                if (child.getBackgroundTintList() != null) {
                    child.setBackgroundTintList(null);
                }
                stripKeyForeground(child);
            }
            if (child instanceof ViewGroup && !(child instanceof TextView)) {
                stripInnerFills(child, depth + 1);
            }
        }
    }

    private static void stripKeyForeground(View v) {
        if (v == null) return;
        try {
            Drawable fg = v.getForeground();
            if (fg == null) return;
            if (fg instanceof KeyGlassOverlay || paintsOpaqueShape(fg, 0)) {
                if (!originalFgs.containsKey(v) && !(fg instanceof KeyGlassOverlay)) {
                    originalFgs.put(v, fg);
                }
                v.setForeground(null);
            }
        } catch (Throwable ignored) {}
    }

    private static boolean paintsOpaqueShape(Drawable d, int depth) {
        if (d == null || depth > 5) return false;
        if (d instanceof RippleDrawable || d.getClass().getName().endsWith("FocusRingDrawable")) {
            return false;
        }
        if (d instanceof ColorDrawable) return ((ColorDrawable) d).getAlpha() > 0;
        if (d instanceof GradientDrawable || d instanceof ShapeDrawable) return d.getAlpha() > 0;
        if (d instanceof DrawableWrapper) {
            return paintsOpaqueShape(((DrawableWrapper) d).getDrawable(), depth + 1);
        }
        if (d instanceof LayerDrawable) {
            LayerDrawable ld = (LayerDrawable) d;
            for (int i = 0; i < ld.getNumberOfLayers(); i++) {
                if (paintsOpaqueShape(ld.getDrawable(i), depth + 1)) return true;
            }
            return false;
        }
        if (d instanceof DrawableContainer) {
            Drawable cur = d.getCurrent();
            return cur != d && paintsOpaqueShape(cur, depth + 1);
        }
        return false;
    }

    /**
     * Styles Samsung Keyboard's top toolbar / suggestions strip to match vortexnode/GboardSamsung:
     * clears all opaque strip backgrounds and dividers, wraps visible suggestion words in rounded
     * AGSL liquid-glass capsule pills with optional Smooth Suggestion Animations, and wraps toolbar
     * icon buttons in circular AGSL liquid-glass buttons.
     */
    private static void styleToolbarAndSuggestions(View strip, boolean dark, Prefs p) {
        if (strip == null || !strip.isShown()) return;
        float dp = strip.getResources().getDisplayMetrics().density;
        int[] slotCounter = { 0 };
        walkStrip(strip, dark, p, dp, slotCounter, 0);
    }

    private static void walkStrip(View v, boolean dark, Prefs p, float dp, int[] slotCounter, int depth) {
        if (v == null || !v.isShown() || depth > 8) return;
        int w = v.getWidth(), h = v.getHeight();
        if (w <= 0 || h <= 0) return;

        // Hide thin vertical/horizontal separator hairlines between suggestion words.
        if (w <= Math.round(3f * dp) || h <= Math.round(3f * dp)) {
            if (v.getAlpha() > 0f) v.setAlpha(0f);
            return;
        }

        // Suggestion word TextView directly inside the strip (or wrapped inside a chip ViewGroup).
        if (v instanceof TextView && !(v.getClass().getName().endsWith("HoneyTeaKeyView"))) {
            TextView tv = (TextView) v;
            CharSequence cs = tv.getText();
            String word = cs == null ? "" : cs.toString().trim();
            if (!word.isEmpty() && word.length() <= 40) {
                View chip = resolveSuggestionChip(tv);
                styleSuggestionPill(chip, tv, word, dark, p, slotCounter[0]++);
            }
            return;
        }

        // Icon button (ImageView / ImageButton inside the toolbar/suggestions strip).
        if (v instanceof ImageView) {
            boolean iconSized = w >= Math.round(18f * dp) && h >= Math.round(18f * dp)
                    && w <= Math.round(72f * dp) && h <= Math.round(72f * dp)
                    && Math.max(w, h) <= Math.min(w, h) * 1.65f;
            if (iconSized) {
                View btn = resolveToolbarButton(v);
                styleToolbarCircle(btn, v, dark, p);
            } else if (w >= Math.round(160f * dp)) {
                // Full-width theme backdrop image inside the toolbar strip.
                if (v.getAlpha() > 0f) v.setAlpha(0f);
            }
            return;
        }

        if (v instanceof ViewGroup) {
            // Always clear container backgrounds in the top strip so wallpaper shines seamlessly.
            makeTransparent(v);
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                walkStrip(vg.getChildAt(i), dark, p, dp, slotCounter, depth + 1);
            }
        }
    }

    private static View resolveSuggestionChip(TextView tv) {
        ViewParent parent = tv.getParent();
        if (parent instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) parent;
            if (vg.getChildCount() == 1 && vg.getWidth() > 0 && vg.getWidth() <= tv.getResources().getDisplayMetrics().widthPixels * 0.55f) {
                return vg;
            }
        }
        return tv;
    }

    private static View resolveToolbarButton(View icon) {
        ViewParent parent = icon.getParent();
        if (parent instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) parent;
            float dp = icon.getResources().getDisplayMetrics().density;
            if (vg.getChildCount() == 1 && vg.getWidth() <= Math.round(68f * dp)
                    && vg.getHeight() <= Math.round(68f * dp) && vg.isClickable()) {
                return vg;
            }
        }
        return icon;
    }

    private static void styleSuggestionPill(View chip, TextView tv, String word, boolean dark, Prefs p, int slotIdx) {
        try {
            if (chip != tv) makeTransparent(tv);
            Drawable bg = chip.getBackground();
            KeyboardGlassKeyDrawable kd;
            if (bg instanceof KeyboardGlassKeyDrawable) {
                kd = (KeyboardGlassKeyDrawable) bg;
                kd.updateConfig(dark, false, p.rim, p.keyTint, p.dispersion, p.thickness, p.depth,
                        p.refraction, p.reflection, false, false);
            } else {
                if (bg != null && !originalKeyBgs.containsKey(chip)) originalKeyBgs.put(chip, bg);
                kd = new KeyboardGlassKeyDrawable(chip, dark, false, p.rim, p.keyTint, p.dispersion,
                        p.thickness, p.depth, p.refraction, p.reflection, false, false);
                chip.setBackground(kd);
            }
            kd.reconcileSuggestionPill(tv);
            // Crisp contrast matching GboardSamsung screenshots.
            tv.setTextColor(dark ? 0xFFF3F6FA : 0xFF111827);
            KeyboardGlassShader.trackKey(chip);
            KeyboardSuggestionAnimator.animateIfChanged(chip, word, p.smoothSuggestions,
                    p.smoothSuggestionsStyle, slotIdx);
        } catch (Throwable ignored) {}
    }

    private static void styleToolbarCircle(View btn, View icon, boolean dark, Prefs p) {
        try {
            if (btn != icon) makeTransparent(icon);
            Drawable bg = btn.getBackground();
            KeyboardGlassKeyDrawable kd;
            if (bg instanceof KeyboardGlassKeyDrawable) {
                kd = (KeyboardGlassKeyDrawable) bg;
                kd.updateConfig(dark, false, p.rim, p.keyTint, p.dispersion, p.thickness, p.depth,
                        p.refraction, p.reflection, false, false);
            } else {
                if (bg != null && !originalKeyBgs.containsKey(btn)) originalKeyBgs.put(btn, bg);
                kd = new KeyboardGlassKeyDrawable(btn, dark, false, p.rim, p.keyTint, p.dispersion,
                        p.thickness, p.depth, p.refraction, p.reflection, false, false);
                btn.setBackground(kd);
            }
            kd.setRoundMode(true);
            if (icon instanceof ImageView) {
                ((ImageView) icon).setColorFilter(dark ? 0xFFF3F6FA : 0xFF111827);
            }
            KeyboardGlassShader.trackKey(btn);
        } catch (Throwable ignored) {}
    }

    private static void restoreSamsungKeys() {
        for (java.util.Map.Entry<View, Drawable> entry : new ArrayList<>(originalKeyBgs.entrySet())) {
            View key = entry.getKey();
            if (key == null) continue;
            try {
                Drawable bg = key.getBackground();
                if (bg instanceof KeyboardGlassKeyDrawable) {
                    ((KeyboardGlassKeyDrawable) bg).detach();
                }
                key.setBackground(entry.getValue());
                if (key.getForeground() instanceof KeyGlassOverlay) {
                    key.setForeground(null);
                }
            } catch (Throwable ignored) {}
        }
        originalKeyBgs.clear();
        for (java.util.Map.Entry<View, Drawable> entry : new ArrayList<>(originalFgs.entrySet())) {
            View v = entry.getKey();
            if (v == null) continue;
            try { v.setForeground(entry.getValue()); } catch (Throwable ignored) {}
        }
        originalFgs.clear();
    }

    private static void attachKey(View key, boolean dark, Prefs p) {
        try {
            Drawable bg = key.getBackground();
            boolean accent = isAccent(key);
            // Always strip inner fills and non-ripple shape foregrounds (matching GboardSamsung)
            // so pressed/state drawables inside HoneyTeaKeyView cannot flash black on tap.
            stripInnerFills(key, 0);
            stripKeyForeground(key);
            if (!(bg instanceof KeyboardGlassKeyDrawable)) {
                if (bg != null) originalKeyBgs.put(key, bg);
                KeyboardGlassKeyDrawable kd = new KeyboardGlassKeyDrawable(
                        key,
                        dark,
                        accent,
                        p.rim,
                        p.keyTint,
                        p.dispersion,
                        p.thickness,
                        p.depth,
                        p.refraction,
                        p.reflection,
                        p.lensEnabled,
                        p.jellyEnabled);
                if (bg instanceof GradientDrawable) {
                    float gr = ((GradientDrawable) bg).getCornerRadius();
                    if (gr > 0f) kd.setCornerRadiusOverride(gr);
                }
                key.setBackground(kd);
            } else {
                ((KeyboardGlassKeyDrawable) bg).updateConfig(
                        dark,
                        accent,
                        p.rim,
                        p.keyTint,
                        p.dispersion,
                        p.thickness,
                        p.depth,
                        p.refraction,
                        p.reflection,
                        p.lensEnabled,
                        p.jellyEnabled);
            }
            if (key.getBackgroundTintList() != null) {
                key.setBackgroundTintList(null);
            }
            KeyboardGlassShader.trackKey(key);
        } catch (Throwable ignored) {}
    }

    private static boolean isAccent(View v) {
        int c = extractColor(v, 0);
        if (Color.alpha(c) < 20) return false;
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        return hsv[1] >= 0.28f && hsv[2] >= 0.20f;
    }

    private static int extractColor(View v, int fallback) {
        ColorStateList tint = v.getBackgroundTintList();
        if (tint != null) {
            int c = tint.getColorForState(v.getDrawableState(), tint.getDefaultColor());
            if (Color.alpha(c) > 0) return c;
        }
        Drawable bg = v.getBackground();
        if (bg instanceof ColorDrawable) return ((ColorDrawable) bg).getColor();
        if (bg instanceof GradientDrawable) {
            ColorStateList cs = ((GradientDrawable) bg).getColor();
            if (cs != null) return cs.getColorForState(v.getDrawableState(), cs.getDefaultColor());
        }
        return fallback;
    }

    private static int clampByte(int v) { return Math.max(0, Math.min(255, v)); }

    private static final class GlassSlabDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipPath = new Path();
        private final RectF rect = new RectF();
        private Drawable blur;
        private int tintColor;
        private float topRadius;
        private boolean drawTopRim;
        private boolean dark;
        private int reflectionPct;
        private int rimPct;

        GlassSlabDrawable(Drawable blur, int tintColor, float topRadius, boolean drawTopRim,
                          boolean dark, int reflectionPct, int rimPct) {
            this.blur = blur;
            this.tintColor = tintColor;
            this.topRadius = topRadius;
            this.drawTopRim = drawTopRim;
            this.dark = dark;
            this.reflectionPct = reflectionPct;
            this.rimPct = rimPct;
            fillPaint.setStyle(Paint.Style.FILL);
            sheenPaint.setStyle(Paint.Style.FILL);
            rimPaint.setStyle(Paint.Style.STROKE);
        }

        void update(Drawable blur, int tintColor, float topRadius, boolean drawTopRim,
                    boolean dark, int reflectionPct, int rimPct) {
            if (this.blur == blur && this.tintColor == tintColor && this.topRadius == topRadius
                    && this.drawTopRim == drawTopRim && this.dark == dark
                    && this.reflectionPct == reflectionPct && this.rimPct == rimPct) return;
            this.blur = blur;
            this.tintColor = tintColor;
            this.topRadius = topRadius;
            this.drawTopRim = drawTopRim;
            this.dark = dark;
            this.reflectionPct = reflectionPct;
            this.rimPct = rimPct;
            rebuild(getBounds());
            invalidateSelf();
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            rebuild(bounds);
        }

        private void rebuild(Rect b) {
            if (b.isEmpty()) return;
            rect.set(b);
            clipPath.rewind();
            clipPath.addRoundRect(rect,
                    new float[]{topRadius, topRadius, topRadius, topRadius, 0f, 0f, 0f, 0f},
                    Path.Direction.CW);
            fillPaint.setColor(tintColor);

            float sScale = reflectionPct / 100f;
            int sheenTop = Color.argb(Math.round((dark ? 72 : 110) * sScale), 255, 255, 255);
            int sheenMid = Color.argb(Math.round((dark ? 18 : 30) * sScale), 255, 255, 255);
            sheenPaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{sheenTop, sheenMid, 0x00000000}, new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));

            float rScale = rimPct / 100f;
            rimPaint.setStrokeWidth(Math.max(2f, topRadius * 0.05f));
            int rimTop = Color.argb(Math.round((dark ? 165 : 225) * rScale), 255, 255, 255);
            int rimMid = Color.argb(Math.round((dark ? 40 : 65) * rScale), 255, 255, 255);
            rimPaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{rimTop, rimMid, 0x00FFFFFF}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            if (blur != null) {
                try {
                    blur.setBounds(b);
                    blur.draw(canvas);
                } catch (Throwable ignored) {}
            }
            canvas.drawPath(clipPath, fillPaint);
            if (reflectionPct > 0) canvas.drawPath(clipPath, sheenPaint);
            if (drawTopRim && rimPct > 0) canvas.drawPath(clipPath, rimPaint);
        }

        @Override public void setAlpha(int alpha) { fillPaint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { fillPaint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class KeyGlassOverlay extends Drawable {
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float radius;
        private boolean dark;
        private int reflectionPct;
        private int rimPct;

        KeyGlassOverlay(float radius, boolean dark, int reflectionPct, int rimPct) {
            this.radius = radius;
            this.dark = dark;
            this.reflectionPct = reflectionPct;
            this.rimPct = rimPct;
            sheenPaint.setStyle(Paint.Style.FILL);
            rimPaint.setStyle(Paint.Style.STROKE);
        }

        void update(float radius, boolean dark, int reflectionPct, int rimPct) {
            if (this.radius == radius && this.dark == dark
                    && this.reflectionPct == reflectionPct && this.rimPct == rimPct) return;
            this.radius = radius;
            this.dark = dark;
            this.reflectionPct = reflectionPct;
            this.rimPct = rimPct;
            rebuild(getBounds());
            invalidateSelf();
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            rebuild(bounds);
        }

        private void rebuild(Rect b) {
            if (b.isEmpty()) return;
            rect.set(b.left + 1f, b.top + 1f, b.right - 1f, b.bottom - 1f);
            float sScale = reflectionPct / 100f;
            sheenPaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{Color.argb(Math.round((dark ? 48 : 85) * sScale), 255, 255, 255), 0x00FFFFFF},
                    new float[]{0f, 0.55f}, Shader.TileMode.CLAMP));
            float rScale = rimPct / 100f;
            rimPaint.setStrokeWidth(1.5f);
            rimPaint.setColor(Color.argb(Math.round((dark ? 110 : 170) * rScale), 255, 255, 255));
        }

        @Override public void draw(Canvas canvas) {
            if (rect.isEmpty()) return;
            if (reflectionPct > 0) canvas.drawRoundRect(rect, radius, radius, sheenPaint);
            if (rimPct > 0) canvas.drawRoundRect(rect, radius, radius, rimPaint);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
