package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * PR240 R3: what the previous opening's own measured evidence POSITIVELY endorsed
 * (ShadeInkState#endorsed), usable only over a proven-equivalent scene. Pure.
 *
 * <p>It is not a decision. Every opening decides afresh from the native ink
 * (ShadeInkPolicy#decide); a remembered other ink can only keep that ink while the fresh decision is
 * native and the other is still holdable on this opening's own evidence and scene
 * (ShadeInkPolicy#holdable). It never promotes the other ink, a remembered native ink has no effect,
 * and nothing is remembered from a capture that only failed to prove a change. Conditions: same
 * native polarity and ink configuration, at most {@link #MAX_AGE_MS} old, the backdrop lattice
 * equivalent (ShadeBackdropBaseline.Delta#equivalent, same fixed screen rectangle) and a population
 * of the same size within {@link #POPULATION_SLACK} units (or 20 %). The lattice and count are
 * necessary, not proof that the regions under the text are the same, hence the holdable check on
 * the current evidence. No rule per app.</p>
 */
public final class ShadeInkMemory {
    public static final long MAX_AGE_MS = 10 * 60_000L;
    public static final int POPULATION_SLACK = 1;

    public final ShadeBackdropBaseline lattice;
    public final int units;
    public final boolean light;
    public final String config;
    public final boolean nativeLight;
    public final long at;

    public ShadeInkMemory(ShadeBackdropBaseline lattice, int units, boolean light, String config, boolean nativeLight, long at) {
        this.lattice = lattice; this.units = units; this.light = light; this.config = config == null ? "" : config;
        this.nativeLight = nativeLight; this.at = at;
    }

    /** Whether the memory may be used, and why (for the logs). */
    public record Match(boolean use, String why) { }

    public static Match match(ShadeInkMemory m, ShadeBackdropBaseline lattice, int units, String config,
                              boolean nativeLight, long now) {
        if (m == null) return new Match(false, "none");
        if (m.nativeLight != nativeLight) return new Match(false, "native");
        if (!m.config.equals(config == null ? "" : config)) return new Match(false, "config");
        if (now - m.at > MAX_AGE_MS || now < m.at) return new Match(false, "age");
        int slack = Math.max(POPULATION_SLACK, (int) Math.ceil(m.units * .2f));
        if (units <= 0 || m.units <= 0 || Math.abs(units - m.units) > slack)
            return new Match(false, "population:" + m.units + ">" + units);
        ShadeBackdropBaseline.Delta d = m.lattice == null ? null : m.lattice.delta(lattice);
        if (d == null || !d.equivalent())
            return new Match(false, "backdrop[" + (d == null ? "none" : d.describe()) + "]");
        return new Match(true, (m.light ? "light" : "dark") + " age=" + (now - m.at) + " units=" + m.units + ">" + units
                + " meanAbs=" + String.format(java.util.Locale.ROOT, "%.1f", d.meanAbs()));
    }
}
