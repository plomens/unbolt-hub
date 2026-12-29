// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Nullable;

/** The Home hero status ring: a rotating accent arc with a soft halo on Full. */
public final class StatusRingView extends View {

    private static final int DEFAULT_ACCENT = 0xFF3787FF;

    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ringRect = new RectF();

    private int accent = DEFAULT_ACCENT;
    private String motion = Motion.REDUCED;
    private float angle;
    private float haloStrength = 0.5f;
    private ValueAnimator animator;
    private Shader ringShader;
    private boolean attached;
    private boolean visible = true;
    private boolean windowVisible = true;

    public StatusRingView(Context context) {
        this(context, null);
    }

    public StatusRingView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dp(2f));
        ringPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(dp(1f));
        haloPaint.setStyle(Paint.Style.FILL);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setAccent(int colour) {
        if (accent != colour) {
            accent = colour;
            rebuildShaders();
            invalidate();
        }
    }

    public void setMotionMode(@Nullable String mode) {
        String next = mode == null ? Motion.REDUCED : mode;
        if (!next.equals(motion)) {
            motion = next;
            updateAnimator();
            invalidate();
        }
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        float inset = dp(2f) * 1.7f;
        ringRect.set(inset, inset, width - inset, height - inset);
        rebuildShaders();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width == 0 || height == 0) {
            return;
        }
        float cx = width / 2f;
        float cy = height / 2f;
        float radius = Math.min(width, height) / 2f;
        float ringRadius = Math.min(ringRect.width(), ringRect.height()) / 2f;

        if (Motion.FULL.equals(motion)) {
            haloPaint.setAlpha((int) (0x20 + 0x18 * haloStrength));
            canvas.drawCircle(cx, cy, radius, haloPaint);
            trackPaint.setShader(null);
            trackPaint.setColor(withAlpha(accent, 0x33));
            canvas.drawCircle(cx, cy, ringRadius, trackPaint);
            ringPaint.setShader(ringShader);
            canvas.save();
            canvas.rotate(angle, cx, cy);
            canvas.drawCircle(cx, cy, ringRadius, ringPaint);
            canvas.restore();
        } else if (Motion.BALANCED.equals(motion)) {
            haloPaint.setAlpha(0x16);
            canvas.drawCircle(cx, cy, radius, haloPaint);
            trackPaint.setColor(withAlpha(accent, 0x2A));
            canvas.drawCircle(cx, cy, ringRadius, trackPaint);
            ringPaint.setShader(null);
            ringPaint.setColor(withAlpha(accent, 0xCC));
            canvas.drawArc(ringRect, -90f, 245f, false, ringPaint);
        } else {
            trackPaint.setColor(withAlpha(accent, 0x24));
            canvas.drawCircle(cx, cy, ringRadius, trackPaint);
            ringPaint.setShader(null);
            ringPaint.setColor(withAlpha(accent, 0xB8));
            canvas.drawArc(ringRect, -90f, 245f, false, ringPaint);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        attached = true;
        visible = isShown();
        updateAnimator();
        super.onAttachedToWindow();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        updateAnimator();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        visible = isShown();
        updateAnimator();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        windowVisible = visibility == VISIBLE;
        updateAnimator();
    }

    private void updateAnimator() {
        boolean shouldRun = attached && visible && windowVisible
                && Motion.FULL.equals(motion) && Ui.animatorsEnabled();
        if (shouldRun) {
            if (animator == null) {
                animator = ValueAnimator.ofFloat(0f, 360f);
                animator.setDuration(16000L);
                animator.setRepeatCount(ValueAnimator.INFINITE);
                animator.setInterpolator(new LinearInterpolator());
                animator.addUpdateListener(animation -> {
                    angle = (float) animation.getAnimatedValue();
                    haloStrength = 0.5f + 0.5f * (float) Math.sin(Math.toRadians(angle));
                    invalidate();
                });
                animator.start();
            } else if (!animator.isStarted()) {
                animator.start();
            }
        } else {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            angle = 0f;
            haloStrength = 0.5f;
            invalidate();
        }
    }

    private void rebuildShaders() {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            ringShader = null;
            return;
        }
        float cx = width / 2f;
        float cy = height / 2f;
        float radius = Math.min(width, height) / 2f;
        int clear = accent & 0x00FFFFFF;
        ringShader = new SweepGradient(cx, cy,
                new int[]{clear, accent, accent, clear},
                new float[]{0f, 0.18f, 0.58f, 0.82f});
        haloPaint.setShader(new RadialGradient(cx, cy, radius,
                new int[]{withAlpha(accent, 0x70), withAlpha(accent, 0x28),
                        withAlpha(accent, 0x00)},
                new float[]{0.55f, 0.82f, 1f}, Shader.TileMode.CLAMP));
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private static int withAlpha(int colour, int alpha) {
        return (colour & 0x00FFFFFF) | (alpha << 24);
    }
}
