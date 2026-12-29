// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.View;
import android.view.animation.LinearInterpolator;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * One sweep clock for the whole process.
 *
 * <p>Every lit card registers its {@link GlowCardDrawable} here; a single
 * {@link ValueAnimator} drives all of them, so a screen with ten cards pays for
 * one animator and ten cheap invalidates per frame instead of ten animators
 * with their own full redraw loops.
 *
 * <p>Lifecycle: cards whose host is detached, hidden or in an invisible window
 * are skipped and the animator stops as soon as no card is visible — so a
 * backgrounded screen never keeps the GPU awake. {@link #pause()} is called from
 * the activity's {@code onPause} so a paused screen stops immediately, and
 * {@link #start(Context)} is idempotent, which lets every bind/resume path
 * re-arm it.
 *
 * <p>Motion rule: no sweep at all for the reduced profile or when the system
 * has animations disabled. The halo stays, it is static.
 */
public final class GlowDriver {

    /** Manager sweep period; a touch slower so ten cards do not strobe. */
    private static final long PERIOD_MS = 6400L;
    /** Family halo breath (Manager and Home both use 9 s, 0.78x .. 1.0x). */
    private static final float BREATH_PERIOD_MS = 9000f;
    private static final float BREATH_MIN = 0.78f;
    private static final int MAX_TRACKED = 96;
    private static final float PHASE_STEP = 0.055f;
    private static final int PHASE_SLOTS = 6;

    private static final List<WeakReference<GlowCardDrawable>> CARDS =
            new ArrayList<>(MAX_TRACKED);

    private static ValueAnimator animator;
    private static boolean paused;
    /** Breath clock, accumulated from the sweep frames so it costs no animator. */
    private static float elapsedMs;
    private static float lastTick = -1f;

    private GlowDriver() {
    }

    /** Track a card layer. Safe on every bind; a redraw is not triggered. */
    public static void register(GlowCardDrawable drawable) {
        prune();
        for (int i = 0; i < CARDS.size(); i++) {
            if (CARDS.get(i).get() == drawable) {
                return;
            }
        }
        if (CARDS.size() >= MAX_TRACKED) {
            prune();
            if (CARDS.size() >= MAX_TRACKED) {
                return;
            }
        }
        drawable.setPhase((CARDS.size() % PHASE_SLOTS) * PHASE_STEP);
        CARDS.add(new WeakReference<>(drawable));
    }

    /** start() is the resume path and is cheap when the clock already runs. */
    public static void start(Context context) {
        if (paused || context == null || (animator != null && animator.isRunning())) {
            return;
        }
        String profile = Motion.profile(context);
        if (Motion.REDUCED.equals(profile)) {
            stop();
            return;
        }
        // Glow strength off or the sweep toggled off drops the whole clock.
        if (com.unbolt.hub.core.Prefs.glow(context) <= 0f
                || !com.unbolt.hub.core.Prefs.glowSweep(context)) {
            stop();
            return;
        }
        prune();
        if (CARDS.isEmpty()) {
            return;
        }
        float weight = Motion.FULL.equals(profile) ? 1f : 0.65f;
        for (int i = 0; i < CARDS.size(); i++) {
            GlowCardDrawable card = CARDS.get(i).get();
            if (card != null) {
                card.setSweepIntensity(weight);
            }
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(PERIOD_MS);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(animation -> tick((float) animation.getAnimatedValue()));
        animator.start();
    }

    /** Drop the beam from every card and stop the clock. */
    public static void stop() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        lastTick = -1f;
        elapsedMs = 0f;
        for (int i = 0; i < CARDS.size(); i++) {
            GlowCardDrawable card = CARDS.get(i).get();
            if (card != null) {
                card.setSweep(-1f);
                card.setBreath(1f);
            }
        }
    }

    /** Called from the hosting activity's onPause. */
    public static void pause() {
        paused = true;
        stop();
    }

    /** Called from the hosting activity's onResume. */
    public static void resume(Context context) {
        paused = false;
        start(context);
    }

    private static void tick(float value) {
        // Breath: one slow swell per 9 s, in step with the beam but on its own
        // period, so a card without the beam still reads as alive.
        float delta = lastTick < 0f ? 0f : value - lastTick;
        if (delta < 0f) {
            delta += 1f;
        }
        lastTick = value;
        elapsedMs += delta * PERIOD_MS;
        if (elapsedMs >= BREATH_PERIOD_MS) {
            elapsedMs -= BREATH_PERIOD_MS;
        }
        float breath = BREATH_MIN + (1f - BREATH_MIN)
                * (0.5f - 0.5f * (float) Math.cos(2 * Math.PI * elapsedMs / BREATH_PERIOD_MS));

        boolean visible = false;
        for (int i = CARDS.size() - 1; i >= 0; i--) {
            GlowCardDrawable card = CARDS.get(i).get();
            if (card == null) {
                CARDS.remove(i);
                continue;
            }
            View host = card.getHost();
            if (host == null || !host.isAttachedToWindow()
                    || host.getWindowVisibility() != View.VISIBLE || !host.isShown()) {
                card.setSweep(-1f);
                card.setBreath(1f);
                continue;
            }
            visible = true;
            float position = value + card.getPhase();
            if (position >= 1f) {
                position -= 1f;
            }
            card.setSweep(position);
            card.setBreath(breath);
        }
        if (!visible) {
            // Nothing on screen: drop the clock instead of ticking forever.
            stop();
        }
    }

    private static void prune() {
        for (int i = CARDS.size() - 1; i >= 0; i--) {
            GlowCardDrawable card = CARDS.get(i).get();
            if (card == null || card.getHost() == null) {
                CARDS.remove(i);
            }
        }
    }
}
