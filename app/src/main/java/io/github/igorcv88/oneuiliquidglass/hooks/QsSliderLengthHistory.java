package io.github.igorcv88.oneuiliquidglass.hooks;

import java.util.WeakHashMap;

/** Tracks native bars separately even when Samsung reuses a DrawScope across roles/layouts. */
final class QsSliderLengthHistory {
    private static final int SLOTS = 6;
    private static final class Entry {
        final float[] lengths = new float[] { Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN };
        final float[] tracks = new float[] { Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN };
        final byte[] orientations = new byte[SLOTS]; // 0=unset, 1=horizontal, 2=vertical
    }
    private final WeakHashMap<Object, Entry> values = new WeakHashMap<>();

    /** Returns the previous length for this exact role, or null on the first draw. */
    Float replace(Object scope, String role, float length) {
        return replace(scope, role, length, Float.NaN, false);
    }

    /**
     * Returns the previous length for this exact role only when the track orientation and size
     * are unchanged; layout/orientation transitions re-anchor the baseline without a false drag.
     */
    Float replace(Object scope, String role, float length, float trackLength, boolean vertical) {
        if (scope == null || !Float.isFinite(length)) return null;
        int slot = QsSliderOrigin.BRIGHTNESS.equals(role) ? 0
                : QsSliderOrigin.VOLUME.equals(role) ? 1
                : QsSliderOrigin.BRIGHTNESS_DETAIL.equals(role) ? 2
                : QsSliderOrigin.VOLUME_DETAIL.equals(role) ? 3
                : QsSliderOrigin.DETAIL.equals(role) ? 4 : 5;
        Entry entry = values.get(scope);
        if (entry == null) {
            entry = new Entry();
            values.put(scope, entry);
        }
        float old = entry.lengths[slot];
        float oldTrack = entry.tracks[slot];
        byte oldOrient = entry.orientations[slot];
        byte orient = Float.isFinite(trackLength) ? (byte) (vertical ? 2 : 1) : 0;
        entry.lengths[slot] = length;
        entry.tracks[slot] = trackLength;
        entry.orientations[slot] = orient;
        if (Float.isNaN(old)) return null;
        if (orient != 0 && oldOrient != 0 && (orient != oldOrient || Math.abs(oldTrack - trackLength) > 1f))
            return null;
        return old;
    }
}
