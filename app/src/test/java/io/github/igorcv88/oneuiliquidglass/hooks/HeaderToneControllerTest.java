package io.github.igorcv88.oneuiliquidglass.hooks;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.os.Looper;
import android.widget.*;
import java.time.Duration;
import io.github.igorcv88.oneuiliquidglass.glass.ToneGrid;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=34)
public class HeaderToneControllerTest {
    Activity activity;LinearLayout root;Map<String,android.view.View> targets;HeaderToneController ink;
    @Before public void setup(){activity=Robolectric.buildActivity(Activity.class).setup().get();
        root=new LinearLayout(activity);activity.setContentView(root);targets=new HashMap<>();
        ink=new HeaderToneController((host,name)->targets.containsKey(name)?Collections.singletonList(targets.get(name)):Collections.emptyList());}
    @After public void close(){ink.clear();activity.finish();}
    private TextView add(String id,int color){TextView t=new TextView(activity);t.setTextColor(color);root.addView(t);targets.put(id,t);return t;}
    private void draw(){root.getViewTreeObserver().dispatchOnPreDraw();}
    private static void idle(long ms){Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));}
    private static long serial=100;
    /** Four 100 px bands: {@code top} for the first, {@code rest} below; each call is a new capture. */
    private ToneGrid grid(float top,float rest,int generation) throws Exception {
        java.lang.reflect.Constructor<ToneGrid> c=ToneGrid.class.getDeclaredConstructor(int.class,int.class,float[].class,float[].class,int.class,long.class);
        c.setAccessible(true);return c.newInstance(0,100,new float[]{top,rest,rest,rest},new float[]{top,rest,rest,rest},generation,serial++);
    }
    /** Mixed backdrop: light behind the header, dark elsewhere; the header's own band decides. */
    @Test public void mixedBackdropIsDecidedFromTheHeadersBandNotTheWholeScreen() throws Exception {
        TextView clock=add("header_clock",0xffffffff);root.layout(0,0,500,400);clock.layout(0,0,100,50);
        ink.update(root,grid(1,0,1));assertEquals(0xff1d1d1d,clock.getCurrentTextColor());
        ink.clear();clock.setTextColor(0xffffffff);
        ink.update(root,grid(0,1,2));assertEquals(0xffffffff,clock.getCurrentTextColor());
    }
    /** The opening animation moves the header; no frame of that motion re-decides its tone. */
    @Test public void movementWithoutANewSampleNeverFlipsTheTone() throws Exception {
        TextView clock=add("header_clock",0xffffffff),date=add("header_date",0xffffffff);
        root.layout(0,0,500,400);clock.layout(0,0,100,50);date.layout(100,0,200,50);
        ink.update(root,grid(1,0,1));
        for(int y=0;y<=300;y+=25){
            clock.setTranslationY(y);date.setTranslationY(y);draw();
            assertEquals(0xff1d1d1d,clock.getCurrentTextColor());assertEquals(0xff1d1d1d,date.getCurrentTextColor());
        }
        // A layout move (not a sample) does not decide either.
        clock.layout(0,220,100,270);draw();assertEquals(0xff1d1d1d,clock.getCurrentTextColor());
    }
    @Test public void layoutTopIgnoresTranslations(){
        TextView clock=add("header_clock",0xffffffff);root.layout(0,0,500,400);clock.layout(0,40,100,90);
        clock.setTranslationY(-300);root.setTranslationY(120);
        assertEquals(40,HeaderToneController.layoutTop(clock));
    }
    /** A strong change (white page after a black one) applies with the sample that shows it. */
    @Test public void strongBackdropChangeAppliesWithItsFirstSample() throws Exception {
        TextView clock=add("header_clock",0xffffffff);root.layout(0,0,500,400);clock.layout(0,0,100,50);
        ink.update(root,grid(0,0,1));assertEquals(0xffffffff,clock.getCurrentTextColor());
        idle(200);ink.update(root,grid(1,1,1));
        assertTrue(InkAnimator.running(clock));
        idle(300);assertEquals(0xff1d1d1d,clock.getCurrentTextColor());
    }
    /** A weak change (near the boundary): one contrary sample is not enough; the confirming one moves the ink. */
    @Test public void realBackdropChangeIsConfirmedThenAnimatedBothWays() throws Exception {
        TextView clock=add("header_clock",0xffffffff);root.layout(0,0,500,400);clock.layout(0,0,100,50);
        ink.update(root,grid(.77f,.77f,1));assertEquals(0xff1d1d1d,clock.getCurrentTextColor());
        idle(500);ink.update(root,grid(.63f,.63f,1));assertEquals("unconfirmed",0xff1d1d1d,clock.getCurrentTextColor());
        idle(200);ink.update(root,grid(.63f,.63f,1));
        // Confirmed: a transition from the colour on screen, not a jump.
        assertTrue(InkAnimator.running(clock));assertEquals(0xff1d1d1d,clock.getCurrentTextColor());
        idle(400);assertFalse(InkAnimator.running(clock));assertEquals(0xffffffff,clock.getCurrentTextColor());
        // Noise: a single weak light reading between dark ones changes nothing.
        idle(500);ink.update(root,grid(.77f,.77f,1));idle(200);ink.update(root,grid(.63f,.63f,1));idle(400);
        assertEquals(0xffffffff,clock.getCurrentTextColor());
        // And back to light.
        idle(500);ink.update(root,grid(.77f,.77f,1));idle(200);ink.update(root,grid(.77f,.77f,1));idle(400);
        assertEquals(0xff1d1d1d,clock.getCurrentTextColor());
    }
    @Test public void invalidUnlaidOutAndMissingSamplesLeaveNativeInk() throws Exception {
        TextView clock=add("header_clock",0xffeeeeee);
        ink.update(root,(ToneGrid)null);assertEquals(0xffeeeeee,clock.getCurrentTextColor());
        ink.update(root,grid(1,1,1));assertEquals(0xffeeeeee,clock.getCurrentTextColor());
        root.layout(0,0,500,400);clock.layout(0,0,100,50);
        ink.update(root,grid(Float.NaN,0,2));assertEquals(0xffeeeeee,clock.getCurrentTextColor());
        ink.update(root,grid(1,0,3));assertEquals(0xff1d1d1d,clock.getCurrentTextColor());
        clock.setTextColor(0x55eeeeee);clock.setEnabled(false);draw();
        assertEquals(0x551d1d1d,clock.getCurrentTextColor());
        ink.clear();assertEquals(0x55eeeeee,clock.getCurrentTextColor());
    }
    /** A sample that lands before layout is decided on the first pre-draw with bounds, against that sample. */
    @Test public void sampleBeforeLayoutIsDecidedOnFirstLaidOutDraw() throws Exception {
        TextView clock=add("header_clock",0xffffffff);
        ink.update(root,grid(1,0,1));assertEquals(0xffffffff,clock.getCurrentTextColor());
        root.layout(0,0,500,400);clock.layout(0,0,100,50);draw();
        assertEquals(0xff1d1d1d,clock.getCurrentTextColor());
    }
    @Test public void lateNativeRebindIsRepairedBeforeDrawAndExactListRestored(){
        TextView clock=add("header_clock",0xffffffff);ink.update(root,true);assertEquals(0xff1d1d1d,clock.getCurrentTextColor());
        idle(700);
        ColorStateList nativeList=new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[0]},new int[]{0x88eeeeee,0xffeeeeee});
        clock.setTextColor(nativeList);draw();assertEquals(0xff1d1d1d,clock.getCurrentTextColor());
        ink.clear();assertSame(nativeList,clock.getTextColors());
    }
    @Test public void recreatedHeaderIsReacquiredWithoutWalkingEveryFrame(){
        TextView old=add("header_clock",0xffffffff);ink.update(root,true);root.removeView(old);
        TextView replacement=add("header_clock",0xffeeeeee);draw();
        assertEquals(0xff1d1d1d,replacement.getCurrentTextColor());assertEquals(0xffffffff,old.getCurrentTextColor());
        ink.clear();assertEquals(0xffeeeeee,replacement.getCurrentTextColor());
    }
    @Test public void darkSceneAndNativeActionPillsKeepTheirOwnInk(){
        TextView clock=add("header_clock",0xffffffff),action=add("clear_all",0xff1d1d1d);
        ink.update(root,true);ink.update(root,false);idle(400);draw();
        assertEquals(0xffffffff,clock.getCurrentTextColor());assertEquals(0xff1d1d1d,action.getCurrentTextColor());
    }
    /** A rebind mid-transition wins over the transition; the decided ink is re-applied on the next draw. */
    @Test public void rebindDuringTransitionIsNotOverwrittenByStaleFrames(){
        TextView clock=add("header_clock",0xffffffff);
        ink.update(root,true);ink.update(root,false);idle(50);
        clock.setTextColor(0xff1d1d1d);idle(400);draw();
        // Never left on a mid-transition grey: the decided ink is what remains.
        assertEquals(0xffffffff,clock.getCurrentTextColor());
    }
    @Test public void detachRestoresAndCancelsDelayedRepairs(){
        TextView date=add("header_date",0xffeeeeee);ink.update(root,true);
        activity.setContentView(new LinearLayout(activity));
        assertEquals(0xffeeeeee,date.getCurrentTextColor());
        idle(1600);
        assertEquals(0xffeeeeee,date.getCurrentTextColor());
    }
    /** The status icons (ImageViews and a Compose battery) follow the labels and go back to native. */
    @Test public void statusIconsInvertWithTheLabelsAndAreRestored() throws Exception {
        TextView carrier=add("shade_carrier_text",0xffffffff);android.view.View bar=bar();
        root.layout(0,0,500,400);carrier.layout(0,0,100,50);
        ink.update(root,grid(1,1,1));
        assertEquals(0xff1d1d1d,carrier.getCurrentTextColor());assertEquals(HeaderToneController.Icons.INVERTED,icons().shown());
        idle(500);ink.update(root,grid(0,0,1));idle(400);
        assertEquals(HeaderToneController.Icons.NATIVE,icons().shown());
        idle(500);ink.update(root,grid(1,1,1));idle(400);
        HeaderToneController.Icons held=icons();assertEquals(HeaderToneController.Icons.INVERTED,held.shown());
        ink.clear();assertEquals(HeaderToneController.Icons.NATIVE,held.shown());assertNull(icons());assertSame(bar,targets.get("shade_header_system_icons"));
    }
    /** A header Samsung already draws dark (light theme) is not inverted on white, only on a dark scene. */
    @Test public void nativeDarkIconsAreInvertedOnlyOverADarkScene() throws Exception {
        TextView carrier=add("shade_carrier_text",0xff111111);bar();
        root.layout(0,0,500,400);carrier.layout(0,0,100,50);
        ink.update(root,grid(1,1,1));assertEquals(HeaderToneController.Icons.NATIVE,icons().shown());
        ink.clear();ink.update(root,grid(0,0,2));assertEquals(HeaderToneController.Icons.INVERTED,icons().shown());
    }
    /** White to the dark ink, black to white; a green battery stays green. */
    @Test public void iconMatrixSwapsLightAndDarkAndKeepsChroma(){
        float[] m=HeaderToneController.Icons.matrix(1f);
        for(float c:apply(m,255,255,255))assertEquals(29,c,.6f);
        for(float c:apply(m,0,0,0))assertEquals(255,c,.6f);
        float[] green=apply(m,40,200,80);assertEquals(160,green[1]-green[0],.6f);assertTrue(green[1]>green[2]);
        assertArrayEquals(new float[]{40,200,80},apply(HeaderToneController.Icons.matrix(0f),40,200,80),.01f);
    }
    /** A saturated orange (luma .6) keeps white; a panel dim that darkens white keeps it too. */
    @Test public void whiteStaysWhereItReads() throws Exception {
        TextView clock=add("header_clock",0xffffffff);root.layout(0,0,500,400);clock.layout(0,0,100,50);
        ink.update(root,grid(.6f,.6f,1));assertEquals(0xffffffff,clock.getCurrentTextColor());
        ink.clear();ink.update(root,grid(1,1,2),.42f);assertEquals(0xffffffff,clock.getCurrentTextColor());
    }
    private android.view.View bar(){android.view.View v=new FrameLayout(activity);root.addView(v);targets.put("shade_header_system_icons",v);return v;}
    private HeaderToneController.Icons icons() throws Exception {
        java.lang.reflect.Field f=HeaderToneController.class.getDeclaredField("icons");f.setAccessible(true);
        List<?> l=(List<?>)f.get(ink);
        return l.isEmpty()?null:(HeaderToneController.Icons)l.get(0);
    }
    private static float[] apply(float[] m,float r,float g,float b){
        float[] out=new float[3];
        for(int i=0;i<3;i++)out[i]=m[i*5]*r+m[i*5+1]*g+m[i*5+2]*b+m[i*5+4];
        return out;
    }
    /** The device's panel: a hidden header comes first in the tree, with the ids of the drawn one. */
    @Test public void theDrawnClockIsInkedNotOnlyTheHiddenCopyBeforeIt() throws Exception {
        final int id=0x7f990001,rows=0x7f990002;
        TextView hidden=add("a",0xffffffff),drawn=add("b",0xffffffff);hidden.setId(id);drawn.setId(id);
        FrameLayout stack=new FrameLayout(activity);stack.setId(rows);root.addView(stack);
        TextView inRow=new TextView(activity);inRow.setId(id);stack.addView(inRow);
        hidden.setVisibility(android.view.View.GONE);
        assertSame(hidden,root.findViewById(id));
        HeaderToneController real=new HeaderToneController((host,name)->{
            List<android.view.View> l=new ArrayList<>();
            if(name.equals("header_clock"))l.addAll(HeaderToneController.collect(host,new int[]{id},rows).get(0));
            return l;
        });
        root.layout(0,0,500,400);hidden.layout(0,200,100,250);drawn.layout(0,0,100,50);
        // White only behind the drawn clock: the hidden copy's place does not vote.
        real.update(root,grid(1,0,1));
        assertEquals(0xff1d1d1d,drawn.getCurrentTextColor());assertEquals(0,inRow.getCurrentTextColor()&0xffffff);
        real.clear();assertEquals(0xffffffff,drawn.getCurrentTextColor());
    }
    @Test public void subtleShadowFollowsToneAndRestoresOnClear() throws Exception {
        TextView clock=add("header_clock",0xffffffff);
        root.layout(0,0,500,400);clock.layout(0,0,100,50);
        clock.setShadowLayer(0f,0f,0f,0);
        ink.update(root,grid(0,0,1));
        assertEquals(HeaderToneController.SHADOW_ON_DARK,clock.getShadowColor());
        assertTrue(clock.getShadowRadius()>0f);
        assertTrue(clock.getShadowDy()>0f);
        idle(200);ink.update(root,grid(1,1,1));
        assertEquals(HeaderToneController.SHADOW_ON_LIGHT,clock.getShadowColor());
        ink.clear();
        assertEquals(0f,clock.getShadowRadius(),1e-5f);
        assertEquals(0,clock.getShadowColor());
    }
    /** One walk for every id gives what a walk per id gave, in tree order; a missing name (0) matches nothing. */
    @Test public void oneWalkFindsEveryNameInTreeOrder() {
        final int a=0x7f990011,b=0x7f990012,rows=0x7f990013;
        TextView a1=add("a1",0xffffffff),b1=add("b1",0xffffffff),a2=add("a2",0xffffffff),none=add("n",0xffffffff);
        a1.setId(a);b1.setId(b);a2.setId(a);none.setId(0);
        FrameLayout stack=new FrameLayout(activity);stack.setId(rows);root.addView(stack);
        TextView inRow=new TextView(activity);inRow.setId(b);stack.addView(inRow);
        List<List<android.view.View>> found=HeaderToneController.collect(root,new int[]{a,b,0},rows);
        assertEquals(Arrays.<android.view.View>asList(a1,a2),found.get(0));
        assertEquals(Collections.<android.view.View>singletonList(b1),found.get(1));
        assertTrue(found.get(2).isEmpty());
    }
}
