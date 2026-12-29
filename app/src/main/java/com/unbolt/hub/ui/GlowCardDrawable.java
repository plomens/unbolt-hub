// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

/**
 * The Unbolt "lit card" layer, ported from the Manager's {@code GlowCard}.
 *
 * <p>Two things live here:
 * <ul>
 *   <li>a soft accent <b>halo</b> that hugs the card's edge — three rounded-rect
 *       strokes (13 dp at 0.25, 4 dp at 0.5 and a 1 dp hairline at the full
 *       accent alpha) filled with a vertical gradient of the accent at 0.45 →
 *       0.30, so the light appears to fall from above. The strokes are inset by
 *       half a pixel only, so the band reads as the glow that would sit behind
 *       the card; the part that would spill past the bounds is provided by the
 *       accent-tinted elevation shadow applied by {@link Ui#glowCard};</li>
 *   <li>the slow diagonal <b>light sweep</b> — the same three-strand beam the
 *       Manager animates every ~6 s, clipped to the card's rounded outline.</li>
 * </ul>
 *
 * <p>One instance per card. Geometry, shaders and the clip path are rebuilt
 * only in {@link #onBoundsChange(Rect)}; {@link #onDraw(Canvas)} allocates
 * nothing. A single {@link GlowDriver} animator per screen pushes the same
 * progress into every instance, so ten cards cost one animator and one
 * invalidate each per frame.
 */
public final class GlowCardDrawable extends Drawable {

    /** Manager halo: 0.74 x strength x (0.74 + 0.26 x breath) x 0.65 => 0.48 at rest. */
    private static final int HALO_TOP = 0x7A;
    private static final int SOFT_ALPHA = 0x5C;
    private static final int MID_ALPHA = 0x00;       // mid band disabled: it read as a second outline
    /** Beam colours — the family values (.06 / .09 / .14), one card per screen. */
    private static final int BEAM_SOFT = 0x0F;
    private static final int BEAM_MID = 0x17;
    private static final int BEAM_CORE = 0x24;

    private final Paint haloSoft = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloMid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim1 = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim2 = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint beamSoft = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint beamMid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint beamCore = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF edge = new RectF();
    private final float density;
    private final float rimInset;

    private int accent = 0xFF6F8CFF;
    private float radius;
    private boolean haloVisible = true;
    private boolean sweepEnabled = false;
    private boolean pinned;
    private float intensity = -1f;
    /** Sweep position in 0..1; negative means "no beam" (static card). */
    private float progress = -1f;
    /** Halo breath multiplier, 0.78 .. 1.0, pushed by the shared clock. */
    private float breath = 1f;
    /** Registration phase, so a column of cards does not blink in lock-step. */
    private float phase;
    @Nullable
    private View host;

    public GlowCardDrawable(float density) {
        this.density = density <= 0f ? 1f : Math.max(density, 1f);
        this.rimInset = 0.5f * this.density;
        haloSoft.setStyle(Paint.Style.STROKE);
        haloMid.setStyle(Paint.Style.STROKE);
        haloRim.setStyle(Paint.Style.STROKE);
        haloSoft.setStrokeWidth(dp(13f));
        haloMid.setStrokeWidth(dp(4f));
        haloRim.setStrokeWidth(dp(1f));
        haloSoft.setAlpha(SOFT_ALPHA);
        haloMid.setAlpha(0);
        beamSoft.setStyle(Paint.Style.STROKE);
        beamMid.setStyle(Paint.Style.STROKE);
        beamCore.setStyle(Paint.Style.STROKE);
        beamSoft.setStrokeCap(Paint.Cap.ROUND);
        beamMid.setStrokeCap(Paint.Cap.ROUND);
        beamCore.setStrokeCap(Paint.Cap.ROUND);
        beamSoft.setStrokeWidth(dp(7f));
        beamMid.setStrokeWidth(dp(2.5f));
        beamCore.setStrokeWidth(dp(0.7f));
        beamCore.setColor(0xFFFFFFFF);
        setSweepIntensity(1f);
    }

    /** The card this drawable is installed on; weak ownership is not needed. */
    public void attachTo(@NonNull View view) {
        host = view;
    }

    @Nullable
    public View getHost() {
        return host;
    }

    public void setAccent(int colour) {
        if (accent == colour) {
            return;
        }
        accent = colour;
        rebuild();
    }

    public void setCornerRadius(float px) {
        if (radius == px) {
            return;
        }
        radius = Math.max(0f, px);
        rebuild();
    }

    /** The Home hero already sweeps in {@link SheenLinearLayout}; do not double it. */
    public void setSweepEnabled(boolean enabled) {
        if (sweepEnabled == enabled) {
            return;
        }
        sweepEnabled = enabled;
        if (!enabled) {
            setSweep(-1f);
        }
    }

    public void setHaloVisible(boolean visible) {
        haloVisible = visible;
        invalidateSelf();
    }

    /** True when a section-specific accent was set explicitly and must win. */
    public boolean isPinned() {
        return pinned;
    }

    public void setPinned(boolean value) {
        pinned = value;
    }

    /** Motion profile weight: 1 for Full, ~0.65 for Balanced, 0 for Reduced. */
    public void setSweepIntensity(float scale) {
        float value = Math.max(0f, Math.min(1f, scale));
        if (value == intensity) {
            return;
        }
        intensity = value;
        beamSoft.setAlpha(Math.round(BEAM_SOFT * value));
        beamMid.setAlpha(Math.round(BEAM_MID * value));
        beamCore.setAlpha(Math.round(BEAM_CORE * value));
        invalidateSelf();
    }

    public void setPhase(float value) {
        phase = value;
    }

    public float getPhase() {
        return phase;
    }

    /** Move the beam to {@code position} in 0..1, or negative to hide it. */
    public void setSweep(float position) {
        if (progress == position) {
            return;
        }
        progress = position;
        invalidateSelf();
    }

    /** Halo breath multiplier from the shared clock; 1 is the resting size. */
    public void setBreath(float value) {
        float next = value < 0.78f ? 0.78f : (value > 1f ? 1f : value);
        if (breath == next) {
            return;
        }
        breath = next;
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        super.onBoundsChange(bounds);
        rebuild();
    }

    private void rebuild() {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) {
            clip.reset();
            return;
        }
        clip.reset();
        clip.addRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom,
                radius, radius, Path.Direction.CW);
        edge.set(bounds.left + rimInset, bounds.top + rimInset,
                bounds.right - rimInset, bounds.bottom - rimInset);
        // Backglow: the accent is brightest along the top edge and fades out by
        // ~60% of the card height. A full-height wash read as flat colour.
        float glowEnd = edge.top + (edge.bottom - edge.top) * 0.72f;
        Shader shade = new LinearGradient(edge.left, edge.top, edge.left, glowEnd,
                ColorUtils.setAlphaComponent(accent, HALO_TOP),
                ColorUtils.setAlphaComponent(accent, 0x00),
                Shader.TileMode.CLAMP);
        haloSoft.setShader(shade);
        haloMid.setShader(shade);
        haloRim.setShader(shade);
        // Three inset rims give the pane a lit edge (the desktop's six-rim look).
        haloRim.setStyle(Paint.Style.STROKE);
        haloRim.setStrokeWidth(dp(1.2f));
        rim1.setStyle(Paint.Style.STROKE);
        rim1.setStrokeWidth(dp(3f));
        rim1.setColor(accent);
        rim2.setStyle(Paint.Style.STROKE);
        rim2.setStrokeWidth(dp(7f));
        rim2.setColor(accent);
        beamSoft.setColor(accent);
        beamMid.setColor(accent);
        invalidateSelf();
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        int width = getBounds().width();
        int height = getBounds().height();
        if (width <= 0 || height <= 0) {
            return;
        }
        if (haloVisible) {
            // The breath comes from the shared clock (GlowDriver), so every card
            // in a window swells on the family's 9 s cycle: 0.78x .. 1.0x.
            haloSoft.setAlpha(Math.min(255, Math.round(SOFT_ALPHA * breath)));
            canvas.drawRoundRect(edge, radius, radius, haloSoft);
            // Second pass, wider and fainter: the light that spills inward.
            haloSoft.setStrokeWidth(dp(44f));
            haloSoft.setAlpha(Math.min(255, Math.round(0x38 * breath)));
            canvas.drawRoundRect(edge, radius, radius, haloSoft);
            haloSoft.setStrokeWidth(dp(13f));
            canvas.drawRoundRect(edge, radius, radius, haloRim);
        }
        if (!sweepEnabled || progress < 0f) {
            return;
        }
        float slope = height * 0.28f;
        float margin = dp(18f);
        float x = -slope - margin + (width + slope + margin * 2f) * progress;
        int save = canvas.save();
        canvas.clipPath(clip);
        canvas.drawLine(x, 0f, x + slope, height, beamSoft);
        canvas.drawLine(x, 0f, x + slope, height, beamMid);
        canvas.drawLine(x, 0f, x + slope, height, beamCore);
        canvas.restoreToCount(save);
    }

    private float dp(float value) {
        return value * density;
    }

    @Override
    public void setAlpha(int alpha) {
        // The halo and beam carry their own alphas; the card never fades this layer.
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        // Tint is owned by the theme accent, not by callers.
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
