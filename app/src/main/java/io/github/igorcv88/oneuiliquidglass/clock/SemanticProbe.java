package io.github.igorcv88.oneuiliquidglass.clock;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.ArrayList;

/**
 * R20 (runs in Dressroom, beside the subject mask): Samsung's own semantic detectors on the same
 * image the mask is made from, as Samsung's IntelligentCrop runs them on a wallpaper:
 * <ul>
 *   <li>{@code com.samsung.android.media.face.SemFaceDetection}: init(), run(Bitmap, ArrayList),
 *       release(); SemFace.getRect()/getPose();</li>
 *   <li>{@code deepsky.wallpaper.crop.IntelligentCropDetector} with Dressroom's
 *       {@code object_detection_model.tflite}: getObjPredictedBitmap(Bitmap) = Pair(label, Rect),
 *       scores over Samsung's 0.39 only.</li>
 * </ul>
 * Names checked in Dressroom 301038000's classes2.dex. Only boxes, labels and timings leave this
 * process, never pixels. Each detector is optional: a failure is reported, the mask still goes.
 */
final class SemanticProbe {
    static final String FACES = "semFaces", OBJECTS = "semObjects", STATUS = "semStatus";
    private static final String FACE = "com.samsung.android.media.face.SemFaceDetection";
    private static final String DETECTOR = "com.samsung.android.app.sdk.deepsky.wallpaper.crop.IntelligentCropDetector";
    private static final String MODEL = "object_detection_model.tflite";

    static void detect(Context context, ClassLoader loader, Bitmap image, Bundle out) {
        StringBuilder status = new StringBuilder();
        long t0 = SystemClock.uptimeMillis();
        try {
            int[] faces = faces(loader, image);
            out.putIntArray(FACES, faces);
            status.append("faces=").append(faces.length / 5);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            status.append("faces=!").append(e.getClass().getSimpleName());
        }
        long t1 = SystemClock.uptimeMillis();
        try {
            int[] objects = objects(context, loader, image);
            out.putIntArray(OBJECTS, objects);
            status.append(" objects=").append(objects.length / 5);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            status.append(" objects=!").append(e.getClass().getSimpleName());
        }
        long t2 = SystemClock.uptimeMillis();
        status.append(" faceMs=").append(t1 - t0).append(" objectMs=").append(t2 - t1);
        out.putString(STATUS, status.toString());
    }

    /** (left, top, right, bottom, pose) per face, image px. */
    private static int[] faces(ClassLoader loader, Bitmap image) throws ReflectiveOperationException {
        Class<?> type = Class.forName(FACE, true, loader);
        Object detection = type.getConstructor().newInstance();
        type.getMethod("init").invoke(detection);
        try {
            ArrayList<Object> faces = new ArrayList<>();
            type.getMethod("run", Bitmap.class, ArrayList.class).invoke(detection, image, faces);
            int[] out = new int[faces.size() * 5];
            for (int i = 0; i < faces.size(); i++) {
                Object face = faces.get(i);
                Rect r = (Rect) face.getClass().getMethod("getRect").invoke(face);
                int pose = ((Number) face.getClass().getMethod("getPose").invoke(face)).intValue();
                out[i * 5] = r.left;
                out[i * 5 + 1] = r.top;
                out[i * 5 + 2] = r.right;
                out[i * 5 + 3] = r.bottom;
                out[i * 5 + 4] = pose;
            }
            return out;
        } finally {
            type.getMethod("release").invoke(detection);
        }
    }

    /** (label, left, top, right, bottom) per detection, image px. */
    private static int[] objects(Context context, ClassLoader loader, Bitmap image) throws ReflectiveOperationException {
        Class<?> type = Class.forName(DETECTOR, true, loader);
        Object detector = type.getConstructor().newInstance();
        type.getMethod("setMODEL_PATH", String.class).invoke(detector, MODEL);
        type.getMethod("setTAG", String.class).invoke(detector, "OULG_CLOCK_SEMANTIC");
        if (!Boolean.TRUE.equals(type.getMethod("createSession", Context.class).invoke(detector, context))) {
            throw new IllegalStateException("session");
        }
        Method end = type.getMethod("endSession");
        try {
            Object[] pairs = (Object[]) type.getMethod("getObjPredictedBitmap", Bitmap.class).invoke(detector, image);
            int[] out = new int[pairs.length * 5];
            for (int i = 0; i < pairs.length; i++) {
                android.util.Pair<?, ?> p = (android.util.Pair<?, ?>) pairs[i];
                Rect r = (Rect) p.second;
                out[i * 5] = ((Number) p.first).intValue();
                out[i * 5 + 1] = r.left;
                out[i * 5 + 2] = r.top;
                out[i * 5 + 3] = r.right;
                out[i * 5 + 4] = r.bottom;
            }
            return out;
        } finally {
            end.invoke(detector);
        }
    }

    /** Boxes from image px to display px: four coordinates from {@code first} in each stride. */
    static int[] toDisplay(int[] boxes, int stride, int first, float sx, float sy) {
        if (boxes == null) return new int[0];
        int[] out = boxes.clone();
        for (int i = 0; i + stride - 1 < out.length; i += stride) {
            out[i + first] = Math.round(out[i + first] * sx);
            out[i + first + 1] = Math.round(out[i + first + 1] * sy);
            out[i + first + 2] = Math.round(out[i + first + 2] * sx);
            out[i + first + 3] = Math.round(out[i + first + 3] * sy);
        }
        return out;
    }

    private SemanticProbe() {}
}
