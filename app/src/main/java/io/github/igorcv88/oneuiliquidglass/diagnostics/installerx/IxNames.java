package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Original InstallerX/Compose names to the names of the build that is actually running.
 *
 * <p>The ".test" build is not obfuscated: names are used as written. An official release is R8
 * obfuscated and publishes no mapping, so its names come from a table that
 * tools/installerx/ix_symbols.py extracted from a mapping proven to belong to that release (the
 * rebuilt dex declares exactly the official identifiers). A table applies only to the build whose
 * classes*.dex CRC32 and size, read from the zip central directory, match it exactly. Anything
 * else is "unmapped": no name resolves and the caller installs nothing.
 *
 * <p>A symbol R8 inlined or removed has no name here (null). Callers must treat that as "this
 * behaviour is unavailable in this build", never guess a replacement.
 */
final class IxNames {
    static final String TABLE_DIR = "oulg/installerx/";
    static final String INDEX = TABLE_DIR + "index.txt";
    private static final Pattern DEX = Pattern.compile("classes\\d*\\.dex");

    enum Mode { IDENTITY, MAPPED, UNMAPPED }

    /** A residual method: R8 may move a method to another class, so both parts are needed. */
    static final class Member {
        final String owner, name;
        Member(String owner, String name) { this.owner = owner; this.name = name; }
        @Override public String toString() { return owner + "." + name; }
    }

    final Mode mode;
    final String label;
    /** dex name to SHA-256, from a matched table; empty otherwise. */
    Map<String, String> dexSha = Collections.emptyMap();
    private final Map<String, String> classes;
    private final Map<String, Member> members;
    private final Map<String, String> status;

    private IxNames(Mode mode, String label, Map<String, String> classes, Map<String, Member> members,
            Map<String, String> status) {
        this.mode = mode;
        this.label = label;
        this.classes = classes;
        this.members = members;
        this.status = status;
    }

    static IxNames identity() {
        return new IxNames(Mode.IDENTITY, "unobfuscated", Collections.emptyMap(), Collections.emptyMap(),
                Collections.emptyMap());
    }

    static IxNames unmapped(String why) {
        return new IxNames(Mode.UNMAPPED, why, Collections.emptyMap(), Collections.emptyMap(),
                Collections.emptyMap());
    }

    /** Runtime name of a class, or null when this build has no such class. */
    String cls(String original) {
        if (mode == Mode.IDENTITY) return original;
        return classes.get(original);
    }

    /** Runtime field: key "pkg.Class#field". Null when absent. */
    Member field(String key) { return member(key, '#'); }

    /** Runtime residual method: key "pkg.Class.method". Null when inlined, merged or absent. */
    Member method(String key) { return member(key, '.'); }

    private Member member(String key, char separator) {
        if (mode == Mode.IDENTITY) {
            int i = key.lastIndexOf(separator);
            return i < 0 ? null : new Member(key.substring(0, i), key.substring(i + 1));
        }
        return members.get(key);
    }

    /** kept, inlined, merged, absent or missing-in-dex; "unmapped" outside a matched table. */
    String status(String key) {
        if (mode == Mode.IDENTITY) return "kept";
        String s = status.get(key);
        return s == null ? (mode == Mode.UNMAPPED ? "unmapped" : "unlisted") : s;
    }

    boolean usable() { return mode != Mode.UNMAPPED; }

    /** The names of the build this process runs. Set once by IxProbe before any hook is installed. */
    static volatile IxNames current = identity();

    /** First of the original class names this build has, loaded; null when none resolves. */
    Class<?> load(ClassLoader loader, String... originals) {
        for (String o : originals) {
            String n = cls(o);
            if (n == null) continue;
            try { return Class.forName(n, false, loader); }
            catch (ClassNotFoundException | LinkageError ignored) { /* next candidate */ }
        }
        return null;
    }

    /** True when c is the runtime class of one of the originals. */
    boolean is(Class<?> c, String... originals) {
        for (String o : originals) if (c.getName().equals(cls(o))) return true;
        return false;
    }

    /** Runtime field of the first resolvable key, accessible; null when none resolves. */
    java.lang.reflect.Field fieldOf(ClassLoader loader, String... keys) {
        for (String key : keys) {
            Member m = field(key);
            if (m == null) continue;
            try {
                java.lang.reflect.Field f = Class.forName(m.owner, false, loader).getDeclaredField(m.name);
                f.setAccessible(true);
                return f;
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) { /* next */ }
        }
        return null;
    }

    /**
     * The single declared method of the first resolvable key accepted by the filter. R8 may drop
     * unused parameters and renames parameter types, so callers filter on what must hold
     * (return type, a known first parameter) rather than on a full signature. More than one
     * accepted candidate is ambiguous and yields null.
     */
    java.lang.reflect.Method methodOf(ClassLoader loader, java.util.function.Predicate<java.lang.reflect.Method> accept,
            String... keys) {
        for (String key : keys) {
            Member m = method(key);
            if (m == null) continue;
            try {
                java.lang.reflect.Method found = null;
                for (java.lang.reflect.Method c : Class.forName(m.owner, false, loader).getDeclaredMethods()) {
                    if (!c.getName().equals(m.name) || !accept.test(c)) continue;
                    if (found != null) return null;
                    found = c;
                }
                if (found != null) { found.setAccessible(true); return found; }
            } catch (ClassNotFoundException | LinkageError | RuntimeException ignored) { /* next */ }
        }
        return null;
    }

    // ------------------------------------------------------------------ build identification

    /** CRC32 and size of every classes*.dex, "name crc size" sorted by name. */
    static List<String> fingerprint(String apkPath) throws IOException {
        TreeMap<String, String> dex = new TreeMap<>();
        try (ZipFile zip = new ZipFile(apkPath)) {
            for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements();) {
                ZipEntry z = e.nextElement();
                if (DEX.matcher(z.getName()).matches())
                    dex.put(z.getName(), z.getName() + " " + String.format("%08x", z.getCrc()) + " " + z.getSize());
            }
        }
        return new ArrayList<>(dex.values());
    }

    /** The tables this module ships, as listed by its index. */
    static List<String> bundledTables(ClassLoader moduleLoader) throws IOException {
        List<String> tables = new ArrayList<>();
        try (InputStream index = moduleLoader == null ? null : moduleLoader.getResourceAsStream(INDEX)) {
            if (index != null) for (String line : read(index).split("\n")) {
                String name = line.trim();
                if (name.isEmpty() || name.startsWith("#") || name.contains("/") || name.contains("..")) continue;
                try (InputStream t = moduleLoader.getResourceAsStream(TABLE_DIR + name)) {
                    if (t != null) tables.add(read(t));
                }
            }
        }
        return tables;
    }

    /** Picks the one table whose dex fingerprint equals the running build's. */
    static IxNames select(List<String> fingerprint, List<String> tables) {
        for (String text : tables) {
            IxNames n = parse(text, fingerprint);
            if (n != null) return n;
        }
        return unmapped("no-table dex=" + String.join(",", fingerprint));
    }

    /**
     * The names of the build at apkPath. A table applies when the dex CRC32/size match and then the
     * dex SHA-256 recorded in the table match too (hashed once per installed APK; the result is
     * cached in the app's code_cache, which Android clears on every update). Without a table, the
     * build is used by its original names only when those names demonstrably exist in it: a
     * ".test" suffix alone does not prove the absence of R8.
     */
    static IxNames forApk(ClassLoader moduleLoader, String apkPath, ClassLoader appLoader, File cacheDir) {
        List<String> fingerprint;
        try { fingerprint = fingerprint(apkPath); }
        catch (IOException | RuntimeException e) { return unmapped("unreadable-apk " + e.getClass().getSimpleName()); }
        List<String> tables;
        try { tables = bundledTables(moduleLoader); }
        catch (IOException | RuntimeException e) { return unmapped("unreadable-tables " + e.getClass().getSimpleName()); }
        IxNames n = select(fingerprint, tables);
        if (n.mode == Mode.MAPPED) {
            try {
                Map<String, String> actual = sha256(apkPath, cacheDir);
                if (!actual.equals(n.dexSha)) return unmapped("sha-mismatch build=" + n.label);
            } catch (IOException | RuntimeException | java.security.NoSuchAlgorithmException e) {
                return unmapped("unverifiable-dex " + e.getClass().getSimpleName());
            }
            return n;
        }
        if (unobfuscated(appLoader)) return identity();
        return n;
    }

    /** The original names OULG needs exist as written, so this build is not R8-renamed. */
    static boolean unobfuscated(ClassLoader app) {
        if (app == null) return false;
        try {
            Class.forName("androidx.compose.foundation.BackgroundNode", false, app);
            Class.forName("androidx.compose.ui.node.LayoutNodeDrawScope", false, app).getDeclaredField("drawNode");
            Class.forName("androidx.compose.ui.node.NodeCoordinator", false, app).getDeclaredMethod("getSize-YbymL2g");
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return false;
        }
    }

    private static final String SHA_CACHE = "oulg-ix-dex-sha256.txt";

    /** SHA-256 of every classes*.dex, cached per installed APK (path, size, modification time). */
    static Map<String, String> sha256(String apkPath, File cacheDir) throws IOException, java.security.NoSuchAlgorithmException {
        File apk = new File(apkPath);
        String key = apkPath + " " + apk.length() + " " + apk.lastModified();
        File cache = cacheDir == null ? null : new File(cacheDir, SHA_CACHE);
        if (cache != null && cache.isFile()) {
            try (InputStream in = new java.io.FileInputStream(cache)) {
                String[] lines = read(in).split("\n");
                if (lines.length > 1 && lines[0].equals(key)) {
                    Map<String, String> m = new TreeMap<>();
                    for (int i = 1; i < lines.length; i++) {
                        String[] f = lines[i].trim().split(" ");
                        if (f.length == 2) m.put(f[0], f[1]);
                    }
                    if (!m.isEmpty()) return m;
                }
            } catch (IOException | RuntimeException ignored) { /* recompute */ }
        }
        Map<String, String> m = new TreeMap<>();
        byte[] buf = new byte[65536];
        try (ZipFile zip = new ZipFile(apkPath)) {
            for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements();) {
                ZipEntry z = e.nextElement();
                if (!DEX.matcher(z.getName()).matches()) continue;
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                try (InputStream in = zip.getInputStream(z)) {
                    for (int r; (r = in.read(buf)) > 0;) md.update(buf, 0, r);
                }
                StringBuilder hex = new StringBuilder();
                for (byte b : md.digest()) hex.append(String.format("%02x", b));
                m.put(z.getName(), hex.toString());
            }
        }
        if (cache != null) {
            StringBuilder out = new StringBuilder(key).append('\n');
            for (Map.Entry<String, String> x : m.entrySet()) out.append(x.getKey()).append(' ').append(x.getValue()).append('\n');
            File tmp = new File(cacheDir, SHA_CACHE + ".tmp");
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(tmp)) {
                o.write(out.toString().getBytes(StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException ignored) { return m; }
            if (!tmp.renameTo(cache)) tmp.delete();
        }
        return m;
    }

    private static String read(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null;) sb.append(line).append('\n');
        }
        return sb.toString();
    }

    /** The table as an IxNames when its dex lines equal the fingerprint exactly, else null. */
    static IxNames parse(String text, List<String> fingerprint) {
        List<String> dex = new ArrayList<>();
        String label = "?";
        Map<String, String> classes = new HashMap<>();
        Map<String, Member> members = new HashMap<>();
        Map<String, String> status = new HashMap<>();
        Map<String, String> sha = new TreeMap<>();
        boolean format = false;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] f = line.split("\\s+");
            switch (f[0]) {
                case "format":
                    if (f.length != 2 || !"1".equals(f[1])) return null;
                    format = true;
                    break;
                case "build":
                    label = line.substring(6).trim();
                    break;
                case "dex":
                    if (f.length != 5) return null;
                    dex.add(f[1] + " " + f[2] + " " + f[3]);
                    sha.put(f[1], f[4]);
                    break;
                case "class":
                case "field":
                case "method":
                    if (f.length != 4) return null;
                    status.put(f[2], f[1]);
                    if (!"kept".equals(f[1])) break;
                    if ("class".equals(f[0])) { classes.put(f[2], f[3]); break; }
                    if (f[3].contains(",")) { status.put(f[2], "ambiguous"); break; }
                    int i = f[3].lastIndexOf('.');
                    if (i <= 0) return null;
                    members.put(f[2], new Member(f[3].substring(0, i), f[3].substring(i + 1)));
                    break;
                default:
                    return null;
            }
        }
        Collections.sort(dex);
        if (!format || dex.isEmpty() || !dex.equals(fingerprint)) return null;
        IxNames n = new IxNames(Mode.MAPPED, label, classes, members, status);
        n.dexSha = sha;
        return n;
    }
}
