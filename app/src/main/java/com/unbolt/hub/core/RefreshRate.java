// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.app.Activity;
import android.os.Build;
import android.view.Display;
import android.view.View;

/**
 * Request the panel's fastest refresh mode (120 Hz where supported, 60 Hz otherwise).
 *
 * <p>Two steps: {@link #request(Activity)} runs before the window exists and asks
 * for the fastest display mode plus (API 30+) the frame-rate boost/savings flags;
 * {@link #applyToView(Activity)} runs after setContentView and pins the decor's
 * requested frame rate, which is the modern opt-in - without it Android 15 caps
 * an app at the default rate even on a 120 Hz panel.
 */
public final class RefreshRate {

    private RefreshRate() {
    }

    private static float bestRate(Activity activity) {
        Display display = activity.getWindowManager().getDefaultDisplay();
        if (display == null) {
            return 0f;
        }
        float best = 0f;
        for (Display.Mode mode : display.getSupportedModes()) {
            if (mode.getRefreshRate() > best) {
                best = mode.getRefreshRate();
            }
        }
        return best;
    }

    @SuppressWarnings("deprecation")
    public static void request(Activity activity) {
        try {
            float best = bestRate(activity);
            if (best <= 0f) {
                return;
            }
            android.view.WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
            lp.preferredRefreshRate = best;
            activity.getWindow().setAttributes(lp);
            if (Build.VERSION.SDK_INT >= 35) {
                // Keep the rate up while the owner touches and animates; the
                // power-savings governor otherwise steps it down mid-spring.
                // Both calls were added in API 35.
                activity.getWindow().setFrameRateBoostOnTouchEnabled(true);
                activity.getWindow().setFrameRatePowerSavingsBalanced(false);
            }
        } catch (Throwable ignored) {
            // A device that refuses the request keeps its default rate.
        }
    }

    /** Pin the decor's requested frame rate (call after setContentView). */
    public static void applyToView(Activity activity) {
        if (Build.VERSION.SDK_INT < 35) {
            return;
        }
        try {
            float best = bestRate(activity);
            View decor = activity.getWindow().getDecorView();
            if (best > 0f && decor != null) {
                decor.setRequestedFrameRate(best);
            }
        } catch (Throwable ignored) {
            // Same rail: the default rate is still correct, just not maximal.
        }
    }
}
