package io.github.igorcv88.oneuiliquidglass.hooks.volume;

import android.util.Log;
import de.robv.android.xposed.XposedBridge;
import java.util.HashSet;
import java.util.Set;

final class L {
    static final String TAG = "OneUiVolumeGlass";
    private static final Set<String> once = new HashSet<>();

    private L() {}

    static void i(String msg) {
        Log.i(TAG, msg);
    }

    static void w(String msg) {
        Log.w(TAG, msg);
        XposedBridge.log("OneUiVolumeGlass: " + msg);
    }

    static void e(String msg, Throwable t) {
        Log.e(TAG, msg, t);
        XposedBridge.log("OneUiVolumeGlass: " + msg + ": " + t);
    }

    static void once(String key, String msg, Throwable t) {
        synchronized (once) {
            if (!once.add(key)) return;
        }
        if (t == null) w(msg);
        else e(msg, t);
    }
}
