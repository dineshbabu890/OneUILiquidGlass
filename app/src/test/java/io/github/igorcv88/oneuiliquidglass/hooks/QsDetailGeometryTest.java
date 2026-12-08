package io.github.igorcv88.oneuiliquidglass.hooks;

import org.junit.Test;
import static org.junit.Assert.*;

public class QsDetailGeometryTest {
    @Test public void matchesRecordedInsetButRejectsAdjacentTile() {
        assertTrue(QsComposeGeometry.alignedInset(4f, 4f, 4));
        assertFalse(QsComposeGeometry.alignedInset(4f, 238f, 4));
        assertFalse(QsComposeGeometry.alignedInset(Float.NaN, 4f, 4));
        assertTrue(QsComposeGeometry.aligned(0, 0, 1320, 1260, 1320, 1260));
        assertFalse(QsComposeGeometry.aligned(0, 0, 1320, 1380, 1320, 1260));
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
        for (int i = 0; i < 49; i++) {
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

    private static StackTraceElement frame(String owner) {
        return new StackTraceElement(owner, "invoke", null, -1);
    }
}
