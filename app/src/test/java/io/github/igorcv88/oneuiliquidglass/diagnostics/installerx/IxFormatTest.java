package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Metadata only: text-bearing members never reach a probe line. */
public class IxFormatTest {
    static final class Corner { float a = 28f; }
    static final class Shape { Corner h = new Corner(); Corner i = new Corner(); }
    static final class Outline { float a = 0f, b = 0f; long h = 0x42d2000042d20000L; }
    static final class TextNode {
        String text = "Instalar Exemplo 1.0";
        CharSequence styled = "Rótulo";
        char first = 'I';
        char[] chars = {'x'};
        List<String> lines = Arrays.asList("a", "b");
        Object boxed = "texto em Object";
        int maxLines = 2;
        long color = 0xff1d1b20L << 32;
        boolean softWrap = true;
        Shape shape = new Shape();
        Outline outline = new Outline();
        Object self = this;
    }

    @Test public void writesPrimitivesAndNestedShapesButNoText() {
        StringBuilder b = new StringBuilder();
        IxFormat.object(b, new TextNode(), null, 3, null, 4000);
        String s = b.toString();
        assertFalse(s, s.contains("Instalar"));
        assertFalse(s, s.contains("Rótulo"));
        assertFalse(s, s.contains("texto"));
        assertFalse(s, s.contains("first="));
        assertFalse(s, s.contains("chars"));
        assertFalse(s, s.contains("lines"));
        assertFalse(s, s.contains("text="));
        assertFalse(s, s.contains("boxed"));
        assertTrue(s, s.contains("maxLines=2"));
        assertTrue(s, s.contains("color=0xff1d1b2000000000"));
        assertTrue(s, s.contains("softWrap=1"));
        assertTrue(s, s.contains("a=28"));
        assertTrue(s, s.contains("h=0x42d2000042d20000"));
        assertTrue(s, s.contains("TextNode^")); // cycles are named, not followed
    }

    @Test public void depthLimitsNesting() {
        StringBuilder b = new StringBuilder();
        IxFormat.object(b, new TextNode(), null, 1, null, 4000);
        assertFalse(b.toString(), b.toString().contains("a=28"));
    }

    @Test public void rolesNameTreeMembersInsteadOfExpandingThem() {
        StringBuilder b = new StringBuilder();
        IxFormat.object(b, new TextNode(), null, 3, o -> o instanceof Shape ? "SHAPE" : null, 4000);
        assertTrue(b.toString(), b.toString().contains("shape=SHAPE"));
    }

    @Test public void composeColorKeepsSrgbArgb() {
        assertEquals("argb=ff2b2930", IxFormat.composeColor(0xff2b2930L << 32));
        assertEquals("color=0x11", IxFormat.composeColor(0x11L));
    }
}
