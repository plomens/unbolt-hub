// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;

/**
 * Family haptics with a user-tuned intensity.
 *
 * Short one-shots and waveforms are used instead of the predefined effects because the latter
 * cannot be scaled — the whole point of the slider is a real amplitude change, not just a longer
 * buzz. tick is a crisp 9 ms, click a firm 16 ms, success a two-part 16/22 ms pattern. Spacing is
 * deliberate: the second pulse reads as a separate beat rather than one long vibration.
 */
public final class Haptics {
    private static final String PREFS = "unbolt_haptics";
    private static final String ENABLED = "enabled";
    private static final String INTENSITY = "intensity";
    public static final int DEFAULT_INTENSITY = 70;

    private Haptics() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context ctx) {
        try {
            return prefs(ctx).getBoolean(ENABLED, true);
        } catch (Exception e) {
            return true;
        }
    }

    public static void setEnabled(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(ENABLED, on).apply();
    }

    public static int intensity(Context ctx) {
        try {
            return prefs(ctx).getInt(INTENSITY, DEFAULT_INTENSITY);
        } catch (Exception e) {
            return DEFAULT_INTENSITY;
        }
    }

    public static void setIntensity(Context ctx, int value) {
        prefs(ctx).edit().putInt(INTENSITY, Math.max(0, Math.min(100, value))).apply();
    }

    private static int amplitude(Context ctx) {
        int scaled = Math.round(intensity(ctx) * 255f / 100f);
        return Math.max(1, Math.min(255, scaled));
    }

    private static void fire(Context ctx, long[] timings, int[] amplitudes, long legacyMs) {
        if (!enabled(ctx) || intensity(ctx) == 0) return;
        try {
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1));
            } else {
                v.vibrate(legacyMs);
            }
        } catch (Exception ignored) {
            // No vibrator is never worth breaking the click.
        }
    }

    public static void tick(android.view.View view) {
        fire(view.getContext(), new long[]{0, 9}, new int[]{amplitude(view.getContext())}, 9);
    }

    public static void click(android.view.View view) {
        fire(view.getContext(), new long[]{0, 16}, new int[]{amplitude(view.getContext())}, 16);
    }

    public static void success(android.view.View view) {
        success(view.getContext());
    }

    public static void success(Context ctx) {
        int a = amplitude(ctx);
        fire(ctx, new long[]{0, 16, 34, 22}, new int[]{a, 0, Math.max(1, a - 20)}, 38);
    }
}
