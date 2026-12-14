package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import android.view.View;
import android.view.Window;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.WeakHashMap;

/** Named ABI of the InstallerX preview. No composable is invoked or modified by these observers. */
final class IxComposeHost {
    private static final String UI = "androidx.compose.ui.";
    private static final String APP = "com.rosan.installer.ui.";
    private static final WeakHashMap<View, Boolean> dialogs = new WeakHashMap<>();
    private static final ThreadLocal<Integer> content = new ThreadLocal<>();
    private static Field active;
    private static Method size, invalidate;

    static View activeInstaller() {
        adoptWindows();
        for (View v : dialogs.keySet()) if (v != null && v.isAttachedToWindow()) return v;
        return null;
    }

    static boolean installer(View root) {
        if (dialogs.containsKey(root)) return true;
        adoptWindows();
        return dialogs.containsKey(root);
    }

    // Release builds: windows of android.app.Dialog objects constructed while PositionDialog composes.
    private static final WeakHashMap<Window, Boolean> windows = new WeakHashMap<>();

    private static void adoptWindows() {
        for (Window w : windows.keySet()) {
            View decor = w == null ? null : w.peekDecorView();
            if (decor != null && dialogs.put(decor, Boolean.TRUE) == null && IxGate.validation)
                IxLog.line("IX_POSITION", "decor=" + IxFormat.id(decor) + " anchor=dialog-ctor");
        }
    }

    static boolean owns(Object scope, Object node) throws IllegalAccessException {
        return active == null || !active.getDeclaringClass().isInstance(scope) || active.get(scope) == node;
    }

    static int[] size(Object coord, ComposeAbi abi) throws ReflectiveOperationException {
        if (size == null || !size.getDeclaringClass().isInstance(coord)) return abi.size(coord);
        long packed = (long) size.invoke(coord);
        return new int[]{(int)(packed >>> 32), (int)packed};
    }

    static boolean invalidate(Object node) {
        if (invalidate == null || !invalidate.getDeclaringClass().isInstance(node)) return false;
        try { invalidate.invoke(node); return true; }
        catch (ReflectiveOperationException | RuntimeException e) { IxLog.error("IX_INVALIDATE",e); return false; }
    }

    static void install(ClassLoader loader) {
        IxNames names = IxNames.current;
        try {
            size = names.methodOf(loader, m -> m.getReturnType() == long.class && m.getParameterTypes().length == 0
                    && !java.lang.reflect.Modifier.isStatic(m.getModifiers()), UI+"node.NodeCoordinator.getSize-YbymL2g");
            // Absent in official 26.09: invalidate() then reports false and the frame redraws on its own.
            invalidate = names.methodOf(loader, m -> m.getParameterTypes().length == 0
                    && !java.lang.reflect.Modifier.isStatic(m.getModifiers()),
                    UI+"node.LayoutNode.invalidateLayers$androidx_compose_ui_ui");
            active = names.fieldOf(loader, UI+"node.LayoutNodeDrawScope#drawNode");
            if (IxGate.validation) IxLog.line("IX_HOST_ABI", "size=" + (size != null) + " invalidate=" + (invalidate != null)
                    + " drawNode=" + (active != null));
        } catch (RuntimeException | LinkageError e) { IxLog.error("IX_HOST_ABI",e); }
        if (names.mode != IxNames.Mode.IDENTITY) {
            installReleaseAnchor(loader, names);
            return;
        }
        try {
            Class<?> composer = loader.loadClass("androidx.compose.runtime.Composer");
            Class<?>[] signature = new Class<?>[29];
            signature[0] = boolean.class;
            signature[1] = loader.loadClass("kotlin.jvm.functions.Function0");
            signature[2] = loader.loadClass(UI+"Modifier");
            signature[3] = loader.loadClass(UI+"graphics.Shape");
            signature[4] = long.class;
            signature[5] = float.class;
            Arrays.fill(signature,6,24,loader.loadClass("kotlin.jvm.functions.Function2"));
            Arrays.fill(signature,24,27,long.class);
            signature[27] = composer;
            signature[28] = int.class;
            Method lambda = loader.loadClass(APP+"family.md3.installer.components.PositionDialogKt")
                    .getDeclaredMethod("PositionDialog_LYo5umU$lambda$0",signature);
            Method find = loader.loadClass(APP+"util.BlurUtilKt")
                    .getDeclaredMethod("findCurrentWindow",composer,int.class);
            if (find.getReturnType() != Window.class || lambda.getReturnType() != loader.loadClass("kotlin.Unit")) return;
            XposedBridge.hookMethod(lambda,new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    Integer depth = content.get();
                    content.set(depth == null ? 1 : depth+1);
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Integer depth = content.get();
                    if (depth == null || depth <= 1) content.remove();
                    else content.set(depth-1);
                }
            });
            XposedBridge.hookMethod(find,new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (content.get() == null || p.hasThrowable() || !(p.getResult() instanceof Window)) return;
                    View decor = ((Window)p.getResult()).peekDecorView();
                    if (decor != null && dialogs.put(decor,Boolean.TRUE) == null && IxGate.validation)
                        IxLog.line("IX_POSITION","decor="+IxFormat.id(decor));
                }
            });
        } catch (Throwable e) { IxLog.error("IX_POSITION_ABI",e); }
    }

    /*
     * R8 inlines the position-content lambda and findCurrentWindow into other classes in releases,
     * but keeps PositionDialog itself. Compose's Dialog() constructs its android.app.Dialog inside
     * remember{} during PositionDialog's first composition, so a framework Dialog constructed while
     * PositionDialog is on this thread's stack is that dialog. android.app.Dialog is never obfuscated.
     */
    private static void installReleaseAnchor(ClassLoader loader, IxNames names) {
        // R8 reuses short names across overloads and drops unused parameters (26.09 keeps 17 of
        // 33): accept the static void overload that still starts with the Modifier.
        Class<?> modifier = names.load(loader, UI+"Modifier");
        if (modifier == null) { IxLog.line("IX_POSITION_ABI", "anchor=none modifier=absent build=" + names.label); return; }
        Method position = names.methodOf(loader, m -> java.lang.reflect.Modifier.isStatic(m.getModifiers())
                        && m.getReturnType() == void.class && m.getParameterTypes().length >= 10
                        && m.getParameterTypes()[0] == modifier,
                APP+"page.main.installer.components.PositionDialogKt.PositionDialog-LYo5umU",
                APP+"family.md3.installer.components.PositionDialogKt.PositionDialog-LYo5umU");
        if (position == null) {
            IxLog.line("IX_POSITION_ABI", "anchor=none build=" + names.label);
            return;
        }
        try {
            XposedBridge.hookMethod(position, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    Integer depth = content.get();
                    content.set(depth == null ? 1 : depth+1);
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Integer depth = content.get();
                    if (depth == null || depth <= 1) content.remove();
                    else content.set(depth-1);
                }
            });
            XposedBridge.hookAllConstructors(android.app.Dialog.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (content.get() == null || p.hasThrowable()) return;
                    Window w = ((android.app.Dialog) p.thisObject).getWindow();
                    if (w != null) windows.put(w, Boolean.TRUE);
                }
            });
            if (IxGate.validation) IxLog.line("IX_POSITION_ABI", "anchor=dialog-ctor method=" + position.getDeclaringClass().getName()
                    + "." + position.getName() + " build=" + names.label);
        } catch (Throwable e) { IxLog.error("IX_POSITION_ABI", e); }
    }
}
