package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Paint;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontVariationAxis;
import android.graphics.text.PositionedGlyphs;
import android.graphics.text.TextRunShaper;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.CRC32;

/**
 * Identity of the font that actually shapes the visible digits: the font file bytes reached by
 * the slot Paint (not the OEM metadata) and the variation applied to that font instance.
 */
final class FontProbe {
    record Fingerprint(int bytes, long crc, String fvar, String applied, int fonts) {
        boolean sameFile(Fingerprint other) {
            return other != null && bytes == other.bytes && crc == other.crc;
        }

        String describe() {
            return "bytes=" + bytes + " crc=" + Long.toHexString(crc) + " fvar=" + fvar
                    + " applied=" + applied + (fonts > 1 ? " fallbackFonts=" + fonts : "");
        }
    }

    /** Shapes the slot's own text with the slot's own Paint, as the recorder primitive does. */
    static Fingerprint rendered(Paint paint, CharSequence text) {
        if (text == null || text.length() == 0) return null;
        PositionedGlyphs glyphs = TextRunShaper.shapeTextRun(text, 0, text.length(), 0, text.length(),
                0f, 0f, false, paint);
        if (glyphs.glyphCount() == 0) return null;
        Font first = glyphs.getFont(0);
        int fonts = 1;
        for (int i = 1; i < glyphs.glyphCount(); i++) {
            if (!first.equals(glyphs.getFont(i))) fonts++;
        }
        return of(first.getBuffer(), first.getAxes(), fonts);
    }

    static Fingerprint of(ByteBuffer buffer, FontVariationAxis[] axes, int fonts) {
        ByteBuffer data = buffer.duplicate();
        data.rewind();
        CRC32 crc = new CRC32();
        crc.update(data.duplicate());
        return new Fingerprint(data.remaining(), crc.getValue(), fvarAxes(data), applied(axes), fonts);
    }

    static String applied(FontVariationAxis[] axes) {
        if (axes == null || axes.length == 0) return "-";
        StringBuilder out = new StringBuilder();
        for (FontVariationAxis axis : axes) {
            if (out.length() > 0) out.append(',');
            out.append(axis.getTag()).append(':').append(Math.round(axis.getStyleValue()));
        }
        return out.toString();
    }

    /** sfnt table directory -> 'fvar' axis tags, e.g. "wght,HEGT". "-" for a static font. */
    static String fvarAxes(ByteBuffer font) {
        ByteBuffer b = font.duplicate().order(ByteOrder.BIG_ENDIAN);
        b.rewind();
        if (b.remaining() < 12) return "?";
        int tables = b.getShort(4) & 0xffff;
        if (12 + tables * 16 > b.remaining()) return "?";
        for (int i = 0; i < tables; i++) {
            int record = 12 + i * 16;
            if (b.getInt(record) != 0x66766172) continue; // 'fvar'
            long offset = b.getInt(record + 8) & 0xffffffffL;
            long length = b.getInt(record + 12) & 0xffffffffL;
            if (offset + 16 > b.remaining() || offset + length > b.remaining()) return "?";
            int base = (int) offset;
            int axesOffset = b.getShort(base + 4) & 0xffff;
            int count = b.getShort(base + 8) & 0xffff;
            int size = b.getShort(base + 10) & 0xffff;
            if (size < 20 || base + axesOffset + (long) count * size > b.remaining()) return "?";
            StringBuilder out = new StringBuilder();
            for (int a = 0; a < count; a++) {
                int tag = b.getInt(base + axesOffset + a * size);
                if (out.length() > 0) out.append(',');
                for (int shift = 24; shift >= 0; shift -= 8) out.append((char) ((tag >>> shift) & 0xff));
            }
            return out.toString();
        }
        return "-";
    }

    static boolean hasAxis(String fvar, String tag) {
        if (fvar == null) return false;
        for (String axis : fvar.split(",")) if (axis.equals(tag)) return true;
        return false;
    }

    /** Null when the visible slot is shaped by the target HEGT font file, without fallback. */
    static String effectiveRejection(Fingerprint rendered, Fingerprint target) {
        if (target == null) return "targetAsset";
        if (rendered == null) return "shaping";
        if (!rendered.sameFile(target)) return "fontIdentity";
        if (rendered.fonts() > 1) return "fallback";
        return hasAxis(rendered.fvar(), "HEGT") ? null : "hegtAxis";
    }

    private FontProbe() {}
}
