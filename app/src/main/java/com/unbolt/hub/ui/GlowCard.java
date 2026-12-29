// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;

/**
 * One view that draws a card in a single pass: blurred bloom (PolyQon's box-shadow),
 * then the rounded fill, then the rounded stroke. Because all three come from the same
 * round-rect there is no seam between a "card background" and a "glow layer" — which is
 * exactly the mismatch MaterialCardView produced when we overrode its background.
 */
public final class GlowCard extends FrameLayout {

    private static final float RADIUS_DP = 18f;
    private static final float STROKE_DP = 1f;
    private static final float BLOOM_BLUR_PX = 24f;
    private static final float BLOOM_SPREAD_PX = -3f;
    private static final int BLOOM_ALPHA = 170;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF rect = new RectF();
    private final float density;

    private int accent = 0xFF6F8CFF;
    private int surface = 0xFF10131C;
    private Bitmap bloom;
    private android.graphics.Shader gradient;
    private int gradW, gradH;
    private float intensity = 1f;
    private float pad;

    public GlowCard(Context context) {
        this(context, null);
    }

    public GlowCard(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public GlowCard(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(STROKE_DP * density);
        setWillNotDraw(false);
    }

    /** Scales the tint and bloom without touching the outline (0..1). */
    public void setIntensity(float value) {
        intensity = Math.max(0f, Math.min(1f, value));
        gradient = null;
        bloom = null;
        invalidate();
    }

    /** The card's accent: fill tint, stroke colour and bloom all derive from it. */
    public void setAccent(int color, int surfaceColor) {
        accent = color;
        surface = surfaceColor;
        bloom = null;
        gradient = null;
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ViewParent parent = getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).setClipChildren(false);
            ((ViewGroup) parent).setClipToPadding(false);
        }
    }

    private void buildBloom(int w, int h) {
        pad = BLOOM_BLUR_PX;
        Bitmap bmp = Bitmap.createBitmap((int) (w + pad * 2), (int) (h + pad * 2),
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(accent);
        paint.setAlpha((int) (BLOOM_ALPHA * intensity));
        paint.setMaskFilter(new BlurMaskFilter(BLOOM_BLUR_PX, BlurMaskFilter.Blur.NORMAL));
        RectF r = new RectF(pad - BLOOM_SPREAD_PX, pad - BLOOM_SPREAD_PX,
                pad + w + BLOOM_SPREAD_PX, pad + h + BLOOM_SPREAD_PX);
        float radius = RADIUS_DP * density;
        canvas.drawRoundRect(r, radius, radius, paint);
        // the card is opaque, so anything under it is invisible anyway — keep it clean
        Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        canvas.drawRoundRect(new RectF(pad, pad, pad + w, pad + h), radius, radius, clear);
        bloom = bmp;
    }

    @Override
    public void draw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w > 0 && h > 0) {
            float radius = RADIUS_DP * density;
            if (bloom == null) {
                buildBloom(w, h);
            }
            if (bloom != null) {
                canvas.drawBitmap(bloom, -pad, -pad, bitmapPaint);
            }
            rect.set(0, 0, w, h);
            // Opaque base so the page's aurora can't bleed through the card; the accent
            // gradient then sits on top. This is what makes it read as a card, not a wash.
            fillPaint.setShader(null);
            fillPaint.setColor(blend(0xFF12161F, accent, 0.05f));
            // fill: surface tinted with a little of the accent — solid, so nothing shows through
            // PolyQon dashboard: a vertical wash — accent 17 % at the top fading out by
            // 60 % of the card — over the page, so the card is tinted, not filled.
            if (gradient == null || gradW != w || gradH != h) {
                gradient = new android.graphics.LinearGradient(
                        0f, 0f, 0f, h,
                        new int[]{withAlpha(accent, (int) (0x2B * intensity)), withAlpha(accent, 0x00)},
                        new float[]{0f, 0.6f},
                        android.graphics.Shader.TileMode.CLAMP);
                gradW = w; gradH = h;
            }
            fillPaint.setShader(gradient);
            canvas.drawRoundRect(rect, radius, radius, fillPaint);
            strokePaint.setColor(withAlpha(accent, 0xC7));
            rect.inset(strokePaint.getStrokeWidth() / 2f, strokePaint.getStrokeWidth() / 2f);
            canvas.drawRoundRect(rect, radius, radius, strokePaint);
        }
        super.draw(canvas);
    }

    private static int blend(int base, int over, float amount) {
        int r = (int) (Color.red(base) + (Color.red(over) - Color.red(base)) * amount);
        int g = (int) (Color.green(base) + (Color.green(over) - Color.green(base)) * amount);
        int b = (int) (Color.blue(base) + (Color.blue(over) - Color.blue(base)) * amount);
        return Color.rgb(r, g, b);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }
}
