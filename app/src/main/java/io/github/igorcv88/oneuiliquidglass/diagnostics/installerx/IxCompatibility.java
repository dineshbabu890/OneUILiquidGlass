package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import java.io.File;
import java.util.List;

/**
 * What the module's app can say about the installed InstallerX before it runs: whether a shipped
 * symbol table matches its dex (CRC32 and size from the zip directory). The dex SHA-256 is verified
 * inside InstallerX itself at start; a build that fails there stays native.
 */
public final class IxCompatibility {
    public enum Kind {
        /** Neither build is installed. */
        NOT_INSTALLED,
        /** A shipped table matches the installed release build. */
        SUPPORTED,
        /** The release build has no table: its dialogs stay native. */
        UNSUPPORTED,
        /** Only the .test build: supported when its own names exist, decided when it opens. */
        TEST_ONLY
    }

    public static final class Status {
        public final Kind kind;
        /** The release named by the matching table ("26.09"), else empty. */
        public final String build;
        Status(Kind kind, String build) { this.kind = kind; this.build = build; }
    }

    private static String cachedKey;
    private static Status cached;

    public static synchronized Status check(PackageManager pm) {
        String apk = sourceDir(pm, IxProbe.PACKAGE);
        if (apk == null) {
            Status s = new Status(sourceDir(pm, IxProbe.TEST_PACKAGE) == null ? Kind.NOT_INSTALLED : Kind.TEST_ONLY, "");
            cachedKey = null;
            cached = null;
            return s;
        }
        File f = new File(apk);
        String key = apk + " " + f.length() + " " + f.lastModified();
        if (key.equals(cachedKey) && cached != null) return cached;
        Status s;
        try {
            s = classify(IxNames.fingerprint(apk), IxNames.bundledTables(IxCompatibility.class.getClassLoader()));
        } catch (java.io.IOException | RuntimeException e) {
            s = new Status(Kind.UNSUPPORTED, "");
        }
        cachedKey = key;
        cached = s;
        return s;
    }

    static Status classify(List<String> fingerprint, List<String> tables) {
        IxNames n = IxNames.select(fingerprint, tables);
        if (n.mode != IxNames.Mode.MAPPED) return new Status(Kind.UNSUPPORTED, "");
        String label = n.label == null ? "" : n.label.trim();
        int space = label.indexOf(' ');
        return new Status(Kind.SUPPORTED, space < 0 ? label : label.substring(0, space));
    }

    private static String sourceDir(PackageManager pm, String pkg) {
        try {
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            return info.enabled ? info.sourceDir : null;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return null;
        }
    }

    private IxCompatibility() {}
}
