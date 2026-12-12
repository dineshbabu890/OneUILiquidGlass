package io.github.igorcv88.oneuiliquidglass.hooks;

import org.junit.Test;
import static org.junit.Assert.*;

public class QsDetailGeometryTest {
    @Test public void keepsMatchedInsetThroughIndependentPixelRounding() {
        assertTrue(QsComposeGeometry.popupSizeMatches(1320, 1380, 1312, 1372, 4));
        assertTrue(QsComposeGeometry.popupSizeMatches(1319, 1379, 1312, 1372, 4));
        assertTrue(QsComposeGeometry.popupSizeMatches(1320, 1380, 1311, 1371, 4));
        assertFalse(QsComposeGeometry.popupSizeMatches(1320, 1380, 1308, 1365, 4));
        assertFalse(QsComposeGeometry.popupSizeMatches(1320, 1380, 652, 282, 4));
    }

    @Test public void matchesPopupInsetInTransformedRootSpace() {
        // The local 4px inset becomes 2px under a half-scale transition.
        long expected = offset(102f, 202f);
        assertTrue(QsComposeGeometry.alignedPopupOrigin(expected, offset(102.5f, 202f)));
        assertFalse(QsComposeGeometry.alignedPopupOrigin(expected, offset(104f, 204f)));
        assertFalse(QsComposeGeometry.alignedPopupOrigin(expected, offset(102f, 448f)));
    }

    private static long offset(float x, float y) {
        return ((long) Float.floatToRawIntBits(x) << 32) | (Float.floatToRawIntBits(y) & 0xffffffffL);
    }

    @Test public void matchesRecordedInsetButRejectsAdjacentTile() {
        assertTrue(QsComposeGeometry.alignedInset(4f, 4f, 4));
        assertFalse(QsComposeGeometry.alignedInset(4f, 238f, 4));
        assertFalse(QsComposeGeometry.alignedInset(Float.NaN, 4f, 4));
        assertTrue(QsComposeGeometry.aligned(0, 0, 1320, 1260, 1320, 1260));
        assertTrue("1px Compose rounding tolerance", QsComposeGeometry.aligned(0, 0, 1319, 1261, 1320, 1260));
        assertFalse(QsComposeGeometry.aligned(0, 0, 1320, 1380, 1320, 1260));
    }

    @Test public void roundedClipReadsR8ImplClipAndSkipsZeroRadiusInnerLayer() {
        ClipNode node = new ClipNode();
        // Inner layer has a zero-radius clip via R8 impl.clip; must NOT short-circuit.
        node.coordinator.layer.graphicsLayer.impl.clip = true;
        node.coordinator.layer.outline = new ClipOutline(new ClipRoundRect(0, 0, 1320, 1380, 0f));
        // Parent wrapper carries the real rounded clip (radius=144f) via R8 impl.clip.
        ClipCoordinator parent = new ClipCoordinator();
        parent.layer.graphicsLayer.impl.clip = true;
        parent.layer.outline = new ClipOutline(new ClipRoundRect(0, 0, 1320, 1380, 144f));
        node.coordinator.wrappedBy = parent;
        float radius = QsComposeGeometry.roundedClip(node, 1320, 1380, null);
        assertEquals(144f, radius, 0.01f);
    }

    static final class ClipNode { final ClipCoordinator coordinator = new ClipCoordinator(); }
    static final class ClipCoordinator {
        final ClipLayer layer = new ClipLayer();
        ClipCoordinator wrappedBy;
    }
    static final class ClipLayer {
        final ClipGraphics graphicsLayer = new ClipGraphics();
        ClipOutline outline;
    }
    static final class ClipGraphics { final ClipImpl impl = new ClipImpl(); }
    static final class ClipImpl { boolean clip; }
    static final class ClipOutline { final ClipRoundRect roundRect; ClipOutline(ClipRoundRect r) { roundRect = r; } }
    static final class ClipRoundRect {
        final float left, top, right, bottom;
        final long topLeftCornerRadius, topRightCornerRadius, bottomLeftCornerRadius, bottomRightCornerRadius;
        ClipRoundRect(float l, float t, float r, float b, float rad) {
            left = l; top = t; right = r; bottom = b;
            int bits = Float.floatToRawIntBits(rad);
            long packed = ((long) bits << 32) | (bits & 0xffffffffL);
            topLeftCornerRadius = topRightCornerRadius = bottomLeftCornerRadius = bottomRightCornerRadius = packed;
        }
    }

    @Test public void admitsSceneFacadeWithoutDependingOnLambdaNumber() {
        String pkg = "com.android.systemui.samsung.quicksetting.ui.details.";
        assertEquals("brightness-detail", QsDetailOwner.outerOwner(new StackTraceElement[]{
                frame(pkg + "SecBrightnessDetailSceneKt$$ExternalSyntheticLambda55")}));
        assertEquals("sound-detail", QsDetailOwner.outerOwner(new StackTraceElement[]{
                frame(pkg + "soundcraft.SoundCraftMainKt")}));
        assertNull(QsDetailOwner.outerOwner(new StackTraceElement[]{
                frame("com.android.systemui.samsung.quicksetting.ui.tiles.BidirectionalBarKt"),
                frame(pkg + "SecBrightnessDetailSceneKt")}));
    }

    @Test public void installerLimitsTheMaterialToVerifiedFlows() {
        String pkg = "com.android.packageinstaller.v2.ui.fragments.";
        assertTrue(InstallerDialogGlass.ownsFlow(pkg + "InstallationFragment"));
        assertTrue(InstallerDialogGlass.ownsFlow(pkg + "UninstallationFragment"));
        assertFalse(InstallerDialogGlass.ownsFlow(pkg + "UnarchiveFragment"));
        assertFalse(InstallerDialogGlass.ownsFlow("unknown"));
    }

    @Test public void hiddenComposeAncestorFadesWithoutDroppingItsNode() {
        Node node = new Node();
        node.coordinator.wrappedBy = new Coordinator();
        node.coordinator.layer.graphicsLayer.alpha = .5f;
        node.coordinator.wrappedBy.layer.graphicsLayer.alpha = .4f;
        assertEquals(.2f, QsComposeGeometry.alpha(node), .0001f);
        node.coordinator.wrappedBy.layer.graphicsLayer.alpha = 0f;
        assertEquals(0f, QsComposeGeometry.alpha(node), 0f);
        node.coordinator.wrappedBy.layer.graphicsLayer.alpha = 1f;
        assertEquals(.5f, QsComposeGeometry.alpha(node), 0f);
        node.coordinator.layoutNode.placed = false;
        assertEquals(0f, QsComposeGeometry.alpha(node), 0f);
    }

    @Test public void directAlphaReadsR8ImplAlphaAndAttachedDollarOne() {
        R8Node node = new R8Node();
        node.coordinator.layer.graphicsLayer.impl.alpha = 0.5f;
        assertEquals(0.5f, QsComposeGeometry.alpha(node), 0.0001f);
        node.coordinator.layer.graphicsLayer.impl.alpha = 0f;
        assertEquals(0f, QsComposeGeometry.alpha(node), 0f);
        node.coordinator.layer.graphicsLayer.impl.alpha = 1f;
        node.coordinator.attached = false;
        assertEquals(0f, QsComposeGeometry.alpha(node), 0f);
    }

    @Test public void popupDetailIsAnOuterDetailOwner() {
        assertTrue(QsDetailOwner.outer(QsDetailOwner.POPUP_ROLE));
        assertTrue(QsDetailOwner.outer(QsDetailOwner.BRIGHTNESS_ROLE));
        assertTrue(QsDetailOwner.outer(QsDetailOwner.SOUND_ROLE));
        assertFalse(QsDetailOwner.outer("container"));
    }

    static final class R8Node { final R8Coordinator coordinator = new R8Coordinator(); }
    static final class R8Coordinator {
        final R8Layer layer = new R8Layer();
        final Layout layoutNode = new Layout();
        R8Coordinator wrappedBy;
        boolean attached = true;
        public boolean isAttached$1() { return attached; }
    }
    static final class R8Layer { final R8Graphics graphicsLayer = new R8Graphics(); }
    static final class R8Graphics { final R8Impl impl = new R8Impl(); }
    static final class R8Impl { float alpha = 1f; }

    static final class Node { final Coordinator coordinator = new Coordinator(); }
    static final class Coordinator {
        final Layer layer = new Layer();
        final Layout layoutNode = new Layout();
        Coordinator wrappedBy;
    }
    static final class Layer { final Graphics graphicsLayer = new Graphics(); }
    static final class Graphics {
        float alpha = 1f;
        public float getAlpha() { return alpha; }
    }
    static final class Layout {
        boolean placed = true;
        public boolean isPlaced() { return placed; }
    }

    @Test public void detailDrawReadsCurrentAlphaEvenAfterTraversalCachedZero() {
        Node node = new Node();
        node.coordinator.layer.graphicsLayer.alpha = 0f;
        QsComposeGeometry.Traversal traversal = new QsComposeGeometry.Traversal();
        assertEquals(0f, traversal.alpha(node), 0f);
        node.coordinator.layer.graphicsLayer.alpha = .75f;
        assertEquals(.75f, QsComposeGeometry.alpha(node), 0f);
        assertEquals(0f, traversal.alpha(node), 0f);
        node.coordinator.layer.graphicsLayer.alpha = 0f;
        assertEquals(0f, QsComposeGeometry.alpha(node), 0f);
    }

    @Test public void sharesAncestorsUntilTheNextTraversal() {
        Node first = new Node(), second = new Node();
        Coordinator parent = new Coordinator();
        parent.layer.graphicsLayer.alpha = .5f;
        first.coordinator.wrappedBy = parent;
        second.coordinator.wrappedBy = parent;
        QsComposeGeometry.Traversal traversal = new QsComposeGeometry.Traversal();
        assertEquals(.5f, traversal.alpha(first), 0f);
        assertEquals(.5f, traversal.alpha(second), 0f);
        assertEquals(3, traversal.layersRead);
        assertEquals(1, traversal.cacheHits);
        parent.layer.graphicsLayer.alpha = 0f;
        traversal.reset();
        assertEquals(0f, traversal.alpha(first), 0f);
        assertEquals(0f, traversal.alpha(second), 0f);
    }

    @Test public void deepBranchKeepsItsBoundedAlphaAndDoesNotPolluteSiblingCache() {
        Node deep = new Node(), shallow = new Node();
        Coordinator tail = deep.coordinator;
        for (int i = 0; i < QsComposeGeometry.MAX_ANCESTORS + 1; i++) {
            tail.wrappedBy = new Coordinator();
            tail = tail.wrappedBy;
        }
        tail.layer.graphicsLayer.alpha = 0f;
        deep.coordinator.layer.graphicsLayer.alpha = .6f;
        shallow.coordinator.wrappedBy = tail;
        QsComposeGeometry.Traversal t = new QsComposeGeometry.Traversal();
        assertEquals(.6f, t.alpha(deep), 0f);
        assertEquals(1, t.depthLimits);
        assertEquals(0f, t.alpha(shallow), 0f);
        t.reset();
        assertEquals(0f, t.alpha(shallow), 0f);
        assertEquals(.6f, t.alpha(deep), 0f);
    }

    @Test public void samsungDepthChainCachesSharedAncestorsWithoutHittingDepthLimit() {
        assertTrue("Samsung QS Compose depth (~55-75) must fit within MAX_ANCESTORS",
                QsComposeGeometry.MAX_ANCESTORS >= 128);
        Node first = new Node(), second = new Node();
        Coordinator shared = new Coordinator();
        Coordinator cursor = shared;
        for (int i = 0; i < 65; i++) {
            cursor.wrappedBy = new Coordinator();
            cursor = cursor.wrappedBy;
        }
        cursor.layer.graphicsLayer.alpha = .5f;
        Coordinator a = first.coordinator, b = second.coordinator;
        for (int i = 0; i < 6; i++) {
            a.wrappedBy = new Coordinator(); a = a.wrappedBy;
            b.wrappedBy = new Coordinator(); b = b.wrappedBy;
        }
        a.wrappedBy = shared;
        b.wrappedBy = shared;
        QsComposeGeometry.Traversal t = new QsComposeGeometry.Traversal();
        assertEquals(.5f, t.alpha(first), .0001f);
        assertEquals(.5f, t.alpha(second), .0001f);
        assertEquals("72-level chain must not hit depth limit", 0, t.depthLimits);
        assertTrue("sibling must hit cached shared ancestor chain", t.cacheHits >= 1);
        assertTrue("shared 66-level prefix read only once", t.layersRead < 90);
    }

    @Test public void bimorphicCoordinatorCacheHandlesAlternatingCoordinatorSubclasses() {
        AltNode node = new AltNode();
        AltCoordA a = new AltCoordA();
        AltCoordB b = new AltCoordB();
        a.layer.graphicsLayer.impl.alpha = 0.5f;
        b.layer.graphicsLayer.impl.alpha = 0.8f;
        node.coordinator.wrappedBy = a;
        a.wrappedBy = b;
        QsComposeGeometry.Traversal t = new QsComposeGeometry.Traversal();
        assertEquals(0.4f, t.alpha(node), 0.0001f);
        assertEquals(0.4f, QsComposeGeometry.alpha(node), 0.0001f);
    }

    static final class AltNode { final AltCoordB coordinator = new AltCoordB(); }
    static class AltCoordBase {
        final R8Layer layer = new R8Layer();
        final Layout layoutNode = new Layout();
        AltCoordBase wrappedBy;
    }
    static final class AltCoordA extends AltCoordBase {}
    static final class AltCoordB extends AltCoordBase {}

    private static StackTraceElement frame(String owner) {
        return new StackTraceElement(owner, "invoke", null, -1);
    }
}
