package io.github.igorcv88.oneuiliquidglass.hooks;

import org.junit.Test;
import io.github.igorcv88.oneuiliquidglass.glass.QsCentralChroma;
import static org.junit.Assert.*;

public final class ChromaRedrawTest {
    private static QsCentralChroma route(int mode, float hdr, float under) {
        return QsCentralChroma.resolve(0, true, mode, hdr, new float[]{under, under, under}, 0, true);
    }

    @Test public void aContainerThatNeverDrawsIsAskedABoundedNumberOfTimes() {
        ChromaRedraw r = new ChromaRedraw();
        QsCentralChroma next = route(7, 1f, .3f);
        int asked = 0;
        for (long now = 0; now < 60_000; now += 33) if (r.due(next, null, now)) asked++;
        assertEquals(ChromaRedraw.MAX_REQUESTS, asked);
    }

    @Test public void theFirstRequestAndEveryNewRouteAreImmediate() {
        ChromaRedraw r = new ChromaRedraw();
        assertTrue(r.due(route(7, 1f, .3f), null, 0));
        assertFalse(r.due(route(7, 1f, .3f), null, 33));
        assertTrue("P3", r.due(route(9, 1f, .3f), null, 34));
        assertTrue("HDR", r.due(route(9, 2f, .3f), null, 35));
        assertTrue("the backdrop under a P3/HDR edge moved", r.due(route(9, 2f, .31f), null, 36));
    }

    @Test public void aMatchingDrawEndsItAndALaterMismatchAsksAtOnce() {
        ChromaRedraw r = new ChromaRedraw();
        QsCentralChroma sdr = route(7, 1f, .3f), hdr = route(7, 2f, .3f);
        assertTrue(r.due(hdr, sdr, 0));
        assertFalse(r.due(hdr, hdr, 33));
        assertTrue(r.due(sdr, hdr, 66));
        assertFalse(r.due(sdr, sdr, 99));
        assertTrue("same target after a match counts as new", r.due(hdr, sdr, 100));
    }

    @Test public void reopeningAsksAgain() {
        ChromaRedraw r = new ChromaRedraw();
        QsCentralChroma next = route(7, 1f, .3f);
        for (long now = 0; now < 10_000; now += 33) r.due(next, null, now);
        assertFalse(r.due(next, null, 10_000));
        r.reset();
        assertTrue(r.due(next, null, 10_001));
    }
}
