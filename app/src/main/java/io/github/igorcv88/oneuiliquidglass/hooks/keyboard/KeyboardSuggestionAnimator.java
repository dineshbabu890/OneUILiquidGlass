package io.github.igorcv88.oneuiliquidglass.hooks.keyboard;

import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

/**
 * Selectable Keys Cafe-inspired GPU micro-animations for suggestion words in the keyboard top strip.
 * Zero layout mutations and zero touch interception.
 *
 * <p>Adapted from vortexnode/GboardSamsung ({@code GboardSmoothSuggestionsRuntime}).</p>
 */
public final class KeyboardSuggestionAnimator {
    public static final int STYLE_SOFT_WAVE = 0;
    public static final int STYLE_BOUNCE = 1;
    public static final int STYLE_SHRINK = 2;
    public static final int STYLE_GROW = 3; // Zoom pop (selected in reference screenshot)
    public static final int STYLE_TILT = 4; // Wobble
    public static final int STYLE_SLIDE = 5; // Slide wave

    public static final int STYLE_COUNT = 6;
    public static final boolean DEF_ENABLED = true;
    public static final int DEF_STYLE = STYLE_GROW;

    static final long ANIMATION_DURATION_MS = 290L;
    static final long STAGGER_STEP_MS = 30L;
    static final float START_ALPHA = 0.0f;
    static final float START_SCALE = 0.86f;
    static final float SLIDE_DP = 2.0f;

    private static final int TAG_LAST_CANDIDATE_TEXT = 0x6f6c1901;
    private static volatile Interpolator iosSpring;
    private static volatile OvershootInterpolator springBounce;
    private static volatile OvershootInterpolator springPop;

    private KeyboardSuggestionAnimator() {}

    public static int normalizeStyle(int raw) {
        return raw >= 0 && raw < STYLE_COUNT ? raw : DEF_STYLE;
    }

    public static String styleLabel(int style) {
        switch (normalizeStyle(style)) {
            case STYLE_SOFT_WAVE: return "Soft wave";
            case STYLE_BOUNCE: return "Bounce";
            case STYLE_SHRINK: return "Shrink pop";
            case STYLE_GROW: return "Zoom pop";
            case STYLE_TILT: return "Wobble";
            case STYLE_SLIDE: return "Slide wave";
            default: return "Zoom pop";
        }
    }

    private static Interpolator iosSpring() {
        Interpolator cached = iosSpring;
        if (cached == null) {
            cached = new PathInterpolator(0.16f, 1.0f, 0.28f, 1.0f);
            iosSpring = cached;
        }
        return cached;
    }

    private static OvershootInterpolator springBounce() {
        OvershootInterpolator cached = springBounce;
        if (cached == null) {
            cached = new OvershootInterpolator(2.2f);
            springBounce = cached;
        }
        return cached;
    }

    private static OvershootInterpolator springPop() {
        OvershootInterpolator cached = springPop;
        if (cached == null) {
            cached = new OvershootInterpolator(2.4f);
            springPop = cached;
        }
        return cached;
    }

    /** Animates a suggestion chip/pill view whenever its visible word text changes. */
    public static void animateIfChanged(View target, String word, boolean enabled, int styleRaw, int slotIdx) {
        if (target == null) return;
        try {
            if (!enabled) {
                resetState(target);
                return;
            }
            String text = word != null ? word.trim() : extractCandidateText(target);
            Object previous = target.getTag(TAG_LAST_CANDIDATE_TEXT);
            if (text == null || text.isEmpty()) {
                target.setTag(TAG_LAST_CANDIDATE_TEXT, null);
                resetState(target);
                return;
            }
            if (text.equals(previous)) return;
            target.setTag(TAG_LAST_CANDIDATE_TEXT, text);
            if (!target.isAttachedToWindow() || target.getWidth() <= 0) return;

            int style = normalizeStyle(styleRaw);
            int slot = Math.max(0, slotIdx);
            long delayMs = Math.min(slot, 3) * STAGGER_STEP_MS;
            float density = target.getResources().getDisplayMetrics().density;

            target.animate().cancel();
            target.setPivotX(target.getWidth() * 0.5f);
            target.setPivotY(target.getHeight() * 0.6f);
            target.setAlpha(1f);
            target.setScaleX(1f);
            target.setScaleY(1f);
            target.setTranslationX(0f);
            target.setTranslationY(0f);
            target.setRotation(0f);

            switch (style) {
                case STYLE_BOUNCE:
                    target.setAlpha(0.25f);
                    target.setTranslationY(-8.5f * density);
                    target.setScaleX(1.08f);
                    target.setScaleY(1.08f);
                    target.animate()
                            .alpha(1f)
                            .translationY(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setStartDelay(delayMs)
                            .setDuration(300L)
                            .setInterpolator(springBounce())
                            .start();
                    break;
                case STYLE_SHRINK:
                    target.setAlpha(0.20f);
                    target.setScaleX(0.72f);
                    target.setScaleY(0.72f);
                    target.animate()
                            .alpha(1f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setStartDelay(delayMs)
                            .setDuration(290L)
                            .setInterpolator(springPop())
                            .start();
                    break;
                case STYLE_GROW:
                    target.setAlpha(0.20f);
                    target.setScaleX(1.22f);
                    target.setScaleY(1.22f);
                    target.animate()
                            .alpha(1f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setStartDelay(delayMs)
                            .setDuration(290L)
                            .setInterpolator(springBounce())
                            .start();
                    break;
                case STYLE_TILT: {
                    float angle = (slot % 2 == 0) ? -9f : 9f;
                    target.setAlpha(0.25f);
                    target.setRotation(angle);
                    target.setScaleX(0.88f);
                    target.setScaleY(0.88f);
                    target.animate()
                            .alpha(1f)
                            .rotation(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setStartDelay(delayMs)
                            .setDuration(310L)
                            .setInterpolator(springPop())
                            .start();
                    break;
                }
                case STYLE_SLIDE:
                    target.setAlpha(0f);
                    target.setTranslationX(10f * density);
                    target.animate()
                            .alpha(1f)
                            .translationX(0f)
                            .setStartDelay(delayMs)
                            .setDuration(290L)
                            .setInterpolator(iosSpring())
                            .start();
                    break;
                case STYLE_SOFT_WAVE:
                default:
                    target.setAlpha(START_ALPHA);
                    target.setScaleX(START_SCALE);
                    target.setScaleY(START_SCALE);
                    target.setTranslationY(SLIDE_DP * density);
                    target.animate()
                            .alpha(1f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .translationY(0f)
                            .setStartDelay(delayMs)
                            .setDuration(ANIMATION_DURATION_MS)
                            .setInterpolator(iosSpring())
                            .start();
                    break;
            }
        } catch (Throwable ignored) {}
    }

    public static String extractCandidateText(View view) {
        if (view instanceof TextView) {
            TextView tv = (TextView) view;
            if (tv.getVisibility() == View.VISIBLE) {
                CharSequence cs = tv.getText();
                if (cs != null && cs.length() > 0) return cs.toString().trim();
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                String found = extractCandidateText(group.getChildAt(i));
                if (found != null && !found.isEmpty()) return found;
            }
        }
        return null;
    }

    public static void resetState(View view) {
        if (view == null) return;
        if (view.getAlpha() < 0.99f || view.getScaleX() < 0.99f || view.getScaleX() > 1.01f
                || view.getTranslationY() != 0f || view.getTranslationX() != 0f
                || view.getRotation() != 0f) {
            view.animate().cancel();
            view.setAlpha(1f);
            view.setScaleX(1f);
            view.setScaleY(1f);
            view.setTranslationX(0f);
            view.setTranslationY(0f);
            view.setRotation(0f);
        }
    }
}
