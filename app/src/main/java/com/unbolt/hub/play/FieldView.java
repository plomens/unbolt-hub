// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.unbolt.hub.R;

import java.util.Locale;

/** Magnetometer toy: a live field gauge with a baseline you can zero away from metal. */
public class FieldView extends View implements SensorEventListener, LifecycleToy {

    public interface Listener {
        void onStatus(String status);
    }

    private static final int HISTORY = 140;

    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint statusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint waveTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();

    private final SensorManager sensorManager;
    private final Sensor magnetometer;
    @Nullable
    private Listener listener;

    // Draw-path constants: resolving colours and densities per frame was the
    // largest avoidable cost in this view.
    private final int bgColour;
    private final int strongColour;
    private final int fieldColour;
    private final int metalColour;
    private final int steadyColour;
    private final float density;
    private final float scaledDensity;
    private final float[] wavePoints = new float[HISTORY * 4];

    private final float[] history = new float[HISTORY];
    private int historyIndex;
    private int historyCount;
    private float x;
    private float y;
    private float z;
    private float magnitude;
    private float baseline;
    private boolean baselineSet;
    private boolean sensorStarted;
    private int accuracy = -1;
    private boolean soundEnabled;
    private long lastHapticMs;
    private long lastSoundMs;
    private long lastStatusMs;
    private ToneGenerator tone;

    // Cached text so a steady reading allocates nothing in onDraw.
    private int textKey = Integer.MIN_VALUE;
    private String valueText = "";
    private String zeroText = "";
    private String deltaText = "";
    private String statusText = "";

    // Session peak is kept in memory; the preference write is throttled off the
    // per-sample path (it used to run on every magnetometer sample).
    private float peakDelta;
    private long lastPeakSaveMs;

    public FieldView(Context context) {
        this(context, null);
    }

    public FieldView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setFocusable(true);
        setContentDescription("Magnetic field gauge. Move slowly to find magnets or metal.");
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        magnetometer = sensorManager == null
                ? null : sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);

        int accent = ContextCompat.getColor(context, R.color.uf_cyan);
        bgColour = ContextCompat.getColor(context, R.color.uf_bg);
        strongColour = ContextCompat.getColor(context, R.color.uf_lava);
        fieldColour = ContextCompat.getColor(context, R.color.uf_gold);
        metalColour = accent;
        steadyColour = ContextCompat.getColor(context, R.color.uf_green);
        ringPaint.setColor(ContextCompat.getColor(context, R.color.uf_border));
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dp(1));
        arcTrackPaint.setColor(ContextCompat.getColor(context, R.color.uf_panel_high));
        arcTrackPaint.setStyle(Paint.Style.STROKE);
        arcTrackPaint.setStrokeWidth(dp(9));
        arcTrackPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setColor(accent);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(dp(9));
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        needlePaint.setColor(accent);
        needlePaint.setStrokeWidth(dp(3));
        needlePaint.setStrokeCap(Paint.Cap.ROUND);
        valuePaint.setColor(ContextCompat.getColor(context, R.color.uf_text));
        valuePaint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        valuePaint.setTextAlign(Paint.Align.CENTER);
        valuePaint.setTextSize(sp(38));
        labelPaint.setColor(ContextCompat.getColor(context, R.color.uf_dim));
        labelPaint.setTypeface(Typeface.MONOSPACE);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTextSize(sp(11));
        statusPaint.setColor(accent);
        statusPaint.setTypeface(Typeface.MONOSPACE);
        statusPaint.setTextAlign(Paint.Align.CENTER);
        statusPaint.setTextSize(sp(13));
        wavePaint.setColor(accent);
        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeWidth(dp(2));
        wavePaint.setStrokeCap(Paint.Cap.ROUND);
        wavePaint.setStrokeJoin(Paint.Join.ROUND);
        waveTrackPaint.setColor(ContextCompat.getColor(context, R.color.uf_border));
        waveTrackPaint.setStyle(Paint.Style.STROKE);
        waveTrackPaint.setStrokeWidth(dp(1));
        dotPaint.setColor(accent);
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
        postStatus(true);
    }

    public void calibrate() {
        baseline = magnitude;
        baselineSet = true;
        historyIndex = 0;
        historyCount = 0;
        Haptics.oneShot(getContext(), 24, 160);
        postStatus(true);
        invalidate();
    }

    public boolean toggleSound() {
        soundEnabled = !soundEnabled;
        if (soundEnabled) {
            playTone();
        }
        postStatus(true);
        invalidate();
        return soundEnabled;
    }

    public boolean isSoundEnabled() {
        return soundEnabled;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(bgColour);
        if (magnetometer == null) {
            drawEmpty(canvas);
            return;
        }
        float width = getWidth();
        float height = getHeight();
        float cx = width / 2f;
        float cy = Math.min(height * 0.40f, width * 0.42f);
        float radius = Math.min(width * 0.30f, height * 0.23f);
        if (radius <= 0) {
            return;
        }
        drawGauge(canvas, cx, cy, radius);
        drawWave(canvas, width, height);
    }

    /** Rebuilds the three gauge labels only when a displayed digit changes. */
    private void updateText(float delta) {
        int key = Math.round(magnitude * 10f) * 73_856_093
                ^ Math.round(baseline * 10f) * 19_349_663
                ^ Math.round(delta * 10f) * 83_492_791;
        if (key == textKey) {
            return;
        }
        textKey = key;
        valueText = decimal(magnitude, false, 1);
        zeroText = "ZERO POINT " + decimal(baseline, false, 1);
        deltaText = decimal(delta, true, 1) + " µT from zero";
    }

    private void drawGauge(Canvas canvas, float cx, float cy, float radius) {
        labelPaint.setTextAlign(Paint.Align.CENTER);
        for (int i = 1; i <= 4; i++) {
            canvas.drawCircle(cx, cy, radius * i / 4f, ringPaint);
        }
        arcRect.set(cx - radius * 1.16f, cy - radius * 1.16f,
                cx + radius * 1.16f, cy + radius * 1.16f);
        canvas.drawArc(arcRect, 135, 270, false, arcTrackPaint);
        float fraction = Math.min(1f, magnitude / 200f);
        if (fraction > 0.001f) {
            canvas.drawArc(arcRect, 135, 270 * fraction, false, arcPaint);
        }

        float angle = (float) Math.toDegrees(Math.atan2(y, x));
        canvas.save();
        canvas.rotate(angle, cx, cy);
        canvas.drawLine(cx, cy - radius * 0.42f, cx, cy - radius * 0.78f, needlePaint);
        canvas.drawCircle(cx, cy - radius * 0.78f, dp(5), dotPaint);
        canvas.restore();

        float delta = magnitude - baseline;
        updateText(delta);
        canvas.drawText(valueText, cx, cy + valuePaint.getTextSize() * 0.18f, valuePaint);
        canvas.drawText("µT", cx, cy + valuePaint.getTextSize() * 0.62f, labelPaint);
        canvas.drawText(zeroText, cx, cy + radius * 1.16f + dp(22), labelPaint);

        statusPaint.setColor(statusColour(delta));
        canvas.drawText(statusLabel(delta), cx, cy + radius * 1.16f + dp(42), statusPaint);
        canvas.drawText(deltaText, cx, cy + radius * 1.16f + dp(60), labelPaint);
    }

    /** Cheap fixed-point formatting; String.format here was three allocations per frame. */
    static String decimal(float value, boolean signed, int decimals) {
        int factor = decimals == 1 ? 10 : 100;
        int scaled = Math.round(value * factor);
        boolean negative = scaled < 0;
        if (negative) {
            scaled = -scaled;
        }
        int whole = scaled / factor;
        int fraction = scaled % factor;
        StringBuilder out = new StringBuilder(10);
        if (negative) {
            out.append('-');
        } else if (signed) {
            out.append('+');
        }
        out.append(whole);
        if (decimals > 0) {
            out.append('.');
            if (decimals == 1) {
                out.append(fraction);
            } else {
                if (fraction < 10) {
                    out.append('0');
                }
                out.append(fraction);
            }
        }
        return out.toString();
    }

    private void drawWave(Canvas canvas, float width, float height) {
        float left = dp(22);
        float right = width - dp(22);
        float top = height - dp(86);
        float bottom = height - dp(30);
        if (right <= left || bottom <= top) {
            return;
        }
        canvas.drawLine(left, bottom, right, bottom, waveTrackPaint);
        if (historyCount < 2) {
            labelPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText("move the phone slowly near a magnet", left, top + dp(16), labelPaint);
            return;
        }
        float min = Float.MAX_VALUE;
        float max = -Float.MAX_VALUE;
        for (int i = 0; i < historyCount; i++) {
            float value = history[(historyIndex - historyCount + i + HISTORY) % HISTORY];
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        float range = Math.max(1f, max - min);
        float step = (right - left) / Math.max(1, HISTORY - 1);
        float scale = (bottom - top) / range;
        int points = 0;
        float lastX = left;
        float lastY = bottom
                - (history[(historyIndex - historyCount + HISTORY) % HISTORY] - min) * scale;
        for (int i = 1; i < historyCount; i++) {
            float value = history[(historyIndex - historyCount + i + HISTORY) % HISTORY];
            float px = left + i * step;
            float py = bottom - (value - min) * scale;
            // One drawLines call instead of one drawLine per sample.
            wavePoints[points++] = lastX;
            wavePoints[points++] = lastY;
            wavePoints[points++] = px;
            wavePoints[points++] = py;
            lastX = px;
            lastY = py;
        }
        canvas.drawLines(wavePoints, 0, points, wavePaint);
        labelPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("FIELD HISTORY", left, top - dp(6), labelPaint);
    }

    private void drawEmpty(Canvas canvas) {
        valuePaint.setTextSize(sp(18));
        canvas.drawText("No magnetic sensor", getWidth() / 2f, getHeight() / 2f, valuePaint);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("This phone does not expose a magnetic field sensor.",
                getWidth() / 2f, getHeight() / 2f + dp(28), labelPaint);
    }

    private int statusColour(float delta) {
        float absolute = Math.abs(delta);
        if (absolute > 100) {
            return strongColour;
        }
        if (absolute > 30) {
            return fieldColour;
        }
        if (absolute > 8) {
            return metalColour;
        }
        return steadyColour;
    }

    private String statusLabel(float delta) {
        float absolute = Math.abs(delta);
        if (absolute > 100) {
            return "STRONG MAGNET";
        }
        if (absolute > 30) {
            return "STRONG FIELD";
        }
        if (absolute > 8) {
            return "NEAR METAL";
        }
        return "STEADY";
    }

    private void postStatus(boolean force) {
        if (listener == null) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastStatusMs < 240) {
            return;
        }
        lastStatusMs = now;
        float delta = magnitude - baseline;
        listener.onStatus(String.format(Locale.US,
                "%s · %.1f µT · Δ %+.1f · %s · %s",
                statusLabel(delta), magnitude, delta,
                soundEnabled ? "sound on" : "sound off", accuracyLabel()));
    }

    private String accuracyLabel() {
        switch (accuracy) {
            case SensorManager.SENSOR_STATUS_ACCURACY_HIGH:
                return "accuracy high";
            case SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM:
                return "accuracy medium";
            case SensorManager.SENSOR_STATUS_ACCURACY_LOW:
                return "accuracy low";
            case SensorManager.SENSOR_STATUS_UNRELIABLE:
                return "accuracy unreliable";
            default:
                return "accuracy unknown";
        }
    }

    private void playTone() {
        long now = SystemClock.elapsedRealtime();
        if (!soundEnabled || now - lastSoundMs < 220) {
            return;
        }
        lastSoundMs = now;
        try {
            if (tone == null) {
                tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 28);
            }
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 28);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_MAGNETIC_FIELD) {
            return;
        }
        x = event.values[0];
        y = event.values[1];
        z = event.values[2];
        magnitude = (float) Math.sqrt(x * x + y * y + z * z);
        if (!baselineSet) {
            baseline = magnitude;
            baselineSet = true;
        }
        history[historyIndex] = magnitude;
        historyIndex = (historyIndex + 1) % HISTORY;
        historyCount = Math.min(HISTORY, historyCount + 1);

        long now = SystemClock.elapsedRealtime();
        float delta = Math.abs(magnitude - baseline);
        notePeak(delta, now);
        if (delta > 8 && now - lastHapticMs > 230) {
            lastHapticMs = now;
            Haptics.oneShot(getContext(), 10,
                    60 + Math.min(190, (int) (delta * 1.8f)));
        }
        if (delta > 22) {
            playTone();
        }
        postStatus(false);
        postInvalidateOnAnimation();
    }

    /**
     * Keeps the session peak in memory and only touches preferences once a
     * second. The previous version read and wrote prefs on every sample.
     */
    private void notePeak(float delta, long now) {
        float absolute = Math.abs(delta);
        if (absolute <= peakDelta) {
            return;
        }
        peakDelta = absolute;
        if (now - lastPeakSaveMs >= 1_000) {
            lastPeakSaveMs = now;
            ToyStats.recordFieldPeak(getContext(), peakDelta);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        this.accuracy = accuracy;
        postStatus(true);
    }

    @Override
    public void start() {
        if (sensorManager == null || magnetometer == null) {
            return;
        }
        if (!sensorStarted) {
            sensorStarted = sensorManager.registerListener(this, magnetometer,
                    SensorManager.SENSOR_DELAY_UI);
            if (!sensorStarted) {
                if (listener != null) {
                    listener.onStatus("Magnetic sensor unavailable on this phone.");
                }
                return;
            }
        }
        postStatus(true);
    }

    @Override
    public void stop() {
        flushPeak();
        if (!sensorStarted) {
            return;
        }
        sensorStarted = false;
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
    }

    private void flushPeak() {
        if (peakDelta > 0f) {
            ToyStats.recordFieldPeak(getContext(), peakDelta);
        }
    }

    @Override
    public void destroy() {
        stop();
        listener = null;
        if (tone != null) {
            tone.release();
            tone = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    @Override
    public void saveState(Bundle out) {
        out.putFloat("baseline", baseline);
        out.putBoolean("baselineSet", baselineSet);
        out.putBoolean("sound", soundEnabled);
    }

    @Override
    public void restoreState(Bundle in) {
        baseline = in.getFloat("baseline", 0f);
        baselineSet = in.getBoolean("baselineSet", false);
        soundEnabled = in.getBoolean("sound", false);
        peakDelta = 0f;
        textKey = Integer.MIN_VALUE;
        postStatus(true);
        invalidate();
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return value * scaledDensity;
    }
}
