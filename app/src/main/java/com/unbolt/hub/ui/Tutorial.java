// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.unbolt.hub.R;
import com.unbolt.hub.core.Prefs;

/**
 * The first-run tour, drawn in PolyQon's layout (the suite reference): step
 * counter, title, body, dots, then Close / Back / Next. Reachable again from the
 * toolbar "?" action, More and Settings.
 */
public final class Tutorial {

    public static final int STEP_COUNT = 3;

    private Tutorial() {
    }

    /**
     * Opens step one. The tour counts as seen the moment it is shown: a user who
     * reads it and then leaves the app (or kills it) must not be shown it again
     * on the next start. Replaying it is always one tap away in Settings.
     */
    public static void show(Context context) {
        if (!(context instanceof Activity)) {
            return;
        }
        Activity activity = (Activity) context;
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        Prefs.setTutorialSeen(activity, true);
        showStep(activity, 0);
    }

    private static void showStep(Activity activity, final int step) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        View content = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_tutorial, null, false);
        ((TextView) content.findViewById(R.id.tutorial_step_label)).setText(
                activity.getString(R.string.tutorial_step_label, step + 1, STEP_COUNT));
        ((TextView) content.findViewById(R.id.tutorial_title)).setText(stepTitle(step));
        ((TextView) content.findViewById(R.id.tutorial_body)).setText(stepBody(step));
        bindDots(activity, content, step);

        View back = content.findViewById(R.id.tutorial_back);
        back.setVisibility(step == 0 ? View.GONE : View.VISIBLE);
        View next = content.findViewById(R.id.tutorial_next);
        ((TextView) next).setText(step == STEP_COUNT - 1
                ? R.string.tutorial_done : R.string.tutorial_next);

        final androidx.appcompat.app.AlertDialog dialog =
                new MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_UnboltHub_Dialog)
                        .setView(content)
                        .setCancelable(true)
                        .setOnCancelListener(d -> Prefs.setTutorialSeen(activity, true))
                        .create();

        content.findViewById(R.id.tutorial_close).setOnClickListener(v -> {
            Prefs.setTutorialSeen(activity, true);
            dialog.dismiss();
        });
        back.setOnClickListener(v -> {
            dialog.dismiss();
            showStep(activity, step - 1);
        });
        next.setOnClickListener(v -> {
            if (step == STEP_COUNT - 1) {
                Prefs.setTutorialSeen(activity, true);
                dialog.dismiss();
            } else {
                dialog.dismiss();
                showStep(activity, step + 1);
            }
        });
        dialog.show();
    }

    private static void bindDots(Activity activity, View content, int step) {
        int accent = MaterialColors.getColor(activity,
                androidx.appcompat.R.attr.colorPrimary,
                ContextCompat.getColor(activity, R.color.uf_accent));
        int idle = MaterialColors.getColor(activity,
                com.google.android.material.R.attr.colorOutline,
                ContextCompat.getColor(activity, R.color.uf_border));
        int[] dots = {
                R.id.tutorial_dot_1, R.id.tutorial_dot_2, R.id.tutorial_dot_3
        };
        for (int i = 0; i < dots.length; i++) {
            View dot = content.findViewById(dots[i]);
            dot.setBackgroundTintList(ColorStateList.valueOf(i == step ? accent : idle));
        }
    }

    private static int stepTitle(int step) {
        switch (step) {
            case 0:
                return R.string.tutorial_step_connect_title;
            case 1:
                return R.string.tutorial_step_playground_title;
            default:
                return R.string.tutorial_step_updates_title;
        }
    }

    private static int stepBody(int step) {
        switch (step) {
            case 0:
                return R.string.tutorial_step_connect_body;
            case 1:
                return R.string.tutorial_step_playground_body;
            default:
                return R.string.tutorial_step_updates_body;
        }
    }
}
