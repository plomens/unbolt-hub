// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import com.unbolt.hub.core.Prefs;

import java.util.Locale;

/**
 * Reaction toy: the panel turns green after a random delay; the touch that
 * follows is measured. No sensors, so it runs on every phone.
 *
 * States: idle → waiting → ready → done, with an "early" outcome when the panel
 * is touched before it turns green.
 */
public class ReactionView extends View implements LifecycleToy {

    public interface Listener {
        void onStatus(String status);
    }

    private static final String BEST_KEY = "playground_reaction_best_ms";
    private static final String LAST_KEY = "playground_reaction_last_ms";

    private static final int IDLE = 0;
    private static final int WAITING = 1;
    private static final int READY = 2;
    private static final int EARLY = 3;
    private static final int DONE = 4;

    private final Paint panelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF panel = new RectF();

    private int state = IDLE;
    private long readyAt;
    private long delayMs;
    private int lastMs;
    private int bestMs;

    @Nullable
    private Listener listener;
    private final Runnable reveal = this::reveal;

    public ReactionView(Context context) {
        super(context);
        setFocusable(true);
        bestMs = (int) Prefs.get(context).getLong(BEST_KEY, 0L);
        lastMs = (int) Prefs.get(context).getLong(LAST_KEY, 0L);
        textPaint.setTextAlign(Paint.Align.CENTER);
        hintPaint.setTextAlign(Paint.Align.CENTER);
        postStatus();
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
        postStatus();
    }

    public int bestMs() {
        return bestMs;
    }

    private void postStatus() {
        if (listener == null) {
            return;
        }
        String text;
        switch (state) {
            case WAITING:
                text = "Wait for green…";
                break;
            case READY:
                text = "Touch now";
                break;
            case EARLY:
                text = "Too early — touch to retry";
                break;
            case DONE:
                text = lastMs + " ms" + (bestMs > 0 ? " · best " + bestMs + " ms" : "");
                break;
            default:
                text = bestMs > 0 ? "Best " + bestMs + " ms — touch to start"
                        : "Touch to start";
        }
        listener.onStatus(text);
    }

    private void arm() {
        state = WAITING;
        delayMs = 900L + (long) (Math.random() * 2200L);
        readyAt = SystemClock.uptimeMillis() + delayMs;
        removeCallbacks(reveal);
        postDelayed(reveal, delayMs);
        invalidate();
        postStatus();
    }

    private void reveal() {
        if (state != WAITING) {
            return;
        }
        state = READY;
        readyAt = SystemClock.uptimeMillis();
        invalidate();
        postStatus();
    }

    private void hit() {
        switch (state) {
            case WAITING:
                removeCallbacks(reveal);
                state = EARLY;
                break;
            case READY:
                lastMs = (int) Math.max(0, SystemClock.uptimeMillis() - readyAt);
                if (bestMs == 0 || lastMs < bestMs) {
                    bestMs = lastMs;
                    Prefs.get(getContext()).edit().putLong(BEST_KEY, bestMs).apply();
                }
                Prefs.get(getContext()).edit().putLong(LAST_KEY, lastMs).apply();
                state = DONE;
                break;
            default:
                arm();
                return;
        }
        invalidate();
        postStatus();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            performClick();
            hit();
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float pad = getResources().getDisplayMetrics().density * 16f;
        panel.set(pad, pad, getWidth() - pad, getHeight() - pad);

        int fill;
        int labelColour;
        switch (state) {
            case READY:
                fill = 0xFF30D158;
                labelColour = 0xFF06120A;
                break;
            case EARLY:
                fill = 0xFFFF453A;
                labelColour = Color.WHITE;
                break;
            case WAITING:
                fill = 0xFF3A3120;
                labelColour = 0xFFFFB84D;
                break;
            case DONE:
                fill = 0xFF1D2A22;
                labelColour = 0xFF9BE7B4;
                break;
            default:
                fill = 0xFF20242C;
                labelColour = Color.WHITE;
        }
        panelPaint.setColor(fill);
        panelPaint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(panel, pad, pad, panelPaint);

        String big;
        switch (state) {
            case WAITING:
                big = "Wait…";
                break;
            case READY:
                big = "NOW";
                break;
            case EARLY:
                big = "Too early";
                break;
            case DONE:
                big = lastMs + " ms";
                break;
            default:
                big = "Reaction";
        }
        float density = getResources().getDisplayMetrics().density;
        float bigPx = Math.min(Math.min(getWidth(), getHeight()) * 0.11f, 72f * density);
        textPaint.setColor(labelColour);
        textPaint.setTextSize(bigPx);
        textPaint.setFakeBoldText(true);
        canvas.drawText(big, getWidth() / 2f, getHeight() / 2f + textPaint.getTextSize() * 0.35f, textPaint);

        hintPaint.setColor(labelColour);
        hintPaint.setAlpha(190);
        hintPaint.setTextSize(13f * density);
        hintPaint.setFakeBoldText(false);
        String hint = state == DONE
                ? (bestMs > 0 ? "Best " + bestMs + " ms · touch to go again" : "Touch to go again")
                : "The panel turns green after a random delay";
        canvas.drawText(hint, getWidth() / 2f, getHeight() / 2f + bigPx * 1.35f, hintPaint);
    }

    @Override
    public void start() {
        if (state != WAITING) {
            state = IDLE;
        }
        invalidate();
        postStatus();
    }

    @Override
    public void stop() {
        removeCallbacks(reveal);
        if (state == WAITING) {
            state = IDLE;
            invalidate();
            postStatus();
        }
    }

    @Override
    public void destroy() {
        removeCallbacks(reveal);
    }

    @Override
    public void saveState(Bundle out) {
        out.putInt("reaction_state", state);
        out.putInt("reaction_best", bestMs);
        out.putInt("reaction_last", lastMs);
    }

    @Override
    public void restoreState(Bundle in) {
        bestMs = in.getInt("reaction_best", bestMs);
        lastMs = in.getInt("reaction_last", lastMs);
        state = IDLE;
        invalidate();
        postStatus();
    }

    /** Used by ToyStats for the card line. */
    public static String summary(Context context) {
        long best = Prefs.get(context).getLong(BEST_KEY, 0L);
        if (best <= 0) {
            return "no runs yet";
        }
        return String.format(Locale.US, "best %d ms", best);
    }
}
