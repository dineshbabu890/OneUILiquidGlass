package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Method;
import java.util.List;
import org.junit.Test;

/**
 * The structural resolver against a fixture shaped like R8 output of the Compose runtime: one-letter
 * fields, decoys with the same field types (a layout delegate with a final node field, a zSorted
 * vector beside the tracked one), and nothing named after its role.
 */
public class ComposeAbiTest {
    interface Owner { }
    interface Draw { void q0(Scope s); }
    interface Other { void n0(); }
    static final class Scope { final Object h = new Object(); Draw i; }

    static final class Vec { Object[] h = new Object[16]; Object i; int j; void add(Object o) { h[j++] = o; } }
    static final class Tracked { Object h = new Vec(); Object i; }

    static abstract class Placeable { int h; int i; long j; long k; long l; }
    static abstract class Measurable extends Placeable { Object m; boolean s; }
    static abstract class Coord extends Measurable {
        final Node B; Coord C; Coord D; boolean E; float N; long M; Object a0;
        Coord(Node n) { B = n; }
    }
    static final class InnerCoord extends Coord { InnerCoord(Node n) { super(n); } }
    static final class ModCoord extends Coord { ModCoord(Node n) { super(n); } }

    static abstract class MNode { MNode h = this; int j; int k = -1; MNode l; MNode m; Object n; Coord o; boolean p; }
    static final class Tail extends MNode { boolean v; }
    static final class Background extends MNode implements Draw, Other {
        long v = 0xff2b2930L << 32; float x = 1f; Object y; String label = "secret text";
        public void q0(Scope s) { }
        public void n0() { }
    }
    static final class Padding extends MNode { float a = 16f; }
    static final class Delegating extends MNode { MNode t; }
    static final class Ripple extends MNode implements Draw { public void q0(Scope s) { } }

    static final class Sentinel extends MNode { }

    /**
     * NodeChain as the official 26.09 dex declares it (y64): a layoutNode, b sentinelHead (final,
     * narrowed to its own class), c innerCoordinator, d outerCoordinator, e tail (final, narrowed to
     * TailModifierNode), f head. The sentinel precedes the tail and neither has the Modifier.Node type.
     */
    static final class Chain {
        final Node a; final Sentinel b = new Sentinel(); final InnerCoord c; Coord d; final Tail e; MNode f; final Object g = new Object();
        Chain(Node n) { a = n; c = new InnerCoord(n); d = c; e = new Tail(); f = e; }
    }
    static final class Delegate { final Node a; Object c; Delegate(Node n) { a = n; } }

    static final class Node {
        final Vec A = new Vec(); boolean B; final Chain L; final Delegate M;
        final boolean h = false; int i; Node o; final Tracked q = new Tracked(); Node t; Owner u;
        Node() { L = new Chain(this); M = new Delegate(this); }
    }

    static final class ComposeView implements Owner {
        final Object a = new Object(); final Node A;
        ComposeView(Node root) { A = root; }
        static void m(Node n) { }
        static void x(Object o) { }
    }

    private static void attach(Node parent, Node child, Owner owner) {
        ((Vec) parent.q.h).add(child);
        parent.A.add(child);
        child.o = parent;
        child.u = owner;
        child.L.d.C = parent.L.c; // the outer coordinator is wrapped by the parent's inner one
    }

    /** Adds a modifier coordinator in front of the node's inner one, at an offset. */
    private static ModCoord modifier(Node n, MNode m, int x, int y, int w, int h) {
        ModCoord c = new ModCoord(n);
        c.M = ((long) x << 32) | (y & 0xffffffffL);
        c.h = w; c.i = h;
        c.D = n.L.c; // wraps the inner coordinator
        c.C = n.L.d.C;
        n.L.c.C = c;
        n.L.d = c;
        m.o = c;
        m.l = null;
        m.m = n.L.f;
        n.L.f.l = m;
        n.L.f = m;
        return c;
    }

    private static Node[] tree() {
        Node root = new Node();
        ComposeView view = new ComposeView(root);
        root.u = view;
        root.L.c.h = 1080; root.L.c.i = 2400;
        Node box = new Node();
        attach(root, box, view);
        box.L.c.h = 900; box.L.c.i = 700; box.L.c.M = (90L << 32) | 850L;
        Node surface = new Node();
        attach(box, surface, view);
        Background bg = new Background();
        modifier(surface, bg, 0, 0, 840, 620);
        surface.L.c.h = 840; surface.L.c.i = 620; surface.L.c.M = (30L << 32) | 40L;
        Node text = new Node();
        attach(surface, text, view);
        text.L.c.h = 200; text.L.c.i = 60; text.L.c.M = (56L << 32) | 56L;
        return new Node[]{root, box, surface, text};
    }

    private static ComposeView view(Node root) { return (ComposeView) root.u; }

    @Test public void resolvesEveryRoleFromStructureAlone() {
        Node[] t = tree();
        ComposeAbi.Result r = ComposeAbi.resolve(view(t[0]), 1080, 2400);
        assertNull(r.failure, r.failure);
        ComposeAbi abi = r.abi;
        assertSame(Node.class, abi.nodeClass);
        assertSame(Coord.class, abi.coordClass);
        assertSame(MNode.class, abi.modClass);
        assertEquals("matched", abi.sizeOrder);
        assertSame(t[0], abi.root(view(t[0])));
        assertEquals("q", abi.childHolder.getName()); // the tracked vector, not the zSorted decoy
        assertEquals("o", abi.parentField.getName());
        assertEquals("L", abi.chainField.getName()); // not the layout delegate with a final node field
        assertEquals("C", abi.wrappedByField.getName());
        assertEquals("D", abi.wrappedField.getName());
        assertEquals("M", abi.positionField.getName());
        assertEquals("m", abi.modChild.getName());
        assertEquals("e", abi.tailField.getName()); // the tail a walk ends on, not the sentinel declared before it
        assertEquals("o", abi.modCoord.getName());
        assertEquals("structural", abi.names);
        assertNotNull(abi.invalidateLayers);
        assertEquals("m", abi.invalidateLayers.getName());
        assertTrue(abi.describe().contains("wrappedBy=C"));
    }

    @Test public void walksHierarchyCoordinatorsAndModifiers() {
        Node[] t = tree();
        ComposeAbi abi = ComposeAbi.resolve(view(t[0]), 1080, 2400).abi;
        assertEquals(1, abi.children(t[0]).size());
        assertSame(t[2], abi.children(t[1]).get(0));
        assertSame(t[1], abi.parent(t[2]));
        List<Object> coords = abi.coordinators(t[2]);
        assertEquals(2, coords.size());
        assertSame(t[2].L.c, coords.get(1));
        assertEquals(840, abi.size(coords.get(0))[0]);
        int[] p = abi.position(t[2].L.c);
        assertEquals(30, p[0]);
        assertEquals(40, p[1]);
        List<Object> mods = abi.modifiers(t[2]);
        assertEquals(1, mods.size());
        assertTrue(mods.get(0) instanceof Background);
        assertSame(coords.get(0), abi.modCoordinator(mods.get(0)));
    }

    // ------------------------------------------------------------------ mapped chain

    private static final List<String> BUILD = java.util.Collections.singletonList("classes.dex 0000abcd 10");

    private static IxNames table(String tail) {
        String n = Node.class.getName(), c = Chain.class.getName(), m = MNode.class.getName();
        return IxNames.parse(String.join("\n",
                "format 1",
                "build fixture",
                "dex classes.dex 0000abcd 10 aa",
                "class kept androidx.compose.ui.node.NodeChain " + c,
                "field kept androidx.compose.ui.node.LayoutNode#nodes " + n + ".L",
                "field kept androidx.compose.ui.node.NodeChain#layoutNode " + c + ".a",
                "field kept androidx.compose.ui.node.NodeChain#innerCoordinator " + c + ".c",
                "field kept androidx.compose.ui.node.NodeChain#outerCoordinator " + c + ".d",
                "field kept androidx.compose.ui.node.NodeChain#head " + c + ".f",
                "field kept androidx.compose.ui.node.NodeChain#tail " + c + "." + tail,
                "field kept androidx.compose.ui.node.NodeChain#sentinelHead " + c + ".b",
                "class kept androidx.compose.ui.Modifier$Node " + m,
                "field kept androidx.compose.ui.Modifier$Node#node " + m + ".h",
                "field kept androidx.compose.ui.Modifier$Node#parent " + m + ".l",
                "field kept androidx.compose.ui.Modifier$Node#child " + m + ".m",
                "field kept androidx.compose.ui.Modifier$Node#coordinator " + m + ".o"), BUILD);
    }

    private static ComposeAbi.Result resolveMapped(IxNames names, Object view) {
        IxNames before = IxNames.current;
        IxNames.current = names;
        try { return ComposeAbi.resolve(view, 1080, 2400); }
        finally { IxNames.current = before; }
    }

    static final class MappedView implements Owner { final Node A; MappedView(Node n) { A = n; n.u = this; } }
    static final class SentinelAsTailView implements Owner { final Node A; SentinelAsTailView(Node n) { A = n; n.u = this; } }
    static final class MissingMemberView implements Owner { final Node A; MissingMemberView(Node n) { A = n; n.u = this; } }

    @Test public void usesTheMappedChainAndVerifiesItByWalkingToTheTail() {
        Node[] t = tree();
        IxNames names = table("e");
        assertNotNull(names);
        ComposeAbi.Result r = resolveMapped(names, new MappedView(t[0]));
        assertNull(r.failure, r.failure);
        assertEquals("mapped", r.abi.names);
        assertEquals("L", r.abi.chainField.getName());
        assertEquals("f", r.abi.headField.getName());
        assertEquals("e", r.abi.tailField.getName());
        assertEquals("m", r.abi.modChild.getName());
        assertEquals("l", r.abi.modParent.getName());
        assertEquals("o", r.abi.modCoord.getName());
        assertSame(MNode.class, r.abi.modClass);
        assertSame(Coord.class, r.abi.coordClass);
        List<Object> mods = r.abi.modifiers(t[2]);
        assertEquals(1, mods.size());
        assertTrue(mods.get(0) instanceof Background);
        assertTrue(r.abi.describe().endsWith("names=mapped"));
    }

    @Test public void aMappedChainThatDoesNotWalkToItsTailFailsWithoutFallingBackToShapes() {
        Node[] t = tree();
        ComposeAbi.Result r = resolveMapped(table("b"), new SentinelAsTailView(t[0]));
        assertNull(r.abi);
        assertEquals("modifier:mapped-unverified", r.failure);
    }

    @Test public void aMappedMemberTheBuildDoesNotDeclareIsReportedNotGuessed() {
        Node[] t = tree();
        ComposeAbi.Result r = resolveMapped(table("zz"), new MissingMemberView(t[0]));
        assertNull(r.abi);
        assertEquals("chain:mapped-unresolved:NodeChain#tail(kept)", r.failure);
    }

    @Test public void swapsWidthAndHeightWhenTheRootSaysSo() {
        Node[] t = tree();
        // A different view class so the cache does not answer: same structure, landscape root.
        Node root = t[0];
        root.L.c.h = 2400; root.L.c.i = 1080;
        ComposeAbi.Result r = ComposeAbi.resolve(new LandscapeView(root), 1080, 2400);
        assertNull(r.failure, r.failure);
        assertEquals("swapped", r.abi.sizeOrder);
        assertEquals(1080, r.abi.size(root.L.c)[0]);
    }

    static final class LandscapeView implements Owner { final Node A; LandscapeView(Node n) { A = n; n.u = this; } }

    @Test public void delegatesAreListedAfterTheirDelegatingNode() {
        Node[] t = tree();
        ComposeAbi abi = ComposeAbi.resolve(view(t[0]), 1080, 2400).abi;
        Delegating d = new Delegating();
        Ripple ripple = new Ripple();
        d.t = ripple;
        modifier(t[3], d, 0, 0, 200, 60);
        List<Object> mods = abi.modifiers(t[3]);
        assertEquals(2, mods.size());
        assertSame(d, mods.get(0));
        assertSame(ripple, mods.get(1));
    }

    @Test public void recognisesTheDrawInterfaceByItsScopeField() throws Exception {
        Method m = ComposeAbi.drawMethod(Background.class);
        assertNotNull(m);
        assertEquals("q0", m.getName());
        assertSame(Background.class, m.getDeclaringClass());
        assertNull(ComposeAbi.drawMethod(Padding.class));
        assertNotNull(ComposeAbi.drawMethod(Ripple.class));
    }

    @Test public void reportsTheFailingStepWhenNoRootIsTyped() {
        ComposeAbi.Result r = ComposeAbi.resolve(new Object(), 1, 1);
        assertNull(r.abi);
        assertEquals("node:no-owner-typed-root", r.failure);
        assertTrue(!ComposeAbi.candidateView(Object.class));
        assertTrue(ComposeAbi.candidateView(ComposeView.class));
    }

    interface CanvasScope { void line(float x); }
    interface Content extends CanvasScope { void emit(); }
    interface Painter { void paint(Content scope); }
    static final class Fill extends MNode implements Painter { public void paint(Content scope) {} }

    @Test public void acceptsRenamedContentInterface() {
        assertEquals("paint", ComposeAbi.drawMethod(Fill.class).getName());
    }

    @Test public void installerSurfaces() {
        assertEquals("dialog", IxSurface.role("dialog",4,960,727,960,3,84,false));
        assertEquals("dialog", IxSurface.role("dialog",4,960,1029,960,3,84,false));
        assertNull(IxSurface.role("dialog",7,864,145,960,3,12,false));
        assertNull(IxSurface.role("activity",14,654,222,1440,3,36,false));
        assertNull(IxSurface.role("activity",17,1344,173,1440,3,12,false));
        assertNull(IxSurface.role("activity",17,156,96,1440,3,48,false));
        assertNull(IxSurface.role("activity",8,1440,3120,1440,3,0,false));
        assertNull(IxSurface.role("sub",3,408,156,408,3,0,true));
        assertNull(IxSurface.role("sub",5,384,144,408,3,36,false));
        assertTrue(IxSurface.action(864,145,960,3));
        assertTrue(IxSurface.action(426,145,960,3));
        assertTrue(!IxSurface.action(150,72,960,3));
        assertTrue(!IxSurface.action(864,320,960,3));
        assertNull(IxSurface.role("activity",4,960,1029,960,3,84,false));
    }

    @Test public void onlyOperationActivitiesAreDialogOwners() {
        // Separator geometry: IxActionLayoutTest.
        assertTrue(!IxSurface.operation("com.rosan.installer.ui.activity.SettingsActivity"));
        assertTrue(IxSurface.operation("com.rosan.installer.ui.activity.InstallerActivity"));
        assertTrue(IxSurface.operation("com.rosan.installer.ui.activity.UninstallerActivity"));
    }
}
