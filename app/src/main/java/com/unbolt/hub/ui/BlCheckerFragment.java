// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.unbolt.hub.BuildConfig;
import com.unbolt.hub.R;
import com.unbolt.hub.core.Intents;
import com.unbolt.hub.core.SamsungBlChecker;

/** Read-only Samsung toolsfv (CVE-2026-25302) verdict for this phone. */
public class BlCheckerFragment extends Fragment implements Refreshable {

    private LinearLayout content;

    private static int dp(android.content.Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    private LinearLayout card(int accent) {
        LinearLayout c = new LinearLayout(requireContext());
        c.setOrientation(LinearLayout.VERTICAL);
        int panel = MaterialColors.getColor(c,
                com.google.android.material.R.attr.colorSurfaceVariant, Color.DKGRAY);
        int edge = Ui.withAlpha(accent, 0x99);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(requireContext(), 18));
        bg.setColor(panel);
        bg.setStroke(dp(requireContext(), 1), edge);
        c.setBackground(bg);
        int p = dp(requireContext(), 18);
        c.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(requireContext(), 12);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView tv(String text, float sp, int color, boolean bold, boolean mono) {
        TextView t = new TextView(requireContext());
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(mono ? Typeface.MONOSPACE : Typeface.DEFAULT, Typeface.BOLD);
        else if (mono) t.setTypeface(Typeface.MONOSPACE);
        t.setLineSpacing(0f, 1.15f);
        return t;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_bl_check, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        content = view.findViewById(R.id.bl_content);
        render();
    }

    @Override
    public void onShown() {
        render();
    }

    private void render() {
        if (content == null || !isAdded()) return;
        content.removeAllViews();
        SamsungBlChecker.Result r = SamsungBlChecker.check(requireContext());
        int ink = Ui.onSurface(content);
        int dim = Ui.surfaceVariant(content);
        int accent = r.kind.equals("eligible") ? 0xFF30D158
                : r.kind.equals("no") ? 0xFFFF453A
                : r.kind.equals("unlocked") ? 0xFF35C9F0 : 0xFFFFC24D;

        // Verdict card.
        LinearLayout head = card(accent);
        TextView label = tv(r.label, 10.5f, accent, true, true);
        label.setLetterSpacing(0.08f);
        head.addView(label);
        TextView title = tv(r.title, 20f, ink, true, false);
        title.setPadding(0, dp(requireContext(), 4), 0, dp(requireContext(), 6));
        head.addView(title);
        head.addView(tv(r.body, 13.5f, dim, false, false));
        if (r.kind.equals("eligible")) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(requireContext(), 12);
            head.addView(tv("Verified guided unlock lives in Unbolt Forge on your computer. "
                    + "This screen is read-only and never writes to the phone.", 12.5f, accent, false, false), lp);
        }
        content.addView(head);

        // Facts card.
        LinearLayout facts = card(Ui.primary(requireContext()));
        for (SamsungBlChecker.Row row : r.rows) {
            TextView k = tv(row.label, 10.5f, dim, true, true);
            k.setPadding(0, dp(requireContext(), 6), 0, 0);
            facts.addView(k);
            facts.addView(tv(row.value, 13.5f, ink, false, false));
        }
        content.addView(facts);

        // Safety rails.
        LinearLayout safety = card(0xFFFFC24D);
        safety.addView(tv("SAFETY RAILS", 10.5f, 0xFFFFC24D, true, true));
        for (String w : r.warnings) {
            TextView t = tv("• " + w, 12.5f, dim, false, false);
            t.setPadding(0, dp(requireContext(), 6), 0, 0);
            safety.addView(t);
        }
        content.addView(safety);

        // Steps.
        LinearLayout steps = card(0xFF6F8CFF);
        steps.addView(tv("NEXT STEPS FOR THIS PHONE", 10.5f, 0xFF6F8CFF, true, true));
        int n = 0;
        for (SamsungBlChecker.Step s : r.steps) {
            n++;
            TextView st = tv((s.done ? "✓ " : (n + ". ")) + s.title, 14f, ink, true, false);
            st.setPadding(0, dp(requireContext(), 10), 0, dp(requireContext(), 2));
            steps.addView(st);
            steps.addView(tv(s.desc, 12.5f, dim, false, false));
        }
        content.addView(steps);

        // Actions.
        MaterialButton refresh = new MaterialButton(requireContext());
        refresh.setText("Refresh check");
        refresh.setOnClickListener(v -> render());
        content.addView(refresh);

        MaterialButton site = new MaterialButton(requireContext(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        site.setText("Open the full page on getyahrootback.com");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(requireContext(), 8);
        site.setLayoutParams(slp);
        site.setOnClickListener(v -> Intents.openUrl(requireContext(),
                BuildConfig.SITE_BASE + "/samsung-bl-unlock/"));
        content.addView(site);
    }
}
