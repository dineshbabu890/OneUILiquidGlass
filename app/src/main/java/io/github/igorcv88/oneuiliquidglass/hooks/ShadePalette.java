package io.github.igorcv88.oneuiliquidglass.hooks;

import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import io.github.igorcv88.oneuiliquidglass.glass.Material;
import io.github.igorcv88.oneuiliquidglass.glass.ShadeTone;
import io.github.igorcv88.oneuiliquidglass.glass.ToneGrid;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;

/** Immutable shade palette snapshot extracted from {@link HeadsUpHooks}. */
final class ShadePalette {
    final int generation;
    final long sampledAt;
    final long configRevision;
    final int tuningGeneration;
    final boolean nativeLightText;
    final float luma;
    /** The whole capture's p90 luma (NaN unknown): a held palette's provisional body weight needs it. */
    final float bright;
    final boolean scene, swap, lightBackdrop;
    // Box once at publication: Supplier/row consumers must not box the same ink per frame.
    final Integer ink;
    final Material material;

    ShadePalette(int generation, ToneGrid grid, boolean scene) {
        this(generation, grid.takenAt, grid.whole(), wholeBright(grid), scene,
                ShadeTone.materialFor(grid.whole(), scene, true));
    }

    static float wholeBright(ToneGrid grid) {
        float b = grid == null ? -1f : grid.wholeBright();
        return b >= 0f ? b : Float.NaN;
    }

    ShadePalette(int generation, long sampledAt, float luma, float bright,
                 boolean scene, Material material) {
        this.generation = generation;
        this.sampledAt = sampledAt;
        this.bright = bright;
        this.configRevision = ConfigClient.revision();
        this.tuningGeneration = Tuning.generation;
        this.nativeLightText = ShadeTone.lightText();
        this.luma = luma;
        this.scene = scene;
        this.material = material;
        this.swap = material.swap;
        // The material already classified the shared scene; no second icon classifier.
        this.lightBackdrop = material.light;
        Tuning t = Tuning.get();
        this.ink = ShelfIconInk.resolve(nativeLightText, swap, lightBackdrop,
                t.notificationIconInkMode, t.notificationIconFixedInk,
                t.notificationIconLightInk, t.notificationIconDarkInk);
    }

    ShadePalette heldFor(int generation) {
        return new ShadePalette(generation, sampledAt, luma, bright, scene, material);
    }
}
