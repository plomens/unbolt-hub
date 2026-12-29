// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewPropertyAnimator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

/**
 * PolyQon's theme button as a real view, copied from
 * `polyqon-web/build/pkg/assets/index.html` + `shared/tokens.css`:
 * a 44 dp square, 12 dp corners, 1 dp hairline (transparent, as the site's second
 * `.icon-btn` rule sets it), chip fill at 55 %, a 16 sp mode glyph and the site's
 * press scale of 0.92 over 180 ms on cubic-bezier(0.2, 0.8, 0.2, 1).
 *
 * The colours are the Orbit Ice tokens: dark #24304C chip / #F2F5FF ink,
 * light #E4E9F2 chip / #1C1C1E ink. The click handler lives in MainActivity so the
 * dark -> light -> system cycle stays one implementation.
 */
public final class ThemeIconButton extends FrameLayout {

    private static final long PRESS_MS = 180L;
    private static final float PRESS_SCALE = 0.92f;
    private static final PathInterpolator PRESS_CURVE =
            new PathInterpolator(0.2f, 0.8f, 0.2f, 1f);

    private final TextView glyph;

    public ThemeIconButton(Context context) {
        this(context, null);
    }

    public ThemeIconButton(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ThemeIconButton(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        glyph = new TextView(context);
        glyph.setGravity(Gravity.CENTER);
        glyph.setIncludeFontPadding(false);
        glyph.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        glyph.setTypeface(Typeface.DEFAULT);
        addView(glyph, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        setClickable(true);
        setFocusable(true);
        paint();
    }

    /** The mode glyph (moon / sun / loop), centred on the chip. */
    public void setGlyph(CharSequence value) {
        glyph.setText(value);
    }

    public CharSequence getGlyph() {
        return glyph.getText();
    }

    /** Re-read the night mode — call after a theme change on the same instance. */
    public void refresh() {
        paint();
    }

    private void paint() {
        boolean night = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int chip = night ? 0xFF24304C : 0xFFE4E9F2;
        int ink = night ? 0xFFF2F5FF : 0xFF1C1C1E;
        GradientDrawable chipShape = new GradientDrawable();
        chipShape.setShape(GradientDrawable.RECTANGLE);
        chipShape.setCornerRadius(dp(12f));
        // rgba(36,48,76,0.55) / rgba(228,233,242,0.55): 0x8C is 55 %.
        chipShape.setColor(ColorUtils.setAlphaComponent(chip, 0x8C));
        // The site's second .icon-btn rule drops the border to transparent; the
        // 1 dp stays so the square measures the same as the "?" chip beside it.
        chipShape.setStroke(Math.max(1, Math.round(dp(1f))), Color.TRANSPARENT);
        setBackground(chipShape);
        glyph.setTextColor(ink);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // A fixed square, whatever the layout asks for, like the CSS width/height pair.
        int size = Math.round(dp(44f));
        super.onMeasure(
                MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY));
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                scaleTo(PRESS_SCALE);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                scaleTo(1f);
                break;
            default:
                break;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void scaleTo(float target) {
        animate().cancel();
        ViewPropertyAnimator animator = animate()
                .scaleX(target)
                .scaleY(target)
                .setDuration(Ui.animatorsEnabled() ? PRESS_MS : 0L);
        animator.setInterpolator(PRESS_CURVE);
        animator.start();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
