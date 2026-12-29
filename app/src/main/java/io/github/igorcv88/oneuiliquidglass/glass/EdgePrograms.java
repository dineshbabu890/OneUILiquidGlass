package io.github.igorcv88.oneuiliquidglass.glass;

import android.graphics.RuntimeShader;
import android.os.Looper;

/**
 * The two edge programs, compiled once for every card. {@code new RuntimeShader} compiles its source
 * again each time, and a shade opening rebuilds every card's material in one frame: 12 cards took
 * 40 ms there against ~0.05 ms per card once built (device trace, 29/12/2026).
 *
 * <p>Sharing is safe only for an owner that sets every uniform before each draw, as
 * {@link GlassDrawable} does: recording a draw takes an immutable copy of the shader with the uniforms
 * of that moment. All of this belongs to the main thread; another thread gets a program of its own.</p>
 */
final class EdgePrograms {
    private EdgePrograms() {}
    private static RuntimeShader source, hdr;

    static RuntimeShader source() {
        if (!shared()) return new RuntimeShader(LiquidGlassShader.SOURCE);
        if (source == null) source = new RuntimeShader(LiquidGlassShader.SOURCE);
        return source;
    }

    static RuntimeShader hdr() {
        if (!shared()) return new RuntimeShader(LiquidGlassShader.HDR_EDGE_SOURCE);
        if (hdr == null) hdr = new RuntimeShader(LiquidGlassShader.HDR_EDGE_SOURCE);
        return hdr;
    }

    private static boolean shared() { return Looper.myLooper() == Looper.getMainLooper(); }
}
