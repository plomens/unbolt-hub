// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.unbolt.hub.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * A tiny gravity sandbox: tilt to change the pull, rotate to stir, drag to throw.
 * The gyroscope is optional; the accelerometer is the only required sensor.
 */
public class GravityView extends View implements SensorEventListener, LifecycleToy {

    public interface Listener {
        void onStatus(String status);
    }

    public static final int MODE_EARTH = 0;
    public static final int MODE_MOON = 1;
    public static final int MODE_ZERO = 2;
    public static final int MODE_ORBIT = 3;
    public static final int MODE_REVERSE = 4;

    private static final int START_ORBS = 44;
    private static final int MAX_ORBS = 90;

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint orbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<Orb> orbs = new ArrayList<>();
    private final Random random = new Random();
    private final int[] palette = new int[5];

    // Hoisted out of onDraw: everything below is per-frame work otherwise.
    private final int bgColour;
    private final float density;
    private final float scaledDensity;
    private final float gridGap;
    private final Choreographer.FrameCallback frameCallback;
    private boolean frameScheduled;
    private String titleLabel = "";
    private int titleMode = -1;
    private String orbLabel = "";
    private int orbLabelCount = -1;

    private final SensorManager sensorManager;
    private final Sensor accelerometer;
    private final Sensor gyroscope;
    @Nullable
    private Listener listener;

    private int mode = MODE_EARTH;
    private float ax;
    private float ay;
    private float gyroZ;
    private float width;
    private float height;
    private float cx;
    private float cy;
    private float floorY;
    private long lastFrameNs;
    private long lastBumpMs;
    private boolean sensorStarted;
    private boolean animating;
    private boolean touching;
    private float lastTouchX;
    private float lastTouchY;
    private float touchTravel;

    public GravityView(Context context) {
        this(context, null);
    }

    public GravityView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setFocusable(true);
        setContentDescription("Gravity sandbox. Tilt to change gravity, rotate to stir, drag to throw orbs.");
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        gridGap = dp(42);
        bgColour = ContextCompat.getColor(context, R.color.uf_bg);
        frameCallback = this::onFrame;
        sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        accelerometer = sensorManager == null
                ? null : sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        gyroscope = sensorManager == null
                ? null : sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);

        palette[0] = ContextCompat.getColor(context, R.color.uf_green);
        palette[1] = ContextCompat.getColor(context, R.color.uf_cyan);
        palette[2] = ContextCompat.getColor(context, R.color.uf_accent);
        palette[3] = ContextCompat.getColor(context, R.color.uf_gold);
        palette[4] = ContextCompat.getColor(context, R.color.uf_purple);

        gridPaint.setColor(ContextCompat.getColor(context, R.color.uf_border));
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(dp(1));
        textPaint.setColor(ContextCompat.getColor(context, R.color.uf_text));
        textPaint.setTypeface(Typeface.MONOSPACE);
        textPaint.setTextSize(sp(11));
        dimPaint.setColor(ContextCompat.getColor(context, R.color.uf_dim));
        dimPaint.setTypeface(Typeface.MONOSPACE);
        dimPaint.setTextSize(sp(10));
        orbPaint.setStyle(Paint.Style.FILL);
        glowPaint.setStyle(Paint.Style.FILL);
        trailPaint.setStyle(Paint.Style.STROKE);
        trailPaint.setStrokeWidth(dp(2));
        trailPaint.setStrokeCap(Paint.Cap.ROUND);
        wellPaint.setColor(ContextCompat.getColor(context, R.color.uf_accent));
        wellPaint.setStyle(Paint.Style.STROKE);
        wellPaint.setStrokeWidth(dp(2));
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
        postStatus();
    }

    public void setMode(int mode) {
        this.mode = Math.max(MODE_EARTH, Math.min(MODE_REVERSE, mode));
        lastFrameNs = 0;
        titleMode = -1;
        Haptics.oneShot(getContext(), 18, 90);
        ToyStats.recordGravity(getContext(), this.mode, orbs.size());
        postStatus();
        scheduleFrame();
        invalidate();
    }

    public int getMode() {
        return mode;
    }

    public void reset() {
        orbs.clear();
        for (int i = 0; i < START_ORBS; i++) {
            addOrb(cx + random.nextFloat() * width * 0.24f - width * 0.12f,
                    cy + random.nextFloat() * height * 0.24f - height * 0.12f,
                    random.nextFloat() * 220f - 110f,
                    random.nextFloat() * 220f - 110f);
        }
        lastFrameNs = 0;
        ToyStats.recordGravity(getContext(), mode, orbs.size());
        postStatus();
        scheduleFrame();
        invalidate();
    }

    private void spawnBurst(float x, float y, int count) {
        for (int i = 0; i < count; i++) {
            addOrb(x, y, random.nextFloat() * 520f - 260f,
                    random.nextFloat() * 520f - 260f);
        }
        while (orbs.size() > MAX_ORBS) {
            orbs.remove(0);
        }
        ToyStats.recordGravity(getContext(), mode, orbs.size());
        Haptics.oneShot(getContext(), 14, 100);
        postStatus();
        scheduleFrame();
        invalidate();
    }

    private void addOrb(float x, float y, float vx, float vy) {
        Orb orb = new Orb();
        orb.x = Math.max(dp(6), Math.min(width - dp(6), x));
        orb.y = Math.max(dp(6), Math.min(floorY - dp(6), y));
        orb.previousX = orb.x;
        orb.previousY = orb.y;
        orb.vx = vx;
        orb.vy = vy;
        orb.radius = dp(3.2f + random.nextFloat() * 3.2f);
        orb.color = palette[random.nextInt(palette.length)];
        orbs.add(orb);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        width = w;
        height = h;
        cx = w / 2f;
        cy = h / 2f;
        floorY = h - dp(38);
        if (orbs.isEmpty()) {
            reset();
        } else {
            for (Orb orb : orbs) {
                orb.x = Math.max(orb.radius, Math.min(w - orb.radius, orb.x));
                orb.y = Math.max(orb.radius, Math.min(floorY - orb.radius, orb.y));
            }
        }
    }

    private void step(float delta) {
        float gravity = 80f;
        final int count = orbs.size();
        for (int i = 0; i < count; i++) {
            Orb orb = orbs.get(i);
            orb.previousX = orb.x;
            orb.previousY = orb.y;
            float gx = 0f;
            float gy = 0f;
            if (mode == MODE_EARTH) {
                gx = -ax * gravity;
                gy = ay * gravity;
            } else if (mode == MODE_MOON) {
                gx = -ax * gravity * 0.18f;
                gy = ay * gravity * 0.18f;
            } else if (mode == MODE_REVERSE) {
                gx = ax * gravity;
                gy = -ay * gravity;
            } else if (mode == MODE_ORBIT) {
                float dx = cx - orb.x;
                float dy = cy - orb.y;
                float distance = (float) Math.sqrt(dx * dx + dy * dy) + 1f;
                float force = Math.min(1100f, 6_000_000f / (distance * distance + 2000f));
                gx = dx / distance * force;
                gy = dy / distance * force;
            }
            if (gyroscope != null) {
                gx += -(orb.y - cy) * gyroZ * 1.8f;
                gy += (orb.x - cx) * gyroZ * 1.8f;
            }
            orb.vx += gx * delta;
            orb.vy += gy * delta;
            orb.vx *= 0.995f;
            orb.vy *= 0.995f;
            float speed = (float) Math.sqrt(orb.vx * orb.vx + orb.vy * orb.vy);
            float maxSpeed = 2400f;
            if (speed > maxSpeed) {
                orb.vx = orb.vx / speed * maxSpeed;
                orb.vy = orb.vy / speed * maxSpeed;
            }
            orb.x += orb.vx * delta;
            orb.y += orb.vy * delta;
            if (orb.x < orb.radius) {
                orb.x = orb.radius;
                orb.vx = Math.abs(orb.vx) * 0.72f;
                bump();
            } else if (orb.x > width - orb.radius) {
                orb.x = width - orb.radius;
                orb.vx = -Math.abs(orb.vx) * 0.72f;
                bump();
            }
            if (orb.y < orb.radius) {
                orb.y = orb.radius;
                orb.vy = Math.abs(orb.vy) * 0.72f;
                bump();
            } else if (orb.y > floorY - orb.radius) {
                orb.y = floorY - orb.radius;
                orb.vy = -Math.abs(orb.vy) * 0.72f;
                bump();
            }
        }
        resolveOrbCollisions();
    }

    private void resolveOrbCollisions() {
        final int count = orbs.size();
        for (int i = 0; i < count; i++) {
            Orb a = orbs.get(i);
            for (int j = i + 1; j < count; j++) {
                Orb b = orbs.get(j);
                float dx = b.x - a.x;
                float dy = b.y - a.y;
                float minDistance = a.radius + b.radius;
                float distanceSq = dx * dx + dy * dy;
                if (distanceSq >= minDistance * minDistance || distanceSq <= 0.0001f) {
                    continue;
                }
                float distance = (float) Math.sqrt(distanceSq);
                float nx = dx / distance;
                float ny = dy / distance;
                float overlap = minDistance - distance;
                a.x -= nx * overlap * 0.5f;
                a.y -= ny * overlap * 0.5f;
                b.x += nx * overlap * 0.5f;
                b.y += ny * overlap * 0.5f;
                float relativeX = b.vx - a.vx;
                float relativeY = b.vy - a.vy;
                float normalSpeed = relativeX * nx + relativeY * ny;
                if (normalSpeed < 0f) {
                    float impulse = -(1.85f) * normalSpeed * 0.5f;
                    a.vx -= impulse * nx;
                    a.vy -= impulse * ny;
                    b.vx += impulse * nx;
                    b.vy += impulse * ny;
                }
            }
        }
    }

    private void bump() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastBumpMs < 100) {
            return;
        }
        lastBumpMs = now;
        Haptics.oneShot(getContext(), 8, 55);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(bgColour);
        drawGrid(canvas);
        if (mode == MODE_ORBIT) {
            drawWell(canvas);
        }
        final int count = orbs.size();
        for (int i = 0; i < count; i++) {
            Orb orb = orbs.get(i);
            trailPaint.setColor(orb.color);
            trailPaint.setAlpha(70);
            canvas.drawLine(orb.previousX, orb.previousY, orb.x, orb.y, trailPaint);
            glowPaint.setColor(orb.color);
            glowPaint.setAlpha(28);
            canvas.drawCircle(orb.x, orb.y, orb.radius * 3.2f, glowPaint);
            glowPaint.setAlpha(55);
            canvas.drawCircle(orb.x, orb.y, orb.radius * 1.9f, glowPaint);
            orbPaint.setColor(orb.color);
            orbPaint.setAlpha(235);
            canvas.drawCircle(orb.x, orb.y, orb.radius, orbPaint);
            orbPaint.setColor(Color.WHITE);
            orbPaint.setAlpha(180);
            canvas.drawCircle(orb.x - orb.radius * 0.3f, orb.y - orb.radius * 0.3f,
                    orb.radius * 0.3f, orbPaint);
        }
        textPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(titleLabel(), dp(18), dp(28), textPaint);
        textPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(orbLabel(count), width - dp(18), dp(28), textPaint);
        dimPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(gyroscope != null
                        ? "tilt to pull · rotate to stir · drag to throw · tap to burst"
                        : "tilt to pull · drag to throw · tap to burst",
                cx, height - dp(22), dimPaint);
    }

    /** Built only when the mode changes; the draw path must not format strings. */
    private String titleLabel() {
        if (titleMode != mode) {
            titleMode = mode;
            titleLabel = "GRAVITY / " + modeName(mode).toUpperCase(Locale.US);
        }
        return titleLabel;
    }

    private String orbLabel(int count) {
        if (orbLabelCount != count) {
            orbLabelCount = count;
            orbLabel = count + " ORBS";
        }
        return orbLabel;
    }

    private void drawGrid(Canvas canvas) {
        gridPaint.setAlpha(50);
        for (float x = gridGap; x < width; x += gridGap) {
            canvas.drawLine(x, dp(44), x, height - dp(36), gridPaint);
        }
        for (float y = dp(44) + gridGap; y < floorY; y += gridGap) {
            canvas.drawLine(dp(14), y, width - dp(14), y, gridPaint);
        }
    }

    private void drawWell(Canvas canvas) {
        float radius = Math.min(width, height) * 0.18f;
        wellPaint.setAlpha(40);
        canvas.drawCircle(cx, cy, radius * 1.35f, wellPaint);
        wellPaint.setAlpha(140);
        canvas.drawCircle(cx, cy, radius, wellPaint);
        wellPaint.setAlpha(80);
        canvas.drawCircle(cx, cy, radius * 0.62f, wellPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touching = true;
                lastTouchX = event.getX();
                lastTouchY = event.getY();
                touchTravel = 0f;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!touching) {
                    return true;
                }
                float dx = event.getX() - lastTouchX;
                float dy = event.getY() - lastTouchY;
                touchTravel += (float) Math.sqrt(dx * dx + dy * dy);
                float radius = dp(150);
                for (Orb orb : orbs) {
                    float ox = orb.x - event.getX();
                    float oy = orb.y - event.getY();
                    if (ox * ox + oy * oy < radius * radius) {
                        orb.vx += dx * 4.5f;
                        orb.vy += dy * 4.5f;
                    }
                }
                lastTouchX = event.getX();
                lastTouchY = event.getY();
                scheduleFrame();
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                if (touchTravel < dp(12)) {
                    spawnBurst(event.getX(), event.getY(), 10);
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

    @Override
    public void onSensorChanged(SensorEvent event) {
        // Sensor callbacks only publish the input; stepping happens once per
        // display frame in onFrame so the motion stays smooth and the O(n²)
        // collision pass runs at the frame rate instead of the sensor rate.
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            ax += (event.values[0] - ax) * 0.18f;
            ay += (event.values[1] - ay) * 0.18f;
        } else if (event.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            gyroZ += (event.values[2] - gyroZ) * 0.18f;
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    private void onFrame(long frameTimeNanos) {
        frameScheduled = false;
        if (!animating) {
            return;
        }
        if (lastFrameNs == 0) {
            lastFrameNs = frameTimeNanos;
        } else {
            float delta = Math.min(0.032f, (frameTimeNanos - lastFrameNs) / 1_000_000_000f);
            lastFrameNs = frameTimeNanos;
            if (delta >= 0.001f) {
                step(delta);
            }
        }
        invalidate();
        if (animating && isAttachedToWindow()) {
            scheduleFrame();
        }
    }

    private void scheduleFrame() {
        if (frameScheduled || !isAttachedToWindow()) {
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
        if (sensorManager != null && accelerometer != null && !sensorStarted) {
            sensorStarted = sensorManager.registerListener(this, accelerometer,
                    SensorManager.SENSOR_DELAY_GAME);
            if (!sensorStarted) {
                postStatus("Motion sensor unavailable on this phone.");
            } else if (gyroscope != null) {
                sensorManager.registerListener(this, gyroscope, SensorManager.SENSOR_DELAY_GAME);
            }
        }
        animating = true;
        lastFrameNs = 0;
        postStatus();
        scheduleFrame();
        invalidate();
    }

    @Override
    public void stop() {
        animating = false;
        cancelFrame();
        if (!sensorStarted) {
            return;
        }
        sensorStarted = false;
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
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
        stop();
        super.onDetachedFromWindow();
    }

    @Override
    public void saveState(Bundle out) {
        out.putInt("mode", mode);
        out.putFloat("ax", ax);
        out.putFloat("ay", ay);
    }

    @Override
    public void restoreState(Bundle in) {
        mode = Math.max(MODE_EARTH, Math.min(MODE_REVERSE, in.getInt("mode", MODE_EARTH)));
        ax = in.getFloat("ax", 0f);
        ay = in.getFloat("ay", 0f);
        lastFrameNs = 0;
        titleMode = -1;
        postStatus();
        invalidate();
    }

    private void postStatus() {
        if (listener == null) {
            return;
        }
        listener.onStatus(String.format(Locale.US, "%s · %d orbs · %s · drag to throw",
                modeName(mode), orbs.size(),
                gyroscope == null ? "tilt only" : "gyro on"));
    }

    private void postStatus(String message) {
        if (listener != null) {
            listener.onStatus(message);
        }
    }

    public static String modeName(int mode) {
        switch (mode) {
            case MODE_MOON:
                return "Moon";
            case MODE_ZERO:
                return "Zero";
            case MODE_ORBIT:
                return "Orbit";
            case MODE_REVERSE:
                return "Reverse";
            default:
                return "Earth";
        }
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return value * scaledDensity;
    }

    private static final class Orb {
        float x;
        float y;
        float previousX;
        float previousY;
        float vx;
        float vy;
        float radius;
        int color;
    }
}
