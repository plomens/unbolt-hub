// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.Random;

/**
 * Sandbox — pour grains with a fingertip, watch them pile up, tip the pile over
 * by dragging through it. Pure touch, no sensor needed.
 *
 * The simulation is a small integer grid (one grain per cell) so a few thousand
 * grains stay cheap: every grain only checks the three cells below it.
 */
public class SandView extends View implements LifecycleToy {

    public interface Listener {
        void onStatus(String status);
    }

    private static final int EMPTY = 0;
    private static final int[] COLOURS = {
            0xFFE8C98A, 0xFFD9AE62, 0xFFC79446, 0xFFEFD9A8, 0xFFB68236
    };

    private final Paint grainPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clearPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random random = new Random();

    private final int bgColour;
    private final float density;
    private final float scaledDensity;
    private final Choreographer.FrameCallback frameCallback;

    private byte[] grid = new byte[0];
    private final float[][] points = new float[COLOURS.length][2 * 2048];
    private final int[] buckets = new int[COLOURS.length];
    private int cols;
    private int rows;
    private float cell;
    private int width;
    private int height;

    private boolean frameScheduled;
    private boolean animating;
    private long lastFrameNs;
    private long lastPourMs;
    private long lastBumpMs;

    private float touchX;
    private float touchY;
    private boolean touching;

    @Nullable
    private Listener listener;

    public SandView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        bgColour = android.graphics.Color.rgb(10, 12, 22);
        setBackgroundColor(bgColour);

        grainPaint.setStyle(Paint.Style.FILL);
        grainPaint.setStrokeCap(Paint.Cap.ROUND);
        hintPaint.setColor(0xFF9AA4C4);
        hintPaint.setTextSize(scaledDensity * 12f);
        clearPaint.setStyle(Paint.Style.FILL);
        clearPaint.setColor(0xFF0A0C16);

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
        cell = Math.max(dp(8), Math.min(dp(11), w / 44f));
        cols = Math.max(8, (int) (w / cell));
        rows = Math.max(8, (int) (h / cell));
        cell = Math.min(w / (float) cols, h / (float) rows);
        grid = new byte[cols * rows];
    }

    private void step(long nowNs) {
        if (lastFrameNs == 0) {
            lastFrameNs = nowNs;
            return;
        }
        long elapsed = nowNs - lastFrameNs;
        // 28 ms is roughly 35 fps for the grains: plenty of motion, half the work.
        // lastFrameNs only moves on a real step, otherwise the elapsed time is
        // reset on every vsync and a 60/120 Hz phone never reaches the threshold.
        if (elapsed < 26_000_000L) {
            return;
        }
        lastFrameNs = nowNs;

        // bottom-up so a grain can fall more than one cell per update without
        // tunnelling through the pile it lands on
        for (int y = rows - 2; y >= 0; y--) {
            int rowOffset = y * cols;
            int belowOffset = rowOffset + cols;
            for (int x = 0; x < cols; x++) {
                int index = rowOffset + x;
                byte value = grid[index];
                if (value == EMPTY) {
                    continue;
                }
                int below = belowOffset + x;
                if (grid[below] == EMPTY) {
                    grid[below] = value;
                    grid[index] = EMPTY;
                    continue;
                }
                // slide diagonally when the cell straight down is taken
                boolean leftFree = x > 0 && grid[below - 1] == EMPTY;
                boolean rightFree = x < cols - 1 && grid[below + 1] == EMPTY;
                if (leftFree && rightFree) {
                    if (random.nextBoolean()) {
                        leftFree = false;
                    } else {
                        rightFree = false;
                    }
                }
                if (leftFree) {
                    grid[below - 1] = value;
                    grid[index] = EMPTY;
                } else if (rightFree) {
                    grid[below + 1] = value;
                    grid[index] = EMPTY;
                }
            }
        }
        if (touching) {
            pour(touchX, touchY);
        }
    }

    private void pour(float x, float y) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastPourMs < 40) {
            return;
        }
        lastPourMs = now;
        int cellX = (int) (x / cell);
        int cellY = (int) (y / cell);
        if (cellX < 0 || cellX >= cols || cellY < 0 || cellY >= rows) {
            return;
        }
        for (int i = -1; i <= 1; i++) {
            int targetX = cellX + i;
            if (targetX < 0 || targetX >= cols) {
                continue;
            }
            int index = cellY * cols + targetX;
            if (grid[index] != EMPTY || random.nextInt(4) == 0) {
                continue;
            }
            grid[index] = (byte) (1 + random.nextInt(COLOURS.length));
        }
    }

    private void clear() {
        for (int i = 0; i < grid.length; i++) {
            grid[i] = EMPTY;
        }
        Haptics.oneShot(getContext(), 12, 70);
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touching = true;
                touchX = event.getX();
                touchY = event.getY();
                lastPourMs = 0;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (event.getPointerCount() > 1) {
                    // a second finger wipes the pile away
                    clear();
                    return true;
                }
                touching = true;
                touchX = event.getX();
                touchY = event.getY();
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                clear();
                return true;
            case MotionEvent.ACTION_UP:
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
            listener.onStatus("drag to pour · two fingers to clear");
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (grid.length == 0) {
            return;
        }
        canvas.drawRect(0, 0, width, height, clearPaint);

        // One pass over the grid, bucketed by colour, then one drawPoints call
        // per colour: five draw calls a frame instead of thousands of rects.
        final int colours = COLOURS.length;
        for (int c = 0; c < colours; c++) {
            buckets[c] = 0;
        }
        for (int i = 0; i < grid.length; i++) {
            int value = grid[i];
            if (value == EMPTY) {
                continue;
            }
            int bucket = value - 1;
            int index = buckets[bucket];
            if (index >= points[bucket].length / 2) {
                continue;
            }
            points[bucket][index * 2] = (i % cols) * cell + cell / 2f;
            points[bucket][index * 2 + 1] = (i / cols) * cell + cell / 2f;
            buckets[bucket] = index + 1;
        }

        grainPaint.setStrokeWidth(cell + 0.5f);
        for (int c = 0; c < colours; c++) {
            int count = buckets[c];
            if (count == 0) {
                continue;
            }
            grainPaint.setColor(COLOURS[c]);
            canvas.drawPoints(points[c], 0, count * 2, grainPaint);
        }

        canvas.drawText("drag to pour · two fingers to clear", dp(14), height - dp(14), hintPaint);
    }
}
