package io.github.igorcv88.oneuiliquidglass.hooks;

import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Diagnostic only (WP1 2.1/2.2, HANDOFF addendum): logs once which draw-phase control points the
 * device's Compose build keeps for the outline, so the rim can follow the box's optics without a
 * recomposition. QS_BORDER_ABI lists BorderModifierNode's mutable state (brush/width/shape setters,
 * the draw cache delegate) and whether ShaderBrush can wrap a platform Shader. No behaviour change.
 */
final class QsBorderAbiProbe {
    private QsBorderAbiProbe() { }
    private static boolean logged;

    static void log(ClassLoader loader) {
        if (logged) return;
        logged = true;
        StringBuilder sb = new StringBuilder();
        node(loader, "androidx.compose.foundation.BorderModifierNode", sb);
        sb.append(" shaderBrush=").append(present(loader, "androidx.compose.ui.graphics.ShaderBrush"));
        sb.append(" shaderBrushFactory=").append(factory(loader));
        sb.append(" cacheDrawNode=").append(present(loader, "androidx.compose.ui.draw.CacheDrawModifierNodeImpl"));
        Probe.log("QS_BORDER_ABI", sb.toString());
    }

    private static void node(ClassLoader loader, String name, StringBuilder sb) {
        try {
            Class<?> c = Class.forName(name, false, loader);
            sb.append("node=present setters=[");
            for (Method m : c.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || m.getParameterCount() != 1) continue;
                if (m.getReturnType() == void.class) sb.append(m.getName()).append('(').append(m.getParameterTypes()[0].getSimpleName()).append(") ");
            }
            sb.append("] fields=[");
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers())) sb.append(f.getName()).append(':').append(f.getType().getSimpleName()).append(' ');
            }
            sb.append(']');
        } catch (ClassNotFoundException | LinkageError e) {
            sb.append("node=missing");
        }
    }

    private static boolean present(ClassLoader loader, String name) {
        try { Class.forName(name, false, loader); return true; }
        catch (ClassNotFoundException | LinkageError e) { return false; }
    }

    private static String factory(ClassLoader loader) {
        try {
            Class<?> k = Class.forName("androidx.compose.ui.graphics.BrushKt", false, loader);
            for (Method m : k.getDeclaredMethods())
                if (m.getName().startsWith("ShaderBrush") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == android.graphics.Shader.class) return "present";
            return "absent";
        } catch (ClassNotFoundException | LinkageError e) {
            return "missingClass";
        }
    }
}
