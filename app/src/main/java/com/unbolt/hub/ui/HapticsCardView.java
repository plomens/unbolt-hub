// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;


import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.unbolt.hub.Haptics;

/**
 * The haptics card — one design for every app in the suite.
 *
 * Numbers are PolyQon's, copied from `polyqon-web/build/pkg/assets/index.html`: the
 * `section` card at :138-142 (18 px radius, 1 px border, 24 px padding) and the
 * `.setting` rows at :206-209 (15 px label, 13 px accent value, 14 px gap). The same
 * card exists in Home, Unpaq and Manager as Compose; this is the XML-side twin
 *.
 */
public class HapticsCardView extends LinearLayout {

    private static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    public HapticsCardView(Context context) {
        super(context);
        setOrientation(VERTICAL);

        int accent = Ui.primary(context);
        int edge = Ui.withAlpha(com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOutline, Color.GRAY), 0x8C);
        int panel = com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorSurfaceVariant, Color.DKGRAY);
        int ink = Ui.onSurface(this);
        int dim = Ui.surfaceVariant(this);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(context, 18));
        bg.setColor(panel);
        bg.setStroke(dp(context, 1), edge);
        setBackground(bg);
        int pad = dp(context, 24);
        setPadding(pad, pad, pad, pad);

        TextView heading = new TextView(context);
        heading.setText("HAPTICS");
        heading.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        heading.setLetterSpacing(0.127f); // 1.4 px at 11 sp, as the site sets it
        heading.setTextColor(dim);
        addView(heading, matchWrap());
        heading.setPadding(0, 0, 0, dp(context, 14));

        TextView subtitle = new TextView(context);
        subtitle.setText("Precise ticks, clicks and a double-tap on success.");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        subtitle.setTextColor(dim);
        subtitle.setPadding(0, 0, 0, dp(context, 12));
        addView(subtitle, matchWrap());

        // Row 1: label + switch.
        LinearLayout row1 = new LinearLayout(context);
        row1.setOrientation(HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = new TextView(context);
        label.setText("Haptic feedback");
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        label.setTextColor(ink);
        row1.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        MaterialSwitch toggle = new MaterialSwitch(context);
        toggle.setChecked(Haptics.enabled(context));
        toggle.setOnCheckedChangeListener((b, on) -> {
            Haptics.setEnabled(context, on);
            Haptics.success(b);
        });
        row1.addView(toggle, wrapWrap());
        addView(row1, matchWrap());
        row1.setPadding(0, dp(context, 18), 0, dp(context, 18));

        // Row 2: the value lives in the label, as PolyQon writes it.
        TextView intensityLabel = new TextView(context);
        intensityLabel.setText("Intensity: " + Haptics.intensity(context) + "%");
        intensityLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        intensityLabel.setTextColor(ink);
        addView(intensityLabel, matchWrap());
        intensityLabel.setPadding(0, dp(context, 18), 0, 0);

        Slider slider = new Slider(context);
        slider.setValueFrom(0f);
        slider.setValueTo(100f);
        slider.setStepSize(1f);
        slider.setValue(Haptics.intensity(context));
        slider.addOnChangeListener((s, v, fromUser) -> {
            if (!fromUser) return;
            int level = Math.round(v);
            Haptics.setIntensity(context, level);
            intensityLabel.setText("Intensity: " + level + "%");
            Haptics.tick(slider);
        });
        slider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override public void onStartTrackingTouch(Slider s) { }
            @Override public void onStopTrackingTouch(Slider s) { Haptics.success(s); }
        });
        addView(slider, matchWrap());

        MaterialButton test = new MaterialButton(context, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        test.setText("Test haptics");
        test.setAllCaps(false);
        test.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        test.setCornerRadius(dp(context, 12));
        test.setOnClickListener(v -> Haptics.success(v));
        LinearLayout.LayoutParams testLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 44));
        addView(test, testLp);
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams wrapWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
