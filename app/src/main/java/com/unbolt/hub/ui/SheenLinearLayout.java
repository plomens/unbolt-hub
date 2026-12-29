// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import com.google.android.material.color.MaterialColors;

/**
 * Hero surface with the shared Vol.4 accent sweep. One thin diagonal beam,
 * transform-only, clipped to the rounded hero outline. Reduced motion leaves
 * the surface static.
 */
public class SheenLinearLayout extends LinearLayout {

    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint beam = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ValueAnimator animator;
    private float progress = 0.5f;
    private boolean attached;

    public SheenLinearLayout(Context context) {
        super(context);
        init();
    }

    public SheenLinearLayout(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public SheenLinearLayout(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setWillNotDraw(false);
        setClipToOutline(true);
        glow.setStyle(Paint.Style.STROKE);
        beam.setStyle(Paint.Style.STROKE);
        core.setStyle(Paint.Style.STROKE);
        glow.setStrokeCap(Paint.Cap.ROUND);
        beam.setStrokeCap(Paint.Cap.ROUND);
        core.setStrokeCap(Paint.Cap.ROUND);
        glow.setStrokeWidth(dp(7f));
        beam.setStrokeWidth(dp(2.5f));
        core.setStrokeWidth(dp(0.7f));
        accentPaint.setColor(MaterialColors.getColor(this,
                androidx.appcompat.R.attr.colorPrimary, 0xFF6F8CFF));
        // Family beam values (Manager GlowCard / Home LauncherGlowCard):
        // 7 / 2.5 / 0.7 dp at .06 / .09 / .14, so the hero sweeps exactly like
        // a lit card instead of three times brighter.
        glow.setColor(withAlpha(accentPaint.getColor(), 0.06f));
        beam.setColor(withAlpha(accentPaint.getColor(), 0.09f));
        core.setColor(withAlpha(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurface, Color.WHITE), 0.14f));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        startIfAllowed();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        stop();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            startIfAllowed();
        } else {
            stop();
        }
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) {
            startIfAllowed();
        } else {
            stop();
        }
    }

    private void startIfAllowed() {
        if (!attached || !isAttachedToWindow()) return;
        if (!Ui.animatorsEnabled() || Motion.REDUCED.equals(Motion.profile(getContext()))) {
            stop();
            progress = 0.5f;
            invalidate();
            return;
        }
        if (animator != null && animator.isRunning()) return;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(6200L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private void stop() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    private static int withAlpha(int color, float alpha) {
        return Color.argb(Math.round(alpha * 255f), Color.red(color), Color.green(color), Color.blue(color));
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float slope = h * 0.28f;
        float margin = dp(18f);
        float x = -slope - margin + (w + slope + margin * 2f) * progress;
        canvas.drawLine(x, 0f, x + slope, h, glow);
        canvas.drawLine(x, 0f, x + slope, h, beam);
        canvas.drawLine(x, 0f, x + slope, h, core);
    }
}
