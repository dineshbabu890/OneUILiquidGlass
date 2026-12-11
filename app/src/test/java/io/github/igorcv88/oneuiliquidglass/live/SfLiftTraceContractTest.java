package io.github.igorcv88.oneuiliquidglass.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

/**
 * The compositor's lift trace (sfhook/oulg_sf.c, SF_LIFT_*): off unless debug.oulg.trace=1 when the
 * library loads, nothing patched or exported for it otherwise, and its lift marker the text the
 * rewrite actually emits (refract.h OULG_FS_LIFT_FMT), or the trace would never see a lift program.
 */
public class SfLiftTraceContractTest {
    private static String read(String rel) throws Exception {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null && !Files.isRegularFile(p.resolve("sfhook/oulg_sf.c"))) p = p.getParent();
        assertNotNull(p);
        return new String(Files.readAllBytes(p.resolve(rel)), StandardCharsets.UTF_8);
    }

    @Test public void traceHooksArePatchedOnlyWhenRequestedAtLoad() throws Exception {
        String c = read("sfhook/oulg_sf.c");
        int gate = c.indexOf("lift_trace = __system_property_get(\"debug.oulg.trace\", trace) > 0 && strcmp(trace, \"1\") == 0;");
        assertTrue("the trace reads debug.oulg.trace once, in the constructor", gate > 0);
        int block = c.indexOf("if (lift_trace) {", gate);
        assertTrue(block > gate);
        int end = c.indexOf("hook_count = 6;", block);
        assertTrue(end > block);
        String inside = c.substring(block, end + "hook_count = 6;".length());
        assertTrue(inside.contains("\"glAttachShader\"") && inside.contains("\"glUseProgram\"")
                && inside.contains("\"glLinkProgram\"") && inside.contains("hook_count = 6;"));
        assertEquals("the default walk patches glShaderSource, eglGetProcAddress and glCompileShader only",
                1, count(c, "static int hook_count = 3;"));
        assertTrue(c.contains("for (int h = 0; h < hook_count; h++)"));
        // Exported names would interpose RenderEngine's through DT_NEEDED with the trace off.
        assertFalse(Pattern.compile("^void glUseProgram\\(|^void glAttachShader\\(", Pattern.MULTILINE).matcher(c).find());
        assertTrue(c.contains("static void oulg_use_program(GLuint program) {"));
        assertTrue(c.contains("static void oulg_attach_shader(GLuint program, GLuint shader) {"));
        // eglGetProcAddress hands the wrappers out only with the trace or the crossfade diagnostic on.
        assertTrue(c.contains("if ((lift_trace || xfade_installed) && name && strcmp(name, \"glUseProgram\") == 0)"));
        assertTrue(c.contains("if ((lift_trace || xfade_installed) && name && strcmp(name, \"glAttachShader\") == 0)"));
        assertTrue(c.contains("if (xfade_installed && name && strcmp(name, \"glUniform1f\") == 0)"));
    }

    /**
     * PR239 WP2: the draw hooks of the crossfade diagnostic are patched only when
     * debug.oulg.sf.xfadediag exists at load; its value is then polled (no compositor restart).
     */
    @Test public void crossfadeDiagnosticIsOptInAtLoadAndRuntimeToggled() throws Exception {
        String c = read("sfhook/oulg_sf.c");
        int gate = c.indexOf("xfade_installed = __system_property_get(\"debug.oulg.sf.xfadediag\", xd) > 0;");
        assertTrue(gate > 0);
        int block = c.indexOf("if (xfade_installed) {", gate);
        int end = c.indexOf("hook_count = 8;", block);
        assertTrue(block > gate && end > block);
        String inside = c.substring(block, end);
        assertTrue(inside.contains("\"glUniform1f\"") && inside.contains("\"glUniform1fv\"") && inside.contains("\"glUseProgram\""));
        assertFalse(Pattern.compile("^void glUniform1f", Pattern.MULTILINE).matcher(c).find());
        // Runtime switch: re-read at most every 500 ms from the render thread.
        assertTrue(c.contains("if (now - xfade_poll_ms < 500) return;"));
        // The uniform wrappers forward first and do nothing more unless a crossfade program is bound.
        assertTrue(c.contains("if (xfd.current >= 0) xfade_value(location, v0);"));
        // The use-program wrapper leaves the trace work to the trace.
        assertTrue(c.contains("if (xfade_installed) xfade_bind(program);\n    if (!lift_trace) return;"));
    }

    @Test public void liftMarkerIsTheEmittedLiftLine() throws Exception {
        String h = read("sfhook/refract.h");
        Matcher m = Pattern.compile("#define OULG_FS_LIFT_FMT \"  (rgb = 1\\.0 - pow\\(1\\.0 - clamp\\(rgb, 0\\.0, 1\\.0\\)), vec3").matcher(h);
        assertTrue(m.find());
        String emitted = m.group(1).substring("rgb = ".length());
        assertTrue(read("sfhook/oulg_sf.c").contains("strstr(frag, \"" + emitted + "\")"));
    }

    private static int count(String s, String part) {
        int n = 0;
        for (int i = s.indexOf(part); i >= 0; i = s.indexOf(part, i + 1)) n++;
        return n;
    }
}
