package io.github.igorcv88.oneuiliquidglass.ui.keyboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

import io.github.igorcv88.oneuiliquidglass.hooks.keyboard.KeyboardSuggestionAnimator;

/**
 * Live visual 3x2 picker for Smooth Suggestion Animations (matching vortexnode/GboardSamsung):
 * - Interactive 3-word liquid-glass suggestion pill preview at top (tap to replay + auto-loop)
 * - 3x2 grid of live-animated style tiles: Soft wave, Bounce, Shrink pop, Zoom pop, Wobble, Slide wave
 */
public final class SmoothSuggestionsStudioView {
    private static final int ACCENT_PURPLE = 0xFF9C72E8;

    private final Context context;
    private final boolean dark;
    private final float density;
    private final IntSupplier getStyle;
    private final IntConsumer onSelectStyle;

    public final LinearLayout root;
    private final SuggestionStripPreview previewView;
    private final LinearLayout gridContainer;

    public SmoothSuggestionsStudioView(
            Context context,
            boolean dark,
            IntSupplier getStyle,
            IntConsumer onSelectStyle) {
        this.context = context;
        this.dark = dark;
        this.density = context.getResources().getDisplayMetrics().density;
        this.getStyle = getStyle;
        this.onSelectStyle = onSelectStyle;

        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        int padH = dp(4);
        root.setPadding(padH, dp(4), padH, dp(6));

        previewView = new SuggestionStripPreview(context, dark, getStyle);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64));
        pLp.bottomMargin = dp(14);
        root.addView(previewView, pLp);

        gridContainer = new LinearLayout(context);
        gridContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(gridContainer);

        rebuildGrid();
    }

    public void refresh() {
        rebuildGrid();
        previewView.triggerDemo();
    }

    private void rebuildGrid() {
        gridContainer.removeAllViews();
        int currentStyle = KeyboardSuggestionAnimator.normalizeStyle(getStyle.getAsInt());

        int cols = 3;
        int rows = 2;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (r > 0) rLp.topMargin = dp(10);

            for (int c = 0; c < cols; c++) {
                final int styleVal = r * cols + c;
                boolean selected = (styleVal == currentStyle);

                LinearLayout cell = new LinearLayout(context);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);

                StyleTileView tile = new StyleTileView(context, dark, styleVal, selected, styleVal);
                cell.addView(tile, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(76)));

                TextView caption = new TextView(context);
                caption.setText(KeyboardSuggestionAnimator.styleLabel(styleVal));
                caption.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                caption.setGravity(Gravity.CENTER);
                caption.setMaxLines(2);
                caption.setTextColor(selected
                        ? (dark ? 0xFFC4B5FD : 0xFF6D28D9)
                        : (dark ? 0xFFB0B7C3 : 0xFF4B5563));
                LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                capLp.topMargin = dp(4);
                cell.addView(caption, capLp);

                cell.setOnClickListener(v -> {
                    onSelectStyle.accept(styleVal);
                    rebuildGrid();
                    previewView.triggerDemo();
                });

                LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (c > 0) cellLp.leftMargin = dp(8);
                row.addView(cell, cellLp);
            }
            gridContainer.addView(row, rLp);
        }
    }

    private int dp(int v) {
        return Math.round(v * density);
    }

    private static final class SuggestionStripPreview extends View {
        private static final String[][] WORD_SETS = {
                {"jdhak", "urban", "udham"},
                {"hello", "world", "today"},
                {"liquid", "glass", "smooth"}
        };
        private final boolean dark;
        private final float density;
        private final IntSupplier getStyle;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF barRect = new RectF();
        private final RectF pillRect = new RectF();

        private int wordSetIndex = 0;
        private long animStartMs;

        private final Runnable autoLoop = new Runnable() {
            @Override public void run() {
                if (!isAttachedToWindow()) return;
                wordSetIndex = (wordSetIndex + 1) % WORD_SETS.length;
                animStartMs = SystemClock.uptimeMillis();
                invalidate();
                postDelayed(this, 1450L);
            }
        };

        SuggestionStripPreview(Context context, boolean dark, IntSupplier getStyle) {
            super(context);
            this.dark = dark;
            this.density = context.getResources().getDisplayMetrics().density;
            this.getStyle = getStyle;
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(14f * density);
            animStartMs = SystemClock.uptimeMillis();
        }

        void triggerDemo() {
            wordSetIndex = (wordSetIndex + 1) % WORD_SETS.length;
            animStartMs = SystemClock.uptimeMillis();
            invalidate();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            removeCallbacks(autoLoop);
            postDelayed(autoLoop, 500L);
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(autoLoop);
            super.onDetachedFromWindow();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                triggerDemo();
                performClick();
                return true;
            }
            return super.onTouchEvent(event);
        }

        @Override public boolean performClick() {
            return super.performClick();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (w <= 0f || h <= 0f) return;

            barRect.set(0f, 0f, w, h);
            float r = 18f * density;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(dark ? 0xFF141820 : 0xFFE9EEF6);
            canvas.drawRoundRect(barRect, r, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(density);
            paint.setColor(dark ? 0x22FFFFFF : 0x18000000);
            canvas.drawRoundRect(barRect, r, r, paint);

            int style = KeyboardSuggestionAnimator.normalizeStyle(getStyle.getAsInt());
            long elapsed = Math.max(0L, SystemClock.uptimeMillis() - animStartMs);
            String[] words = WORD_SETS[wordSetIndex];
            float slotW = w / 3f;
            boolean animating = false;

            for (int i = 0; i < 3; i++) {
                float delay = i * 35f;
                float t = Math.max(0f, Math.min(1f, (elapsed - delay) / 300f));
                if (t < 1f) animating = true;
                AnimState s = evalAnim(style, t, i, density);

                float cx = slotW * (i + 0.5f) + s.tx;
                float cy = h * 0.5f + s.ty;
                float pw = Math.min(slotW - 14f * density, Math.max(64f * density, textPaint.measureText(words[i]) + 28f * density));
                float ph = 34f * density;
                pillRect.set(-pw * 0.5f, -ph * 0.5f, pw * 0.5f, ph * 0.5f);

                canvas.save();
                canvas.translate(cx, cy);
                canvas.rotate(s.rot);
                canvas.scale(s.scale, s.scale);

                // Liquid-glass pill capsule
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(dark ? 0x66222834 : 0x99FFFFFF, s.alpha));
                canvas.drawRoundRect(pillRect, ph * 0.5f, ph * 0.5f, paint);

                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.2f * density);
                paint.setShader(new LinearGradient(pillRect.left, pillRect.top, pillRect.right, pillRect.bottom,
                        new int[] {
                                withAlpha(dark ? 0xCCFFFFFF : 0xFFFFFFFF, s.alpha),
                                withAlpha(0x28FFFFFF, s.alpha),
                                withAlpha(dark ? 0x77FFFFFF : 0xAAFFFFFF, s.alpha)
                        },
                        new float[] {0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(pillRect, ph * 0.5f, ph * 0.5f, paint);
                paint.setShader(null);

                textPaint.setColor(withAlpha(dark ? 0xFFF3F6FA : 0xFF111827, s.alpha));
                canvas.drawText(words[i], 0f, textPaint.getTextSize() * 0.35f, textPaint);
                canvas.restore();
            }
            if (animating) postInvalidateOnAnimation();
        }
    }

    private static final class StyleTileView extends View {
        private final boolean dark;
        private final int style;
        private final boolean selected;
        private final int index;
        private final float density;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF cardRect = new RectF();
        private final RectF chipRect = new RectF();
        private final Path checkPath = new Path();
        private long phaseOffsetMs;

        StyleTileView(Context context, boolean dark, int style, boolean selected, int index) {
            super(context);
            this.dark = dark;
            this.style = style;
            this.selected = selected;
            this.index = index;
            this.density = context.getResources().getDisplayMetrics().density;
            this.phaseOffsetMs = index * 180L;
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(13f * density);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (w <= 0f || h <= 0f) return;

            float pad = 1.5f * density;
            cardRect.set(pad, pad, w - pad, h - pad);
            float cr = 14f * density;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(dark ? 0xFF1B1F27 : 0xFFF1F5F9);
            canvas.drawRoundRect(cardRect, cr, cr, paint);

            if (selected) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2f * density);
                paint.setColor(ACCENT_PURPLE);
                canvas.drawRoundRect(cardRect, cr, cr, paint);
            }

            long loop = (SystemClock.uptimeMillis() + phaseOffsetMs) % 1600L;
            float t = Math.max(0f, Math.min(1f, loop / 360f));
            AnimState s = evalAnim(style, t, index, density);

            float cw = w * 0.64f;
            float ch = 28f * density;
            chipRect.set(-cw * 0.5f, -ch * 0.5f, cw * 0.5f, ch * 0.5f);

            canvas.save();
            canvas.translate(w * 0.5f + s.tx * 0.65f, h * 0.5f + s.ty * 0.65f);
            canvas.rotate(s.rot);
            canvas.scale(s.scale, s.scale);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(dark ? 0xFF2B3240 : 0xFFFFFFFF, s.alpha));
            canvas.drawRoundRect(chipRect, ch * 0.5f, ch * 0.5f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(density);
            paint.setColor(withAlpha(dark ? 0x66FFFFFF : 0x28000000, s.alpha));
            canvas.drawRoundRect(chipRect, ch * 0.5f, ch * 0.5f, paint);
            textPaint.setColor(withAlpha(dark ? 0xFFFFFFFF : 0xFF111827, s.alpha));
            canvas.drawText("Abc", 0f, textPaint.getTextSize() * 0.35f, textPaint);
            canvas.restore();

            if (selected) {
                float bs = 18f * density;
                RectF badge = new RectF(w - bs, 0f, w, bs);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(ACCENT_PURPLE);
                canvas.drawRoundRect(badge, 6f * density, 6f * density, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2f * density);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setColor(0xFFFFFFFF);
                checkPath.rewind();
                checkPath.moveTo(badge.left + bs * 0.28f, badge.top + bs * 0.52f);
                checkPath.lineTo(badge.left + bs * 0.44f, badge.top + bs * 0.69f);
                checkPath.lineTo(badge.left + bs * 0.74f, badge.top + bs * 0.34f);
                canvas.drawPath(checkPath, paint);
            }

            if (isAttachedToWindow()) {
                postInvalidateDelayed(loop < 380L ? 16L : 60L);
            }
        }
    }

    private static final class AnimState {
        float alpha = 1f, scale = 1f, tx = 0f, ty = 0f, rot = 0f;
    }

    private static AnimState evalAnim(int style, float t, int slot, float density) {
        AnimState s = new AnimState();
        float ease = 1f - (float) Math.pow(1f - t, 3);
        float overshoot = 1f + 2.2f * (float) Math.pow(t - 1f, 3) + 1.2f * (float) Math.pow(t - 1f, 2);
        switch (style) {
            case KeyboardSuggestionAnimator.STYLE_BOUNCE:
                s.alpha = 0.25f + 0.75f * ease;
                s.ty = -8.5f * density * (1f - overshoot);
                s.scale = 1.08f - 0.08f * overshoot;
                break;
            case KeyboardSuggestionAnimator.STYLE_SHRINK:
                s.alpha = 0.20f + 0.80f * ease;
                s.scale = 0.72f + 0.28f * overshoot;
                break;
            case KeyboardSuggestionAnimator.STYLE_GROW:
                s.alpha = 0.20f + 0.80f * ease;
                s.scale = 1.22f - 0.22f * overshoot;
                break;
            case KeyboardSuggestionAnimator.STYLE_TILT:
                s.alpha = 0.25f + 0.75f * ease;
                s.rot = ((slot % 2 == 0) ? -9f : 9f) * (1f - overshoot);
                s.scale = 0.88f + 0.12f * overshoot;
                break;
            case KeyboardSuggestionAnimator.STYLE_SLIDE:
                s.alpha = ease;
                s.tx = 10f * density * (1f - ease);
                break;
            case KeyboardSuggestionAnimator.STYLE_SOFT_WAVE:
            default:
                s.alpha = ease;
                s.scale = 0.86f + 0.14f * ease;
                s.ty = 3f * density * (1f - ease);
                break;
        }
        return s;
    }

    private static int withAlpha(int argb, float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, alpha)))));
        return (a << 24) | (argb & 0x00FFFFFF);
    }
}
