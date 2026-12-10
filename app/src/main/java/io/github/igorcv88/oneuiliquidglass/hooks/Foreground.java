package io.github.igorcv88.oneuiliquidglass.hooks;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The text and icon tone of a card that changed material style (ShadeTone.materialFor): over light
 * glass the theme's light text turns dark, over dark glass the theme's dark text turns light.
 * Standard template text and custom text on a clear path to the notification row qualify;
 * custom text with a background of its own is left alone. Typed RemoteViews controls have their own tint leases.
 * Among those, only the theme's text tone
 * (near-neutral greys: primary, secondary, time) changes; accent text, coloured spans, app icons
 * and action colours are left alone. Each grey is mirrored (255 - value, alpha kept), so the primary/secondary hierarchy holds.
 * Applied to the inflated views, never the RemoteViews; switching back restores each view's own
 * colours. A view whose content set a new colour since is taken as it is. Main thread only.
 *
 * <p>Replaces the round-36 text halo, a shadow behind every glyph that read as a dirty double
 * outline on the device (25/10).</p>
 */
final class Foreground {
    private Foreground() {}
    /** Views whose tone this class changed: what they had, and what they were given. */
    private static final WeakHashMap<Object, Rec> swapped = new WeakHashMap<>();
    /** Read-only routing for custom RemoteViews text; signatures contain no notification text. */
    private static final WeakHashMap<Object,String> customTextLogged = new WeakHashMap<>();
    static final class Rec {
        Object saved;
        int applied;
        /** The theme's text tone when the view was swapped (what a colour set later is compared with). */
        boolean lightText;
        boolean custom;
        Rec(Object saved) { this.saved = saved; }
    }
    /** Whether a child row draws its own glass (and so its own tone); set by HeadsUpHooks. */
    static java.util.function.Predicate<View> ownsTone = v -> true;
    static java.util.function.Predicate<View> ownsLiveCardTone = v -> false;
    static java.util.function.BiPredicate<View, View> ownsLiveCardFill = (root, fill) -> false;
    /** Set while this class changes colours itself: its own calls pass the interception untouched. */
    static boolean applying;
    /** Colour sets on swapped views redirected since the last read (interceptions()). */
    private static int intercepted;
    static int interceptions() { int n = intercepted; intercepted = 0; return n; }
    /** Whether any view carries a swapped tone (the hooks' fast path). */
    static boolean tracking() {
        return !swapped.isEmpty() || !restoring.isEmpty() || UberRemoteViewsTone.tracking() || NotificationProgressTone.tracking();
    }
    /**
     * TextView.setTextColor / ImageView.setImageTintList on a view this class swapped, from SystemUI
     * (a rebind, a heads-up-to-shade transformation, an animated group title). Without this the
     * module repaired the colour in the next pre-draw and SystemUI set its own again in the next
     * frame: one view of a group row was "repaired" every 16 ms (device log, 25/10), and whichever
     * write came last was on screen. Now a colour of the theme's tone is taken as the new original
     * and the mirrored one is set instead, in the same call; any other colour (an accent) releases
     * the view. Returns the colour to set instead, or null to let the call through.
     */
    static Integer redirect(Object key, int color, Map<Object, Rec> swapped, java.util.function.IntFunction<Object> saver) {
        Rec r = swapped.get(key);
        if (r == null && swapped == Foreground.swapped) {
            Rec leaving = restoring.get(key);
            if (leaving == null) return null;
            if (!themeTone(color, leaving.lightText) || (leaving.custom && key instanceof TextView
                    && !textEligible((View) key))) {
                restoring.remove(key);
                InkAnimator.cancel(key);
                if (key instanceof TextView) reshadow((TextView) key);
                return null;
            }
            leaving.saved = saver.apply(color);
            return InkAnimator.rebind(key, color);
        }
        if (r == null) return null;
        // A RemoteViews reapply may add a private background before writing the text colour.
        if (r.custom && key instanceof TextView && !textEligible((View) key)) {
            swapped.remove(key);
            InkAnimator.cancel(key);
            reshadow((TextView) key);
            return null;
        }
        if (color == r.applied) return InkAnimator.rebind(key, color);
        if (!themeTone(color, r.lightText)) { InkAnimator.cancel(key); swapped.remove(key); if (key instanceof TextView) reshadow((TextView) key); return null; }
        r.saved = saver.apply(color);
        r.applied = mirror(color);
        intercepted++;
        Integer intermediate = InkAnimator.rebind(key, r.applied);
        return intermediate == null ? r.applied : intermediate;
    }
    static Integer interceptColor(TextView t, int color) {
        return redirect(t, color, swapped, ColorStateList::valueOf);
    }
    /** A list set on a swapped view: its default colour decides; the original list is what gets restored. */
    static ColorStateList interceptList(View v, ColorStateList list) {
        if (list == null) return null;
        if (list.isStateful() && v instanceof TextView
                && (swapped.containsKey(v) || restoring.containsKey(v))
                && !standard(v, false) && !UberRemoteViewsTone.vehicleText(v)) {
            swapped.remove(v);
            restoring.remove(v);
            InkAnimator.cancel(v);
            reshadow((TextView) v);
            return null;
        }
        Integer c = redirect(v, list.getDefaultColor(), swapped, x -> list);
        return c == null ? null : ColorStateList.valueOf(c);
    }
    /** One view's tone; a seam so the bookkeeping runs without Android in tests. */
    interface Ink {
        Object key();
        /** The colour drawn now (text colour, or the default colour of an icon tint). */
        int color();
        void set(int color);
        Object save();
        void restore(Object saved);
        /** The colour {@code saved} shows in the view's current state (the end of an animated restore). */
        default int colorOf(Object saved) { return color(); }
    }
    private static final class Text implements Ink {
        final TextView t;
        Text(TextView t) { this.t = t; }
        @Override public Object key() { return t; }
        @Override public int color() { return t.getCurrentTextColor(); }
        @Override public void set(int color) { t.setTextColor(color); unshadow(t); }
        @Override public Object save() { return t.getTextColors(); }
        @Override public void restore(Object saved) { if (saved instanceof ColorStateList) t.setTextColor((ColorStateList) saved); reshadow(t); }
        @Override public int colorOf(Object saved) {
            return saved instanceof ColorStateList ? ((ColorStateList) saved).getColorForState(t.getDrawableState(), ((ColorStateList) saved).getDefaultColor()) : color();
        }
    }
    /**
     * A notification icon given the swapped tone. Either its own drawable carries our filter
     * ({@code original} null; {@code saved} is the filter it had), or a monochrome layer replaced it
     * ({@code original} is the drawable to put back). The disc behind it is hidden ({@code bg},
     * {@code bgAlpha}).
     */
    private static final class Glyph {
        final android.graphics.drawable.Drawable shown, original;
        final android.graphics.ColorFilter saved;
        android.graphics.ColorFilter applied;
        final int nativeColor;
        int color;
        boolean restoring;
        final android.graphics.drawable.Drawable bg;
        final int bgAlpha;
        Glyph(android.graphics.drawable.Drawable shown, android.graphics.drawable.Drawable original, android.graphics.ColorFilter saved,
              int nativeColor, android.graphics.drawable.Drawable bg, int bgAlpha) {
            this.shown = shown; this.original = original; this.saved = saved; this.nativeColor = nativeColor; this.bg = bg; this.bgAlpha = bgAlpha;
        }
        /** Whether the view still shows what this record applied. */
        boolean current(ImageView v) {
            android.graphics.drawable.Drawable d = v.getDrawable();
            return d == shown && d.getColorFilter() == applied;
        }
    }
    private static final WeakHashMap<ImageView, Glyph> glyphs = new WeakHashMap<>();
    /**
     * Whether {@code v} is a notification template's app or small icon, debug.oulg.icontone on: the
     * framework's android:icon, or a framework/SystemUI icon view (CachingIconView,
     * NotificationRowIconView) that is not a large icon. A conversation's app badge sits in the
     * corner of the sender's avatar and stayed white on light glass (WhatsApp, device screenshot
     * 26/10): it is an icon view of its own, which the id test alone may miss.
     */
    static boolean smallIcon(View v) {
        int id = v.getId();
        if (id == View.NO_ID || (id >>> 24) == 0 || !io.github.igorcv88.oneuiliquidglass.glass.Tuning.get().iconTone) return false;
        try {
            android.content.res.Resources r = v.getResources();
            String pkg = r.getResourcePackageName(id), entry = r.getResourceEntryName(id);
            if (smallIconId(pkg, entry)) return true;
            String cls = v.getClass().getSimpleName();
            return iconView(cls) && ("android".equals(pkg) || (pkg != null && pkg.equals(host))) && !largeIconId(entry);
        } catch (RuntimeException e) { return false; }
    }
    /** The icon *source* selector has its own setting and must not depend on iconTone or host,
     * which are only populated during a separate foreground-colour traversal. */
    static boolean notificationIconCandidate(View v, String rowPackage) {
        if (!(v instanceof ImageView)) return false;
        int id = v.getId();
        if (id == View.NO_ID || (id >>> 24) == 0) return false;
        try {
            android.content.res.Resources r = v.getResources();
            return notificationIconCandidateId(r.getResourcePackageName(id), r.getResourceEntryName(id),
                    v.getClass().getSimpleName(), rowPackage);
        } catch (RuntimeException ignored) { return false; }
    }
    static boolean notificationIconCandidateId(String resourcePkg, String name, String className,
                                               String rowPackage) {
        boolean owned = "android".equals(resourcePkg) || "com.android.systemui".equals(resourcePkg)
                || resourcePkg != null && resourcePkg.equals(rowPackage);
        if (!owned || largeIconId(name)) return false;
        return smallIconId(resourcePkg, name) || iconView(className)
                || "icon".equals(name) || "small_icon".equals(name)
                || "app_icon".equals(name) || "notification_icon".equals(name);
    }
    static boolean smallIconId(String pkg, String entry) { return "android".equals(pkg) && "icon".equals(entry); }
    /** The template classes that show an app or small icon. */
    static boolean iconView(String simpleName) {
        return "CachingIconView".equals(simpleName) || "NotificationRowIconView".equals(simpleName);
    }
    /** Ids of the views that show a notification's own picture (large icon, avatar), never its app icon. */
    static boolean largeIconId(String entry) {
        if (entry == null) return true;
        String e = entry.toLowerCase(java.util.Locale.ROOT);
        if (e.contains("badge")) return e.endsWith("_bg") || e.contains("ring");
        return e.contains("right_icon") || e.contains("left_icon") || e.contains("large") || e.contains("avatar") || e.contains("picture")
                || e.equals("conversation_icon") || e.contains("profile");
    }
    /**
     * The glyph colour the template gave a monochrome small icon: its tint list, or CachingIconView's
     * original icon colour (the template tints the drawable with a colour filter); null otherwise.
     */
    private static Integer glyphColor(ImageView v, Glyph g) {
        ColorStateList tint = v.getImageTintList();
        if (tint != null) return tint.getDefaultColor();
        android.graphics.drawable.Drawable d = v.getDrawable();
        android.graphics.ColorFilter f = d == null ? null : d.getColorFilter();
        // The template's colour counts only while the drawable carries its filter (or did, before ours):
        // an app icon shown instead of the small icon keeps the notification's colour as its original
        // colour without being tinted, and that accent (WhatsApp's green) released the icon unsampled.
        boolean ours = g != null && f != null && f == g.applied;
        if (untinted(f != null, ours, g != null && g.saved != null)) return null;
        try {
            java.lang.reflect.Method m = Reflect.method(v.getClass(), "getOriginalIconColor");
            if (m == null) return null;
            Object c = m.invoke(v);
            // Notification.COLOR_INVALID (1): no colour, the app's own icon is shown.
            return c instanceof Integer && (Integer) c != 1 ? (Integer) c : null;
        } catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }
    /** Whether a drawable without a tint list shows no template colour: no filter, or only ours over none. */
    static boolean untinted(boolean filtered, boolean ours, boolean hadFilter) {
        return !filtered || (ours && !hadFilter);
    }
    /** lightGlyph() per drawable: its colour, or 0 when it is not a one-colour glyph. */
    private static final WeakHashMap<android.graphics.drawable.Drawable, Integer> sampled = new WeakHashMap<>();
    private static final int SAMPLE = 24;
    /**
     * The colour of an app icon drawn as one neutral colour on transparency (an icon pack's white
     * glyph without a background), or null: such an icon is the app's own icon, not a tinted small
     * icon, so the template gives it no glyph colour (device: Termux, ChatGPT, Gmail with an Icon
     * Pack Studio pack stayed white on light glass, 26/10). Full-colour icons fail the test.
     */
    static Integer lightGlyph(android.graphics.drawable.Drawable d) {
        Integer known = sampled.get(d);
        if (known != null) return known == 0 ? null : known;
        int found = 0;
        try {
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(SAMPLE, SAMPLE, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Rect bounds = d.copyBounds();
            d.setBounds(0, 0, SAMPLE, SAMPLE);
            d.draw(new android.graphics.Canvas(b));
            d.setBounds(bounds);
            int[] px = new int[SAMPLE * SAMPLE];
            b.getPixels(px, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE);
            b.recycle();
            found = oneColourGlyph(px);
        } catch (RuntimeException e) { found = 0; }
        sampled.put(d, found);
        return found == 0 ? null : found;
    }
    /**
     * The mean colour of a glyph image (ARGB pixels), or 0 unless it is one neutral colour on
     * transparency: at least 15 % of it transparent, 3-85 % covered, and nine covered pixels in ten
     * within 40 of grey and of the mean's lightness.
     */
    static int oneColourGlyph(int[] px) {
        int covered = 0, clear = 0;
        long r = 0, g = 0, b = 0;
        for (int c : px) {
            int a = c >>> 24;
            if (a < 26) { clear++; continue; }
            if (a < 128) continue;
            covered++; r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255;
        }
        int n = px.length;
        if (covered < n * 3 / 100 || covered > n * 85 / 100 || clear < n * 15 / 100) return 0;
        int mr = (int) (r / covered), mg = (int) (g / covered), mb = (int) (b / covered);
        int ml = (mr * 2126 + mg * 7152 + mb * 722) / 10000, odd = 0;
        for (int c : px) {
            if ((c >>> 24) < 128) continue;
            int cr = (c >> 16) & 255, cg = (c >> 8) & 255, cb = c & 255;
            int max = Math.max(cr, Math.max(cg, cb)), min = Math.min(cr, Math.min(cg, cb));
            int l = (cr * 2126 + cg * 7152 + cb * 722) / 10000;
            if (max - min > 40 || Math.abs(l - ml) > 40) odd++;
        }
        if (odd * 10 > covered) return 0;
        return 0xff000000 | mr << 16 | mg << 8 | mb;
    }
    /**
     * A notification icon drawn in the theme's text tone follows the text's swapped tone: over light
     * glass in the dark theme, light glyphs read as nearly invisible (device screenshots, 26/10).
     * <ul>
     * <li>a monochrome small icon (tinted by the template) takes the mirrored colour as a filter;</li>
     * <li>an app icon with a monochrome layer (AdaptiveIconDrawable#getMonochrome) is replaced by
     * that layer in the swapped tone;</li>
     * <li>an app icon drawn as one light colour on transparency (an icon pack's glyph) is filtered
     * like a small icon.</li>
     * </ul>
     * The light disc behind the icon is hidden while it is swapped. Restore puts back the filter,
     * the drawable and the disc; a new drawable (a rebind) is taken by the next walk. Full-colour
     * app icons and avatars are left as they are.
     */
    static boolean glyph(ImageView v, boolean swap, boolean lightText) {
        return glyph(v, swap, lightText, false);
    }

    private static boolean glyph(ImageView v, boolean swap, boolean lightText, boolean animate) {
        Glyph g = glyphs.get(v);
        if (!swap) {
            if (g == null) return false;
            if (animate && g.current(v)) {
                if (g.restoring) return false;
                g.restoring = true;
                Glyph leaving = g;
                Runnable finish = () -> finishGlyph(v, leaving);
                InkAnimator.run(v, glyphTarget(v, g), g.nativeColor, true, finish, finish, timeline, false);
            } else finishGlyph(v, g);
            return true;
        }
        android.graphics.drawable.Drawable d = v.getDrawable();
        Integer c = d == null ? null : glyphColor(v, g);
        if (g != null && g.current(v)) {
            if (c != null && !themeTone(c, lightText)) { finishGlyph(v, g); return true; }
            if (!g.restoring) return false;
            g.restoring = false;
            InkAnimator.run(v, glyphTarget(v, g), mirror(g.nativeColor), animate, null, null, timeline, false);
            return true;
        }
        if (g != null) finishGlyph(v, g);
        android.graphics.drawable.Drawable mono = null;
        if (d != null && c == null) {
            if (d instanceof android.graphics.drawable.AdaptiveIconDrawable)
                mono = ((android.graphics.drawable.AdaptiveIconDrawable) d).getMonochrome();
            if (mono == null) c = lightGlyph(d);
        }
        if (mono == null && (c == null || !themeTone(c, lightText))) return false;
        int nativeColor = mono != null ? (lightText ? 0xffffffff : 0xff000000) : c;
        android.graphics.drawable.Drawable bg = v.getBackground();
        int bgAlpha = bg == null ? 255 : bg.getAlpha();
        Glyph next;
        if (mono != null) {
            android.graphics.drawable.Drawable.ConstantState cs = mono.getConstantState();
            android.graphics.drawable.Drawable m = (cs != null ? cs.newDrawable(v.getResources()) : mono).mutate();
            v.setImageDrawable(m);
            next = new Glyph(m, d, null, nativeColor, bg, bgAlpha);
        } else {
            d = d.mutate();
            next = new Glyph(d, null, d.getColorFilter(), nativeColor, bg, bgAlpha);
        }
        if (bg != null) bg.mutate().setAlpha(0);
        glyphs.put(v, next);
        InkAnimator.Target target = glyphTarget(v, next);
        target.show(nativeColor);
        InkAnimator.run(v, target, mirror(nativeColor), animate, null, null, timeline, true);
        return true;
    }

    private static InkAnimator.Target glyphTarget(ImageView view, Glyph glyph) {
        return new InkAnimator.Target() {
            @Override public int shown() { return glyph.current(view) ? glyph.color : ~glyph.color; }
            @Override public void show(int color) {
                if (glyph.applied != null && glyph.color == color && glyph.current(view)) return;
                glyph.color = color;
                glyph.applied = new android.graphics.PorterDuffColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
                glyph.shown.setColorFilter(glyph.applied);
                view.invalidate();
            }
        };
    }

    private static void finishGlyph(ImageView view, Glyph glyph) {
        if (glyphs.get(view) != glyph) return;
        Rec leaving = restoring.remove(view);
        boolean moving = InkAnimator.ownsShown(view);
        InkAnimator.cancel(view);
        if (leaving != null && moving) new Icon(view).restore(leaving.saved);
        glyphs.remove(view);
        restore(view, glyph);
    }
    private static void restore(ImageView v, Glyph g) {
        if (g.current(v)) {
            if (g.original != null) v.setImageDrawable(g.original);
            else g.shown.setColorFilter(g.saved);
        }
        if (g.bg != null && v.getBackground() == g.bg && g.bg.getAlpha() == 0) g.bg.setAlpha(g.bgAlpha);
    }
    /** Shadows taken off swapped text: radius, dx, dy and colour, given back with the text's colour. */
    private static final WeakHashMap<TextView, float[]> shadows = new WeakHashMap<>();
    /**
     * A label drawn with a dark shadow for white text (a group's name over the shade) kept that
     * shadow once its text turned dark: a dark halo behind dark letters, which read as blurred
     * (device screenshot, 26/10). The shadow is taken off while the text carries the swapped tone.
     */
    static void unshadow(TextView t) {
        if (t.getShadowRadius() <= 0f || Color.alpha(t.getShadowColor()) == 0) return;
        // A shadow SystemUI set again (a rebind) is taken off too; the first one is what comes back.
        if (!shadows.containsKey(t)) shadows.put(t, new float[] { t.getShadowRadius(), t.getShadowDx(), t.getShadowDy(), Float.intBitsToFloat(t.getShadowColor()) });
        t.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT);
    }
    /** The shadow follows the swap: off while the view carries the swapped tone, back otherwise. */
    private static void shadowFor(TextView t, boolean swap) {
        if (swap && swapped.containsKey(t)) unshadow(t); else if (!swapped.containsKey(t)) reshadow(t);
    }
    static void reshadow(TextView t) {
        float[] s = shadows.remove(t);
        if (s != null) t.setShadowLayer(s[0], s[1], s[2], Float.floatToRawIntBits(s[3]));
    }
    private static final class Chevron {
        ColorStateList tint;
        android.graphics.PorterDuff.Mode mode;
        android.graphics.ColorFilter imageFilter, drawableFilter, appliedFilter;
        java.lang.ref.WeakReference<android.graphics.drawable.Drawable> drawable;
        int color;
        boolean lightText;
        Chevron(ImageView v) { remember(v); }
        void remember(ImageView v) {
            tint=v.getImageTintList(); mode=v.getImageTintMode(); imageFilter=v.getColorFilter();
            android.graphics.drawable.Drawable d=v.getDrawable();
            drawable=new java.lang.ref.WeakReference<>(d);drawableFilter=d==null?null:d.getColorFilter();
        }
        boolean current(ImageView v) {
            android.graphics.drawable.Drawable d=v.getDrawable();
            return d==drawable.get() && d!=null && d.getColorFilter()==appliedFilter
                    && v.getColorFilter()==appliedFilter && v.getImageTintList()!=null
                    && v.getImageTintList().getDefaultColor()==color;
        }
        void restore(ImageView v) {
            android.graphics.drawable.Drawable d=v.getDrawable();
            boolean owns=d!=null&&d.getColorFilter()==appliedFilter;
            ColorStateList now=v.getImageTintList();
            if(now!=null&&now.getDefaultColor()==color){v.setImageTintList(tint);v.setImageTintMode(mode);}
            if(v.getColorFilter()==appliedFilter)v.setColorFilter(imageFilter);
            if(owns)d.setColorFilter(drawableFilter);
        }
    }
    private static final WeakHashMap<ImageView,Chevron> chevrons=new WeakHashMap<>();
    /** Chevrons moving back to their own colour (the record to restore when the transition ends). */
    private static final WeakHashMap<ImageView,Chevron> restoringChevrons=new WeakHashMap<>();
    static boolean trackingChevrons() { return !chevrons.isEmpty() || !restoringChevrons.isEmpty(); }
    static void beforeChevronDrawable(ImageView view,android.graphics.drawable.Drawable incoming) {
        Chevron r=chevrons.get(view);
        if(r==null)r=restoringChevrons.get(view);
        if(r==null||incoming==null)return;
        android.graphics.drawable.Drawable previous=r.drawable.get();
        if(previous!=null&&previous!=incoming&&previous.getColorFilter()==r.appliedFilter)
            previous.setColorFilter(r.drawableFilter);
        // Save the incoming drawable before ImageView copies our current filter onto it.
        r.drawable=new java.lang.ref.WeakReference<>(incoming);
        if(incoming.getColorFilter()!=r.appliedFilter)r.drawableFilter=incoming.getColorFilter();
    }
    private static int chevronLogs;
    private static boolean chevronId(View v) {
        try {
            String pkg=v.getResources().getResourcePackageName(v.getId());
            String id=v.getResources().getResourceEntryName(v.getId());
            if("android".equals(pkg)&&"expand_button_icon".equals(id))return true;
        }catch(RuntimeException ignored){}
        // Samsung may supply a different child resource id. Verify ownership by the framework
        // expand control's actual icon field, never by fuzzy id/name matching or arbitrary images.
        android.view.ViewParent parent=v.getParent();
        if(!(parent instanceof View))return false;
        for(Class<?> c=parent.getClass();c!=null;c=c.getSuperclass()){
            if(!c.getName().equals("com.android.internal.widget.NotificationExpandButton"))continue;
            try{return Reflect.read(parent,"mIconView")==v;}
            catch(RuntimeException ignored){return false;}
        }
        return false;
    }
    static Integer filterColor(android.graphics.ColorFilter f) {
        if(f instanceof android.graphics.PorterDuffColorFilter) {
            try { Object color=Reflect.call(f,"getColor");return color instanceof Integer?(Integer)color:null; }
            catch(ReflectiveOperationException|RuntimeException e){return null;}
        }
        if(f instanceof android.graphics.BlendModeColorFilter)return ((android.graphics.BlendModeColorFilter)f).getColor();
        return null;
    }
    private static boolean chevron(ImageView v,boolean swap,boolean lightText) {
        Chevron r=chevrons.get(v);
        if(!swap){
            if(r==null){
                if (!animating) {
                    Chevron leaving = restoringChevrons.remove(v);
                    if (leaving != null) { InkAnimator.cancel(v); leaving.restore(v); return true; }
                }
                return false;
            }
            chevrons.remove(v);
            Integer back=animating&&r.current(v)?nativeChevron(v,r):null;
            if(back==null){InkAnimator.cancel(v);r.restore(v);return true;}
            Chevron record=r;
            restoringChevrons.put(v,r);
            Runnable restore=()->{
                restoringChevrons.remove(v);
                boolean before=applying;applying=true;
                try{record.restore(v);}finally{applying=before;}
            };
            // Done or overridden by SystemUI: either way only what is still ours is put back.
            InkAnimator.run(v,chevronTarget(v,r),back,true,restore,restore,timeline,false);
            return true;
        }
        Chevron leaving=restoringChevrons.remove(v);
        if(leaving!=null){
            if(leaving.current(v)){
                Integer from = nativeChevron(v, leaving);
                int nativeColor = from == null ? (lightText ? 0xffffffff : 0xff1d1d1d) : from;
                chevrons.put(v, leaving);
                InkAnimator.run(v, chevronTarget(v, leaving), mirror(nativeColor), animating, null, null,
                        timeline, false);
                return true;
            }
            InkAnimator.cancel(v);
            leaving.restore(v);
            r=null;
        }
        if(r!=null&&r.current(v)&&r.lightText==lightText)return false;
        if(v.getDrawable()==null)return false;
        boolean fresh=r==null;
        Integer shownBefore=r!=null&&r.current(v)?Integer.valueOf(r.color):null;
        if(r==null){r=new Chevron(v);chevrons.put(v,r);}
        else {
            ColorStateList tint=v.getImageTintList();
            if(tint==null||tint.getDefaultColor()!=r.color)r.tint=tint;
            if(v.getColorFilter()!=r.appliedFilter)r.imageFilter=v.getColorFilter();
            if(v.getImageTintMode()!=android.graphics.PorterDuff.Mode.SRC_IN)r.mode=v.getImageTintMode();
            android.graphics.drawable.Drawable d=v.getDrawable();
            if(d.getColorFilter()!=r.appliedFilter)r.drawableFilter=d.getColorFilter();
            r.drawable=new java.lang.ref.WeakReference<>(d);
        }
        r.lightText=lightText;
        Integer nativeColor=nativeChevron(v,r);
        if(nativeColor==null&&effective(r)!=null){chevrons.remove(v);r.restore(v);return false;}
        int c=nativeColor==null?(lightText?0xffffffff:0xff1d1d1d):nativeColor;
        if(!themeTone(c,lightText)){chevrons.remove(v);r.restore(v);return false;}
        int mapped=mirror(c);
        if(animating&&v.isShown()){
            // From the colour on screen: the native one on a first swap, the current one otherwise.
            paintChevron(v,r,shownBefore!=null?shownBefore:c);
            InkAnimator.run(v,chevronTarget(v,r),mapped,true,null,null,timeline,shownBefore==null);
        }else{InkAnimator.cancel(v);paintChevron(v,r,mapped);}
        if(chevronLogs++<8||io.github.igorcv88.oneuiliquidglass.diagnostics.Probe.trace)io.github.igorcv88.oneuiliquidglass.diagnostics.Probe.log("CHEVRON_TONE",
                "view="+Integer.toHexString(System.identityHashCode(v))+" drawable="+Integer.toHexString(System.identityHashCode(v.getDrawable()))
                +" tint="+(r.tint!=null)+" filter="+(r.drawableFilter!=null)+" alpha="+v.getImageAlpha()
                +" target="+Integer.toHexString(mapped)+" first="+fresh+" animated="+(animating&&v.isShown()));
        return true;
    }
    /** The filter ImageView.applyColorMod uses: an explicit ImageView filter wins over the drawable's. */
    private static android.graphics.ColorFilter effective(Chevron r){return r.imageFilter!=null?r.imageFilter:r.drawableFilter;}
    /** The chevron's own colour (from the filter that renders it, else its tint), or null if unreadable. */
    private static Integer nativeChevron(ImageView v,Chevron r){
        android.graphics.ColorFilter effective=effective(r);
        Integer nativeColor=filterColor(effective);
        if(effective!=null)return nativeColor;
        return r.tint!=null?r.tint.getColorForState(v.getDrawableState(),r.tint.getDefaultColor()):null;
    }
    /** Shows {@code color} on every path that can colour the chevron: tint, view filter and drawable filter. */
    private static void paintChevron(ImageView v,Chevron r,int color){
        if(r.appliedFilter==null||r.color!=color)
            r.appliedFilter=new android.graphics.PorterDuffColorFilter(color,android.graphics.PorterDuff.Mode.SRC_IN);
        r.color=color;
        boolean before=applying;applying=true;
        try{
            v.setImageTintList(ColorStateList.valueOf(color));
            v.setImageTintMode(android.graphics.PorterDuff.Mode.SRC_IN);
            v.setColorFilter(r.appliedFilter);
            android.graphics.drawable.Drawable d=v.getDrawable();
            if(d!=null){d=d.mutate();r.drawable=new java.lang.ref.WeakReference<>(d);d.setColorFilter(r.appliedFilter);}
        }finally{applying=before;}
    }
    /** A chevron as an animator target; anything else replacing its colour ends the transition. */
    private static InkAnimator.Target chevronTarget(ImageView v,Chevron r){
        return new InkAnimator.Target(){
            @Override public int shown(){return r.current(v)?r.color:~r.color;}
            @Override public void show(int color){paintChevron(v,r,color);}
        };
    }

    /** Only icons tinted through imageTintList: the expand chevron and similar glyphs, never app icons. */
    private static final class Icon implements Ink {
        final ImageView i;
        Icon(ImageView i) { this.i = i; }
        @Override public Object key() { return i; }
        @Override public int color() { ColorStateList tint = i.getImageTintList(); return tint == null ? 0 : tint.getDefaultColor(); }
        @Override public void set(int color) { i.setImageTintList(ColorStateList.valueOf(color)); }
        @Override public Object save() { return i.getImageTintList(); }
        @Override public void restore(Object saved) { i.setImageTintList((ColorStateList) saved); }
        @Override public int colorOf(Object saved) {
            return saved instanceof ColorStateList ? ((ColorStateList) saved).getColorForState(i.getDrawableState(), ((ColorStateList) saved).getDefaultColor()) : color();
        }
    }

    /**
     * swap false restores every view under {@code root}. Returns the views changed. {@code tracked},
     * when given, is refilled with the views that carry the swapped tone after the walk, for
     * {@link #drift}.
     */
    static int apply(View root, boolean swap, boolean lightText, java.util.List<View> tracked) {
        return apply(root, swap, lightText, tracked, false);
    }
    /**
     * {@code animate}: the tone changes on a card the user is looking at (a backdrop change while
     * it is shown), so text, tints and chevrons move to their new colour over a short transition
     * (InkAnimator) instead of jumping.
     */
    static int apply(View root, boolean swap, boolean lightText, java.util.List<View> tracked, boolean animate) {
        return apply(root, swap, lightText, tracked, animate, null);
    }

    static int apply(View root, boolean swap, boolean lightText, java.util.List<View> tracked,
                     boolean animate, InkAnimator.Timeline transition) {
        return apply(root, swap, lightText, tracked, animate, transition, null);
    }

    static int apply(View root, boolean swap, boolean lightText, java.util.List<View> tracked,
                     boolean animate, InkAnimator.Timeline transition, View leasedIcon) {
        return apply(root, swap, lightText, tracked, animate, transition, leasedIcon, Float.NaN, false);
    }
    /**
     * R5d: {@code ownFill}: the walk of a surface whose text views may draw their own solid fill (the
     * unlocked shade's footer actions under the shelf's walk). Such a view takes the ink of its own fill
     * over {@code back} (the scene's sRGB luma, NaN unknown), SurfaceInk.onFill, instead of the scene's
     * swap; a view without a fill that owns its body keeps the scene's decision. Off for every other walk.
     */
    static int apply(View root, boolean swap, boolean lightText, java.util.List<View> tracked,
                     boolean animate, InkAnimator.Timeline transition, View leasedIcon, float back, boolean ownFill) {
        return apply(root, swap, lightText, tracked, animate, transition, leasedIcon, back, ownFill, null);
    }
    /**
     * R5h: {@code area}: the body under a text view of an own-fill walk, {low, high} sRGB luma of the
     * shade's glass there (null unknown), for a label whose fill is transparent or not its own.
     */
    static int apply(View root, boolean swap, boolean lightText, java.util.List<View> tracked,
                     boolean animate, InkAnimator.Timeline transition, View leasedIcon, float back, boolean ownFill,
                     java.util.function.Function<View, float[]> area) {
        if (tracked != null) tracked.clear();
        if (root == null) return 0;
        host = root.getContext().getPackageName();
        boolean before = animating;
        InkAnimator.Timeline previous = timeline;
        View previousIcon = excludedIcon;
        boolean previousOwn = ownFillWalk;
        float previousBack = ownFillBack;
        java.util.function.Function<View, float[]> previousArea = ownFillArea;
        View previousRoot = ownFillRoot;
        applying = true; animating = animate; timeline = transition; excludedIcon = leasedIcon;
        ownFillWalk = ownFill; ownFillBack = back; ownFillArea = area; ownFillRoot = root;
        try { return walk(root, swap, lightText, tracked); }
        finally {
            applying = false; animating = before; timeline = previous; excludedIcon = previousIcon;
            ownFillWalk = previousOwn; ownFillBack = previousBack; ownFillArea = previousArea; ownFillRoot = previousRoot;
        }
    }
    private static boolean ownFillWalk;
    private static float ownFillBack = Float.NaN;
    private static java.util.function.Function<View, float[]> ownFillArea;
    private static View ownFillRoot;
    /** R5h: ancestors searched for the layer that draws a label's pill (device R5g: the label had none of its own). */
    static final int FILL_ANCESTORS = 3;
    /**
     * R5h: the background that draws under {@code v}: its own, or the nearest ancestor's (within
     * FILL_ANCESTORS, below the walk's root) whose bounds contain it. {@code depth} gets 0 for its own,
     * n for the n-th ancestor, -1 for none.
     */
    static android.graphics.drawable.Drawable fillLayer(View v, View root, int[] depth) {
        depth[0] = -1;
        if (v.getBackground() != null) { depth[0] = 0; return v.getBackground(); }
        View child = v;
        android.view.ViewParent p = v.getParent();
        for (int i = 1; i <= FILL_ANCESTORS && p instanceof View && p != root; i++, p = p.getParent()) {
            View a = (View) p;
            android.graphics.drawable.Drawable bg = a.getBackground();
            if (bg != null && containsChild(a, v)) { depth[0] = i; return bg; }
            child = a;
        }
        return null;
    }
    private static boolean containsChild(View ancestor, View v) {
        int[] a = new int[2], c = new int[2];
        ancestor.getLocationOnScreen(a);
        v.getLocationOnScreen(c);
        return c[0] >= a[0] && c[1] >= a[1] && c[0] + v.getWidth() <= a[0] + ancestor.getWidth()
                && c[1] + v.getHeight() <= a[1] + ancestor.getHeight();
    }
    /** A view's own fill as last read, keyed by its background and size (read again only when either changes). */
    private static final WeakHashMap<View, long[]> fills = new WeakHashMap<>();
    private static final WeakHashMap<View, io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision> fillInk = new WeakHashMap<>();
    private static int fillLogs;
    /** The swap a text view takes in an own-fill walk: its fill's ink, or the scene's when it has none. */
    static boolean ownFillSwap(View v, boolean sceneSwap, boolean lightText) {
        int[] depth = new int[1];
        android.graphics.drawable.Drawable bg = fillLayer(v, ownFillRoot, depth);
        int fill = 0;
        if (bg != null) {
            View owner = v;
            for (int i = 0; i < depth[0]; i++) owner = (View) owner.getParent();
            long key = ((long) System.identityHashCode(bg) << 32) ^ ((long) owner.getWidth() << 16) ^ owner.getHeight()
                    ^ ((long) java.util.Arrays.hashCode(bg.getState()) << 8) ^ depth[0];
            long[] cached = fills.get(v);
            if (cached != null && cached[0] == key) fill = (int) cached[1];
            else {
                fill = DrawnColour.centre(bg);
                fills.put(v, new long[] {key, fill});
            }
        }
        io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision previous = fillInk.get(v);
        io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision held =
                previous == io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision.SCENE ? null : previous;
        // R5h: the label's body there (shade glass under it), for the fill's back and for a label without one.
        float[] area = ownFillArea == null ? null : ownFillArea.apply(v);
        float back = area != null ? .5f * (area[0] + area[1]) : ownFillBack;
        io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision d =
                io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.onFill(fill, back, held);
        String route = bg == null ? "none" : depth[0] == 0 ? "self" : "parent" + depth[0];
        if (d == io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.Decision.SCENE && area != null) {
            // No fill of its own (none drawn, or under OWNED): the label sits on the shade's glass there.
            d = io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.onAreas(new float[] {area[0]}, new float[] {area[1]}, held);
            route += ":area";
        }
        if (d != previous) {
            fillInk.put(v, d);
            if (fillLogs++ < 24 || io.github.igorcv88.oneuiliquidglass.diagnostics.Probe.trace)
                io.github.igorcv88.oneuiliquidglass.diagnostics.Probe.log("OWN_FILL_INK", describe(v) + " fill=" + Integer.toHexString(fill)
                        + " layer=" + route + " back=" + back
                        + " area=" + (area == null ? "none" : String.format(java.util.Locale.ROOT, "%.3f/%.3f", area[0], area[1]))
                        + " decision=" + d + " from=" + previous + " sceneSwap=" + sceneSwap);
        }
        return io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.swap(d, lightText, sceneSwap);
    }
    /** Set by apply(..., animate): the views changed by this walk transition instead of jumping. */
    private static boolean animating;
    private static InkAnimator.Timeline timeline;
    private static View excludedIcon;
    /** Views moving back to their own colours: what they get when the transition ends. */
    private static final WeakHashMap<Object, Rec> restoring = new WeakHashMap<>();
    /** One Ink as an animator target; its writes pass the colour interception as this class's own. */
    private static InkAnimator.Target target(Ink ink) {
        return new InkAnimator.Target() {
            @Override public int shown() { return ink.color(); }
            @Override public void show(int color) {
                boolean before = applying; applying = true;
                try { ink.set(color); } finally { applying = before; }
            }
        };
    }
    /** The view the last drift() found, for TEXT_TONE_DRIFT (class and id name only). */
    static View lastDrift;
    /** Class, id name and parent class of a view, never its text. */
    static String describe(View v) {
        if (v == null) return "null";
        String id = "none";
        try { if (v.getId() != View.NO_ID) id = v.getResources().getResourcePackageName(v.getId()) + ":" + v.getResources().getResourceEntryName(v.getId()); }
        catch (RuntimeException ignored) { }
        android.view.ViewParent p = v.getParent();
        return "class=" + v.getClass().getName() + " id=" + id + " parent=" + (p == null ? "null" : p.getClass().getSimpleName());
    }
    /**
     * Text views under {@code root} that are not inside a notification row and show the theme's
     * text tone: where a label outside the rows (the minimized group's title, a section header)
     * lives, for a trace-only TEXT_OUTSIDE survey. At most {@code max} entries; no text.
     */
    static java.util.List<String> survey(View root, boolean lightText, int max) {
        java.util.List<String> out = new java.util.ArrayList<>();
        surveyWalk(root, lightText, max, out);
        return out;
    }
    /** swap on a fixed set of views (the shade header's clock, date and carrier), outside any row. */
    static int applyViews(java.util.List<View> views, boolean swap, boolean lightText, java.util.List<View> tracked) {
        if (tracked != null) tracked.clear();
        int changed = 0;
        applying = true;
        try {
            for (View v : views) {
                if (!(v instanceof TextView)) continue;
                changed += ink(new Text((TextView) v), swap, lightText, swapped) ? 1 : 0;
                shadowFor((TextView) v, swap);
                if (tracked != null && swap && (swapped.containsKey(v) || chevrons.containsKey(v))) tracked.add(v);
            }
        } finally { applying = false; }
        return changed;
    }
    /**
     * Every text view in a row (or the shelf), with whether this class would touch it and why not:
     * class, id, colour, standard-template test, theme-tone test, swapped now. Trace only; no text.
     */
    static java.util.List<String> rowSurvey(View root, boolean lightText, int max) {
        java.util.List<String> out = new java.util.ArrayList<>();
        host = root.getContext().getPackageName();
        rowSurveyWalk(root, root, lightText, max, out);
        return out;
    }
    private static void rowSurveyWalk(View root, View v, boolean lightText, int max, java.util.List<String> out) {
        if (out.size() >= max) return;
        if (v != root && v.getClass().getName().endsWith("ExpandableNotificationRow")) return;
        if (v instanceof TextView) {
            int c = ((TextView) v).getCurrentTextColor();
            out.add(describe(v) + " color=" + Integer.toHexString(c) + " vis=" + v.getVisibility() + " standard=" + standard(v, false)
                    + " customSurface=" + customSurface(v) + " eligible=" + textEligible(v)
                    + " themeTone=" + themeTone(c, lightText) + " swapped=" + swapped.containsKey(v));
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) rowSurveyWalk(root, g.getChildAt(i), lightText, max, out);
        }
    }
    private static void surveyWalk(View v, boolean lightText, int max, java.util.List<String> out) {
        if (out.size() >= max || v.getVisibility() != View.VISIBLE) return;
        if (v.getClass().getName().endsWith("ExpandableNotificationRow")) return;
        if (v instanceof TextView && themeTone(((TextView) v).getCurrentTextColor(), lightText)) out.add(describe(v));
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) surveyWalk(g.getChildAt(i), lightText, max, out);
        }
    }
    /**
     * Why the swapped tone of a card is no longer on screen, or null: a tracked view left the
     * window (the notification was inflated again), or its colour is no longer the one it was given
     * (SystemUI bound the content again and set its own colour). Cheap: one colour read per view,
     * run on every pre-draw of a swapped card so a rebind is repaired before its next frame instead
     * of up to SWAP_WALK_MS later (white text on light glass for ~450 ms on the device, 25/10).
     */
    static String drift(java.util.List<View> tracked) {
        for (int i = 0; i < tracked.size(); i++) {
            View v = tracked.get(i);
            lastDrift = v;
            if (!v.isAttachedToWindow()) return "detached";
            if (v instanceof ImageView && chevrons.containsKey(v)) {
                Chevron c=chevrons.get(v);
                if (!c.current((ImageView)v)) {
                    return "rebind";
                }
                continue;
            }
            if (v instanceof ImageView && glyphs.containsKey(v)) {
                if (!glyphs.get(v).current((ImageView) v)) return "rebind";
                continue;
            }
            if (UberRemoteViewsTone.owns(v)) {
                if (UberRemoteViewsTone.drift(v)) return "uber-rebind";
                continue;
            }
            if (RemoteViewsTone.owns(v)) {
                if (RemoteViewsTone.drift(v)) return "remoteviews-rebind";
                continue;
            }
            if (NotificationProgressTone.owns(v)) {
                if (NotificationProgressTone.drift(v)) return "progress-rebind";
                continue;
            }
            Rec r = swapped.get(v);
            // Read in place (no Ink wrapper): this runs for every swapped view on every pre-draw.
            if (r == null) return "rebind";
            if (v instanceof TextView) {
                if (r.custom && !textEligible(v)) return "surface";
                if (((TextView) v).getCurrentTextColor() != r.applied && !InkAnimator.ownsShown(v)) return "rebind";
            }
            else if (v instanceof ImageView) {
                ColorStateList tint = ((ImageView) v).getImageTintList();
                if ((tint == null || tint.getDefaultColor() != r.applied) && !InkAnimator.ownsShown(v)) return "rebind";
            }
        }
        lastDrift = null;
        return null;
    }
    /** Whether a view swapped by this class shows a colour other than the one it was given. */
    static boolean drifted(Ink ink, Map<Object, Rec> swapped) {
        Rec r = swapped.get(ink.key());
        return r == null || ink.color() != r.applied;
    }
    /** Transfer icon colour ownership before the compact shelf lease saves native properties. */
    static void releaseIconTone(ImageView view) {
        InkAnimator.cancel(view);
        glyph(view, false, false);
        Rec record = swapped.remove(view);
        if (record != null) new Icon(view).restore(record.saved);
    }

    private static int walk(View v, boolean swap, boolean lightText, java.util.List<View> tracked) {
        if (v == excludedIcon) return 0;
        // Existing expanded-Uber fallback. Its FrameLayouts expose no typed progress channel.
        int changed = UberRemoteViewsTone.apply(v, swap, lightText) ? 1 : 0;
        // Native glyph routes keep priority if a view's ownership changes during a rebind.
        if (v instanceof android.widget.ImageButton && (chevrons.containsKey(v) || restoringChevrons.containsKey(v)
                || chevronId(v) || glyphs.containsKey(v) || smallIcon(v) || standard(v, true))) {
            RemoteViewsTone.release(v);
        } else {
            changed += RemoteViewsTone.apply(v, swap, lightText, animating, timeline) ? 1 : 0;
        }
        // The template's ProgressBar (android:id/progress): its tint lists follow the text tone.
        changed += NotificationProgressTone.apply(v, swap, lightText) ? 1 : 0;
        if (v instanceof TextView) {
            boolean eligible = textEligible(v);
            if (io.github.igorcv88.oneuiliquidglass.diagnostics.Probe.trace && !standard(v, false)
                    && customTextLogged.size() < 120) {
                String signature=swap+":"+eligible+":"+Integer.toHexString(((TextView)v).getCurrentTextColor());
                if(!signature.equals(customTextLogged.put(v,signature)))
                    io.github.igorcv88.oneuiliquidglass.diagnostics.Probe.log("CUSTOM_TEXT_ROUTE",
                            "id="+Integer.toHexString(System.identityHashCode(v))+" class="+v.getClass().getSimpleName()
                            +" eligible="+eligible+" swap="+swap+" nativeColor="+Integer.toHexString(((TextView)v).getCurrentTextColor())
                            +" privateSurface="+!customSurface(v)+" tracked="+swapped.containsKey(v));
            }
            if (eligible || swapped.containsKey(v) || restoring.containsKey(v)) {
                boolean viewSwap = swap && eligible;
                if (ownFillWalk && eligible) viewSwap = ownFillSwap(v, viewSwap, lightText);
                changed += ink(new Text((TextView) v), viewSwap, lightText, swapped, animating) ? 1 : 0;
                Rec record = swapped.get(v);
                if (record != null) record.custom = !standard(v, false);
                shadowFor((TextView) v, viewSwap);
            }
        } else if (v instanceof ImageView && ShelfIconTint.owns((ImageView) v)) {
            // The shade palette owns this glyph, including native-only monochrome icons.
        } else if (v instanceof ImageView && (chevrons.containsKey(v) || restoringChevrons.containsKey(v) || chevronId(v))) {
            changed += chevron((ImageView)v,swap,lightText)?1:0;
        } else if (v instanceof ImageView && !NotificationIconTreatment.managed((ImageView) v)
                && (glyphs.containsKey(v) || smallIcon(v))) {
            // icontone turned off live restores the glyphs already swapped.
            changed += glyph((ImageView) v, swap && io.github.igorcv88.oneuiliquidglass.glass.Tuning.get().iconTone,
                    lightText, timeline != null && animating) ? 1 : 0;
        } else if (v instanceof ImageView && (((ImageView) v).getImageTintList() != null || swapped.containsKey(v))) {
            ImageView i = (ImageView) v;
            if (i.getImageTintList() == null) swapped.remove(v);
            else if (standard(v, true)) changed += ink(new Icon(i), swap, lightText, swapped, animating) ? 1 : 0;
        }
        if (tracked != null && swap && (swapped.containsKey(v) || chevrons.containsKey(v) || glyphs.containsKey(v)
                || UberRemoteViewsTone.owns(v) || NotificationProgressTone.owns(v) || RemoteViewsTone.owns(v))) tracked.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                // A group's child rows that draw their own glass have their own material and tone; a
                // child row drawn inside the group's card (a collapsed or minimised group, whose
                // own background is hidden) takes the group's tone, or its text stayed white on
                // the group's light glass (TEXT_ROW: app_name_text ffffffff swapped=false, 25/10).
                if (ownsLiveCardTone.test(c)
                        || (c.getClass().getName().endsWith("ExpandableNotificationRow") && ownsTone.test(c))) continue;
                changed += walk(c, swap, lightText, tracked);
            }
        }
        return changed;
    }
    /**
     * One view. swap: a view of the theme's tone gets the mirrored tone; one already swapped is
     * left, unless its content set a colour since (then that colour is the new original, swapped
     * again if it is of the theme's tone, released otherwise). !swap: a view still showing the tone
     * it was given gets its own colours back.
     */
    static boolean ink(Ink ink, boolean swap, boolean lightText, Map<Object, Rec> swapped) {
        return ink(ink, swap, lightText, swapped, false);
    }
    static boolean ink(Ink ink, boolean swap, boolean lightText, Map<Object, Rec> swapped, boolean animate) {
        Object key = ink.key();
        Rec r = swapped.get(key);
        boolean moving = InkAnimator.ownsShown(key);
        int now = ink.color();
        if (!swap) {
            Rec leaving = restoring.get(key);
            if (r == null) {
                if (animate || leaving == null) return false;
                restoring.remove(key);
                InkAnimator.cancel(key);
                if (moving) ink.restore(leaving.saved);
                return moving;
            }
            swapped.remove(key);
            if (now != r.applied && !moving) return false;
            if (!animate) { InkAnimator.cancel(key); ink.restore(r.saved); return true; }
            restoring.put(key, r);
            Rec record = r;
            InkAnimator.run(key, target(ink), ink.colorOf(record.saved), true, () -> {
                restoring.remove(key);
                boolean before = applying; applying = true;
                try { ink.restore(record.saved); } finally { applying = before; }
            }, () -> {
                restoring.remove(key);
                if (key instanceof TextView) reshadow((TextView) key);
            }, timeline, false);
            return true;
        }
        if (r != null && (now == r.applied || moving)) return false;
        Rec leaving = restoring.remove(key);
        boolean reversing = leaving != null && moving;
        int nativeColor = reversing ? ink.colorOf(leaving.saved) : now;
        if (!themeTone(nativeColor, lightText)) {
            InkAnimator.cancel(key);
            if (r != null) swapped.remove(key);
            return false;
        }
        boolean fresh = r == null && !reversing;
        if (reversing) r = leaving;
        else if (r == null) r = new Rec(ink.save());
        else r.saved = ink.save();
        swapped.put(key, r);
        r.lightText = lightText;
        r.applied = mirror(nativeColor);
        if (animate) InkAnimator.run(key, target(ink), r.applied, true, null, null, timeline, fresh);
        else { InkAnimator.cancel(key); ink.set(r.applied); }
        return true;
    }
    static boolean textEligible(View v) {
        return standard(v, false) || UberRemoteViewsTone.vehicleText(v)
                || (v instanceof TextView && !((TextView) v).getTextColors().isStateful() && customSurface(v));
    }

    /**
     * A custom label may follow the glass only inside a notification row, with no private
     * painted fill between the label and that row. The row itself owns the module's material.
     * RemoteViews can wrap labels in a transparent GradientDrawable whose global alpha is 255;
     * a solid fill with alpha 0 is not a private text backdrop. Unknown drawables, actual
     * gradients and opaque fills still fail closed. Do not infer transparency from
     * Drawable.getOpacity() (TRANSLUCENT may still paint a card).
     * No resource-id or publisher allowlist: RemoteViews can also contain labels without ids.
     */
    static boolean customSurface(View v) {
        View liveFill = null;
        for (View p = v; p != null; ) {
            if (ownsLiveCardTone.test(p))
                return p != v && (liveFill == null || ownsLiveCardFill.test(p, liveFill));
            if (p.getClass().getName().endsWith("ExpandableNotificationRow"))
                return p != v && liveFill == null;
            if (!clear(p.getForeground())) return false;
            android.graphics.drawable.Drawable background = p.getBackground();
            if (background instanceof io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable
                    && ((io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable) background).showsGlass()) {
                // Defer the decision until the registered root confirms this exact fill.
                if (liveFill != null) return false;
                liveFill = p;
            } else {
                if (!clear(background)) return false;
                ColorStateList tint = p.getBackgroundTintList();
                if (background != null && tint != null
                        && tint.getColorForState(p.getDrawableState(), tint.getDefaultColor()) >>> 24 != 0)
                    return false;
            }
            android.view.ViewParent parent = p.getParent();
            p = parent instanceof View ? (View) parent : null;
        }
        return false;
    }
    private static boolean clear(android.graphics.drawable.Drawable d) {
        if (d == null || d.getAlpha() == 0) return true;
        if (d instanceof android.graphics.drawable.ColorDrawable)
            return (((android.graphics.drawable.ColorDrawable) d).getColor() >>> 24) == 0;
        if (d instanceof GradientDrawable) {
            GradientDrawable shape = (GradientDrawable) d;
            ColorStateList fill = shape.getColor();
            // A transparent solid fill is clear even when the drawable's own alpha is 255.
            // Unknown/stateful fills and multi-stop gradients remain private surfaces.
            return fill != null && !fill.isStateful() && shape.getColors() == null
                    && (fill.getDefaultColor() >>> 24) == 0;
        }
        return false;
    }

    /** Whether a view is part of a standard template; icon: only the expand icon. */
    private static boolean standard(View v, boolean icon) {
        int id = v.getId();
        if (id == View.NO_ID || (id >>> 24) == 0) {
            // No id: SystemUI's own views (a group's "+N" overflow text, inflated with SystemUI's
            // context) qualify; a RemoteViews layout is inflated with the app's context and does not.
            if (icon) return false;
            try { return standardNoId(v.getContext().getPackageName(), hostPackage(v)); } catch (RuntimeException e) { return false; }
        }
        try {
            android.content.res.Resources r = v.getResources();
            return standardId(r.getResourcePackageName(id), hostPackage(v), icon ? r.getResourceEntryName(id) : null);
        } catch (RuntimeException e) { return false; }
    }
    /**
     * pkg: the package of the view's id; host: SystemUI's package; entry: the id's name for an icon,
     * null for text. Framework and SystemUI ids only; an icon only when its name says expand.
     */
    /** A view without id qualifies only when it was inflated with SystemUI's own context. */
    static boolean standardNoId(String contextPkg, String host) { return host != null && host.equals(contextPkg); }
    /** SystemUI's package, taken from the row each walk starts at (a SystemUI view; a child's context may be an app's). */
    private static String host;
    private static String hostPackage(View v) { return host; }
    static boolean standardId(String pkg, String host, String entry) {
        boolean ours = "android".equals(pkg) || (pkg != null && pkg.equals(host));
        if (!ours) return false;
        return entry == null || entry.toLowerCase(java.util.Locale.ROOT).contains("expand");
    }
    /** The grey on the other side of the scale, alpha kept: white to black, a light grey to a dark one. */
    static int mirror(int c) {
        return (c & 0xff000000) | (~c & 0x00ffffff);
    }
    /** Whether a colour is the theme's notification text tone (near white or near black, greys included). */
    static boolean themeTone(int c, boolean lightText) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        if (max - min > 40) return false;
        float luma = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f;
        return lightText ? luma >= 0.55f : luma <= 0.45f;
    }
}

