// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.View;

import java.util.WeakHashMap;

/**
 * The family card fill: the rainbow spectrum at a low alpha over the card
 * surface, fading out toward the bottom so text stays readable.
 *
 * <p>Copied value-for-value from PolyQon's card rule
 * ({@code ~/polyqon-web/apk/assets/index.html}, {@code .group / section.card}):
 *
 * <pre>
 *   blue   #3787FF  12 %
 *   purple #8B5CF6  12 %
 *   cyan   #35C9F0  11 %
 *   green  #30D158  10 %
 *   gold   #FFB84D   9 %  -> 0 % at the foot of the card
 * </pre>
 *
 * <p>Rendered as two layers — the surface, then the gradient — inside one
 * drawable, so a card needs exactly one background and no halo strokes. The
 * result is cached per view and only rebuilt when the surface or radius
 * changes, so recycling a list does not allocate a new drawable per bind.
 */
public final class RainbowCardFill {

    /** Spectrum stops, ARGB, top 0 % -> 100 %. Same order on every card. */
    private static final int[] SPECTRUM = {
            0x1F3787FF,  // blue   12 %
            0x1F8B5CF6,  // purple 12 %
            0x1C35C9F0,  // cyan   11 %
            0x1A30D158,  // green  10 %
            0x17FFB84D,  // gold    9 %
            0x00FFB84D,  // gold    0 % at the foot of the card
    };

    private static final WeakHashMap<View, String> APPLIED = new WeakHashMap<>();

    private RainbowCardFill() {
    }

    /** One drawable: solid surface below, spectrum above, both at the card radius. */
    public static Drawable create(int surface, float radiusPx) {
        GradientDrawable base = new GradientDrawable();
        base.setShape(GradientDrawable.RECTANGLE);
        base.setColor(surface);
        base.setCornerRadius(radiusPx);

        GradientDrawable spectrum = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, SPECTRUM);
        spectrum.setShape(GradientDrawable.RECTANGLE);
        spectrum.setCornerRadius(radiusPx);

        return new LayerDrawable(new Drawable[]{base, spectrum});
    }

    /** The same colours as the CSS, for the parity gate and for tests. */
    public static int[] stops() {
        return SPECTRUM.clone();
    }

    /** Apply to a view, rebuilding only when the surface or radius changed. */
    public static void apply(View view, int surface, float radiusPx) {
        if (view == null) {
            return;
        }
        String key = surface + ":" + Math.round(radiusPx);
        if (key.equals(APPLIED.get(view))) {
            return;
        }
        view.setBackground(create(surface, radiusPx));
        APPLIED.put(view, key);
    }
}
