package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The Miuix sheet on the target display (1440x3120, 3.5 px/dp), measured on the reporter's screenshot. */
public class IxSheetTest {
    private static final int W = 1440, H = 3120;
    private static final float D = 3.5f;
    private static final int SHEET = 0xff1d1f25, CARD = 0xff15161a, CANCEL = 0xff363c4c, INSTALL = 0xffbbc3eb;

    @Test public void onlyTheBottomFlushFullWidthSurfaceIsTheSheet() {
        assertTrue(IxSheet.surface(0, 1868, W, H - 1868, W, H, D));
        // A tall sheet (permission list) stops at the status bar.
        assertTrue(IxSheet.surface(0, 128, W, H - 128, W, H, D));
        // Full-window boxes, a WindowDialog (margins all around), the overscroll strip, a centred card.
        assertFalse(IxSheet.surface(0, 0, W, H, W, H, D));
        assertFalse(IxSheet.surface(42, 2000, W - 84, H - 2000 - 42, W, H, D));
        assertFalse(IxSheet.surface(0, H - 100, W, 100, W, H, D));
        assertFalse(IxSheet.surface(240, 1100, 960, 1030, W, H, D));
    }

    @Test public void aWideWindowCentresTheSheetAtItsMaximumWidth() {
        float w = 640 * D;
        assertTrue(IxSheet.surface((H - w) / 2, 200, w, W - 200, H, W, D));
        assertFalse(IxSheet.surface(0, 200, w, W - 200, H, W, D));
    }

    @Test public void theScrimIsTranslucentBlackOverTheWholeHost() {
        assertTrue(IxSheet.scrim(W, H, W, H, 0x99000000));
        assertTrue(IxSheet.scrim(W, H, W, H, 0x00000000));
        assertFalse(IxSheet.scrim(W, H, W, H, 0xff000000));
        assertFalse(IxSheet.scrim(W, H, W, H, 0x99ffffff));
        assertFalse(IxSheet.scrim(W, 1252, W, H, 0x99000000));
    }

    @Test public void theCarrierHoldsTheSheetsRadiusAndTheRegionHidesItsLowerCorners() {
        float r = IxSheet.CORNER_DP * D; // 98
        assertEquals(97.75f, IxLook.ixTag(r), 0f);
        // The same sheet at the FHD+ density.
        assertTrue(IxLook.ixTag(IxSheet.CORNER_DP * 2.625f) > 0);
        // Corner, bevel (56 px) and edge light (64 px) all lie past the screen, with room to drag up.
        assertTrue(IxSheet.below(r, D) >= r + 64);
    }

    @Test public void cardsAndCancelBecomeFilmsAndTheAccentStays() {
        assertTrue(IxSheet.neutral(CARD, SHEET));
        assertTrue(IxSheet.neutral(CANCEL, SHEET));
        assertFalse(IxSheet.neutral(INSTALL, SHEET));
        assertFalse(IxSheet.neutral(0xffe94634, SHEET));
        // Light theme: white card, grey button, Miuix blue.
        assertTrue(IxSheet.neutral(0xffffffff, 0xfff7f7f7));
        assertTrue(IxSheet.neutral(0xffe6e6e6, 0xfff7f7f7));
        assertFalse(IxSheet.neutral(0xff3482ff, 0xfff7f7f7));
    }

    @Test public void filmsFollowTheInkThenTheTheme() {
        assertEquals(0x14ffffff, IxSheet.film(IxInk.LIGHT_INK, 0xfff7f7f7, false));
        assertEquals(0x26141414, IxSheet.film(IxInk.DARK_INK, SHEET, true));
        assertEquals(0x14ffffff, IxSheet.film(IxInk.UNKNOWN, SHEET, false));
        assertEquals(0x14141414, IxSheet.film(IxInk.PENDING, 0xfff7f7f7, false));
    }

    @Test public void actionLabelsReadAsTheMaterialDialogs() {
        int onAccent = 0xff353f5e, onNeutral = 0xffbabfd3, red = 0xffffb4ab;
        // Both actions of the sheet share one ink, whatever fill each had.
        assertEquals(0xb3ffffff, IxSheet.actionText(IxInk.LIGHT_INK, SHEET, onAccent, true, true));
        assertEquals(0xb3ffffff, IxSheet.actionText(IxInk.LIGHT_INK, SHEET, onNeutral, false, true));
        assertEquals(0xb3141414, IxSheet.actionText(IxInk.DARK_INK, SHEET, onAccent, true, true));
        // No reading: the label of a removed accent fill still may not stay dark on a dark sheet.
        assertEquals(0xb3ffffff, IxSheet.actionText(IxInk.UNKNOWN, SHEET, onAccent, true, true));
        assertEquals(0xb3141414, IxSheet.actionText(IxInk.UNKNOWN, 0xfff7f7f7, 0xffffffff, true, true));
        assertEquals(0x61ffffff, IxSheet.actionText(IxInk.LIGHT_INK, SHEET, onAccent, true, false));
        assertEquals(0, IxSheet.actionText(IxInk.PENDING, SHEET, onAccent, true, true) >>> 24);
        // Uninstall's label keeps its meaning; a coloured label of an accent fill does not.
        assertEquals(red, IxSheet.actionText(IxInk.LIGHT_INK, SHEET, red, false, true));
        assertEquals(0xb3ffffff, IxSheet.actionText(IxInk.LIGHT_INK, SHEET, 0xff002e69, true, true));
    }

    /** path: node, box, node, box... from the plate's child down to the action. */
    private static IxSheet.Action act(Object... path) {
        Object[] nodes = new Object[path.length / 2];
        int[][] boxes = new int[nodes.length][];
        for (int i = 0; i < nodes.length; i++) { nodes[i] = path[2 * i]; boxes[i] = (int[]) path[2 * i + 1]; }
        return new IxSheet.Action(nodes, boxes);
    }

    private static int[] box(int l, int t, int r, int b) { return new int[]{l, t, r, b}; }

    @Test public void theActionRowIsTheLowestOneWhateverPaddingItsParentHas() {
        Object column = "column", list = "list", row = "row";
        int[] all = box(48, 200, 1392, 1204), content = box(48, 200, 1392, 934), bar = box(48, 934, 1392, 1204);
        // InstallPrepareContent on the device: a clickable row of the content, then Cancel and Reinstall.
        java.util.List<IxSheet.Action> actions = java.util.Arrays.asList(
                act(column, all, list, content, "item", box(48, 740, 1392, 900)),
                act(column, all, row, bar, "cancel", box(48, 1006, 696, 1132)),
                act(column, all, row, bar, "install", box(744, 1006, 1392, 1132)));
        assertEquals(java.util.Arrays.asList(1, 2), IxSheet.actionRow(actions));
        assertEquals(java.util.Arrays.asList(1, 2), IxSheet.topRow(actions));
        assertEquals(java.util.Collections.emptyList(), IxSheet.actionRow(new java.util.ArrayList<>()));
        assertEquals(java.util.Collections.emptyList(), IxSheet.topRow(new java.util.ArrayList<>()));
    }

    @Test public void bothContentsOfACrossfadeKeepTheirActionRow() {
        // MiuixInstallerPage's AnimatedContent: the step that leaves is composed with the new content
        // too, so the same row is there twice; only the second copy stays after the fade.
        int[] all = box(48, 200, 1392, 1204), bar = box(48, 934, 1392, 1204);
        int[] cancel = box(48, 1006, 696, 1132), install = box(744, 1006, 1392, 1132);
        java.util.List<IxSheet.Action> actions = java.util.Arrays.asList(
                act("fade", all, "leaving", all, "row1", bar, "cancel1", cancel),
                act("fade", all, "leaving", all, "row1", bar, "install1", install),
                act("fade", all, "entering", all, "row2", bar, "cancel2", cancel),
                act("fade", all, "entering", all, "row2", bar, "install2", install));
        assertEquals(java.util.Arrays.asList(0, 1, 2, 3), IxSheet.actionRow(actions));
        assertEquals(java.util.Arrays.asList(2, 3), IxSheet.topRow(actions));
    }

    @Test public void aTallerContentThatLeavesDoesNotTakeTheRowOfAShorterOne() {
        int[] tall = box(48, 200, 1392, 1604), small = box(48, 200, 1392, 1204);
        java.util.List<IxSheet.Action> actions = java.util.Arrays.asList(
                act("fade", tall, "leaving", tall, "back", box(48, 1406, 1392, 1532)),
                // "Open LSPosed" of InstallSuccessContent: above the row in the same content.
                act("fade", tall, "entering", small, "open", box(48, 700, 1392, 826)),
                act("fade", tall, "entering", small, "done", box(48, 1006, 1392, 1132)));
        assertEquals(java.util.Arrays.asList(0, 2), IxSheet.actionRow(actions));
        assertEquals(java.util.Arrays.asList(2), IxSheet.topRow(actions));
    }

    @Test public void badgesTakeTheInkAndWarningsStayRed() {
        int accent = 0xffbbc5eb; // the device's "Identical" and "Xposed"
        assertEquals(0xffffffff, IxSheet.badgeText(IxInk.LIGHT_INK, accent));
        assertEquals(0xff141414, IxSheet.badgeText(IxInk.DARK_INK, 0xff3482ff));
        assertEquals(accent, IxSheet.badgeText(IxInk.UNKNOWN, accent));
        assertEquals(0, IxSheet.badgeText(IxInk.PENDING, accent) >>> 24);
        // Material error colours, dark and light schemes.
        for (int red : new int[]{0xffffb4ab, 0xfff2b8b5, 0xffba1a1a, 0xffb3261e})
            assertEquals(red, IxSheet.badgeText(IxInk.LIGHT_INK, red));
        assertFalse(IxSheet.warning(0xffffb68c)); // an orange accent
        assertFalse(IxSheet.warning(0xffffb1c8)); // a pink one
    }

    @Test public void theSheetsTwoActionsShareOneDividerAndOneVerticalLine() {
        // Cancel and Reinstall of the 1440 px capture (density 3), in the sheet's coordinates.
        int[][] row = {{48, 1006, 696, 1132}, {744, 1006, 1392, 1132}};
        for (int[] b : row) assertTrue(IxSurface.action(b[2] - b[0], b[3] - b[1], 1440, 3f));
        float[] l = IxSurface.separators(row, 3f, 1440);
        assertEquals(8, l.length);
        assertArrayEquals(new float[]{48, 1006, 1392, 1006}, java.util.Arrays.copyOf(l, 4), 0f);
        assertEquals(720, l[4], 0f);
        assertEquals(1006, l[5], 0f);
    }

    @Test public void theOverscrollStripHasTheSheetsFillAndWidth() {
        assertTrue(IxSheet.overscroll(W, 60, W, D, SHEET, SHEET));
        assertFalse(IxSheet.overscroll(W, 60, W, D, CARD, SHEET));
        assertFalse(IxSheet.overscroll(W, 1252, W, D, SHEET, SHEET));
    }
}
