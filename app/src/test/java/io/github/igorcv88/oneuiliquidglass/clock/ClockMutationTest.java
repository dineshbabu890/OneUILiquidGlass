package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ClockMutationTest {
    @Test public void admitsDirectRecorderButKeepsNativeOwnersForUnsupportedStates() {
        GlyphFill.Role single = GlyphFill.Role.SINGLE;
        assertNull(GlyphFill.drawRejection(1, true, true, true, single));
        // Fourth physical run: 30 glass requests with Samsung blur on were all rejected here.
        assertNull(GlyphFill.drawRejection(2, true, true, true, single));
        assertNull(GlyphFill.drawRejection(2, true, true, true, GlyphFill.Role.BODY));
        // The OEM palette shader no longer excludes the clock: its body pass is admitted.
        assertNull(GlyphFill.drawRejection(1, true, true, false, GlyphFill.Role.BODY));
        assertNull(GlyphFill.drawRejection(2, true, true, false, GlyphFill.Role.BODY));
        assertEquals("foreignShader", GlyphFill.drawRejection(1, true, true, false, GlyphFill.Role.FOREIGN_SHADER));
        assertEquals("untrackedWidget", GlyphFill.drawRejection(1, true, true, false, GlyphFill.Role.UNTRACKED));
        assertEquals("textLayout", GlyphFill.drawRejection(1, true, false, false, single));
        assertEquals("recordingCanvas", GlyphFill.drawRejection(1, false, true, false, single));
    }

    @Test public void classifiesTheOemShadowAndBodyPassesByShaderIdentity() {
        Object view = new Object();
        Shader palette = new LinearGradient(0, 0, 0, 10, Color.RED, Color.YELLOW, Shader.TileMode.CLAMP);
        GlyphFill.Scope scope = new GlyphFill.Scope(view, palette, null);
        assertEquals(GlyphFill.Role.SHADOW, GlyphFill.role(scope, view, null, true));
        assertEquals(GlyphFill.Role.BODY, GlyphFill.role(scope, view, palette, false));
        assertEquals(GlyphFill.Role.FOREIGN_SHADER, GlyphFill.role(scope, view, palette, true));
        assertEquals(GlyphFill.Role.FOREIGN_SHADER, GlyphFill.role(scope, view,
                new LinearGradient(0, 0, 0, 10, Color.RED, Color.YELLOW, Shader.TileMode.CLAMP), false));
        assertEquals(GlyphFill.Role.SINGLE, GlyphFill.role(new GlyphFill.Scope(view, null, null), view, null, false));
        assertEquals(GlyphFill.Role.FOREIGN_SHADER,
                GlyphFill.role(new GlyphFill.Scope(view, null, null), view, palette, false));
        // Without the widget entry even a shader-free pass may be the OEM shadow pass.
        assertEquals(GlyphFill.Role.UNTRACKED, GlyphFill.role(null, view, null, true));
        assertEquals(GlyphFill.Role.UNTRACKED, GlyphFill.role(null, view, palette, false));
        // A scope captured for another slot never leaks into this one.
        assertEquals(GlyphFill.Role.UNTRACKED, GlyphFill.role(scope, new Object(), palette, false));
        assertFalse(GlyphFill.owned(GlyphFill.Role.SHADOW));
        assertTrue(GlyphFill.owned(GlyphFill.Role.BODY));
    }

    @Test public void substitutesOnlyTheExactCanvasAndPaintWithoutMutatingNativeState() {
        Object canvas = new Object();
        Paint nativePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        nativePaint.setStyle(Paint.Style.FILL_AND_STROKE);
        nativePaint.setStrokeWidth(.5f);
        nativePaint.setTypeface(Typeface.DEFAULT_BOLD);
        nativePaint.setAlpha(150);

        assertTrue(GlyphFill.matches(canvas, canvas, nativePaint, nativePaint));
        assertFalse(GlyphFill.matches(canvas, new Object(), nativePaint, nativePaint));
        assertFalse(GlyphFill.matches(canvas, canvas, nativePaint, new Paint()));
        assertNull(GlyphFill.paintRejection(nativePaint, true));
        assertEquals("paintStyle", GlyphFill.paintRejection(nativePaint, false));

        Shader shader = new LinearGradient(0, 0, 10, 0, Color.RED, Color.BLUE, Shader.TileMode.CLAMP);
        Paint replacement = GlyphFill.withShader(nativePaint, shader);
        assertNotSame(nativePaint, replacement);
        assertSame(shader, replacement.getShader());
        assertNull(nativePaint.getShader());
        assertSame(nativePaint.getTypeface(), replacement.getTypeface());
        assertEquals(nativePaint.getAlpha(), replacement.getAlpha());
        assertEquals(nativePaint.getStrokeWidth(), replacement.getStrokeWidth(), 0);
        assertEquals(nativePaint.getStyle(), replacement.getStyle());
        assertEquals("existingShader", GlyphFill.paintRejection(replacement, true));
        assertNull(GlyphFill.paintRejection(replacement, true, shader));
    }

    @Test public void movesTheFlatOneUiSansFamilyToTheRoundHegtFileAndLeavesThatFileNative() {
        // AOD 8.9.67.3 g0: rl2.u -> slot 801/802 (OneUISansClockHRd), rl2.t -> 804/805 (9_One_Stretch_Clock_H).
        // HEAD mapped 0/800/801 to 801, i.e. the file those clocks already draw.
        for (int start : new int[] {0, 800, 801, 802}) {
            assertEquals(804, AdaptiveClock.roundedType(start, false));
            assertEquals(805, AdaptiveClock.roundedType(start, true));
        }
        for (int start : new int[] {803, 804, 805}) {
            assertEquals(AdaptiveClock.SAME_FAMILY, AdaptiveClock.roundedType(start, false));
            assertEquals(AdaptiveClock.SAME_FAMILY, AdaptiveClock.roundedType(start, true));
        }
        // Seventh device run: 503 and 814 were rejected "fontType"; Apple style now applies to them.
        for (int start : new int[] {503, 814, 812, 700}) {
            assertEquals(804, AdaptiveClock.roundedType(start, false));
            assertEquals(805, AdaptiveClock.roundedType(start, true));
        }
        // A downloaded font file in the stretch family is replaced too (its data is rebuilt).
        assertEquals(804, AdaptiveClock.roundedType(804, false, "imported.ttf"));
        assertEquals(AdaptiveClock.SAME_FAMILY, AdaptiveClock.roundedType(804, false, ""));
        assertNull(AdaptiveClock.rejection(805, "", List.of(1f, 1.4f, 1f, 1.2f)));
        assertNull(AdaptiveClock.rejection(804, "imported", null));
        assertEquals("fontHeights", AdaptiveClock.rejection(804, "", List.of(Float.NaN)));
        assertEquals("fontHeights", AdaptiveClock.rejection(804, "", List.of(Float.NaN)));
    }

    @Test public void nativeFontPayloadIsReversibleAndKeepsWeightCornersAndSlotHeights() throws Exception {
        List<Float> heights = new ArrayList<>(List.of(1f, 1.6f, 1.1f, 1.2f, 1f));
        FontDataFixture original = new FontDataFixture(800, "", 430, -1, heights);
        AdaptiveClock.FontState state = new AdaptiveClock.FontState();
        state.remember(original);
        state.verified.put(7, new Object());
        FontDataFixture preset = (FontDataFixture) AdaptiveClock.roundedData(
                FontDataFixture.class.getDeclaredConstructor(int.class, String.class,
                        Integer.class, Integer.class, List.class), 804, original.weight(),
                original.roundedCorners(), heights);
        assertEquals(804, preset.type());
        assertEquals(Integer.valueOf(430), preset.weight());
        assertEquals(Integer.valueOf(-1), preset.roundedCorners());
        assertEquals(heights, preset.heights());
        assertNotSame(heights, preset.heights());
        assertSame(original, state.nativeData);

        // A new native payload resets every slot verification (Typeface cache identity).
        state.remember(new FontDataFixture(801, "", null, null, null));
        assertTrue(state.verified.isEmpty());
        assertNull(state.applied);
    }

    public record FontDataFixture(int type, String path, Integer weight, Integer roundedCorners,
            List<Float> heights) {}
}
