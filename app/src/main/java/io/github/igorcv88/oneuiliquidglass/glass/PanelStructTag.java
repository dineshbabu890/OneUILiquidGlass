package io.github.igorcv88.oneuiliquidglass.glass;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * PR 235 R5: the shade panel's tag for the compositor's structure operator (sfhook/struct.h).
 *
 * <p>The panel's blur is the shade window's {@code SemBlurInfo}; its draw is otherwise an untagged
 * rectangle that the compositor cannot single out. With the operator compiled (sf.clear st:1) and
 * {@code shadestructpanel} on, the info's background corner radius is set to {@link #RADIUS}
 * (44.25 px, fraction 0.25: outside every profile band) while the unlocked notification shade is
 * open with Quick Settings collapsed; struct.h recognises exactly that radius on a whole-pixel rect
 * with no profile tag. Whenever the gate closes, the native corner radius is put back. Nothing else of
 * the info changes.
 *
 * <p>The corner's storage is not a public ABI. It is found by building infos through the firmware's
 * own builder with sentinel corners and looking for what holds them ({@link #discover},
 * {@link #discoverFour}). R5 device run (gens 9-12): no PANEL_STRUCT at all with st:1 compiled, i.e.
 * the first discovery yielded nothing and was cached for the process. The R4 rule accepted exactly one
 * float field or one uniform float[]; a builder whose single-radius setter fills four corner fields
 * was rejected as ambiguous. Now:
 * <ul>
 * <li>four-corner setter (distinct sentinels per corner): each corner mapped to the one float field
 *   or the one float[] holding it; </li>
 * <li>single-radius setter: one float field, a uniform float[], or every float field it wrote (the
 *   setter's own fan-out, written back as it wrote it); </li>
 * <li>both present: they must name the same storage, otherwise nothing is tagged.</li>
 * </ul>
 */
public final class PanelStructTag {
    /** struct.h OULG_STRUCT_PANEL_R (Shade) and OULG_STRUCT_QS_R (Quick Settings, optics 30). */
    public static final float RADIUS = 44.25f;
    public static final float QS_RADIUS = 46.25f;
    /** Technical kill-switch for QS structural suppression equivalence (default on; 0 disables). */
    public static final String QS_STRUCT_PROP = "debug.oulg.qsstructpanel";
    /** Distinct structural-suppression owner for the shared global r=50 panel blur. */
    public enum Owner { NONE, SHADE, QS }

    public static boolean qsStructEnabled() {
        try {
            Class<?> props = Class.forName("android.os.SystemProperties");
            String v = (String) props.getMethod("get", String.class, String.class)
                    .invoke(null, QS_STRUCT_PROP, "");
            return !"0".equals(v);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return true;
        }
    }
    /** An unlikely corner radius, used only to find the storage the single-radius setter writes. */
    public static final float SENTINEL = 37.375f;
    /** Distinct unlikely corners for the four-corner setter, in its argument order. */
    public static final float[] SENTINELS4 = {37.375f, 38.625f, 39.875f, 41.125f};
    /** Quick Settings counts as open above this expansion (either source). */
    static final float QS_CLOSED = 0.001f;

    /** Where the background corner radius lives: one or more float fields, or one float[] field. */
    public static final class Slot {
        public final Field[] fields;
        public final Field array;
        Slot(Field[] fields, Field array) { this.fields = fields; this.array = array; }
        public boolean isArray() { return array != null; }
        boolean same(Slot o) {
            if (o == null) return false;
            if (isArray() || o.isArray()) return array != null && array.equals(o.array);
            return new java.util.HashSet<>(Arrays.asList(fields)).equals(new java.util.HashSet<>(Arrays.asList(o.fields)));
        }
        @Override public String toString() {
            if (isArray()) return array.getName() + "[]";
            StringBuilder s = new StringBuilder();
            for (Field f : fields) s.append(s.length() == 0 ? "" : "+").append(f.getName());
            return s.toString();
        }
    }

    private static List<Field> instanceFields(Class<?> c) {
        List<Field> out = new ArrayList<>();
        for (; c != null && c != Object.class; c = c.getSuperclass())
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try { f.setAccessible(true); out.add(f); } catch (RuntimeException e) { /* inaccessible: not a candidate */ }
            }
        return out;
    }

    /**
     * Single-radius probe: {@code built} carries corner {@code sentinel}. The one float[] whose every
     * element is the sentinel, or every float field equal to it. Null if none, or if both an array and
     * float fields hold it.
     */
    public static Slot discover(Object built, float sentinel) {
        if (built == null) return null;
        List<Field> scalars = new ArrayList<>();
        Field array = null;
        for (Field f : instanceFields(built.getClass())) {
            try {
                if (f.getType() == float.class) {
                    if (f.getFloat(built) == sentinel) scalars.add(f);
                } else if (f.getType() == float[].class) {
                    float[] v = (float[]) f.get(built);
                    boolean hit = v != null && v.length > 0;
                    for (int i = 0; hit && i < v.length; i++) hit = v[i] == sentinel;
                    if (!hit) continue;
                    if (array != null) return null;
                    array = f;
                }
            } catch (ReflectiveOperationException | RuntimeException e) { /* not this one */ }
        }
        if (array != null) return scalars.isEmpty() ? new Slot(new Field[0], array) : null;
        return scalars.isEmpty() || scalars.size() > 4 ? null : new Slot(scalars.toArray(new Field[0]), null);
    }

    /**
     * Four-corner probe: {@code built} carries the distinct {@code sentinels}. The one float[] holding all
     * four, or four float fields each holding exactly one of them. Null otherwise.
     */
    public static Slot discoverFour(Object built, float[] sentinels) {
        if (built == null || sentinels == null || sentinels.length != 4) return null;
        Field[] corner = new Field[4];
        Field array = null;
        for (Field f : instanceFields(built.getClass())) {
            try {
                if (f.getType() == float.class) {
                    float v = f.getFloat(built);
                    for (int i = 0; i < 4; i++) if (v == sentinels[i]) {
                        if (corner[i] != null) return null;
                        corner[i] = f;
                    }
                } else if (f.getType() == float[].class) {
                    float[] v = (float[]) f.get(built);
                    if (v == null) continue;
                    int found = 0;
                    for (float s : sentinels) for (float x : v) if (x == s) { found++; break; }
                    if (found == 0) continue;
                    if (found != 4 || array != null) return null;
                    array = f;
                }
            } catch (ReflectiveOperationException | RuntimeException e) { /* not this one */ }
        }
        int scalars = 0;
        for (Field f : corner) if (f != null) scalars++;
        if (array != null) return scalars == 0 ? new Slot(new Field[0], array) : null;
        return scalars == 4 ? new Slot(corner, null) : null;
    }

    /** The two probes' verdict: the four-corner mapping when both exist and agree, else the one found. */
    public static Slot reconcile(Slot single, Slot four, boolean singleTried, boolean fourTried) {
        if (singleTried && fourTried && single != null && four != null) return single.same(four) ? four : null;
        return four != null ? four : single;
    }

    /**
     * The resolver's retry budget: a failed discovery may be tried again at most once per shade opening
     * and at most {@code max} times per process, never per frame; a success is kept (the caller stops
     * asking). R4 cached its first failure for the life of SystemUI.
     */
    public static final class Attempts {
        private final int max;
        private int used, lastOpening = Integer.MIN_VALUE;
        public Attempts(int max) { this.max = max; }
        /** Whether a discovery may run now, in shade opening {@code opening}; counts it if so. */
        public boolean take(int opening) {
            if (used >= max || opening == lastOpening) return false;
            used++;
            lastOpening = opening;
            return true;
        }
        public int used() { return used; }
        public int max() { return max; }
    }

    /** Float, float[] and int fields of an info (bounded), for the ABI log: what the firmware really holds. */
    public static String dump(Object o) {
        if (o == null) return "null";
        StringBuilder s = new StringBuilder(o.getClass().getName()).append('{');
        int n = 0;
        for (Field f : instanceFields(o.getClass())) {
            Class<?> t = f.getType();
            if (t != float.class && t != float[].class && t != int.class && t != boolean.class) continue;
            if (n++ > 0) s.append(',');
            try {
                Object v = t == float[].class ? Arrays.toString((float[]) f.get(o)) : String.valueOf(f.get(o));
                s.append(f.getName()).append('=').append(v);
            } catch (ReflectiveOperationException | RuntimeException e) { s.append(f.getName()).append("=?"); }
            if (s.length() > 900) { s.append(",…"); break; }
        }
        return s.append('}').toString();
    }

    /** The Quick Settings panel as the gate sees it (R5c; see {@link #qs}). */
    public enum Qs { UNKNOWN, HIDDEN, COLLAPSED, OPEN }
    /** Below these the panel's root is not on screen: ancestor alpha, visible share of its area. */
    public static final float QS_VISIBLE_ALPHA = 0.01f, QS_VISIBLE_SHARE = 0.02f;

    /**
     * The Quick Settings panel from its own root (QuickSettingsEdgeLight.surface: {host known, attached
     * and shown, ancestor alpha, visible share, expansion}). R5b's device run: the compose adapter's
     * expansion read 1.0 through whole notification-shade sessions with no Quick Settings grid on screen
     * (it follows the shade window), so it says how far an on-screen panel is expanded, not whether the
     * panel is on screen. Hidden: not attached / not shown / transparent / off screen. Unknown: no root
     * seen yet, or on screen with an unreadable expansion. Never OPEN or COLLAPSED from a guess.
     */
    public static Qs qs(float[] surface) {
        if (surface == null || surface.length < 5 || !(surface[0] >= 0.5f)) return Qs.UNKNOWN;
        if (!(surface[1] >= 0.5f) || !(surface[2] > QS_VISIBLE_ALPHA) || !(surface[3] > QS_VISIBLE_SHARE)) return Qs.HIDDEN;
        float e = surface[4];
        if (!(e >= 0f) || Float.isInfinite(e)) return Qs.UNKNOWN;
        return e > QS_CLOSED ? Qs.OPEN : Qs.COLLAPSED;
    }

    /**
     * Whether the panel's blur carries the tag now: the operator compiled and wanted on the panel, the
     * shade's cards refracting (so cards and panel get the same operator), the unlocked shade open, the
     * Quick Settings panel known not to be on screen expanded (hidden, or shown collapsed), and the
     * notification stack not reporting a Quick Settings expansion. Unknown never tags (fails closed).
     */
    public static boolean wanted(boolean compiled, boolean panelSwitch, boolean cardsRefract, boolean unlockedShadeOpen,
                                 Qs qs, float ambientQs) {
        return reason(compiled, panelSwitch, cardsRefract, unlockedShadeOpen, qs, ambientQs) == null;
    }

    /** Why the QS structural gate is closed (null: open). */
    public static String qsReason(boolean qsCompiled, boolean qsSwitch, boolean qsEnabled,
                                  boolean unlockedOpen, Qs qs, float ambientQs) {
        if (!qsCompiled) return "qsNotCompiled";
        if (!qsSwitch) return "qsSwitchOff";
        if (!qsEnabled) return "qsDisabled";
        if (!unlockedOpen) return "panelNotOpen";
        if (qs == Qs.OPEN || ambientQs > QS_CLOSED) return null;
        return qs == Qs.UNKNOWN ? "qsUnknown" : "qsNotOpen";
    }

    /**
     * Resolves the unambiguous structural-suppression owner for the shared global blur layer.
     * During QS <-> Shade lateral transitions, ownership transfers directly between SHADE (44.25)
     * and QS (46.25) on the same frame without an intermediate untagged frame.
     */
    public static Owner resolveOwner(boolean shadeCompiled, boolean shadeSwitch, boolean cardsRefract,
                                     boolean qsCompiled, boolean qsSwitch, boolean qsEnabled,
                                     boolean unlockedOpen, Qs qs, float ambientQs) {
        if (reason(shadeCompiled, shadeSwitch, cardsRefract, unlockedOpen, qs, ambientQs) == null)
            return Owner.SHADE;
        if (qsReason(qsCompiled, qsSwitch, qsEnabled, unlockedOpen, qs, ambientQs) == null)
            return Owner.QS;
        return Owner.NONE;
    }

    /** Target corner radius for an owner (0 when NONE). */
    public static float radiusFor(Owner owner) {
        if (owner == Owner.SHADE) return RADIUS;
        if (owner == Owner.QS) return QS_RADIUS;
        return 0f;
    }
    public static String reason(boolean compiled, boolean panelSwitch, boolean cardsRefract, boolean unlockedShadeOpen,
                                Qs qs, float ambientQs) {
        if (!compiled) return "notCompiled";
        if (!panelSwitch) return "panelSwitchOff";
        if (!cardsRefract) return "cardsNotRefracting";
        if (!unlockedShadeOpen) return "shadeNotOpen";
        if (qs == null || qs == Qs.UNKNOWN) return "qsUnknown";
        if (qs == Qs.OPEN) return "qsOpen";
        if (ambientQs > QS_CLOSED) return "qsAmbientOpen";
        return null;
    }

    /**
     * The poll's decision (HeadsUpHooks.panelStructPoll): removing the tag is immediate (fail closed);
     * putting it back needs the gate open on two reads in a row, so a page crossing or one stale read
     * does not toggle the panel's blur every poll.
     */
    public static final class Hold {
        private int pending;
        /** Why the gate was last closed (null: open, or never read). */
        private String closedBy;
        /** Whether to apply the panel's info again now. */
        public boolean refresh(boolean want, boolean tagged) {
            return refresh(want ? null : "closed", tagged, Qs.UNKNOWN);
        }
        /**
         * PR239 C: the owner hand-off (Quick Settings on screen expanded, then read HIDDEN, a definite
         * state) re-admits on that first read: the lateral return to the shade drew ~236 ms without the
         * tag while two 120 ms polls confirmed it. Every other re-admission still needs two reads.
         */
        public boolean refresh(String gate, boolean tagged, Qs qs) {
            boolean want = gate == null;
            boolean handoff = want && qs == Qs.HIDDEN && awaitingHandoff();
            if (gate != null || want == tagged) closedBy = gate;
            if (want == tagged) { pending = 0; return false; }
            if (!want) { pending = 0; return true; }
            if (handoff || ++pending >= 2) { pending = 0; closedBy = null; return true; }
            return false;
        }
        /** Whether the gate is closed by an expanded Quick Settings, the one hand-off read faster. */
        public boolean awaitingHandoff() { return "qsOpen".equals(closedBy) || "qsAmbientOpen".equals(closedBy); }
        public void reset() { pending = 0; closedBy = null; }
    }

    private final Slot slot;
    /** SystemUI's own values in the info last tagged: one per scalar field, or the array's copy. */
    private float[] nativeValue;
    private Object taggedInfo;
    private Owner taggedOwner = Owner.NONE;

    public PanelStructTag(Slot slot) { this.slot = slot; }

    public Slot slot() { return slot; }

    /** Whether the info handed last to {@link #apply} carries any structural tag. */
    public boolean tagged() { return taggedInfo != null; }

    /** Which owner's structural tag is currently applied (NONE, SHADE, or QS). */
    public Owner owner() { return taggedOwner; }

    /**
     * Sets or clears the Shade tag on {@code info}. Returns whether the info changed.
     */
    public boolean apply(Object info, boolean want) throws IllegalAccessException {
        return apply(info, want ? Owner.SHADE : Owner.NONE);
    }

    /**
     * Sets the tag for {@code owner} (SHADE=44.25, QS=46.25) or restores SystemUI's native corner
     * radius when {@code owner == Owner.NONE}. Switching SHADE <-> QS preserves {@code nativeValue}
     * and transfers ownership atomically in one write.
     */
    public boolean apply(Object info, Owner owner) throws IllegalAccessException {
        if (slot == null || info == null) return false;
        Owner next = owner == null ? Owner.NONE : owner;
        float[] now = read(info);
        boolean isTag = isTag(now);
        if (!isTag) nativeValue = now == null ? null : now.clone();
        if (next != Owner.NONE) {
            float target = radiusFor(next);
            taggedInfo = info;
            taggedOwner = next;
            if (isRadius(now, target)) return false;
            write(info, target);
            return true;
        }
        taggedInfo = null;
        taggedOwner = Owner.NONE;
        if (!isTag) return false;
        restore(info);
        return true;
    }

    /** The corner values now held by {@code info} (scalar fields in order, or the array). */
    public float[] read(Object info) throws IllegalAccessException {
        if (slot.isArray()) {
            float[] v = (float[]) slot.array.get(info);
            return v == null ? null : v.clone();
        }
        float[] out = new float[slot.fields.length];
        for (int i = 0; i < out.length; i++) out[i] = slot.fields[i].getFloat(info);
        return out;
    }

    private static boolean isRadius(float[] v, float r) {
        if (v == null || v.length == 0) return false;
        for (float f : v) if (f != r) return false;
        return true;
    }

    private static boolean isTag(float[] v) {
        return isRadius(v, RADIUS) || isRadius(v, QS_RADIUS);
    }

    private void write(Object info, float radius) throws IllegalAccessException {
        if (slot.isArray()) {
            float[] v = (float[]) slot.array.get(info);
            int n = v != null && v.length > 0 ? v.length : nativeValue != null ? nativeValue.length : 0;
            if (n == 0) return;
            float[] out = new float[n];
            Arrays.fill(out, radius);
            slot.array.set(info, out);
            return;
        }
        for (Field f : slot.fields) f.setFloat(info, radius);
    }

    private void restore(Object info) throws IllegalAccessException {
        if (slot.isArray()) {
            float[] v = (float[]) slot.array.get(info);
            slot.array.set(info, nativeValue != null ? nativeValue.clone() : v == null ? null : new float[v.length]);
            return;
        }
        for (int i = 0; i < slot.fields.length; i++)
            slot.fields[i].setFloat(info, nativeValue != null && i < nativeValue.length ? nativeValue[i] : 0f);
    }

    public String describe() {
        return "slot=" + (slot == null ? "none" : slot) + " owner=" + taggedOwner
                + " tagged=" + tagged() + " native=" + Arrays.toString(nativeValue);
    }
}
