package io.github.igorcv88.oneuiliquidglass.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

public final class CuratedPresetsTest {
    @Test public void allCuratedPresetsEncodeAndDecodeCleanlyWithoutCompositorKeys() throws Exception {
        List<CuratedPresets.Preset> presets = CuratedPresets.all();
        assertEquals(6, presets.size());
        for (CuratedPresets.Preset preset : presets) {
            assertFalse(preset.id + " must not be empty", preset.values.isEmpty());
            for (String key : preset.values.keySet()) {
                assertFalse(preset.id + " must not touch sf.* key " + key, key.startsWith("sf."));
            }
            String json = preset.encodeV2("test-device", 1, 1000L);
            PresetCodec.Parsed parsed = PresetCodec.parse(json);
            assertEquals(preset.id, PresetCodec.SCHEMA_V2, parsed.schema);
            assertTrue(preset.id + " should enable glass", parsed.enabled);
            assertTrue(preset.id + " unknown keys: " + parsed.unknown, parsed.unknown.isEmpty());
            assertEquals(preset.id, preset.values, parsed.values);
        }
    }
}
