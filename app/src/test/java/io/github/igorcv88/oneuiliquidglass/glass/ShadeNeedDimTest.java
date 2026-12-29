package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;
import org.junit.Test;
import java.nio.file.Files;
import java.nio.file.Paths;

public final class ShadeNeedDimTest {
    private static double linear(double c) { return c <= .04045 ? c / 12.92 : Math.pow((c + .055) / 1.055, 2.4); }
    private static double white(double code) { return 1.05 / (linear(code) + .05); }

    /** Luma of the device captures of 28/12/2026: the orange wallpaper and the dark app need nothing. */
    @Test public void onlyABackdropTooBrightForWhiteTextIsDimmed() {
        assertEquals("orange 237/120/58", 0f, ShadeNeedDim.need(.55f), 0f);
        assertEquals("dark 17/21/28", 0f, ShadeNeedDim.need(.08f), 0f);
        assertEquals(0f, ShadeNeedDim.need(Float.NaN), 0f);
        for (float c : new float[] {.87f, .93f, 1f}) {
            float a = ShadeNeedDim.need(c);
            assertTrue(c + " " + a, a > .2f && a <= ShadeNeedDim.MAX);
            assertEquals("white text at 3:1", 3.0, white(c * (1 - a)), .1);
        }
        float last = 0f;
        for (float c = 0f; c <= 1f; c += .005f) {
            float a = ShadeNeedDim.need(c);
            assertTrue("monotonic, no step", a >= last && a - last < .03f);
            assertTrue("never worse than where the ink changes", white(c * (1 - a)) > 1.65);
            last = a;
        }
    }

    private static final ShadeInkPolicy.Ink WHITE = new ShadeInkPolicy.Ink(true, 1f, 1f, .78f),
            BLACK = new ShadeInkPolicy.Ink(false, 0x1d / 255f, 1f, .78f);
    private static java.util.List<ShadeInkPolicy.Card> cards(float... codes) {
        java.util.List<ShadeInkPolicy.Card> out = new java.util.ArrayList<>();
        for (int i = 0; i < codes.length; i++) {
            ShadeInkPolicy.Region r = ShadeInkPolicy.Region.uniform(codes[i]);
            out.add(new ShadeInkPolicy.Card(i + 1, r, r, 1f, true));
        }
        return out;
    }

    /** The text's colour answers first; the panel is darkened only where no single ink reads everywhere. */
    @Test public void theInkChangesBeforeThePanelIsDarkened() {
        // Notifications over white, the rest of the shade dark: the scene does not veto the change.
        for (float code : new float[] {.80f, .87f, .93f}) {
            ShadeInkPolicy.Decision d = ShadeInkPolicy.decide(cards(code, code, .60f), WHITE, BLACK, true,
                    ShadeInkPolicy.Scene.uniform(.1f, 24));
            assertFalse("dark text over " + code, d.lightInk());
            assertEquals("rescue", d.reason());
        }
        ShadeInkPolicy.Decision orange = ShadeInkPolicy.decide(cards(.55f, .55f), WHITE, BLACK, true,
                ShadeInkPolicy.Scene.uniform(.55f, 24));
        assertTrue("white reads on the orange: nothing changes", orange.lightInk());
        assertEquals(0f, ShadeNeedDim.need(cards(.55f, .55f)), 0f);
        ShadeInkPolicy.Decision mixed = ShadeInkPolicy.decide(cards(.93f, .10f, .10f), WHITE, BLACK, true,
                ShadeInkPolicy.Scene.uniform(.3f, 24));
        assertTrue("black would vanish over the dark ones", mixed.lightInk());
        assertEquals("only then the dim", .37f, ShadeNeedDim.need(cards(.93f, .10f, .10f)), .01f);
    }

    @Test public void theWholeCaptureIsNotANotification() {
        ShadeInkPolicy.Region r = ShadeInkPolicy.Region.uniform(.95f);
        java.util.List<ShadeInkPolicy.Card> none = java.util.List.of(new ShadeInkPolicy.Card(0, r, r, 1f, false));
        assertEquals(0f, ShadeNeedDim.need(none), 0f);
        assertTrue(ShadeInkPolicy.decide(none, WHITE, BLACK, true, null).lightInk());
    }

    /** Every uniform backdrop is answered by the ink alone. */
    @Test public void aUniformBackdropNeverNeedsTheDim() {
        for (float c = 0f; c <= 1f; c += .01f) {
            boolean light = ShadeInkPolicy.decide(cards(c, c, c), WHITE, BLACK, true,
                    ShadeInkPolicy.Scene.uniform(c, 24)).lightInk();
            if (light) assertTrue("code " + c, ShadeNeedDim.need(cards(c, c, c)) < .02f);
        }
    }

    @Test public void aLaterChangeNeedsTwoSamplesAndEases() {
        ShadeNeedDim d = new ShadeNeedDim();
        d.start(0f);
        assertFalse(d.offer(.37f, 1000));
        assertFalse("one flash is dropped", d.offer(0f, 1900));
        assertFalse(d.offer(.37f, 2800));
        assertTrue(d.offer(.36f, 3700));
        assertEquals(0f, d.value(3700), 0f);
        float mid = d.value(3700 + ShadeNeedDim.EASE_MS / 2);
        assertEquals(.18f, mid, .001f);
        assertEquals(.36f, d.value(3700 + ShadeNeedDim.EASE_MS), 0f);
        assertFalse(d.moving(3700 + ShadeNeedDim.EASE_MS));
        assertFalse("jitter keeps the level", d.offer(.39f, 5000) || d.offer(.39f, 6000));
        assertFalse(d.offer(0f, 7000));
        assertTrue("back to exactly 0", d.offer(0f, 8000));
        assertEquals(0f, d.value(9000), 0f);
    }

    /** A leaving card shows region * (1 - a v); the panel must be the same at every visibility. */
    @Test public void theLeavingCardAndThePanelKeepOneBrightness() {
        for (float v = 0f; v <= 1f; v += .1f)
            assertEquals(.37f * v, ShadeExitDim.panelDim(.37f, 0f, true, v), 1e-6f);
    }

    @Test public void theCardNeverTakesADimOfItsOwn() throws Exception {
        String src = new String(Files.readAllBytes(Paths.get(
                "src/main/java/io/github/igorcv88/oneuiliquidglass/hooks/HeadsUpHooks.java")), "UTF-8");
        assertFalse(src.contains("RegionalTone.FIELD_DIM"));
        assertFalse("nor lifted under dark text", src.contains("RegionalTone.FIELD_LIFT"));
        assertTrue(src.contains("cardFill(fill, compBridge != null || cardRefracting, needDimCards)"));
        assertTrue("the compositor's srdim is not added on top", src.contains("!dimByNeed && panelDim && dim > 0f && opening != null"));
    }

    /** The 29/12 capture: panel 130 beside a card at 184. The panel's own 29 % black brings the card to it. */
    @Test public void aCardWithItsOwnRegionTakesThePanelsDimWhetherOrNotItRefracts() {
        int alpha = Math.round(.29f * 255), fill = ShadeNeedDim.cardFill(0, true, alpha);
        assertEquals(alpha, fill >>> 24);
        assertEquals(0, fill & 0xffffff);
        assertEquals(130f, 184f * (1f - (fill >>> 24) / 255f), 2f);
    }
    /** No dim (dark text, legible text, HDR content on screen): the card is drawn as before. */
    @Test public void withoutPanelDimOrRegionTheFillIsUnchanged() {
        assertEquals(0, ShadeNeedDim.cardFill(0, true, 0));
        assertEquals(0x0a000000, ShadeNeedDim.cardFill(0x0a000000, true, 0));
        assertEquals(0, ShadeNeedDim.cardFill(0, false, 74));
    }

    /** The 29/12 blue sky (p90 of the four cards' text: .67 .73 .66 .61): white stays and nothing is dimmed. */
    @Test public void aBlueSkyKeepsTheWhiteText() {
        java.util.List<ShadeInkPolicy.Card> sky = cards(.67f, .73f, .66f, .61f);
        assertTrue(ShadeInkPolicy.decide(sky, WHITE, BLACK, true, ShadeInkPolicy.Scene.uniform(.55f, 24)).lightInk());
        assertEquals(0f, ShadeNeedDim.need(sky), 0f);
    }
}
