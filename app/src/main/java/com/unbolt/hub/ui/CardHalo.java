// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * The Manager's card halo, ported to the View layer.
 *
 * Manager draws it in Compose as a Box behind the Card: a radial gradient,
 * centre at 50% / 20%, radius = the card's longest side, accent at
 * 0.74 x strength x (0.74 + 0.26 x breath) x 0.65 alpha, fading to transparent,
 * with the box scaled 1.02 x 1.03 so the light spills past the card edge.
 *
 * A View cannot paint outside its own bounds, so each card is wrapped in a
 * FrameLayout with a few dp of bleed and this drawable is the wrapper's
 * background. The card itself sits inside, so the halo is genuinely behind it.
 */
public final class CardHalo extends Drawable {

    /** Manager: 0.74 * strength * (0.74 + 0.26 * breath) * 0.65. */
    private static final float HALO_ALPHA = 0.48f;
    private static final float BLEED_DP = 4f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private final android.graphics.Path clip = new android.graphics.Path();
    private int accent = 0xFF6F8CFF;

    public CardHalo(Context context) {
        // Card radius (24 dp preset) plus the 4 dp bleed this wrapper adds.
        this.density = context.getResources().getDisplayMetrics().density;
    }

    public void setAccent(int colour) {
        if (accent != colour) {
            accent = colour;
            paint.setShader(null);
            invalidateSelf();
        }
    }

    /** Wrap a card in a halo container. Returns the container to add to a list. */
    public static FrameLayout wrap(View card, Context context) {
        ViewGroup parent = (ViewGroup) card.getParent();
        if (parent != null) {
            parent.removeView(card);
        }
        ViewGroup.MarginLayoutParams old =
                card.getLayoutParams() instanceof ViewGroup.MarginLayoutParams
                        ? (ViewGroup.MarginLayoutParams) card.getLayoutParams() : null;
        FrameLayout holder = new FrameLayout(context);
        int bleed = Math.round(BLEED_DP * context.getResources().getDisplayMetrics().density);
        holder.setClipChildren(false);
        holder.setClipToPadding(false);
        holder.setPadding(bleed, bleed, bleed, bleed);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (old != null) {
            lp.setMargins(old.leftMargin, old.topMargin, old.rightMargin, old.bottomMargin);
        }
        holder.addView(card, lp);
        // The wrapper inherits the card's own list params (MATCH_PARENT width and
        // margins); otherwise the RecyclerView measures it to its content and the
        // cards collapse to a narrow column.
        if (old != null) {
            holder.setLayoutParams(old);
        } else {
            holder.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        holder.setTag(new CardHalo(context));
        holder.setBackground((Drawable) holder.getTag());
        return holder;
    }

    public static CardHalo of(View wrapper) {
        Object tag = wrapper.getTag();
        return tag instanceof CardHalo ? (CardHalo) tag : null;
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        rect.set(bounds);
        float radius = Math.max(bounds.width(), bounds.height()) * 0.62f;
        paint.setShader(new RadialGradient(
                bounds.width() * 0.5f, bounds.height() * 0.20f, radius,
                new int[]{withAlpha(accent, HALO_ALPHA), Color.TRANSPARENT},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
    }

    private static int withAlpha(int colour, float alpha) {
        return (colour & 0x00FFFFFF) | (Math.round(Math.max(0f, Math.min(1f, alpha)) * 255) << 24);
    }

    @Override
    public void draw(Canvas canvas) {
        // Clip to the card's rounded outline. Without this the gradient fills the
        // rectangular bounds and every card gets a visible box behind it.
        float radius = 18f * density;   // suite card radius (PolyQon .group / Manager / Unpaq)
        clip.reset();
        clip.addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(clip);
        canvas.drawRect(rect, paint);
        canvas.restoreToCount(save);
    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
