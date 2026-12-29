package io.github.igorcv88.oneuiliquidglass.hooks;

import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Perf;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;

/**
 * Raises short notification cards to {@link CardHeight}'s minimum. Row, background, blur region and
 * stack all take their height from the content children of NotificationContentView, so the change is
 * made there, inside the measure already running: the firmware measures its native layout first, then
 * the collapsed text, cut natively to one line, takes up to {@link CardHeight#LINES} (the whole string
 * is already in the view; icon and text column are vertically centred by the template), and only what
 * is then still missing to the minimum becomes equal padding above and below.
 *
 * It must be the outermost hook on onMeasure (HeaderGapHooks may measure again in its own after
 * step), hence the priority: its before step runs first and its after step last.
 *
 * Group children count: in an open "More notifications" each has its own card. A row joins its group
 * without being measured again, so excluding them left raised and native cards side by side. Only a
 * group summary keeps its native height: its container lays it out.
 */
public final class CardHeightHooks {
    private static final String CONTENT = "com.android.systemui.statusbar.notification.row.NotificationContentView";
    private final ClassLoader loader;
    private final BooleanSupplier enabled;
    private final Class<?> rowClass;
    private final WeakHashMap<View, CardHeight.Ledger> ledgers = new WeakHashMap<>();
    private final WeakHashMap<View, Fill> fills = new WeakHashMap<>();
    private final Set<String> logged = new HashSet<>();
    private final Set<String> groupLines = new HashSet<>();
    /** Every content view measured so far, also while the module was off or not yet known to be on. */
    private final WeakHashMap<View, Boolean> contents = new WeakHashMap<>();
    private int textId, columnId;

    /** The collapsed template's text line, held weakly: it is a descendant of the map's key. */
    private static final class Fill {
        WeakReference<TextView> text;
        int nativeHeight, nativeLines;
        /** The text was single-line (line breaks drawn as spaces) until this module changed it. */
        boolean wasSingle;
        /** Lines are raised now; false while the firmware measures its own layout. */
        boolean raised;
        /** This template clips the extra lines; held until it is reinflated. */
        boolean refused;
    }

    public CardHeightHooks(ClassLoader loader, Class<?> rowClass, BooleanSupplier enabled) {
        this.loader = loader; this.rowClass = rowClass; this.enabled = enabled;
    }

    public void install() {
        try {
            Class<?> content = Class.forName(CONTENT, false, loader);
            Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(content, "onMeasure", new XC_MethodHook(XC_MethodHook.PRIORITY_HIGHEST) {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    long started = Perf.start(Perf.CARD_HEIGHT);
                    try { before((View) p.thisObject); } catch (RuntimeException | LinkageError e) { Probe.error("CARD_HEIGHT_FAILED", e); }
                    finally { Perf.end(Perf.CARD_HEIGHT, started); }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable()) return;
                    long started = Perf.start(Perf.CARD_HEIGHT);
                    try { after((View) p.thisObject, (Integer) p.args[1]); }
                    catch (RuntimeException | ReflectiveOperationException | LinkageError e) { Probe.error("CARD_HEIGHT_FAILED", e); }
                    finally { Perf.end(Perf.CARD_HEIGHT, started); }
                }
            });
            Probe.log("CARD_HEIGHT", "installed=" + !hooks.isEmpty());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { Probe.error("CARD_HEIGHT_INSTALL_FAILED", e); }
    }

    /** Main thread. Measures the existing cards again under the current settings. */
    int refresh() {
        int asked = 0;
        for (View v : new ArrayList<>(contents.keySet())) if (v != null) { v.requestLayout(); asked++; }
        return asked;
    }

    /** The native measure must see the native layout: its caps would otherwise squeeze the content. */
    void before(View content) {
        View collapsed = child(content, "mContractedChild");
        Fill fill = collapsed == null ? null : fills.get(collapsed);
        if (fill != null) lower(fill);
        for (String f : new String[]{"mContractedChild", "mExpandedChild", "mHeadsUpChild"}) {
            View child = child(content, f);
            CardHeight.Ledger ledger = child == null ? null : ledgers.get(child);
            if (ledger == null) continue;
            int[] nativePair = ledger.strip(child.getPaddingTop(), child.getPaddingBottom());
            if (nativePair != null) pad(child, nativePair);
        }
    }

    void after(View content, int heightSpec) throws ReflectiveOperationException {
        contents.put(content, true);
        float density = content.getResources().getDisplayMetrics().density;
        int min = enabled.getAsBoolean() ? CardHeight.px(Tuning.get().cardMinHeight, density) : 0;
        if (min <= 0) { release(content); return; }
        View row = row(content);
        // Unknown structure (no row above, or a summary state that cannot be read) stays native.
        if (row == null) { release(content); return; }
        if (!Boolean.FALSE.equals(Reflect.bool(row, "isSummaryWithChildren", "mIsSummaryWithChildren"))) { release(content); return; }
        View contracted = child(content, "mContractedChild"), expanded = child(content, "mExpandedChild"), headsUp = child(content, "mHeadsUpChild");
        int c = height(contracted), e = height(expanded), h = height(headsUp);
        int tallest = 0;
        String lines = contracted == null ? "none" : fill(contracted, 2 * CardHeight.px(CardHeight.MAX_DP, density));
        if (contracted != null) tallest = Math.max(tallest, raise(contracted, CardHeight.raised(height(contracted), min)));
        if (headsUp != null && headsUp != contracted) tallest = Math.max(tallest, raise(headsUp, CardHeight.raised(h, min)));
        if (expanded != null && expanded != contracted && expanded != headsUp) {
            int step = Math.round(CardHeight.STEP_DP * density);
            int target = contracted == null ? CardHeight.raised(e, min) : CardHeight.expanded(e, c, height(contracted), min, step);
            tallest = Math.max(tallest, raise(expanded, target));
        }
        if (View.MeasureSpec.getMode(heightSpec) != View.MeasureSpec.UNSPECIFIED)
            tallest = Math.min(tallest, View.MeasureSpec.getSize(heightSpec));
        if (tallest > content.getMeasuredHeight()) setMeasured(content, tallest);
        String line = "minPx=" + min + " contracted=" + c + ">" + height(contracted) + " expanded=" + e + ">" + height(expanded)
                + " headsUp=" + h + ">" + height(headsUp) + " lines=" + lines;
        if (logged.size() < 32 && logged.add(line)) Probe.log("CARD_HEIGHT_PASS", line);
        if (groupLines.size() < 32 && row.getParent() instanceof View && inGroup(row)) row.post(() -> reportGroup(row, content));
    }

    private static boolean inGroup(View row) {
        return row.getParent().getClass().getName().endsWith("NotificationChildrenContainer");
    }

    /** A group child's settled heights beside its group's, once each: whether the stack uses the raised one. */
    private void reportGroup(View row, View content) {
        if (!(row.getParent() instanceof View) || !inGroup(row)) return;
        View group = row(row);
        String line = "groupExpanded=" + Reflect.bool(row, "isGroupExpanded", "mChildrenExpanded") + " content=" + content.getHeight()
                + " row=" + row.getHeight() + " rowActual=" + Reflect.read(row, "mActualHeight")
                + " group=" + height(group) + " groupActual=" + Reflect.read(group, "mActualHeight");
        if (groupLines.size() < 32 && groupLines.add(line)) Probe.log("CARD_HEIGHT_GROUP", line);
    }

    /** Lets the collapsed text wrap and measures the child at its new natural height, up to cap. */
    private String fill(View collapsed, int cap) {
        Fill f = fills.get(collapsed);
        TextView text = f == null || f.text == null ? null : f.text.get();
        if (f == null || (f.text != null && !descends(text, collapsed))) {
            f = new Fill();
            text = find(collapsed);
            if (text != null) f.text = new WeakReference<>(text);
            fills.put(collapsed, f);
        }
        if (text == null) return "none";
        if (f.refused) return "refused";
        if (text.getVisibility() == View.GONE || text.length() == 0) return "empty";
        int before = collapsed.getMeasuredHeight();
        f.nativeHeight = text.getLayoutParams().height;
        f.nativeLines = text.getMaxLines();
        // Once per view: maxLines=1 draws the same line without rebuilding the text on every pass.
        if (text.isSingleLine()) { text.setSingleLine(false); f.nativeLines = 1; f.wasSingle = true; }
        if (f.nativeLines < 1 || f.nativeLines >= CardHeight.LINES) { f.refused = true; return "refused"; }
        f.raised = true;
        setLines(text, CardHeight.LINES, ViewGroup.LayoutParams.WRAP_CONTENT);
        measure(collapsed, cap, View.MeasureSpec.AT_MOST);
        if (text.getLineCount() > 1 && fits(text, collapsed)) return String.valueOf(text.getLineCount());
        // One line, or a template that clips the others: the native layout stands.
        f.refused = text.getLineCount() > 1;
        lower(f);
        if (f.refused) single(f);
        measure(collapsed, before, View.MeasureSpec.EXACTLY);
        return f.refused ? "refused" : "1";
    }

    private static void lower(Fill f) {
        TextView text = f.raised && f.text != null ? f.text.get() : null;
        f.raised = false;
        if (text != null) setLines(text, f.nativeLines, f.nativeHeight);
    }

    /** Gives the text back its single-line mode; true when it had been taken. */
    private static boolean single(Fill f) {
        TextView text = f.wasSingle && f.text != null ? f.text.get() : null;
        f.wasSingle = false;
        if (text == null) return false;
        text.setSingleLine(true);
        return true;
    }

    /** The card is no longer handled: before() has put the lines and padding back, this the text mode. */
    private void release(View content) {
        View collapsed = child(content, "mContractedChild");
        Fill f = collapsed == null ? null : fills.remove(collapsed);
        if (f != null && single(f)) measure(collapsed, collapsed.getMeasuredHeight(), View.MeasureSpec.EXACTLY);
    }

    private static void setLines(TextView text, int lines, int height) {
        text.setMaxLines(lines);
        text.getLayoutParams().height = height;
        text.requestLayout();
    }

    /** The platform template's text only; a custom view's own layout is never rewritten. */
    private TextView find(View collapsed) {
        if (textId == 0) {
            textId = Resources.getSystem().getIdentifier("text", "id", "android");
            columnId = Resources.getSystem().getIdentifier("notification_main_column", "id", "android");
        }
        View column = columnId == 0 ? null : collapsed.findViewById(columnId);
        View text = column == null || textId == 0 ? null : column.findViewById(textId);
        return text instanceof TextView && text.getLayoutParams() != null ? (TextView) text : null;
    }

    /** Every line is inside the text view, and every box up to the root is inside its parent. */
    private static boolean fits(TextView text, View root) {
        if (text.getLayout() == null) return false;
        if (text.getMeasuredHeight() < text.getLayout().getLineTop(text.getLineCount()) + text.getCompoundPaddingTop() + text.getCompoundPaddingBottom()) return false;
        for (View v = text; v != root; ) {
            if (!(v.getParent() instanceof View)) return false;
            View p = (View) v.getParent();
            if (v.getMeasuredHeight() + p.getPaddingTop() + p.getPaddingBottom() > p.getMeasuredHeight()) return false;
            v = p;
        }
        return true;
    }

    private static void setMeasured(View v, int height) throws ReflectiveOperationException {
        Method m = View.class.getDeclaredMethod("setMeasuredDimension", int.class, int.class);
        m.setAccessible(true);
        m.invoke(v, v.getMeasuredWidth(), height);
    }

    /** Raises one child to target, or hands back its native measure if its root ignores the size. */
    private int raise(View child, int target) {
        int natural = child.getMeasuredHeight();
        if (natural <= 0 || natural >= target || !(child instanceof ViewGroup)) return natural;
        CardHeight.Ledger ledger = ledgers.computeIfAbsent(child, k -> new CardHeight.Ledger());
        pad(child, ledger.add(child.getPaddingTop(), child.getPaddingBottom(), target - natural));
        measure(child, target, View.MeasureSpec.EXACTLY);
        if (child.getMeasuredHeight() != target) {
            int[] nativePair = ledger.strip(child.getPaddingTop(), child.getPaddingBottom());
            if (nativePair != null) pad(child, nativePair);
            measure(child, natural, View.MeasureSpec.EXACTLY);
        }
        return child.getMeasuredHeight();
    }

    private static void measure(View child, int height, int mode) {
        child.measure(View.MeasureSpec.makeMeasureSpec(child.getMeasuredWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, mode));
    }

    /** Keeps the horizontal padding in the form it was set, so RTL resolution is not lost. */
    private static void pad(View v, int[] vertical) {
        if (v.isPaddingRelative()) v.setPaddingRelative(v.getPaddingStart(), vertical[0], v.getPaddingEnd(), vertical[1]);
        else v.setPadding(v.getPaddingLeft(), vertical[0], v.getPaddingRight(), vertical[1]);
    }

    private static boolean descends(View v, View root) {
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) if (p == root) return true;
        return false;
    }

    private static View child(View content, String field) {
        Object v = Reflect.read(content, field);
        return v instanceof View ? (View) v : null;
    }
    private static int height(View v) { return v == null ? 0 : v.getMeasuredHeight(); }

    private View row(View content) {
        for (ViewParent p = content.getParent(); p != null; p = p.getParent())
            if (rowClass != null && rowClass.isInstance(p)) return (View) p;
        return null;
    }
}
