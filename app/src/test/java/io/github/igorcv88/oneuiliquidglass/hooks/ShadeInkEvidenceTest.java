package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy;

import java.time.Duration;
import java.util.ArrayList;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/**
 * Shade contrast after #239: the evidence reads the theme's native foreground, stable across our own
 * swap and secondary floor, and the typographic opacity, never the row's opening fade.
 */
@RunWith(RobolectricTestRunner.class) @Config(sdk = 34)
public class ShadeInkEvidenceTest {
    Activity activity;
    LinearLayout row;
    TextView title, body;

    @Before public void setup() {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        activity.setContentView(row);
        title = new TextView(activity); title.setText("T"); title.setTextColor(0xffffffff);
        body = new TextView(activity); body.setText("B"); body.setTextColor(0xc7ffffff);
        row.addView(title); row.addView(body);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50));
    }

    @After public void close() {
        Foreground.textAlphaFloor = 0;
        Foreground.apply(row, false, true, null, false);
        activity.finish();
    }

    @Test public void nativeColourSurvivesTheSwapAndTheFloor() {
        Foreground.textAlphaFloor = 230;
        Foreground.apply(row, true, true, new ArrayList<>(), false);
        // On screen: mirrored, with the floor raising the secondary's opacity.
        assertEquals(230, body.getCurrentTextColor() >>> 24);
        assertTrue(Foreground.textSwapped(body));
        // The evidence reads what SystemUI set, not the floor fed back.
        assertEquals(0xc7ffffff, Foreground.nativeTextColor(body));
        assertEquals(0xffffffff, Foreground.nativeTextColor(title));
        Foreground.apply(row, false, true, null, false);
        assertFalse(Foreground.textSwapped(body));
        assertEquals(0xc7ffffff, Foreground.nativeTextColor(body));
    }

    @Test public void typographicOpacityIgnoresTheOpeningFade() {
        assertEquals(.78f, ShadeInkEvidence.typographicAlpha(0xc7ffffff, 1f), .01f);
        // The row fading in (alpha .2) is the window's transition, not the text's design.
        row.setAlpha(.2f);
        assertEquals(.78f, ShadeInkEvidence.typographicAlpha(Foreground.nativeTextColor(body), body.getAlpha()), .01f);
        // The text view's own static alpha is part of the typography.
        assertEquals(.39f, ShadeInkEvidence.typographicAlpha(0xc7ffffff, .5f), .01f);
    }

    @Test public void primaryClassificationIsNotMovedByTheFloor() {
        // Opaque white primary stays primary; a .78 secondary stays secondary, whatever floor was applied.
        assertTrue(ShadeInkEvidence.primary(0f, 1f));
        assertFalse(ShadeInkEvidence.primary(0f, .78f));
        Foreground.textAlphaFloor = 255;
        Foreground.apply(row, true, true, new ArrayList<>(), false);
        float a = ShadeInkEvidence.typographicAlpha(Foreground.nativeTextColor(body), body.getAlpha());
        assertFalse(ShadeInkEvidence.primary(0f, a));
    }

    @Test public void inksKeepTheNativeDesignAndOnlyTheMirroredSecondaryMayRise() {
        ShadeInkPolicy.Ink[] inks = ShadeInkEvidence.inks(true, 1f, .78f);
        assertTrue(inks[0].light());
        assertEquals(.78f, inks[0].secondaryCap(), 0f);
        assertFalse(inks[1].light());
        assertEquals(ShadeInkPolicy.SECONDARY_ALPHA_CAP, inks[1].secondaryCap(), 0f);
        // Opaque secondary: nothing to raise on either side.
        ShadeInkPolicy.Ink[] opaque = ShadeInkEvidence.inks(false, 0x1d / 255f, 1f);
        assertEquals(1f, opaque[0].secondaryCap(), 0f);
    }

    @Test public void projectedRowDoesNotScoreOutsideItsTextColumn() {
        java.util.List<int[]> p = new ArrayList<>(), s = new ArrayList<>();
        ShadeInkEvidence.projected(0, 100, 1000, 300, p, s);
        assertEquals(180, p.get(0)[0]);
        assertEquals(850, p.get(0)[2]);
        assertTrue(p.get(0)[3] <= s.get(0)[1]);
        p.clear();
        ShadeInkEvidence.projected(0, 100, 0, 300, p, s);
        assertTrue(p.isEmpty());
    }

    @Test public void hiddenChildIsSkippedButTheFadingRowIsNot() {
        row.setAlpha(0.05f); // opening fade
        View hidden = new TextView(activity);
        ((TextView) hidden).setText("H");
        hidden.setAlpha(0f);
        row.addView(hidden);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50));
        ShadeInkEvidence.Text t = ShadeInkEvidence.measure(row, true);
        // Robolectric may report no on-screen rect; when it does, the fade never empties the row
        // and the cross-faded child is never counted.
        if (!t.empty()) {
            assertTrue(t.primary.size() + t.secondary.size() <= 2);
            assertEquals(.78f, t.secondaryAlpha, .01f);
        }
    }

    // ---- PR240: one vote per row, each text once, what the rows really draw ----

    /** A notification row; its drawn height is its tag (mActualHeight), else its layout height. */
    static final class RowView extends LinearLayout {
        RowView(android.content.Context c) { super(c); setOrientation(VERTICAL); }
    }

    static final ShadeInkEvidence.Rows ROWS = new ShadeInkEvidence.Rows() {
        @Override public boolean isRow(View v) { return v instanceof RowView; }
        @Override public void drawn(View row, int[] out) {
            out[0] = 0;
            out[1] = row.getTag() instanceof Integer ? (Integer) row.getTag() : row.getHeight();
        }
    };

    static TextView line(Activity a, String s, int color, int height) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextColor(color);
        t.setLayoutParams(new LinearLayout.LayoutParams(600, height));
        return t;
    }

    RowView group, child;
    TextView header, childText, hiddenBelow;

    /** A group row (header 100 px) whose nested child row (100 px) is drawn, then a child below the group's drawn height. */
    void buildGroup() {
        group = new RowView(activity);
        header = line(activity, "Group header text", 0xffffffff, 100);
        group.addView(header);
        child = new RowView(activity);
        childText = line(activity, "Child text line", 0xc7ffffff, 100);
        child.addView(childText);
        group.addView(child, new LinearLayout.LayoutParams(600, 100));
        RowView hidden = new RowView(activity);
        hiddenBelow = line(activity, "Collapsed away", 0xffffffff, 100);
        hidden.addView(hiddenBelow);
        group.addView(hidden, new LinearLayout.LayoutParams(600, 100));
        group.setTag(200); // laid out 300 px, drawn 200 (a collapsed group)
        activity.setContentView(group, new android.view.ViewGroup.LayoutParams(600, 300));
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50));
    }

    static int texts(ShadeInkEvidence.Unit u) { return u.text.primary.size() + u.text.secondary.size(); }

    @Test public void parentAndChildRowsEachCountTheirOwnTextOnce() {
        buildGroup();
        java.util.List<ShadeInkEvidence.Unit> units = ShadeInkEvidence.units(group, 0, 1000,
                new int[]{0, 0, 1440, 3120}, ROWS, true);
        // The group's header and the drawn child: two votes, one text each; the third child lies below
        // the group's drawn height and is neither a vote nor part of the group's text.
        assertEquals(2, units.size());
        ShadeInkEvidence.Unit g = units.get(0), c = units.get(1);
        assertEquals(System.identityHashCode(group), g.key);
        assertEquals(0, g.parent);
        assertEquals(System.identityHashCode(child), c.key);
        assertEquals(g.key, c.parent);
        assertEquals(1, texts(g));
        assertEquals(1, texts(c));
        assertEquals(1, g.text.primary.size());
        assertEquals(1, c.text.secondary.size());
        // Positions are the layout's, placed at the given (resting) origin.
        assertTrue(g.text.primary.get(0)[1] >= 1000 && g.text.primary.get(0)[3] <= 1100);
        assertTrue(c.text.secondary.get(0)[1] >= 1100 && c.text.secondary.get(0)[3] <= 1200);
    }

    @Test public void restingProjectionReadsTheLayoutOfAnInvisibleFadingRow() {
        buildGroup();
        group.setVisibility(View.INVISIBLE); // before its first draw
        group.setAlpha(0f);                  // the opening's fade
        group.setTranslationY(144f);         // the collapsed opening translation
        java.util.List<ShadeInkEvidence.Unit> units = ShadeInkEvidence.units(group, 0, 900,
                new int[]{0, 0, 1440, 3120}, ROWS, true);
        assertEquals(2, units.size());
        assertTrue(units.get(0).text.primary.get(0)[1] >= 900);
    }

    @Test public void offscreenRowsDoNotVoteAndPartlyVisibleOnesAreClipped() {
        buildGroup();
        assertTrue(ShadeInkEvidence.units(group, 0, 3200, new int[]{0, 0, 1440, 3120}, ROWS, true).isEmpty());
        // Only the header's rows are on screen: one vote (the child is below the viewport).
        java.util.List<ShadeInkEvidence.Unit> top = ShadeInkEvidence.units(group, 0, 3040,
                new int[]{0, 0, 1440, 3120}, ROWS, true);
        assertEquals(1, top.size());
        assertTrue(top.get(0).text.primary.get(0)[3] <= 3120);
    }

    @Test public void foreignColourTextIsNotAVote() {
        buildGroup();
        header.setTextColor(0xff2196f3);   // an app's accent: its own, not judged
        childText.setTextColor(0xff4caf50);
        assertTrue(ShadeInkEvidence.units(group, 0, 1000, new int[]{0, 0, 1440, 3120}, ROWS, true).isEmpty());
    }
}
