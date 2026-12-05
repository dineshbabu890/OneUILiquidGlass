package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class WakeGeometryTest {
    private static final List<Float> SAVED = List.of(2f,2f,2f,2f,2f);
    private static final List<Float> SMALL = List.of(1f,1f,1f,1f,1f);
    private static final WakeGeometry.Key A = new WakeGeometry.Key("photoA","layout","1440x3120","font");

    @Before @After public void clear() { WakeGeometry.clear(); }

    @Test public void onlyCorroboratedNativeDataCanBeReplayedOnWake() {
        WakeGeometry.rememberSaved("sA","layout",SAVED);
        assertNull(WakeGeometry.choose(A,"sA",false,SMALL,true));
        assertNull(WakeGeometry.choose(A,"sA",false,SAVED,false));
        assertEquals(SAVED, WakeGeometry.choose(A,"sA",false,SMALL,true));
        assertNull(WakeGeometry.choose(A,"sA",false,SMALL,false));
        assertNull(WakeGeometry.choose(A,"sB",false,SMALL,true));
    }

    @Test public void identityProjectionFontAndLayoutMustAllMatch() {
        WakeGeometry.rememberSaved("sA","layout",SAVED);
        WakeGeometry.choose(A,"sA",false,SAVED,false);
        for (WakeGeometry.Key key : List.of(
                new WakeGeometry.Key("photoB","layout","1440x3120","font"),
                new WakeGeometry.Key("photoA","different","1440x3120","font"),
                new WakeGeometry.Key("photoA","layout","1080x2340","font"),
                new WakeGeometry.Key("photoA","layout","1440x3120","other"))) {
            assertNull(WakeGeometry.choose(key,"sA",false,SMALL,true));
        }
        WakeGeometry.clear();
        assertNull(WakeGeometry.choose(A,"sA",false,SMALL,true));
    }

    @Test public void staticSceneNeedsCorroborationAndNewSaveInvalidatesOldData() {
        WakeGeometry.rememberSaved("sA","layout",SAVED);
        assertNull(WakeGeometry.choose(A,"w0",true,SMALL,true));
        WakeGeometry.choose(A,"w0",true,SAVED,false);
        assertEquals(SAVED, WakeGeometry.choose(A,"w0",true,SMALL,true));
        WakeGeometry.rememberSaved("sA","layout",List.of(1.7f,1.7f,1.7f,1.7f,1.7f));
        assertNull(WakeGeometry.choose(A,"w0",true,SMALL,true));
        assertNull(WakeGeometry.validHeights(List.of(1f,2f)));
        assertNull(WakeGeometry.validHeights(List.of(1f,2f,Float.NaN,2f,1f)));
    }
}
