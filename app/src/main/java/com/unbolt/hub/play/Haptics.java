// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.HapticFeedbackConstants;
import android.view.View;

/** One place for the small physical feedback that makes the toys feel alive. */
public final class Haptics {

    private Haptics() {
    }

    public static void tick(View view) {
        if (view != null) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        }
    }

    public static boolean hasVibrator(Context context) {
        Vibrator vibrator = vibrator(context);
        return vibrator != null && vibrator.hasVibrator();
    }

    public static Vibrator vibrator(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager manager =
                    (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            return manager == null ? null : manager.getDefaultVibrator();
        }
        return (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
    }

    public static void oneShot(Context context, int millis, int amplitude) {
        Vibrator vibrator = vibrator(context);
        if (vibrator == null || !vibrator.hasVibrator()) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                int safeAmplitude = Math.max(1, Math.min(255, amplitude));
                if (vibrator.hasAmplitudeControl()) {
                    vibrator.vibrate(VibrationEffect.createOneShot(millis, safeAmplitude));
                } else {
                    vibrator.vibrate(VibrationEffect.createOneShot(millis,
                            VibrationEffect.DEFAULT_AMPLITUDE));
                }
            } else {
                vibrator.vibrate(millis);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void pattern(Context context, long[] timings, int[] amplitudes) {
        Vibrator vibrator = vibrator(context);
        if (vibrator == null || !vibrator.hasVibrator()
                || timings == null || amplitudes == null
                || timings.length == 0 || timings.length != amplitudes.length) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (vibrator.hasAmplitudeControl()) {
                    vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1));
                } else {
                    // The two-argument waveform treats timings[0] as an off delay.
                    // If the pattern starts with an on segment, prepend a zero delay.
                    long[] offOn = timings;
                    if (amplitudes[0] > 0) {
                        offOn = new long[timings.length + 1];
                        System.arraycopy(timings, 0, offOn, 1, timings.length);
                    }
                    vibrator.vibrate(VibrationEffect.createWaveform(offOn, -1));
                }
            } else {
                long total = 0;
                for (long timing : timings) {
                    total += timing;
                }
                vibrator.vibrate(Math.max(1, total));
            }
        } catch (Throwable ignored) {
        }
    }
}
