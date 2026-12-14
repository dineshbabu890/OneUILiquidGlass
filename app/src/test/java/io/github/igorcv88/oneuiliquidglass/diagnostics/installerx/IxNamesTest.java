package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** A release resolves names only through the table proven for its exact dex; nothing is guessed. */
public class IxNamesTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static final List<String> BUILD = Arrays.asList("classes.dex 0000abcd 10", "classes2.dex 0000ef01 20");
    private static final String TABLE = String.join("\n",
            "# OULG InstallerX symbol table",
            "format 1",
            "build 26.09 test reproduced=identifiers",
            "dex classes.dex 0000abcd 10 aa",
            "dex classes2.dex 0000ef01 20 bb",
            "class kept androidx.compose.foundation.BackgroundNode p20",
            "method kept androidx.compose.foundation.BackgroundNode.draw p20.q0",
            "method inlined androidx.compose.foundation.BackgroundNode.drawOutline -",
            "field kept androidx.compose.foundation.AbstractClickableNode#enabled d1.C",
            "method kept com.rosan.installer.ui.page.main.installer.dialog.DialogButtonsKt.InnerButton kr0.k",
            "class absent com.rosan.installer.R$string -",
            "method ambiguous a.B.c x.y,z.w");

    @Test public void identityKeepsEveryName() {
        IxNames n = IxNames.identity();
        assertEquals("androidx.compose.foundation.BackgroundNode", n.cls("androidx.compose.foundation.BackgroundNode"));
        assertEquals("drawOutline", n.method("androidx.compose.foundation.BackgroundNode.drawOutline").name);
        assertEquals("enabled", n.field("androidx.compose.foundation.AbstractClickableNode#enabled").name);
        assertEquals("androidx.compose.foundation.AbstractClickableNode",
                n.field("androidx.compose.foundation.AbstractClickableNode#enabled").owner);
    }

    @Test public void matchingTableResolvesKeptSymbolsOnly() {
        IxNames n = IxNames.select(BUILD, Collections.singletonList(TABLE));
        assertEquals(IxNames.Mode.MAPPED, n.mode);
        assertEquals("p20", n.cls("androidx.compose.foundation.BackgroundNode"));
        assertEquals("p20.q0", n.method("androidx.compose.foundation.BackgroundNode.draw").toString());
        assertEquals("d1.C", n.field("androidx.compose.foundation.AbstractClickableNode#enabled").toString());
        // A method moved to another class keeps its residual owner.
        assertEquals("kr0", n.method("com.rosan.installer.ui.page.main.installer.dialog.DialogButtonsKt.InnerButton").owner);
        assertNull(n.method("androidx.compose.foundation.BackgroundNode.drawOutline"));
        assertEquals("inlined", n.status("androidx.compose.foundation.BackgroundNode.drawOutline"));
        assertNull(n.cls("com.rosan.installer.R$string"));
        assertNull("ambiguous residuals are never offered", n.method("a.B.c"));
        assertEquals("unlisted", n.status("not.In.Table"));
    }

    @Test public void anyOtherBuildIsUnmapped() {
        List<String> other = Arrays.asList("classes.dex 0000abcd 10", "classes2.dex 0000ef02 20");
        IxNames n = IxNames.select(other, Collections.singletonList(TABLE));
        assertFalse(n.usable());
        assertNull(n.cls("androidx.compose.foundation.BackgroundNode"));
        assertNull(n.method("androidx.compose.foundation.BackgroundNode.draw"));
        assertEquals("unmapped", n.status("androidx.compose.foundation.BackgroundNode"));
        // A missing or extra dex is a different build too.
        assertFalse(IxNames.select(BUILD.subList(0, 1), Collections.singletonList(TABLE)).usable());
    }

    @Test public void malformedOrUnknownFormatTablesAreIgnored() {
        assertNull(IxNames.parse(TABLE.replace("format 1", "format 2"), BUILD));
        assertNull(IxNames.parse(TABLE.replace("format 1\n", ""), BUILD));
        assertNull(IxNames.parse(TABLE + "\nunknown line", BUILD));
        assertNull(IxNames.parse(TABLE.replace("p20.q0", "q0"), BUILD));
    }

    @Test public void fingerprintReadsDexCrcAndSizeFromTheZipDirectory() throws Exception {
        File apk = tmp.newFile("a.apk");
        byte[] one = {1, 2, 3}, two = {4, 5, 6, 7};
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(apk))) {
            put(z, "classes2.dex", two);
            put(z, "classes.dex", one);
            put(z, "resources.arsc", new byte[]{9});
            put(z, "assets/classes3.dex.bak", new byte[]{9});
        }
        assertEquals(Arrays.asList("classes.dex " + crc(one) + " 3", "classes2.dex " + crc(two) + " 4"),
                IxNames.fingerprint(apk.getPath()));
    }

    @Test public void theShippedTablesParseAndCoverEveryRequiredSymbol() throws Exception {
        ClassLoader loader = IxNames.class.getClassLoader();
        String index = read(loader, IxNames.INDEX);
        int tables = 0;
        for (String name : index.split("\n")) {
            name = name.trim();
            if (name.isEmpty() || name.startsWith("#")) continue;
            String text = read(loader, IxNames.TABLE_DIR + name);
            List<String> dex = new java.util.ArrayList<>();
            for (String line : text.split("\n")) {
                String[] f = line.trim().split("\\s+");
                if (f[0].equals("dex")) dex.add(f[1] + " " + f[2] + " " + f[3]);
            }
            Collections.sort(dex);
            IxNames n = IxNames.parse(text, dex);
            assertTrue(name + " must parse against its own fingerprint", n != null && n.usable());
            // What IxProbe/IxDraw/IxMaterial/IxComposeHost/IxActions cannot work without.
            for (String c : new String[]{"androidx.compose.foundation.BackgroundNode",
                    "androidx.compose.foundation.ClickableNode"})
                assertTrue(name + " " + c, n.cls(c) != null);
            assertTrue(name, n.method("androidx.compose.foundation.BackgroundNode.draw") != null);
            assertTrue(name, n.field("androidx.compose.foundation.AbstractClickableNode#enabled") != null);
            assertTrue(name, n.field("androidx.compose.ui.node.LayoutNodeDrawScope#drawNode") != null);
            assertTrue(name, n.method("androidx.compose.ui.node.NodeCoordinator.getSize-YbymL2g") != null);
            assertTrue(name, n.method("com.rosan.installer.ui.page.main.installer.components.PositionDialogKt.PositionDialog-LYo5umU") != null
                    || n.method("com.rosan.installer.ui.family.md3.installer.components.PositionDialogKt.PositionDialog-LYo5umU") != null);
            tables++;
        }
        assertTrue("at least one official build table ships", tables > 0);
    }

    private static String read(ClassLoader loader, String path) throws Exception {
        try (java.io.InputStream in = loader.getResourceAsStream(path)) {
            assertTrue(path + " is packaged", in != null);
            return new String(readAll(in), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static byte[] readAll(java.io.InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int r; (r = in.read(b)) > 0;) out.write(b, 0, r);
        return out.toByteArray();
    }

    private static void put(ZipOutputStream z, String name, byte[] data) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
    }

    private static String crc(byte[] data) {
        CRC32 c = new CRC32();
        c.update(data);
        return String.format("%08x", c.getValue());
    }
}
