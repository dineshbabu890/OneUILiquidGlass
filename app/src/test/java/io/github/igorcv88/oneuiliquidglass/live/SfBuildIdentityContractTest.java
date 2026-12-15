package io.github.igorcv88.oneuiliquidglass.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.Test;

/**
 * Round 8: the compositor library identifies itself whether or not the lift trace is on (SF_BUILD,
 * oulg_build with the compositor's pid and start), and debug.oulg.sf.clear names the lifts the last
 * program was compiled with. A binary before round 8 does none of this, so the helper's
 * sf_build_current tells an old binary from a new one with the trace off.
 */
public class SfBuildIdentityContractTest {
    private static String read(String rel) throws Exception {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null && !Files.isRegularFile(p.resolve("sfhook/oulg_sf.c"))) p = p.getParent();
        assertNotNull(p);
        return new String(Files.readAllBytes(p.resolve(rel)), StandardCharsets.UTF_8);
    }

    @Test public void opticsVersionIsBumped() throws Exception {
        assertTrue(read("sfhook/refract.h").contains("#define OULG_OPTICS_VERSION \"30\""));
    }

    @Test public void buildIdentityIsAnnouncedAtLoadOutsideTheTraceGate() throws Exception {
        String c = read("sfhook/oulg_sf.c");
        assertTrue(c.contains("#define OULG_TRACE_VERSION \"3\""));
        assertTrue(c.contains("#define OULG_BUILD_FILE \"/data/misc/surfaceflinger/oulg_build\""));
        int ctor = c.indexOf("__attribute__((constructor)) static void loaded(void) {");
        int end = c.indexOf("\n}\n", ctor);
        String body = c.substring(ctor, end);
        int call = body.indexOf("if (health_target) announce_build();");
        assertTrue("announced once, by surfaceflinger itself", call > 0);
        // Not inside the lift trace's own block.
        String beforeCall = body.substring(0, call);
        assertEquals(count(beforeCall, "{"), count(beforeCall, "}") + 1);
        int fn = c.indexOf("static void announce_build(void) {");
        String announce = c.substring(fn, c.indexOf("\n}\n", fn));
        assertTrue(announce.contains("\"pid=%d start=%llu version=%s optics=%s trace=%s src=%s traceOn=%d\\n\""));
        assertTrue(announce.contains("SF_BUILD id=%s"));
        assertTrue(announce.contains("rename(tmp, OULG_BUILD_FILE)"));
        assertFalse("no new compositor property (registry, SELinux)", announce.contains("__system_property_set"));
    }

    @Test public void clearMarkerCarriesTheCompiledLiftsAndVersions() throws Exception {
        String c = read("sfhook/oulg_sf.c");
        assertTrue(c.contains("\"hu:%d,kg:%d,hl:%.3f,kl:%.3f,o:%s,t:%s,sr:%d,rf:%d,rm:%d\""));
        assertTrue(c.contains("char state[PROP_VALUE_MAX];"));
        // The lifts reported are the ones the rewrite emits: hl under the heads-up material,
        // kl under the lockscreen clear lens (refract.h).
        assertTrue(c.contains("oulg_hu_material_on(c) && c->lift[0] > 0.0f"));
        assertTrue(c.contains("oulg_clear_on(c, 1) && c->lift[1] > 0.0f"));
        String r = read("sfhook/refract.h");
        assertTrue(r.contains("if (oulg_clear_on(cl, 1)) { if (!oulg_clear_lens("));
        assertTrue(r.contains("(cl->lift[1] <= 0.0f || oulg_append(out, cap, at, OULG_FS_LIFT_FMT"));
        // Worst case fits a property value (91 chars).
        assertTrue("hu:2,kg:2,hl:2.000,kl:2.000,o:25,t:2".length() < 92);
        assertTrue("hu:2,kg:2,hl:2.000,kl:2.000,o:29,t:3,sr:1,rf:1,rm:1".length() < 92);
        assertTrue("hu:2,kg:2,hl:2.000,kl:2.000,o:29,t:3,sr:1,rf:1,rm:1,st:1".length() < 92);
        assertTrue("hu:2,kg:2,hl:2.000,kl:2.000,o:30,t:3,sr:1,rf:1,rm:1,st:1,qsst:1,tm:2".length() < 92);
        assertTrue("hu:2,kg:2,hl:2.000,kl:2.000,o:30,t:3,sr:1,rf:1,rm:1,st:1,qsst:1,tm:3".length() < 92);
        assertTrue("hu:2,kg:2,hl:2.000,kl:2.000,o:30,t:3,sr:1,rf:1,rm:1,st:1,qsst:1,tm:6".length() < 92);
    }

    @Test public void buildCompilesASourceIdNotTheCommit() throws Exception {
        String b = read("sfhook/build.sh");
        int lib = b.indexOf("-o build/module/lib/liboulg_sf.so");
        String compile = b.substring(b.lastIndexOf("$CC", lib), lib);
        assertTrue(compile.contains("-DOULG_SRC_ID=") && compile.contains("-DOULG_LIB_VERSION="));
        assertFalse("the commit would change the binary on every APK", compile.contains("COMMIT"));
        assertTrue(b.contains("SRC_ID=\"$(cat oulg_sf.c refract.h struct.h relocs.h health.h | sha256sum | cut -c 1-12)\""));
        assertTrue(b.contains("echo \"src_id=$SRC_ID\""));
        String v = read("sfhook/live/version.prop");
        assertTrue(v.contains("version=v0.63.0") && v.contains("versionCode=67"));
        String h = read("sfhook/live/oulg-live.sh");
        assertTrue(h.contains("out sf_build_current \"$build_current\""));
        assertTrue(h.contains("*\" pid=$p start=$start \"*) build_current=1"));
    }

    private static int count(String s, String sub) {
        int n = 0;
        for (int i = s.indexOf(sub); i >= 0; i = s.indexOf(sub, i + sub.length())) n++;
        return n;
    }
}
