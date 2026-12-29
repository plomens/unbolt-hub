// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** A 1 dp gradient rim for chips and badges, with an optional soft inner glow. */
final class LiveEdgeDrawable extends Drawable {

    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF edgeRect = new RectF();
    private final RectF glowRect = new RectF();
    private final float edgeWidth;

    private int accent;
    private int alpha = 0xFF;
    private boolean glow;
    private Shader edgeShader;
    private Shader glowShader;

    LiveEdgeDrawable(int accent, float edgeWidth) {
        this.accent = accent;
        this.edgeWidth = Math.max(1f, edgeWidth);
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(this.edgeWidth);
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(this.edgeWidth * 3.5f);
    }

    void setAccent(int colour) {
        if (accent != colour) {
            accent = colour;
            rebuildShaders();
            invalidateSelf();
        }
    }

    void setGlow(boolean enabled) {
        if (glow != enabled) {
            glow = enabled;
            invalidateSelf();
        }
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) {
            return;
        }
        float radius = Math.min(bounds.width(), bounds.height()) / 2f;
        edgeRect.set(bounds);
        edgeRect.inset(edgeWidth / 2f, edgeWidth / 2f);
        if (glow) {
            // Keep the halo in the outer few dp so the badge text keeps its
            // full contrast against the chip background.
            glowRect.set(bounds);
            glowPaint.setShader(glowShader);
            glowPaint.setAlpha(Math.max(0, alpha / 4));
            canvas.drawRoundRect(glowRect, radius, radius, glowPaint);
        }
        edgePaint.setShader(edgeShader);
        edgePaint.setAlpha(alpha);
        float edgeRadius = Math.min(radius,
                Math.min(edgeRect.width(), edgeRect.height()) / 2f);
        canvas.drawRoundRect(edgeRect, edgeRadius, edgeRadius, edgePaint);
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        super.onBoundsChange(bounds);
        rebuildShaders();
    }

    @Override
    public void setAlpha(int value) {
        int next = Math.max(0, Math.min(255, value));
        if (alpha != next) {
            alpha = next;
            invalidateSelf();
        }
    }

    @Override
    public int getAlpha() {
        return alpha;
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        edgePaint.setColorFilter(colorFilter);
        glowPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    private void rebuildShaders() {
        Rect bounds = getBounds();
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            edgeShader = null;
            glowShader = null;
            return;
        }
        int solid = accent | 0xFF000000;
        int clear = accent & 0x00FFFFFF;
        edgeShader = new LinearGradient(bounds.left, 0f, bounds.right, 0f,
                new int[]{clear, solid, solid, clear},
                new float[]{0f, 0.16f, 0.84f, 1f}, Shader.TileMode.CLAMP);
        glowShader = new LinearGradient(bounds.left, 0f, bounds.right, 0f,
                new int[]{clear, solid, solid, clear},
                new float[]{0f, 0.22f, 0.78f, 1f}, Shader.TileMode.CLAMP);
    }
}
