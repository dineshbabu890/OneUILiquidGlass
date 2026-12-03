package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Color;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.widget.FrameLayout;
import android.widget.TextView;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * R20: the date's native values are what Samsung asked for, captured where Samsung writes them
 * (the TextView setters, as the hook sees them), never read back from a view the module changed.
 * Size is a transform, so Samsung's own size never carries the module's factor.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ClockDateTest {
    @org.junit.Before public void hooked() {
        ClockDate.intercepting = true;
    }

    @After public void clear() {
        ClockDate.restoreAll();
        ClockDate.intercepting = false;
    }

    /**
     * Samsung's AOD date as the hooks see it: every setTextColor/setTypeface goes through the
     * module's interception, as TextView.setTextColor(int)/setTypeface(Typeface) do on device.
     */
    static class SamsungDate extends TextView {
        int colorWrites, faceWrites;
        float clockScale = 1f;

        SamsungDate() {
            super(RuntimeEnvironment.getApplication());
            setText("Wed, December 2");
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 40f);
            setTextColor(Color.WHITE);
            setTypeface(Typeface.create("serif", Typeface.NORMAL));
        }

        @Override public void setTextColor(int color) {
            colorWrites++;
            super.setTextColor(ClockDate.textColor(this, color));
        }

        @Override public void setTypeface(Typeface tf) {
            faceWrites++;
            super.setTypeface(ClockDate.typeface(this, tf));
        }

        /**
         * AbsClockView.o0/p0 on a wake: the cached base is read back from the view
         * (getBaseTextSize()/scale) and set again at the new clock scale; the palette writes the
         * colour again (x0 -> ly0.Q).
         */
        void wake(float nextScale) {
            float base = getTextSize() / clockScale;
            clockScale = nextScale;
            setTextSize(TypedValue.COMPLEX_UNIT_PX, base * nextScale);
            setTextColor(Color.WHITE);
        }
    }

    @Test public void sizeFactorNeverCompoundsAcrossWakes() {
        SamsungDate date = new SamsungDate();
        ClockDate.Style style = new ClockDate.Style(.7f, 600, 0f, true);
        ClockDate.style(date, style, null);
        float[] scales = {1.1f, 1f, 1.1f, .9f, 1f, 1.1f, 1f, 1f};
        for (float k : scales) {
            date.wake(k);
            for (int frame = 0; frame < 5; frame++) ClockDate.style(date, style, null);
            assertEquals("Samsung's own size carries no module factor", 40f * k, date.getTextSize(), .01f);
            assertEquals("the factor is applied once", .7f, date.getScaleX(), 1e-6);
            assertEquals(.7f, date.getScaleY(), 1e-6);
        }
        ClockDate.restore(date);
        assertEquals(1f, date.getScaleX(), 0);
        assertEquals(40f, date.getTextSize(), .01f);
    }

    @Test public void samsungColourWritesAreTreatedAtTheSetterNotPerDraw() {
        SamsungDate date = new SamsungDate();
        ClockDate.Style style = new ClockDate.Style(1f, 600, 0f, true);
        ClockDate.style(date, style, null);
        int expected = ClockDate.alphaColor(Color.WHITE, style.alpha());
        assertEquals(expected, date.getCurrentTextColor());
        for (int frame = 0; frame < 30; frame++) {
            date.setTextColor(Color.WHITE); // Samsung, every frame of a wake
            assertEquals("never shown untreated", expected, date.getCurrentTextColor());
            int writes = date.colorWrites;
            ClockDate.style(date, style, null);
            assertEquals("no module write per draw", writes, date.colorWrites);
        }
        date.setTextColor(Color.BLACK); // adaptive colour: Samsung's choice is kept
        assertEquals(ClockDate.alphaColor(Color.BLACK, style.alpha()), date.getCurrentTextColor());
        ClockDate.restore(date);
        assertEquals("restored to Samsung's latest", Color.BLACK, date.getCurrentTextColor());
    }

    @Test public void samsungFontChangeIsKeptAsNativeAndRestored() {
        SamsungDate date = new SamsungDate();
        ClockDate.style(date, new ClockDate.Style(1f, 600, 0f, true), null);
        assertSame(ClockDate.face(600), date.getTypeface());
        Typeface mono = Typeface.create("monospace", Typeface.NORMAL);
        date.setTypeface(mono); // Samsung's clock font change
        assertSame("still the module face", ClockDate.face(600), date.getTypeface());
        int writes = date.faceWrites;
        for (int frame = 0; frame < 10; frame++) ClockDate.style(date, new ClockDate.Style(1f, 600, 0f, true), null);
        assertEquals("no face write per draw", writes, date.faceWrites);
        ClockDate.style(date, new ClockDate.Style(1f, 800, 0f, true), null);
        assertSame("weight change", ClockDate.face(800), date.getTypeface());
        ClockDate.restore(date);
        assertSame(mono, date.getTypeface());
    }

    @Test public void moduleFacesAreNeverRecordedAsNative() {
        SamsungDate date = new SamsungDate();
        Typeface samsung = date.getTypeface();
        ClockDate.style(date, new ClockDate.Style(1f, 600, 0f, true), null);
        // NonePaddingTextView.setText re-sets its stored face; a module face coming back is not Samsung's.
        date.setTypeface(ClockDate.face(600));
        ClockDate.restore(date);
        assertSame(samsung, date.getTypeface());
    }

    @Test public void gapIsATranslationOverSamsungs() {
        SamsungDate date = new SamsungDate();
        date.setTranslationY(3f);
        ClockDate.Style style = new ClockDate.Style(1.5f, 400, 20f, true);
        ClockDate.style(date, style, null);
        assertEquals("no owner: above the figures, away = up", 3f - 20f, date.getTranslationY(), .01f);
        for (int i = 0; i < 5; i++) ClockDate.style(date, style, null);
        assertEquals(3f - 20f, date.getTranslationY(), .01f);
        ClockDate.style(date, new ClockDate.Style(1.5f, 400, 0f, true), null);
        assertEquals(3f, date.getTranslationY(), .01f);
        ClockDate.restore(date);
        assertEquals(3f, date.getTranslationY(), 0f);
        assertEquals(40f, date.getTextSize(), 0f);
    }

    @Test public void ownerRecreationStylesTheNewViewOnFirstApply() {
        FrameLayout owner = new FrameLayout(RuntimeEnvironment.getApplication());
        SamsungDate first = new SamsungDate();
        ClockDate.Style style = new ClockDate.Style(.8f, 600, 0f, true);
        ClockDate.styleViews(new TextView[] {first}, true, style, owner);
        assertEquals(.8f, first.getScaleX(), 1e-6);
        SamsungDate recreated = new SamsungDate();
        ClockDate.styleViews(new TextView[] {recreated}, true, style, owner);
        assertEquals(.8f, recreated.getScaleX(), 1e-6);
        assertEquals("Samsung's size untouched", 40f, recreated.getTextSize(), 0f);
        assertEquals(ClockDate.alphaColor(Color.WHITE, style.alpha()), recreated.getCurrentTextColor());
    }

    @Test public void offRestoresEveryNativeValue() {
        SamsungDate date = new SamsungDate();
        Typeface samsung = date.getTypeface();
        ClockDate.style(date, new ClockDate.Style(1.3f, 300, 10f, true), null);
        ClockDate.styleViews(new TextView[] {date}, false, null, null);
        assertFalse(ClockDate.styled());
        assertSame(samsung, date.getTypeface());
        assertEquals(Color.WHITE, date.getCurrentTextColor());
        assertEquals(1f, date.getScaleX(), 0);
        assertEquals(0f, date.getTranslationY(), 0);
        assertEquals(40f, date.getTextSize(), 0);
        // After restore Samsung writes pass straight through.
        date.setTextColor(Color.RED);
        assertEquals(Color.RED, date.getCurrentTextColor());
    }

    /** Setter hooks unavailable: Samsung's colour is read back from the view, size still never compounds. */
    @Test public void withoutInterceptionSamsungWritesAreFollowedOnce() {
        ClockDate.intercepting = false;
        TextView date = new TextView(RuntimeEnvironment.getApplication());
        date.setTextSize(TypedValue.COMPLEX_UNIT_PX, 40f);
        date.setTextColor(Color.WHITE);
        ClockDate.Style style = new ClockDate.Style(.7f, 600, 0f, true);
        ClockDate.style(date, style, null);
        date.setTextColor(Color.BLACK);
        date.setTextSize(TypedValue.COMPLEX_UNIT_PX, date.getTextSize() * 1.1f);
        ClockDate.style(date, style, null);
        assertEquals(ClockDate.alphaColor(Color.BLACK, style.alpha()), date.getCurrentTextColor());
        assertEquals(44f, date.getTextSize(), .01f);
        assertEquals(.7f, date.getScaleX(), 1e-6);
        ClockDate.restore(date);
        assertEquals(Color.BLACK, date.getCurrentTextColor());
    }

    @Test public void dateFlagIsKnownAndOffByDefault() {
        assertTrue(ProductFlags.known(ProductFlags.CLOCK_DATE));
        assertFalse("Samsung's date unless the owner opts in", ProductFlags.defaultEnabled(ProductFlags.CLOCK_DATE));
    }

    @Test public void translucencyIsTunedForThinWeights() {
        assertEquals(ClockDate.GLASS_ALPHA, new ClockDate.Style(1, 600, 0, true).alpha(), 1e-6);
        assertEquals(ClockDate.GLASS_ALPHA, new ClockDate.Style(1, 800, 0, true).alpha(), 1e-6);
        assertEquals(.92f, new ClockDate.Style(1, 300, 0, true).alpha(), 1e-4);
        assertEquals(1f, new ClockDate.Style(1, 300, 0, false).alpha(), 0);
    }

    /** A date counting layout requests, as a resize gesture would see them. */
    static final class CountingDate extends SamsungDate {
        int layoutRequests;

        @Override public void requestLayout() {
            layoutRequests++;
            super.requestLayout();
        }
    }

    /**
     * R20 editor P0 (R19 build: 625 re-applications in one stage, why=size): styling happens at
     * inflation, Samsung's setters, layout and settings changes, never per draw, and never
     * requests a layout after the first face write. Repeated passes write nothing.
     */
    @Test public void layoutPassesNeverRequestLayoutOrRewrite() {
        FrameLayout owner = new FrameLayout(RuntimeEnvironment.getApplication());
        CountingDate date = new CountingDate();
        ClockDate.Style style = new ClockDate.Style(.7f, 600, 0f, true);
        ClockDate.styleViews(new TextView[] {date}, true, style, owner);
        int requests = date.layoutRequests, colors = date.colorWrites, faces = date.faceWrites;
        for (int pass = 0; pass < 200; pass++) {
            date.layout(0, 0, 400 + pass % 7, 60); // the container re-measured during a gesture
            ClockDate.styleViews(new TextView[] {date}, true, style, owner);
        }
        assertEquals("no layout request from the module", requests, date.layoutRequests);
        assertEquals(colors, date.colorWrites);
        assertEquals(faces, date.faceWrites);
        assertEquals(.7f, date.getScaleX(), 1e-6);
        assertEquals("Samsung's size", 40f, date.getTextSize(), 0f);
    }

    @Test public void aSettingsChangeRestylesKnownOwnersWithoutADraw() {
        FrameLayout owner = new FrameLayout(RuntimeEnvironment.getApplication());
        SamsungDate date = new SamsungDate();
        ClockDate.track(owner, new TextView[] {date});
        ClockDate.refresh(true, new ClockDate.Style(.7f, 600, 0f, true));
        assertEquals(.7f, date.getScaleX(), 1e-6);
        ClockDate.refresh(true, new ClockDate.Style(.9f, 600, 0f, true));
        assertEquals(.9f, date.getScaleX(), 1e-6);
        ClockDate.refresh(false, null);
        assertEquals(1f, date.getScaleX(), 0f);
    }

    /** The editor keeps Samsung's date (and its top): stability of manual resize over a styled preview. */
    @Test public void theEditorKeepsSamsungsDate() {
        assertFalse(ClockDate.installable(true));
        assertTrue(ClockDate.installable(false));
    }

    /** On-screen x of the text's visual centre, through the view's transform. */
    private static float visualCentre(TextView v) {
        android.text.Layout l = v.getLayout();
        float centre = v.getCompoundPaddingLeft() + (l.getLineLeft(0) + l.getLineRight(0)) / 2f;
        float[] pt = {centre, v.getHeight() / 2f};
        v.getMatrix().mapPoints(pt);
        return v.getLeft() + pt[0];
    }

    private static void layOut(TextView v, int gravity) {
        v.setGravity(gravity);
        v.measure(android.view.View.MeasureSpec.makeMeasureSpec(1248, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(80, android.view.View.MeasureSpec.EXACTLY));
        v.layout(96, 0, 1344, 80);
    }

    /**
     * R21 (157670/157673: the 70 % date sat left of the clock): the size is scaled about the text's
     * visual centre, whatever the view's width or gravity, so the date stays where Samsung centred it.
     */
    @Test public void theScaledDateKeepsItsVisualCentre() {
        for (int gravity : new int[] {android.view.Gravity.START, android.view.Gravity.CENTER_HORIZONTAL,
                android.view.Gravity.END}) {
            SamsungDate date = new SamsungDate();
            layOut(date, gravity);
            float before = visualCentre(date);
            ClockDate.style(date, new ClockDate.Style(.7f, 600, 0f, true), null);
            layOut(date, gravity);
            assertEquals("gravity " + gravity, before, visualCentre(date), .5f);
            assertEquals(.7f, date.getScaleX(), 1e-6);
            ClockDate.restore(date);
            assertEquals(1f, date.getScaleX(), 0f);
            assertEquals(0f, date.getTranslationX(), 0f);
        }
    }
}
