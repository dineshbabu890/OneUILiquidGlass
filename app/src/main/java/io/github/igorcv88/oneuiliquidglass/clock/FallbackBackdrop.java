package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Bitmap;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Engine-independent sources, used while no SystemUI ImageEngine qualifies. The source that fits
 * the active wallpaper provider goes first (Samsung Wallpaper Live: {@link LiveBackdrop}; anything
 * else: {@link ManagerBackdrop}); the other is still tried, and a source counts only when it
 * produced an opaque frame. Identity, size and offsets follow the source that last produced it.
 */
final class FallbackBackdrop implements LockBackdropSource.Engine {
    private final LockBackdropSource.Engine live, manager, capture;
    private final BooleanSupplier liveActive;
    private LockBackdropSource.Engine chosen;

    FallbackBackdrop(LockBackdropSource.Engine live, LockBackdropSource.Engine manager, BooleanSupplier liveActive) {
        this(live, manager, null, liveActive);
    }

    /**
     * {@code capture} (route D, below-SystemUI layer capture) comes after every direct acquisition
     * of the wallpaper: it is provider-independent but costs a capture.
     */
    FallbackBackdrop(LockBackdropSource.Engine live, LockBackdropSource.Engine manager, LockBackdropSource.Engine capture,
            BooleanSupplier liveActive) {
        this.live = live;
        this.manager = manager;
        this.capture = capture;
        this.liveActive = liveActive;
    }

    List<LockBackdropSource.Engine> order() {
        List<LockBackdropSource.Engine> out = new ArrayList<>(3);
        boolean preferLive = liveActive.getAsBoolean();
        out.add(preferLive ? live : manager);
        out.add(preferLive ? manager : live);
        if (capture != null) out.add(capture);
        return out;
    }

    /** The source that produced the current texture, or null. */
    LockBackdropSource.Engine chosen() {
        return chosen;
    }

    private LockBackdropSource.Engine current() {
        if (chosen != null) return chosen;
        return order().get(0);
    }

    @Override public boolean mainLock() { return true; }
    @Override public boolean visible() { return false; }
    @Override public boolean alive() { return true; }
    @Override public boolean preview() { return false; }
    @Override public boolean transforming() { return current().transforming(); }
    @Override public float[] wallpaperOffsets() { return current().wallpaperOffsets(); }

    /** The wallpaper ids (both sources read the same ids) plus which source serves them. */
    @Override public String wallpaperIdentity() {
        return order().get(0).wallpaperIdentity();
    }

    @Override public String stateKey() {
        return order().get(0).stateKey();
    }

    @Override public int[] surfaceSize() {
        return current().surfaceSize();
    }

    /** Preferred source first; a source that fails or draws nothing hands over to the next. */
    @Override public String drawNative(Bitmap target) {
        List<String> failures = new ArrayList<>(2);
        List<LockBackdropSource.Engine> sources = order();
        for (LockBackdropSource.Engine source : sources) {
            if (source != chosen && wrongSize(source, target)) {
                // This source works at another size than the texture was sized for: switch to it
                // without acquiring anything; the size change makes the producer ask again at the
                // right size (one capture, not two).
                if (source instanceof CaptureBackdrop) {
                    chosen = source;
                    return "!fallback:resize";
                }
            }
            target.eraseColor(0);
            String result = source.drawNative(target);
            if (result != null && !result.startsWith("!") && LockBackdropSource.covered(target)) {
                if (chosen != source) {
                    chosen = source;
                    int[] size = source.surfaceSize();
                    // A different surface size than the texture was sized for: the key changes and
                    // the producer renders once more at the right size.
                    if (size == null) return "!fallback:noSize";
                }
                return result;
            }
            failures.add(result == null ? "unknown" : result.startsWith("!") ? result.substring(1) : result + ":empty");
        }
        chosen = null;
        return "!" + String.join(",", failures);
    }

    /** Wake check: the chosen capture source only, at the size in use; {@code chosen} is not changed. */
    @Override public String checkNative(Bitmap target) {
        LockBackdropSource.Engine source = chosen;
        if (!(source instanceof CaptureBackdrop) || wrongSize(source, target)) return "!check:notCapture";
        target.eraseColor(0);
        return source.drawNative(target);
    }

    static boolean wrongSize(LockBackdropSource.Engine source, Bitmap target) {
        int[] size = source.surfaceSize();
        if (size == null) return false;
        android.graphics.Point t = NativeProjection.size(size[0], size[1], LockBackdropSource.TEXTURE_SCALE);
        return t.x != target.getWidth() || t.y != target.getHeight();
    }

    @Override public String copySurface(Bitmap target) {
        return "!fallback:noSurface";
    }

    void forgetIdentity() {
        chosen = null;
        if (live instanceof LiveBackdrop l) l.forgetIdentity();
        if (manager instanceof ManagerBackdrop m) m.forgetIdentity();
        if (capture instanceof CaptureBackdrop c) c.forgetIdentity();
    }
}
