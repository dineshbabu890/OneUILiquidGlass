package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.VectorDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import com.android.systemui.statusbar.phone.ongoingactivity.OngoingActivityData;
import com.android.systemui.statusbar.phone.ongoingactivity.OngoingActivityDataHelper;
import com.android.systemui.statusbar.phone.ongoingactivity.ongoingchip.OngoingChipAdapter;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/** P0.2: foreground polarity handoff across collapsed chip, dummy morph capsule, and expanded card. */
@RunWith(RobolectricTestRunner.class) @Config(sdk = 34)
public class LiveForegroundHandoffTest {
    private static final int ID_DUMMY_LAYOUT = 0x7f0a2101;
    private static final int ID_DUMMY_ICON = 0x7f0a2102;
    private static final int ID_CHIP_ICON = 0x7f0a2103;

    private Env env;
    private LiveGlass glass;
    private LiveForegroundHandoff handoff;
    private LiveChipHooks chips;
    private LiveCardHooks cards;
    private Activity activity;

    @Before public void setUp() {
        NativeIds.clearForTest();
        env = new Env();
        glass = env.glass();
        handoff = new LiveForegroundHandoff();
        chips = new LiveChipHooks(glass, handoff);
        chips.setLocator(OngoingDataSource.of(OngoingActivityDataHelper.class)::at);
        cards = new LiveCardHooks(glass, handoff);
        cards.setHelper(OngoingDataSource.of(OngoingActivityDataHelper.class));
        OngoingActivityDataHelper.reset();
        activity = Robolectric.buildActivity(Activity.class).setup().get();
    }

    private Resources namedResources() {
        Resources base = activity.getResources();
        return new Resources(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration()) {
            @Override public String getResourceEntryName(int resid) {
                if (resid == ID_DUMMY_LAYOUT) return "pip_dummy_chip_layout";
                if (resid == ID_DUMMY_ICON) return "dummy_capsule_item_app_icon";
                if (resid == ID_CHIP_ICON) return "capsule_item_app_icon";
                return super.getResourceEntryName(resid);
            }
            @Override public String getResourcePackageName(int resid) {
                if (resid == ID_DUMMY_LAYOUT || resid == ID_DUMMY_ICON || resid == ID_CHIP_ICON) {
                    return "com.android.systemui";
                }
                return super.getResourcePackageName(resid);
            }
        };
    }

    @Test public void handoffIsScopedByNotificationIdentityAndPrefersRecentCardDecision() {
        OngoingActivityData a = new OngoingActivityData("com.example.app", false);
        OngoingActivityData b = new OngoingActivityData("com.other.app", false);
        String keyA = LiveForegroundHandoff.identityKey(a);
        String keyB = LiveForegroundHandoff.identityKey(b);
        assertNotNull(keyA);
        assertNotNull(keyB);
        assertNotEquals(keyA, keyB);

        // White status bar ink (dark backdrop) recorded on chip A.
        handoff.recordChip(keyA, 0xedffffff);
        assertEquals(Boolean.FALSE, handoff.seedForCard(keyA));
        assertEquals(Integer.valueOf(0xedffffff), handoff.dummyCapsuleInk(keyA));
        assertNull("different notification identity must never inherit chip A's ink",
                handoff.seedForCard(keyB));
        assertNull(handoff.dummyCapsuleInk(keyB));

        // Card A samples a light backdrop -> recent card decision wins over chip A for brief detach/reattach.
        handoff.recordCard(keyA, true);
        assertEquals(Boolean.TRUE, handoff.seedForCard(keyA));
        assertEquals(Integer.valueOf(0xff252525), handoff.dummyCapsuleInk(keyA));
        assertNull(handoff.seedForCard(keyB));
    }

    @Test public void chipToCardHandoffSyncsDummyCapsuleAndRestoresOnRecycleOrDisable() {
        OngoingActivityData a = new OngoingActivityData("com.rosan.installer.x.revived", false);
        OngoingActivityData b = new OngoingActivityData("com.example.other", false);
        OngoingActivityDataHelper.add(a);
        OngoingActivityDataHelper.add(b);

        Resources named = namedResources();
        FrameLayout windowRoot = new FrameLayout(activity);
        View clock = new View(activity);
        windowRoot.addView(clock);

        // 1. Bind collapsed chip for notification A with white status bar ink.
        OngoingChipAdapter chipAdapter = new OngoingChipAdapter();
        FrameLayout chipView = new FrameLayout(activity);
        windowRoot.addView(chipView);
        activity.setContentView(windowRoot);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        chips.statusInk(clock, 0xedffffff, true);
        RecyclerView.ViewHolder holder = new RecyclerView.ViewHolder(chipView);
        chips.bindStart(chipAdapter, holder, 0);
        chipAdapter.onBindViewHolder(holder, 0);
        chips.chipBackground(chipAdapter, chipView);
        chips.bindEnd(chipAdapter, holder, false);

        // 2. Build expanded card tree with stack_expand_contents + pip_dummy_chip_layout.
        FrameLayout cardRoot = new FrameLayout(activity);
        FrameLayout fill = new FrameLayout(activity);
        fill.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        fill.setBackground(new GradientDrawable());
        cardRoot.addView(fill);

        FrameLayout dummyLayout = new FrameLayout(activity) {
            @Override public Resources getResources() { return named; }
        };
        dummyLayout.setId(ID_DUMMY_LAYOUT);
        LinearLayout dummyInner = new LinearLayout(activity);
        ImageView dummyIcon = new ImageView(activity) {
            @Override public Resources getResources() { return named; }
        };
        dummyIcon.setId(ID_DUMMY_ICON);
        dummyIcon.setImageDrawable(new VectorDrawable());
        ColorStateList nativeDark = ColorStateList.valueOf(0xff252525);
        dummyIcon.setImageTintList(nativeDark);
        TextView dummyLabel = new TextView(activity);
        dummyLabel.setTextColor(0xff252525);
        TextView dummySemantic = new TextView(activity);
        dummySemantic.setTextColor(0xffe53935);
        dummyInner.addView(dummyIcon);
        dummyInner.addView(dummyLabel);
        dummyInner.addView(dummySemantic);
        dummyLayout.addView(dummyInner);
        cardRoot.addView(dummyLayout);
        windowRoot.addView(cardRoot);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AtomicReference<String> seenIdentity = new AtomicReference<>();
        cards.setContrast((root, host, shown, icon, identityKey) -> {
            seenIdentity.set(identityKey);
            return shown;
        });

        Object fakeAdapter = new Object();
        cards.cardBound(fakeAdapter, cardRoot, 0);

        assertEquals(LiveForegroundHandoff.identityKey(a), seenIdentity.get());
        assertNotNull(dummyIcon.getImageTintList());
        assertEquals("dummy capsule icon inherits chip white ink before visibility",
                0xedffffff, dummyIcon.getImageTintList().getDefaultColor());
        assertEquals("dummy capsule neutral text inherits chip white ink",
                0xedffffff, dummyLabel.getCurrentTextColor());
        assertEquals("semantic red text in dummy capsule stays untouched",
                0xffe53935, dummySemantic.getCurrentTextColor());

        // 3. Recycling cardRoot to notification B (no handoff recorded) restores native colors instead of leaking A's ink.
        cards.cardBound(fakeAdapter, cardRoot, 1);
        assertEquals(LiveForegroundHandoff.identityKey(b), seenIdentity.get());
        assertSame(nativeDark, dummyIcon.getImageTintList());
        assertEquals(0xff252525, dummyLabel.getCurrentTextColor());

        // 4. Rebind back to A, then disable CARD glass -> exact native restoration.
        cards.cardBound(fakeAdapter, cardRoot, 0);
        assertEquals(0xedffffff, dummyIcon.getImageTintList().getDefaultColor());
        env.on.remove(LiveSurface.CARD);
        glass.refresh(LiveSurface.CARD);
        assertSame(nativeDark, dummyIcon.getImageTintList());
        assertEquals(0xff252525, dummyLabel.getCurrentTextColor());
        assertEquals(0xffe53935, dummySemantic.getCurrentTextColor());
        NativeIds.clearForTest();
    }
}
