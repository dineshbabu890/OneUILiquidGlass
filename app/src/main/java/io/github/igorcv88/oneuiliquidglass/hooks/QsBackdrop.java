package io.github.igorcv88.oneuiliquidglass.hooks;

import android.animation.ValueAnimator;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;
import java.lang.ref.WeakReference;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Perf;
import io.github.igorcv88.oneuiliquidglass.glass.BackdropMotion;
import io.github.igorcv88.oneuiliquidglass.glass.QsScene;
import io.github.igorcv88.oneuiliquidglass.glass.PanelScene;
import io.github.igorcv88.oneuiliquidglass.glass.ShadeTone;
import io.github.igorcv88.oneuiliquidglass.glass.ToneGate;
import io.github.igorcv88.oneuiliquidglass.glass.ToneGrid;

/**
 * The backdrop decision of the Quick Settings panel: a cancellable, low-resolution capture below
 * the QS window (the window itself excluded, so neither a capsule nor the white slider progress is
 * ever measured), classified as a whole (QsScene) and for the header band separately.
 *
 * <p>Opening: one capture, asked for by the top-edge touch that usually starts the pull-down
 * (before Samsung shows the panel) or else on the first open frame; a sample younger than
 * {@link #FRESH_MS} is that opening's. That first decision applies at once.</p>
 *
 * <p>While open: the QS-specific sampler can capture again every {@link #RESAMPLE_MS} (never
 * per frame; the shared low-resolution preview may continue while hidden). A reading on the other side of the classifier changes the
 * decision only once the next capture, {@link #CONFIRM_MS} later, confirms it ({@link ToneGate});
 * a confidently bright reading can commit immediately after the dwell guard. A confirmed change
 * moves ink, discs, sliders and glass tints through one short transition ({@link #ink}). A close
 * cancels the capture in flight and retires its generation, so a late result
 * never lands on the next session.</p>
 *
 * <p>Opening and closing follow the panel's expansion (SecQSPanelComposeAdapter.expansionFraction,
 * read by QuickSettingsEdgeLight), not View.isShown(): the compose root may stay VISIBLE while the
 * panel is collapsed. Only when the expansion cannot be read does visibility stand in for it.</p>
 */
final class QsBackdrop {
    /**
     * Visible length of a QS palette crossfade, whatever the user's animator scale (QS113: the
     * former 120 ms nominal ramp lasted ~42 ms at the Galaxy's 0.35x, four callbacks, and was not
     * perceived). See InkTransition.compensated; notifications keep their own timing.
     */
    static final long INK_VISIBLE_MS = 165;
    /** Created on first use, never during class init (JVM unit tests load this class). */
    private static android.animation.TimeInterpolator linear;
    /** A sample this young belongs to the opening that follows it. */
    static final long FRESH_MS = 600;
    /** The shade's already measured backdrop can cover a lateral transition, not a later app. */
    static final long SHADE_HANDOFF_MAX_MS = ShadeTone.LIVE_MAX_AGE_MS;
    static final double LATERAL_EXPANSION = .95;
    static final long RESAMPLE_MS = 900, ACTIVE_RESAMPLE_MS = 250, BURST_RESAMPLE_MS = 100, ACTIVE_WINDOW_MS = 1500, CONFIRM_MS = 150, DWELL_MS = 600;

    /** Prefer task-switch captures for 600 ms, then touch-active and finally idle cadence. */
    static long resampleInterval(long now, long taskAt, long motionAt) {
        if (now >= taskAt && now - taskAt < BackdropEvents.BURST_MS) return BURST_RESAMPLE_MS;
        if (now >= motionAt && now - motionAt < ACTIVE_WINDOW_MS) return ACTIVE_RESAMPLE_MS;
        return RESAMPLE_MS;
    }

    private static long resampleInterval() {
        return resampleInterval(SystemClock.uptimeMillis(), BackdropEvents.lastChange(), BackdropMotion.lastActive());
    }
    private final BooleanSupplier enabled;
    private final DoubleSupplier expansion;
    private final Runnable changed, redraw;
    private final QsScene scene = new QsScene();
    private final QsScene header = new QsScene();
    private final ToneGate sceneGate = new ToneGate(CONFIRM_MS, DWELL_MS), headerGate = new ToneGate(CONFIRM_MS, DWELL_MS);
    private volatile QsScene.Tone tone = QsScene.Tone.UNKNOWN;
    private volatile QsScene.Tone headerTone = QsScene.Tone.UNKNOWN;
    /** Ink darkness shown now (0 light ink, 1 dark ink), NaN while the scene is unknown (native ink). */
    private volatile float sceneInk = Float.NaN, headerInk = Float.NaN;
    /** Measured whole-backdrop sRGB [0..1] from the latest accepted ToneGrid, or null if unknown. */
    private volatile float[] backdropRgb;
    private ValueAnimator inkAnimator;
    private WeakReference<View> host = new WeakReference<>(null);
    private ViewTreeObserver observer;
    private final ViewTreeObserver.OnPreDrawListener draw = () -> {
        long token = Perf.start(Perf.QS_PREDRAW);
        try { poll(); } finally { Perf.end(Perf.QS_PREDRAW, token); }
        return true;
    };
    private final View.OnAttachStateChangeListener attach = new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View v) { watch(v); }
        @Override public void onViewDetachedFromWindow(View v) { stop(); }
    };
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::resample;
    /** The panel is open (this session), a capture is in flight. */
    private boolean shown, pending;
    /** When the current sample was taken (uptime), 0 for none. */
    private long sampledAt;
    /** Consecutive failed captures after one confirmed foreground task change. */
    private long unavailableTaskAt = Long.MIN_VALUE;
    private int unavailableTaskFailures;
    /** A separately measured shade scene, never the retired sample of a previous QS session. */
    private QsScene.Tone shadeHint = QsScene.Tone.UNKNOWN;
    private QsScene.Tone shadeHeaderHint = QsScene.Tone.UNKNOWN;
    private long shadeHintAt;
    private int generation, session;
    private Runnable cancel;
    private android.content.Context application;
    private final android.content.ComponentCallbacks configuration = new android.content.ComponentCallbacks() {
        @Override public void onConfigurationChanged(android.content.res.Configuration c) {
            if (!enabled.getAsBoolean()) return;
            // Theme or orientation: the sample no longer describes what is behind the panel.
            retire();
            forget(); publish(false); prefetch("configuration");
        }
        @Override public void onLowMemory() {}
    };

    QsBackdrop(BooleanSupplier enabled, DoubleSupplier expansion, Runnable changed, Runnable redraw) {
        this.enabled = enabled; this.expansion = expansion; this.changed = changed; this.redraw = redraw;
        ShadeTone.listen(snapshot -> {
            if(!shown || !enabled.getAsBoolean() || snapshot.grid.takenAt<=sampledAt
                    || BackdropEvents.lastChange()>snapshot.grid.takenAt)return;
            acceptShared(snapshot);
        });
    }

    QsScene.Tone tone() { return tone; }
    /** The panel is open (expanded at all): its own decision is the one on screen. */
    boolean open() { return shown; }
    QsScene.Tone headerTone() { return headerTone; }
    /** Measured whole-backdrop sRGB [0..1] copied into {@code out}, or null when unmeasured. */
    float[] backdropRgb(float[] out) {
        float[] src = backdropRgb;
        if (src == null || out == null || out.length < 3) return null;
        out[0] = src[0];
        out[1] = src[1];
        out[2] = src[2];
        return out;
    }
    /** The shade shares the underlying app with QS during its horizontal page transition. */
    void shadeHint(float luma, float headerLuma, long capturedAt) {
        if (capturedAt <= 0) return;
        // Shade and QS use different light thresholds. Classify the shade's measured luminance
        // with QS's own policy, rather than copying shade's light/dark label.
        shadeHint = QsScene.classify(luma, QsScene.Tone.UNKNOWN);
        shadeHeaderHint = QsScene.classify(headerLuma, QsScene.Tone.UNKNOWN);
        shadeHintAt = capturedAt;
    }
    /** Ink darkness for the panel's text (header: the header band's), or null for native ink. */
    Float ink(boolean headerBand) {
        float v = headerBand ? headerInk : sceneInk;
        return Float.isNaN(v) ? null : v;
    }

    void panel(View v) {
        View previous = host.get();
        if (previous == v) return;
        stop();
        if (previous != null) previous.removeOnAttachStateChangeListener(attach);
        host = new WeakReference<>(v);
        v.addOnAttachStateChangeListener(attach);
        watch(v);
    }

    private void watch(View v) {
        if (application == null) {
            application = v.getContext().getApplicationContext();
            if (application != null) application.registerComponentCallbacks(configuration);
        }
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(draw);
        observer = v.getViewTreeObserver();
        observer.addOnPreDrawListener(draw);
        ShadeTone.observe(v, enabled);
    }

    /** The QS expansion while the panel is open, -1 while closed (WP4: read by the shade loop). */
    private static volatile double heldExpansion = -1;

    /** How much of the panel is Quick Settings, 0-1 (0 while closed or unknown). */
    static float qsShare() { return (float) Math.max(0, Math.min(1, heldExpansion)); }

    /** QS alone holds the screen: the shade under it is hidden (WP4, HANDOFF §5 item 3). */
    static boolean qsOnly() { return qsOnly(heldExpansion); }

    static boolean qsOnly(double expansion) { return expansion >= QS_ONLY_EXPANSION; }

    static final double QS_ONLY_EXPANSION = 0.95;

    /** Open: shown and expanded at all; with no readable expansion, shown. */
    static boolean open(boolean shown, double expansion) {
        return shown && (expansion < 0 || expansion > 0);
    }

    /** Handoff only for a fully expanded lateral entry, from a recent, unchanged shade backdrop. */
    static boolean shadeHandoff(double expansion, boolean pending, long now, long shadeAt, long taskChangedAt) {
        return !pending && expansion >= LATERAL_EXPANSION && shadeAt > 0 && now >= shadeAt
                && now - shadeAt <= SHADE_HANDOFF_MAX_MS && taskChangedAt <= shadeAt;
    }

    /** Commit the same recent pixel sample that the shade can consume, before the first draw. */
    private boolean adoptLive(String source) {
        ToneGrid grid=ShadeTone.live();
        if(grid==null || BackdropEvents.lastChange()>grid.takenAt)return false;
        acceptShared(ShadeTone.decision(grid));
        trace("QS_TONE_LIVE", "source="+source+" ageMs="+(SystemClock.uptimeMillis()-grid.takenAt)
                +" scene="+scene.tone()+" header="+header.tone());
        schedule(resampleInterval());
        return true;
    }

    private void acceptShared(PanelScene.Snapshot snapshot) {
        if(snapshot==null||snapshot.grid.takenAt<sampledAt)return;
        scene.force(snapshot.body,snapshot.grid.takenAt);
        header.force(snapshot.header,snapshot.grid.takenAt);
        float[] rgb = new float[3];
        backdropRgb = snapshot.grid.wholeColor(rgb) ? rgb : null;
        sampledAt=snapshot.grid.takenAt;
        unavailableTaskAt = Long.MIN_VALUE;
        unavailableTaskFailures = 0;
        if (Probe.trace) trace("QS_TONE_SAMPLE", "sampleAgeMs=" + Math.max(0L,SystemClock.uptimeMillis()-sampledAt)
                + " body=" + snapshot.body + " header=" + snapshot.header
                + " luma=" + snapshot.bodyLuma + "/" + snapshot.headerLuma
                + " gate=" + snapshot.bodyReason + "/" + snapshot.headerReason
                + " takenAt=" + snapshot.grid.takenAt
                + " taskAgeMs=" + Math.max(0L,SystemClock.uptimeMillis()-BackdropEvents.lastChange()));
        // The panel's glyphs, discs, sliders and container tint now consume the same
        // fractional ink phase. Only a known-to-known in-session change may crossfade;
        // first opening and unknown scenes still apply immediately.
        publish(shown);
    }

    private boolean fresh() {
        return sampledAt != 0 && SystemClock.uptimeMillis() - sampledAt <= FRESH_MS;
    }

    private void poll() {
        if (!enabled.getAsBoolean()) return; // Off: no expansion read, capture or publish per frame.
        View v = host.get();
        double fraction = expansion.getAsDouble();
        boolean now = open(v != null && v.isShown(), fraction);
        heldExpansion = now ? fraction : -1;
        if (now && !shown) opened();
        if (!now && shown) retire();
        shown = now;
    }

    private void opened() {
        session++;
        double fraction = expansion.getAsDouble();
        trace("QS_TONE_ENTRY", "expansion=" + fraction
                + " prefetched=" + pending + " fresh=" + fresh() + " prior=" + tone);
        // The touch that opened the panel already asked for it; its loop starts with the panel.
        if (pending) {
            if (tone==QsScene.Tone.UNKNOWN)adoptLive("pending-entry");
            return;
        }
        if (fresh() && BackdropEvents.lastChange() <= sampledAt) { schedule(resampleInterval()); return; }
        if (adoptLive("entry"))return;
        long now = SystemClock.uptimeMillis();
        boolean handoff = shadeHint != QsScene.Tone.UNKNOWN && shadeHeaderHint != QsScene.Tone.UNKNOWN
                && shadeHandoff(fraction, pending, now, shadeHintAt, BackdropEvents.lastChange());
        if (fraction >= LATERAL_EXPANSION && !handoff)
            trace("QS_SHADE_HANDOFF_SKIP", "ageMs=" + (now - shadeHintAt)
                    + " scene=" + shadeHint + " header=" + shadeHeaderHint
                    + " taskAfterSample=" + (BackdropEvents.lastChange() > shadeHintAt));
        forget();
        if (handoff) {
            // Repaint immediately from the shade's own fresh capture. Keep the new QS classifiers
            // empty: its independent capture must replace this provisional state, even if opposite.
            tone = shadeHint; headerTone = shadeHeaderHint;
            sceneInk = level(tone); headerInk = level(headerTone);
            changed.run();
            trace("QS_SHADE_HANDOFF", "ageMs=" + (now - shadeHintAt) + " tone=" + tone + " header=" + headerTone
                    + " expansion=" + fraction + " capture=opening");
        } else publish(false);
        prefetch("opening");
    }

    /** The top-edge ACTION_DOWN, before Samsung shows the panel. Ignored while it is open. */
    void gesture() {
        if (shown || pending || (fresh() && BackdropEvents.lastChange()<=sampledAt) || !enabled.getAsBoolean()) return;
        if (adoptLive("gesture"))return;
        // No current pixel sample: start the one-shot request. UNKNOWN optics are gain-capped.
        scene.reset(); header.reset(); sceneGate.reset(); headerGate.reset();
        publish(false);
        prefetch("top-edge-gesture");
    }

    /** The opening's capture: its result is the session's first decision, applied at once. */
    private void prefetch(String source) {
        View v = host.get();
        if (v == null || !v.isAttachedToWindow() || !enabled.getAsBoolean() || pending) return;
        pending = true;
        int ticket = ++generation;
        long requestedAt = SystemClock.uptimeMillis();
        trace("TONE_CAPTURE_REQUEST", "scene=qs source=" + source + " expansion=" + expansion.getAsDouble());
        cancel = ShadeTone.prefetch(v, ticket, grid -> {
            if (ticket != generation) return;
            trace("TONE_CAPTURE_DONE", "scene=qs source=" + source + " luma=" + (grid == null ? "unknown" : grid.whole()));
            pending = false; cancel = null;
            if (!enabled.getAsBoolean()) return;
            if (BackdropEvents.lastChange() > requestedAt) {
                trace("QS_TONE_STALE_CAPTURE", "source=" + source + " taskChanged=true keep=" + keepVisible());
                if(adoptLive("stale-request"))return;
                // QS113: on the open panel a stale capture used to reset to UNKNOWN (native ink)
                // until the retry landed, so the next change could not crossfade. The palette on
                // screen stays until a new sample decides; a closed panel still starts clean.
                if (!keepVisible()) { forget(); publish(false); }
                prefetch("task-change-retry");
                return;
            }
            if (grid != null) {
                acceptShared(ShadeTone.decision(grid));
            } else {
                if(adoptLive("capture-unavailable"))return;
                // Keep the palette only while it still describes the same task: after a switch
                // to unreadable (secure) content, fall back to native ink as before.
                if (!keepVisible() || BackdropEvents.lastChange() > sampledAt) forget();
            }
            publish(false);
            schedule(resampleInterval());
        });
    }

    /** The open panel shows a decided palette: a failed or stale capture must not drop it to UNKNOWN. */
    private boolean keepVisible() {
        return shown && tone != QsScene.Tone.UNKNOWN && sampledAt != 0;
    }

    private void schedule(long delay) {
        main.removeCallbacks(tick);
        if (!enabled.getAsBoolean()) return;
        main.postDelayed(tick, Math.max(16, delay));
    }

    /** A task change (BackdropEvents): capture now instead of at the next periodic sample. */
    void event() {
        if (!enabled.getAsBoolean()) return;
        if (!shown) return; // The shared sampler already tracks the actual foreground pixels.
        if (pending || sampledAt == 0) return;
        main.removeCallbacks(tick);
        resample();
    }

    /** One in-session capture; a confirmed change of side moves the ink. */
    private void resample() {
        if(shown && sampledAt==0 && !pending) {prefetch("unavailable-retry");return;}
        View v = host.get();
        if (!enabled.getAsBoolean() || pending || v == null || !v.isAttachedToWindow() || sampledAt == 0) return;
        if (!shown) return; // Closed: the next opening captures afresh.
        if (!v.isShown()) { schedule(RESAMPLE_MS); return; }
        ToneGrid shared=ShadeTone.live();
        if(shared!=null && shared.takenAt>sampledAt) {
            resampled(shared,shared.takenAt);
            return;
        }
        pending = true;
        int ticket = ++generation;
        long requested = SystemClock.uptimeMillis();
        trace("TONE_CAPTURE_REQUEST", "scene=qs");
        cancel = ShadeTone.prefetch(v, ticket, grid -> {
            if (ticket != generation) return;
            trace("TONE_CAPTURE_DONE", "scene=qs luma=" + (grid == null ? "unknown" : grid.whole()));
            pending = false; cancel = null;
            if (!enabled.getAsBoolean() || !shown) return;
            try { resampled(grid, requested); }
            catch (RuntimeException | LinkageError e) { Probe.error("QS_RESAMPLE_FAILED", e); }
        });
    }

    /** At least two failed captures and 250 ms after the task switch before leaving the old palette. */
    static boolean fallbackOnUnavailable(long now, long taskAt, long lastSampleAt, int failures) {
        return lastSampleAt > 0 && taskAt > lastSampleAt && now >= taskAt
                && now - taskAt >= 250 && failures >= 2;
    }

    private void resampled(ToneGrid grid, long requested) {
        long now = SystemClock.uptimeMillis();
        if (grid == null) {
            // A transient readback error must not flash UNKNOWN. An app that forbids capture
            // after a foreground switch must not retain the previous app's ink indefinitely.
            long taskAt = BackdropEvents.foregroundChangedAt();
            if (shown && sampledAt > 0 && taskAt > sampledAt) {
                if (unavailableTaskAt != taskAt) {
                    unavailableTaskAt = taskAt;
                    unavailableTaskFailures = 0;
                }
                unavailableTaskFailures++;
                if (fallbackOnUnavailable(now, taskAt, sampledAt, unavailableTaskFailures)) {
                    trace("QS_TONE_UNAVAILABLE_FALLBACK", "failures=" + unavailableTaskFailures
                            + " taskAgeMs=" + (now - taskAt));
                    forget(); publish(false);
                    schedule(RESAMPLE_MS);
                } else schedule(BURST_RESAMPLE_MS);
                return;
            }
            Probe.log("QS_RESAMPLE", "state=unavailable generation=" + generation);
            schedule(RESAMPLE_MS * 3);
            return;
        }
        if(BackdropEvents.lastChange()>grid.takenAt){schedule(resampleInterval());return;}
        acceptShared(ShadeTone.decision(grid));
        schedule(resampleInterval());
    }

    /** A gated reading for one classifier; true when its decided scene changed. */
    static boolean offer(QsScene s, ToneGate gate, float luma, long now) {
        if (s.tone() == QsScene.Tone.UNKNOWN) return s.accept(luma, now) && gate.offer(s.tone() == QsScene.Tone.LIGHT_SCENE, now);
        QsScene.Tone reading = QsScene.classify(luma, s.tone());
        if (reading == QsScene.Tone.UNKNOWN) return false;
        boolean strong = ToneGate.strong(luma, QsScene.MID);
        if (!gate.offer(reading == QsScene.Tone.LIGHT_SCENE, now, strong) || reading == s.tone()) return false;
        s.force(reading, now);
        return true;
    }

    /** Ends this generation: a capture still in flight is cancelled and its result dropped. */
    private void retire() {
        if (stopInk()) { sceneInk = level(tone); headerInk = level(headerTone); }
        generation++;
        pending = false;
        if (cancel != null) cancel.run();
        cancel = null;
        main.removeCallbacks(tick);
        // Do not reuse a sample from the last panel opening as the next opening's prefetch.
        // A new gesture will take its own fresh capture before opened() when available.
        sampledAt = 0;
    }

    private void forget() {
        scene.reset(); header.reset(); sceneGate.reset(); headerGate.reset(); sampledAt = 0;
        backdropRgb = null;
        unavailableTaskAt = Long.MIN_VALUE; unavailableTaskFailures = 0;
    }

    void configuration() {
        if (!enabled.getAsBoolean()) {
            retire(); shown = false; forget(); publish(false);
        } else {
            shown = false; poll();
        }
    }

    /**
     * Publishes the decided tones. {@code animate}: a change between two known scenes on the open
     * panel, whose ink moves over a short transition; anything else (first decision, back to
     * unknown, panel closed) applies at once.
     */
    private void publish(boolean animate) {
        QsScene.Tone next = scene.tone(), nextHeader = header.tone();
        if (next == tone && nextHeader == headerTone) return;
        QsScene.Tone before = tone, beforeHeader = headerTone;
        tone = next; headerTone = nextHeader;
        float toScene = level(next), toHeader = level(nextHeader);
        boolean rampScene = Float.isFinite(toScene) && Float.isFinite(sceneInk) && toScene != sceneInk;
        boolean rampHeader = Float.isFinite(toHeader) && Float.isFinite(headerInk) && toHeader != headerInk;
        boolean motionAllowed;
        try { motionAllowed=ValueAnimator.areAnimatorsEnabled(); }
        catch(RuntimeException | LinkageError ex) { motionAllowed=false; }
        float durationScale = durationScale();
        // An unreadable scale (hidden API refused) keeps the nominal visible length rather than
        // silently disabling the fade; scale 0 is already excluded by areAnimatorsEnabled().
        long rampMs = Float.isNaN(durationScale) ? INK_VISIBLE_MS
                : io.github.igorcv88.oneuiliquidglass.glass.InkTransition.compensated(INK_VISIBLE_MS, durationScale);
        boolean ramp = animate && shown && motionAllowed && rampMs > 0 && (rampScene || rampHeader);
        float fromScene = sceneInk, fromHeader = headerInk;
        Probe.log("QS_BACKDROP", "state=" + next + " header=" + nextHeader + " previous=" + before + "/" + beforeHeader
                + " generation=" + generation + " transition=" + (ramp ? "ramp"+rampMs : "immediate")
                + " visibleMs=" + (ramp ? INK_VISIBLE_MS : 0)
                + " animatedRequested=" + animate + " panelShown=" + shown
                + " animatorsEnabled=" + motionAllowed + " durationScale=" + durationScale
                + " sampleAgeMs=" + (sampledAt==0?-1:SystemClock.uptimeMillis()-sampledAt));
        // Retarget: from the value presented now (fromScene/fromHeader, read above), never from a
        // target that did not appear. stopInk() detaches first, so the cancelled animator's end
        // callback neither snaps to its old target nor recomposes the whole panel.
        boolean interrupted = stopInk();
        if (ramp) {
            final long startedAt=SystemClock.uptimeMillis();
            final int[] callbacks={0};
            final long[] firstFrameAt={-1};
            inkAnimator = ValueAnimator.ofFloat(0f,1f);
            inkAnimator.setDuration(rampMs);
            // Linear clock + InkTransition.ease only. The default AccelerateDecelerate
            // interpolator stacked on smoothstep kept the first and last thirds nearly static.
            if (linear == null) linear = new android.view.animation.LinearInterpolator();
            inkAnimator.setInterpolator(linear);
            inkAnimator.addUpdateListener(a -> {
                callbacks[0]++;
                if(firstFrameAt[0]<0)firstFrameAt[0]=SystemClock.uptimeMillis()-startedAt;
                float t=io.github.igorcv88.oneuiliquidglass.glass.InkTransition.ease(a.getAnimatedFraction());
                sceneInk=rampScene ? fromScene+(toScene-fromScene)*t : toScene;
                headerInk=rampHeader ? fromHeader+(toHeader-fromHeader)*t : toHeader;
                redraw.run();
            });
            inkAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    if (inkAnimator != a) return;
                    sceneInk=toScene; headerInk=toHeader; inkAnimator=null; changed.run();
                    trace("QS_INK_TRANSITION", "phase=done scene=" + next + " header=" + nextHeader
                            + " callbacks=" + callbacks[0] + " firstFrameMs=" + firstFrameAt[0]
                            + " elapsedMs=" + (SystemClock.uptimeMillis()-startedAt));
                }
                @Override public void onAnimationCancel(android.animation.Animator a) {
                    trace("QS_INK_TRANSITION", "phase=cancel callbacks=" + callbacks[0]
                            + " elapsedMs=" + (SystemClock.uptimeMillis()-startedAt));
                }
            });
            trace("QS_INK_TRANSITION", "phase=start from=" + fromScene + "/" + fromHeader
                    + " to=" + toScene + "/" + toHeader + " duration=" + rampMs
                    + " visibleMs=" + INK_VISIBLE_MS + " durationScale=" + durationScale
                    + " retarget=" + interrupted);
            inkAnimator.start();
        } else { sceneInk = toScene; headerInk = toHeader; }
        trace("TONE_COMMIT", "scene=" + next + " tone=" + nextHeader);
        changed.run();
    }

    private void trace(String event, String detail) {
        if (Probe.trace) Probe.log(event, "session=" + session + " generation=" + generation + " " + detail);
    }

    /** Cancels the running crossfade, if any, detached first; true when one was running. */
    private boolean stopInk() {
        ValueAnimator running = inkAnimator;
        if (running == null) return false;
        inkAnimator = null;
        running.cancel();
        return true;
    }

    /** Public API since level 33; avoid reflective invocation on each transition. */
    private static float durationScale() {
        try { return ValueAnimator.getDurationScale(); }
        catch (RuntimeException | LinkageError ex) { return Float.NaN; }
    }

    private static float level(QsScene.Tone t) {
        return t == QsScene.Tone.LIGHT_SCENE ? 1f : t == QsScene.Tone.DARK_SCENE ? 0f : Float.NaN;
    }

    private void stop() {
        if (application != null) application.unregisterComponentCallbacks(configuration);
        application = null;
        retire(); shown = false;
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(draw);
        observer = null;
        forget(); publish(false);
    }
}

