// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import com.unbolt.hub.core.Prefs;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Rhythm toy: four pads play a growing sequence; repeat it back. Offline, no
 * sensors — just a timer and your ears/eyes.
 */
public class RhythmView extends View implements LifecycleToy {

    public interface Listener {
        void onStatus(String status);
    }

    private static final String BEST_KEY = "playground_rhythm_best";
    private static final int PADS = 4;
    private static final long FLASH_MS = 320;
    private static final long GAP_MS = 170;

    private final Paint padPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF[] pads = new RectF[PADS];
    private final int[] colours = {0xFF4ADE80, 0xFF22D3EE, 0xFFFFC46B, 0xFFB083FF};

    private final List<Integer> sequence = new ArrayList<>();
    private final Random random = new Random();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private int playing = -1;
    private int step = 0;
    private int level = 0;
    private int bestLevel;
    private boolean showing;
    private boolean accepting;

    @Nullable
    private Listener listener;

    public RhythmView(Context context) {
        super(context);
        bestLevel = Prefs.get(context).getInt(BEST_KEY, 0);
        textPaint.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < PADS; i++) {
            pads[i] = new RectF();
        }
        postStatus();
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
        postStatus();
    }

    private void postStatus() {
        if (listener == null) {
            return;
        }
        String text;
        if (showing) {
            text = "Watch the pattern…";
        } else if (accepting) {
            text = "Your turn — " + step + " of " + sequence.size();
        } else if (level > 0) {
            text = "Round " + level + (bestLevel > level ? " · best " + bestLevel : "");
        } else {
            text = bestLevel > 0 ? "Best round " + bestLevel + " — touch to start" : "Touch to start";
        }
        listener.onStatus(text);
    }

    private void beginRound() {
        sequence.clear();
        sequence.add(random.nextInt(PADS));
        level = 1;
        showSequence();
    }

    private void showSequence() {
        showing = true;
        accepting = false;
        step = 0;
        playIndex = 0;
        handler.postDelayed(this::playNext, 500);
        invalidate();
        postStatus();
    }

    private int playIndex;

    private void playNext() {
        if (!showing) {
            return;
        }
        if (playIndex >= sequence.size()) {
            playing = -1;
            showing = false;
            accepting = true;
            step = 0;
            invalidate();
            postStatus();
            return;
        }
        playing = sequence.get(playIndex);
        playIndex++;
        invalidate();
        handler.postDelayed(() -> playing = -1, FLASH_MS);
        handler.postDelayed(this::playNext, FLASH_MS + GAP_MS);
    }

    private void press(int pad) {
        if (!accepting) {
            if (!showing && sequence.isEmpty()) {
                beginRound();
            }
            return;
        }
        playing = pad;
        invalidate();
        handler.postDelayed(() -> playing = -1, 140);
        if (sequence.get(step) != pad) {
            accepting = false;
            step = 0;
            sequence.clear();
            level = 0;
            invalidate();
            postStatus();
            return;
        }
        step++;
        if (step >= sequence.size()) {
            accepting = false;
            level++;
            if (level > bestLevel) {
                bestLevel = level;
                Prefs.get(getContext()).edit().putInt(BEST_KEY, bestLevel).apply();
            }
            sequence.add(random.nextInt(PADS));
            handler.postDelayed(this::showSequence, 700);
        }
        invalidate();
        postStatus();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() != MotionEvent.ACTION_DOWN) {
            return super.onTouchEvent(event);
        }
        performClick();
        layoutPads();
        for (int i = 0; i < PADS; i++) {
            if (pads[i].contains(event.getX(), event.getY())) {
                press(i);
                return true;
            }
        }
        if (!showing && !accepting) {
            beginRound();
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    private void layoutPads() {
        float pad = getResources().getDisplayMetrics().density * 16f;
        float gap = getResources().getDisplayMetrics().density * 10f;
        float bottom = pad + 26f * getResources().getDisplayMetrics().density;
        float w = (getWidth() - pad * 2 - gap) / 2f;
        float h = (getHeight() - pad - bottom - gap) / 2f;
        for (int i = 0; i < PADS; i++) {
            float x = pad + (i % 2) * (w + gap);
            float y = pad + (i / 2) * (h + gap);
            pads[i].set(x, y, x + w, y + h);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        layoutPads();
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < PADS; i++) {
            boolean lit = playing == i;
            padPaint.setColor(lit ? colours[i] : 0xFF131A2C);
            canvas.drawRoundRect(pads[i], 18f * density, 18f * density, padPaint);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(1.5f * density);
            ringPaint.setColor(lit ? colours[i] : 0xFF36415C);
            canvas.drawRoundRect(pads[i], 18f * density, 18f * density, ringPaint);

            textPaint.setColor(lit ? 0xFF081018 : 0xFF9AA6C3);
            textPaint.setTextSize(22f * density);
            textPaint.setFakeBoldText(true);
            canvas.drawText(String.valueOf(i + 1),
                    pads[i].centerX(), pads[i].centerY() + 8f * density, textPaint);
        }
        textPaint.setColor(0xFF7D8794);
        textPaint.setTextSize(12f * density);
        textPaint.setFakeBoldText(false);
        String hint = showing ? "Watch…" : accepting ? ("Repeat " + step + "/" + sequence.size()) : "Touch any pad to start";
        canvas.drawText(hint, getWidth() / 2f, getHeight() - 14f * density, textPaint);
    }

    @Override
    public void start() {
        invalidate();
        postStatus();
    }

    @Override
    public void stop() {
        handler.removeCallbacksAndMessages(null);
        showing = false;
        accepting = false;
        playing = -1;
        invalidate();
        postStatus();
    }

    @Override
    public void destroy() {
        handler.removeCallbacksAndMessages(null);
    }

    @Override
    public void saveState(Bundle out) {
        out.putInt("rhythm_level", level);
        out.putInt("rhythm_best", bestLevel);
    }

    @Override
    public void restoreState(Bundle in) {
        bestLevel = in.getInt("rhythm_best", bestLevel);
        level = 0;
        sequence.clear();
        invalidate();
        postStatus();
    }

    /** Card line for ToyStats. */
    public static String summary(Context context) {
        int best = Prefs.get(context).getInt(BEST_KEY, 0);
        if (best <= 0) {
            return "no rounds yet";
        }
        return String.format(Locale.US, "best round %d", best);
    }
}
