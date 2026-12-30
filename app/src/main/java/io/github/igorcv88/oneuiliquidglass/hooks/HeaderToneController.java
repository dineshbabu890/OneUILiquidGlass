package io.github.igorcv88.oneuiliquidglass.hooks;

import android.content.res.ColorStateList;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.*;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass;
import io.github.igorcv88.oneuiliquidglass.glass.QsScene;
import io.github.igorcv88.oneuiliquidglass.glass.ToneGate;
import io.github.igorcv88.oneuiliquidglass.glass.ToneGrid;

/**
 * Ink of the shade's header (clock, date, carrier and the status icons beside them), checked
 * before draw. The footer's actions take the ink of their own fill (Foreground, SurfaceInk).
 * No row walk or global TextView interception.
 *
 * <p>Three states are kept apart. Observed: the latest backdrop sample ({@link ToneGrid}), read
 * under each group's <em>layout</em> bounds (View.getTop up the tree, translations excluded), so
 * the header sliding in during the opening animation never changes what is measured. Decided:
 * one tone per group (the header shares one), taken only when a sample arrives, with
 * the classifier's hysteresis and a {@link ToneGate} (a different tone needs a confirming later
 * sample). Shown: the colour on the view; the pre-draw pass only re-applies the decided colour
 * when Samsung wrote its own (a rebind), it never decides. A decided change on a shown view runs
 * a short colour transition ({@link InkAnimator}); the first decision of a session applies at
 * once.</p>
 */
final class HeaderToneController {
    /** Every view with one of these ids: the panel keeps a hidden header beside the drawn one. */
    private final java.util.function.Function<View,List<List<View>>> lookup;
    HeaderToneController() { this.lookup=this::named; }
    HeaderToneController(java.util.function.BiFunction<View,String,List<View>> each) {
        lookup=host->{
            List<List<View>> all=new ArrayList<>();
            for(String name:NAMES)all.add(each.apply(host,name));
            return all;
        };
    }
    /** The ids of {@link #NAMES} plus the skipped stack; a resource id is fixed while SystemUI runs. */
    private int[] ids;
    /** The views of every name, in one walk of the panel: one per name cost ms on the opening frame. */
    private List<List<View>> named(View host){
        if(ids==null){
            int[] read=new int[NAMES.length+1];
            for(int i=0;i<NAMES.length;i++)read[i]=id(host,NAMES[i]);
            read[NAMES.length]=id(host,"notification_stack_scroller");
            ids=read;
        }
        return collect(host,Arrays.copyOf(ids,NAMES.length),ids[NAMES.length]);
    }
    private static int id(View host,String name){
        return host.getResources().getIdentifier(name,"id",host.getContext().getPackageName());
    }
    /** findViewById stops at the first match, which may be the hidden copy. The rows are not walked. */
    static List<List<View>> collect(View host,int[] wanted,int skip){
        List<List<View>> found=new ArrayList<>();
        for(int ignored:wanted)found.add(new ArrayList<>());
        walk(host,wanted,skip,found);
        return found;
    }
    private static void walk(View v,int[] wanted,int skip,List<List<View>> found){
        int id=v.getId();
        // 0: a name this build does not have.
        if(id!=0)for(int i=0;i<wanted.length;i++)if(id==wanted[i])found.get(i).add(v);
        if(!(v instanceof android.view.ViewGroup)||skip!=0&&id==skip)return;
        android.view.ViewGroup g=(android.view.ViewGroup)v;
        for(int i=0;i<g.getChildCount();i++)walk(g.getChildAt(i),wanted,skip,found);
    }
    private static final String[] IDS={"header_clock","header_date","shade_carrier_text"};
    /** Network, battery and the other status icons: ImageViews and a Compose battery under one parent. */
    private static final String ICONS="shade_header_system_icons";
    /** What {@link #lookup} answers for, in this order. */
    private static final String[] NAMES={IDS[0],IDS[1],IDS[2],ICONS};
    /** A different tone needs a second sample this much later, and no sooner than DWELL after the last change. */
    static final long CONFIRM_MS=150, DWELL_MS=400;
    /** The decision unit: the header's labels and icons share one. */
    private static final String HEADER="header";
    private static final class Group {
        final ToneGate gate=new ToneGate(CONFIRM_MS,DWELL_MS);
        /** Decided tone (true: light backdrop, dark ink); null before the first valid sample. */
        Boolean light;
        /** The sample last decided from, so a pre-draw never decides twice on the same one. */
        ToneGrid decidedOn;
    }
    /** Duoasa/Liquid-Glass-Design-Spec §2.5: subtle text shadow for bare labels on clear glass. */
    static final int SHADOW_ON_DARK = 0x52000000;  // black 32% behind light ink
    static final int SHADOW_ON_LIGHT = 0x73ffffff; // white 45% behind dark ink
    static final float SHADOW_RADIUS_DP = 2f;
    static final float SHADOW_DY_DP = 0.5f;
    private static final class Ink {
        final WeakReference<TextView> view;
        final String id, group;
        ColorStateList original;
        int applied;
        final float origShadowRadius, origShadowDx, origShadowDy;
        final int origShadowColor;
        boolean shadowApplied;
        Ink(TextView v,String id){
            view=new WeakReference<>(v);this.id=id;group=HEADER;
            original=v.getTextColors();applied=v.getCurrentTextColor();
            origShadowRadius=v.getShadowRadius();origShadowDx=v.getShadowDx();
            origShadowDy=v.getShadowDy();origShadowColor=v.getShadowColor();
        }
    }
    private WeakReference<View> root=new WeakReference<>(null);
    private final List<Ink> inks=new ArrayList<>();
    private final Map<String,Group> groups=new HashMap<>();
    private final List<Runnable> checks=new ArrayList<>();
    private ViewTreeObserver observer;
    private ToneGrid grid;
    /** The black over the panel now (0-1): the header is read over the dimmed backdrop. */
    private float dim;
    private final List<Icons> icons=new ArrayList<>();
    private int generation, logs;
    private final ViewTreeObserver.OnPreDrawListener draw=()->{
        try{repair();}
        catch(RuntimeException e){Probe.error("HEADER_INK_FAILED",e);clear();}
        return true;
    };
    private final View.OnAttachStateChangeListener attach=new View.OnAttachStateChangeListener(){
        @Override public void onViewAttachedToWindow(View v){}
        @Override public void onViewDetachedFromWindow(View v){clear();}
    };

    /** A backdrop sample of the current session: decides every group it can measure. */
    void update(View host,ToneGrid sample){update(host,sample,0f);}
    void update(View host,ToneGrid sample,float panelDim){
        if(sample==null)return;
        bind(host);
        dim=Math.max(0f,Math.min(1f,panelDim));
        grid=sample;
        long now=SystemClock.uptimeMillis();
        for(Group g:groupsInUse())decide(g,now);
        repair();
    }
    /** An explicit decision for every group (no sample): the same tone everywhere. */
    void update(View host,boolean lightBackdrop){
        bind(host);
        grid=null;
        for(Group g:groupsInUse()){
            boolean was=g.light!=null;
            if(g.light!=null&&g.light==lightBackdrop)continue;
            g.gate.reset();g.gate.offer(lightBackdrop,SystemClock.uptimeMillis());
            g.light=lightBackdrop;
            transition(g,was,"explicit");
        }
        repair();
    }
    private void bind(View host){
        if(root.get()==host)return;
        clear();root=new WeakReference<>(host);host.addOnAttachStateChangeListener(attach);
        observer=host.getViewTreeObserver();observer.addOnPreDrawListener(draw);
        acquire();
        // Views Samsung creates or binds after the first frame (a header rebuilt with the panel).
        for(int delay:new int[]{0,100,350,700,1500}){
            int ticket=generation;
            Runnable check=()->{
                if(ticket!=generation)return;
                acquire();repair();
                if(Probe.trace)for(Ink i:inks){TextView v=i.view.get();if(v!=null)log("sample",i,v,v.getCurrentTextColor(),"delay="+delay);}
            };
            checks.add(check);host.postDelayed(check,delay);
        }
    }
    /** Whether a group waits for the sample that confirms a change (the caller samples sooner). */
    boolean pending(){
        for(Group g:groups.values())if(g.gate.pending())return true;
        return false;
    }
    private Collection<Group> groupsInUse(){
        for(Ink i:inks)groups.computeIfAbsent(i.group,k->new Group());
        return groups.values();
    }
    /**
     * One group's tone from the current sample, under its views' layout bounds. A group with no
     * laid-out view yet stays undecided (retried on pre-draw against the same sample).
     */
    private void decide(Group g,long now){
        if(grid==null||g.decidedOn==grid)return;
        int top=Integer.MAX_VALUE,bottom=Integer.MIN_VALUE;
        boolean visible=false;
        for(Ink i:inks){TextView v=i.view.get();if(groups.get(i.group)==g&&laidOut(v)&&v.isShown())visible=true;}
        for(Ink i:inks){
            if(groups.get(i.group)!=g)continue;
            TextView v=i.view.get();
            // The hidden copy rests elsewhere: it counts only while nothing is shown yet.
            if(!laidOut(v)||visible&&!v.isShown())continue;
            int y=layoutTop(v);
            top=Math.min(top,y);bottom=Math.max(bottom,y+v.getHeight());
        }
        if(top>=bottom)return; // No stale/global fallback before layout.
        float luma=grid.luma(top,bottom);
        g.decidedOn=grid;
        if(!Float.isFinite(luma)||luma<0||luma>1)return;
        // The Quick Settings header's thresholds: white stays while it reads, as on a saturated orange.
        luma*=1f-dim;
        boolean was=g.light!=null;
        boolean light=QsScene.classify(luma,!was?QsScene.Tone.UNKNOWN:g.light?QsScene.Tone.LIGHT_SCENE:QsScene.Tone.DARK_SCENE)
                ==QsScene.Tone.LIGHT_SCENE;
        if(!g.gate.offer(light,now,ToneGate.strong(luma,QsScene.MID)))return;
        if(was&&g.light==light)return;
        g.light=light;
        transition(g,was,"sample luma="+String.format(Locale.ROOT,"%.2f",luma)+" rows="+top+"-"+bottom);
    }
    private static boolean laidOut(View v){return v!=null&&v.getHeight()>0&&v.isAttachedToWindow();}
    /**
     * The view's top in its window from layout positions alone: the opening animation moves the
     * header with translations and clips, which this ignores, so the measured region is where the
     * header rests, not where it happens to be on this frame.
     */
    static int layoutTop(View v){
        int y=v.getTop();
        for(ViewParent p=v.getParent();p instanceof View;p=p.getParent()){
            View g=(View)p;
            y+=g.getTop()-g.getScrollY();
        }
        return y;
    }
    /** Shows a group's new tone: animated on a shown view whose tone was already decided, else at once. */
    private void transition(Group g,boolean animate,String reason){
        for(Ink i:inks){
            if(groups.get(i.group)!=g)continue;
            TextView v=i.view.get();if(v==null)continue;
            int before=v.getCurrentTextColor();
            if(before!=i.applied&&!InkAnimator.running(v))i.original=v.getTextColors();
            int desired=desired(i,v,g.light);
            i.applied=desired;
            boolean shown=animate&&v.isShown();
            InkAnimator.run(v,new Text(v),desired,shown,null);
            applyShadow(i,v,g.light);
            log("apply",i,v,before,"tone="+(g.light?"dark":"light")+" target="+Integer.toHexString(desired)
                    +" animated="+shown+" shown="+v.isShown()+" alpha="+v.getAlpha()+" "+reason);
        }
        showIcons(g,animate);
    }
    private static void applyShadow(Ink i,TextView v,boolean lightBackdrop){
        float d=v.getResources().getDisplayMetrics().density;
        float radius=SHADOW_RADIUS_DP*(d>0f?d:1f);
        float dy=SHADOW_DY_DP*(d>0f?d:1f);
        int color=lightBackdrop?SHADOW_ON_LIGHT:SHADOW_ON_DARK;
        if(!i.shadowApplied||v.getShadowColor()!=color||Math.abs(v.getShadowRadius()-radius)>0.1f||Math.abs(v.getShadowDy()-dy)>0.1f){
            v.setShadowLayer(radius,0f,dy,color);
            i.shadowApplied=true;
        }
    }
    /** The status icons follow the labels' decision: native ink of the other tone is inverted. */
    private void showIcons(Group g,boolean animate){
        if(icons.isEmpty()||g.light==null)return;
        Boolean nativeLight=nativeLight();
        if(nativeLight==null)return;
        int target=nativeLight==g.light?Icons.INVERTED:Icons.NATIVE;
        for(Icons bar:icons){
            View v=bar.view.get();
            if(v==null||bar.target==target)continue;
            bar.target=target;
            InkAnimator.run(bar,bar,target,animate&&v.isShown(),null);
            if(Probe.trace)Probe.log("HEADER_INK","phase=icons inverted="+(target==Icons.INVERTED)+" shown="+v.isShown()
                    +" bounds="+v.getWidth()+"x"+v.getHeight());
        }
    }
    /** Whether Samsung draws this header in light ink (the carrier sits in the icons' own bar). */
    private Boolean nativeLight(){
        Ink from=null;
        for(Ink i:inks){
            TextView v=i.view.get();
            if(from==null||i.id.equals("shade_carrier_text")&&(v!=null&&v.isShown()||!from.id.equals(i.id)))from=i;
        }
        if(from==null)return null;
        int c=from.original.getDefaultColor();
        return .2126f*((c>>16)&255)+.7152f*((c>>8)&255)+.0722f*(c&255)>=128f;
    }
    /**
     * The status icons as one picture: a colour matrix on their parent swaps light and dark and keeps
     * each colour's chroma (a charging battery stays green, the number inside the white battery turns
     * white), whatever draws them. The shown level travels as a grey, so InkAnimator eases it as text.
     */
    static final class Icons implements InkAnimator.Target {
        static final int NATIVE=0xffffffff, INVERTED=0xff000000|QuickSettingsGlass.DARK_INK;
        final WeakReference<View> view;
        int shown=NATIVE, target=NATIVE;
        Icons(View v){view=new WeakReference<>(v);}
        @Override public int shown(){return shown;}
        @Override public void show(int color){
            shown=color;
            View v=view.get();if(v==null)return;
            v.setRenderEffect(color==NATIVE?null:android.graphics.RenderEffect.createColorFilterEffect(
                    new android.graphics.ColorMatrixColorFilter(matrix(level(color)))));
        }
        static float level(int color){return (255-(color&255))/(float)(255-(INVERTED&255));}
        /** Identity at 0; at 1 c' = c + 1 - (2 - ink) L: white to the dark ink, black to white, chroma kept. */
        static float[] matrix(float level){
            float b=(2f-(INVERTED&255)/255f)*level, r=-.2126f*b, g=-.7152f*b, l=-.0722f*b, o=255f*level;
            return new float[]{1f+r,g,l,0,o, r,1f+g,l,0,o, r,g,1f+l,0,o, 0,0,0,1,0};
        }
    }
    private void restoreIcons(){
        for(Icons i:icons)restore(i);
        icons.clear();
    }
    private static void restore(Icons i){
        InkAnimator.cancel(i);
        if(i.shown!=Icons.NATIVE)i.show(Icons.NATIVE);
    }
    private static final class Text implements InkAnimator.Target {
        final TextView v;
        Text(TextView v){this.v=v;}
        @Override public int shown(){return v.getCurrentTextColor();}
        @Override public void show(int color){v.setTextColor(color);}
    }
    private static int desired(Ink i,TextView v,boolean light){
        int nativeColor=i.original.getColorForState(v.getDrawableState(),i.original.getDefaultColor());
        int desired=QuickSettingsGlass.ink(nativeColor,light);
        return (desired&0xffffff)|(nativeColor&0xff000000); // Keep disabled/secondary alpha.
    }
    private void acquire(){
        View host=root.get();if(host==null)return;
        List<List<View>> views=lookup.apply(host);
        for(int n=0;n<IDS.length;n++)for(View v:views.get(n)){
            String name=IDS[n];
            if(!(v instanceof TextView))continue;
            boolean known=false;for(Ink i:inks)if(i.view.get()==v){known=true;break;}
            if(!known)inks.add(new Ink((TextView)v,name));
        }
        for(Iterator<Ink> it=inks.iterator();it.hasNext();){
            Ink i=it.next();TextView v=i.view.get();
            if(v==null||!v.isAttachedToWindow()){restore(i);it.remove();}
        }
        List<View> bars=views.get(IDS.length);
        for(Iterator<Icons> it=icons.iterator();it.hasNext();){
            Icons i=it.next();if(!bars.contains(i.view.get())){restore(i);it.remove();}
        }
        for(View bar:bars){
            boolean known=false;for(Icons i:icons)if(i.view.get()==bar){known=true;break;}
            if(!known)icons.add(new Icons(bar));
        }
    }
    /** Pre-draw: decides groups still waiting for layout, re-applies decided colours Samsung replaced. */
    private void repair(){
        boolean lost=false;
        for(Ink i:inks){TextView v=i.view.get();if(v==null||!v.isAttachedToWindow()){lost=true;break;}}
        for(Icons i:icons){View v=i.view.get();if(v==null||!v.isAttachedToWindow()){lost=true;break;}}
        if(lost)acquire();
        if(grid!=null){
            long now=SystemClock.uptimeMillis();
            for(Group g:groupsInUse())if(g.decidedOn!=grid)decide(g,now);
        }
        Group header=groups.get(HEADER);
        if(header!=null)showIcons(header,false);
        for(Ink i:inks){
            TextView v=i.view.get();if(v==null||InkAnimator.running(v))continue;
            Group g=groups.get(i.group);
            if(g==null||g.light==null)continue;
            int current=v.getCurrentTextColor();
            if(current!=i.applied)i.original=v.getTextColors();
            int desired=desired(i,v,g.light);
            i.applied=desired;
            if(current!=desired){
                v.setTextColor(desired);
                log("repair",i,v,current,"tone="+(g.light?"dark":"light"));
            }
            applyShadow(i,v,g.light);
        }
    }
    private void log(String phase,Ink ink,TextView v,int before,String extra){
        if(!Probe.trace&&logs++>=24)return;
        Probe.log("HEADER_INK","phase="+phase+" id="+ink.id+" class="+v.getClass().getSimpleName()
                +" view="+Integer.toHexString(System.identityHashCode(v))+" before="+Integer.toHexString(before)
                +" color="+Integer.toHexString(v.getCurrentTextColor())+" shown="+v.isShown()
                +" bounds="+v.getWidth()+"x"+v.getHeight()+" y="+layoutTop(v)
                +" "+extra+" at="+SystemClock.uptimeMillis());
    }
    private void restore(Ink i){
        TextView v=i.view.get();if(v==null)return;
        boolean ours=InkAnimator.running(v)||v.getCurrentTextColor()==i.applied;
        InkAnimator.cancel(v);
        if(ours)v.setTextColor(i.original);
        if(i.shadowApplied){
            v.setShadowLayer(i.origShadowRadius,i.origShadowDx,i.origShadowDy,i.origShadowColor);
            i.shadowApplied=false;
        }
    }
    void clear(){
        generation++;View host=root.get();
        if(host!=null){for(Runnable r:checks)host.removeCallbacks(r);host.removeOnAttachStateChangeListener(attach);}
        checks.clear();
        if(observer!=null&&observer.isAlive())observer.removeOnPreDrawListener(draw);
        observer=null;grid=null;for(Ink i:inks)restore(i);restoreIcons();dim=0f;inks.clear();groups.clear();root.clear();logs=0;
    }
}
