    private static final class GlassSlabDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipPath = new Path();
        private final RectF rect = new RectF();
        private Drawable blur;
        private int tintColor;
        private float topRadius;
        private boolean drawTopRim;
        private boolean dark;
        private int reflectionPct;
        private int rimPct;

        GlassSlabDrawable(Drawable blur, int tintColor, float topRadius, boolean drawTopRim,
                          boolean dark, int reflectionPct, int rimPct) {
            this.blur = blur;
            this.tintColor = tintColor;
            this.topRadius = topRadius;
            this.drawTopRim = drawTopRim;
            this.dark = dark;
            this.reflectionPct = reflectionPct;
            this.rimPct = rimPct;
            fillPaint.setStyle(Paint.Style.FILL);
            sheenPaint.setStyle(Paint.Style.FILL);
            rimPaint.setStyle(Paint.Style.STROKE);
            sepPaint.setStyle(Paint.Style.STROKE);
        }

        void update(Drawable blur, int tintColor, float topRadius, boolean drawTopRim,
                    boolean dark, int reflectionPct, int rimPct) {
            if (this.blur == blur && this.tintColor == tintColor && this.topRadius == topRadius
                    && this.drawTopRim == drawTopRim && this.dark == dark
                    && this.reflectionPct == reflectionPct && this.rimPct == rimPct) return;
            this.blur = blur;
            this.tintColor = tintColor;
            this.topRadius = topRadius;
            this.drawTopRim = drawTopRim;
            this.dark = dark;
            this.reflectionPct = reflectionPct;
            this.rimPct = rimPct;
            rebuild(getBounds());
            invalidateSelf();
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            rebuild(bounds);
        }

        private void rebuild(Rect b) {
            if (b.isEmpty()) return;
            rect.set(b);
            clipPath.rewind();
            clipPath.addRoundRect(rect,
                    new float[]{topRadius, topRadius, topRadius, topRadius, 0f, 0f, 0f, 0f},
                    Path.Direction.CW);
            fillPaint.setColor(tintColor);

            float sScale = reflectionPct / 100f;
            int sheenTop = Color.argb(Math.round((dark ? 72 : 110) * sScale), 255, 255, 255);
            int sheenMid = Color.argb(Math.round((dark ? 18 : 30) * sScale), 255, 255, 255);
            sheenPaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{sheenTop, sheenMid, 0x00000000}, new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));

            float rScale = rimPct / 100f;
            rimPaint.setStrokeWidth(Math.max(2f, topRadius * 0.05f));
            int rimTop = Color.argb(Math.round((dark ? 165 : 225) * rScale), 255, 255, 255);
            int rimMid = Color.argb(Math.round((dark ? 36 : 55) * rScale), 255, 255, 255);
            int rimBot = Color.argb(Math.round((dark ? 65 : 95) * rScale), 255, 255, 255);
            rimPaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{rimTop, rimMid, rimBot}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));

            sepPaint.setStrokeWidth(1.5f);
            sepPaint.setColor(dark ? 0x22000000 : 0x33000000);
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            if (blur != null) {
                try {
                    blur.setBounds(b);
                    blur.draw(canvas);
                } catch (Throwable ignored) {}
            }
            canvas.drawPath(clipPath, fillPaint);
            if (reflectionPct > 0) canvas.drawPath(clipPath, sheenPaint);
            if (drawTopRim) {
                canvas.drawPath(clipPath, sepPaint);
                if (rimPct > 0) canvas.drawPath(clipPath, rimPaint);
            }
        }

        @Override public void setAlpha(int alpha) { fillPaint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { fillPaint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
