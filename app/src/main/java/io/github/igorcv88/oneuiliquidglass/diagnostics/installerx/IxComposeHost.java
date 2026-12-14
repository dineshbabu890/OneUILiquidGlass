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
        for (View v : dialogs.keySet()) if (v != null && v.isAttachedToWindow()) return v;
        return null;
    }

    static boolean installer(View root) { return dialogs.containsKey(root); }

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
        try {
            Class<?> coordinator = loader.loadClass(UI+"node.NodeCoordinator");
            Method getter = coordinator.getDeclaredMethod("getSize-YbymL2g");
            if (getter.getReturnType() == long.class) size = getter;
            invalidate = loader.loadClass(UI+"node.LayoutNode")
                    .getDeclaredMethod("invalidateLayers$androidx_compose_ui_ui");
            Field f = loader.loadClass(UI+"node.LayoutNodeDrawScope").getDeclaredField("drawNode");
            f.setAccessible(true);
            active = f;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { IxLog.error("IX_HOST_ABI",e); }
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
}
