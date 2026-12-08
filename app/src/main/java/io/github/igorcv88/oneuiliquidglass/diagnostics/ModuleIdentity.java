package io.github.igorcv88.oneuiliquidglass.diagnostics;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Round 10: which build of the module SystemUI actually runs, compared with the APK installed.
 *
 * <p>Round 9 was installed with the right versionName and SHA-256, yet SystemUI kept running the
 * round 8 code across process restarts and an LSPosed disable/enable, until the runtime was
 * renewed. The visual result could not tell the two apart. Every build now embeds
 * {@code oulg/build-info.txt} (commit, versionName, versionCode and a per-build nonce). SystemUI
 * reads that file twice: from the class loader that holds the code it is executing (the loaded
 * build) and from the APK the package manager reports as installed. {@code MODULE_IDENTITY}
 * states {@code match=true} only when both are the same build (same nonce); otherwise
 * {@code match=false reason=...}. The module path LSPosed handed to the process
 * ({@code IXposedHookZygoteInit.StartupParam.modulePath}) is logged beside the installed
 * {@code sourceDir}: a different path is direct evidence of a stale module cache in the LSPosed
 * daemon, which serves the module's dex from memory.
 */
public final class ModuleIdentity {
    private ModuleIdentity() {}

    public static final String RESOURCE = "oulg/build-info.txt";

    /** Comparison of the loaded and the installed build. */
    public enum Verdict { MATCH, STALE_CODE, LOADED_UNKNOWN, INSTALLED_UNKNOWN }

    /** key=value lines; unknown lines are ignored. Pure (tests). */
    public static Map<String, String> parse(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        if (text == null) return out;
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq).trim(), v = line.substring(eq + 1).trim();
            if (k.matches("[a-zA-Z]+") && !v.isEmpty()) out.put(k, v);
        }
        return out;
    }

    /** Pure (tests): the nonce identifies one build; commit and versionName explain a mismatch. */
    public static Verdict compare(Map<String, String> loaded, Map<String, String> installed) {
        if (loaded == null || loaded.get("nonce") == null) return Verdict.LOADED_UNKNOWN;
        if (installed == null || installed.get("nonce") == null) return Verdict.INSTALLED_UNKNOWN;
        return loaded.get("nonce").equals(installed.get("nonce")) ? Verdict.MATCH : Verdict.STALE_CODE;
    }

    /** Pure (tests): the path LSPosed loaded the module from against the installed one. */
    public static String pathState(String modulePath, String sourceDir) {
        if (modulePath == null || modulePath.isEmpty()) return "unknown";
        if (sourceDir == null) return "noInstall";
        return modulePath.equals(sourceDir) ? "same" : "different";
    }

    static String read(InputStream in) throws IOException {
        if (in == null) return null;
        StringBuilder b = new StringBuilder();
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = r.readLine()) != null && b.length() < 4096) b.append(line).append('\n');
        return b.toString();
    }

    /** The build whose classes are executing: the resource from this class's own loader. */
    public static Map<String, String> loaded() {
        ClassLoader loader = ModuleIdentity.class.getClassLoader();
        try (InputStream in = loader == null ? null : loader.getResourceAsStream(RESOURCE)) {
            return parse(read(in));
        } catch (IOException | RuntimeException e) {
            return new LinkedHashMap<>();
        }
    }

    /** The build in an APK file (the installed sourceDir). */
    public static Map<String, String> inApk(String apk) {
        if (apk == null) return new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(apk)) {
            ZipEntry e = zip.getEntry(RESOURCE);
            if (e == null) return new LinkedHashMap<>();
            try (InputStream in = zip.getInputStream(e)) { return parse(read(in)); }
        } catch (IOException | RuntimeException e) {
            return new LinkedHashMap<>();
        }
    }

    static String sha256(String file) {
        try (InputStream in = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder hex = new StringBuilder();
            for (byte x : md.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", x));
            return hex.toString();
        } catch (IOException | NoSuchAlgorithmException | RuntimeException e) {
            return "unreadable:" + e.getClass().getSimpleName();
        }
    }

    private static volatile String modulePath;

    /** From IXposedHookZygoteInit.initZygote: the APK path LSPosed loaded this code from. */
    public static void modulePath(String path) { modulePath = path; }

    static String describe(Map<String, String> m) {
        return "commit=" + abbrev(m.get("commit")) + " versionName=" + m.get("versionName")
                + " versionCode=" + m.get("versionCode") + " nonce=" + abbrev(m.get("nonce"));
    }

    private static String abbrev(String s) { return s == null ? "null" : s.length() > 12 ? s.substring(0, 12) : s; }

    /**
     * Logs the loaded build at once ({@code MODULE_LOADED}), then, on a worker once SystemUI has
     * an Application, the comparison with the installed APK ({@code MODULE_IDENTITY}).
     */
    public static void report(String process, String packageName) {
        Map<String, String> loaded = loaded();
        ClassLoader cl = ModuleIdentity.class.getClassLoader();
        String loader = cl == null ? "null" : cl.getClass().getName();
        Probe.log("MODULE_LOADED", "process=" + process + " pid=" + android.os.Process.myPid() + " " + describe(loaded)
                + " loader=" + loader + " modulePath=" + modulePath);
        Thread t = new Thread(() -> compareInstalled(loaded, packageName), "oulg-module-identity");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void compareInstalled(Map<String, String> loaded, String packageName) {
        try {
            android.app.Application app = null;
            for (int i = 0; i < 240 && app == null; i++) {
                app = (android.app.Application) Class.forName("android.app.ActivityThread")
                        .getMethod("currentApplication").invoke(null);
                if (app == null) Thread.sleep(250);
            }
            if (app == null) { Probe.log("MODULE_IDENTITY", "match=false reason=noApplication " + describe(loaded)); return; }
            android.content.pm.PackageInfo info = app.getPackageManager().getPackageInfo(packageName, 0);
            String sourceDir = info.applicationInfo == null ? null : info.applicationInfo.sourceDir;
            Map<String, String> installed = inApk(sourceDir);
            Verdict v = compare(loaded, installed);
            Probe.log("MODULE_IDENTITY", "match=" + (v == Verdict.MATCH) + " verdict=" + v
                    + " loaded{" + describe(loaded) + "} installed{" + describe(installed)
                    + " pmVersionName=" + info.versionName + " pmVersionCode=" + info.getLongVersionCode()
                    + " lastUpdate=" + info.lastUpdateTime + "} modulePath=" + modulePath + " sourceDir=" + sourceDir
                    + " path=" + pathState(modulePath, sourceDir) + " apkSha256=" + (sourceDir == null ? "null" : sha256(sourceDir)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception | LinkageError e) {
            Probe.error("MODULE_IDENTITY_FAILED", e);
        }
    }
}
