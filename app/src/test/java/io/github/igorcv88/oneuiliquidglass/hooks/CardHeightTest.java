package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Resources;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "xxhdpi")
public class CardHeightTest {
    /** Default 80 dp at density 3. */
    private static final int MIN = 240, WIDTH = 1340;

    static class Row extends FrameLayout {
        boolean mIsSummaryWithChildren;
        Row(Context c) { super(c); }
    }
    /** AOSP's measure, reduced: natural heights under a cap, the same fields. */
    static class Content extends FrameLayout {
        View mContractedChild, mExpandedChild, mHeadsUpChild;
        int cap = 216;
        CardHeightHooks hooks;
        Content(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) {
            if (hooks != null) hooks.before(this);
            int tallest = 0;
            for (View v : new View[]{mContractedChild, mExpandedChild, mHeadsUpChild}) {
                if (v == null) continue;
                measureChildWithMargins(v, w, 0, MeasureSpec.makeMeasureSpec(v == mContractedChild ? cap : 1200, MeasureSpec.AT_MOST), 0);
                tallest = Math.max(tallest, v.getMeasuredHeight());
            }
            setMeasuredDimension(MeasureSpec.getSize(w), tallest);
            try { if (hooks != null) hooks.after(this, h); } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        }
    }

    private final Context context = RuntimeEnvironment.getApplication();
    private boolean enabled = true;

    /** A template root of the given natural height with a 60 px view at the given gravity and top margin. */
    private FrameLayout template(int height, int gravity, int top) {
        FrameLayout root = new FrameLayout(context);
        root.setMinimumHeight(height);
        View text = new View(context);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(300, 60, gravity);
        lp.topMargin = top;
        root.addView(text, lp);
        return root;
    }
    private Content content(FrameLayout parent, View contracted, View expanded) {
        Content c = new Content(context);
        c.hooks = new CardHeightHooks(getClass().getClassLoader(), Row.class, () -> enabled);
        c.mContractedChild = contracted; c.mExpandedChild = expanded;
        for (View v : new View[]{contracted, expanded})
            if (v != null) c.addView(v, new FrameLayout.LayoutParams(-1, -2));
        parent.addView(c, new FrameLayout.LayoutParams(-1, -2));
        return c;
    }
    private static void pass(View root) {
        root.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        root.layout(0, 0, WIDTH, root.getMeasuredHeight());
    }

    @Test public void shortCardIsRaisedAndItsLayoutMovesAsOneCentredBlock() {
        Row row = new Row(context);
        FrameLayout top = template(216, Gravity.TOP, 40), centred = template(216, Gravity.CENTER_VERTICAL, 0);
        Content c = content(row, top, centred);
        pass(row);
        assertEquals(MIN, row.getHeight());
        assertEquals(MIN, c.mContractedChild.getHeight());
        assertEquals(MIN, c.mExpandedChild.getHeight()); // equal natively, equal still
        assertEquals(40 + 12, top.getChildAt(0).getTop());
        assertEquals((MIN - 60) / 2, centred.getChildAt(0).getTop());
    }

    @Test public void repeatedMeasuresDoNotStackAndDisablingRestores() {
        Row row = new Row(context);
        FrameLayout card = template(216, Gravity.TOP, 40);
        card.setPadding(5, 6, 7, 8);
        Content c = content(row, card, null);
        for (int i = 0; i < 3; i++) { c.requestLayout(); pass(row); }
        assertEquals(MIN, row.getHeight());
        enabled = false;
        c.requestLayout(); pass(row);
        assertEquals(216, row.getHeight());
        assertEquals(5, card.getPaddingLeft()); assertEquals(6, card.getPaddingTop());
        assertEquals(7, card.getPaddingRight()); assertEquals(8, card.getPaddingBottom());
    }

    /** AOSP's collapsed template: centred column, title line, text cut to one line of fixed height. */
    private FrameLayout collapsed(String message, int columnHeight) {
        FrameLayout root = new FrameLayout(context);
        root.setMinimumHeight(216);
        View icon = new View(context);
        root.addView(icon, new FrameLayout.LayoutParams(90, 90, Gravity.CENTER_VERTICAL));
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setId(id("notification_main_column"));
        column.addView(new View(context), new LinearLayout.LayoutParams(-1, 60));
        TextView text = new TextView(context);
        text.setId(id("text"));
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setText(message);
        column.addView(text, new LinearLayout.LayoutParams(-1, 60));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, columnHeight, Gravity.CENTER_VERTICAL);
        lp.topMargin = lp.bottomMargin = 40;
        root.addView(column, lp);
        return root;
    }
    private static int id(String name) { return Resources.getSystem().getIdentifier(name, "id", "android"); }
    private static final String LONG = String.join("\n", "one", "two", "three", "four", "five");

    @Test public void longCollapsedTextFillsTheCardAndTheIconStaysCentred() {
        Row row = new Row(context);
        FrameLayout card = collapsed(LONG, -2);
        Content c = content(row, card, template(270, Gravity.TOP, 0));
        TextView text = card.findViewById(id("text"));
        for (int i = 0; i < 2; i++) { c.requestLayout(); pass(row); }
        assertEquals(3, text.getMaxLines());
        assertTrue(text.getHeight() > 60);
        assertTrue(card.getHeight() >= MIN);
        assertEquals(card.getHeight() / 2f, card.getChildAt(0).getTop() + 45, 1f);
        assertTrue("still expandable", c.mExpandedChild.getHeight() > card.getHeight());
        enabled = false;
        c.requestLayout(); pass(row);
        assertEquals(1, text.getMaxLines());
        assertTrue("line breaks drawn as spaces again", text.isSingleLine());
        assertEquals(60, text.getHeight());
        assertEquals(216, card.getHeight());
    }

    @Test public void shortTextAndClippingTemplatesKeepTheNativeLine() {
        for (FrameLayout card : new FrameLayout[]{collapsed("one", -2), collapsed(LONG, 120)}) {
            Row row = new Row(context);
            content(row, card, null);
            pass(row);
            assertEquals(1, ((TextView) card.findViewById(id("text"))).getMaxLines());
            assertEquals(60, card.findViewById(id("text")).getHeight());
            TextView text = card.findViewById(id("text"));
            assertTrue(text.isSingleLine() || text.length() == 3);
            assertFalse(text.isLayoutRequested());
            assertEquals(MIN, row.getHeight());
        }
    }

    @Test public void tallCardIsUntouched() {
        Row row = new Row(context);
        Content c = content(row, template(216, Gravity.TOP, 40), template(320, Gravity.TOP, 40));
        pass(row);
        assertEquals(MIN, c.mContractedChild.getHeight());
        assertEquals(320, c.mExpandedChild.getHeight());
        assertEquals(0, c.mExpandedChild.getPaddingTop());
    }

    static class NotificationChildrenContainer extends FrameLayout {
        NotificationChildrenContainer(Context c) { super(c); }
    }

    /** "More notifications" open: each child has its own card, and joins the group at any time. */
    @Test public void groupChildrenMatchWhetherMeasuredBeforeOrAfterJoining() {
        NotificationChildrenContainer group = new NotificationChildrenContainer(context);
        Row early = new Row(context), late = new Row(context);
        content(early, template(216, Gravity.TOP, 40), null);
        pass(early);
        Content updated = content(late, template(216, Gravity.TOP, 40), null);
        group.addView(early, new FrameLayout.LayoutParams(-1, -2));
        group.addView(late, new FrameLayout.LayoutParams(-1, -2));
        updated.requestLayout();
        pass(group);
        assertEquals(MIN, early.getHeight());
        assertEquals(MIN, late.getHeight());
    }

    @Test public void groupSummaryAndUnknownRowStayNative() {
        Row row = new Row(context);
        row.mIsSummaryWithChildren = true;
        content(row, template(216, Gravity.TOP, 40), null);
        pass(row);
        assertEquals(216, row.getHeight());
        FrameLayout other = new FrameLayout(context);
        content(other, template(216, Gravity.TOP, 40), null);
        pass(other);
        assertEquals(216, other.getHeight());
    }

    @Test public void expandedNeverCollapsesIntoTheRaisedHeight() {
        assertEquals(312, CardHeight.expanded(216, 216, 312, 312, 8));
        assertEquals(320, CardHeight.expanded(270, 216, 312, 312, 8));
        assertEquals(320, CardHeight.expanded(320, 216, 312, 312, 8));
        assertEquals(314, CardHeight.expanded(218, 216, 312, 312, 8));
        assertEquals(900, CardHeight.expanded(900, 216, 312, 312, 8));
    }

    /** RoundableState's contract: the stored radius, and the view that applies it. */
    static class RoundView extends View {
        float applied;
        State state;
        RoundView(Context c) { super(c); }
        public void applyRoundnessAndInvalidate() { applied = state.maxRadius; }
    }
    static class State {
        float maxRadius;
        final View targetView;
        State(RoundView v, float px) { targetView = v; maxRadius = px; v.state = this; }
    }

    /** After a SystemUI start the first cards exist before the module knows it is on. */
    @Test public void cardsMadeBeforeTheConfigurationTakeTheShapeOnRefresh() {
        enabled = false;
        float density = Resources.getSystem().getDisplayMetrics().density;
        float own = 36f * density;
        CardRadiusHooks radius = new CardRadiusHooks(() -> enabled);
        RoundView v = new RoundView(context);
        State state = new State(v, own);
        assertEquals(own, radius.admit(state, own), 0f);
        enabled = true;
        assertEquals(1, radius.refresh());
        assertEquals(Math.round(28.5f * density), v.applied, 0f);
        assertEquals("nothing left to change", 0, radius.refresh());
        enabled = false;
        radius.refresh();
        assertEquals(own, v.applied, 0f);
    }

    /** NotificationHeaderViewWrapper: the state's target is a plain view, its roundable is not one. */
    static class HeaderState {
        float maxRadius;
        final View targetView;
        final HeaderWrapper roundable;
        HeaderState(View v, HeaderWrapper w, float px) { targetView = v; roundable = w; maxRadius = px; w.state = this; }
        public void setMaxRadius(float px) { maxRadius = px; roundable.applyRoundnessAndInvalidate(); }
    }
    static class HeaderWrapper {
        float applied;
        HeaderState state;
        public void applyRoundnessAndInvalidate() { applied = state.maxRadius; }
    }
    /** A state nothing can be applied to. */
    static class BrokenState { float maxRadius; }

    @Test public void statesWithoutARoundableViewDoNotStopTheOthers() {
        enabled = false;
        float density = Resources.getSystem().getDisplayMetrics().density;
        float own = 36f * density;
        CardRadiusHooks radius = new CardRadiusHooks(() -> enabled);
        java.util.List<RoundView> cards = new java.util.ArrayList<>();
        java.util.List<HeaderWrapper> headers = new java.util.ArrayList<>();
        java.util.List<Object> keep = new java.util.ArrayList<>();
        // The map has no order: enough of each that some card follows a header in any of them.
        for (int i = 0; i < 20; i++) {
            RoundView v = new RoundView(context);
            HeaderWrapper w = new HeaderWrapper();
            BrokenState broken = new BrokenState();
            broken.maxRadius = own;
            for (Object state : new Object[]{new State(v, own), new HeaderState(new View(context), w, own), broken}) {
                radius.admit(state, own);
                keep.add(state);
            }
            cards.add(v);
            headers.add(w);
        }
        enabled = true;
        radius.refresh();
        float lowered = Math.round(28.5f * density);
        for (RoundView v : cards) assertEquals(lowered, v.applied, 0f);
        for (HeaderWrapper w : headers) assertEquals(lowered, w.applied, 0f);
        enabled = false;
        radius.refresh();
        for (RoundView v : cards) assertEquals(own, v.applied, 0f);
        for (HeaderWrapper w : headers) assertEquals(own, w.applied, 0f);
        assertEquals(60, keep.size());
    }

    @Test public void earlyCardIsMeasuredAgainOnRefresh() {
        enabled = false;
        android.app.Activity host = org.robolectric.Robolectric.setupActivity(android.app.Activity.class);
        Row row = new Row(context);
        Content c = content(row, template(216, Gravity.TOP, 40), null);
        host.setContentView(row);
        pass(row);
        assertEquals(216, c.getHeight());
        enabled = true;
        pass(row);
        assertEquals("no measure without a request", 216, c.getHeight());
        assertEquals(1, c.hooks.refresh());
        pass(row);
        assertEquals(MIN, c.getHeight());
    }

    @Test public void radiusOnlyGoesDownAndZeroIsNative() {
        assertEquals(81f, CardHeight.radius(108f, 27f, 3f), 0f);
        assertEquals(48f, CardHeight.radius(108f, 5f, 3f), 0f);
        assertEquals(20f, CardHeight.radius(20f, 27f, 3f), 0f);
        assertEquals(108f, CardHeight.radius(108f, 0f, 3f), 0f);
    }

    @Test public void foreignPaddingWinsOverOurs() {
        CardHeight.Ledger l = new CardHeight.Ledger();
        assertArrayEquals(new int[]{49, 50}, l.add(1, 1, 97));
        assertNull(l.strip(10, 10));
        assertNull(l.strip(49, 50)); // forgotten once replaced
        assertEquals(0, CardHeight.px(0, 3)); assertEquals(360, CardHeight.px(500, 3));
    }
}
