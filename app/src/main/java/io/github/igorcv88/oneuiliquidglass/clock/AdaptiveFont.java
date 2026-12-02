package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * OULG Adaptive Clock 2.0: tall condensed figures from original outlines (constant-width strokes,
 * stadium 0/8, flagged footless 1, open 4, hooked 6/9, round colon), built by tools/clock-font with
 * the DZIF stretch contract:
 * fvar wght 100..900 (default 700) and HEGT 1..1000 (default 1), digits 0.80 em tall at HEGT 1 and
 * 2.189 em taller at 1000, growing below the baseline like 9_One_Stretch_Clock_H, so Samsung's HEGT
 * converter for slot types 804/805 (p35) and its slot measurement see the same box.
 *
 * <p>Typefaces are built from the module's own bytes (no file in SystemUI storage) with exactly the
 * variation string Samsung computed for the slot, and cached per string: the stretch animator
 * rebuilds per height step.</p>
 */
final class AdaptiveFont {
    static final String RESOURCE = "oulg/clock/oulg_adaptive_clock.ttf";
    private static final int CACHE = 48;
    private static ByteBuffer bytes;
    private static FontProbe.Fingerprint fingerprint;
    private static final Map<String, Typeface> TYPEFACES = new LinkedHashMap<>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Typeface> eldest) {
            return size() > CACHE;
        }
    };

    static synchronized ByteBuffer bytes() throws IOException {
        if (bytes == null) {
            ClassLoader loader = AdaptiveFont.class.getClassLoader();
            try (InputStream in = loader == null ? null : loader.getResourceAsStream(RESOURCE)) {
                if (in == null) throw new IOException("missing " + RESOURCE);
                ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
                byte[] chunk = new byte[8192];
                for (int n; (n = in.read(chunk)) > 0; ) out.write(chunk, 0, n);
                byte[] data = out.toByteArray();
                ByteBuffer direct = ByteBuffer.allocateDirect(data.length);
                direct.put(data).flip();
                bytes = direct.asReadOnlyBuffer();
            }
        }
        return bytes.duplicate();
    }

    static synchronized FontProbe.Fingerprint fingerprint() throws IOException {
        if (fingerprint == null) fingerprint = FontProbe.of(bytes(), null, 1);
        return fingerprint;
    }

    /** {@code settings} is the slot's OEM variation string (ClockNonePaddingTextView.d0), possibly empty. */
    static synchronized Typeface typeface(String settings) throws IOException {
        String key = settings == null || "null".equals(settings) ? "" : settings;
        Typeface cached = TYPEFACES.get(key);
        if (cached != null) return cached;
        Font.Builder builder = new Font.Builder(bytes());
        if (!key.isEmpty()) builder.setFontVariationSettings(key);
        Font font = builder.build();
        Typeface typeface = new Typeface.CustomFallbackBuilder(new FontFamily.Builder(font).build()).build();
        TYPEFACES.put(key, typeface);
        return typeface;
    }

    private AdaptiveFont() {}
}
