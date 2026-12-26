package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import io.github.igorcv88.oneuiliquidglass.ConfigReadReceiver;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowApplication;
import org.robolectric.shadows.ShadowPackageManager;

/**
 * Host regression suite for P0.1 (versioned AOD 896703000 + 896810000), P0.2 (preflight,
 * transactional rollback, capability isolation, non-silent diagnostics), P0.3 (lifecycle,
 * disconnect/reconnect, loader replacement, zero duplicate hooks, OEM blur protection), and P1
 * (ClockStatus / ConfigReadReceiver / ClockSheet observability).
 *
 * <p>Host unit tests verify contract logic and lifecycle transitions, not live ART/Xposed execution
 * on the physical Galaxy.</p>
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ClockAodCompatibilityLifecycleTest {
    private static Map<String, byte[]> FULL_CORE_BYTES;
    private static Map<String, byte[]> BROKEN_FIELD_BYTES;
    private static Map<String, byte[]> BROKEN_RETURN_BYTES;
    private static Map<String, byte[]> BROKEN_LINEAGE_BYTES;

    private FakeHookRegistrar registrar;

    @Before public void setUp() {
        ClockHooks.resetForTest();
        registrar = new FakeHookRegistrar();
        ClockHooks.hookRegistrar = registrar;
    }

    @After public void tearDown() {
        ClockHooks.resetForTest();
    }

    @Test public void admitsBothSupportedAodVersionsInSystemUiAndRejectsUnknownAndFactory() throws Exception {
        ClassLoader loaderOld = new ChildFirstClassLoader(fullCoreBytes());
        Context ctxOld = pluginContext(loaderOld, 896703000L);
        boolean boundOld = ClockHooks.bind(ctxOld, loaderOld);
        Intent b0 = latestClockBroadcast();
        assertTrue("bind failed: reason=" + (b0 == null ? "null" : b0.getStringExtra(ClockStatus.REASON)), boundOld);
        ClockHooks.Binding b1 = ClockHooks.currentBindingForTest();
        assertNotNull(b1);
        assertEquals(896703000L, b1.aodVersion);
        assertTrue(b1.capabilitiesSummary.contains("renderer=ok"));
        assertTrue(registrar.activeCount() >= 5);

        ClassLoader loaderNew = new ChildFirstClassLoader(fullCoreBytes());
        Context ctxNew = pluginContext(loaderNew, 896810000L);
        assertTrue(ClockHooks.bind(ctxNew, loaderNew));
        ClockHooks.Binding b2 = ClockHooks.currentBindingForTest();
        assertNotNull(b2);
        assertEquals(896810000L, b2.aodVersion);
        assertTrue(b1.disposed);
        assertTrue(b2.generation > b1.generation);

        // Factory version 896590000 must be rejected and dispose previous generation cleanly.
        ClassLoader loaderFactory = new ChildFirstClassLoader(fullCoreBytes());
        Context ctxFactory = pluginContext(loaderFactory, 896590000L);
        assertFalse(ClockHooks.bind(ctxFactory, loaderFactory));
        assertNull(ClockHooks.currentBindingForTest());
        assertTrue(b2.disposed);
        assertEquals(0, registrar.activeCount());

        Intent lastBroadcast = latestClockBroadcast();
        assertNotNull(lastBroadcast);
        assertEquals(ClockStatus.STATE_FALLBACK, lastBroadcast.getStringExtra(ClockStatus.BINDING));
        assertEquals(896590000L, lastBroadcast.getLongExtra(ClockStatus.AOD_VERSION, -1L));
        assertEquals("unsupportedAodVersion", lastBroadcast.getStringExtra(ClockStatus.REASON));
        assertFalse(lastBroadcast.getBooleanExtra(ClockStatus.CONFIRMED_DRAW, true));
    }

    @Test public void dressroomEditorAdmitsBothVersionsRejectsUnknownAndDoesNotReportSystemUiStatus() throws Exception {
        ClockHooks.editorProcess = true;
        ShadowApplication shadowApp = Shadows.shadowOf(RuntimeEnvironment.getApplication());
        shadowApp.clearBroadcastIntents();

        ClassLoader editorOld = new ChildFirstClassLoader(fullCoreBytes());
        assertTrue(ClockHooks.bindEditor(pluginContext(editorOld, 896703000L), editorOld, null));
        assertEquals(896703000L, ClockHooks.currentBindingForTest().aodVersion);

        ClassLoader editorNew = new ChildFirstClassLoader(fullCoreBytes());
        assertTrue(ClockHooks.bindEditor(pluginContext(editorNew, 896810000L), editorNew, null));
        assertEquals(896810000L, ClockHooks.currentBindingForTest().aodVersion);

        ClassLoader editorUnknown = new ChildFirstClassLoader(fullCoreBytes());
        assertFalse(ClockHooks.bindEditor(pluginContext(editorUnknown, 896999000L), editorUnknown, null));
        assertNull(ClockHooks.currentBindingForTest());
        assertEquals(0, registrar.activeCount());
        // Dressroom must never emit SystemUI CLOCK_STATE broadcasts.
        assertNull(latestClockBroadcast());
    }

    @Test public void rejectsContextLoaderMismatchWithoutInstallingAnyHook() throws Exception {
        ClassLoader ctxLoader = new ChildFirstClassLoader(fullCoreBytes());
        ClassLoader otherLoader = new ChildFirstClassLoader(fullCoreBytes());
        assertFalse(ClockHooks.bind(pluginContext(ctxLoader, 896810000L), otherLoader));
        assertNull(ClockHooks.currentBindingForTest());
        assertEquals(0, registrar.totalInstalled());
        Intent broadcast = latestClockBroadcast();
        assertNotNull(broadcast);
        assertEquals("contextLoaderMismatch", broadcast.getStringExtra(ClockStatus.REASON));
    }

    @Test public void preflightRejectsBrokenFieldTypeReturnTypeAndLineageBeforeHooking() throws Exception {
        ClassLoader badField = new ChildFirstClassLoader(brokenFieldBytes());
        assertFalse(ClockHooks.bind(pluginContext(badField, 896810000L), badField));
        assertEquals(0, registrar.totalInstalled());
        assertTrue(latestClockBroadcast().getStringExtra(ClockStatus.REASON).startsWith("contractMismatch:AbsClockView#s0"));

        ClassLoader badReturn = new ChildFirstClassLoader(brokenReturnBytes());
        assertFalse(ClockHooks.bind(pluginContext(badReturn, 896810000L), badReturn));
        assertEquals(0, registrar.totalInstalled());
        assertTrue(latestClockBroadcast().getStringExtra(ClockStatus.REASON).startsWith("contractMismatch:ClockNonePaddingTextView#getPathForBlur"));

        ClassLoader badLineage = new ChildFirstClassLoader(brokenLineageBytes());
        assertFalse(ClockHooks.bind(pluginContext(badLineage, 896810000L), badLineage));
        assertEquals(0, registrar.totalInstalled());
        assertTrue(latestClockBroadcast().getStringExtra(ClockStatus.REASON).startsWith("contractMismatch:rendererLineage"));
    }

    @Test public void transactionalRollbackLeavesZeroHooksWhenCoreHookFails() throws Exception {
        registrar.failAtInstallNumber = 3;
        ClassLoader loader = new ChildFirstClassLoader(fullCoreBytes());
        assertFalse(ClockHooks.bind(pluginContext(loader, 896810000L), loader));
        assertNull(ClockHooks.currentBindingForTest());
        assertEquals(0, registrar.activeCount());
        assertEquals(2, registrar.unhookCount());
        Intent broadcast = latestClockBroadcast();
        assertNotNull(broadcast);
        assertEquals(ClockStatus.STATE_FALLBACK, broadcast.getStringExtra(ClockStatus.BINDING));
        assertTrue(broadcast.getStringExtra(ClockStatus.REASON).startsWith("hookFailure:"));
        assertFalse(ClockHooks.ownsClockBody());
    }

    @Test public void optionalCapabilityFailureDoesNotBreakCoreRendererAndReportsPartialState() throws Exception {
        ClassLoader loader = new ChildFirstClassLoader(fullCoreBytes());
        assertTrue(ClockHooks.bind(pluginContext(loader, 896810000L), loader));
        ClockHooks.Binding bound = ClockHooks.currentBindingForTest();
        assertNotNull(bound);
        // Optional classes (aod.fa6, aod.nr0, KeyguardClockProvider, SecKeyguardClockPositionAlgorithm)
        // are absent from the core-only fixture: core renderer binds while optional capabilities report fallback.
        assertTrue(bound.capabilitiesSummary.contains("renderer=ok"));
        assertTrue(bound.capabilitiesSummary.contains("stretch=fallback"));
        assertTrue(bound.capabilitiesSummary.contains("bounce=fallback"));
        assertTrue(bound.capabilitiesSummary.contains("adaptive=fallback"));
        assertTrue(bound.capabilitiesSummary.contains("position=fallback"));
    }

    @Test public void lifecycleHandlesDuplicateConnectDisconnectReconnectAndLoaderReplacementWithoutDuplicates() throws Exception {
        ClassLoader loader1 = new ChildFirstClassLoader(fullCoreBytes());
        Context ctx1 = pluginContext(loader1, 896810000L);
        assertTrue(ClockHooks.bind(ctx1, loader1));
        int hooksAfterFirst = registrar.activeCount();
        long gen1 = ClockHooks.currentBindingForTest().generation;

        // Duplicate connect of same loader: zero new hooks.
        assertTrue(ClockHooks.bind(ctx1, loader1));
        assertEquals(hooksAfterFirst, registrar.activeCount());
        assertEquals(gen1, ClockHooks.currentBindingForTest().generation);

        // Disconnect: deactivates binding, restores OEM blur ownership, reports disconnected.
        ClockHooks.disconnect(loader1);
        assertFalse(ClockHooks.loaderActive(loader1));
        assertFalse(ClockHooks.ownsClockBody());
        assertEquals(ClockStatus.STATE_DISCONNECTED, latestClockBroadcast().getStringExtra(ClockStatus.BINDING));
        assertEquals("disconnect", latestClockBroadcast().getStringExtra(ClockStatus.REASON));

        // Reconnect same loader: reactivates same generation without duplicating core hooks.
        assertTrue(ClockHooks.bind(ctx1, loader1));
        assertTrue(ClockHooks.loaderActive(loader1));
        assertEquals(gen1, ClockHooks.currentBindingForTest().generation);
        assertEquals(hooksAfterFirst, registrar.activeCount());

        // Replace with new compatible ClassLoader: old hooks unhooked, new generation active.
        ClassLoader loader2 = new ChildFirstClassLoader(fullCoreBytes());
        Context ctx2 = pluginContext(loader2, 896810000L);
        assertTrue(ClockHooks.bind(ctx2, loader2));
        assertFalse(ClockHooks.loaderActive(loader1));
        assertTrue(ClockHooks.loaderActive(loader2));
        assertEquals(gen1 + 1, ClockHooks.currentBindingForTest().generation);
        assertEquals(hooksAfterFirst, registrar.activeCount());
    }

    @Test public void disposedBindingRemovesPreDrawListenerAndDoesNotUndoNewGenerationVisualOffset() throws Exception {
        ClassLoader loader1 = new ChildFirstClassLoader(fullCoreBytes());
        Context ctx1 = pluginContext(loader1, 896810000L);
        assertTrue(ClockHooks.bind(ctx1, loader1));
        ClockHooks.Binding b1 = ClockHooks.currentBindingForTest();
        assertNotNull(b1);

        android.view.View sharedWindowView = new android.view.View(RuntimeEnvironment.getApplication());
        b1.observe(sharedWindowView);
        assertEquals(1, b1.observedCountForTest());

        // Simulate a newer generation holding a visual shift in LockLayout.VISUAL.
        android.view.View newOwner = new android.view.View(RuntimeEnvironment.getApplication());
        newOwner.setTranslationY(-48f);
        java.lang.reflect.Field visualField = LockLayout.class.getDeclaredField("VISUAL");
        visualField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<android.view.View, Object> visualMap = (Map<android.view.View, Object>) visualField.get(null);
        Class<?> visualRecord = Class.forName(LockLayout.class.getName() + "$Visual");
        java.lang.reflect.Constructor<?> visualCtor = visualRecord.getDeclaredConstructor(float.class, float.class, float.class);
        visualCtor.setAccessible(true);
        visualMap.put(newOwner, visualCtor.newInstance(0f, -48f, -48f));
        assertEquals(-48f, newOwner.getTranslationY(), 0.01f);

        // Replace loader1 with loader2: b1.dispose() must remove its pre-draw listener and clear observed.
        ClassLoader loader2 = new ChildFirstClassLoader(fullCoreBytes());
        Context ctx2 = pluginContext(loader2, 896810000L);
        assertTrue(ClockHooks.bind(ctx2, loader2));
        assertTrue(b1.disposed);
        assertEquals(0, b1.observedCountForTest());

        // Even if b1's pre-draw callback were invoked directly or via dispatchOnPreDraw, it must be a no-op
        // and MUST NOT restore or undo newOwner's LockLayout visual shift.
        assertTrue(b1.reposition.onPreDraw());
        sharedWindowView.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(-48f, newOwner.getTranslationY(), 0.01f);
        assertTrue(visualMap.containsKey(newOwner));
        LockLayout.restoreVisual(newOwner);
    }

    @Test public void statusTransportAndClockSheetDistinguishMissingStaleFallbackUnconfirmedAndConfirmed() {
        assertEquals("missing", ClockStatus.classify(null, -1L, 896810000L, false, 0L));
        assertEquals("stale", ClockStatus.classify(ClockStatus.STATE_BOUND, 896703000L, 896810000L, true, 1234L));
        assertEquals("fallback", ClockStatus.classify(ClockStatus.STATE_FALLBACK, 896590000L, 896590000L, false, 1234L));
        assertEquals("disconnected", ClockStatus.classify(ClockStatus.STATE_DISCONNECTED, 896810000L, 896810000L, false, 1234L));
        assertEquals("bound_unconfirmed", ClockStatus.classify(ClockStatus.STATE_BOUND, 896810000L, 896810000L, false, 1234L));
        assertEquals("confirmed", ClockStatus.classify(ClockStatus.STATE_BOUND, 896810000L, 896810000L, true, 1234L));

        // Verify ConfigReadReceiver persists extended ClockStatus fields.
        Context app = RuntimeEnvironment.getApplication();
        Intent report = new Intent(ClockStatus.ACTION)
                .putExtra(ClockStatus.BINDING, ClockStatus.STATE_BOUND)
                .putExtra(ClockStatus.AOD_VERSION, 896810000L)
                .putExtra(ClockStatus.SUPPORTED_VERSIONS, "896703000,896810000")
                .putExtra(ClockStatus.REASON, "ok")
                .putExtra(ClockStatus.CAPABILITIES, "renderer=ok,recorder=ok,adaptive=ok")
                .putExtra(ClockStatus.GENERATION, 2L)
                .putExtra(ClockStatus.CONFIRMED_DRAW, true)
                .putExtra(ClockStatus.CONFIRMED_AT, 5555L)
                .putExtra(ClockStatus.TIER, "direct")
                .putExtra(ClockStatus.ROUTE, "image")
                .putExtra(ClockStatus.REFRACTION, true)
                .putExtra(ClockStatus.GEOMETRY, "exact")
                .putExtra(ClockStatus.FAILURE, "none");
        new ConfigReadReceiver().onReceive(app, report);
        SharedPreferences prefs = app.getSharedPreferences(ClockStatus.PREFS, Context.MODE_PRIVATE);
        assertEquals(ClockStatus.STATE_BOUND, prefs.getString(ClockStatus.BINDING, null));
        assertEquals(896810000L, prefs.getLong(ClockStatus.AOD_VERSION, -1L));
        assertEquals("ok", prefs.getString(ClockStatus.REASON, null));
        assertEquals("renderer=ok,recorder=ok,adaptive=ok", prefs.getString(ClockStatus.CAPABILITIES, null));
        assertEquals(2L, prefs.getLong(ClockStatus.GENERATION, 0L));
        assertTrue(prefs.getBoolean(ClockStatus.CONFIRMED_DRAW, false));
    }

    // ---- Test fixtures & helpers ----

    private Context pluginContext(ClassLoader loader, long aodVersion) {
        Context app = RuntimeEnvironment.getApplication();
        ShadowPackageManager pm = Shadows.shadowOf(app.getPackageManager());
        PackageInfo info = new PackageInfo();
        info.packageName = ClockContract.AOD;
        info.setLongVersionCode(aodVersion);
        pm.installPackage(info);
        return new ContextWrapper(app) {
            @Override public ClassLoader getClassLoader() {
                return loader;
            }
            @Override public Context getApplicationContext() {
                return app;
            }
        };
    }

    private Intent latestClockBroadcast() {
        List<Intent> broadcasts = Shadows.shadowOf(RuntimeEnvironment.getApplication()).getBroadcastIntents();
        for (int i = broadcasts.size() - 1; i >= 0; i--) {
            Intent intent = broadcasts.get(i);
            if (ClockStatus.ACTION.equals(intent.getAction())) return intent;
        }
        return null;
    }

    private static final class FakeHookRegistrar implements ClockHooks.HookRegistrar {
        int failAtInstallNumber = -1;
        private int total;
        private int unhooked;
        private final Set<Object> active = ConcurrentHashMap.newKeySet();

        @Override public ClockHooks.HookHandle hook(Member member, Object callback) {
            total++;
            if (failAtInstallNumber > 0 && total == failAtInstallNumber) {
                throw new IllegalStateException("injected hook failure at #" + total);
            }
            Object token = new Object();
            active.add(token);
            return () -> {
                if (active.remove(token)) unhooked++;
            };
        }

        @Override public void deoptimize(Method method) {}

        int activeCount() { return active.size(); }
        int totalInstalled() { return total; }
        int unhookCount() { return unhooked; }
    }

    private static final class ChildFirstClassLoader extends ClassLoader {
        private final Map<String, byte[]> classes;

        ChildFirstClassLoader(Map<String, byte[]> classes) {
            super(ClockAodCompatibilityLifecycleTest.class.getClassLoader());
            this.classes = classes;
        }

        @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            Class<?> loaded = findLoadedClass(name);
            if (loaded != null) return loaded;
            byte[] bytes = classes.get(name);
            if (bytes != null) {
                Class<?> defined = defineClass(name, bytes, 0, bytes.length);
                if (resolve) resolveClass(defined);
                return defined;
            }
            return super.loadClass(name, resolve);
        }
    }

    private static synchronized Map<String, byte[]> fullCoreBytes() throws Exception {
        if (FULL_CORE_BYTES == null) FULL_CORE_BYTES = compileFixture("boolean s0;", "android.graphics.Path", true);
        return FULL_CORE_BYTES;
    }

    private static synchronized Map<String, byte[]> brokenFieldBytes() throws Exception {
        if (BROKEN_FIELD_BYTES == null) BROKEN_FIELD_BYTES = compileFixture("int s0;", "android.graphics.Path", true);
        return BROKEN_FIELD_BYTES;
    }

    private static synchronized Map<String, byte[]> brokenReturnBytes() throws Exception {
        if (BROKEN_RETURN_BYTES == null) BROKEN_RETURN_BYTES = compileFixture("boolean s0;", "Object", true);
        return BROKEN_RETURN_BYTES;
    }

    private static synchronized Map<String, byte[]> brokenLineageBytes() throws Exception {
        if (BROKEN_LINEAGE_BYTES == null) BROKEN_LINEAGE_BYTES = compileFixture("boolean s0;", "android.graphics.Path", false);
        return BROKEN_LINEAGE_BYTES;
    }

    private static Map<String, byte[]> compileFixture(String s0Decl, String blurPathReturn, boolean validLineage)
            throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("com.samsung.android.clockpack.plugins.Category",
                "package com.samsung.android.clockpack.plugins;\n"
                        + "public enum Category { LOCK_SCREEN, AOD }\n");
        sources.put("com.samsung.android.app.facewidget.plugin.PluginKeyguardStatusViewImpl",
                "package com.samsung.android.app.facewidget.plugin;\n"
                        + "public class PluginKeyguardStatusViewImpl {}\n");
        sources.put("com.samsung.android.uniform.widget.clock.AbsClockView",
                "package com.samsung.android.uniform.widget.clock;\n"
                        + "import android.content.Context;\n"
                        + "import android.widget.FrameLayout;\n"
                        + "import com.samsung.android.clockpack.plugins.Category;\n"
                        + "public class AbsClockView extends FrameLayout {\n"
                        + "  public " + s0Decl + "\n"
                        + "  public float t0;\n"
                        + "  public Boolean u;\n"
                        + "  public boolean d1;\n"
                        + "  public AbsClockView(Context c) { super(c); }\n"
                        + "  public Category getCategory() { return Category.LOCK_SCREEN; }\n"
                        + "  @Override protected void onFinishInflate() { super.onFinishInflate(); }\n"
                        + "}\n");
        sources.put("com.samsung.android.uniform.widget.clock.DigitalHorizontalClockView",
                "package com.samsung.android.uniform.widget.clock;\n"
                        + "import android.content.Context;\n"
                        + "public class DigitalHorizontalClockView extends AbsClockView {\n"
                        + "  public DigitalHorizontalClockView(Context c) { super(c); }\n"
                        + "}\n");
        sources.put("com.samsung.android.uniform.widget.clock.DigitalVerticalClockView",
                "package com.samsung.android.uniform.widget.clock;\n"
                        + "import android.content.Context;\n"
                        + "public class DigitalVerticalClockView extends AbsClockView {\n"
                        + "  public DigitalVerticalClockView(Context c) { super(c); }\n"
                        + "}\n");
        sources.put("com.samsung.android.uniform.widget.NonePaddingTextView",
                "package com.samsung.android.uniform.widget;\n"
                        + "import android.content.Context;\n"
                        + "import android.graphics.Canvas;\n"
                        + "import android.graphics.Path;\n"
                        + "import android.widget.TextView;\n"
                        + "public class NonePaddingTextView extends TextView {\n"
                        + "  public boolean o;\n"
                        + "  public boolean A;\n"
                        + "  public boolean S;\n"
                        + "  public Path U;\n"
                        + "  public float O;\n"
                        + "  public float P;\n"
                        + "  public NonePaddingTextView(Context c) { super(c); }\n"
                        + "  @Override public void onDraw(Canvas c) { super.onDraw(c); }\n"
                        + "}\n");
        String noPaddingParent = validLineage ? "NonePaddingTextView" : "android.widget.TextView";
        sources.put("com.samsung.android.uniform.widget.ClockNonePaddingTextView",
                "package com.samsung.android.uniform.widget;\n"
                        + "import android.content.Context;\n"
                        + "import android.graphics.Canvas;\n"
                        + "public class ClockNonePaddingTextView extends " + noPaddingParent + " {\n"
                        + "  public ClockNonePaddingTextView(Context c) { super(c); }\n"
                        + "  public " + blurPathReturn + " getPathForBlur() { return null; }\n"
                        + "  @Override public void onDraw(Canvas c) { super.onDraw(c); }\n"
                        + "}\n");
        sources.put("com.samsung.android.uniform.widget.ClockTextView",
                "package com.samsung.android.uniform.widget;\n"
                        + "import android.content.Context;\n"
                        + "import android.graphics.Canvas;\n"
                        + "import android.graphics.Path;\n"
                        + "import android.widget.TextView;\n"
                        + "public class ClockTextView extends TextView {\n"
                        + "  public ClockTextView(Context c) { super(c); }\n"
                        + "  public Path getPathForBlur() { return null; }\n"
                        + "  @Override public void onDraw(Canvas c) { super.onDraw(c); }\n"
                        + "}\n");

        Path tempDir = Files.createTempDirectory("oulg-aod-fixture");
        Path srcDir = tempDir.resolve("src");
        Path outDir = tempDir.resolve("out");
        Files.createDirectories(outDir);
        List<String> cmd = new ArrayList<>();
        String javac = new File(System.getProperty("java.home"), "bin/javac").getAbsolutePath();
        cmd.add(new File(javac).canExecute() ? javac : "javac");
        cmd.add("-cp");
        cmd.add(System.getProperty("java.class.path"));
        cmd.add("-d");
        cmd.add(outDir.toString());
        for (Map.Entry<String, String> entry : sources.entrySet()) {
            Path javaFile = srcDir.resolve(entry.getKey().replace('.', '/') + ".java");
            Files.createDirectories(javaFile.getParent());
            Files.write(javaFile, entry.getValue().getBytes(StandardCharsets.UTF_8));
            cmd.add(javaFile.toString());
        }
        Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = proc.waitFor();
        assertEquals("Fixture javac failed: " + output, 0, exit);

        Map<String, byte[]> result = new HashMap<>();
        try (var walk = Files.walk(outDir)) {
            walk.filter(p -> p.toString().endsWith(".class")).forEach(p -> {
                try {
                    String rel = outDir.relativize(p).toString();
                    String className = rel.substring(0, rel.length() - 6).replace(File.separatorChar, '.');
                    result.put(className, Files.readAllBytes(p));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }
        return result;
    }
}
