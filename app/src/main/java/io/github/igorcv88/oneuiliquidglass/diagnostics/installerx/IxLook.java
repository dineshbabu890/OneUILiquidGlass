package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

/**
 * Aesthetic levers of the InstallerX operation dialog only (never the shared package-installer,
 * QS or compositor constants). Each value is the app's own InstallerX setting (InstallerXSheet),
 * read per dialog window from what the process was given ({@link #settings}: LSPosed's preferences,
 * live, or the provider's snapshot at start); a debug property of the same name overrides it on the
 * device without a rebuild.
 *
 * <ul>
 *   <li>{@code ix.dim} ({@code debug.oulg.ix.dim}): the window dim the system draws behind the dialog,
 *   0..1 (0 none, 1 black), default 0.40 (the dialog asks for 0.60); set on windows that already dim,
 *   never added to one that does not. The property also takes {@code native}: the app's value.</li>
 *   <li>{@code ix.tint}: alpha (0..255) of the dialog's own surface colour over the glass, default 32.
 *   Lower lets more of the backdrop through; no white is added.</li>
 *   <li>{@code ix.blur}: the card's own blur in px (0..150, default 16) while the compositor compiled
 *   the dialog lens ({@code debug.oulg.sf.clear} ix:1). The card's backdrop already carries the blur
 *   behind ({@code ix.outblur}), and two blurs compose as sqrt(a^2 + b^2), so the region gets
 *   sqrt(blur^2 - outblur^2): the card shows its own value, not the sum, whenever blur >= outblur.
 *   The region never goes below 10 px (below it RenderEngine crossfades the sharp image and the lens
 *   is not drawn), so the card is at least sqrt(outblur^2 + 100).</li>
 *   <li>{@code ix.outblur}: the system blur behind the dialog in px (0..150, default 0 = none), on
 *   the dim layer: everything outside the card.</li>
 *   <li>{@code debug.oulg.ix.lens} (property only): without the dialog lens, the profile-3 edge
 *   region's strength: empty or {@code high} k = 1.108 where the tag can carry it, {@code base} 0.65.</li>
 * </ul>
 */
final class IxLook {
    static final String DIM = "ix.dim", TINT = "ix.tint", BLUR = "ix.blur";
    static final String LENS = "debug.oulg.ix.lens", CLEAR = "debug.oulg.sf.clear";
    static final float DEFAULT_DIM = 0.40f;
    static final int DEFAULT_TINT = 32, BASE_TINT = 64, DEFAULT_BLUR = 16, MIN_BLUR = 10, MAX_BLUR = 150;
    static final String OUT_BLUR = "ix.outblur";
    /** Profile-3 fractions: 0.875 decodes to k = 0.65, 0.9375 to k = 1.108 (refract.h OULG_STRENGTH). */
    static final float BASE_FRACTION = 0.875f, HIGH_FRACTION = 0.9375f;
    /** The dialog lens carrier (refract.h OULG_FS_IX_*): r fraction 0.75, decoded as profile 4. */
    static final float IX_FRACTION = 0.75f;

    /** The InstallerX settings as this process sees them (key -> saved value, null when unset). */
    static volatile java.util.function.Function<String, String> settings = k -> null;
    /** Where {@link #settings} comes from (lsposed-prefs, provider, none), for IX_LOOK_SOURCE. */
    static volatile String source = "none";
    /** Re-reads the settings before each dialog (the provider snapshot); null when they are live. */
    static volatile Runnable refresh;

    /** NaN: keep the app's dim. */
    final float dim;
    final int tint, blur;
    /** The system blur behind the dialog (px, 0 = none). */
    final int outBlur;
    final boolean highLens;
    /** The running compositor compiled the dialog lens (sf.clear ix:1). */
    final boolean ix;

    IxLook(float dim, int tint, int blur, int outBlur, boolean highLens, boolean ix) {
        this.dim = dim; this.tint = tint; this.blur = blur; this.outBlur = outBlur; this.highLens = highLens; this.ix = ix;
    }

    IxLook(float dim, int tint, int blur, boolean highLens, boolean ix) { this(dim, tint, blur, 0, highLens, ix); }

    IxLook(float dim, int tint, boolean highLens) { this(dim, tint, DEFAULT_BLUR, highLens, false); }

    static IxLook read() {
        Runnable r = refresh;
        if (r != null) {
            try { r.run(); } catch (RuntimeException e) { IxLog.line("IX_LOOK_SOURCE", "refresh=failed " + e.getClass().getSimpleName()); }
        }
        String d = number("ix.dim"), t = number("ix.tint"), b = number("ix.blur"), o = number("ix.outblur");
        IxLook look = new IxLook(dim(d), tint(t), blur(b), outBlur(o), highLens(IxGate.read(LENS)), compiled(IxGate.read(CLEAR)));
        // Metadata only: where the values came from, what was read (null = unset) and what is applied.
        IxLog.line("IX_LOOK_SOURCE", "source=" + source + " refresh=" + (r != null ? 1 : 0)
                + " raw=" + d + "," + t + "," + b + "," + o + " look=" + look);
        return look;
    }

    /** The debug property when set, else the app's setting, else null (the default). */
    static String number(String key) {
        String prop = IxGate.read("debug.oulg." + key);
        if (prop != null && !prop.isEmpty()) return prop;
        try {
            java.util.function.Function<String, String> s = settings;
            return s == null ? null : s.apply(key);
        } catch (RuntimeException e) {
            return null;
        }
    }

    static boolean compiled(String clear) {
        if (clear == null) return false;
        for (String token : clear.split(",")) if (token.trim().equals("ix:1")) return true;
        return false;
    }

    static float dim(String v) {
        if (v == null || v.isEmpty()) return DEFAULT_DIM;
        if ("native".equals(v)) return Float.NaN;
        try {
            float f = Float.parseFloat(v);
            return f >= 0f && f <= 1f ? f : DEFAULT_DIM;
        } catch (NumberFormatException e) { return DEFAULT_DIM; }
    }

    static int tint(String v) {
        if (v == null || v.isEmpty()) return DEFAULT_TINT;
        try {
            int i = Integer.parseInt(v);
            return i >= 0 && i <= 255 ? i : DEFAULT_TINT;
        } catch (NumberFormatException e) { return DEFAULT_TINT; }
    }

    /** The card's blur: default 16, 0..150. */
    static int blur(String v) {
        if (v == null || v.isEmpty()) return DEFAULT_BLUR;
        try {
            int i = Math.round(Float.parseFloat(v));
            return Math.max(0, Math.min(MAX_BLUR, i));
        } catch (NumberFormatException e) { return DEFAULT_BLUR; }
    }

    /** The blur behind the dialog: default 0 (none), 0..150. */
    static int outBlur(String v) {
        if (v == null || v.isEmpty()) return 0;
        try {
            return Math.max(0, Math.min(MAX_BLUR, Math.round(Float.parseFloat(v))));
        } catch (NumberFormatException e) { return 0; }
    }

    /**
     * The region radius that gives the card `card` px of blur over a backdrop already blurred by
     * `out` px: sqrt(card^2 - out^2) (Gaussian blurs compose in quadrature), 0 when out already
     * exceeds it; with the lens at least {@link #MIN_BLUR}.
     */
    static int cardRegion(int card, int out, boolean lens) {
        double r = Math.sqrt(Math.max(0.0, (double) card * card - (double) out * out));
        int i = (int) Math.round(r);
        return lens ? Math.max(MIN_BLUR, i) : i;
    }

    /**
     * The card region over the outer blur: the region samples the backdrop before the outer blur
     * (one snapshot per layer), so it carries both, sqrt(card^2 + out^2), within the blur limit;
     * with the lens at least {@link #MIN_BLUR}.
     */
    static int cardOver(int card, int out) {
        int i = (int) Math.round(Math.hypot(card, out));
        return Math.max(MIN_BLUR, Math.min(MAX_BLUR, i));
    }

    static boolean highLens(String v) { return !"base".equals(v); }

    /**
     * The dialog lens tag: floor(r) - 1 + 0.75. The compositor reads radius + 0.5 in fp16, exact on a
     * 1/16 grid below 128 (x.25 there), so the radius must stay below 127.25; -1 otherwise (no tag)
     * and above 40 px (the decoders' size test).
     */
    static float ixTag(float radius) {
        if (!(radius >= 43f)) return -1f;
        float tag = (float) Math.floor(radius) - 1f + IX_FRACTION;
        return tag + 0.5f < 128f ? tag : -1f;
    }
    /**
     * The edge region's corner radius: floor(r) - 1 + fraction. The compositor reads it as fp16
     * (radius + 0.5); 0.9375 (+0.5 = .4375) needs the 1/16 step, i.e. a value below 128, so larger
     * radii keep 0.875. -1 where no tag can be read at all (as QuickSettingsGlass.edgeTag).
     */
    static float edgeTag(float radius, boolean high) {
        if (!(radius >= 43f && radius < 256f)) return -1f;
        float base = (float) Math.floor(radius) - 1f;
        return base + (high && base + HIGH_FRACTION + 0.5f < 128f ? HIGH_FRACTION : BASE_FRACTION);
    }

    /** Lens strength the compositor decodes from a profile-3 fraction. */
    static float strength(float fraction) {
        return 0.1f + 1.1f * Math.max(0f, Math.min(1f, (fraction - 0.80f) / 0.15f));
    }

    /** The dim to apply (lower or higher, 0..1), or NaN when the window keeps its own (no dim, equal, or native). */
    static float target(float current, boolean dimBehind, float wanted) {
        if (!dimBehind || Float.isNaN(wanted) || current == wanted) return Float.NaN;
        return wanted;
    }

    @Override public String toString() {
        return "dim=" + (Float.isNaN(dim) ? "native" : IxFormat.f(dim)) + " tint=" + tint + " blur=" + blur
                + " outblur=" + outBlur + " region=" + cardRegion(blur, outBlur, ix)
                + " lens=" + (ix ? "ix" : highLens ? "high" : "base");
    }
}
