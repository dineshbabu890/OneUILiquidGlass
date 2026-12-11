package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.lang.reflect.Method;

public class QsRimControlTest {
    // Reproduces Kotlin's ModifierNodeElement<BorderModifierNode> synthetic bridge methods:
    // javac generates bridge create() -> BaseNode and bridge update(BaseNode) alongside the
    // covariant create() -> ConcreteNode and update(ConcreteNode).
    static class BaseNode {}
    static final class ConcreteNode extends BaseNode {}
    abstract static class GenericElement<N extends BaseNode> {
        abstract N create();
        abstract void update(N node);
    }
    static final class ConcreteElement extends GenericElement<ConcreteNode> {
        @Override ConcreteNode create() { return new ConcreteNode(); }
        @Override void update(ConcreteNode node) {}
    }

    @Test public void outlineIsAttenuatedOnlyWhenTheBoxOpticsDrew() {
        Object full = new Object(), lit = new Object();
        assertSame(lit, QsRimControl.brushFor(true, full, lit));
        assertSame(full, QsRimControl.brushFor(false, full, lit));
    }

    @Test public void suppressedStateSelectsClearBrush() {
        Object full = new Object(), lit = new Object(), clear = new Object();
        assertSame(clear, QsRimControl.brushFor(QsRimControl.State.SUPPRESSED, full, lit, clear));
        assertSame(lit, QsRimControl.brushFor(QsRimControl.State.ATTENUATED, full, lit, clear));
        assertSame(full, QsRimControl.brushFor(QsRimControl.State.FULL, full, lit, clear));
        assertNull(QsRimControl.brushFor(QsRimControl.State.SUPPRESSED, full, lit, null));
    }

    /** WP1: one bounded summary per panel session, emitted when the next session starts. */
    @Test public void sessionSummaryIsEmittedOnceWhenTheSessionChanges() {
        QsRimControl c = new QsRimControl();
        assertNull(c.summary(1));
        assertNull("same session: nothing to close", c.summary(1));
        c.stats.direct = 3; c.stats.noCache = 1; c.stats.suppressed = 1;
        String line = c.summary(2);
        assertNotNull(line);
        assertTrue(line, line.startsWith("session=1 draw=3 unchanged=0 suppressed=1"));
        assertTrue(line, line.contains("noCache=1"));
        assertNull("reset: an empty session prints nothing", c.summary(3));
        assertEquals(3, c.stats.session);
    }

    /** Not installed (no ABI): apply never claims the switch, the caller recomposes. */
    @Test public void notReadyNeverClaimsTheSwitch() {
        QsRimControl c = new QsRimControl();
        assertFalse(c.ready());
        assertFalse(c.apply(new QsOpticsCoverage.Token(1L, "tile"), QsRimControl.State.FULL));
        assertFalse(c.stats.any());
    }

    @Test public void noAttenuatedBrushMeansNoDirectSwitch() {
        // Optics unavailable at build: no lit brush, so apply() falls back to recomposition.
        assertNull(QsRimControl.brushFor(true, new Object(), null));
    }

    @Test public void resolvesNonBridgeLifecycleMethodsWithGenericSuperclass() {
        // ConcreteElement has 4 declared methods (2 real + 2 synthetic bridges); both real methods
        // must be resolved cleanly so QsRimControl.install() reaches ready=true.
        int total = 0;
        for (Method m : ConcreteElement.class.getDeclaredMethods()) {
            if (m.getName().equals("create") || m.getName().equals("update")) total++;
        }
        assertTrue("Expected bridge methods to exist in bytecode, got " + total, total >= 3);

        Method[] hooks = QsRimControl.resolveLifecycleMethods(ConcreteElement.class, ConcreteNode.class);
        assertNotNull(hooks[0]);
        assertNotNull(hooks[1]);
        assertFalse(hooks[0].isBridge());
        assertFalse(hooks[1].isBridge());
        assertEquals(ConcreteNode.class, hooks[0].getReturnType());
        assertEquals(ConcreteNode.class, hooks[1].getParameterTypes()[0]);
    }

    @Test public void modalScrimPreservesControlledDensityForDarkAndLightScenes() {
        long dark = QsDetailFillPolicy.modalScrimColor(false);
        long light = QsDetailFillPolicy.modalScrimColor(true);
        assertTrue(dark != QsDetailFillPolicy.clearFill());
        assertTrue(light != QsDetailFillPolicy.clearFill());
        assertTrue(dark != light);
        assertTrue(QsDetailFillPolicy.popupCoherent());
    }

    @Test public void deoptCountersTrackAllHookFamilies() {
        int b0 = QsDeopt.borderHits(), bg0 = QsDeopt.backgroundHits(), t0 = QsDeopt.textHits();
        QsDeopt.borderHit();
        QsDeopt.backgroundHit();
        QsDeopt.textHit();
        assertEquals(b0 + 1, QsDeopt.borderHits());
        assertEquals(bg0 + 1, QsDeopt.backgroundHits());
        assertEquals(t0 + 1, QsDeopt.textHits());
    }
}
