package io.github.igorcv88.oneuiliquidglass.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Map;
import org.junit.Test;

/**
 * Round 10: R9 ran R8's code in SystemUI after the R9 APK was installed. MODULE_IDENTITY compares the
 * build the classloader serves with the installed APK's, by a per-build nonce: no visual judgement.
 */
public class ModuleIdentityTest {
    private static final String A = "commit=bd16c67c15aa\nversionName=0.1.133-pr231+gbd16c67c15\nversionCode=133\nnonce=11111111-aaaa\n";
    private static final String B = "commit=bd16c67c15aa\nversionName=0.1.133-pr231+gbd16c67c15\nversionCode=133\nnonce=22222222-bbbb\n";

    @Test public void parseReadsKeyValueLines() {
        Map<String, String> m = ModuleIdentity.parse(A + "garbage\n=x\n");
        assertEquals("bd16c67c15aa", m.get("commit"));
        assertEquals("11111111-aaaa", m.get("nonce"));
        assertEquals(4, m.size());
    }

    /** Same commit and version name, another build: the nonce tells them apart (stale in-memory dex). */
    @Test public void theNonceDecides() {
        assertEquals(ModuleIdentity.Verdict.MATCH, ModuleIdentity.compare(ModuleIdentity.parse(A), ModuleIdentity.parse(A)));
        assertEquals(ModuleIdentity.Verdict.STALE_CODE, ModuleIdentity.compare(ModuleIdentity.parse(A), ModuleIdentity.parse(B)));
        assertEquals(ModuleIdentity.Verdict.LOADED_UNKNOWN, ModuleIdentity.compare(ModuleIdentity.parse(""), ModuleIdentity.parse(B)));
        assertEquals(ModuleIdentity.Verdict.INSTALLED_UNKNOWN, ModuleIdentity.compare(ModuleIdentity.parse(A), null));
    }

    @Test public void thePathLsposedLoadedIsComparedWithTheInstalledOne() {
        assertEquals("same", ModuleIdentity.pathState("/data/app/~~x/pkg-1/base.apk", "/data/app/~~x/pkg-1/base.apk"));
        assertEquals("different", ModuleIdentity.pathState("/data/app/~~old/pkg-1/base.apk", "/data/app/~~new/pkg-2/base.apk"));
        assertEquals("unknown", ModuleIdentity.pathState(null, "/x"));
        assertEquals("noInstall", ModuleIdentity.pathState("/x", null));
    }

    /** The build writes a fresh identity into the APK on every build. */
    @Test public void theBuildWritesTheIdentity() throws Exception {
        String gradle = new String(Files.readAllBytes(Paths.get("build.gradle")), "UTF-8");
        assertTrue(gradle.contains("oulg/build-info.txt"));
        assertTrue(gradle.contains("UUID.randomUUID()"));
        assertEquals("oulg/build-info.txt", ModuleIdentity.RESOURCE);
    }
}
