package io.github.igorcv88.oneuiliquidglass.hooks;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Process;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;
import io.github.igorcv88.oneuiliquidglass.ConfigProvider;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import io.github.igorcv88.oneuiliquidglass.glass.BackgroundBlurBridge;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public final class ConnectivityDialogGlassTest {
    private Activity hostActivity;

    @Before public void setUp() {
        hostActivity = Robolectric.buildActivity(Activity.class).setup().get();
    }

    @Test public void admitsOnlyMainSettingsProcessAndVerifiedModalSelectorWindows() {
        assertTrue(ConnectivityDialogGlass.admits("com.android.settings", "com.android.settings"));
        assertFalse(ConnectivityDialogGlass.admits("com.android.settings", "com.android.settings:remote"));
        assertFalse(ConnectivityDialogGlass.admits("com.android.systemui", "com.android.systemui"));
        assertFalse(ConnectivityDialogGlass.admits(null, null));

        assertTrue(ConnectivityDialogGlass.ownsActivity("com.samsung.android.settings.wifi.WifiPickerDialog"));
        assertTrue(ConnectivityDialogGlass.ownsActivity("com.samsung.android.settings.bluetooth.BluetoothScanDialog"));
        assertFalse(ConnectivityDialogGlass.ownsActivity("com.android.settings.Settings"));
        assertFalse(ConnectivityDialogGlass.ownsActivity("com.android.settings.SubSettings"));
        assertFalse(ConnectivityDialogGlass.ownsActivity("com.android.captiveportallogin.CaptivePortalLoginActivity"));
        assertFalse(ConnectivityDialogGlass.ownsActivity(null));

        WindowManager.LayoutParams modal = new WindowManager.LayoutParams();
        modal.type = WindowManager.LayoutParams.TYPE_APPLICATION;
        WindowManager.LayoutParams base = new WindowManager.LayoutParams();
        base.type = WindowManager.LayoutParams.TYPE_BASE_APPLICATION;

        assertTrue(ConnectivityDialogGlass.admitsWindowType(
                "com.samsung.android.settings.wifi.WifiPickerDialog", false, false, modal));
        assertTrue(ConnectivityDialogGlass.admitsWindowType(
                "com.samsung.android.settings.bluetooth.BluetoothScanDialog", false, false, modal));
        assertFalse("Activity base window must never be treated as the AlertDialog window",
                ConnectivityDialogGlass.admitsWindowType(
                        "com.samsung.android.settings.wifi.WifiPickerDialog", false, false, base));
        assertFalse(ConnectivityDialogGlass.admitsWindowType(
                "com.samsung.android.settings.wifi.WifiPickerDialog", true, false, modal));
        assertFalse(ConnectivityDialogGlass.admitsWindowType(
                "com.android.settings.Settings", false, false, modal));

        Context wrapped = new ContextWrapper(new ContextWrapper(hostActivity));
        assertSame(hostActivity, ConnectivityDialogGlass.unwrapActivity(wrapped));
    }

    @Test public void installsLocalizedGlassNeutralizesChildBlurPreservesDimPaddingAndResizes() throws Exception {
        FrameLayout decor = new FrameLayout(hostActivity);
        decor.setClipToOutline(true);
        GradientDrawable fill = new GradientDrawable();
        fill.setShape(GradientDrawable.RECTANGLE);
        fill.setCornerRadius(78f);
        fill.setColor(0xff252528);
        InsetDrawable inset = new InsetDrawable(fill, 30, 24, 30, 24);
        decor.setBackground(inset);

        LinearLayout parentPanel = new LinearLayout(hostActivity);
        parentPanel.setPadding(12, 16, 12, 20);
        FakeNativeBlurDrawable nativeChildBlur = new FakeNativeBlurDrawable();
        parentPanel.setBackground(nativeChildBlur);
        decor.addView(parentPanel);
        hostActivity.setContentView(decor);
        decor.layout(0, 0, 1260, 1953);

        WindowManager.LayoutParams attrs = new WindowManager.LayoutParams();
        attrs.type = WindowManager.LayoutParams.TYPE_APPLICATION;
        attrs.dimAmount = 0.65f;

        List<TestBlurDrawable> createdBlurs = new ArrayList<>();
        List<Rect> drawnOpticsBounds = new ArrayList<>();
        List<Boolean> drawnLightThemes = new ArrayList<>();
        boolean[] enabledState = {true};

        ConnectivityDialogGlass.Session session = ConnectivityDialogGlass.installForTest(
                decor,
                "com.samsung.android.settings.bluetooth.BluetoothScanDialog",
                () -> enabledState[0] ? "enabled" : "qs-off",
                () -> {
                    TestBlurDrawable d = new TestBlurDrawable();
                    createdBlurs.add(d);
                    return BackgroundBlurBridge.of(d);
                },
                (token, canvas, x, y, w, h, radius, density, lightScene) -> {
                    drawnOpticsBounds.add(new Rect(Math.round(x), Math.round(y),
                            Math.round(x + w), Math.round(y + h)));
                    drawnLightThemes.add(lightScene);
                    return true;
                },
                d -> d instanceof FakeNativeBlurDrawable);

        assertNotNull("Modal selector decor must install glass session", session);
        assertEquals("Window dimAmount must remain untouched", 0.65f, attrs.dimAmount, 0f);
        assertTrue(decor.getClipToOutline());
        assertNotSame(inset, decor.getBackground());

        Rect padding = new Rect();
        assertTrue(decor.getBackground().getPadding(padding));
        assertEquals(new Rect(30, 24, 30, 24), padding);
        Outline outline = new Outline();
        decor.getBackground().getOutline(outline);

        // Native child BackgroundBlurDrawable must be neutralized without losing padding or radius.
        assertNull(parentPanel.getBackground());
        assertEquals(0, nativeChildBlur.getAlpha());
        assertFalse(nativeChildBlur.isVisible());
        assertEquals(300, nativeChildBlur.blurRadius);
        assertEquals(12, parentPanel.getPaddingLeft());
        assertEquals(16, parentPanel.getPaddingTop());
        assertEquals(12, parentPanel.getPaddingRight());
        assertEquals(20, parentPanel.getPaddingBottom());

        // First hardware draw at 1200x1905.
        HardwareCanvas hw = new HardwareCanvas();
        decor.getBackground().draw(hw);
        assertEquals(2, createdBlurs.size());
        TestBlurDrawable edgeBlur = createdBlurs.get(0);
        TestBlurDrawable bodyBlur = createdBlurs.get(1);
        assertEquals(6, edgeBlur.radius);
        assertEquals(77.875f, edgeBlur.cornerTL, 0.001f);
        assertEquals(52, bodyBlur.radius);
        assertEquals(78f, bodyBlur.cornerTL, 0.001f);
        assertTrue(edgeBlur.curveNeutralized);
        assertTrue(bodyBlur.curveNeutralized);
        assertEquals(new Rect(30, 24, 1230, 1929), bodyBlur.getBounds());
        assertEquals(new Rect(30, 24, 1230, 1929), drawnOpticsBounds.get(0));
        assertEquals(Boolean.FALSE, drawnLightThemes.get(0));

        // Dynamic list growth (1953 -> 2007) and switch to light theme.
        decor.layout(0, 0, 1260, 2007);
        fill.setColor(0xfffcfcff);
        Configuration lightConfig = new Configuration(decor.getResources().getConfiguration());
        lightConfig.uiMode = (lightConfig.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | Configuration.UI_MODE_NIGHT_NO;
        decor.getResources().updateConfiguration(lightConfig, decor.getResources().getDisplayMetrics());

        decor.getBackground().draw(hw);
        assertEquals(new Rect(30, 24, 1230, 1983), bodyBlur.getBounds());
        assertEquals(new Rect(30, 24, 1230, 1983), drawnOpticsBounds.get(1));
        assertEquals(Boolean.TRUE, drawnLightThemes.get(1));

        // Disabling config live releases bridges and restores both DecorView and child native blur.
        enabledState[0] = false;
        session.recheckConfig();
        assertSame(inset, decor.getBackground());
        assertEquals(0, edgeBlur.radius);
        assertEquals(0, bodyBlur.radius);
        assertFalse(edgeBlur.isVisible());
        assertFalse(bodyBlur.isVisible());
        assertSame(nativeChildBlur, parentPanel.getBackground());
        assertEquals(255, nativeChildBlur.getAlpha());
        assertTrue(nativeChildBlur.isVisible());
        assertEquals(300, nativeChildBlur.blurRadius);
        assertEquals(12, parentPanel.getPaddingLeft());
        assertEquals(20, parentPanel.getPaddingBottom());
    }

    @Test public void opticsFailureFallsBackCleanlyAndRestoresNativeChildBlur() throws Exception {
        FrameLayout decor = new FrameLayout(hostActivity);
        GradientDrawable fill = new GradientDrawable();
        fill.setShape(GradientDrawable.RECTANGLE);
        fill.setCornerRadius(78f);
        fill.setColor(0xff252528);
        InsetDrawable inset = new InsetDrawable(fill, 30, 24, 30, 24);
        decor.setBackground(inset);

        LinearLayout parentPanel = new LinearLayout(hostActivity);
        FakeNativeBlurDrawable nativeChildBlur = new FakeNativeBlurDrawable();
        parentPanel.setBackground(nativeChildBlur);
        decor.addView(parentPanel);
        hostActivity.setContentView(decor);
        decor.layout(0, 0, 1260, 1953);

        List<TestBlurDrawable> created = new ArrayList<>();
        ConnectivityDialogGlass.Session session = ConnectivityDialogGlass.installForTest(
                decor,
                "com.samsung.android.settings.wifi.WifiPickerDialog",
                () -> "enabled",
                () -> {
                    TestBlurDrawable d = new TestBlurDrawable();
                    created.add(d);
                    return BackgroundBlurBridge.of(d);
                },
                (token, canvas, x, y, w, h, radius, density, lightScene) -> false,
                d -> d instanceof FakeNativeBlurDrawable);

        assertNotNull(session);
        decor.getBackground().draw(new HardwareCanvas());
        // Failed optics draw must release compositor bridges and restore native child blur + decor background.
        assertEquals(0, created.get(0).radius);
        assertEquals(0, created.get(1).radius);
        assertSame(inset, decor.getBackground());
        assertSame(nativeChildBlur, parentPanel.getBackground());
        assertEquals(255, nativeChildBlur.getAlpha());
        assertTrue(nativeChildBlur.isVisible());
    }

    @Test public void doesNotTouchNonInsetOrUnverifiedViews() throws Exception {
        FrameLayout regularView = new FrameLayout(hostActivity);
        ColorDrawable color = new ColorDrawable(0xff112233);
        regularView.setBackground(color);
        hostActivity.setContentView(regularView);

        ConnectivityDialogGlass.Session session = ConnectivityDialogGlass.installForTest(
                regularView,
                "com.samsung.android.settings.wifi.WifiPickerDialog",
                () -> "enabled",
                () -> BackgroundBlurBridge.of(new TestBlurDrawable()),
                (token, canvas, x, y, w, h, radius, density, lightScene) -> true,
                d -> false);
        assertNull(session);
        assertSame(color, regularView.getBackground());
    }

    @Test public void configProviderAuthorizesSharedSystemUidSettingsOnlyForScopedConnectivityUri() {
        Context context = RuntimeEnvironment.getApplication();
        ShadowPackageManager spm = Shadows.shadowOf(context.getPackageManager());
        int uid = Process.myUid();

        // Simulate Android's shared android.uid.system (multiple system packages sharing one UID).
        installSystemPackage(spm, "android", uid, true);
        installSystemPackage(spm, io.github.igorcv88.oneuiliquidglass.Config.SETTINGS_PACKAGE, uid, true);
        spm.setPackagesForUid(uid, "android", io.github.igorcv88.oneuiliquidglass.Config.SETTINGS_PACKAGE);

        io.github.igorcv88.oneuiliquidglass.Config.open(context).edit()
                .putBoolean(io.github.igorcv88.oneuiliquidglass.Config.KEY_ENABLED, true)
                .putBoolean(ProductFlags.QUICK_SETTINGS, false)
                .commit();

        ConfigProvider provider = Robolectric.setupContentProvider(
                ConfigProvider.class, io.github.igorcv88.oneuiliquidglass.Config.AUTHORITY);

        assertTrue(io.github.igorcv88.oneuiliquidglass.ConfigProviderAccess.systemPackageAllowed(
                context.getPackageManager(), uid,
                io.github.igorcv88.oneuiliquidglass.Config.SETTINGS_PACKAGE,
                io.github.igorcv88.oneuiliquidglass.Config.SETTINGS_PACKAGE));
        assertFalse("Another package sharing UID 1000 must not impersonate Settings",
                io.github.igorcv88.oneuiliquidglass.ConfigProviderAccess.systemPackageAllowed(
                        context.getPackageManager(), uid, "android",
                        io.github.igorcv88.oneuiliquidglass.Config.SETTINGS_PACKAGE));

        // Non-system package with same name must be rejected.
        installSystemPackage(spm, "com.example.untrusted", uid + 99, false);
        spm.setPackagesForUid(uid + 99, "com.example.untrusted");
        assertFalse(io.github.igorcv88.oneuiliquidglass.ConfigProviderAccess.systemPackageAllowed(
                context.getPackageManager(), uid + 99, "com.example.untrusted", "com.example.untrusted"));

        try (Cursor c = provider.query(io.github.igorcv88.oneuiliquidglass.Config.CONNECTIVITY_CONFIG,
                null, null, null, null)) {
            assertNotNull(c);
            assertTrue(c.moveToFirst());
            assertEquals(2, c.getColumnCount());
            assertEquals(1, c.getInt(0));
            assertEquals(0, c.getInt(1));
        }

        io.github.igorcv88.oneuiliquidglass.Config.open(context).edit()
                .putBoolean(ProductFlags.QUICK_SETTINGS, true)
                .commit();
        try (Cursor c = provider.query(io.github.igorcv88.oneuiliquidglass.Config.CONNECTIVITY_CONFIG,
                null, null, null, null)) {
            assertNotNull(c);
            assertTrue(c.moveToFirst());
            assertEquals(1, c.getInt(0));
            assertEquals(1, c.getInt(1));
        }
    }

    private static void installSystemPackage(ShadowPackageManager spm, String pkg, int uid, boolean system) {
        PackageInfo pi = new PackageInfo();
        pi.packageName = pkg;
        ApplicationInfo ai = new ApplicationInfo();
        ai.packageName = pkg;
        ai.uid = uid;
        if (system) ai.flags |= ApplicationInfo.FLAG_SYSTEM;
        pi.applicationInfo = ai;
        spm.installPackage(pi);
        spm.setPackagesForUid(uid, pkg);
    }

    private static final class HardwareCanvas extends Canvas {
        @Override public boolean isHardwareAccelerated() { return true; }
    }

    public static final class FakeNativeBlurDrawable extends Drawable {
        int alpha = 255;
        int blurRadius = 300;
        @Override public void draw(Canvas canvas) {}
        @Override public void setAlpha(int alpha) { this.alpha = alpha; }
        @Override public int getAlpha() { return alpha; }
        @Override public void setColorFilter(ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static final class TestBlurDrawable extends Drawable {
        int radius, color, alpha = 255;
        float cornerTL;
        boolean curveNeutralized;
        @Override public void draw(Canvas canvas) {}
        @Override public void setAlpha(int alpha) { this.alpha = alpha; }
        @Override public int getAlpha() { return alpha; }
        @Override public void setColorFilter(ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        public void setBlurRadius(int px) { radius = px; }
        public void setColor(int c) { color = c; }
        public void setCornerRadius(float tl, float tr, float bl, float br) { cornerTL = tl; }
        public void setColorCurve(float s, float c, float x0, float x1, float y0, float y1) {
            curveNeutralized = true;
        }
    }
}
