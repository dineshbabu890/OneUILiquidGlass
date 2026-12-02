package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * End-to-end pass routing inside a fixture that reproduces the AOD 8.9.67.3 bodies of
 * ClockNonePaddingTextView.onDraw and NonePaddingTextView.onDraw. The router is called at the
 * same points as the device hooks (widget entry, onDraw boundaries, recorder primitive); the
 * pixels come from Skia. This is host evidence, not a physical validation.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ClockPassRoutingTest {
    private static final int W = 220, H = 140;
    private static final int TEXT_COLOR = Color.WHITE;
    private static final int SHADOW_COLOR = 0xff000000;

    @Test public void oemPaletteShaderBodyPassReceivesTheFillAndTheShadowPassStaysNative() {
        Widget baseline = widget(0).withPalette().withShadow();
        Bitmap nativeOut = baseline.render();
        Widget fill = widget(1).withPalette().withShadow();
        Bitmap filled = fill.render();

        // HEAD rejected every request here with reason=nativeShader.
        assertEquals(List.of(GlyphFill.Role.SHADOW, GlyphFill.Role.BODY), fill.roles);
        assertEquals("exactly the body primitive is replaced", List.of(false, true), fill.canvas.replaced);
        int[] body = fill.bodyPixel();
        assertTrue("native body is the red palette", isRed(nativeOut.getPixel(body[0], body[1])));
        int replaced = filled.getPixel(body[0], body[1]);
        assertFalse("fill is visibly distinct from the OEM palette", isRed(replaced));
        assertTrue("magenta diagnostic fill: " + Integer.toHexString(replaced),
                Color.red(replaced) > 180 && Color.green(replaced) < 60 && Color.blue(replaced) > 180);
        assertShadowOnlyPixelsEqual(fill, nativeOut, filled);
        assertNativePaintRestored(fill);
    }

    @Test public void singlePassTextViewShadowIsDrawnNativeAndTheBodyCopyDropsIt() {
        Widget baseline = widget(0).withTextViewShadow();
        Bitmap nativeOut = baseline.render();
        Widget fill = widget(1).withTextViewShadow();
        Bitmap filled = fill.render();

        assertEquals(List.of(GlyphFill.Role.SINGLE), fill.roles);
        // Native shadow+body first (untouched paint), then the body with the material and no shadow.
        assertEquals(List.of(false, true), fill.canvas.replaced);
        assertEquals(0f, fill.canvas.paints.get(1).getShadowLayerRadius(), 0f);
        assertTrue(fill.paint.getShadowLayerRadius() > 0f);
        assertFalse(isRed(filled.getPixel(fill.bodyPixel()[0], fill.bodyPixel()[1])));
        // HEAD kept the layer on the copy, so hwui tinted the shadow with the replacement shader.
        assertShadowOnlyPixelsEqual(fill, nativeOut, filled);
    }

    @Test public void glassUsesTheSameRouteAndTransmitsTheBackdropInsideTheGlyph() {
        Bitmap wallpaper = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        wallpaper.eraseColor(0xff20c040);
        Widget glass = widget(2).withPalette().withShadow();
        glass.material = (pass, paint, outline) -> {
            Path path = new Path();
            paint.getTextPath(glass.text, 0, glass.text.length(), 0f, 0f, path);
            GlyphGlass.Geometry geometry = GlyphGlass.rasterize(path);
            assertNotNull(geometry);
            android.graphics.RuntimeShader shader = GlyphGlass.create(geometry, wallpaper, W, H);
            android.graphics.Matrix toScreen = new android.graphics.Matrix();
            toScreen.setTranslate(glass.tx, glass.ty);
            assertTrue(GlyphGlass.position(shader, toScreen, new float[9]));
            return shader;
        };
        Bitmap out = glass.renderHardware();
        assertEquals(List.of(GlyphFill.Role.SHADOW, GlyphFill.Role.BODY), glass.roles);
        assertEquals(List.of(false, true), glass.canvas.replaced);
        assertTrue(glass.canvas.paints.get(1).getShader() instanceof android.graphics.RuntimeShader);
        int[] body = glass.bodyPixel();
        int pixel = out.getPixel(body[0], body[1]);
        assertTrue("transmitted backdrop, not the palette: " + Integer.toHexString(pixel),
                Color.green(pixel) > Color.red(pixel) + 40);
        assertNativePaintRestored(glass);
    }

    @Test public void glassReplacesTheSamsungBlurMaterialWithAnOpaqueBody() {
        Bitmap wallpaper = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        wallpaper.eraseColor(0xff20c040);
        Widget glass = widget(2).withPalette().withBlur();
        glass.material = glassMaterial(glass, wallpaper);
        Bitmap out = glass.renderHardware();
        // HEAD rejected this draw with reason=nativeBlur.
        assertEquals(List.of(false, true), glass.canvas.replaced);
        assertEquals(255, glass.canvas.paints.get(1).getAlpha());
        assertEquals("native Paint keeps the blur alpha", 127, glass.paint.getAlpha());
        int[] body = glass.bodyPixel();
        int pixel = out.getPixel(body[0], body[1]);
        assertEquals(255, Color.alpha(pixel));
        assertTrue(Integer.toHexString(pixel), Color.green(pixel) > Color.red(pixel) + 40);
    }

    @Test public void fillAndFallbackKeepTheSamsungBlurMaterial() {
        Widget fill = widget(1).withPalette().withBlur();
        fill.render();
        assertEquals("fill is not the glass material: native alpha kept", 127, fill.canvas.paints.get(1).getAlpha());

        Widget fallback = widget(2).withPalette().withBlur();
        fallback.material = (pass, paint, outline) -> null;   // backdrop unavailable
        fallback.render();
        assertEquals(List.of(false, false), fallback.canvas.replaced);
        assertEquals(127, fallback.canvas.paints.get(1).getAlpha());
        assertSame(fallback.palette, fallback.canvas.paints.get(1).getShader());
        assertNativePaintRestored(fallback);
    }

    @Test public void rapidToggleLeavesNoTransactionBehind() {
        Widget widget = widget(0).withPalette().withShadow();
        int[] modes = {2, 0, 1, 2, 0, 1, 1, 0};
        widget.material = (pass, paint, outline) -> pass.mode == 1 ? GlyphFill.diagnosticFill(90f)
                : new LinearGradient(0, 0, 1, 1, Color.GREEN, Color.GREEN, Shader.TileMode.CLAMP);
        for (int mode : modes) {
            widget.mode = mode;
            widget.roles.clear();
            int before = widget.canvas == null ? 0 : widget.canvas.replaced.size();
            widget.render();
            List<Boolean> frame = widget.canvas.replaced.subList(before, widget.canvas.replaced.size());
            assertEquals("mode " + mode, mode == 0 ? List.of(false, false) : List.of(false, true), frame);
            assertNull("no pass left on the thread", widget.router.active());
            assertNativePaintRestored(widget);
        }
    }

    @Test public void backdropAdmissionAndGlassComposeEndToEnd() {
        LockBackdropSourceTest.FakeEngine engine = new LockBackdropSourceTest.FakeEngine();
        engine.width = W;
        engine.height = H;
        LockBackdropSource source = new LockBackdropSource(Runnable::run, Runnable::run, null,
                new LockBackdropSourceTest.Events());
        source.attach(engine);
        source.setEnabled(true);
        source.current();
        engine.visible = false;                                // the fourth run's engineHidden state
        LockBackdropSource.Frame frame = source.current();
        assertNotNull(frame);
        assertNull(LockBackdropSourceTest.admit(frame, source.engine(), true, true, W, H));
        Widget glass = widget(2).withPalette().withBlur();
        glass.material = glassMaterial(glass, frame.bitmap().getConfig() == Bitmap.Config.HARDWARE
                ? frame.bitmap().copy(Bitmap.Config.ARGB_8888, false) : frame.bitmap());
        Bitmap out = glass.renderHardware();
        assertEquals(List.of(false, true), glass.canvas.replaced);
        // FakeEngine paints yellow on the left half: the "1" at x=20..70 transmits it, opaque.
        int[] body = glass.bodyPixel();
        int pixel = out.getPixel(body[0], body[1]);
        assertEquals(255, Color.alpha(pixel));
        assertTrue("yellow wallpaper through the glyph: " + Integer.toHexString(pixel),
                Color.red(pixel) > 150 && Color.green(pixel) > 150 && Color.blue(pixel) < 140);
    }

    private static GlyphRouter.Material glassMaterial(Widget widget, Bitmap wallpaper) {
        return (pass, paint, outline) -> {
            Path path = new Path();
            paint.getTextPath(widget.text, 0, widget.text.length(), 0f, 0f, path);
            GlyphGlass.Geometry geometry = GlyphGlass.rasterize(path);
            android.graphics.RuntimeShader shader = GlyphGlass.create(geometry, wallpaper, W, H);
            android.graphics.Matrix toScreen = new android.graphics.Matrix();
            toScreen.setTranslate(widget.tx, widget.ty);
            assertTrue(GlyphGlass.position(shader, toScreen, new float[9]));
            return shader;
        };
    }

    @Test public void strokedOutlineModeTargetsOnlyTheNativePath() {
        Widget fill = widget(1).withPalette().withShadow();
        fill.stroked = true;
        fill.render();
        assertEquals(List.of(false, true), fill.canvas.replaced);
        assertEquals(List.of("path", "path"), fill.canvas.kinds);
        assertEquals(Paint.Style.FILL_AND_STROKE, fill.canvas.paints.get(1).getStyle());
    }

    @Test public void operationsOutsideTheTargetStayUntouched() {
        Widget fill = widget(1).withPalette();
        fill.extra = canvas -> {
            Paint date = new Paint(Paint.ANTI_ALIAS_FLAG);
            date.setColor(Color.YELLOW);
            fill.hooks.drawText(canvas, "Mon", 0f, 0f, date);           // another Paint, same canvas
            fill.hooks.drawText(canvas, fill.text, 3f, 0f, fill.paint); // same Paint, not the body origin
            Canvas other = new Canvas(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888));
            int before = fill.hooks.replaced.size();
            fill.hooks.drawText(other, fill.text, 0f, 0f, fill.paint);  // same Paint, other canvas
            assertEquals(List.of(false), fill.hooks.replaced.subList(before, before + 1));
        };
        fill.render();
        // Three extra calls precede the body primitive of each pass: none of them is replaced.
        assertEquals(List.of(false, false, false, false, false, false, false, true), fill.canvas.replaced);
    }

    @Test public void foreignShaderAndUntrackedShaderKeepTheNativeBody() {
        Widget fill = widget(1).withPalette();
        fill.beforePass = () -> fill.paint.setShader(
                new LinearGradient(0, 0, 0, 1, Color.BLACK, Color.WHITE, Shader.TileMode.CLAMP));
        fill.render();
        assertEquals(List.of(GlyphFill.Role.SHADOW, GlyphFill.Role.FOREIGN_SHADER), fill.roles);
        assertFalse(fill.canvas.replaced.contains(true));

        Widget untracked = widget(1).withPalette();
        untracked.trackWidget = false;
        untracked.render();
        assertEquals(List.of(GlyphFill.Role.UNTRACKED, GlyphFill.Role.UNTRACKED), untracked.roles);
        assertFalse(untracked.canvas.replaced.contains(true));
    }

    @Test public void disabledModeLeavesEveryPassNative() {
        Widget off = widget(0).withPalette().withShadow();
        off.render();
        assertEquals(List.of(false, false), off.canvas.replaced);
        assertNativePaintRestored(off);
    }

    // ---------------------------------------------------------------------------------------

    private static boolean isRed(int c) {
        return Color.red(c) > 200 && Color.green(c) < 60 && Color.blue(c) < 60;
    }

    private static void assertNativePaintRestored(Widget w) {
        assertSame("OEM shader object restored on the widget Paint", w.palette, w.paint.getShader());
        assertEquals(0f, w.paint.getShadowLayerRadius(), 0f);
        assertEquals(w.typeface, w.paint.getTypeface());
        assertEquals(Paint.Style.FILL, w.stroked ? Paint.Style.FILL : w.paint.getStyle());
        for (Paint p : w.canvas.paints) assertNotNull(p);
    }

    /** Pixels covered by the shadow but outside the glyph body are byte-identical. */
    private static void assertShadowOnlyPixelsEqual(Widget w, Bitmap a, Bitmap b) {
        Bitmap mask = w.bodyMask();
        int compared = 0;
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                if (Color.alpha(mask.getPixel(x, y)) != 0 || Color.alpha(a.getPixel(x, y)) == 0) continue;
                assertEquals("shadow pixel " + x + "," + y, a.getPixel(x, y), b.getPixel(x, y));
                compared++;
            }
        }
        assertTrue("fixture must contain shadow-only pixels", compared > 50);
    }

    private static Widget widget(int mode) {
        return new Widget(mode);
    }

    interface CanvasStep { void run(Canvas canvas); }

    /** AOD 8.9.67.3 ClockNonePaddingTextView + NonePaddingTextView draw bodies (nonePaddingMode). */
    static final class Widget {
        final GlyphRouter router = new GlyphRouter();
        int mode;
        boolean nativeBlur;
        final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        final Typeface typeface = Typeface.DEFAULT_BOLD;
        final String text = "12";
        final Path outline = new Path();
        final float tx = 20f, ty = 100f;
        final List<GlyphFill.Role> roles = new ArrayList<>();
        Shader palette;
        int textColor = TEXT_COLOR;
        float shadowRadius;
        boolean stroked;
        boolean trackWidget = true;
        Runnable beforePass;
        CanvasStep extra;
        final Recorder hooks = new Recorder(this);
        final Recorder canvas = hooks;
        GlyphRouter.Material material;

        Widget(int mode) {
            this.mode = mode;
            paint.setTypeface(typeface);
            paint.setTextSize(90f);
            paint.setColor(TEXT_COLOR);
            material = (pass, nativePaint, path) -> GlyphFill.diagnosticFill(nativePaint.getTextSize());
        }

        Widget withPalette() {
            // cj1.r0: palette LinearGradient, paint colour -1.
            palette = new LinearGradient(0, -90, 0, 0, Color.RED, Color.RED, Shader.TileMode.CLAMP);
            paint.setColor(-1);
            paint.setShader(palette);
            return this;
        }

        /** ClockBlurManager.applyAnimatedAlpha(127) over a SemBlurInfo host: half-alpha body. */
        Widget withBlur() {
            nativeBlur = true;
            textColor = Color.argb(127, 255, 255, 255);
            return this;
        }

        Widget withShadow() {
            shadowRadius = 3f;
            return this;
        }

        Widget withTextViewShadow() {
            shadowRadius = 3f;
            paint.setShadowLayer(shadowRadius, 0f, 9f, SHADOW_COLOR);
            textColor = Color.RED;
            return this;
        }

        Bitmap render() {
            Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            clockOnDraw(new Canvas(out));
            return out;
        }

        /** RuntimeShader needs hwui: record into a RenderNode and draw it on the GPU path. */
        Bitmap renderHardware() {
            return HardwareRender.render(W, H, this::clockOnDraw);
        }

        int[] bodyPixel() {
            // Centre of the vertical stem of "1".
            Path path = new Path();
            Paint probe = new Paint(paint);
            probe.setShader(null);
            probe.getTextPath(text, 0, 1, tx, ty, path);
            android.graphics.RectF box = new android.graphics.RectF();
            path.computeBounds(box, true);
            return new int[] {(int) (box.right - box.width() * .22f), (int) box.centerY()};
        }

        Bitmap bodyMask() {
            Bitmap mask = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Paint probe = new Paint(paint);
            probe.setShader(null);
            probe.clearShadowLayer();
            probe.setColor(Color.BLACK);
            probe.setStyle(Paint.Style.FILL_AND_STROKE);
            probe.setStrokeWidth(3f); // excludes the antialiased body rim from the shadow comparison
            new Canvas(mask).drawText(text, tx, ty, probe);
            return mask;
        }

        // ClockNonePaddingTextView.onDraw
        void clockOnDraw(Canvas c) {
            GlyphFill.Scope previous = null;
            boolean tracked = mode != 0 && trackWidget;
            if (tracked) previous = router.enterWidget(this, paint);
            try {
                Shader shader = paint.getShader();
                if (shader != null) {
                    paint.setShadowLayer(shadowRadius, 0f, 9f, SHADOW_COLOR);
                    paint.setShader(null);
                    noneOnDraw(c);
                    paint.clearShadowLayer();
                    paint.setShader(shader);
                }
                if (beforePass != null) beforePass.run();
                noneOnDraw(c);
            } finally {
                if (tracked) router.exitWidget(previous);
            }
        }

        // NonePaddingTextView.onDraw, nonePaddingMode branch
        void noneOnDraw(Canvas c) {
            GlyphRouter.Pass pass = null;
            if (mode != 0) {
                GlyphFill.Role role = router.role(this, paint);
                roles.add(role);
                String rejection = GlyphFill.drawRejection(mode, true, true, nativeBlur, role);
                pass = router.begin(this, c, paint, role, rejection == null ? mode : 0);
                pass.opaque = pass.mode == 2 && nativeBlur;
            }
            try {
                if (paint.getShader() == null) paint.setColor(textColor);
                c.save();
                c.translate(tx, ty);
                if (extra != null) extra.run(c);
                if (stroked) {
                    paint.setStyle(Paint.Style.FILL_AND_STROKE);
                    paint.setStrokeWidth(.5f);
                    paint.getTextPath(text, 0, text.length(), 0f, 0f, outline);
                    hooks.drawPath(c, outline, paint);
                } else {
                    hooks.drawText(c, text, 0f, 0f, paint);
                }
                c.restore();
            } finally {
                if (pass != null) router.end(pass);
            }
        }
    }

    /** Stands in for the BaseRecordingCanvas.drawText/drawPath hooks: route, then the real call. */
    static final class Recorder {
        final Widget widget;
        final List<Boolean> replaced = new ArrayList<>();
        final List<Paint> paints = new ArrayList<>();
        final List<String> kinds = new ArrayList<>();

        Recorder(Widget widget) {
            this.widget = widget;
        }

        void drawText(Canvas c, String text, float x, float y, Paint paint) {
            Paint replacement = route(c, paint, false, null, x, y, () -> c.drawText(text, x, y, paint));
            record("text", paint, replacement);
            c.drawText(text, x, y, replacement == null ? paint : replacement);
        }

        void drawPath(Canvas c, Path path, Paint paint) {
            Paint replacement = route(c, paint, true, path, 0f, 0f, () -> c.drawPath(path, paint));
            record("path", paint, replacement);
            c.drawPath(path, replacement == null ? paint : replacement);
        }

        private void record(String kind, Paint paint, Paint replacement) {
            replaced.add(replacement != null);
            paints.add(replacement == null ? new Paint(paint) : replacement);
            kinds.add(kind);
        }

        private Paint route(Canvas c, Paint paint, boolean path, Path arg, float x, float y, Runnable nativeDraw) {
            try {
                return widget.router.primitive(c, paint, path, arg, x, y, widget.stroked, widget.outline,
                        widget.material, () -> {
                            nativeDraw.run();
                            record(path ? "path" : "text", paint, null);
                        });
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }
    }
}
