// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.unbolt.hub.R;

import java.util.Arrays;
import java.util.Locale;

/** Four-track, eight-step haptic sequencer. No audio, no samples, just touch. */
public class BuzzView extends View implements LifecycleToy {

    public interface Listener {
        void onStatus(String status);
    }

    private static final int TRACKS = 4;
    private static final int STEPS = 8;
    /** Step numbers are drawn every frame; keep them as constants instead of allocating. */
    private static final String[] STEP_LABELS = {"1", "2", "3", "4", "5", "6", "7", "8"};
    private static final long[] EMPTY_PATTERN = new long[0];

    private final boolean[][] pads = new boolean[TRACKS][STEPS];
    private final Paint cellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint playheadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cellRect = new RectF();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = this::tick;

    // Per-frame constants and buffers: the draw path and the sequencer must not
    // allocate while the loop is running.
    private final int bgColour;
    private final int textColour;
    private final float density;
    private final float scaledDensity;
    private final float trackLabelSize;
    private final float headerSize;
    private final long[][] patternTimings = new long[STEPS][];
    private final int[][] patternAmplitudes = new int[STEPS][];
    private final int[] amplitudeScratch = new int[20];
    private String bpmLabel = "";
    private int bpmLabelValue = -1;

    private final int[] trackColours = new int[TRACKS];
    private final int[] trackAmplitudes = {255, 180, 120, 220};
    private final int[] trackOffsets = {0, 30, 10, 50};
    private final int[] trackDurations = {26, 18, 8, 12};
    private final String[] trackLabels = {"LOW", "MID", "TAP", "HIGH"};

    @Nullable
    private Listener listener;
    private int bpm = 100;
    private int playhead;
    private int presetIndex;
    private boolean playing;
    private float gridLeft;
    private float gridTop;
    private float gridRight;
    private float gridBottom;
    private float cellWidth;
    private float cellHeight;

    public BuzzView(Context context) {
        this(context, null);
    }

    public BuzzView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setFocusable(true);
        setContentDescription("Vibration pattern. Four tracks, eight steps. Tap a pad to toggle it.");
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        bgColour = ContextCompat.getColor(context, R.color.uf_bg);
        textColour = ContextCompat.getColor(context, R.color.uf_text);
        trackLabelSize = sp(9);
        headerSize = sp(11);
        trackColours[0] = ContextCompat.getColor(context, R.color.uf_green);
        trackColours[1] = ContextCompat.getColor(context, R.color.uf_gold);
        trackColours[2] = ContextCompat.getColor(context, R.color.uf_cyan);
        trackColours[3] = ContextCompat.getColor(context, R.color.uf_purple);

        cellPaint.setColor(ContextCompat.getColor(context, R.color.uf_panel));
        activePaint.setColor(ContextCompat.getColor(context, R.color.uf_green));
        edgePaint.setColor(ContextCompat.getColor(context, R.color.uf_border));
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(dp(1));
        textPaint.setColor(textColour);
        textPaint.setTypeface(Typeface.MONOSPACE);
        textPaint.setTextSize(sp(11));
        dimPaint.setColor(ContextCompat.getColor(context, R.color.uf_dim));
        dimPaint.setTypeface(Typeface.MONOSPACE);
        dimPaint.setTextSize(sp(10));
        playheadPaint.setColor(ContextCompat.getColor(context, R.color.uf_accent));
        playheadPaint.setStyle(Paint.Style.STROKE);
        playheadPaint.setStrokeWidth(dp(2));

        applyPreset(0, false);
    }

    public void applyPreset(int index) {
        applyPreset(index, true);
    }

    private void applyPreset(int index, boolean record) {
        presetIndex = Math.max(0, Math.min(3, index));
        invalidatePatterns();
        for (int track = 0; track < TRACKS; track++) {
            for (int step = 0; step < STEPS; step++) {
                pads[track][step] = false;
            }
        }
        if (presetIndex == 1) {
            pads[0][0] = true;
            pads[0][4] = true;
            pads[1][2] = true;
            pads[1][6] = true;
            pads[2][0] = true;
            pads[2][2] = true;
            pads[2][4] = true;
            pads[2][6] = true;
            pads[3][7] = true;
        } else if (presetIndex == 2) {
            pads[0][0] = true;
            pads[0][2] = true;
            pads[1][4] = true;
            pads[1][6] = true;
            pads[2][1] = true;
            pads[2][5] = true;
            pads[3][7] = true;
        } else if (presetIndex == 3) {
            pads[0][0] = true;
            pads[1][4] = true;
            pads[3][7] = true;
        } else {
            pads[0][0] = true;
            pads[0][4] = true;
            pads[1][2] = true;
            pads[1][6] = true;
            pads[2][0] = true;
            pads[2][2] = true;
            pads[2][4] = true;
            pads[2][6] = true;
            pads[3][7] = true;
        }
        if (record) {
            ToyStats.recordBuzz(getContext(), bpm, presetIndex);
            postStatus();
            invalidate();
        }
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
        postStatus();
    }

    public void togglePlay() {
        if (playing) {
            stopPlayback();
        } else {
            startPlayback();
        }
    }

    public boolean isPlaying() {
        return playing;
    }

    /** Current preset index, or -1 once the pattern has been edited by hand. */
    public int getPreset() {
        return presetIndex;
    }

    private void startPlayback() {
        playing = true;
        playhead = 0;
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        postStatus();
    }

    private void stopPlayback() {
        playing = false;
        handler.removeCallbacks(ticker);
        postStatus();
        invalidate();
    }

    private void tick() {
        if (!playing) {
            return;
        }
        triggerStep(playhead);
        playhead = (playhead + 1) % STEPS;
        invalidate();
        handler.postDelayed(ticker, Math.max(80, 30_000 / bpm));
    }

    public void clear() {
        invalidatePatterns();
        for (int track = 0; track < TRACKS; track++) {
            for (int step = 0; step < STEPS; step++) {
                pads[track][step] = false;
            }
        }
        presetIndex = -1;
        stopPlayback();
        ToyStats.recordBuzz(getContext(), bpm, presetIndex);
        Haptics.oneShot(getContext(), 18, 90);
        postStatus();
        invalidate();
    }

    public void setBpm(int value) {
        bpm = Math.max(60, Math.min(180, value));
        ToyStats.recordBuzz(getContext(), bpm, presetIndex);
        if (playing) {
            handler.removeCallbacks(ticker);
            handler.post(ticker);
        }
        postStatus();
        invalidate();
    }

    public int getBpm() {
        return bpm;
    }

    private void triggerStep(int step) {
        long[] timings = stepTimings(step);
        if (timings == null) {
            return;
        }
        Haptics.pattern(getContext(), timings, patternAmplitudes[step]);
    }

    /**
     * Builds the waveform for one step once per pattern change. During playback
     * this allocates nothing, so the sequencer cannot cause GC churn while the
     * motor is running.
     */
    @Nullable
    private long[] stepTimings(int step) {
        long[] cached = patternTimings[step];
        if (cached != null) {
            return cached.length == 0 ? null : cached;
        }
        Arrays.fill(amplitudeScratch, 0);
        for (int track = 0; track < TRACKS; track++) {
            if (!pads[track][step]) {
                continue;
            }
            int from = trackOffsets[track] / 5;
            int to = Math.min(20, from + Math.max(1, trackDurations[track] / 5));
            for (int slot = from; slot < to; slot++) {
                amplitudeScratch[slot] = Math.max(amplitudeScratch[slot], trackAmplitudes[track]);
            }
        }
        long[] timingScratch = new long[20];
        int[] valueScratch = new int[20];
        int segments = 0;
        int index = 0;
        while (index < amplitudeScratch.length) {
            int value = amplitudeScratch[index];
            int end = index;
            while (end < amplitudeScratch.length && amplitudeScratch[end] == value) {
                end++;
            }
            timingScratch[segments] = (long) (end - index) * 5L;
            valueScratch[segments] = value;
            segments++;
            index = end;
        }
        if (segments < 2) {
            patternTimings[step] = EMPTY_PATTERN;
            return null;
        }
        long[] timings = Arrays.copyOf(timingScratch, segments);
        patternAmplitudes[step] = Arrays.copyOf(valueScratch, segments);
        patternTimings[step] = timings;
        return timings;
    }

    private void invalidatePatterns() {
        Arrays.fill(patternTimings, null);
        Arrays.fill(patternAmplitudes, null);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(bgColour);
        float width = getWidth();
        float height = getHeight();
        textPaint.setColor(textColour);
        textPaint.setTextSize(headerSize);
        textPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("BUZZ / VIBRATION PATTERN", dp(18), dp(28), textPaint);
        textPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(bpmLabel(), width - dp(18), dp(28), textPaint);

        gridLeft = dp(48);
        gridTop = dp(62);
        gridRight = width - dp(18);
        gridBottom = height - dp(64);
        if (gridRight <= gridLeft || gridBottom <= gridTop) {
            return;
        }
        cellWidth = (gridRight - gridLeft) / STEPS;
        cellHeight = (gridBottom - gridTop) / TRACKS;

        dimPaint.setTextAlign(Paint.Align.CENTER);
        for (int step = 0; step < STEPS; step++) {
            canvas.drawText(STEP_LABELS[step],
                    gridLeft + cellWidth * (step + 0.5f), gridTop - dp(10), dimPaint);
        }
        for (int track = 0; track < TRACKS; track++) {
            float centerY = gridTop + cellHeight * (track + 0.5f);
            textPaint.setColor(trackColours[track]);
            textPaint.setTextAlign(Paint.Align.RIGHT);
            textPaint.setTextSize(trackLabelSize);
            canvas.drawText(trackLabels[track], gridLeft - dp(8), centerY + dp(3), textPaint);
            for (int step = 0; step < STEPS; step++) {
                float left = gridLeft + step * cellWidth + dp(2);
                float top = gridTop + track * cellHeight + dp(2);
                float right = gridLeft + (step + 1) * cellWidth - dp(2);
                float bottom = gridTop + (track + 1) * cellHeight - dp(2);
                cellRect.set(left, top, right, bottom);
                if (pads[track][step]) {
                    activePaint.setColor(trackColours[track]);
                    activePaint.setAlpha(step == playhead && playing ? 255 : 190);
                    canvas.drawRoundRect(cellRect, dp(8), dp(8), activePaint);
                } else {
                    canvas.drawRoundRect(cellRect, dp(8), dp(8), cellPaint);
                    canvas.drawRoundRect(cellRect, dp(8), dp(8), edgePaint);
                }
            }
        }
        if (playing) {
            float left = gridLeft + playhead * cellWidth;
            cellRect.set(left, gridTop - dp(3), left + cellWidth, gridBottom + dp(3));
            canvas.drawRoundRect(cellRect, dp(9), dp(9), playheadPaint);
        }
        dimPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("tap a pad to toggle · Play / Stop to feel the loop",
                width / 2f, height - dp(26), dimPaint);
    }

    private String bpmLabel() {
        if (bpmLabelValue != bpm) {
            bpmLabelValue = bpm;
            bpmLabel = bpm + " beats/min";
        }
        return bpmLabel;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() != MotionEvent.ACTION_DOWN) {
            return true;
        }
        if (cellWidth <= 0 || cellHeight <= 0
                || event.getX() < gridLeft || event.getX() > gridRight
                || event.getY() < gridTop || event.getY() > gridBottom) {
            return false;
        }
        int step = (int) ((event.getX() - gridLeft) / cellWidth);
        int track = (int) ((event.getY() - gridTop) / cellHeight);
        if (step < 0 || step >= STEPS || track < 0 || track >= TRACKS) {
            return false;
        }
        pads[track][step] = !pads[track][step];
        presetIndex = -1;
        invalidatePatterns();
        ToyStats.recordBuzz(getContext(), bpm, presetIndex);
        Haptics.oneShot(getContext(), 16, trackAmplitudes[track]);
        performClick();
        postStatus();
        invalidate();
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    private void postStatus() {
        if (listener == null) {
            return;
        }
        listener.onStatus(String.format(Locale.US, "%s · %s · %d beats/min · %d steps",
                playing ? "playing" : "ready", ToyStats.presetName(presetIndex),
                bpm, STEPS));
    }

    @Override
    public void start() {
        // Playback is explicitly started by the user.
    }

    @Override
    public void stop() {
        if (playing) {
            stopPlayback();
        }
    }

    @Override
    public void destroy() {
        handler.removeCallbacks(ticker);
        playing = false;
        listener = null;
    }

    @Override
    public void saveState(Bundle out) {
        int mask = 0;
        for (int track = 0; track < TRACKS; track++) {
            for (int step = 0; step < STEPS; step++) {
                if (pads[track][step]) {
                    mask |= 1 << (track * STEPS + step);
                }
            }
        }
        out.putInt("pads", mask);
        out.putInt("bpm", bpm);
        out.putInt("preset", presetIndex);
    }

    @Override
    public void restoreState(Bundle in) {
        int mask = in.getInt("pads", -1);
        if (mask >= 0) {
            invalidatePatterns();
            for (int track = 0; track < TRACKS; track++) {
                for (int step = 0; step < STEPS; step++) {
                    pads[track][step] = (mask & (1 << (track * STEPS + step))) != 0;
                }
            }
        }
        bpm = Math.max(60, Math.min(180, in.getInt("bpm", bpm)));
        presetIndex = in.getInt("preset", presetIndex);
        bpmLabelValue = -1;
        postStatus();
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(ticker);
        playing = false;
        super.onDetachedFromWindow();
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return value * scaledDensity;
    }
}
