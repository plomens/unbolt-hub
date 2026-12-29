// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.unbolt.hub.R;

/**
 * The Manager's three-colour aurora, drawn once per size change. Static by
 * design so the shell never keeps the GPU awake between frames.
 */
public class AuroraBackdropView extends View {

    private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint green = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blue = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint purple = new Paint(Paint.ANTI_ALIAS_FLAG);

    public AuroraBackdropView(Context context) {
        super(context);
        init();
    }

    public AuroraBackdropView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public AuroraBackdropView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        base.setColor(themeColor(android.R.attr.colorBackground, R.color.uf_bg));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) {
            return;
        }
        green.setShader(radial(
                ContextCompat.getColor(getContext(), R.color.uf_green), 0.40f,
                w * 0.85f, h * 0.08f, w * 0.62f));
        blue.setShader(radial(
                themeColor(androidx.appcompat.R.attr.colorPrimary, R.color.uf_accent), 0.33f,
                w * 0.10f, h * 0.85f, w * 0.68f));
        purple.setShader(radial(
                ContextCompat.getColor(getContext(), R.color.uf_purple), 0.27f,
                w * 0.50f, h * 0.50f, w * 0.50f));
    }

    /** Theme attribute first, so a preset repaints the backdrop; resource as fallback. */
    private int themeColor(int attr, int fallbackRes) {
        TypedValue value = new TypedValue();
        if (getContext().getTheme().resolveAttribute(attr, value, true)
                && value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return value.data;
        }
        return ContextCompat.getColor(getContext(), fallbackRes);
    }

    private Shader radial(int color, float alpha, float cx, float cy, float radius) {
        int tint = ColorUtils.setAlphaComponent(color, Math.round(255f * alpha));
        return new RadialGradient(cx, cy, Math.max(1f, radius),
                tint, Color.TRANSPARENT, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawRect(0f, 0f, getWidth(), getHeight(), base);
        canvas.drawRect(0f, 0f, getWidth(), getHeight(), green);
        canvas.drawRect(0f, 0f, getWidth(), getHeight(), blue);
        canvas.drawRect(0f, 0f, getWidth(), getHeight(), purple);
    }
}
