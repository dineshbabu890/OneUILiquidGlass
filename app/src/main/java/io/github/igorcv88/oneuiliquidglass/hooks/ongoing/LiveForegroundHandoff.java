package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import android.graphics.Color;
import android.os.SystemClock;
import java.util.LinkedHashMap;
import java.util.Map;
import io.github.igorcv88.oneuiliquidglass.hooks.Reflect;

/**
 * Transfers the last valid foreground contrast decision between the collapsed Live Update chip,
 * its intermediate morph capsule ({@code pip_dummy_chip_layout}), and the expanded card, keyed
 * strictly by Live Update notification identity so recycled views never inherit another
 * notification's ink.
 */
public final class LiveForegroundHandoff {
    static final long CARD_HANDOFF_MS = 1500L;
    static final long CHIP_HANDOFF_MS = 5000L;
    private static final int MAX_ENTRIES = 16;

    private static final class Record {
        Boolean cardLight;
        long cardAt;
        Integer chipInk;
        Boolean chipLight;
        long chipAt;
    }

    private final LinkedHashMap<String, Record> entries = new LinkedHashMap<String, Record>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Record> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    /** Stable identity for an OngoingActivityData instance across Samsung object recreations. */
    public static String identityKey(Object data) {
        if (data == null) return null;
        Object notiId = Reflect.read(data, "mNotiID");
        if (notiId instanceof String && !((String) notiId).isEmpty()) return "n:" + notiId;
        Object entry = Reflect.read(data, "mNotificationEntry");
        if (entry != null) {
            Object key = Reflect.read(entry, "mKey");
            if (key instanceof String && !((String) key).isEmpty()) return "e:" + key;
        }
        Object pkg = Reflect.read(data, "mPackageName");
        if (pkg instanceof String && !((String) pkg).isEmpty()) return "p:" + pkg;
        return null;
    }

    /** Dark ink on the status bar means a light backdrop; light ink means a dark backdrop. */
    public static boolean lightBackdropFromInk(int argb) {
        int r = Color.red(argb), g = Color.green(argb), b = Color.blue(argb);
        return (r * 2126 + g * 7152 + b * 722) < 128 * 10000;
    }

    public void recordChip(String key, int ink) {
        if (key == null || (ink >>> 24) == 0) return;
        Record e = entryFor(key);
        e.chipInk = ink;
        e.chipLight = lightBackdropFromInk(ink);
        e.chipAt = SystemClock.uptimeMillis();
    }

    public void recordCard(String key, boolean lightBackdrop) {
        if (key == null) return;
        Record e = entryFor(key);
        e.cardLight = lightBackdrop;
        e.cardAt = SystemClock.uptimeMillis();
    }

    /**
     * Initial backdrop polarity for an expanded card before its first local contrast sample
     * completes. Prefers a recent card decision for the same identity (e.g. across a brief
     * detach/reattach during animation), falling back to the collapsed chip's status bar ink.
     */
    public Boolean seedForCard(String key) {
        if (key == null) return null;
        Record e = entries.get(key);
        if (e == null) return null;
        long now = SystemClock.uptimeMillis();
        if (e.cardLight != null && now - e.cardAt <= CARD_HANDOFF_MS) return e.cardLight;
        if (e.chipLight != null && now - e.chipAt <= CHIP_HANDOFF_MS) return e.chipLight;
        return null;
    }

    /**
     * Ink for Samsung's intermediate {@code pip_dummy_chip_layout} morph capsule. Uses the
     * expanded card's committed polarity when available, otherwise the collapsed chip's exact
     * status bar ink for the same Live Update identity.
     */
    public Integer dummyCapsuleInk(String key) {
        if (key == null) return null;
        Record e = entries.get(key);
        if (e == null) return null;
        long now = SystemClock.uptimeMillis();
        if (e.cardLight != null && now - e.cardAt <= CARD_HANDOFF_MS) {
            return e.cardLight ? 0xff252525 : 0xedffffff;
        }
        if (e.chipInk != null && now - e.chipAt <= CHIP_HANDOFF_MS) return e.chipInk;
        return null;
    }

    public void clear() { entries.clear(); }

    private Record entryFor(String key) {
        Record e = entries.get(key);
        if (e == null) {
            e = new Record();
            entries.put(key, e);
        }
        return e;
    }
}
