package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.fonts.FontVariationAxis;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FontProbeTest {
    @Test public void readsTheFvarAxisTagsFromTheSfntDirectory() {
        assertEquals("wght,HEGT", FontProbe.fvarAxes(sfnt("wght", "HEGT")));
        assertEquals("wght,RNDN", FontProbe.fvarAxes(sfnt("wght", "RNDN")));
        assertEquals("-", FontProbe.fvarAxes(sfnt()));
        assertEquals("?", FontProbe.fvarAxes(ByteBuffer.allocate(4)));
        assertTrue(FontProbe.hasAxis("wght,HEGT", "HEGT"));
        assertFalse(FontProbe.hasAxis("wght,RNDN", "HEGT"));
    }

    @Test public void effectiveApplicationNeedsTheTargetFileNotTheSlotMetadata() {
        FontProbe.Fingerprint target = FontProbe.of(sfnt("wght", "HEGT"), null, 1);
        FontProbe.Fingerprint same = FontProbe.of(sfnt("wght", "HEGT"),
                new FontVariationAxis[] {new FontVariationAxis("wght", 700), new FontVariationAxis("HEGT", 240)}, 1);
        // Same axes, different bytes: the flat OneUISans HEGT file has the same fvar tags.
        ByteBuffer flat = sfnt("wght", "HEGT");
        flat.put(flat.capacity() - 1, (byte) 7);
        FontProbe.Fingerprint other = FontProbe.of(flat, null, 1);

        assertNull(FontProbe.effectiveRejection(same, target));
        assertEquals("wght:700,HEGT:240", same.applied());
        assertEquals("fontIdentity", FontProbe.effectiveRejection(other, target));
        assertEquals("fallback", FontProbe.effectiveRejection(FontProbe.of(sfnt("wght", "HEGT"), null, 2), target));
        assertEquals("targetAsset", FontProbe.effectiveRejection(same, null));
        assertEquals("shaping", FontProbe.effectiveRejection(null, target));
        FontProbe.Fingerprint staticTarget = FontProbe.of(sfnt("wght"), null, 1);
        assertEquals("hegtAxis", FontProbe.effectiveRejection(FontProbe.of(sfnt("wght"), null, 1), staticTarget));
    }

    @Test public void probesTheFontThatActuallyShapesThePaint() {
        Paint paint = new Paint();
        paint.setTypeface(Typeface.DEFAULT);
        FontProbe.Fingerprint rendered = FontProbe.rendered(paint, "12:45");
        assertNotNull(rendered);
        assertTrue(rendered.bytes() > 1000);
        assertEquals(rendered, FontProbe.rendered(paint, "12:45"));
        // The default face is not the rounded clock asset: the marker must stay a mismatch.
        assertEquals("fontIdentity", FontProbe.effectiveRejection(rendered,
                FontProbe.of(sfnt("wght", "HEGT"), null, 1)));
        assertNull(FontProbe.rendered(paint, ""));
    }

    /** Minimal sfnt: a table directory with an optional 'fvar' holding the given axes. */
    private static ByteBuffer sfnt(String... axes) {
        int tables = 1;
        int fvarSize = 16 + axes.length * 20;
        ByteBuffer b = ByteBuffer.allocate(12 + tables * 16 + fvarSize).order(ByteOrder.BIG_ENDIAN);
        b.putInt(0x00010000).putShort((short) tables).putShort((short) 0).putShort((short) 0).putShort((short) 0);
        int offset = 12 + tables * 16;
        b.putInt(axes.length == 0 ? 0x68656164 /* head */ : 0x66766172 /* fvar */);
        b.putInt(0).putInt(offset).putInt(fvarSize);
        b.position(offset);
        b.putShort((short) 1).putShort((short) 0).putShort((short) 16).putShort((short) 2)
                .putShort((short) axes.length).putShort((short) 20).putShort((short) 0).putShort((short) 0);
        for (String axis : axes) {
            b.put(axis.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            b.putInt(1 << 16).putInt(1 << 16).putInt(1000 << 16).putShort((short) 0).putShort((short) 256);
        }
        b.rewind();
        return b;
    }
}
