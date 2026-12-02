package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Color;
import android.graphics.Typeface;
import android.widget.TextView;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Apple-style date: applied over Samsung's own state, follows Samsung's colour changes, restores exactly. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ClockDateTest {
    @Test public void stylesFollowsSamsungAndRestores() {
        TextView date = new TextView(RuntimeEnvironment.getApplication());
        Typeface samsung = Typeface.create("serif", Typeface.NORMAL);
        date.setTypeface(samsung);
        date.setTextColor(Color.WHITE);
        ClockDate.style(date, true);
        assertSame(ClockDate.face(), date.getTypeface());
        assertEquals(Math.round(255 * ClockDate.GLASS_ALPHA), Color.alpha(date.getCurrentTextColor()));
        ClockDate.style(date, true);
        assertEquals("idempotent", Math.round(255 * ClockDate.GLASS_ALPHA), Color.alpha(date.getCurrentTextColor()));
        // Samsung's adaptive colour changes the date: its choice is kept, the treatment re-applied.
        date.setTextColor(Color.BLACK);
        ClockDate.style(date, true);
        assertEquals(ClockDate.alphaColor(Color.BLACK, true), date.getCurrentTextColor());
        // Glass off: opaque, font kept.
        ClockDate.style(date, false);
        assertEquals(Color.BLACK, date.getCurrentTextColor());
        ClockDate.restore(date);
        assertSame(samsung, date.getTypeface());
        assertEquals(Color.BLACK, date.getCurrentTextColor());
    }

    /** Samsung's date view keeps a face derived from the one set (round 13: a redraw loop). */
    static final class DerivingView extends TextView {
        int typefaceSets, colorSets;

        DerivingView() {
            super(RuntimeEnvironment.getApplication());
        }

        @Override public void setTypeface(Typeface tf) {
            typefaceSets++;
            super.setTypeface(tf == null ? null : Typeface.create(tf, Typeface.ITALIC));
        }

        @Override public void setTextColor(int color) {
            colorSets++;
            super.setTextColor(color);
        }
    }

    @Test public void derivedFaceIsNotSetAgainOnEveryDraw() {
        DerivingView date = new DerivingView();
        Typeface samsung = Typeface.create("serif", Typeface.NORMAL);
        date.setTypeface(samsung);
        date.setTextColor(Color.WHITE);
        Typeface native_ = date.getTypeface();
        int sets = date.typefaceSets, colors = date.colorSets;
        ClockDate.style(date, true);
        assertNotSame("the view kept a derived face", ClockDate.face(), date.getTypeface());
        assertEquals(sets + 1, date.typefaceSets);
        for (int frame = 0; frame < 50; frame++) ClockDate.style(date, true);
        assertEquals("no set per draw (no invalidation loop)", sets + 1, date.typefaceSets);
        assertEquals("colour set once", colors + 1, date.colorSets);
        // Samsung replaces the face itself: the treatment follows once, not per draw.
        date.setTypeface(Typeface.create("monospace", Typeface.NORMAL));
        int afterSamsung = date.typefaceSets;
        ClockDate.style(date, true);
        ClockDate.style(date, true);
        assertEquals(afterSamsung + 1, date.typefaceSets);
        ClockDate.restore(date);
        assertNotSame(ClockDate.face(), date.getTypeface());
        assertNotNull(native_);
    }

    @Test public void dateFlagIsKnownAndOffByDefault() {
        assertTrue(ProductFlags.known(ProductFlags.CLOCK_DATE));
        assertFalse("Samsung's date unless the owner opts in", ProductFlags.defaultEnabled(ProductFlags.CLOCK_DATE));
    }

    /** R19: size, weight, gap and the date's own translucency, all restored to Samsung's. */
    @Test public void ownerControlsApplyOnceAndRestore() {
        android.widget.TextView date = new android.widget.TextView(org.robolectric.RuntimeEnvironment.getApplication());
        date.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 40f);
        date.setTextColor(Color.WHITE);
        ClockDate.Style style = new ClockDate.Style(1.5f, 400, 20f, true);
        ClockDate.style(date, style, null);
        assertEquals(60f, date.getTextSize(), .5f);
        assertEquals("no owner: above the figures, away = up", -20f, date.getTranslationY(), .01f);
        assertSame(ClockDate.face(400), date.getTypeface());
        assertTrue("thin weights stay more opaque", Color.alpha(date.getCurrentTextColor()) > Math.round(255 * ClockDate.GLASS_ALPHA));
        ClockDate.style(date, style, null);
        assertEquals("idempotent", 60f, date.getTextSize(), .5f);
        assertEquals(-20f, date.getTranslationY(), .01f);
        ClockDate.style(date, new ClockDate.Style(1.5f, 700, 20f, false), null);
        assertSame("weight change", ClockDate.face(700), date.getTypeface());
        assertEquals("translucency off: solid", 255, Color.alpha(date.getCurrentTextColor()));
        ClockDate.restore(date);
        assertEquals(40f, date.getTextSize(), .5f);
        assertEquals(0f, date.getTranslationY(), 0f);
    }

    @Test public void translucencyIsTunedForThinWeights() {
        assertEquals(ClockDate.GLASS_ALPHA, new ClockDate.Style(1, 600, 0, true).alpha(), 1e-6);
        assertEquals(ClockDate.GLASS_ALPHA, new ClockDate.Style(1, 800, 0, true).alpha(), 1e-6);
        assertEquals(.92f, new ClockDate.Style(1, 300, 0, true).alpha(), 1e-4);
        assertEquals(1f, new ClockDate.Style(1, 300, 0, false).alpha(), 0);
    }
}
