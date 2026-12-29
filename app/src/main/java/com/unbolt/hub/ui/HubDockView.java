// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.dynamicanimation.animation.FloatPropertyCompat;
import androidx.dynamicanimation.animation.SpringAnimation;

import com.unbolt.hub.R;

/**
 * Hub's five-cell dock. Same dimensions, radius, icon size, 2dp cell gap and
 * selected-pill behavior as the Manager/Home docks. One transform-only slide,
 * no idle loop.
 */
public class HubDockView extends FrameLayout {

    public interface OnTabSelectedListener {
        void onTabSelected(int index);
    }

    private static final int[] ICONS = {
            R.drawable.ic_home, R.drawable.ic_palette, R.drawable.ic_playground,
            R.drawable.ic_tools, R.drawable.ic_more
    };
    private static final int[] LABELS = {
            R.string.nav_home, R.string.nav_appearance, R.string.nav_playground,
            R.string.nav_tools, R.string.nav_more
    };
    private static final int[] ACCENT_RES = {
            R.color.uf_accent, R.color.uf_purple, R.color.uf_cyan,
            R.color.uf_green, R.color.uf_gold
    };

    private final ImageView[] icons = new ImageView[5];
    private final TextView[] labels = new TextView[5];
    private final LinearLayout[] cells = new LinearLayout[5];
    private final GradientDrawable pillDrawable = new GradientDrawable();
    private final FloatPropertyCompat<HubDockView> pillProperty =
            new FloatPropertyCompat<HubDockView>("pillX") {
                @Override
                public float getValue(HubDockView view) {
                    return view.pillX;
                }

                @Override
                public void setValue(HubDockView view, float value) {
                    view.pillX = value;
                    view.invalidate();
                }
            };
    private int selected = 0;
    private float cellWidth = 0f;
    private int spacingPx = 0;
    private float pillX = 0f;
    private SpringAnimation slide;
    private OnTabSelectedListener listener;
    private int accentOverride;

    public HubDockView(Context context) {
        super(context);
        init();
    }

    public HubDockView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public HubDockView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setWillNotDraw(false);
        spacingPx = Math.round(dp(2f));
        pillDrawable.setShape(GradientDrawable.RECTANGLE);
        pillDrawable.setCornerRadius(dp(16f));

        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        for (int i = 0; i < 5; i++) {
            final int index = i;
            LinearLayout cell = new LinearLayout(getContext());
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(0, Math.round(dp(6f)), 0, Math.round(dp(6f)));
            cell.setClickable(true);
            cell.setFocusable(true);
            LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(
                    0, LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) {
                cellLp.setMarginStart(spacingPx);
            }
            cell.setLayoutParams(cellLp);

            ImageView icon = new ImageView(getContext());
            icon.setImageResource(ICONS[i]);
            icon.setLayoutParams(new LinearLayout.LayoutParams(
                    Math.round(dp(21f)), Math.round(dp(21f))));
            icon.setContentDescription(null);
            cell.addView(icon);

            TextView label = new TextView(getContext());
            label.setText(LABELS[i]);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            label.setTypeface(labelTypeface());
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            // "Appearance" and "Playground" are wider than a fifth of a 372 dp
            // dock, so a fixed 11 sp label ellipsised to "Appearan…" and sat
            // flush against its neighbour (0.19.9, seen on the Fold 6). The
            // label now owns the cell width and steps down to 9 sp only when
            // the word genuinely cannot fit, so no dock term is truncated.
            label.setEllipsize(null);
            label.setIncludeFontPadding(false);
            label.setPadding(Math.round(dp(1f)), 0, Math.round(dp(1f)), 0);
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f,
                            getResources().getDisplayMetrics())));
            labelLp.topMargin = Math.round(dp(2f));
            label.setLayoutParams(labelLp);
            cell.addView(label);

            cell.setOnClickListener(v -> {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                if (listener != null) {
                    listener.onTabSelected(index);
                } else {
                    setSelectedTab(index, true);
                }
            });

            icons[i] = icon;
            labels[i] = label;
            cells[i] = cell;
            row.addView(cell);
        }
        addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        updateTint();
    }

    public void setOnTabSelectedListener(@Nullable OnTabSelectedListener listener) {
        this.listener = listener;
    }

    /** Family accent for a dock cell. The whole dock follows the selected tab. */
    public static int accentForTab(Context context, int index) {
        int i = Math.max(0, Math.min(ACCENT_RES.length - 1, index));
        return ContextCompat.getColor(context, ACCENT_RES[i]);
    }

    /** One theme accent for the whole dock; per-cell colours were too busy. */
    public void setAccent(int colour) {
        accentOverride = colour;
        updateTint();
    }

    public void setSelectedTab(int index, boolean animate) {
        int next = Math.max(0, Math.min(4, index));
        selected = next;
        updateTint();
        if (cellWidth <= 0f) {
            post(() -> setSelectedTab(selected, false));
            return;
        }
        float target = pillTarget(next);
        if (slide != null) {
            slide.cancel();
        }
        if (animate && Ui.animatorsEnabled() && !Motion.REDUCED.equals(Motion.profile(getContext()))) {
            slide = new SpringAnimation(this, pillProperty, target);
            slide.getSpring()
                    .setDampingRatio(0.9f)
                    .setStiffness(500f);
            slide.start();
        } else {
            pillX = target;
            invalidate();
        }
    }

    private void updateTint() {
        int accent = accentOverride != 0
                ? accentOverride
                : ContextCompat.getColor(getContext(), ACCENT_RES[selected]);
        // Every tab keeps its own family colour (dimmed), like the desktop dock;
        // a single grey for the inactive ones is what washed the bar out.
        pillDrawable.setColor(ColorUtils.setAlphaComponent(accent, 0x4A));
        pillDrawable.setStroke(Math.max(1, Math.round(dp(1f))),
                ColorUtils.setAlphaComponent(accent, 0x9E));
        for (int i = 0; i < icons.length; i++) {
            int own = ContextCompat.getColor(getContext(), ACCENT_RES[i]);
            int tint = i == selected ? own
                    : ColorUtils.setAlphaComponent(own, 0xCC);
            icons[i].setImageTintList(ColorStateList.valueOf(tint));
            labels[i].setTextColor(tint);
            cells[i].setSelected(i == selected);
            cells[i].setBackground(roundedRipple(accent));
        }
    }

    private RippleDrawable roundedRipple(int accent) {
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setCornerRadius(dp(16f));
        return new RippleDrawable(
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 0x33)),
                null,
                mask);
    }

    private Typeface labelTypeface() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return Typeface.create(Typeface.SANS_SERIF, 600, false);
        }
        return Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        spacingPx = Math.round(dp(2f));
        cellWidth = (w - spacingPx * 4f) / 5f;
        fitLabels(cellWidth);
        pillX = pillTarget(selected);
        invalidate();
    }

    /**
     * Fit each label inside its cell by measurement, not by ellipsis.
     *
     * <p>At the owner's display zoom the whole dock is 313 dp wide, so a cell is
     * 55 dp and "Appearance" at 11 sp needs more than that: at 0.19.9 it
     * ellipsised to "Appearan…" and sat flush against "Playground". Framework
     * auto-size did not step down inside a MATCH_PARENT TextView here, so the
     * size is chosen from the paint instead: 11 sp down to 8 sp in 0.25 sp
     * steps, first size that fits wins. Nothing is ever truncated.
     */
    private void fitLabels(float widthPx) {
        if (widthPx <= 0f) return;
        // One size for the whole dock: the smallest size that fits the widest
        // label wins, so the five words stay optically equal instead of each
        // cell shrinking on its own.
        float chosen = 11f;
        for (TextView label : labels) {
            if (label == null) continue;
            float size = 11f;
            while (size > 8f) {
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
                float need = label.getPaint().measureText(String.valueOf(label.getText()))
                        + label.getPaddingLeft() + label.getPaddingRight();
                if (need <= widthPx) break;
                size -= 0.25f;
            }
            chosen = Math.min(chosen, size);
        }
        for (TextView label : labels) {
            if (label != null) label.setTextSize(TypedValue.COMPLEX_UNIT_SP, chosen);
        }
    }

    private float pillTarget(int index) {
        int column = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 4 - index : index;
        return column * (cellWidth + spacingPx);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (cellWidth > 0f) {
            int left = Math.round(pillX);
            int right = Math.round(pillX + cellWidth);
            pillDrawable.setBounds(left, 0, right, getHeight());
            pillDrawable.draw(canvas);
        }
        super.onDraw(canvas);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
