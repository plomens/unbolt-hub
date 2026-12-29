// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
package com.unbolt.hub.ui;

import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.text.TextPaint;
import android.text.style.CharacterStyle;

/**
 * Paints one run of a title with the suite's two-colour gradient — the same
 * treatment PolyQon gives the second half of its name ("Poly" plain, "Qon"
 * gradient) and Unbolt Manager gives "Manager". Used for the toolbar brand so
 * all three apps read as one family.
 */
public final class GradientTextSpan extends CharacterStyle {

    private final int startColor;
    private final int endColor;

    public GradientTextSpan(int startColor, int endColor) {
        this.startColor = startColor;
        this.endColor = endColor;
    }

    @Override
    public void updateDrawState(TextPaint paint) {
        if (paint == null) return;
        paint.setShader(new LinearGradient(0f, 0f, 520f, 0f,
                startColor, endColor, Shader.TileMode.CLAMP));
    }

}
