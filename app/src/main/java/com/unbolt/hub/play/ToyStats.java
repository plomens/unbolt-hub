// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.content.Context;

import com.unbolt.hub.core.Prefs;

import java.util.Locale;

/** Small local scoreboard for the Playground cards. */
public final class ToyStats {

    private static final String FIELD_PEAK = "playground_field_peak";
    private static final String PULSE_LAST = "playground_pulse_last";
    private static final String BUZZ_BPM = "playground_buzz_bpm";
    private static final String BUZZ_PRESET = "playground_buzz_preset";
    private static final String GRAVITY_MODE = "playground_gravity_mode";
    private static final String GRAVITY_ORBS = "playground_gravity_orbs";

    private ToyStats() {
    }

    public static String line(Context context, Toy toy) {
        switch (toy.id) {
            case Toy.MAZE:
                long best = bestMaze(context);
                return best > 0 ? "fastest " + format(best) : "no finish yet";
            case Toy.FIELD:
                float peak = Prefs.get(context).getFloat(FIELD_PEAK, 0f);
                return peak > 0 ? String.format(Locale.US, "peak change %.0f µT", peak)
                        : "no reading yet";
            case Toy.PULSE:
                int bpm = Prefs.get(context).getInt(PULSE_LAST, 0);
                return bpm > 0 ? "last " + bpm + " beats/min" : "no session yet";
            case Toy.GRAVITY:
                int mode = Prefs.get(context).getInt(GRAVITY_MODE, GravityView.MODE_EARTH);
                int orbs = Prefs.get(context).getInt(GRAVITY_ORBS, 44);
                return GravityView.modeName(mode) + " · " + orbs + " orbs";
            case Toy.REACTION:
                return ReactionView.summary(context);
            case Toy.RHYTHM:
                return RhythmView.summary(context);
            case Toy.PLASMA:
                return "touch toy · no sensor";
            case Toy.SAND:
                return "touch toy · no sensor";
            default:
                int buzzBpm = Prefs.get(context).getInt(BUZZ_BPM, 100);
                int preset = Prefs.get(context).getInt(BUZZ_PRESET, 0);
                return presetName(preset) + " · " + buzzBpm + " beats/min";
        }
    }

    public static void recordFieldPeak(Context context, float delta) {
        float absolute = Math.abs(delta);
        if (absolute <= Prefs.get(context).getFloat(FIELD_PEAK, 0f)) {
            return;
        }
        Prefs.get(context).edit().putFloat(FIELD_PEAK, absolute).apply();
    }

    public static void recordPulse(Context context, int bpm) {
        if (bpm > 0) {
            Prefs.get(context).edit().putInt(PULSE_LAST, bpm).apply();
        }
    }

    public static void recordBuzz(Context context, int bpm, int preset) {
        Prefs.get(context).edit()
                .putInt(BUZZ_BPM, bpm)
                .putInt(BUZZ_PRESET, preset)
                .apply();
    }

    public static void recordGravity(Context context, int mode, int orbs) {
        Prefs.get(context).edit()
                .putInt(GRAVITY_MODE, mode)
                .putInt(GRAVITY_ORBS, orbs)
                .apply();
    }

    public static String presetName(int preset) {
        switch (preset) {
            case 1:
                return "four floor";
            case 2:
                return "heartbeat";
            case 3:
                return "sparse";
            case -1:
                return "custom";
            default:
                return "starter";
        }
    }

    private static long bestMaze(Context context) {
        long best = 0;
        for (int level = 0; level < Maze.count(); level++) {
            long value = Prefs.get(context).getLong("playground_maze_best_" + level, 0L);
            if (value > 0 && (best == 0 || value < best)) {
                best = value;
            }
        }
        return best;
    }

    private static String format(long millis) {
        long safe = Math.max(0, millis);
        return String.format(Locale.US, "%02d:%04.1f", safe / 60_000, (safe % 60_000) / 1000f);
    }
}
