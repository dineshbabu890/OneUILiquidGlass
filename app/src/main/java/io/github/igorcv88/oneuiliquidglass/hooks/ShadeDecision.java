package io.github.igorcv88.oneuiliquidglass.hooks;

import io.github.igorcv88.oneuiliquidglass.glass.Material;
import io.github.igorcv88.oneuiliquidglass.glass.ToneGrid;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;
import java.util.Arrays;
import java.util.Set;

/** Immutable shade optical decision extracted from {@link HeadsUpHooks}. */
final class ShadeDecision {
    final ToneGrid grid;
    final int first, last, config;
    final Set<Integer> participants;
    final float luma, bright;
    final float[] color = new float[3];
    final Material material;

    ShadeDecision(ToneGrid grid, int first, int last, Set<Integer> participants, float luma, Material material) {
        this.grid = grid;
        this.first = first;
        this.last = last;
        this.participants = participants;
        this.luma = luma;
        this.material = material;
        config = Tuning.generation;
        boolean spatial = last > first;
        bright = spatial ? grid.bright(first, last) : grid.wholeBright();
        boolean hasColor = spatial ? grid.color(first, last, color) : grid.wholeColor(color);
        if (!hasColor) Arrays.fill(color, luma);
    }

    boolean sameOptics(ShadeDecision other) {
        return other != null && config == other.config && spatial() == other.spatial()
                && material.veil == other.material.veil && material.swap == other.material.swap
                && material.light == other.material.light && luma == other.luma
                && Float.compare(bright, other.bright) == 0 && Arrays.equals(color, other.color);
    }

    boolean spatial() { return last > first; }
}
