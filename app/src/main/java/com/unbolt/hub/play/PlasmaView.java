// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.Random;

/**
 * Plasma — hold to pull the cloud toward your finger, flick to stir it, let go
 * to fire a shockwave. Pure touch: no sensor, works on every phone.
 */
public class PlasmaView extends View implements LifecycleToy {

    public interface Listener {
        void onStatus(String status);
    }

    private static final int COUNT = 170;
    private static final int PALETTE[] = {
            0xFF35C9F0, 0xFFB083FF, 0xFF7FE3FF, 0xFFFFFFFF, 0xFFFFB84D
    };

    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float[] px = new float[COUNT];
    private final float[] py = new float[COUNT];
    private final float[] vx = new float[COUNT];
    private final float[] vy = new float[COUNT];
    private final float[] size = new float[COUNT];
    private final int[] colour = new int[COUNT];
    private final float[] phase = new float[COUNT];
    private final Random random = new Random();

    private final int bgColour;
    private final float density;
    private final float scaledDensity;
    private final Choreographer.FrameCallback frameCallback;
    private boolean frameScheduled;
    private boolean animating;
    private long lastFrameNs;
    private long lastBumpMs;

    private float width;
    private float height;
    private float cx;
    private float cy;
    private float touchX;
    private float touchY;
    private boolean touching;
    private float swirl;

    @Nullable
    private Listener listener;

    public PlasmaView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        bgColour = Color.rgb(8, 10, 20);
        setBackgroundColor(bgColour);

        glowPaint.setStyle(Paint.Style.FILL);
        corePaint.setStyle(Paint.Style.FILL);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dp(2));
        textPaint.setColor(0xFF9AA4C4);
        textPaint.setTextSize(scaledDensity * 12f);

        frameCallback = new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                frameScheduled = false;
                if (!animating) {
                    return;
                }
                step(frameTimeNanos);
                invalidate();
                scheduleFrame();
            }
        };
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
        postStatus();
    }

    private float dp(float value) {
        return value * density;
    }

    private void scheduleFrame() {
        if (frameScheduled) {
            return;
        }
        frameScheduled = true;
        Choreographer.getInstance().postFrameCallback(frameCallback);
    }

    private void cancelFrame() {
        if (!frameScheduled) {
            return;
        }
        frameScheduled = false;
        Choreographer.getInstance().removeFrameCallback(frameCallback);
    }

    @Override
    public void start() {
        animating = true;
        lastFrameNs = 0;
        scheduleFrame();
        invalidate();
        postStatus();
    }

    @Override
    public void stop() {
        animating = false;
        cancelFrame();
        lastFrameNs = 0;
    }

    @Override
    public void destroy() {
        stop();
        listener = null;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (animating) {
            scheduleFrame();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelFrame();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        width = w;
        height = h;
        cx = w / 2f;
        cy = h / 2f;
        seed();
    }

    private void seed() {
        float radius = Math.min(width, height) * 0.28f;
        for (int i = 0; i < COUNT; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            float r = radius * (0.35f + random.nextFloat() * 0.75f);
            px[i] = cx + (float) Math.cos(angle) * r;
            py[i] = cy + (float) Math.sin(angle) * r;
            // give everything a little tangential speed so it starts orbiting
            float speed = dp(18) + random.nextFloat() * dp(26);
            vx[i] = (float) -Math.sin(angle) * speed;
            vy[i] = (float) Math.cos(angle) * speed;
            size[i] = dp(1.6f) + random.nextFloat() * dp(2.6f);
            colour[i] = PALETTE[random.nextInt(PALETTE.length)];
            phase[i] = random.nextFloat() * 6.28f;
        }
    }

    private void step(long nowNs) {
        if (lastFrameNs == 0) {
            lastFrameNs = nowNs;
            return;
        }
        float delta = Math.min(0.032f, (nowNs - lastFrameNs) / 1_000_000_000f);
        lastFrameNs = nowNs;
        swirl += delta * 0.35f;
        if (touching) {
            swirl += delta * 0.6f;
        }

        float pull = touching ? 2.6f : 1.05f;
        float damping = touching ? 0.988f : 0.994f;
        float maxSpeed = dp(520);

        for (int i = 0; i < COUNT; i++) {
            float dx = cx - px[i];
            float dy = cy - py[i];
            float distance = (float) Math.sqrt(dx * dx + dy * dy) + 0.001f;

            // Orbit: a pull toward the middle plus a sideways push, which is
            // what makes the cloud spin instead of collapsing.
            float ax = (dx / distance) * pull * dp(140);
            float ay = (dy / distance) * pull * dp(140);
            float swing = touching ? dp(320) : dp(150);
            ax += (-dy / distance) * swing;
            ay += (dx / distance) * swing;

            if (touching) {
                float fx = touchX - px[i];
                float fy = touchY - py[i];
                float fd = (float) Math.sqrt(fx * fx + fy * fy) + 0.001f;
                if (fd < dp(260)) {
                    float strength = (1f - fd / dp(260)) * dp(1500);
                    ax += (fx / fd) * strength;
                    ay += (fy / fd) * strength;
                }
            }

            // a little per-particle wobble so the cloud breathes
            phase[i] += delta * 2.4f;
            ax += (float) Math.cos(phase[i]) * dp(24);
            ay += (float) Math.sin(phase[i] * 1.3f) * dp(24);

            vx[i] = (vx[i] + ax * delta) * damping;
            vy[i] = (vy[i] + ay * delta) * damping;

            float speed = (float) Math.sqrt(vx[i] * vx[i] + vy[i] * vy[i]);
            if (speed > maxSpeed) {
                vx[i] = vx[i] / speed * maxSpeed;
                vy[i] = vy[i] / speed * maxSpeed;
            }

            px[i] += vx[i] * delta;
            py[i] += vy[i] * delta;

            // keep the cloud on screen with a soft bounce
            float margin = dp(6);
            if (px[i] < margin) {
                px[i] = margin;
                vx[i] = Math.abs(vx[i]) * 0.6f;
            } else if (px[i] > width - margin) {
                px[i] = width - margin;
                vx[i] = -Math.abs(vx[i]) * 0.6f;
            }
            if (py[i] < margin) {
                py[i] = margin;
                vy[i] = Math.abs(vy[i]) * 0.6f;
            } else if (py[i] > height - margin) {
                py[i] = height - margin;
                vy[i] = -Math.abs(vy[i]) * 0.6f;
            }
        }
    }

    private void burst(float x, float y) {
        float reach = dp(300);
        for (int i = 0; i < COUNT; i++) {
            float dx = px[i] - x;
            float dy = py[i] - y;
            float distance = (float) Math.sqrt(dx * dx + dy * dy) + 0.001f;
            if (distance > reach) {
                continue;
            }
            float strength = (1f - distance / reach) * dp(900);
            vx[i] += (dx / distance) * strength;
            vy[i] += (dy / distance) * strength;
        }
        Haptics.oneShot(getContext(), 18, 90);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touching = true;
                touchX = event.getX();
                touchY = event.getY();
                Haptics.oneShot(getContext(), 8, 60);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (touching) {
                    touchX = event.getX();
                    touchY = event.getY();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (touching) {
                    burst(event.getX(), event.getY());
                }
                touching = false;
                performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                touching = false;
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    private void postStatus() {
        if (listener != null) {
            listener.onStatus("hold to pull · release to fire");
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        // soft halo behind each particle, then the bright core
        for (int i = 0; i < COUNT; i++) {
            glowPaint.setColor(colour[i]);
            glowPaint.setAlpha(46);
            canvas.drawCircle(px[i], py[i], size[i] * 3.4f, glowPaint);
            corePaint.setColor(colour[i]);
            canvas.drawCircle(px[i], py[i], size[i], corePaint);
        }

        if (touching) {
            ringPaint.setColor(0x6635C9F0);
            canvas.drawCircle(touchX, touchY, dp(26) + (float) Math.sin(swirl * 2f) * dp(3), ringPaint);
            canvas.drawCircle(touchX, touchY, dp(6), corePaint);
        }

        if (width > 0) {
            canvas.drawText("plasma", dp(14), height - dp(14), textPaint);
        }
    }
}
