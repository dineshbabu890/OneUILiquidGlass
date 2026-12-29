package io.github.igorcv88.oneuiliquidglass.hooks;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.function.Function;
import java.lang.ref.WeakReference;
import java.util.function.ToIntFunction;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.QsScene;
import io.github.igorcv88.oneuiliquidglass.glass.QsStyle;
import io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.View;
import io.github.igorcv88.oneuiliquidglass.glass.BackgroundBlurBridge;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;

/**
 * Draw-time fill and optional real compositor glass for verified QuickTile discs. The three large
 * capsules can keep a remembered BackgroundNode for hundreds of milliseconds while their glyphs
 * already follow the new scene. Its colour must therefore follow the same frame as the glyph rather
 * than wait for Compose to call BoxWithOutline again. When {@code debug.oulg.qstileglass} is not
 * {@code 0} and {@code sfrefract=1}, each verified round 1x1 tile also draws a profile-3
 * {@link BackgroundBlurBridge} beneath the Compose tint, tracking the exact QS fade alpha and
 * releasing immediately when QS closes, hides behind a popup, or detaches.
 */
final class QsDiscBackgroundHooks {
    static final String TILE_GLASS_PROP = "debug.oulg.qstileglass";
    /** Subtle clear-glass sheen drawn over IDLE tiles when hideOffDiscs=1 and real glass is active. */
    static final int CLEAR_IDLE_SHEEN = 0x16ffffff;
    private static final float ROUND_ASPECT_TOLERANCE = 0.25f;

    static final class Spec {
        final QuickSettingsGlass.Kind kind;
        final int original;
        final WeakReference<Object> model;
        Spec(QuickSettingsGlass.Kind kind,int original,Object model) {
            this.kind=kind;this.original=original;this.model=new WeakReference<>(model);
        }
        QuickSettingsGlass.Kind liveKind(Function<Object,QuickSettingsGlass.Kind> state) {
            QuickSettingsGlass.Kind latest=state.apply(model.get());
            return latest==null?kind:latest;
        }
    }

    private static final class TileGlass {
        BackgroundBlurBridge bridge;
        Object root;
        float tag = -1f;
        int blurPx = -1;
        final float[] radii = new float[8];
        final Rect bounds = new Rect();
        void release() {
            if (bridge != null) {
                try { bridge.release(); } catch (RuntimeException | LinkageError ignored) {}
                bridge = null;
            }
            root = null;
            tag = -1f;
            blurPx = -1;
        }
    }

    private final ClassLoader loader;
    private final BooleanSupplier enabled;
    private final Supplier<QsStyle> style;
    private final Supplier<QsScene.Tone> scene;
    private final Supplier<Float> phase;
    private final Function<Object,QuickSettingsGlass.Kind> state;
    private final Supplier<View> hostView;
    private final ToIntFunction<Object> tileAlpha;
    private final WeakIdentityMap<Object,Spec> elements=new WeakIdentityMap<>();
    private final WeakIdentityMap<Object,Spec> nodes=new WeakIdentityMap<>();
    private final WeakIdentityMap<Object,TileGlass> tileGlass=new WeakIdentityMap<>();
    private final Set<Object> liveNodes=Collections.newSetFromMap(new WeakHashMap<>());
    private final WeakIdentityMap<Object,String> lastDrawn=new WeakIdentityMap<>();
    private Field nodeColor, nodeBrush, nativeCanvas;
    private Method invalidateDraw, getSize, drawContext, contextCanvas;
    private boolean ready, scopeReady;
    private boolean tileGlassEnabled = true;
    private int failures, glassFailures, glassCreated;
    private int tracked, bound;

    QsDiscBackgroundHooks(ClassLoader loader,BooleanSupplier enabled,Supplier<QsStyle> style,
            Supplier<QsScene.Tone> scene,Supplier<Float> phase,
            Function<Object,QuickSettingsGlass.Kind> state) {
        this(loader,enabled,style,scene,phase,state,()->null,n->255);
    }

    QsDiscBackgroundHooks(ClassLoader loader,BooleanSupplier enabled,Supplier<QsStyle> style,
            Supplier<QsScene.Tone> scene,Supplier<Float> phase,
            Function<Object,QuickSettingsGlass.Kind> state,Supplier<View> hostView,
            ToIntFunction<Object> tileAlpha) {
        this.loader=loader;this.enabled=enabled;this.style=style;this.scene=scene;this.phase=phase;
        this.state=state;this.hostView=hostView!=null?hostView:()->null;
        this.tileAlpha=tileAlpha!=null?tileAlpha:n->255;
    }

    void install(Class<?> backgroundElement) {
        try {
            Class<?> node=Class.forName("androidx.compose.foundation.BackgroundNode",false,loader);
            Class<?> scope=Class.forName("androidx.compose.ui.graphics.drawscope.ContentDrawScope",false,loader);
            QsNodeAbi abi=QsNodeAbi.resolve(backgroundElement,node,scope);
            nodeColor=node.getDeclaredField("color");
            if(nodeColor.getType()!=long.class)throw new NoSuchFieldException("BackgroundNode.color not long");
            nodeColor.setAccessible(true);
            try {nodeBrush=node.getDeclaredField("brush");nodeBrush.setAccessible(true);}
            catch(NoSuchFieldException ignored){nodeBrush=null;}
            Class<?> drawNode=Class.forName("androidx.compose.ui.node.DrawModifierNode",false,loader);
            invalidateDraw=Class.forName("androidx.compose.ui.node.DrawModifierNodeKt",false,loader)
                    .getMethod("invalidateDraw",drawNode);
            initDrawScope(scope);
            try {
                Class<?> nodeBase=Class.forName("androidx.compose.ui.Modifier$Node",false,loader);
                Method detach=nodeBase.getDeclaredMethod("markAsDetached$ui");
                XposedBridge.hookMethod(detach,new XC_MethodHook(){
                    @Override protected void afterHookedMethod(MethodHookParam p){releaseNodeGlass(p.thisObject);}
                });
            } catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){}
            XposedBridge.hookMethod(abi.create,new XC_MethodHook(){
                @Override protected void afterHookedMethod(MethodHookParam p){bind(p.thisObject,p.getResult());}
            });
            XposedBridge.hookMethod(abi.update,new XC_MethodHook(){
                @Override protected void afterHookedMethod(MethodHookParam p){bind(p.thisObject,p.args[0]);}
            });
            XposedBridge.hookMethod(abi.draw,new XC_MethodHook(){
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    Spec spec=nodes.get(p.thisObject);
                    if(spec==null)return;
                    try {
                        if(nodeBrush!=null&&nodeBrush.get(p.thisObject)!=null)return;
                        long original=nodeColor.getLong(p.thisObject);
                        // A remembered BackgroundNode can survive ON/OFF. Read the same verified
                        // model state as the painter instead of pinning the constructor's kind.
                        QuickSettingsGlass.Kind kind=spec.liveKind(state);
                        if(kind==QuickSettingsGlass.Kind.NONE){releaseNodeGlass(p.thisObject);return;}
                        boolean activeModule=enabled.getAsBoolean();
                        boolean drewGlass=activeModule&&p.args.length>0&&drawTileGlass(p.thisObject,p.args[0]);
                        int mapped=activeModule
                                ?style.get().tileBackground(kind,scene.get(),spec.original,phase.get())
                                :spec.original;
                        if(drewGlass&&kind==QuickSettingsGlass.Kind.IDLE&&(mapped>>>24)==0)
                            mapped=CLEAR_IDLE_SHEEN;
                        long current=QuickSettingsGlass.color(mapped);
                        if(current==original)return;
                        p.setObjectExtra("qsDiscRestore",original);
                        nodeColor.setLong(p.thisObject,current);
                        // Per-frame during a crossfade: build the signature only when tracing.
                        String signature=Probe.trace?scene.get()+":"+Integer.toHexString(mapped)+":g="+drewGlass:null;
                        if(signature!=null&&!signature.equals(lastDrawn.put(p.thisObject,signature)))
                            Probe.log("QS_DISC_DRAW", "node="+Integer.toHexString(System.identityHashCode(p.thisObject))
                                    +" scene="+scene.get()+" kind="+kind+" capturedKind="+spec.kind
                                    +" glass="+drewGlass
                                    +" original="+Integer.toHexString(spec.original)
                                    +" applied="+Integer.toHexString(mapped)+" phase="+phase.get());
                    } catch(ReflectiveOperationException|RuntimeException e){failure(e);}
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object previous=p.getObjectExtra("qsDiscRestore");
                    if(previous instanceof Long)try {nodeColor.setLong(p.thisObject,(Long)previous);}
                    catch(ReflectiveOperationException|RuntimeException e){failure(e);}
                }
            });
            ready=true;
            Probe.log("QS_DISC_DRAW_READY", "background=verified-native-node paint=live scene=shared tileGlass="+scopeReady);
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
            ready=false;Probe.error("QS_DISC_DRAW_UNAVAILABLE",e);
        }
    }

    private void initDrawScope(Class<?> scope) {
        try {
            getSize=scope.getMethod("getSize-NH-jbRc");
            drawContext=scope.getMethod("getDrawContext");
            contextCanvas=drawContext.getReturnType().getMethod("getCanvas");
            nativeCanvas=Class.forName("androidx.compose.ui.graphics.AndroidCanvas",false,loader)
                    .getDeclaredField("internalCanvas");
            nativeCanvas.setAccessible(true);
            scopeReady=true;
        } catch(ReflectiveOperationException|RuntimeException|LinkageError e) {
            scopeReady=false;
            Probe.error("QS_TILE_GLASS_SCOPE_UNAVAILABLE",e);
        }
    }

    static boolean isRoundTileSize(float w, float h) {
        if (!(w > 0f && h > 0f && Float.isFinite(w) && Float.isFinite(h))) return false;
        return Math.abs(w - h) <= Math.max(w, h) * ROUND_ASPECT_TOLERANCE;
    }

    private boolean drawTileGlass(Object node, Object scope) {
        TileGlass tg = tileGlass.get(node);
        if (!scopeReady || !tileGlassEnabled || scope == null) {
            if (tg != null) tg.release();
            return false;
        }
        int nodeAlpha = tileAlpha.applyAsInt(node);
        if (nodeAlpha <= 0) {
            if (tg != null) tg.release();
            return false;
        }
        Tuning t = Tuning.get();
        if (!t.sfRefract || !QsCapsuleOptics.available()) {
            if (tg != null) tg.release();
            return false;
        }
        View v = hostView.get();
        if (v == null) {
            if (tg != null) tg.release();
            return false;
        }
        try {
            Object szObj = getSize.invoke(scope);
            if (!(szObj instanceof Long)) return false;
            long sz = (Long) szObj;
            float w = Float.intBitsToFloat((int) (sz >>> 32));
            float h = Float.intBitsToFloat((int) sz);
            if (!isRoundTileSize(w, h)) {
                if (tg != null) tg.release();
                return false;
            }
            int iw = Math.round(w), ih = Math.round(h);
            float radius = QuickSettingsGlass.opticalRadius(Math.min(w, h) * 0.5f, iw, ih);
            float tag = QuickSettingsGlass.edgeTag(radius);
            if (tag < 0f) {
                if (tg != null) tg.release();
                return false;
            }
            Object dc = drawContext.invoke(scope);
            Object composeCanvas = dc == null ? null : contextCanvas.invoke(dc);
            Object raw = composeCanvas == null ? null : nativeCanvas.get(composeCanvas);
            if (!(raw instanceof Canvas) || !((Canvas) raw).isHardwareAccelerated()) {
                if (tg != null) tg.release();
                return false;
            }
            Object root = Reflect.call(v, "getViewRootImpl");
            if (root == null) {
                if (tg != null) tg.release();
                return false;
            }
            if (tg == null) { tg = new TileGlass(); tileGlass.put(node, tg); }
            if (tg.bridge == null || tg.root != root) {
                tg.release();
                tg.bridge = BackgroundBlurBridge.create(v);
                tg.root = root;
                if (glassCreated++ < 12)
                    Probe.log("QS_TILE_GLASS_CREATED", "size=" + iw + "x" + ih + " r=" + radius + " tag=" + tag);
            }
            int blurPx = Math.max(10, style.get().edgeBlur);
            if (tg.tag != tag || tg.blurPx != blurPx) {
                java.util.Arrays.fill(tg.radii, tag);
                tg.bridge.update(blurPx, 0, tg.radii);
                tg.tag = tag;
                tg.blurPx = blurPx;
            }
            if (tg.bridge.drawable.getAlpha() != nodeAlpha) tg.bridge.drawable.setAlpha(nodeAlpha);
            tg.bounds.set(0, 0, iw, ih);
            tg.bridge.draw((Canvas) raw, tg.bounds);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            if (tg != null) tg.release();
            if (glassFailures++ < 3) Probe.error("QS_TILE_GLASS_DRAW_FAILED", e);
            return false;
        }
    }

    private void releaseNodeGlass(Object node) {
        if (node == null) return;
        TileGlass tg = tileGlass.get(node);
        if (tg != null) tg.release();
    }

    /** Immediately release all 1x1 QS tile blur regions (called when QS closes or is suppressed). */
    void releaseAllGlass() {
        ArrayList<Object> snapshot;
        synchronized (liveNodes) { snapshot = new ArrayList<>(liveNodes); }
        for (int i = 0; i < snapshot.size(); i++) {
            TileGlass tg = tileGlass.get(snapshot.get(i));
            if (tg != null) tg.release();
        }
    }

    /** Syncs every live 1x1 tile's blur alpha with the current QS fade/slide progress. */
    void syncGlassFade(float edgeFade) {
        if (!tileGlassEnabled || !(edgeFade > 0f)) { releaseAllGlass(); return; }
        ArrayList<Object> snapshot;
        synchronized (liveNodes) { snapshot = new ArrayList<>(liveNodes); }
        for (int i = 0; i < snapshot.size(); i++) {
            Object node = snapshot.get(i);
            TileGlass tg = tileGlass.get(node);
            if (tg == null || tg.bridge == null) continue;
            int a = tileAlpha.applyAsInt(node);
            if (a <= 0) tg.release();
            else if (tg.bridge.drawable.getAlpha() != a) tg.bridge.drawable.setAlpha(a);
        }
    }

    /** Called only for a verified QuickTile's circle by BoxWithOutline's background constructor. */
    void element(Object element,QuickSettingsGlass.Kind kind,int original,Object model) {
        if(ready&&element!=null&&(kind==QuickSettingsGlass.Kind.ACTIVE||kind==QuickSettingsGlass.Kind.IDLE)) {
            elements.put(element,new Spec(kind,original,model));
            if(Probe.trace&&tracked++<12)
                Probe.log("QS_DISC_ELEMENT","element="+Integer.toHexString(System.identityHashCode(element))
                        +" kind="+kind+" native="+Integer.toHexString(original));
        }
    }

    private void bind(Object element,Object node) {
        if(node==null)return;
        Spec spec=elements.get(element);
        if(spec==null){
            nodes.remove(node);
            TileGlass tg=tileGlass.remove(node);
            if(tg!=null)tg.release();
            synchronized(liveNodes){liveNodes.remove(node);}
            return;
        }
        nodes.put(node,spec);
        synchronized(liveNodes){liveNodes.add(node);}
        if(Probe.trace&&bound++<12)
            Probe.log("QS_DISC_BOUND","node="+Integer.toHexString(System.identityHashCode(node))
                    +" kind="+spec.kind);
    }

    /** Draw invalidation, not a full Compose restart: the circle reads its palette every frame. */
    void refresh() {
        if(!ready)return;
        tileGlassEnabled = readTileGlassEnabled();
        if (!tileGlassEnabled) releaseAllGlass();
        ArrayList<Object> snapshot;
        synchronized(liveNodes){snapshot=new ArrayList<>(liveNodes);}
        for(Object node:snapshot)try {invalidateDraw.invoke(null,node);}
        catch(ReflectiveOperationException|RuntimeException e){failure(e);}
    }

    private static boolean readTileGlassEnabled() {
        try {
            Class<?> props = Class.forName("android.os.SystemProperties");
            Object v = props.getMethod("get", String.class, String.class).invoke(null, TILE_GLASS_PROP, "");
            return !"0".equals(v == null ? "" : String.valueOf(v).trim());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return true;
        }
    }

    private void failure(Throwable e){if(failures++<3)Probe.error("QS_DISC_DRAW_FAILED",e);}
}
