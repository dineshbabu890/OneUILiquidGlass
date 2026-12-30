package io.github.igorcv88.oneuiliquidglass.hooks;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.view.View;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;
import io.github.igorcv88.oneuiliquidglass.glass.BackgroundBlurBridge;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public final class QuickSettingsEdgeLightTest {
    private Activity activity;
    private View host;
    private Tuning tuning;
    private boolean oldRefract;
    private int oldOptics;

    @Before public void prepare() throws Exception {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        host = new View(activity);
        activity.setContentView(host);
        tuning = Tuning.get();
        oldRefract = tuning.sfRefract; oldOptics = tuning.sfOptics;
        set(tuning, "sfRefract", true); set(tuning, "sfOptics", 11);
        ShadowLog.clear();
    }

    @After public void restore() throws Exception {
        set(tuning, "sfRefract", oldRefract); set(tuning, "sfOptics", oldOptics);
        activity.finish();
    }

    @Test public void closingEitherPopupKeepsTheOtherTileVisibleAndRestoresOnlyItsOwnFill() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.panel(new Controller(host, new Adapter()));
        Object[] tiles = {new Object(), new Object()};
        Object[] backgrounds = {new Object(), new Object()};
        for (int i = 0; i < tiles.length; i++) {
            Object element = new Object();
            edge.element(element, new Object(), 1f, 1f, edge.selected("container"));
            call(edge, "bind", new Class<?>[]{Object.class, Object.class}, element, tiles[i]);
            Object outer = new Object();
            edge.popupOutline(outer, 0x3d20314b00000000L);
            call(edge, "bind", new Class<?>[]{Object.class, Object.class}, outer, backgrounds[i]);
        }
        Class<?>[] pairTypes = {nodes(edge).get(tiles[0]).getClass(), Object.class};
        Class<?>[] coverageTypes = {pairTypes[0], boolean.class};
        for (int i : new int[]{0, 1, 1, 0}) {
            Object active = nodes(edge).get(tiles[i]);
            BlurDrawable other = seed(edge, tiles[1 - i]);
            seed(edge, tiles[i]);
            call(edge, "associatePopup", pairTypes, active, backgrounds[i]);
            assertFalse((Boolean) invoke(edge, "popupDrawn", backgrounds[i]));
            call(edge, "publishPopupCoverage", coverageTypes, active, true);
            assertTrue((Boolean) invoke(edge, "popupDrawn", backgrounds[i]));
            assertFalse((Boolean) invoke(edge, "popupDrawn", backgrounds[1 - i]));
            call(edge, "refresh", new Class<?>[]{});
            assertTrue(other.getAlpha() > 0);
            call(edge, "associatePopup", pairTypes, active, (Object) null);
            assertFalse((Boolean) invoke(edge, "popupDrawn", backgrounds[i]));
            call(edge, "refresh", new Class<?>[]{});
            assertTrue(other.getAlpha() > 0);
        }
    }

    private static Object invoke(Object target, String name, Object arg) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name, Object.class);
        method.setAccessible(true);
        return method.invoke(target, arg);
    }

    /** Equal Compose values must remain independent; an equal unregistered value cannot bind. */
    @Test public void elementsAreMatchedByIdentityAndCompatibleRecompositionKeepsTheRegion() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        Object a = new EqualElement(), b = new EqualElement();
        Object n1 = new Object(), n2 = new Object();
        edge.element(a, new Object(), 1f);
        edge.element(b, new Object(), 1f);
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, new EqualElement(), n1);
        assertEquals(0, nodes(edge).size());
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, a, n1);
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, b, n2);
        assertEquals(2, nodes(edge).size());
        assertEquals(0, ((WeakIdentityMap<?, ?>) get(edge, "elements")).size());
        BlurDrawable d = seed(edge, n1);
        Object replacement = new EqualElement();
        edge.element(replacement, new Object(), 1f);
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, replacement, n1);
        assertSame(d, ((BackgroundBlurBridge) get(nodes(edge).get(n1), "bridge")).drawable);
        assertEquals(2, nodes(edge).size());
        call(edge, "unbind", new Class<?>[]{Object.class}, n1);
        assertEquals(1, nodes(edge).size());
        assertReleased(d);
        call(edge, "unbind", new Class<?>[]{Object.class}, n2);
        assertTrue(nodes(edge).isEmpty());
    }

    /**
     * R5 physical validation: the inner box is clip(shape).background(colour) over RectangleShape,
     * so a shape-only change (QS opening, 70 -> 144.807 px) never updates the BackgroundNode. The
     * region and optics must follow the box's current shape, not the one registered first.
     */
    @Test public void regionAndOpticsFollowTheBoxShapeAfterAShapeOnlyRecomposition() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        Object element = new Object(), node = new Object(), box = new Object(), other = new Object();
        Object registered = new Object(), opening = new Object(), expanded = new Object();
        QsOpticsCoverage.Token token = edge.selected("container");
        token.box = new WeakReference<>(box);
        edge.element(element, registered, 1f, 1f, token);
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, element, node);
        Object e = nodes(edge).get(node);
        Method shapeOf = QuickSettingsEdgeLight.class.getDeclaredMethod("shapeOf", e.getClass());
        shapeOf.setAccessible(true);
        assertSame("until the box reports, the registered shape", registered, shapeOf.invoke(edge, e));
        edge.shape(box, opening);
        assertSame(opening, shapeOf.invoke(edge, e));
        edge.shape(other, expanded);
        assertSame("another box does not move it", opening, shapeOf.invoke(edge, e));
        edge.shape(box, expanded);
        assertSame("the shape the border and clip use now", expanded, shapeOf.invoke(edge, e));
    }

    /** A slider drag removes every region from the compositor (not 1/255), and the lift rebuilds them. */
    @Test public void dragReleasesEveryRegionAndLiftRedrawsTheNodes() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.panel(new Controller(host, new Adapter()));
        Object n1 = bind(edge), n2 = bind(edge);
        BlurDrawable a = seed(edge, n1), b = seed(edge, n2);
        int[] restored = {0};
        edge.onRestore(() -> restored[0]++);
        edge.suppress(true);
        assertReleased(a); assertReleased(b);
        assertEquals(0, a.getAlpha()); assertEquals(0, b.getAlpha());
        assertNull(get(nodes(edge).get(n1), "bridge"));
        assertTrue(edge.suppressed());
        // Refreshes during the drag keep them released.
        edge.status("drag-frame");
        assertNull(get(nodes(edge).get(n1), "bridge"));
        edge.suppress(false);
        assertFalse(edge.suppressed());
        // No Compose runtime here: without invalidateDraw the containers are recomposed instead.
        assertEquals(1, restored[0]);
        edge.suppress(false);
        assertEquals("idempotent", 1, restored[0]);
    }

    @Test public void detailSliderDragPreservesActiveBrightnessAndSoundDetailRegions() throws Exception {
        for (String detailRole : new String[]{QsDetailOwner.BRIGHTNESS_ROLE, QsDetailOwner.SOUND_ROLE}) {
            QuickSettingsEdgeLight edge = edge(true, true, true);
            edge.panel(new Controller(host, new Adapter()));
            Object detailEl = new Object(), detailNode = new Object();
            Object sliderEl = new Object(), sliderNode = new Object();
            edge.element(detailEl, new Shape(), 0f, 1f, edge.selected(detailRole));
            edge.element(sliderEl, new Shape(), 1f, 1f, edge.selected("slider"));
            call(edge, "bind", new Class<?>[]{Object.class, Object.class}, detailEl, detailNode);
            call(edge, "bind", new Class<?>[]{Object.class, Object.class}, sliderEl, sliderNode);
            BlurDrawable detailBlur = seed(edge, detailNode);
            BlurDrawable sliderBlur = seed(edge, sliderNode);

            edge.suppress(true);
            assertFalse(detailRole + " must block grid slider suppression", edge.suppressed());
            assertNotNull(get(nodes(edge).get(detailNode), "bridge"));
            assertNotNull(get(nodes(edge).get(sliderNode), "bridge"));
            assertTrue(detailBlur.getAlpha() > 0);
            assertTrue(sliderBlur.getAlpha() > 0);

            call(edge, "refresh", new Class<?>[0]);
            assertNotNull(get(nodes(edge).get(detailNode), "bridge"));
            assertTrue(detailBlur.getAlpha() > 0);

            // Closing the detail returns to the grid, where grid brightness drag suppression works again.
            call(edge, "unbind", new Class<?>[]{Object.class}, detailNode);
            Object tileNode = bind(edge);
            BlurDrawable tileBlur = seed(edge, tileNode);
            edge.suppress(true);
            assertTrue(edge.suppressed());
            assertReleased(tileBlur);
            edge.suppress(false);
            assertFalse(edge.suppressed());
        }
    }

    @Test public void closingPanelMidDragClearsStaleSuppressionForNextSession() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        MutableAdapter adapter = new MutableAdapter();
        edge.panel(new Controller(host, adapter));
        Object node = bind(edge);
        seed(edge, node);
        edge.suppress(true);
        assertTrue(edge.suppressed());
        adapter.expansionFraction.value = 0f;
        edge.check();
        assertFalse("panel exit must clear stale slider suppression", edge.suppressed());
    }

    public static final class DrawInvalidation {
        static int count;
        public static void invalidate(Object node){count++;}
    }
    @Test public void changingBackdropRedrawsCachedOpticalNodesOnlyWhileOpen() throws Exception {
        QuickSettingsEdgeLight edge=edge(true,true,true);
        Object first=bind(edge),second=bind(edge);
        assertNotSame(first,second);
        DrawInvalidation.count=0;
        set(edge,"invalidateDraw",DrawInvalidation.class.getMethod("invalidate",Object.class));
        set(edge,"visible",true);
        boolean[] light={false};
        edge.optics(null,()->light[0],()->.36d);
        light[0]=true;
        edge.backdropChanged();
        assertEquals(2,DrawInvalidation.count);
        assertTrue(ShadowLog.getLogsForTag("OULG").stream().anyMatch(log->
                log.msg.contains("QS_EDGE_SCENE_REDRAW") && log.msg.contains("light=true")
                        && log.msg.contains("invalidated=2")));
        set(edge,"visible",false);
        edge.backdropChanged();
        assertEquals("closed panel has no optical redraw",2,DrawInvalidation.count);
    }

    public static final class NodeInvalidation {
        static final Map<Object, Integer> counts = new java.util.IdentityHashMap<>();
        public static void invalidate(Object node) { counts.merge(node, 1, Integer::sum); }
        static int of(Object node) { return counts.getOrDefault(node, 0); }
    }

    /** One second of the colour watch, as sampled every 33 ms, with an unchanged route. */
    private void colorSamples(QuickSettingsEdgeLight edge, int samples) throws Exception {
        for (int i = 0; i < samples; i++) {
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(33));
            call(edge, "reconcileCentralChroma", new Class<?>[]{String.class, boolean.class}, "colorSync", false);
        }
    }

    private QuickSettingsEdgeLight chromaEdge(Object drawn, Object undrawn) throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.panel(new Controller(host, new Adapter()));
        for (Object node : new Object[]{drawn, undrawn}) {
            Object element = new Object();
            edge.element(element, new Shape(), 1f, 1f, edge.selected("container"));
            call(edge, "bind", new Class<?>[]{Object.class, Object.class}, element, node);
            set(nodes(edge).get(node), "chromaEligible", true);
        }
        NodeInvalidation.counts.clear();
        set(edge, "invalidateDraw", NodeInvalidation.class.getMethod("invalidate", Object.class));
        set(edge, "visible", true);
        drawn(edge, drawn);
        return edge;
    }

    /** What optics() records once a node drew with the current route. */
    private void drawn(QuickSettingsEdgeLight edge, Object node) throws Exception {
        Method resolve = QuickSettingsEdgeLight.class.getDeclaredMethod("resolveCentralChroma");
        resolve.setAccessible(true);
        Object route = resolve.invoke(edge);
        set(nodes(edge).get(node), "lastCentralDrawnChroma", route);
        set(edge, "lastCentralRoute", route);
    }

    /** A bound node that is not on screen (another pager page) must not redraw the visible ones 30 times a second. */
    @Test public void nodeThatNeverDrawsDoesNotKeepTheVisibleContainersRedrawing() throws Exception {
        Object visible = new Object(), offscreen = new Object();
        QuickSettingsEdgeLight edge = chromaEdge(visible, offscreen);
        ShadowLog.clear();
        colorSamples(edge, 300);
        assertEquals("a node already drawn with this route is left alone", 0, NodeInvalidation.of(visible));
        assertTrue("the undrawn node is asked at least once", NodeInvalidation.of(offscreen) >= 1);
        assertTrue("and only a bounded number of times, was " + NodeInvalidation.of(offscreen),
                NodeInvalidation.of(offscreen) <= 6);
        assertEquals("an unchanged route writes no log line per sample", 0,
                ShadowLog.getLogsForTag("OULG").stream()
                        .filter(l -> l.msg.contains("QS_CENTRAL_CHROMA_ROUTE")).count());
    }

    /** A colour-mode switch still reaches every container on that same sample, drawn or not. */
    @Test public void colorModeSwitchRedrawsEveryContainerAtOnce() throws Exception {
        Object visible = new Object(), offscreen = new Object();
        QuickSettingsEdgeLight edge = chromaEdge(visible, offscreen);
        colorSamples(edge, 300);
        NodeInvalidation.counts.clear();
        ShadowLog.clear();
        set(edge, "displayHdrRatio", 2f);
        call(edge, "reconcileCentralChroma", new Class<?>[]{String.class, boolean.class}, "hdrChange", false);
        assertEquals(1, NodeInvalidation.of(visible));
        assertEquals(1, NodeInvalidation.of(offscreen));
        assertEquals(1, ShadowLog.getLogsForTag("OULG").stream()
                .filter(l -> l.msg.contains("QS_CENTRAL_CHROMA_ROUTE") && l.msg.contains("invalidated=2")).count());
        drawn(edge, visible); drawn(edge, offscreen);
        NodeInvalidation.counts.clear();
        colorSamples(edge, 60);
        assertTrue("settled", NodeInvalidation.counts.isEmpty());
    }

    /** The chroma loop used to repair this by accident; it is now asked for once, on that frame. */
    @Test public void tileWithoutARegionIsRecordedAgainOnceWhenThePopupDetailFadesOut() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.panel(new Controller(host, new Adapter()));
        PopupNode detail = new PopupNode(1320, 1380, 0f, 0f), tile = new PopupNode(300, 100, 40f, 40f);
        for (Object[] b : new Object[][]{{detail, io.github.igorcv88.oneuiliquidglass.hooks.QsDetailOwner.POPUP_ROLE}, {tile, "container"}}) {
            Object element = new Object();
            edge.element(element, new Shape(), 1f, 1f, edge.selected((String) b[1]));
            call(edge, "bind", new Class<?>[]{Object.class, Object.class}, element, b[0]);
        }
        call(edge, "refresh", new Class<?>[0]);
        set(nodes(edge).get(tile), "popupDetailOwner", new WeakReference<Object>(detail));
        NodeInvalidation.counts.clear();
        set(edge, "invalidateDraw", NodeInvalidation.class.getMethod("invalidate", Object.class));
        call(edge, "refresh", new Class<?>[0]);
        assertEquals("still covered", 0, NodeInvalidation.of(tile));
        detail.coordinator.layer.graphicsLayer.impl.alpha = 0f;
        for (int i = 0; i < 5; i++) call(edge, "refresh", new Class<?>[0]);
        assertEquals(1, NodeInvalidation.of(tile));
    }

    @Test public void everyInactiveGateReleasesAnExistingDrawable() throws Exception {
        for (String gate : new String[]{"option-off", "master-off", "sfrefract-off", "optics-version", "missing-host", "not-ready"}) {
            set(tuning, "sfRefract", true); set(tuning, "sfOptics", 11);
            boolean option = !gate.equals("option-off"), master = !gate.equals("master-off");
            QuickSettingsEdgeLight edge = edge(option && master, option, master);
            Object node = bind(edge);
            BlurDrawable d = seed(edge, node);
            if (gate.equals("sfrefract-off")) set(tuning, "sfRefract", false);
            if (gate.equals("optics-version")) set(tuning, "sfOptics", 9);
            if (gate.equals("missing-host")) set(edge, "host", new WeakReference<View>(null));
            if (gate.equals("not-ready")) set(edge, "ready", false);
            edge.status("gate-test");
            assertReleased(d);
            assertTrue(gate, ShadowLog.getLogsForTag("OULG").stream()
                    .anyMatch(log -> log.msg.contains("blocked=" + gate)));
        }
    }

    @Test public void unreadableExpansionKeepsTheFadeGuardAndNeverClaimsVisibility() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.panel(new Controller(host, new Object()));
        Object node = bind(edge);
        BlurDrawable d = seed(edge, node);
        edge.status("unreadable-test");
        assertEquals(0f, (Float) get(edge, "edgeFade"), 0f);
        assertTrue(ShadowLog.getLogsForTag("OULG").stream()
                .anyMatch(log -> log.msg.contains("expansionReadable=false")));
        assertFalse(ShadowLog.getLogsForTag("OULG").stream()
                .anyMatch(log -> log.msg.contains("phase=region-visible")));
        // A retained display list intentionally uses 1/255, not permanent full opacity.
        assertReleased(d);
    }

    @Test public void hostDetachAndHostReplacementReleaseRegionsAndRemoveObservers() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.panel(new Controller(host, new Adapter()));
        Object node = bind(edge);
        BlurDrawable first = seed(edge, node);
        activity.setContentView(new View(activity));
        assertReleased(first);
        assertNull(get(edge, "observed"));
        assertNull(get(edge, "settledSnapshot"));
        BlurDrawable second = seed(edge, node);
        edge.panel(new Controller(new View(activity), new Adapter()));
        assertReleased(second);
        assertNotNull(get(edge, "observed"));
        call(edge, "unbind", new Class<?>[]{Object.class}, node);
        assertTrue(nodes(edge).isEmpty());
    }

    @Test public void alphaSnapshotIsTakenAfterRefreshEvenWhenNoNewDrawOccurs() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.panel(new Controller(host, new Adapter()));
        Object node = bind(edge);
        BlurDrawable d = seed(edge, node);
        set(nodes(edge).get(node), "drawn", true);
        host.setAlpha(.4f);
        edge.status("alpha-test");
        assertEquals(102, d.getAlpha());
        assertTrue(ShadowLog.getLogsForTag("OULG").stream()
                .anyMatch(log -> log.msg.contains("alphaSentMin=102") && log.msg.contains("edgeFade=0.4")));
        host.setScaleX(.9f);
        edge.status("scale-test");
        assertReleased(d);
        assertEquals(0f, (Float) get(edge, "edgeFade"), 0f);
    }

    /** The pre-draw listener stays on the shade window with the option off (its default). */
    @Test public void inactiveFramesSkipTheExpansionReadAndKeepReleasing() throws Exception {
        QuickSettingsEdgeLight edge = edge(false, false, true);
        CountingAdapter adapter = new CountingAdapter();
        edge.panel(new Controller(host, adapter));
        Object node = bind(edge);
        BlurDrawable d = seed(edge, node);
        int reads = adapter.expansionFraction.reads;
        for (int i = 0; i < 5; i++) call(edge, "refresh", new Class<?>[0]);
        assertEquals(reads, adapter.expansionFraction.reads);
        assertReleased(d);
        // A snapshot (toggle, config callback) still records the fade inputs.
        edge.status("off-snapshot");
        assertTrue(adapter.expansionFraction.reads > reads);
    }

    private QuickSettingsEdgeLight edge(boolean enabled, boolean option, boolean master) throws Exception {
        QuickSettingsEdgeLight e = new QuickSettingsEdgeLight(getClass().getClassLoader(),
                () -> enabled, () -> option, () -> master);
        set(e, "ready", true);
        set(e, "host", new WeakReference<>(host));
        return e;
    }

    @Test public void invalidSizeReleasesAnAlreadyAllocatedRegion() throws Exception {
        QuickSettingsEdgeLight edge=edge(true,true,true);edge.panel(new Controller(host,new Adapter()));Object node=bind(edge);BlurDrawable d=seed(edge,node);
        set(edge,"getSize",EmptyScope.class.getMethod("size"));
        call(edge,"draw",new Class<?>[]{Object.class,Object.class},node,new EmptyScope());
        assertReleased(d);
        assertEquals(true,get(edge,"ready"));
    }

    @Test public void softwareCanvasAndMissingRootReleaseOldRegions() throws Exception {
        for(boolean hardware:new boolean[]{false,true}) {
            QuickSettingsEdgeLight edge=edge(true,true,true);
            edge.panel(new Controller(host,new Adapter()));
            Object element=new Object(),node=new Object();
            edge.element(element,new Shape(),1);
            call(edge,"bind",new Class<?>[]{Object.class,Object.class},element,node);
            BlurDrawable d=seed(edge,node);
            set(edge,"getSize",Scope.class.getMethod("size"));set(edge,"getDensity",Scope.class.getMethod("density"));
            set(edge,"drawContext",Scope.class.getMethod("context"));
            set(edge,"contextCanvas",DrawContext.class.getMethod("canvas"));
            set(edge,"nativeCanvas",CanvasWrapper.class.getField("raw"));
            set(edge,"topStart",Shape.class.getField("corner"));
            set(edge,"toPx",Corner.class.getMethod("radius",Object.class,long.class));
            if(hardware){RootlessView v=new RootlessView(activity);activity.setContentView(v);set(edge,"host",new WeakReference<>(v));}
            call(edge,"draw",new Class<?>[]{Object.class,Object.class},node,new Scope(hardware));
            assertReleased(d);
            assertEquals(true,get(edge,"ready"));
            String reason=hardware?"missing-viewroot":"nonhardware-canvas";
            assertTrue(ShadowLog.getLogsForTag("OULG").stream().anyMatch(log->log.msg.contains("reason="+reason)));
        }
    }

    @Test public void closeReleasesAndLateDrawCannotRecreateThenReopenInvalidates() throws Exception {
        QuickSettingsEdgeLight edge=edge(true,true,true);
        MutableAdapter adapter=new MutableAdapter();
        edge.panel(new Controller(host,adapter));
        Object node=bind(edge); BlurDrawable d=seed(edge,node);
        adapter.expansionFraction.value=0f;
        edge.check(); assertReleased(d);
        assertNull(get(nodes(edge).get(node),"bridge"));
        call(edge,"draw",new Class<?>[]{Object.class,Object.class},node,new EmptyScope());
        assertNull(get(nodes(edge).get(node),"bridge"));
        assertTrue(ShadowLog.getLogsForTag("OULG").stream().anyMatch(l -> l.msg.contains("event=QS_EDGE_EXIT")
                && l.msg.contains("regionsAfter=0 alphaPositiveAfter=0")));
        int[] invalidations={0}; edge.onRestore(()->invalidations[0]++);
        adapter.expansionFraction.value=1f; edge.check();
        assertEquals(1,invalidations[0]);
    }
    @Test public void hiddenAndZeroAncestorAlphaReleaseWithoutOneAlphaGuard() throws Exception {
        for(boolean hidden:new boolean[]{true,false}) {
            host.setVisibility(View.VISIBLE);host.setAlpha(1f);
            QuickSettingsEdgeLight edge=edge(true,true,true);edge.panel(new Controller(host,new Adapter()));
            Object node=bind(edge);BlurDrawable d=seed(edge,node);
            if(hidden)host.setVisibility(View.INVISIBLE);else host.setAlpha(0f);
            edge.check();assertReleased(d);
            edge.suppress(true);edge.suppress(false);
            assertNull(get(nodes(edge).get(node),"bridge"));
        }
    }
    /**
     * The AGSL path honours a drag like the compositor path: faded capsules draw no light and
     * report nothing (their outline state stays), the dragged slider's container still draws, and
     * every reported result reaches the per-capsule outline owner.
     */
    @Test public void dragSkipsOpticsOfFadedCapsulesButNotTheSlider() throws Exception {
        Field broken = QsCapsuleOptics.class.getDeclaredField("broken"); broken.setAccessible(true);
        Object wasBroken = broken.get(null); broken.set(null, false);
        try {
            QuickSettingsEdgeLight edge = edge(true, true, true);
            edge.panel(new Controller(host, new Adapter()));
            edge.optics(new QsCapsuleOptics(), () -> false);
            java.util.List<String> results = new java.util.ArrayList<>();
            edge.onOptics((t, drawn, session) -> results.add(t.role + ":" + drawn));
            Object tile = new Object(), slider = new Object(), tileNode = new Object(), sliderNode = new Object();
            edge.element(tile, new Shape(), 1, 1f, edge.selected("container"));
            edge.element(slider, new Shape(), 1, 1f, edge.selected("slider"));
            call(edge, "bind", new Class<?>[]{Object.class, Object.class}, tile, tileNode);
            call(edge, "bind", new Class<?>[]{Object.class, Object.class}, slider, sliderNode);
            set(edge,"getSize",Scope.class.getMethod("size"));set(edge,"getDensity",Scope.class.getMethod("density"));
            set(edge,"drawContext",Scope.class.getMethod("context"));
            set(edge,"contextCanvas",DrawContext.class.getMethod("canvas"));
            set(edge,"nativeCanvas",CanvasWrapper.class.getField("raw"));
            set(edge,"topStart",Shape.class.getField("corner"));
            set(edge,"toPx",Corner.class.getMethod("radius",Object.class,long.class));
            Class<?>[] sig = {Object.class, Object.class};
            // A software canvas cannot run the shader: an honest failure, reported for both.
            call(edge, "optics", sig, tileNode, new Scope(false));
            call(edge, "optics", sig, sliderNode, new Scope(false));
            assertEquals(java.util.Arrays.asList("container:false", "slider:false"), results);
            results.clear();
            edge.suppress(true);
            call(edge, "optics", sig, tileNode, new Scope(false));
            call(edge, "optics", sig, sliderNode, new Scope(false));
            assertEquals("only the dragged slider's container is drawn", java.util.Collections.singletonList("slider:false"), results);
            results.clear();
            edge.suppress(false);
            call(edge, "optics", sig, tileNode, new Scope(false));
            assertEquals(java.util.Collections.singletonList("container:false"), results);
        } finally { broken.set(null, wasBroken); }
    }
    /** A flat/invalid Compose corner must not be counted as AGSL light or dim the native rim. */
    @Test public void invalidCornerRestoresTheFullRimWithoutEnteringTheShader() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.optics(new QsCapsuleOptics(), () -> false);
        Object element = new Object(), node = new Object();
        edge.element(element, new ZeroCornerShape(), 4f, 1f, edge.selected("container"));
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, element, node);
        set(edge, "getSize", Scope.class.getMethod("size"));
        set(edge, "getDensity", Scope.class.getMethod("density"));
        set(edge, "drawContext", Scope.class.getMethod("context"));
        set(edge, "contextCanvas", DrawContext.class.getMethod("canvas"));
        set(edge, "nativeCanvas", CanvasWrapper.class.getField("raw"));
        set(edge, "topStart", ZeroCornerShape.class.getField("corner"));
        set(edge, "toPx", Corner.class.getMethod("radius", Object.class, long.class));

        QsLitRims rims = new QsLitRims();
        Object box = new Object();
        assertTrue(rims.report(box, true, 0L));
        assertTrue(rims.lit(box));
        java.util.List<Boolean> results = new java.util.ArrayList<>();
        edge.onOptics((token, drawn, session) -> {
            results.add(drawn);
            rims.report(box, drawn, session);
        });

        // The synthetic shape has topStart=0; a 4px border produces AGSL radius=-4.
        // Even with a hardware canvas, the shader must not report a successful draw.
        call(edge, "optics", new Class<?>[]{Object.class, Object.class}, node, new Scope(true));
        call(edge, "optics", new Class<?>[]{Object.class, Object.class}, node, new Scope(true));
        assertEquals(java.util.Arrays.asList(false, false), results);
        assertFalse("invalid geometry must restore the full Compose outline", rims.lit(box));
        assertEquals("one bounded diagnostic per bound node", 1L,
                ShadowLog.getLogsForTag("OULG").stream()
                        .filter(l -> l.msg.contains("event=QS_OPTICS_INVALID_RADIUS")).count());
        assertTrue(ShadowLog.getLogsForTag("OULG").stream()
                .anyMatch(l -> l.msg.contains("event=QS_OPTICS_INVALID_RADIUS")
                        && l.msg.contains("radius=-4.0") && l.msg.contains("effective=-1.0")));
    }

    @Test public void duplicateUpdateOfSameElementDoesNotLoseBinding() throws Exception {
        QuickSettingsEdgeLight edge=edge(true,true,true);
        Object element=new Object(),node=new Object();edge.element(element,new Object(),1);
        call(edge,"bind",new Class<?>[]{Object.class,Object.class},element,node);
        BlurDrawable d=seed(edge,node);
        call(edge,"bind",new Class<?>[]{Object.class,Object.class},element,node);
        assertNotNull(get(nodes(edge).get(node),"bridge"));assertTrue(d.isVisible());
    }

    /**
     * Front B1+B2: PopupDetailSceneKt#DetailBG (popup-detail) owns optics directly with its
     * RoundedCornerShape and parks any surrounded inner container so there is no double border;
     * when the popup closes, tiles recover SF + AGSL + litRim across Wi-Fi <-> Bluetooth cycles.
     */
    @Test public void popupDetailOwnsOpticsParksInnerTileAndRecoversAfterCloseInBothOrders() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.panel(new Controller(host, new Adapter()));
        edge.optics(new QsCapsuleOptics(), () -> false);
        set(edge, "getSize", PopupScope.class.getMethod("size"));
        set(edge, "getDensity", PopupScope.class.getMethod("density"));
        set(edge, "drawContext", PopupScope.class.getMethod("context"));
        set(edge, "contextCanvas", DrawContext.class.getMethod("canvas"));
        set(edge, "nativeCanvas", CanvasWrapper.class.getField("raw"));
        set(edge, "topStart", Shape.class.getField("corner"));
        set(edge, "toPx", Corner.class.getMethod("radius", Object.class, long.class));
        set(edge, "surrounds", (QuickSettingsEdgeLight.Surrounds) (outer, inner, w, h, inset) -> {
            PopupCoordinator o = ((PopupNode) outer).coordinator;
            PopupCoordinator i = ((PopupNode) inner).coordinator;
            if (!QsComposeGeometry.popupSizeMatches(o.w, o.h, w, h, inset)) return false;
            int bits = Float.floatToRawIntBits(inset);
            long localInset = ((long) bits << 32) | (bits & 0xffffffffL);
            return QsComposeGeometry.alignedPopupOrigin(o.localToRoot_MK_Hz9U(localInset), i.localToRoot_MK_Hz9U(0L));
        });

        QsLitRims rims = new QsLitRims();
        Object wifiBox = new Object(), btBox = new Object();
        Object wifiEl = new Object(), btEl = new Object();
        PopupNode wifiNode = new PopupNode(1312, 1372, 104f, 204f);
        PopupNode btNode = new PopupNode(1312, 1372, 104f, 204f);
        QsOpticsCoverage.Token wifiTok = edge.selected("container");
        wifiTok.box = new WeakReference<>(wifiBox);
        QsOpticsCoverage.Token btTok = edge.selected("container");
        btTok.box = new WeakReference<>(btBox);
        edge.element(wifiEl, new Shape(), 1.25f, 1f, wifiTok);
        edge.element(btEl, new Shape(), 1.25f, 1f, btTok);
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, wifiEl, wifiNode);
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, btEl, btNode);

        BlurDrawable wifiBlur = seed(edge, wifiNode);
        BlurDrawable btBlur = seed(edge, btNode);
        rims.report(wifiBox, true, 1L);
        rims.report(btBox, true, 1L);

        edge.onOptics((token, drawn, session) -> {
            Object box = token.box == null ? null : token.box.get();
            boolean transientGeom = !drawn && "invalid-corner-radius".equals(token.fallback);
            rims.report(box, drawn, session, transientGeom);
        });

        // Open Wi-Fi popup-detail surrounding wifiNode (outer 1320x1380 at 100,200; inner 1312x1372 at 104,204; inset=4).
        // Repeat for Bluetooth and reverse order in the same session.
        PopupNode[] tileNodes = {wifiNode, btNode};
        BlurDrawable[] tileBlurs = {wifiBlur, btBlur};
        Object[] tileBoxes = {wifiBox, btBox};
        for (int idx : new int[]{0, 1, 1, 0}) {
            Object detailEl = new Object();
            PopupNode detailNode = new PopupNode(1320, 1380, 100f, 200f);
            edge.element(detailEl, new Shape(), 0f, 1f, edge.selected(QsDetailOwner.POPUP_ROLE));
            call(edge, "bind", new Class<?>[]{Object.class, Object.class}, detailEl, detailNode);

            // Inner container draw while surrounded by active popup-detail must park its SF region.
            PopupScope innerScope = new PopupScope(1312, 1372, 3.2f, true);
            call(edge, "draw", new Class<?>[]{Object.class, Object.class}, tileNodes[idx], innerScope);
            assertEquals("surrounded inner tile must park SF region", 0, tileBlurs[idx].getAlpha());

            // Refresh must keep inner tile parked while popup-detail is active.
            call(edge, "refresh", new Class<?>[0]);
            assertEquals("refresh must not unpark surrounded inner tile", 0, tileBlurs[idx].getAlpha());
            assertTrue("other tile stays visible", tileBlurs[1 - idx].getAlpha() > 0);

            // Popup-detail detaches -> inner tile invalidates retained display list and recovers SF.
            DrawInvalidation.count = 0;
            set(edge, "invalidateDraw", DrawInvalidation.class.getMethod("invalidate", Object.class));
            call(edge, "unbind", new Class<?>[]{Object.class}, detailNode);
            assertEquals("unbinding popup-detail must immediately invalidate inner tile display list",
                    1, DrawInvalidation.count);
            call(edge, "refresh", new Class<?>[0]);
            assertTrue("tile SF alpha restores after popup closes", tileBlurs[idx].getAlpha() > 0);

            // Simulate 1 transient zero-corner frame on return to grid: holds attenuated rim without flicker.
            assertFalse(rims.report(tileBoxes[idx], false, 1L, true));
            assertTrue("single transient zero-corner frame must not flicker rim", rims.lit(tileBoxes[idx]));
            assertFalse(rims.report(tileBoxes[idx], true, 1L, false));
            assertTrue("tile litRim stays active after popup close", rims.lit(tileBoxes[idx]));
        }
    }

    @Test public void configureClampsBlurPxAndTransientZeroCornerParksContainerBridge() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.panel(new Controller(host, new Adapter()));
        assertEquals(12, ((Integer) get(edge, "blurPx")).intValue());
        edge.configure(6);
        assertEquals(12, ((Integer) get(edge, "blurPx")).intValue());
        edge.configure(0);
        assertEquals(12, ((Integer) get(edge, "blurPx")).intValue());
        edge.configure(18);
        assertEquals(18, ((Integer) get(edge, "blurPx")).intValue());
        edge.configure(64);
        assertEquals(32, ((Integer) get(edge, "blurPx")).intValue());

        // Transient zero-corner frame on return from submenu must park (not destroy) the container's bridge,
        // and shape() delivering the real shape clears invalidTag immediately.
        Object box = new Object(), el = new Object(), node = new Object();
        QsOpticsCoverage.Token tok = edge.selected("container");
        tok.box = new WeakReference<>(box);
        ZeroCornerShape flat = new ZeroCornerShape();
        edge.element(el, flat, 1.25f, 1f, tok);
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, el, node);
        BlurDrawable blur = seed(edge, node);
        set(edge, "getSize", PopupScope.class.getMethod("size"));
        set(edge, "getDensity", PopupScope.class.getMethod("density"));
        set(edge, "topStart", ZeroCornerShape.class.getField("corner"));
        set(edge, "toPx", Corner.class.getMethod("radius", Object.class, long.class));

        call(edge, "draw", new Class<?>[]{Object.class, Object.class},
                node, new PopupScope(652, 282, 3.2f, true));
        assertNotNull("transient zero-corner must park instead of destroying container bridge",
                get(nodes(edge).get(node), "bridge"));
        assertEquals(0, blur.getAlpha());
        assertTrue((Boolean) get(nodes(edge).get(node), "invalidTag"));

        edge.shape(box, new Shape());
        assertFalse("shape update clears invalidTag for immediate recovery",
                (Boolean) get(nodes(edge).get(node), "invalidTag"));
    }

    @Test public void initiallyTransparentContainerRequestsOneVisibleRecording() throws Exception {
        String role = "container";
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.panel(new Controller(host, new Adapter()));
        set(edge, "visible", true);
        DrawInvalidation.count = 0;
        set(edge, "invalidateDraw", DrawInvalidation.class.getMethod("invalidate", Object.class));
        Object detailEl = new Object();
        PopupNode detailNode = new PopupNode(1320, 1380, 0f, 0f);
        detailNode.coordinator.layer.graphicsLayer.impl.alpha = 0f;
        edge.element(detailEl, new Shape(), 1f, 1f, edge.selected(role));
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, detailEl, detailNode);
        // First draw while alpha == 0: bridge remains null, awaitingVisibleDraw MUST be armed.
        call(edge, "draw", new Class<?>[]{Object.class, Object.class},
                detailNode, new PopupScope(1320, 1380, 3.2f, true));
        assertNull(get(nodes(edge).get(detailNode), "bridge"));
        assertTrue(role + " must arm awaitingVisibleDraw even when bridge is null",
                (Boolean) get(nodes(edge).get(detailNode), "awaitingVisibleDraw"));
        // Refresh while still alpha == 0: must not invalidate yet.
        call(edge, "refresh", new Class<?>[0]);
        assertEquals(0, DrawInvalidation.count);
        // Opening animation brings GraphicsLayer alpha > 0 without Compose redrawing:
        // refresh() must invalidate the retained display list once so drawBound runs again.
        detailNode.coordinator.layer.graphicsLayer.impl.alpha = 1f;
        call(edge, "refresh", new Class<?>[0]);
        assertEquals(role + " must invalidate retained display list when alpha turns positive",
                1, DrawInvalidation.count);
        // Second refresh without another draw must not loop per-frame invalidation.
        call(edge, "refresh", new Class<?>[0]);
        assertEquals(1, DrawInvalidation.count);
    }

    @Test public void compatibleContainerRebindParksAndBridgePoolReusesAcrossUnbindAndClearsOnClose() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        MutableAdapter adapter = new MutableAdapter();
        edge.panel(new Controller(host, adapter));
        Object el1 = new Object(), node1 = new Object();
        edge.element(el1, new Shape(), 1f, 1f, edge.selected("container"));
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, el1, node1);
        BlurDrawable blur1 = seed(edge, node1);
        Object fakeRoot = new Object();
        set(nodes(edge).get(node1), "root", fakeRoot);

        // Compatible rebind of a container keeps its bridge parked instead of destroying via JNI.
        Object el2 = new Object();
        edge.element(el2, new Shape(), 1f, 1f, edge.selected("container"));
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, el2, node1);
        BackgroundBlurBridge retained = (BackgroundBlurBridge) get(nodes(edge).get(node1), "bridge");
        assertNotNull("compatible container rebind must keep bridge", retained);
        assertSame(blur1, retained.drawable);
        assertEquals("rebound bridge is parked until next draw", 0, blur1.getAlpha());

        set(edge, "visible", true);
        DrawInvalidation.count = 0;
        set(edge, "invalidateDraw", DrawInvalidation.class.getMethod("invalidate", Object.class));
        call(edge, "refresh", new Class<?>[0]);
        call(edge, "refresh", new Class<?>[0]);
        assertEquals("no old geometry before recording", 0, blur1.getAlpha());
        assertEquals("request the new recording once", 1, DrawInvalidation.count);

        // Unbind while panel is open recycles bridge into bounded pool for the same ViewRootImpl.
        set(edge, "visible", true);
        call(edge, "unbind", new Class<?>[]{Object.class}, node1);
        assertEquals("one bridge pooled for same root", 1, ((List<?>) get(edge, "bridgePool")).size());
        assertTrue("pooled bridge stays parked, not destroyed", blur1.isVisible());

        // Acquiring for the same root pops the recycled bridge.
        Method acquire = QuickSettingsEdgeLight.class.getDeclaredMethod("acquirePooledBridge", Object.class);
        acquire.setAccessible(true);
        BackgroundBlurBridge reused = (BackgroundBlurBridge) acquire.invoke(edge, fakeRoot);
        assertSame(retained, reused);
        assertEquals(0, ((List<?>) get(edge, "bridgePool")).size());

        // Re-pool and close panel: panel exit must release every pooled bridge (zero orphans).
        Object el3 = new Object(), node3 = new Object();
        edge.element(el3, new Shape(), 1f, 1f, edge.selected("container"));
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, el3, node3);
        set(nodes(edge).get(node3), "bridge", reused);
        set(nodes(edge).get(node3), "root", fakeRoot);
        call(edge, "unbind", new Class<?>[]{Object.class}, node3);
        assertEquals(1, ((List<?>) get(edge, "bridgePool")).size());

        adapter.expansionFraction.value = 0f;
        edge.check();
        assertEquals("panel close must drain bridge pool", 0, ((List<?>) get(edge, "bridgePool")).size());
        assertReleased(blur1);
    }

    /**
     * P0 regression (Brightness & Sound): if the first Compose draw occurs while the opening
     * transition GraphicsLayer has impl.alpha == 0 (bridge is still null), refresh() must
     * invalidate the retained display list as soon as alpha becomes positive. Likewise, if the
     * rounded clip was initially absent/zero (invalidTag), refresh() must re-evaluate once a
     * valid clip appears without looping per frame.
     */
    @Test public void outerDetailRecoversFromZeroInitialAlphaAndDelayedRoundedClipOnRetainedDisplayList() throws Exception {
        for (String role : new String[]{QsDetailOwner.BRIGHTNESS_ROLE, QsDetailOwner.SOUND_ROLE}) {
            QuickSettingsEdgeLight edge = edge(true, true, true);
            edge.panel(new Controller(host, new Adapter()));
            DrawInvalidation.count = 0;
            set(edge, "invalidateDraw", DrawInvalidation.class.getMethod("invalidate", Object.class));
            set(edge, "getSize", PopupScope.class.getMethod("size"));
            set(edge, "getDensity", PopupScope.class.getMethod("density"));
            set(edge, "drawContext", PopupScope.class.getMethod("context"));
            set(edge, "contextCanvas", DrawContext.class.getMethod("canvas"));
            set(edge, "nativeCanvas", CanvasWrapper.class.getField("raw"));

            Object detailEl = new Object();
            PopupNode detailNode = new PopupNode(1320, 1380, 0f, 0f);
            detailNode.coordinator.layer.graphicsLayer.impl.alpha = 0f;
            edge.element(detailEl, null, 0f, 1f, edge.selected(role));
            call(edge, "bind", new Class<?>[]{Object.class, Object.class}, detailEl, detailNode);

            // First draw while alpha == 0: bridge remains null, awaitingVisibleDraw MUST be armed.
            call(edge, "draw", new Class<?>[]{Object.class, Object.class},
                    detailNode, new PopupScope(1320, 1380, 3.2f, true));
            assertNull(get(nodes(edge).get(detailNode), "bridge"));
            assertTrue(role + " must arm awaitingVisibleDraw even when bridge is null",
                    (Boolean) get(nodes(edge).get(detailNode), "awaitingVisibleDraw"));

            // Refresh while still alpha == 0: must not invalidate yet.
            call(edge, "refresh", new Class<?>[0]);
            assertEquals(0, DrawInvalidation.count);

            // Opening animation brings GraphicsLayer alpha > 0 without Compose redrawing:
            // refresh() must invalidate the retained display list once so drawBound runs again.
            detailNode.coordinator.layer.graphicsLayer.impl.alpha = 1f;
            call(edge, "refresh", new Class<?>[0]);
            assertEquals(role + " must invalidate retained display list when alpha turns positive",
                    1, DrawInvalidation.count);
            // Second refresh without another draw must not loop per-frame invalidation.
            call(edge, "refresh", new Class<?>[0]);
            assertEquals(1, DrawInvalidation.count);

            // Now draw with alpha == 1 but clip still missing -> invalidTag == true.
            call(edge, "draw", new Class<?>[]{Object.class, Object.class},
                    detailNode, new PopupScope(1320, 1380, 3.2f, true));
            assertTrue((Boolean) get(nodes(edge).get(detailNode), "invalidTag"));
            // When clip is still missing, refresh does not spam invalidation.
            call(edge, "refresh", new Class<?>[0]);
            assertEquals(1, DrawInvalidation.count);

            // Once the rounded clip outline becomes available on the wrapper, refresh invalidates once.
            android.graphics.Outline round = new android.graphics.Outline();
            round.setRoundRect(0, 0, 1320, 1380, 144f);
            detailNode.coordinator.layer.graphicsLayer.impl.clip = true;
            detailNode.coordinator.layer.outlineResolver.cachedOutline = round;
            call(edge, "refresh", new Class<?>[0]);
            assertEquals(role + " must re-admit once wrapper rounded clip becomes valid",
                    2, DrawInvalidation.count);
        }
    }

    @Test public void detailOpenReadsLiveAlphaEvenWhenTraversalCachedZero() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.panel(new Controller(host, new Adapter()));
        Object detailEl = new Object();
        PopupNode detailNode = new PopupNode(1320, 1260, 0f, 0f);
        detailNode.coordinator.layer.graphicsLayer.impl.alpha = 0f;
        edge.element(detailEl, null, 0f, 1f, edge.selected(QsDetailOwner.SOUND_ROLE));
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, detailEl, detailNode);

        // Prime traversal cache with alpha=0f during opening frame.
        call(edge, "refresh", new Class<?>[0]);
        // Now detail becomes visible (alpha=1f) before the next pre-draw resets traversal.
        detailNode.coordinator.layer.graphicsLayer.impl.alpha = 1f;
        edge.suppress(true);
        assertFalse("live detail alpha must block slider suppression even with stale traversal cache",
                edge.suppressed());
    }

    @Test public void gridViewportReportBudgetsResetOnNewPanelSession() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        MutableAdapter adapter = new MutableAdapter();
        edge.panel(new Controller(host, adapter));
        Object node = bind(edge);
        Object e = nodes(edge).get(node);
        set(e, "gridReports", 8);
        set(e, "gridViewportReports", 12);
        set(e, "lastGridViewportKey", "5:true:false:6");
        adapter.expansionFraction.value = 0f;
        edge.check();
        adapter.expansionFraction.value = 1f;
        edge.check();
        assertEquals(0, ((Integer) get(e, "gridReports")).intValue());
        assertEquals(0, ((Integer) get(e, "gridViewportReports")).intValue());
        assertNull(get(e, "lastGridViewportKey"));
    }

    @Test public void activePopupDetailCountTracksBindAndUnbindAndDetailAdmitDeduplicatesMorphSizes() throws Exception {
        QuickSettingsEdgeLight edge = edge(true, true, true);
        edge.panel(new Controller(host, new Adapter()));
        assertEquals(0, ((Integer) get(edge, "activePopupDetails")).intValue());

        Object el1 = new Object(), node1 = new Object();
        edge.element(el1, new Shape(), 0f, 1f, edge.selected(QsDetailOwner.POPUP_ROLE));
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, el1, node1);
        assertEquals(1, ((Integer) get(edge, "activePopupDetails")).intValue());

        // Compatible rebind during morph keeps count at 1 and does not park popup-detail bridge.
        BlurDrawable detailBlur = seed(edge, node1);
        Object el2 = new Object();
        edge.element(el2, new Shape(), 0f, 1f, edge.selected(QsDetailOwner.POPUP_ROLE));
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, el2, node1);
        assertEquals(1, ((Integer) get(edge, "activePopupDetails")).intValue());
        assertTrue("popup-detail compatible rebind must not park its bridge mid-morph", detailBlur.getAlpha() > 0);

        call(edge, "unbind", new Class<?>[]{Object.class}, node1);
        assertEquals(0, ((Integer) get(edge, "activePopupDetails")).intValue());
    }

    public static final class PopupNode {
        final PopupCoordinator coordinator;
        PopupNode(int w, int h, float x, float y) { coordinator = new PopupCoordinator(w, h, x, y); }
    }
    public static final class PopupCoordinator {
        final PopupLayer layer = new PopupLayer();
        final PopupLayout layoutNode = new PopupLayout();
        PopupCoordinator wrappedBy;
        final int w, h;
        final float x, y;
        boolean attached = true;
        PopupCoordinator(int w, int h, float x, float y) { this.w = w; this.h = h; this.x = x; this.y = y; }
        public boolean isAttached$1() { return attached; }
        public long getSize_YbymL2g() { return ((long) w << 32) | (h & 0xffffffffL); }
        public long localToRoot_MK_Hz9U(long offset) {
            float dx = Float.intBitsToFloat((int) (offset >>> 32));
            float dy = Float.intBitsToFloat((int) offset);
            return ((long) Float.floatToRawIntBits(x + dx) << 32) | (Float.floatToRawIntBits(y + dy) & 0xffffffffL);
        }
    }
    public static final class PopupLayer {
        final PopupGraphics graphicsLayer = new PopupGraphics();
        final PopupResolver outlineResolver = new PopupResolver();
    }
    public static final class PopupGraphics { final PopupImpl impl = new PopupImpl(); }
    public static final class PopupImpl {
        float alpha = 1f;
        boolean clip;
    }
    public static final class PopupResolver { android.graphics.Outline cachedOutline; }
    public static final class PopupLayout { public boolean isPlaced() { return true; } }
    public static final class PopupScope {
        final int w, h;
        final float d;
        final DrawContext context;
        PopupScope(int w, int h, float d, boolean hardware) { this.w = w; this.h = h; this.d = d; context = new DrawContext(hardware); }
        public long size() { return ((long) Float.floatToRawIntBits(w) << 32) | (Float.floatToRawIntBits(h) & 0xffffffffL); }
        public float density() { return d; }
        public DrawContext context() { return context; }
    }
    public static class MutableAdapter { public final MutableFlow expansionFraction=new MutableFlow(); }
    public static class MutableFlow { float value=1f; public Float getValue(){return value;} }

    public static class EmptyScope { public long size(){return 0L;} }
    public static class Shape { public final Corner corner=new Corner(); }
    public static class ZeroCornerShape {
        public final Corner corner = new Corner() {
            @Override public float radius(Object scope, long size) { return 0f; }
        };
    }
    public static class Corner { public float radius(Object scope,long size){return 50f;} }
    public static class Scope {
        final DrawContext context;
        Scope(boolean hardware){context=new DrawContext(hardware);}
        public long size(){return ((long)Float.floatToRawIntBits(100)<<32)|(Float.floatToRawIntBits(300)&0xffffffffL);}
        public float density(){return 1f;}
        public DrawContext context(){return context;}
    }
    public static class DrawContext {
        final CanvasWrapper wrapper;
        DrawContext(boolean hardware){wrapper=new CanvasWrapper(hardware);}
        public CanvasWrapper canvas(){return wrapper;}
    }
    public static class CanvasWrapper {
        public final Canvas raw;
        CanvasWrapper(boolean hardware){raw=hardware?new HardwareCanvas():new Canvas();}
    }
    public static class HardwareCanvas extends Canvas { @Override public boolean isHardwareAccelerated(){return true;} }
    public static class RootlessView extends View {
        RootlessView(android.content.Context context){super(context);}
        public Object getViewRootImpl(){return null;}
    }

    private Object bind(QuickSettingsEdgeLight edge) throws Exception {
        Object element = new Object(), node = new Object();
        edge.element(element, new Object(), 1f);
        call(edge, "bind", new Class<?>[]{Object.class, Object.class}, element, node);
        return node;
    }

    private BlurDrawable seed(QuickSettingsEdgeLight edge, Object node) throws Exception {
        BlurDrawable d = new BlurDrawable();
        Constructor<BackgroundBlurBridge> ctor = BackgroundBlurBridge.class
                .getDeclaredConstructor(android.graphics.drawable.Drawable.class, boolean.class);
        ctor.setAccessible(true);
        BackgroundBlurBridge b = ctor.newInstance(d, false);
        b.update(8, 0, new float[8]);
        // Same alpha policy as QuickSettingsEdgeLight.draw (including its 1/255 display-list guard).
        d.setAlpha(Math.max(1, (Integer) get(edge, "alpha")));
        set(nodes(edge).get(node), "bridge", b);
        return d;
    }

    private void assertReleased(BlurDrawable d) {
        assertEquals(0, d.radius);
        assertEquals(0, d.getAlpha());
        assertFalse(d.isVisible());
    }

    @SuppressWarnings("unchecked")
    private Map<Object, Object> nodes(Object e) throws Exception { return (Map<Object, Object>) get(e, "nodes"); }
    private static Object get(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(o);
    }
    private static void set(Object o, String name, Object value) throws Exception {
        Field f = o.getClass().getDeclaredField(name); f.setAccessible(true); f.set(o, value);
    }
    private static void call(Object o, String name, Class<?>[] types, Object... args) throws Exception {
        Method m = o.getClass().getDeclaredMethod(name, types); m.setAccessible(true); m.invoke(o, args);
    }

    private static final class EqualElement {
        @Override public boolean equals(Object o) { return o instanceof EqualElement; }
        @Override public int hashCode() { return 1; }
    }
    public static final class Controller {
        public final View view;
        public final Object composeAdapter;
        Controller(View view, Object adapter) { this.view = view; composeAdapter = adapter; }
    }
    public static final class Adapter { public final Flow expansionFraction = new Flow(); }
    public static final class Flow { public Float getValue() { return 1f; } }
    public static final class CountingAdapter { public final CountingFlow expansionFraction = new CountingFlow(); }
    public static final class CountingFlow { int reads; public Float getValue() { reads++; return 1f; } }
    public static final class BlurDrawable extends Drawable {
        int radius, alpha = 255;
        @Override public void draw(Canvas canvas) { }
        @Override public void setAlpha(int alpha) { this.alpha = alpha; }
        @Override public int getAlpha() { return alpha; }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        public void setColor(int color) { }
        public void setBlurRadius(int px) { radius = px; }
        public void setCornerRadius(float tl, float tr, float bl, float br) { }
    }
}
