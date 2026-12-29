// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.unbolt.hub.R;
import com.unbolt.hub.core.Prefs;

import java.util.Locale;

/** Accelerometer maze: gravity moves the ball, walls answer with a tiny bump. */
public class TiltMazeView extends View implements SensorEventListener, LifecycleToy {

    public interface Listener {
        void onStatus(String status);
    }

    private static final String BEST_KEY = "playground_maze_best_";

    private final Paint pathPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wallEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ballPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ballGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint goalPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint startPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dimTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint overlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cellRect = new RectF();

    // Colours are resolved once; onDraw runs every frame and a Resources lookup
    // there is pure overhead.
    private final int bgColour;
    private final int greenColour;
    private final float density;
    private final float scaledDensity;

    private final SensorManager sensorManager;
    private final Sensor accelerometer;
    /** Vsync-driven simulation: one physics step and one frame of drawing per display frame. */
    private final Choreographer.FrameCallback frameCallback;
    private boolean frameScheduled;
    private String timeLabel = "";
    private long timeLabelTenths = -1;
    private String bestLabel = "";
    private long bestLabelLevel = -1;
    @Nullable
    private Listener listener;

    private Maze maze;
    private int level;
    private float cell;
    private float mazeLeft;
    private float mazeTop;
    private float radius;
    private float ballX;
    private float ballY;
    private float velocityX;
    private float velocityY;
    private float sensorX;
    private float sensorY;

    private long lastFrameNs;
    private long startMs;
    private long pausedElapsedMs;
    private long lastBumpMs;
    private boolean running;
    private boolean won;
    private boolean sensorStarted;
    private long bestMs;
    private boolean pendingRestore;
    private long restoreElapsedMs;
    private float restoreBallX = -1f;
    private float restoreBallY = -1f;

    public TiltMazeView(Context context) {
        this(context, null);
    }

    public TiltMazeView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setFocusable(true);
        setContentDescription("Tilt maze. Tilt the phone to roll the ball to the green goal.");
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        accelerometer = sensorManager == null
                ? null : sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        bestMs = Prefs.get(context).getLong(bestKey(), 0L);
        bgColour = ContextCompat.getColor(context, R.color.uf_bg);
        greenColour = ContextCompat.getColor(context, R.color.uf_green);

        pathPaint.setColor(ContextCompat.getColor(context, R.color.uf_input));
        wallPaint.setColor(ContextCompat.getColor(context, R.color.uf_border));
        wallEdgePaint.setColor(ContextCompat.getColor(context, R.color.uf_panel_high));
        ballPaint.setColor(greenColour);
        ballGlowPaint.setColor(Color.argb(48, 53, 208, 127));
        goalPaint.setColor(greenColour);
        startPaint.setColor(ContextCompat.getColor(context, R.color.uf_cyan));
        textPaint.setColor(ContextCompat.getColor(context, R.color.uf_text));
        textPaint.setTypeface(Typeface.MONOSPACE);
        textPaint.setTextSize(sp(12));
        dimTextPaint.setColor(ContextCompat.getColor(context, R.color.uf_dim));
        dimTextPaint.setTypeface(Typeface.MONOSPACE);
        dimTextPaint.setTextSize(sp(11));
        overlayPaint.setColor(Color.argb(220, 8, 10, 18));

        frameCallback = this::onFrame;
        maze = Maze.level(level);
        running = true;
        postStatus();
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
        postStatus();
    }

    public void newMaze() {
        level = (level + 1) % Maze.count();
        maze = Maze.level(level);
        bestMs = Prefs.get(getContext()).getLong(bestKey(), 0L);
        pausedElapsedMs = 0;
        startMs = 0;
        won = false;
        running = true;
        velocityX = 0;
        velocityY = 0;
        lastFrameNs = 0;
        timeLabelTenths = -1;
        placeBall();
        postStatus();
        scheduleFrame();
        invalidate();
    }

    private void placeBall() {
        if (cell <= 0) {
            return;
        }
        ballX = mazeLeft + (maze.startX + 0.5f) * cell;
        ballY = mazeTop + (maze.startY + 0.5f) * cell;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float padding = dp(8);
        float hud = dp(36);
        float availableWidth = Math.max(1, w - padding * 2);
        float availableHeight = Math.max(1, h - hud - padding * 2);
        cell = Math.min(availableWidth / maze.cols, availableHeight / maze.rows);
        mazeLeft = (w - cell * maze.cols) / 2f;
        float extraHeight = Math.max(0, (h - hud - cell * maze.rows) / 2f);
        mazeTop = hud + Math.min(extraHeight, dp(28));
        radius = cell * 0.26f;
        velocityX = 0;
        velocityY = 0;
        if (pendingRestore) {
            // A rotation rebuilt the view after layout: keep the clock and the
            // ball where the player left them instead of restarting the maze.
            pendingRestore = false;
            pausedElapsedMs = restoreElapsedMs;
            startMs = 0;
            if (restoreBallX >= 0 && restoreBallY >= 0) {
                ballX = restoreBallX;
                ballY = restoreBallY;
            } else {
                placeBall();
            }
        } else {
            pausedElapsedMs = 0;
            startMs = 0;
            won = false;
            placeBall();
        }
        timeLabelTenths = -1;
        lastFrameNs = 0;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (cell <= 0 || maze == null) {
            return;
        }
        canvas.drawColor(bgColour);
        drawHud(canvas);
        drawMaze(canvas);
        drawGoal(canvas);
        drawStart(canvas);
        drawBall(canvas);
        drawBottomHint(canvas);
        if (won) {
            drawWin(canvas);
        }
    }

    private void drawHud(Canvas canvas) {
        float baseline = Math.max(dp(23), mazeTop - dp(14));
        canvas.drawText(timeLabel(), dp(14), baseline, textPaint);
        String best = bestLabel();
        float width = dimTextPaint.measureText(best);
        canvas.drawText(best, getWidth() - dp(14) - width, baseline, dimTextPaint);
        canvas.drawLine(dp(12), baseline + dp(7), getWidth() - dp(12), baseline + dp(7),
                wallEdgePaint);
    }

    /** The clock only changes ten times a second; formatting it per frame was pure garbage. */
    private String timeLabel() {
        long tenths = elapsedMs() / 100;
        if (tenths != timeLabelTenths) {
            timeLabelTenths = tenths;
            timeLabel = timeText(tenths * 100);
        }
        return timeLabel;
    }

    private String bestLabel() {
        if (bestLabelLevel != level) {
            bestLabelLevel = level;
            bestLabel = bestMs > 0 ? "BEST " + timeText(bestMs) : "BEST --:--.-";
        }
        return bestLabel;
    }

    private void drawBottomHint(Canvas canvas) {
        float mazeBottom = mazeTop + cell * maze.rows;
        if (getHeight() - mazeBottom < dp(54)) {
            return;
        }
        dimTextPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("MOTION SENSOR", getWidth() / 2f,
                getHeight() - dp(24), dimTextPaint);
        dimTextPaint.setTextAlign(Paint.Align.LEFT);
    }

    private void drawMaze(Canvas canvas) {
        for (int y = 0; y < maze.rows; y++) {
            for (int x = 0; x < maze.cols; x++) {
                float left = mazeLeft + x * cell;
                float top = mazeTop + y * cell;
                if (maze.isWall(x, y)) {
                    cellRect.set(left + 1, top + 1, left + cell - 1, top + cell - 1);
                    canvas.drawRoundRect(cellRect, cell * 0.16f, cell * 0.16f, wallPaint);
                    cellRect.set(left + 2, top + 2, left + cell - 2, top + cell * 0.30f);
                    canvas.drawRoundRect(cellRect, cell * 0.12f, cell * 0.12f, wallEdgePaint);
                } else {
                    cellRect.set(left + cell * 0.06f, top + cell * 0.06f,
                            left + cell * 0.94f, top + cell * 0.94f);
                    canvas.drawRoundRect(cellRect, cell * 0.12f, cell * 0.12f, pathPaint);
                }
            }
        }
    }

    private void drawStart(Canvas canvas) {
        float x = mazeLeft + (maze.startX + 0.5f) * cell;
        float y = mazeTop + (maze.startY + 0.5f) * cell;
        startPaint.setAlpha(120);
        canvas.drawCircle(x, y, cell * 0.20f, startPaint);
        startPaint.setAlpha(255);
        canvas.drawCircle(x, y, cell * 0.09f, startPaint);
    }

    private void drawGoal(Canvas canvas) {
        float x = mazeLeft + (maze.goalX + 0.5f) * cell;
        float y = mazeTop + (maze.goalY + 0.5f) * cell;
        float pulse = (float) ((Math.sin(SystemClock.uptimeMillis() / 380f) + 1) * 0.5);
        goalPaint.setAlpha((int) (35 + pulse * 45));
        canvas.drawCircle(x, y, cell * (0.34f + pulse * 0.08f), goalPaint);
        goalPaint.setAlpha(255);
        canvas.drawCircle(x, y, cell * 0.20f, goalPaint);
        goalPaint.setColor(bgColour);
        canvas.drawCircle(x, y, cell * 0.10f, goalPaint);
        goalPaint.setColor(greenColour);
    }

    private void drawBall(Canvas canvas) {
        ballGlowPaint.setAlpha(42);
        canvas.drawCircle(ballX, ballY, radius * 2.3f, ballGlowPaint);
        ballGlowPaint.setAlpha(90);
        canvas.drawCircle(ballX, ballY, radius * 1.55f, ballGlowPaint);
        canvas.drawCircle(ballX, ballY, radius, ballPaint);
        ballPaint.setColor(Color.WHITE);
        ballPaint.setAlpha(210);
        canvas.drawCircle(ballX - radius * 0.30f, ballY - radius * 0.34f, radius * 0.30f, ballPaint);
        ballPaint.setColor(greenColour);
        ballPaint.setAlpha(255);
    }

    private void drawWin(Canvas canvas) {
        canvas.drawRect(0, 0, getWidth(), getHeight(), overlayPaint);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(sp(26));
        canvas.drawText("CLEARED", getWidth() / 2f, getHeight() / 2f - dp(8), textPaint);
        textPaint.setTextSize(sp(15));
        canvas.drawText(format(elapsedMs()), getWidth() / 2f, getHeight() / 2f + dp(24), textPaint);
        dimTextPaint.setTextAlign(Paint.Align.CENTER);
        dimTextPaint.setTextSize(sp(12));
        canvas.drawText("tap New maze for another", getWidth() / 2f, getHeight() / 2f + dp(52),
                dimTextPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(sp(12));
        dimTextPaint.setTextAlign(Paint.Align.LEFT);
        dimTextPaint.setTextSize(sp(11));
    }

    /**
     * One simulation step and one invalidate per display frame. The sensor
     * listener only publishes the tilt, so the physics no longer runs at
     * whatever rate the accelerometer happens to deliver (up to 200 Hz on some
     * phones) and the frame delta always matches what is on screen.
     */
    private void onFrame(long frameTimeNanos) {
        frameScheduled = false;
        if (!running || won || cell <= 0) {
            return;
        }
        step(frameTimeNanos);
        invalidate();
        if (running && !won && isAttachedToWindow()) {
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

    private void step(long nowNs) {
        if (!running || won) {
            return;
        }
        if (lastFrameNs == 0) {
            lastFrameNs = nowNs;
            return;
        }
        float delta = Math.min(0.032f, (nowNs - lastFrameNs) / 1_000_000_000f);
        lastFrameNs = nowNs;
        if (startMs == 0 && (Math.abs(sensorX) > 0.35f || Math.abs(sensorY) > 0.35f)) {
            startMs = SystemClock.elapsedRealtime();
        }

        float accelerationX = -sensorX / 9.81f;
        float accelerationY = sensorY / 9.81f;
        velocityX += accelerationX * delta * cell * 12f;
        velocityY += accelerationY * delta * cell * 12f;
        velocityX *= 0.992f;
        velocityY *= 0.992f;
        if (Math.abs(velocityX) < cell * 0.02f) {
            velocityX = 0f;
        }
        if (Math.abs(velocityY) < cell * 0.02f) {
            velocityY = 0f;
        }
        float maxSpeed = cell * 9f;
        velocityX = Math.max(-maxSpeed, Math.min(maxSpeed, velocityX));
        velocityY = Math.max(-maxSpeed, Math.min(maxSpeed, velocityY));

        ballX += velocityX * delta;
        ballY += velocityY * delta;
        resolveCollisions();

        float goalX = mazeLeft + (maze.goalX + 0.5f) * cell;
        float goalY = mazeTop + (maze.goalY + 0.5f) * cell;
        float dx = ballX - goalX;
        float dy = ballY - goalY;
        if (dx * dx + dy * dy < (radius + cell * 0.16f) * (radius + cell * 0.16f)) {
            finish();
        }
    }

    /**
     * One pass of circle-vs-box collisions.
     *
     * The old code resolved X and Y in separate passes and snapped the ball to
     * the wall on every frame it overlapped, which is why a ball resting
     * against a wall vibrated and could wedge in a corner: the correction never
     * separated it enough to stop overlapping, so it kept re-colliding.
     *
     * Now the contact normal comes from the closest point on the box, the ball
     * is pushed out along it (plus a hair of separation), and only the inward
     * normal velocity is removed. The tangential part survives, so the ball
     * slides along walls the way it should.
     */
    private void resolveCollisions() {
        float minX = mazeLeft + radius;
        float maxX = mazeLeft + cell * maze.cols - radius;
        float minY = mazeTop + radius;
        float maxY = mazeTop + cell * maze.rows - radius;

        for (int pass = 0; pass < 2; pass++) {
            boolean touched = false;
            for (int y = 0; y < maze.rows; y++) {
                for (int x = 0; x < maze.cols; x++) {
                    if (!maze.isWall(x, y)) {
                        continue;
                    }
                    float left = mazeLeft + x * cell;
                    float top = mazeTop + y * cell;
                    float right = left + cell;
                    float bottom = top + cell;
                    if (!overlaps(ballX, ballY, radius, left, top, right, bottom)) {
                        continue;
                    }
                    touched = true;

                    float nx;
                    float ny;
                    float push;
                    if (ballX > left && ballX < right && ballY > top && ballY < bottom) {
                        // Centre inside the cell: leave through the nearest face.
                        float dl = ballX - left;
                        float dr = right - ballX;
                        float dt = ballY - top;
                        float db = bottom - ballY;
                        float nearest = Math.min(Math.min(dl, dr), Math.min(dt, db));
                        nx = 0f;
                        ny = 0f;
                        if (nearest == dl) {
                            nx = -1f;
                            push = dl + radius;
                        } else if (nearest == dr) {
                            nx = 1f;
                            push = dr + radius;
                        } else if (nearest == dt) {
                            ny = -1f;
                            push = dt + radius;
                        } else {
                            ny = 1f;
                            push = db + radius;
                        }
                    } else {
                        float closestX = Math.max(left, Math.min(ballX, right));
                        float closestY = Math.max(top, Math.min(ballY, bottom));
                        float dx = ballX - closestX;
                        float dy = ballY - closestY;
                        float distance = (float) Math.sqrt(dx * dx + dy * dy);
                        if (distance < 0.0001f) {
                            continue;
                        }
                        nx = dx / distance;
                        ny = dy / distance;
                        push = radius - distance;
                    }
                    if (push <= 0f) {
                        continue;
                    }

                    ballX += nx * (push + 0.35f);
                    ballY += ny * (push + 0.35f);

                    float normalSpeed = velocityX * nx + velocityY * ny;
                    if (normalSpeed < 0f) {
                        // Bounce a little, keep the slide.
                        float restitution = 0.28f;
                        velocityX -= (1f + restitution) * normalSpeed * nx;
                        velocityY -= (1f + restitution) * normalSpeed * ny;
                        bump();
                    }
                }
            }
            if (!touched) {
                break;
            }
        }

        ballX = Math.max(minX, Math.min(maxX, ballX));
        ballY = Math.max(minY, Math.min(maxY, ballY));
    }

    private void bump() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastBumpMs < 80) {
            return;
        }
        lastBumpMs = now;
        Haptics.oneShot(getContext(), 10, 80);
    }

    private void finish() {
        if (startMs > 0) {
            pausedElapsedMs += SystemClock.elapsedRealtime() - startMs;
            startMs = 0;
        }
        won = true;
        running = false;
        long result = elapsedMs();
        if (bestMs == 0 || result < bestMs) {
            bestMs = result;
            bestLabelLevel = -1;
            Prefs.get(getContext()).edit().putLong(bestKey(), bestMs).apply();
        }
        Haptics.pattern(getContext(), new long[]{0, 24, 42, 48},
                new int[]{0, 180, 0, 255});
        postStatus();
        invalidate();
    }

    private long elapsedMs() {
        long active = startMs == 0 ? 0 : SystemClock.elapsedRealtime() - startMs;
        return pausedElapsedMs + active;
    }

    private static boolean overlaps(float cx, float cy, float radius,
                                    float left, float top, float right, float bottom) {
        float closestX = Math.max(left, Math.min(cx, right));
        float closestY = Math.max(top, Math.min(cy, bottom));
        float dx = cx - closestX;
        float dy = cy - closestY;
        return dx * dx + dy * dy < radius * radius;
    }

    private void postStatus() {
        if (listener == null) {
            return;
        }
        if (won) {
            listener.onStatus("Cleared in " + format(elapsedMs()) + " · best " + format(bestMs));
        } else {
            listener.onStatus("Maze " + (level + 1) + " of " + Maze.count()
                    + " · best " + (bestMs > 0 ? format(bestMs) : "--:--.-")
                    + " · tilt to roll");
        }
    }

    private static String format(long millis) {
        long safe = Math.max(0, millis);
        return String.format(Locale.US, "%02d:%04.1f", safe / 60_000, (safe % 60_000) / 1000f);
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return value * scaledDensity;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) {
            return;
        }
        // Only the tilt comes from the sensor; the simulation itself runs on the
        // Choreographer callback so it stays in step with the display.
        sensorX += (event.values[0] - sensorX) * 0.18f;
        sensorY += (event.values[1] - sensorY) * 0.18f;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    @Override
    public void start() {
        if (sensorManager != null && accelerometer != null && !sensorStarted) {
            sensorStarted = sensorManager.registerListener(this, accelerometer,
                    SensorManager.SENSOR_DELAY_GAME);
            if (!sensorStarted && listener != null) {
                listener.onStatus("Motion sensor unavailable on this phone.");
            }
        }
        lastFrameNs = 0;
        scheduleFrame();
        invalidate();
    }

    @Override
    public void stop() {
        cancelFrame();
        if (!sensorStarted) {
            return;
        }
        sensorStarted = false;
        if (startMs > 0) {
            pausedElapsedMs += SystemClock.elapsedRealtime() - startMs;
            startMs = 0;
        }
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
        if (running) {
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
        out.putInt("level", level);
        out.putLong("elapsed", elapsedMs());
        out.putBoolean("won", won);
        out.putFloat("ballX", ballX);
        out.putFloat("ballY", ballY);
    }

    @Override
    public void restoreState(Bundle in) {
        level = Math.floorMod(in.getInt("level", 0), Maze.count());
        maze = Maze.level(level);
        bestMs = Prefs.get(getContext()).getLong(bestKey(), 0L);
        restoreElapsedMs = in.getLong("elapsed", 0L);
        won = in.getBoolean("won", false);
        restoreBallX = in.getFloat("ballX", -1f);
        restoreBallY = in.getFloat("ballY", -1f);
        running = !won;
        startMs = 0;
        lastFrameNs = 0;
        pendingRestore = true;
        bestLabelLevel = -1;
        timeLabelTenths = -1;
        postStatus();
    }

    private String timeText(long millis) {
        return "TIME " + format(millis);
    }

    private String bestKey() {
        return BEST_KEY + level;
    }
}
