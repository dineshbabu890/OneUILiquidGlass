package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/**
 * P0A: the unlocked chip's text and tinted icon follow the composed backdrop, and get Samsung's
 * exact ColorStateLists back (InstallerX success chip, device log 14/12).
 */
@RunWith(RobolectricTestRunner.class) @Config(sdk = 34)
public class LiveChipInkTest {
    private static final int INK = 0xff252525, FILL = 0xffafd18c, RED = 0xffe53935;
    private static final float[] BLACK = {0f, 0f, 0f, 0f, 0f};
    private static final float[] WALLPAPER = {0.85f, 0.9f, 0.85f, 0.85f, 0.85f};

    private Env env;
    private LiveGlass glass;
    private Activity activity;
    private LinearLayout host;
    private TextView text, red;
    private ImageView icon, picture;
    private ColorStateList nativeText, nativeTint;
    private LiveChipInk ink;
    private final List<Consumer<float[]>> pending = new ArrayList<>();
    private int cancels;
    private boolean iconOwned;
    private final Object owner = new Object();

    @Before public void setUp() {
        env = new Env();
        glass = env.glass();
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        host = new LinearLayout(activity);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(30f);
        bg.setColor(0xffffffff);
        host.setBackground(bg);
        host.setBackgroundTintList(ColorStateList.valueOf(FILL));
        icon = new ImageView(activity);
        icon.setImageDrawable(new GradientDrawable());
        nativeTint = ColorStateList.valueOf(INK);
        icon.setImageTintList(nativeTint);
        picture = new ImageView(activity);
        picture.setImageDrawable(new ColorDrawable(0xff3366ff));
        text = new TextView(activity);
        nativeText = new ColorStateList(new int[][] {{-android.R.attr.state_enabled}, {}}, new int[] {0x61252525, INK});
        text.setTextColor(nativeText);
        red = new TextView(activity);
        red.setTextColor(RED);
        host.addView(icon);
        host.addView(text);
        host.addView(red);
        host.addView(picture);
        ink = new LiveChipInk(glass, () -> iconOwned, (v, reading) -> { pending.add(reading); return () -> cancels++; });
        ink.iconLookup = v -> icon.getParent() == host ? icon : null;
        ink.owner(owner); // LiveChipHooks binds the data before offering the host
        LiveGlass.Options options = new LiveGlass.Options();
        options.onShown = ink::sync;
        options.onSync = ink::sync;
        glass.offer(host, LiveSurface.CHIP, owner, LiveEligibility.Verdict.OK, o -> true, options);
        activity.setContentView(host);
        idle();
        assertTrue(((LiveGlassDrawable) host.getBackground()).showsGlass());
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
        assertEquals("w=" + host.getWidth() + " shown=" + host.isShown() + " alpha=" + LiveGlass.accumulatedAlpha(host),
                1, pending.size());
    }

    private void idle() { Shadows.shadowOf(Looper.getMainLooper()).idle(); }
    private void answer(float[] reading) {
        assertFalse("a reading was requested", pending.isEmpty());
        Consumer<float[]> c = pending.remove(pending.size() - 1);
        pending.clear();
        c.accept(reading);
    }
    private void nextPeriod() {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(LiveChipInk.PERIOD_MS + 10));
    }

    @Test public void darkInkOverBlackAppTurnsTextAndIconLightTogether() {
        answer(BLACK);
        assertTrue(ink.swappedForTest());
        assertEquals(0xffffffff, text.getCurrentTextColor());
        assertEquals(0xffffffff, icon.getImageTintList().getDefaultColor());
        assertEquals("a chromatic indicator keeps its meaning", RED, red.getCurrentTextColor());
        assertNull("an untinted (multicolour) image is never tinted", picture.getImageTintList());
    }

    @Test public void lightBackdropRestoresTheExactNativeLists() {
        answer(BLACK);
        nextPeriod();
        answer(WALLPAPER);
        assertFalse(ink.swappedForTest());
        assertSame(nativeText, text.getTextColors());
        assertSame(nativeTint, icon.getImageTintList());
    }

    @Test public void lightWallpaperNeverTouchesNativeInk() {
        answer(WALLPAPER);
        assertSame(nativeText, text.getTextColors());
        assertSame(nativeTint, icon.getImageTintList());
    }

    @Test public void lateSamsungWriteIsReleasedAsTheNewNative() {
        answer(BLACK);
        ColorStateList rewritten = ColorStateList.valueOf(0xff303030);
        text.setTextColor(rewritten);
        ink.sync(host, true); // the next frame of the chip
        assertEquals(0xffffffff, text.getCurrentTextColor());
        nextPeriod();
        answer(WALLPAPER);
        assertSame("Samsung's later write is what comes back", rewritten, text.getTextColors());
    }

    @Test public void recreatedTextViewIsLeasedOnTheNextFrame() {
        answer(BLACK);
        host.removeView(text);
        TextView fresh = new TextView(activity);
        fresh.setTextColor(INK);
        host.addView(fresh, 1);
        ink.sync(host, true);
        assertEquals(0xffffffff, fresh.getCurrentTextColor());
    }

    @Test public void backdropChangeWithoutRebindIsFollowedByTheTimer() {
        answer(WALLPAPER);
        assertFalse(ink.swappedForTest());
        nextPeriod(); // no frame, no bind: the status bar did not redraw
        answer(BLACK);
        assertTrue(ink.swappedForTest());
    }

    @Test public void taskChangeSamplesAtOnce() {
        answer(WALLPAPER);
        ink.backdropChanged();
        idle();
        answer(BLACK);
        assertTrue(ink.swappedForTest());
    }

    @Test public void gateOffRestoresAndCancels() {
        answer(BLACK);
        env.on.remove(LiveSurface.CHIP);
        glass.refresh(LiveSurface.CHIP);
        assertSame(nativeText, text.getTextColors());
        assertSame(nativeTint, icon.getImageTintList());
        assertTrue(cancels > 0);
    }

    @Test public void detachRestores() {
        answer(BLACK);
        ((android.view.ViewGroup) host.getParent()).removeView(host);
        idle();
        assertSame(nativeText, text.getTextColors());
        assertSame(nativeTint, icon.getImageTintList());
    }

    @Test public void ownerChangeStartsFromNativeWithAFreshReading() {
        answer(BLACK);
        pending.clear();
        ink.owner(new Object());
        assertSame(nativeText, text.getTextColors());
        assertFalse(pending.isEmpty());
    }

    @Test public void staleReadingAfterOwnerChangeIsIgnored() {
        Consumer<float[]> stale = pending.get(pending.size() - 1);
        ink.owner(new Object());
        stale.accept(BLACK);
        assertSame(nativeText, text.getTextColors());
    }

    @Test public void iconHeldByTheNowBarLeaseIsLeftAlone() {
        iconOwned = true;
        answer(BLACK);
        assertEquals(0xffffffff, text.getCurrentTextColor());
        assertSame(nativeTint, icon.getImageTintList());
    }

    @Test public void noReadingKeepsNative() {
        // Capture unavailable: the sampler never answers. Nothing is guessed.
        nextPeriod();
        assertSame(nativeText, text.getTextColors());
        assertFalse(ink.swappedForTest());
    }

    @Test public void samplingIsBoundedByThePeriodNotByFrames() {
        int before = pending.size();
        long until = SystemClock.uptimeMillis() + 100;
        for (int i = 0; i < 50; i++) ink.sync(host, true);
        assertTrue(SystemClock.uptimeMillis() <= until);
        assertEquals("frames inside one period request no capture", before, pending.size());
    }

    @Test public void briefHideReshowsWithTheLastDecisionNoDarkFlash() {
        answer(BLACK);
        host.setVisibility(View.INVISIBLE);
        ink.sync(host, true);
        assertSame("hidden: native back", nativeText, text.getTextColors());
        host.setVisibility(View.VISIBLE);
        ink.sync(host, true);
        assertEquals("re-shown light before the fresh reading lands", 0xffffffff, text.getCurrentTextColor());
        answer(WALLPAPER);
        assertSame(nativeText, text.getTextColors());
    }

    @Test public void carriedDecisionDoesNotCrossOwners() {
        answer(BLACK);
        host.setVisibility(View.INVISIBLE);
        ink.sync(host, true);
        ink.owner(new Object());
        host.setVisibility(View.VISIBLE);
        ink.sync(host, true);
        assertSame(nativeText, text.getTextColors());
    }

    @Test public void settledDecisionSamplesLessOften() {
        for (int i = 0; i < LiveChipInk.STABLE_READINGS + 1; i++) { answer(BLACK); nextPeriod(); }
        answer(BLACK);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(LiveChipInk.PERIOD_MS + 10));
        assertTrue("no reading at the short period once settled", pending.isEmpty());
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(LiveChipInk.SETTLED_PERIOD_MS));
        assertFalse(pending.isEmpty());
        // A task change still reads at once.
        pending.clear();
        ink.backdropChanged();
        idle();
        assertFalse(pending.isEmpty());
    }
}
