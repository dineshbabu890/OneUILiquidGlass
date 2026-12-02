package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import static org.junit.Assert.*;

import android.app.Activity;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.VectorDrawable;
import android.widget.ImageView;
import io.github.igorcv88.oneuiliquidglass.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Only an adaptive icon with a real monochrome layer may lose its coloured app disc. */
@RunWith(RobolectricTestRunner.class) @Config(sdk = 34)
public class NowBarIconLeaseTest {
    private final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();

    @Test public void liveCardClockVectorIsAnExplicitDzifIdOnly() {
        assertFalse(NowBarIconLease.clockVectorId("dummy_capsule_item_app_icon"));
        assertTrue(NowBarIconLease.clockVectorId("capsule_item_app_icon"));
        assertTrue(NowBarIconLease.clockVectorId("nowbar_icon"));
        assertFalse(NowBarIconLease.clockVectorId("icon"));
        assertFalse(NowBarIconLease.clockVectorId("large_icon"));
        assertFalse(NowBarIconLease.clockVectorId(null));
    }

    @Test public void expandedDiscIsClearedWithoutTouchingTheNativeIcon() {
        FakeCardView expanded = new FakeCardView(activity);
        ImageView icon = new ImageView(activity);
        icon.setImageResource(R.drawable.oulg_launcher);
        expanded.addView(icon);
        Drawable originalIcon = icon.getDrawable();
        int originalColor = expanded.getCardBackgroundColor().getDefaultColor();
        NowBarIconLease lease = new NowBarIconLease();

        lease.syncExpandedDisc(expanded, true);
        assertEquals(0, expanded.getCardBackgroundColor().getDefaultColor());
        assertSame("expanded image contents are not replaced", originalIcon, icon.getDrawable());
        int firstWrites = expanded.colorWrites;
        for (int i = 0; i < 20; i++) lease.syncExpandedDisc(expanded, true);
        assertEquals("steady frames cannot rewrite CardView colours", firstWrites, expanded.colorWrites);

        // AODService may recolour the expanded disc after a mode transition.
        expanded.setCardBackgroundColor(0xff5b26ab);
        lease.syncExpandedDisc(expanded, true);
        assertEquals(0, expanded.getCardBackgroundColor().getDefaultColor());
        lease.restore();
        assertEquals("the latest Samsung colour must return", 0xff5b26ab,
                expanded.getCardBackgroundColor().getDefaultColor());
        assertSame(originalIcon, icon.getDrawable());
        assertNotEquals(0, originalColor);
    }

    @Test public void nativeIconDiscRebindingIsHiddenAndRestored() {
        ImageView header = new ImageView(activity);
        header.setImageResource(R.drawable.oulg_launcher);
        android.graphics.drawable.ColorDrawable background =
                new android.graphics.drawable.ColorDrawable(0xff3142a7);
        header.setBackground(background);
        NowBarIconLease lease = new NowBarIconLease();
        lease.sync(header, true);
        assertEquals(0, background.getAlpha());
        background.setAlpha(255); // Samsung rebinds its opaque disc
        lease.sync(header, true);
        assertEquals(0, background.getAlpha());
        lease.restore();
        assertSame(background, header.getBackground());
        assertEquals(255, background.getAlpha());
    }

    @Test public void expandedDiscRestoresImmediatelyOnGlassGateOff() {
        FakeCardView expanded = new FakeCardView(activity);
        NowBarIconLease lease = new NowBarIconLease();
        int nativeColor = expanded.getCardBackgroundColor().getDefaultColor();
        lease.syncExpandedDisc(expanded, true);
        assertEquals(0, expanded.getCardBackgroundColor().getDefaultColor());
        lease.syncExpandedDisc(expanded, false);
        assertEquals(nativeColor, expanded.getCardBackgroundColor().getDefaultColor());
    }

    @Test public void nativeMonochromeGlyphReplacesAdaptiveIconAndRestoresExactly() {
        FakeCardView disc = new FakeCardView(activity);
        ImageView icon = new ImageView(activity);
        disc.addView(icon);
        icon.setImageResource(R.drawable.oulg_launcher);
        Drawable nativeIcon = icon.getDrawable();
        assertTrue(nativeIcon instanceof AdaptiveIconDrawable);
        assertNotNull(((AdaptiveIconDrawable) nativeIcon).getMonochrome());
        int nativeColor = disc.getCardBackgroundColor().getDefaultColor();
        NowBarIconLease lease = new NowBarIconLease();
        lease.sync(icon, true);
        Drawable mono = icon.getDrawable();
        assertNotSame(nativeIcon, mono);
        assertSame("the replacement icon cannot keep the native adaptive drawable alive",
                nativeIcon, io.github.igorcv88.oneuiliquidglass.hooks.Reflect.read(lease, "original"));
        assertEquals(0, disc.getCardBackgroundColor().getDefaultColor());
        int writes = disc.colorWrites;
        for (int i = 0; i < 30; i++) lease.sync(icon, true);
        assertSame(mono, icon.getDrawable());
        assertEquals("stable pre-draw must not rewrite CardView", writes, disc.colorWrites);
        // Samsung replaces the disc colour while glass is still showing.
        disc.setCardBackgroundColor(0xff6644aa);
        lease.sync(icon, true);
        assertEquals(0, disc.getCardBackgroundColor().getDefaultColor());
        lease.sync(icon, false);
        assertSame(nativeIcon, icon.getDrawable());
        assertNull("the native icon is released after restoration",
                io.github.igorcv88.oneuiliquidglass.hooks.Reflect.read(lease, "original"));
        assertEquals(0xff6644aa, disc.getCardBackgroundColor().getDefaultColor());
        assertNotEquals(0, nativeColor);
    }

    @Test public void verifiedSamsungRowVectorIsMonochromeAndItsDiscCleared() {
        com.android.internal.widget.NotificationRowIconView icon =
                new com.android.internal.widget.NotificationRowIconView(activity);
        icon.setId(android.R.id.icon);
        android.graphics.drawable.VectorDrawable vector =
                new android.graphics.drawable.VectorDrawable();
        icon.setImageDrawable(vector);
        icon.setBackground(new android.graphics.drawable.ColorDrawable(0xff2244aa));
        NowBarIconLease lease = new NowBarIconLease();

        lease.sync(icon, true);
        assertNotSame("only verified notification vectors are leased", vector, icon.getDrawable());
        assertEquals(0, icon.getBackground().getAlpha());
        lease.restore();
        assertSame(vector, icon.getDrawable());
        assertEquals(255, icon.getBackground().getAlpha());
    }

    @Test public void clockVectorNeverConvertsUnverifiedAppsIntoMonochrome() {
        ImageView icon = new ImageView(activity);
        icon.setImageDrawable(new VectorDrawable());
        assertFalse(NowBarIconLease.clockVector(icon, icon.getDrawable(),
                "com.igcv.gradus"));
        assertFalse(NowBarIconLease.clockVector(icon, icon.getDrawable(), null));
    }

    @Test public void secondaryIconReusesTheHeaderToneWithoutSampling() {
        ImageView secondary = new ImageView(activity);
        secondary.setImageResource(R.drawable.oulg_launcher);
        NowBarIconLease lease = new NowBarIconLease();
        lease.syncWithoutSampling(secondary, true, null);
        lease.applyTone(true);
        assertTrue(lease.sampledBackdrop());
        lease.restore();
        assertNull(lease.sampledBackdrop());
    }

    @Test public void vectorOnlyIconIsNeverReplaced() {
        FakeCardView disc = new FakeCardView(activity);
        ImageView icon = new ImageView(activity);
        disc.addView(icon);
        Drawable vector = new VectorDrawable();
        icon.setImageDrawable(vector);
        int nativeColor = disc.getCardBackgroundColor().getDefaultColor();
        NowBarIconLease lease = new NowBarIconLease();
        lease.sync(icon, true);
        assertSame(vector, icon.getDrawable());
        assertEquals(nativeColor, disc.getCardBackgroundColor().getDefaultColor());
    }

    @Test public void vectorWithKnownInstalledPackageCanUseItsOfficialMonochromeGlyph() {
        ImageView icon = new ImageView(activity);
        Drawable original = new VectorDrawable();
        icon.setImageDrawable(original);
        Drawable installedLauncher = activity.getDrawable(R.drawable.oulg_launcher);
        assertTrue(installedLauncher instanceof AdaptiveIconDrawable);
        assertNotNull(((AdaptiveIconDrawable) installedLauncher).getMonochrome());
        int[] resolves = {0};
        NowBarIconLease lease = new NowBarIconLease((target, packageName) -> {
            assertEquals(activity.getPackageName(), packageName);
            resolves[0]++;
            return installedLauncher;
        });

        lease.sync(icon, true, activity.getPackageName());
        assertNotSame("a flattened launcher may use the app's official monochrome layer",
                original, icon.getDrawable());
        assertFalse(icon.getDrawable() instanceof AdaptiveIconDrawable);
        Drawable mono = icon.getDrawable();
        lease.sync(icon, true, activity.getPackageName());
        assertSame("steady frame does not replace an already applied glyph", mono, icon.getDrawable());
        Drawable rebound = new VectorDrawable(); // the Samsung writer rebound this view
        icon.setImageDrawable(rebound);
        lease.sync(icon, true, activity.getPackageName());
        assertEquals("rebind cannot call PackageManager again", 1, resolves[0]);
        lease.restore();
        assertSame("reversion returns the last Samsung drawable, not the stale first one",
                rebound, icon.getDrawable());
    }

    @Test public void unknownPackageDoesNotTurnVectorIntoSolidForeground() {
        ImageView icon = new ImageView(activity);
        Drawable original = new VectorDrawable();
        icon.setImageDrawable(original);
        NowBarIconLease lease = new NowBarIconLease();
        lease.sync(icon, true, "invalid.missing.package.for.oulg.test");
        assertSame(original, icon.getDrawable());
        lease.sync(icon, false);
        assertSame(original, icon.getDrawable());
    }

    @Test public void emptySamsungPlaceholderRemainsEmptyEvenWithAnInstalledPackage() {
        ImageView placeholder = new ImageView(activity);
        NowBarIconLease lease = new NowBarIconLease();
        lease.sync(placeholder, true, activity.getPackageName());
        assertNull(placeholder.getDrawable());
    }

    @Test public void expandedNotificationHeaderLosesItsAdaptiveBackgroundAndRestoresIt() {
        // The DZIF expanded view is a NotificationRowIconView inside a notification header,
        // not the compact nowbar_icon's MaterialCardView.
        ImageView headerIcon = new ImageView(activity);
        headerIcon.setId(android.R.id.icon);
        headerIcon.setImageResource(R.drawable.oulg_launcher);
        Drawable original = headerIcon.getDrawable();
        assertTrue(original instanceof AdaptiveIconDrawable);
        NowBarIconLease lease = new NowBarIconLease();

        lease.sync(headerIcon, true);
        assertNotSame("the app's coloured adaptive background must be removed",
                original, headerIcon.getDrawable());
        assertFalse(headerIcon.getDrawable() instanceof AdaptiveIconDrawable);
        Drawable monochrome = headerIcon.getDrawable();
        lease.sync(headerIcon, true);
        assertSame(monochrome, headerIcon.getDrawable());

        lease.sync(headerIcon, false);
        assertSame("the native icon returns when the glass gate closes",
                original, headerIcon.getDrawable());
    }

    @Test public void tintedAdaptiveGlyphFollowsContrastAndRestoresNativeTint() {
        FakeCardView disc = new FakeCardView(activity);
        ImageView icon = new ImageView(activity);
        disc.addView(icon);
        icon.setImageResource(R.drawable.oulg_launcher);
        Drawable original = icon.getDrawable();
        android.content.res.ColorStateList tint = android.content.res.ColorStateList.valueOf(0xff5566cc);
        icon.setImageTintList(tint);
        NowBarIconLease lease = new NowBarIconLease();
        lease.sync(icon, true);
        assertNotSame(original, icon.getDrawable());
        assertNull(icon.getImageTintList());
        lease.applyTone(true);
        assertEquals(android.graphics.Color.BLACK,
                ((org.robolectric.shadows.ShadowPorterDuffColorFilter) org.robolectric.shadow.api.Shadow.extract(icon.getDrawable().getColorFilter())).getColor());
        lease.sync(icon, true);
        lease.applyTone(false);
        assertEquals(android.graphics.Color.WHITE,
                ((org.robolectric.shadows.ShadowPorterDuffColorFilter) org.robolectric.shadow.api.Shadow.extract(icon.getDrawable().getColorFilter())).getColor());
        lease.restore();
        assertSame(original, icon.getDrawable());
        assertSame(tint, icon.getImageTintList());
    }

    @Test public void replacingDrawableRestoresViewTintWithoutRestoringOldDrawable() {
        for (boolean adaptive : new boolean[]{false, true}) {
            ImageView icon = new ImageView(activity);
            icon.setImageResource(R.drawable.oulg_launcher);
            android.content.res.ColorStateList tint = android.content.res.ColorStateList.valueOf(0xff5566cc);
            icon.setImageTintList(tint);
            NowBarIconLease lease = new NowBarIconLease();
            lease.sync(icon, true);
            if (adaptive) icon.setImageResource(R.drawable.oulg_launcher);
            else icon.setImageDrawable(new VectorDrawable());
            Drawable replacement = icon.getDrawable();
            lease.sync(icon, true);
            if (!adaptive) {
                assertSame(replacement, icon.getDrawable());
                assertSame(tint, icon.getImageTintList());
            }
            lease.restore();
            assertSame(replacement, icon.getDrawable());
            assertSame(tint, icon.getImageTintList());
        }
    }

    @Test public void newerPluginTintSurvivesRestorationAfterDrawableReplacement() {
        ImageView icon = new ImageView(activity);
        icon.setImageResource(R.drawable.oulg_launcher);
        icon.setImageTintList(android.content.res.ColorStateList.valueOf(0xff5566cc));
        NowBarIconLease lease = new NowBarIconLease();
        lease.sync(icon, true);
        Drawable replacement = new VectorDrawable();
        icon.setImageDrawable(replacement);
        android.content.res.ColorStateList newer = android.content.res.ColorStateList.valueOf(0xff22aa44);
        icon.setImageTintList(newer);
        lease.restore();
        assertSame(replacement, icon.getDrawable());
        assertSame(newer, icon.getImageTintList());
    }

    @Test public void compactTimerRebindKeepsCommittedInkBeforeNextCapture() {
        ImageView icon = new ImageView(activity);
        String pkg = activity.getPackageName();
        NowBarIconLease lease = new NowBarIconLease();
        icon.setImageResource(R.drawable.oulg_launcher);
        lease.syncRetainingTone(icon, true, pkg);
        lease.applyTone(true);
        Drawable lastNative = null;
        for (int tick = 0; tick < 12; tick++) {
            icon.setImageResource(R.drawable.oulg_launcher);
            lastNative = icon.getDrawable();
            lease.syncRetainingTone(icon, true, pkg);
            assertNotSame(lastNative, icon.getDrawable());
            assertEquals(Boolean.TRUE, lease.sampledBackdrop());
            assertEquals(android.graphics.Color.BLACK, lease.shown());
            assertEquals(android.graphics.Color.BLACK,
                ((org.robolectric.shadows.ShadowPorterDuffColorFilter)
                    org.robolectric.shadow.api.Shadow.extract(icon.getDrawable().getColorFilter())).getColor());
        }
        lease.applyTone(false);
        assertEquals(android.graphics.Color.WHITE, lease.shown());
        lease.restore();
        assertSame(lastNative, icon.getDrawable());
        assertNull(lease.sampledBackdrop());
    }

    @Test public void compactToneDoesNotCrossPackageHostOrGateChanges() {
        ImageView a = new ImageView(activity), b = new ImageView(activity);
        NowBarIconLease lease = new NowBarIconLease();
        a.setImageResource(R.drawable.oulg_launcher);
        lease.syncRetainingTone(a, true, "com.example.first");
        lease.applyTone(true);
        a.setImageResource(R.drawable.oulg_launcher);
        lease.syncRetainingTone(a, true, "com.example.second");
        assertNull(lease.sampledBackdrop());
        assertEquals(android.graphics.Color.WHITE, lease.shown());
        lease.applyTone(true);
        b.setImageResource(R.drawable.oulg_launcher);
        lease.syncRetainingTone(b, true, "com.example.second");
        assertNull(lease.sampledBackdrop());
        lease.applyTone(true);
        lease.syncRetainingTone(b, false, "com.example.second");
        lease.syncRetainingTone(b, true, "com.example.second");
        assertNull(lease.sampledBackdrop());
    }

    @Test public void compactAndExpandedGroupRetainOneInkAcrossTimerRebinds() {
        android.widget.LinearLayout root = new android.widget.LinearLayout(activity);
        android.widget.TextView title = new android.widget.TextView(activity);
        android.widget.TextView timer = new android.widget.TextView(activity);
        title.setTextColor(0xffeeeeee);
        timer.setTextColor(0xffcccccc);
        root.addView(title);
        root.addView(timer);
        ImageView[] targets = {new ImageView(activity), new ImageView(activity),
                new ImageView(activity), new ImageView(activity)};
        NowBarIconLease[] leases = {new NowBarIconLease(), new NowBarIconLease(),
                new NowBarIconLease(), new NowBarIconLease()};
        NowBarGroupTone group = new NowBarGroupTone(leases[0], leases[1], leases[2], leases[3],
                new NowBarIconVisibilityBridge());
        String pkg = activity.getPackageName();
        group.apply(root, true);
        for (int tick = 0; tick < 12; tick++) {
            timer.setText(Integer.toString(tick));
            timer.setTextColor(0xffcccccc); // OEM rebind
            group.apply(root, true);
            for (int slot = 0; slot < targets.length; slot++) {
                targets[slot].setImageResource(R.drawable.oulg_launcher);
                leases[slot].syncGroupTone(targets[slot], true, pkg, group.light());
                assertEquals(android.graphics.Color.BLACK, leases[slot].shown());
                assertEquals(android.graphics.Color.BLACK,
                    ((org.robolectric.shadows.ShadowPorterDuffColorFilter)
                        org.robolectric.shadow.api.Shadow.extract(targets[slot].getDrawable().getColorFilter())).getColor());
            }
            assertEquals(android.graphics.Color.BLACK, title.getCurrentTextColor());
            assertEquals(android.graphics.Color.BLACK, timer.getCurrentTextColor());
        }
        group.apply(root, false);
        assertEquals(android.graphics.Color.WHITE, title.getCurrentTextColor());
        assertEquals(android.graphics.Color.WHITE, timer.getCurrentTextColor());
        for (NowBarIconLease lease : leases) assertEquals(android.graphics.Color.WHITE, lease.shown());
        group.stop();
        assertEquals(0xffeeeeee, title.getCurrentTextColor());
        assertEquals(0xffcccccc, timer.getCurrentTextColor());
        for (NowBarIconLease lease : leases) lease.restore();
    }
}
