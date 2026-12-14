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
import android.inputmethodservice.InputMethodService;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.ImageView;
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
    private static final Set<View> trackedDecors = Collections.newSetFromMap(new WeakHashMap<>());
    private static final WeakHashMap<View, Drawable> blurDrawables = new WeakHashMap<>();
    private static final WeakHashMap<View, Object> blurVris = new WeakHashMap<>();
    private static final WeakHashMap<View, Integer> originalPanelColors = new WeakHashMap<>();

    public static boolean admits(String packageName) {
        return PACKAGE.equals(packageName)
                || GBOARD_SAMSUNG_PACKAGE.equals(packageName)
                || GBOARD_PACKAGE.equals(packageName);
    }

    private static final class Prefs {
        boolean enabled = true;
        boolean followProfile = false;
        int panelColorOverride = 0;
        int panelTint = KeyboardSheet.DEF_PANEL_TINT;
        int keyTint = KeyboardSheet.DEF_KEY_TINT;
        int accentTint = KeyboardSheet.DEF_ACCENT_TINT;
        int blur = KeyboardSheet.DEF_BLUR;
        int reflection = KeyboardSheet.DEF_REFLECTION;
        int rim = KeyboardSheet.DEF_RIM;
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
            try {
                Class<?> imsCls = XposedHelpers.findClass("android.inputmethodservice.InputMethodService", cl);
                XposedBridge.hookAllMethods(imsCls, "onCreateInputView", onService);
                XposedBridge.hookAllMethods(imsCls, "onStartInputView", onService);
                XposedBridge.hookAllMethods(imsCls, "onWindowShown", onService);
            } catch (Throwable t) {
                XposedBridge.log(TAG + "IMS hook err: " + t);
            }
            // HoneyBoard-specific hooks (silently skipped when loaded in Gboard / Gboard Samsung)
            Class<?> hbService = XposedHelpers.findClassIfExists(SERVICE, cl);
            if (hbService != null) {
                try {
                    XposedBridge.hookAllMethods(hbService, "onCreateInputView", onService);
                    XposedBridge.hookAllMethods(hbService, "onStartInputView", onService);
                    XposedBridge.hookAllMethods(hbService, "onWindowShown", onService);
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
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "HoneyBoardLayout hook err: " + t);
                }
            }
            XposedBridge.log(TAG + "hooks installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "install failed: " + t);
        }
    }

    private static Prefs readPrefs(boolean dark) {
        Prefs out = new Prefs();
        try {
            XSharedPreferences prefs = new XSharedPreferences(Config.PACKAGE, Config.PREFS);
            prefs.reload();
            if (prefs.getFile().canRead()) {
                boolean master = prefs.getBoolean(Config.KEY_ENABLED, true);
                boolean gb = isGboard;
                out.enabled = master && prefs.getBoolean(gb ? GboardSheet.KEY_ENABLED : KeyboardSheet.KEY_ENABLED, true);
                out.followProfile = prefs.getBoolean(gb ? GboardSheet.KEY_FOLLOW_PROFILE : KeyboardSheet.KEY_FOLLOW_PROFILE, false);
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
                    out.panelTint = clamp(prefs.getInt(gb ? GboardSheet.KEY_PANEL_TINT : KeyboardSheet.KEY_PANEL_TINT, KeyboardSheet.DEF_PANEL_TINT));
                    out.keyTint = clamp(prefs.getInt(gb ? GboardSheet.KEY_KEY_TINT : KeyboardSheet.KEY_KEY_TINT, KeyboardSheet.DEF_KEY_TINT));
                    out.accentTint = clamp(prefs.getInt(gb ? GboardSheet.KEY_ACCENT_TINT : KeyboardSheet.KEY_ACCENT_TINT, KeyboardSheet.DEF_ACCENT_TINT));
                    out.blur = clamp(prefs.getInt(gb ? GboardSheet.KEY_BLUR : KeyboardSheet.KEY_BLUR, KeyboardSheet.DEF_BLUR));
                    out.reflection = clamp(prefs.getInt(gb ? GboardSheet.KEY_REFLECTION : KeyboardSheet.KEY_REFLECTION, KeyboardSheet.DEF_REFLECTION));
                    out.rim = clamp(prefs.getInt(gb ? GboardSheet.KEY_RIM : KeyboardSheet.KEY_RIM, KeyboardSheet.DEF_RIM));
                }
            }
        } catch (Throwable ignored) {}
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
        if (!p.enabled) return;

        BoardViews bv = new BoardViews();
        findBoard(decor, bv);
        if (bv.board == null) {
            findGboard(decor, bv);
        }
        if (bv.board == null || !bv.board.isShown() || bv.board.getHeight() <= 0) return;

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
            boolean hasToolbar = bv.toolbar != null && bv.toolbar.isShown()
                    && bv.toolbar.getWidth() > 0 && bv.toolbar.getHeight() > 0;
            if (hasToolbar) {
                blurOk |= attachPanel(bv.toolbar, topRadiusPx, true, dark, p);
            }

            if (bv.keyboardHolder != null && bv.keyboardHolder.getWidth() > 0 && bv.keyboardHolder.getHeight() > 0) {
                float holderTopR = hasToolbar ? 0f : topRadiusPx;
                blurOk |= attachPanel(bv.keyboardHolder, holderTopR, !hasToolbar, dark, p);
            } else if (bv.board instanceof ViewGroup) {
                ViewGroup boardGroup = (ViewGroup) bv.board;
                for (int i = 0; i < boardGroup.getChildCount(); i++) {
                    View child = boardGroup.getChildAt(i);
                    if (child == null || !child.isShown() || child.getWidth() <= 0 || child.getHeight() <= 0) continue;
                    if (child == bv.toolbar || containsView(child, bv.toolbar)) continue;
                    float r = hasToolbar ? 0f : topRadiusPx;
                    blurOk |= attachPanel(child, r, !hasToolbar, dark, p);
                    if (child instanceof ViewGroup) {
                        clearOpaqueFullBleedChildren((ViewGroup) child, child.getWidth(), child.getHeight(), 0);
                    }
                }
            }

            if (!(bv.board.getBackground() instanceof ColorDrawable
                    && ((ColorDrawable) bv.board.getBackground()).getAlpha() == 0)) {
                bv.board.setBackground(new ColorDrawable(Color.TRANSPARENT));
            }

            for (View key : bv.keys) {
                attachKey(key, dark, p);
            }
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

    private static void clearOpaqueFullBleedChildren(ViewGroup group, int panelW, int panelH, int depth) {
        if (depth > 3) return;
        for (int i = 0; i < group.getChildCount(); i++) {
            View c = group.getChildAt(i);
            if (c == null || !c.isShown()) continue;
            String cls = c.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            if (cls.contains("keyview") || cls.contains("button") || cls.contains("bubble") || cls.contains("popup")) {
                continue;
            }
            boolean fullBleed = c.getWidth() >= panelW * 0.8f && c.getHeight() >= panelH * 0.5f;
            if (fullBleed) {
                Drawable bg = c.getBackground();
                if (bg != null && !(bg instanceof GlassSlabDrawable)
                        && !(bg instanceof ColorDrawable && ((ColorDrawable) bg).getAlpha() == 0)) {
                    c.setBackground(new ColorDrawable(Color.TRANSPARENT));
                }
            }
            if (c instanceof ViewGroup) {
                clearOpaqueFullBleedChildren((ViewGroup) c, panelW, panelH, depth + 1);
            }
        }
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

            int blurPx = Math.round(p.blur * 1.6f);
            Drawable blur = blurOf(panel, blurPx, topRadiusPx);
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
            try { blur.getClass().getMethod("setBlurRadius", int.class).invoke(blur, blurPx); } catch (Throwable ignored) {}
            try {
                blur.getClass().getMethod("setCornerRadius", float.class, float.class, float.class, float.class)
                        .invoke(blur, topRadiusPx, topRadiusPx, 0f, 0f);
            } catch (Throwable e) {
                try { blur.getClass().getMethod("setCornerRadius", float.class).invoke(blur, topRadiusPx); } catch (Throwable ignored) {}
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

    private static void attachKey(View key, boolean dark, Prefs p) {
        try {
            Drawable bg = key.getBackground();
            if (bg == null) return;
            boolean accent = isAccent(key);
            int pct = accent ? p.accentTint : p.keyTint;
            int alpha = clampByte(Math.round(pct * 2.55f));
            bg.mutate().setAlpha(alpha);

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
