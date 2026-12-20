package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class IxInkTest {
    @Test public void unknownKeepsEveryNativeColour() {
        for (int c : new int[]{0xffffffff, 0xff1c1b1f, 0xffb3261e, 0x61e6e1e5})
            assertEquals(c, IxInk.text(IxInk.UNKNOWN, c));
    }

    @Test public void whiteGreyAndBlackPlatesPickOneInk() {
        assertEquals(IxInk.DARK_INK, IxInk.decide(new float[]{0.96f, 0.9f, 0.8f, 1f}));
        assertEquals(IxInk.LIGHT_INK, IxInk.decide(new float[]{0.45f, 0.45f, 0.3f, 0.6f}));
        assertEquals(IxInk.LIGHT_INK, IxInk.decide(new float[]{0.05f, 0.06f, 0f, 0.1f}));
    }

    @Test public void primaryTextTakesTheInkAtItsOwnAlpha() {
        // Dark theme onSurface (light grey) on a white plate: near-black, opaque.
        assertEquals(0xff000000 | IxInk.DARK_RGB, IxInk.text(IxInk.DARK_INK, 0xffe6e1e5));
        // Light theme onSurface on a black plate: white.
        assertEquals(0xffffffff, IxInk.text(IxInk.LIGHT_INK, 0xff1c1b1f));
    }

    @Test public void hierarchyAndDisabledAlphaSurvive() {
        // onSurfaceVariant-like grey is secondary: 70 % of its alpha.
        assertEquals(Math.round(255 * IxInk.SECONDARY_ALPHA) << 24 | IxInk.DARK_RGB,
                IxInk.text(IxInk.DARK_INK, 0xffcac4d0));
        assertEquals(Math.round(255 * IxInk.SECONDARY_ALPHA) << 24 | IxInk.LIGHT_RGB,
                IxInk.text(IxInk.LIGHT_INK, 0xff49454f));
        // Disabled onSurface at 38 %: alpha kept, colour inked.
        assertEquals(0x61000000 | IxInk.DARK_RGB, IxInk.text(IxInk.DARK_INK, 0x61e6e1e5));
    }

    @Test public void semanticAndTransparentColoursStayNative() {
        for (int c : new int[]{0xffb3261e, 0xffd0bcff, 0xff6750a4, 0xff386a20, 0x00ffffff})
            assertEquals(Integer.toHexString(c), c, IxInk.text(IxInk.DARK_INK, c));
    }

    @Test public void separatorsFollowTheDecision() {
        assertEquals(0x38000000, IxInk.separator(IxInk.DARK_INK, 0xff000000));
        assertEquals(0x48ffffff, IxInk.separator(IxInk.LIGHT_INK, 0xffffffff));
    }

    @Test public void pendingHoldsTextTransparent() {
        assertEquals(0x00e6e1e5, IxInk.text(IxInk.PENDING, 0xffe6e1e5));
        assertEquals(0x00b3261e, IxInk.text(IxInk.PENDING, 0xffb3261e));
    }

    @Test public void plateIsPredictedFromTheBareBackdrop() {
        assertEquals(0.9f, IxInk.plate(0.9f, 0f, 0, -1f), 1e-6f);
        assertEquals(0.36f, IxInk.plate(0.9f, 0.6f, 0, 0.1f), 1e-6f);
        // Opaque dark fill wins over a white backdrop.
        assertEquals(0.1f, IxInk.plate(1f, 0f, 255, 0.1f), 1e-6f);
        assertEquals(1f, IxInk.plate(1f, 0f, 255, -1f), 1e-6f);
    }

    @Test public void compositorUndimRestoresThePlateUnderTheDim() {
        // Full compensation of the dim: the card keeps the bare backdrop's light.
        assertEquals(0.9f, IxInk.plate(0.9f, 0.6f, 0.6f, 0, -1f), 1e-5f);
        // Partial compensation, clamped to white.
        assertEquals(0.5f / 0.6f * 0.9f, IxInk.plate(0.9f, 0.5f, 0.4f, 0, -1f), 1e-5f);
        assertEquals(1f, IxInk.plate(1f, 0.2f, 0.5f, 0, -1f), 1e-6f);
        // undim 0 is the old prediction.
        assertEquals(IxInk.plate(0.9f, 0.6f, 0, 0.1f), IxInk.plate(0.9f, 0.6f, 0f, 0, 0.1f), 1e-6f);
    }

    @Test public void laterReadingsNeedAClearCrossing() {
        assertEquals(IxInk.DARK_INK, IxInk.revise(IxInk.PENDING, 0.96f));
        assertEquals(IxInk.UNKNOWN, IxInk.revise(IxInk.PENDING, -1f));
        assertEquals(IxInk.DARK_INK, IxInk.revise(IxInk.DARK_INK, 0.50f));
        assertEquals(IxInk.LIGHT_INK, IxInk.revise(IxInk.DARK_INK, 0.40f));
        assertEquals(IxInk.LIGHT_INK, IxInk.revise(IxInk.LIGHT_INK, 0.60f));
        assertEquals(IxInk.DARK_INK, IxInk.revise(IxInk.LIGHT_INK, 0.70f));
        assertEquals(IxInk.LIGHT_INK, IxInk.revise(IxInk.LIGHT_INK, -1f));
    }
}
