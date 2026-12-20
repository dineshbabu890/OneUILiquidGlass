package io.github.igorcv88.oneuiliquidglass.hooks;

import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.ArrayList;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE)
public final class CustomForegroundTest {
    // Foreground identifies SystemUI rows by class name, without linking hidden framework types.
    public static final class ExpandableNotificationRow extends FrameLayout {
        ExpandableNotificationRow(Context c) { super(c); }
    }
    private final Context context = RuntimeEnvironment.getApplication();
    private final Context publisher = new ContextWrapper(context) {
        @Override public String getPackageName() { return "br.com.drogasil"; }
    };
    private final ExpandableNotificationRow row = new ExpandableNotificationRow(context);
    private final FrameLayout content = new FrameLayout(context);
    private final ArrayList<android.view.View> tracked = new ArrayList<>();

    private TextView label(int color) {
        if (content.getParent() == null) row.addView(content);
        TextView text = new TextView(publisher);
        text.setTextColor(color);
        content.addView(text);
        return text;
    }
    @Test public void compactAndExpandedCustomTextFollowGlassAndRestore() {
        TextView title = label(0xfff4f4f6), body = label(0xffd5d7e0), step = label(0xffffffff);
        assertFalse(Foreground.standardNoId(context.getPackageName(), "com.android.systemui"));
        assertTrue(Foreground.customSurface(title));
        Foreground.apply(row, true, true, tracked);
        assertEquals(0xff0b0b09, title.getCurrentTextColor());
        assertEquals(0xff2a281f, body.getCurrentTextColor());
        assertEquals(0xff000000, step.getCurrentTextColor());
        assertEquals(3, tracked.size());
        Foreground.apply(row, false, true, tracked);
        assertEquals(0xfff4f4f6, title.getCurrentTextColor());
        assertEquals(0xffd5d7e0, body.getCurrentTextColor());
        assertEquals(0xffffffff, step.getCurrentTextColor());
    }
    @Test public void privateBackgroundIsPreservedAndTransparentBackgroundQualifies() {
        TextView text = label(0xffffffff);
        content.setBackgroundColor(0xff203040);
        Foreground.apply(row, true, true, tracked);
        assertEquals(0xffffffff, text.getCurrentTextColor());
        assertTrue(tracked.isEmpty());
        content.setBackgroundColor(0x00000000);
        Foreground.apply(row, true, true, tracked);
        assertEquals(0xff000000, text.getCurrentTextColor());
        Foreground.apply(row, false, true, tracked);
    }
    @Test public void transparentGradientLayoutRootFollowsGlassAndRestores() {
        // 99Food/DZIF logs: layout background GradientDrawable{alpha=255 color=#00000000}.
        GradientDrawable transparent = new GradientDrawable();
        transparent.setColor(0x00000000);
        content.setBackground(transparent);
        TextView title = label(0xfff6f8f5);
        TextView subtitle = label(0xffc6cbc7);
        assertEquals(255, transparent.getAlpha());
        assertTrue(Foreground.customSurface(title));
        assertTrue(Foreground.customSurface(subtitle));
        Foreground.apply(row, true, true, tracked);
        assertEquals(0xff09070a, title.getCurrentTextColor());
        assertEquals(0xff393438, subtitle.getCurrentTextColor());
        Foreground.apply(row, false, true, tracked);
        assertEquals(0xfff6f8f5, title.getCurrentTextColor());
        assertEquals(0xffc6cbc7, subtitle.getCurrentTextColor());
    }
    @Test public void colouredBadgeAndRealGradientStayPrivateUnderTransparentRoot() {
        GradientDrawable transparent = new GradientDrawable();
        transparent.setColor(0x00000000);
        content.setBackground(transparent);
        TextView title = label(0xfff6f8f5);
        TextView badge = label(0xfff6f8f5);
        GradientDrawable yellow = new GradientDrawable();
        yellow.setColor(0xffffd500);
        badge.setBackground(yellow);
        TextView gradient = label(0xfff6f8f5);
        gradient.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00ffffff, 0xffffffff}));
        assertTrue(Foreground.customSurface(title));
        assertFalse(Foreground.customSurface(badge));
        assertFalse(Foreground.customSurface(gradient));
        Foreground.apply(row, true, true, tracked);
        assertEquals(0xff09070a, title.getCurrentTextColor());
        assertEquals(0xfff6f8f5, badge.getCurrentTextColor());
        assertEquals(0xfff6f8f5, gradient.getCurrentTextColor());
    }
    @Test public void transparentGradientTurningOpaqueReleasesAndCanReapply() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(0x00000000);
        content.setBackground(background);
        TextView title = label(0xfff6f8f5);
        Foreground.apply(row, true, true, tracked);
        assertEquals(0xff09070a, title.getCurrentTextColor());
        background.setColor(0xff203040); // A RemoteViews update installs a private fill.
        assertFalse(Foreground.customSurface(title));
        Foreground.apply(row, true, true, tracked);
        assertEquals(0xfff6f8f5, title.getCurrentTextColor());
        assertTrue(tracked.isEmpty());
        background.setColor(0x00000000);
        Foreground.apply(row, true, true, tracked);
        assertEquals(0xff09070a, title.getCurrentTextColor());
        Foreground.apply(row, false, true, tracked);
        assertEquals(0xfff6f8f5, title.getCurrentTextColor());
    }
    @Test public void unknownBackgroundAndForegroundFailClosed() {
        TextView text = label(0xffffffff);
        content.setBackground(new GradientDrawable());
        assertFalse(Foreground.customSurface(text));
        content.setBackground(null);
        text.setForeground(new ColorDrawable(0xff203040));
        assertFalse(Foreground.customSurface(text));
        text.setForeground(null);
        assertTrue(Foreground.customSurface(text));
        content.removeView(text);
        assertFalse(Foreground.customSurface(text));
    }
    @Test public void newPrivateBackgroundRestoresTrackedText() {
        TextView text = label(0xffffffff);
        Foreground.apply(row, true, true, tracked);
        content.setBackgroundColor(0xff203040);
        Foreground.apply(row, true, true, tracked);
        assertEquals(0xffffffff, text.getCurrentTextColor());
        assertTrue(tracked.isEmpty());
    }
    @Test public void reapplyColorIsRedirectedAndNewOriginalIsRestored() {
        TextView text = label(0xffffffff);
        Foreground.apply(row, true, true, tracked);
        Integer next = Foreground.interceptColor(text, 0xffd5d7e0);
        assertEquals(Integer.valueOf(0xff2a281f), next);
        text.setTextColor(next);
        Foreground.apply(row, false, true, tracked);
        assertEquals(0xffd5d7e0, text.getCurrentTextColor());
    }
    @Test public void reapplyAddingPrivateBackgroundReleasesInterception() {
        TextView text = label(0xffffffff);
        Foreground.apply(row, true, true, tracked);
        content.setBackgroundColor(0xff203040);
        assertNull(Foreground.interceptColor(text, 0xffe0e0e0));
        text.setTextColor(0xffe0e0e0);
        Foreground.apply(row, true, true, tracked);
        assertEquals(0xffe0e0e0, text.getCurrentTextColor());
    }
    @Test public void accentsRemainAndNewInflatedTextIsIncluded() {
        TextView accent = label(0xff3d7bff);
        Foreground.apply(row, true, true, tracked);
        assertEquals(0xff3d7bff, accent.getCurrentTextColor());
        TextView replacement = label(0xffffffff);
        Foreground.apply(row, true, true, tracked);
        assertEquals(0xff000000, replacement.getCurrentTextColor());
        Foreground.apply(row, false, true, tracked);
    }
    @Test public void lightThemeTextFollowsDarkGlass() {
        TextView text = label(0xff202020);
        Foreground.apply(row, true, false, tracked);
        assertEquals(0xffdfdfdf, text.getCurrentTextColor());
        Foreground.apply(row, false, false, tracked);
        assertEquals(0xff202020, text.getCurrentTextColor());
    }

    @Test public void expandedLiveCardIgnoresAncestorBackgroundBehindLiveGlassAndPreservesInnerPrivateSurface() {
        android.widget.FrameLayout itemRoot = new android.widget.FrameLayout(context);
        android.widget.FrameLayout stackPip = new android.widget.FrameLayout(context);
        // Samsung's stack_pip_layout carries an opaque RippleDrawable behind stack_expand_contents.
        stackPip.setBackground(new ColorDrawable(0xfa3a3a3d));
        android.widget.FrameLayout expandContents = new android.widget.FrameLayout(context);
        io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable liveGlass =
                new io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable(
                        new GradientDrawable(), new float[8], null,
                        new io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable.Spec(0.3f, 20, 0x22ffffff, 0x11000000, 1f, 0),
                        1f);
        liveGlass.setRegionless(true);
        expandContents.setBackground(liveGlass);

        android.widget.Chronometer chrono = new android.widget.Chronometer(context);
        chrono.setTextColor(0xfffcfcff);
        expandContents.addView(chrono);

        android.widget.FrameLayout privateBadge = new android.widget.FrameLayout(context);
        privateBadge.setBackground(new ColorDrawable(0xff1e6bff));
        TextView badgeLabel = new TextView(context);
        badgeLabel.setTextColor(0xffffffff);
        privateBadge.addView(badgeLabel);
        expandContents.addView(privateBadge);

        TextView outsideSibling = new TextView(context);
        outsideSibling.setTextColor(0xfffcfcff);
        stackPip.addView(expandContents);
        stackPip.addView(outsideSibling);
        itemRoot.addView(stackPip);

        java.util.function.Predicate<android.view.View> prevTone = Foreground.ownsLiveCardTone;
        java.util.function.BiPredicate<android.view.View, android.view.View> prevFill = Foreground.ownsLiveCardFill;
        try {
            Foreground.ownsLiveCardTone = v -> v == itemRoot;
            Foreground.ownsLiveCardFill = (r, f) -> r == itemRoot && f == expandContents;
            assertTrue("Chronometer over LiveGlassDrawable must be eligible", Foreground.customSurface(chrono));
            assertTrue(Foreground.textEligible(chrono));
            assertFalse("Inner private badge must stay protected", Foreground.customSurface(badgeLabel));
            assertFalse("Sibling outside LiveGlassDrawable must stay excluded", Foreground.customSurface(outsideSibling));
        } finally {
            Foreground.ownsLiveCardTone = prevTone;
            Foreground.ownsLiveCardFill = prevFill;
        }
    }
}
