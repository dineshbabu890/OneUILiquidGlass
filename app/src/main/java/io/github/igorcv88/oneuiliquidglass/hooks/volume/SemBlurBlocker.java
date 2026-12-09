package io.github.igorcv88.oneuiliquidglass.hooks.volume;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Method;

/**
 * Suppresses Samsung's native SemBlurInfo on the hidden stock volume panel
 * children so stock blur does not bleed behind the custom glass volume UI.
 */
public final class SemBlurBlocker {
    static final int TAG_BLOCK_SEM_BLUR = 0x7f0e0099;
    private static final ThreadLocal<Boolean> inSelfBlur = new ThreadLocal<>();
    private static boolean installed;
    private static Method semSetBlurInfo;

    private SemBlurBlocker() {}

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        try {
            Class<?> blurCls = Class.forName("android.view.SemBlurInfo");
            semSetBlurInfo = View.class.getMethod("semSetBlurInfo", blurCls);
            XposedBridge.hookMethod(semSetBlurInfo, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(inSelfBlur.get())) return;
                    if (!(param.thisObject instanceof View)) return;
                    if (isBlocked((View) param.thisObject)) {
                        param.args[0] = null;
                    }
                }
            });
            L.i("SemBlurBlocker installed");
        } catch (Throwable t) {
            L.w("SemBlurInfo hook unavailable (non-OneUI or unsupported): " + t);
        }
    }

    static void clearAndBlockSemBlur(View v) {
        if (v == null) return;
        v.setTag(TAG_BLOCK_SEM_BLUR, Boolean.TRUE);
        invokeBlurDirect(v, null);
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                clearAndBlockSemBlur(vg.getChildAt(i));
            }
        }
    }

    static void unblockSemBlur(View v) {
        if (v == null) return;
        v.setTag(TAG_BLOCK_SEM_BLUR, Boolean.FALSE);
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                unblockSemBlur(vg.getChildAt(i));
            }
        }
    }

    private static boolean isBlocked(View v) {
        View cur = v;
        for (int depth = 0; depth < 6 && cur != null; depth++) {
            if (Boolean.TRUE.equals(cur.getTag(TAG_BLOCK_SEM_BLUR))) return true;
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
        }
        return false;
    }

    private static void invokeBlurDirect(View v, Object info) {
        if (semSetBlurInfo == null || v == null) return;
        inSelfBlur.set(Boolean.TRUE);
        try {
            semSetBlurInfo.invoke(v, info);
        } catch (Throwable ignored) {
        } finally {
            inSelfBlur.set(Boolean.FALSE);
        }
    }
}
