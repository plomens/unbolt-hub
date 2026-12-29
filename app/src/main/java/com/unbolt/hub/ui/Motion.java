// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.unbolt.hub.core.MotionProfile;

import java.util.ArrayList;
import java.util.List;

/**
 * Profile-aware motion primitives for the Hub screens. Everything here uses
 * transform or opacity only; Reduced is always a static, instant state.
 */
public final class Motion {

    public static final String FULL = "full";
    public static final String BALANCED = "balanced";
    public static final String REDUCED = "reduced";

    private static final int MAX_STAGGER = 8;

    private Motion() {
    }

    /** Resolve Auto, the user choice and the system animation setting once. */
    public static String profile(Context context) {
        if (context == null || !Ui.animatorsEnabled()) {
            return REDUCED;
        }
        String value = MotionProfile.resolved(context);
        if (FULL.equals(value)) {
            return FULL;
        }
        if (BALANCED.equals(value)) {
            return BALANCED;
        }
        return REDUCED;
    }

    public static float dp(View view, float value) {
        return value * view.getResources().getDisplayMetrics().density;
    }

    /** Scale a card down while pressed, then spring it back without eating touches. */
    public static void springPress(@Nullable View view) {
        if (view == null) {
            return;
        }
        springPress(view, profile(view.getContext()));
    }

    private static void springPress(View view, String mode) {
        Object tag = view.getTag();
        PressState existing = tag instanceof PressState ? (PressState) tag : null;
        if (REDUCED.equals(mode)) {
            if (existing != null) {
                existing.mode = REDUCED;
                existing.cancel();
            } else {
                view.setScaleX(1f);
                view.setScaleY(1f);
            }
            return;
        }
        PressState state = existing;
        if (state == null) {
            state = new PressState(view);
            view.setTag(state);
            view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    // Nothing to start until the first press.
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    if (v.getTag() instanceof PressState) {
                        ((PressState) v.getTag()).cancel();
                    }
                }
            });
        }
        state.mode = mode;
        view.setOnTouchListener(state);
    }

    /** Cancel a press spring after a card is recycled. */
    public static void resetPress(@Nullable View view) {
        if (view == null) {
            return;
        }
        if (view.getTag() instanceof PressState) {
            ((PressState) view.getTag()).cancel();
        } else {
            view.setScaleX(1f);
            view.setScaleY(1f);
        }
    }

    private static final class PressState implements View.OnTouchListener {

        private final View target;
        private final SpringAnimation scaleX;
        private final SpringAnimation scaleY;
        private final SpringForce forceX;
        private final SpringForce forceY;
        private final int slop;
        private final float[] down = new float[2];
        private String mode = BALANCED;
        private boolean armed;

        PressState(View target) {
            this.target = target;
            scaleX = new SpringAnimation(target, DynamicAnimation.SCALE_X);
            scaleY = new SpringAnimation(target, DynamicAnimation.SCALE_Y);
            forceX = new SpringForce(1f);
            forceY = new SpringForce(1f);
            scaleX.setSpring(forceX);
            scaleY.setSpring(forceY);
            slop = ViewConfiguration.get(target.getContext()).getScaledTouchSlop();
        }

        @Override
        @SuppressLint("ClickableViewAccessibility") // press feedback only: returns false, the target view handles the click
        public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = event.getX();
                    down[1] = event.getY();
                    armed = true;
                    scale(true);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (armed && (Math.abs(event.getX() - down[0]) > slop
                            || Math.abs(event.getY() - down[1]) > slop)) {
                        armed = false;
                        scale(false);
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    armed = false;
                    scale(false);
                    break;
                default:
                    break;
            }
            return false;
        }

        private void scale(boolean down) {
            if (REDUCED.equals(mode)) {
                cancel();
                return;
            }
            boolean rich = FULL.equals(mode);
            float finalScale = down ? (rich ? 0.972f : 0.986f) : 1f;
            float damping = down ? 1f : (rich ? 0.68f : 0.86f);
            float stiffness = down ? 1100f : (rich ? 620f : 780f);
            forceX.setDampingRatio(damping).setStiffness(stiffness);
            forceY.setDampingRatio(damping).setStiffness(stiffness);
            scaleX.animateToFinalPosition(finalScale);
            scaleY.animateToFinalPosition(finalScale);
        }

        void cancel() {
            armed = false;
            scaleX.cancel();
            scaleY.cancel();
            target.setScaleX(1f);
            target.setScaleY(1f);
        }
    }

    /** Apply spring press to every direct card under a group. */
    public static void springCards(@Nullable ViewGroup group) {
        if (group == null) {
            return;
        }
        String mode = profile(group.getContext());
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof MaterialCardView) {
                springPress(child, mode);
            }
        }
    }

    /** Refresh press state for already-visible list rows. */
    public static void springList(@Nullable RecyclerView list) {
        if (list == null) {
            return;
        }
        String mode = profile(list.getContext());
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child instanceof MaterialCardView) {
                springPress(child, mode);
            }
        }
    }

    /**
     * Stagger the direct cards under a group, plus one non-card lead (the Home
     * hero or More hero). Reduced gets the final frame immediately.
     */
    public static void staggerGroup(@Nullable ViewGroup group, @Nullable View lead) {
        if (group == null) {
            return;
        }
        String mode = profile(group.getContext());
        List<View> views = new ArrayList<>(MAX_STAGGER);
        if (lead != null && lead.getVisibility() == View.VISIBLE) {
            views.add(lead);
        }
        for (int i = 0; i < group.getChildCount() && views.size() < MAX_STAGGER; i++) {
            View child = group.getChildAt(i);
            if (child instanceof MaterialCardView && child.getVisibility() == View.VISIBLE) {
                views.add(child);
            }
        }
        for (int i = 0; i < views.size(); i++) {
            enter(views.get(i), i, mode);
        }
    }

    /** Stagger the first visible RecyclerView children once. */
    public static void enterList(@Nullable RecyclerView list) {
        if (list == null) {
            return;
        }
        String mode = profile(list.getContext());
        int count = Math.min(list.getChildCount(), MAX_STAGGER);
        for (int i = 0; i < count; i++) {
            View child = list.getChildAt(i);
            if (child == null) {
                continue;
            }
            enter(child, i, mode);
        }
    }

    /** Fade and rise a single item in sequence. */
    private static void enter(@Nullable View view, int index, String mode) {
        if (view == null) {
            return;
        }
        if (REDUCED.equals(mode)) {
            view.setAlpha(1f);
            view.setTranslationY(0f);
            return;
        }
        boolean rich = FULL.equals(mode);
        int step = rich ? 40 : 30;
        long delay = (long) index * step;
        view.setAlpha(0f);
        view.setTranslationY(dp(view, rich ? 10f : 6f));
        // Elegant spatial spring (suite tuning); opacity is effect-damped.
        springTo(view, DynamicAnimation.TRANSLATION_Y, 0f, 0.74f, 300f, delay);
        springTo(view, DynamicAnimation.ALPHA, 1f, 1f, 300f, delay);
    }

    /**
     * One spring-animated property. Spatial springs use damping 0.75-0.85 and
     * stiffness 150-300 (screens) or 600+ (buttons); effect springs are
     * critically damped (damping 1).
     */
    public static void springTo(
            @Nullable View view,
            DynamicAnimation.ViewProperty property,
            float target,
            float damping,
            float stiffness,
            long delayMs) {
        if (view == null) {
            return;
        }
        SpringAnimation animation = new SpringAnimation(view, property, target);
        animation.setSpring(new SpringForce(target)
                .setDampingRatio(damping)
                .setStiffness(stiffness));
        if (delayMs > 0L) {
            view.postDelayed(animation::start, delayMs);
        } else {
            animation.start();
        }
    }

    /** A static accent edge for the update badge; shown only when one exists. */
    public static void updateBadge(@Nullable TextView view, int colour, boolean active) {
        if (view == null) {
            return;
        }
        if (!active) {
            view.setForeground(null);
            return;
        }
        Drawable current = view.getForeground();
        LiveEdgeDrawable edge = current instanceof LiveEdgeDrawable
                ? (LiveEdgeDrawable) current
                : new LiveEdgeDrawable(colour, dp(view, 1f));
        edge.setGlow(true);
        edge.setAccent(colour);
        view.setForeground(edge);
        String mode = profile(view.getContext());
        edge.setAlpha(FULL.equals(mode) ? 0xC0 : (BALANCED.equals(mode) ? 0x96 : 0x78));
        view.invalidate();
    }

    /**
     * One animator drives all three Home status-chip edges on Full. Balanced
     * and Reduced keep a static edge instead of a loop.
     */
    public static final class EdgePulse {

        private final List<LiveEdgeDrawable> edges = new ArrayList<>(4);
        private ValueAnimator animator;

        public void apply(@Nullable TextView view, int colour) {
            if (view == null) {
                return;
            }
            Drawable current = view.getForeground();
            LiveEdgeDrawable edge = current instanceof LiveEdgeDrawable
                    ? (LiveEdgeDrawable) current
                    : new LiveEdgeDrawable(colour, dp(view, 1f));
            edge.setAccent(colour);
            view.setForeground(edge);
            if (!edges.contains(edge)) {
                edges.add(edge);
            }
        }

        public void start(Context context) {
            String mode = profile(context);
            if (FULL.equals(mode) && animator != null && animator.isStarted()) {
                return;
            }
            stop();
            if (edges.isEmpty()) {
                return;
            }
            if (FULL.equals(mode)) {
                animator = ValueAnimator.ofFloat(0f, 1f);
                animator.setDuration(2800L);
                animator.setRepeatCount(ValueAnimator.INFINITE);
                animator.setInterpolator(new LinearInterpolator());
                animator.addUpdateListener(animation -> {
                    float t = (float) animation.getAnimatedValue();
                    int alpha = 0x50 + Math.round(0x6C
                            * (0.5f + 0.5f * (float) Math.sin(t * Math.PI * 2d)));
                    for (int i = 0; i < edges.size(); i++) {
                        edges.get(i).setAlpha(alpha);
                    }
                });
                animator.start();
            } else {
                int alpha = BALANCED.equals(mode) ? 0x8A : 0x68;
                for (int i = 0; i < edges.size(); i++) {
                    edges.get(i).setAlpha(alpha);
                }
            }
        }

        public void stop() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        public void clear() {
            stop();
            edges.clear();
        }
    }
}
