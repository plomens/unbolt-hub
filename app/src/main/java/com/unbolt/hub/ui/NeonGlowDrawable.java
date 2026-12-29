// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * Neon edge glow: three concentric strokes on the card's own outline, each wider and
 * fainter than the last, all in the card's accent. Cheap (three drawRoundRect calls,
 * no blur API, no allocation per frame) and it reads as a glow bleeding off the edge.
 */
public final class NeonGlowDrawable extends Drawable {

    private static final float[] WIDTH_DP = {7f, 3f};
    private static final int[] ALPHA = {0x2E, 0x55};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private int accent = Color.WHITE;
    private float radiusDp = 18f;

    public NeonGlowDrawable(float density) {
        this.density = density;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setAccent(int accent) {
        this.accent = accent;
        invalidateSelf();
    }

    public void setRadiusDp(float radiusDp) {
        this.radiusDp = radiusDp;
        invalidateSelf();
    }

    @Override
    public void draw(Canvas canvas) {
        float inset = WIDTH_DP[WIDTH_DP.length - 1] * density / 2f;
        rect.set(inset, inset, getBounds().width() - inset, getBounds().height() - inset);
        float r = radiusDp * density;
        for (int i = 0; i < WIDTH_DP.length; i++) {
            paint.setStrokeWidth(WIDTH_DP[i] * density);
            paint.setColor(accent);
            paint.setAlpha(ALPHA[i]);
            canvas.drawRoundRect(rect, r, r, paint);
        }
    }

    @Override
    public void setAlpha(int alpha) {
        // fixed per-ring alphas; nothing to do
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
