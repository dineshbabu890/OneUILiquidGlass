package io.github.igorcv88.oneuiliquidglass.clock;

/**
 * R20: what the notifications keep clear, from native semantic detections made where the subject
 * mask is made (Dressroom: Samsung's SemFaceDetection, the deepsky object model of IntelligentCrop).
 * No RGB thresholds, no row-width profiles: R19's 8 px "head" (A3) came from reading a head out of
 * the mask's silhouette.
 *
 * <p>Per kind (display px, portrait lock screen):
 * <ul>
 *   <li>person: a face whose centre lies in the subject. Hair from the subject's top (at most half
 *       a face above the face), the chin at the face's bottom, neck and collar 0.6 face heights
 *       below it. The chest only when a part source reports exposed skin below the collar (open
 *       shirt); none is bound on S938BXXUCDZIF yet, so a closed collar is assumed.</li>
 *   <li>animal: Samsung's animal_face/animal_head box, plus 0.3 head heights of neck; an animal
 *       detected only as a body keeps its box.</li>
 *   <li>object (bicycle, car, motorcycle): its box.</li>
 *   <li>anything else (landscape, building, a mask with no class): none.</li>
 * </ul>
 * Below {@link #MIN_CONFIDENCE} the region is not used: Samsung's position.
 */
final class SubjectRegion {
    static final float MIN_CONFIDENCE = .5f;
    /** A face shorter than this fraction of the screen height is not a credible head. */
    static final float MIN_FACE = .03f;
    static final float MIN_MARGIN = .006f;
    /** Clear space below a person's collar, in face heights. */
    static final float NECK_MARGIN = .25f;
    /** Labels of deepsky's object model (CropLabels). */
    static final int PERSON = 0, BICYCLE = 2, CAR = 3, MOTORCYCLE = 4, BIRD = 15, ANIMAL_FACE = 73, ANIMAL_HEAD = 74,
            ANIMAL = 75;

    /**
     * @param faces   (left, top, right, bottom, pose) per face, display px
     * @param objects (label, left, top, right, bottom) per detection, display px
     * @param skin    bottom of exposed skin below the face from a part source, NaN when unknown
     */
    record Semantics(int[] faces, int[] objects, float skin) {}

    record Result(String kind, float confidence, NotificationPlacement.Region region, String why) {}

    static Result of(Semantics s, int[] subject, float height) {
        if (s == null || subject == null || subject.length < 4 || !(height > 0)) return none("noSemantics");
        Result person = person(s, subject, height);
        if (person != null) return person;
        Result animal = animal(s, subject, height);
        if (animal != null) return animal;
        Result object = object(s, subject, height);
        if (object != null) return object;
        return none(s.faces().length > 0 ? "faceRejected" : "noClass");
    }

    private static Result person(Semantics s, int[] subject, float height) {
        int[] f = s.faces();
        float top = Float.NaN, chin = Float.NaN, collar = Float.NaN, face = 0;
        int used = 0;
        for (int i = 0; i + 4 < f.length; i += 5) {
            float h = f[i + 3] - f[i + 1];
            float cx = (f[i] + f[i + 2]) / 2f, cy = (f[i + 1] + f[i + 3]) / 2f;
            if (!(h >= MIN_FACE * height) || !inside(cx, cy, subject)) continue;
            used++;
            float hair = Math.max(subject[1], f[i + 1] - .5f * h);
            top = Float.isNaN(top) ? hair : Math.min(top, hair);
            if (Float.isNaN(chin) || f[i + 3] > chin) {
                chin = f[i + 3];
                collar = chin + .6f * h;
            }
            face = Math.max(face, h);
        }
        if (used == 0) return null;
        // R21: a small proportional margin below the neck and collar (owner: face and neck are right).
        float margin = Math.max(MIN_MARGIN * height, NECK_MARGIN * face);
        boolean chest = !Float.isNaN(s.skin()) && s.skin() > collar;
        float bottom = (chest ? s.skin() : collar) + margin;
        float confidence = confirmedBy(s.objects(), PERSON, top, collar) ? .9f : .8f;
        return new Result("person", confidence, new NotificationPlacement.Region(top, chin, collar, bottom),
                "faces=" + used + (chest ? " chest" : " collar"));
    }

    private static Result animal(Semantics s, int[] subject, float height) {
        int[] o = s.objects();
        Result body = null;
        for (int i = 0; i + 4 < o.length; i += 5) {
            int label = o[i];
            float t = o[i + 2], b = o[i + 4], h = b - t;
            if (!(h >= MIN_FACE * height) || !overlaps(o, i, subject)) continue;
            float margin = Math.max(MIN_MARGIN * height, .1f * h);
            if (label == ANIMAL_FACE || label == ANIMAL_HEAD) {
                float collar = b + .3f * h;
                return new Result("animal", .7f, new NotificationPlacement.Region(t, b, collar, collar + margin), "head");
            }
            if (body == null && (label == ANIMAL || label == BIRD)) {
                body = new Result("animal", .6f, new NotificationPlacement.Region(t, b, b, b + margin), "body");
            }
        }
        return body;
    }

    private static Result object(Semantics s, int[] subject, float height) {
        int[] o = s.objects();
        for (int i = 0; i + 4 < o.length; i += 5) {
            int label = o[i];
            if (label != BICYCLE && label != CAR && label != MOTORCYCLE) continue;
            float t = o[i + 2], b = o[i + 4];
            if (!(b - t >= MIN_FACE * height) || !overlaps(o, i, subject)) continue;
            float margin = MIN_MARGIN * height;
            return new Result("object", .6f, new NotificationPlacement.Region(t, b, b, b + margin), "label=" + label);
        }
        return null;
    }

    private static boolean confirmedBy(int[] o, int label, float top, float bottom) {
        for (int i = 0; i + 4 < o.length; i += 5) if (o[i] == label && o[i + 2] <= bottom && o[i + 4] >= top) return true;
        return false;
    }

    private static boolean inside(float x, float y, int[] r) {
        return x >= r[0] && x <= r[2] && y >= r[1] && y <= r[3];
    }

    private static boolean overlaps(int[] o, int i, int[] r) {
        return o[i + 1] < r[2] && o[i + 3] > r[0] && o[i + 2] < r[3] && o[i + 4] > r[1];
    }

    private static Result none(String why) {
        return new Result("none", 0f, NotificationPlacement.NONE, why);
    }

    private SubjectRegion() {}
}
