package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

/**
 * Geometry and colour rules of the Miuix operation sheet (WindowBottomSheet), apart from Android.
 *
 * <p>The sheet differs from the Material dialog in what it draws, not in what it is: its surface is
 * squircleSurface, an opaque drawRect inside a drawWithCache node whose corners are carved
 * afterwards by a DstIn shader (no BackgroundNode, no round rect, no radius in the call); its dim is
 * a full-window rect of its own, not the system's; and it sits flush with the window's bottom.
 */
final class IxSheet {
    private IxSheet() {}

    /** BottomSheetDefaults.cornerRadius and maxWidth (Miuix 0.9.3, 0.9.4); InstallerX overrides neither. */
    static final float CORNER_DP = 28f, MAX_WIDTH_DP = 640f;
    static final float MIN_HEIGHT_DP = 120f;
    /** Luma distance from the sheet's own fill at which a surface on it is a contrasting control. */
    static final float CONTRAST = 0.25f;
    /** Film alphas (0..255) of a card and of a button on the glass, in the ink's colour. */
    static final int CARD_FILM = 0x14, BUTTON_FILM = 0x26;

    /** The sheet's surface: the host's width (or the sheet's maximum), flush with its bottom, not full height. */
    static boolean surface(float x, float y, float w, float h, int hostW, int hostH, float d) {
        if (hostW <= 0 || hostH <= 0 || !(d > 0)) return false;
        return w <= hostW + 1 && w >= Math.min(hostW, MAX_WIDTH_DP * d) - 2
                && Math.abs(x - (hostW - w) / 2f) <= 2
                && h >= MIN_HEIGHT_DP * d && h < hostH - 1 && Math.abs(y + h - hostH) <= 2;
    }

    /** The sheet's own dim: translucent black over the whole host. */
    static boolean scrim(float w, float h, int hostW, int hostH, int argb) {
        return hostW > 0 && hostH > 0 && Math.abs(w - hostW) <= 1 && Math.abs(h - hostH) <= 1
                && (argb & 0xffffff) == 0 && (argb >>> 24) < 224;
    }

    /** The strip that fills the gap under a sheet dragged past its top (OverscrollBackground). */
    static boolean overscroll(float w, float h, float sheetW, float d, int argb, int sheetFill) {
        return Math.abs(w - sheetW) <= 1 && h > 0 && h < MIN_HEIGHT_DP * d && argb == sheetFill;
    }

    /**
     * How far the lens region continues below the sheet. The compositor's lens takes one radius for
     * the four corners; the sheet's bottom is square and lies on the screen's edge, so the region's
     * lower corners, bevel and contour are put past that edge. The rest covers an upward overscroll.
     */
    static int below(float radius, float d) {
        return (int) Math.ceil(radius + 64 * d);
    }

    /**
     * A card or a secondary button (no hue, close to the sheet's own tone): it becomes a film on the
     * glass. An accent or a contrasting fill is a control and stays as the app draws it.
     */
    static boolean neutral(int argb, int sheetFill) {
        if (chroma(argb) > IxInk.CHROMA) return false;
        return Math.abs(luma(argb) - luma(sheetFill)) < CONTRAST;
    }

    /** The film's colour: the plate's ink when decided, else the one that suits the sheet's theme. */
    static int film(int ink, int sheetFill, boolean button) {
        boolean dark = ink == IxInk.DARK_INK || ink != IxInk.LIGHT_INK && luma(sheetFill) >= 0.5f;
        return (button ? BUTTON_FILM : CARD_FILM) << 24 | (dark ? IxInk.DARK_RGB : IxInk.LIGHT_RGB);
    }

    /** An action-shaped clickable of the sheet: its rect, and the nodes from the plate down to it. */
    static final class Action {
        final Object[] path;
        /** The rect of each node of the path; the last is the action's own. */
        final int[][] boxes;
        Action(Object[] path, int[][] boxes) { this.path = path; this.boxes = boxes; }
        int[] rect() { return boxes[boxes.length - 1]; }
    }

    /**
     * Whether two actions belong to contents drawn over each other. A step of the sheet is a crossfade
     * (AnimatedContent), and InstallerX composes the step that leaves with the new one's content: for
     * its duration there are two copies of the action row. Below the node they share, the branches of
     * a crossfade overlap; those of a column or a row never do.
     */
    static boolean alternates(Action a, Action b) {
        int i = 0;
        while (i < a.path.length && i < b.path.length && a.path[i] == b.path[i]) i++;
        if (i == a.path.length || i == b.path.length) return false;
        int[] p = a.boxes[i], q = b.boxes[i];
        return Math.min(p[2], q[2]) - Math.max(p[0], q[0]) > 1 && Math.min(p[3], q[3]) - Math.max(p[1], q[1]) > 1;
    }

    /**
     * The action row of each content of the sheet: the actions with none lower in their own content.
     * The parent's box says nothing here: Miuix pads the row by 24 dp above and below (and by the
     * navigation bar), so it never wraps its buttons as the Material column does.
     */
    static java.util.List<Integer> actionRow(java.util.List<Action> actions) {
        java.util.List<Integer> row = new java.util.ArrayList<>();
        for (int i = 0; i < actions.size(); i++) {
            boolean lowest = true;
            for (Action other : actions)
                lowest &= other.rect()[3] - actions.get(i).rect()[3] <= 1 || alternates(actions.get(i), other);
            if (lowest) row.add(i);
        }
        return row;
    }

    /** Of those, the row of the content on top (the one that stays), which the separators divide. */
    static java.util.List<Integer> topRow(java.util.List<Action> actions) {
        java.util.List<Integer> row = actionRow(actions);
        if (row.isEmpty()) return row;
        Action top = actions.get(row.get(row.size() - 1));
        row.removeIf(i -> alternates(actions.get(i), top));
        return row;
    }

    /** Share of the ink an action's label is drawn with: the Material dialog's (secondary text), and disabled. */
    static final float ACTION_INK = IxInk.SECONDARY_ALPHA, ACTION_DISABLED = 0.38f;

    /**
     * The label of an action whose fill is gone (engraved, as the Material dialog's): the plate's ink,
     * or the sheet theme's while there is no reading, since the native colour was picked for the fill.
     * A label coloured over a neutral fill (Uninstall's red) means something and stays.
     */
    static int actionText(int ink, int sheetFill, int argb, boolean accentFill, boolean enabled) {
        if (ink == IxInk.PENDING) return argb & 0xffffff;
        if (!accentFill && chroma(argb) > IxInk.CHROMA) return argb;
        int a = Math.min(argb >>> 24, Math.round(255 * (enabled ? ACTION_INK : ACTION_DISABLED)));
        return a << 24 | film(ink, sheetFill, true) & 0xffffff;
    }

    /** Label size of the sheet's badges (MiuixBadge), its only coloured text this small. */
    static final float BADGE_SP = 12f;

    /**
     * The label of a badge (Identical, Xposed, signature): the theme's accent has no contrast of its
     * own over whatever the glass lets through, so it takes the plate's ink. The error red of a warning
     * (downgrade, signature mismatch, incompatible SDK) means something and stays.
     */
    static int badgeText(int ink, int argb) {
        if (ink == IxInk.PENDING) return argb & 0xffffff;
        if (ink != IxInk.LIGHT_INK && ink != IxInk.DARK_INK || warning(argb)) return argb;
        return argb & 0xff000000 | (ink == IxInk.DARK_INK ? IxInk.DARK_RGB : IxInk.LIGHT_RGB);
    }

    static boolean warning(int argb) {
        int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255, c = chroma(argb);
        if (c <= IxInk.CHROMA || r < g || r < b) return false;
        float hue = 60f * (g - b) / c; // degrees from red
        return hue >= -10 && hue <= 14;
    }

    static int chroma(int argb) {
        int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
    }

    static float luma(int argb) {
        return (0.2126f * ((argb >> 16) & 255) + 0.7152f * ((argb >> 8) & 255) + 0.0722f * (argb & 255)) / 255f;
    }
}
