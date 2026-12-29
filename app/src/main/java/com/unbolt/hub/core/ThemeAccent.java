// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.content.Context;

import com.unbolt.hub.R;

/**
 * The twelve Manager accent schemes, byte-identical to the desktop family and to
 * the launcher's ThemeAccents. "preset" is the neutral default: the selected
 * {@link ThemePreset} supplies its own primary.
 */
public final class ThemeAccent {

    public static final String DEFAULT = "preset";

    private static final String[] IDS = {
            "polyqon", "ocean", "sunset", "emerald", "bubblegum", "midnight",
            "aurora", "cyan", "magenta", "lime", "amber", "violet",
    };

    private static final int[] DARK = {
            0xFFFF7A59, 0xFF6FB1FF, 0xFFFFA45E, 0xFF5BE39A, 0xFFFF8FC7, 0xFFB9A4FF,
            0xFFC49BFF, 0xFF5EE7FF, 0xFFFF6AD5, 0xFFA8FF60, 0xFFFFC24D, 0xFFB49BFF,
    };

    private static final int[] LIGHT = {
            0xFFC44A2A, 0xFF1D5FBF, 0xFFB45309, 0xFF067A4A, 0xFFA8005C, 0xFF4F3AA8,
            0xFF7B2CBF, 0xFF006B7A, 0xFFA8006F, 0xFF3C7A00, 0xFF8A5100, 0xFF5B2BB8,
    };

    private ThemeAccent() {
    }

    public static String[] ids() {
        return IDS.clone();
    }

    public static int labelRes(String id) {
        switch (id == null ? "" : id) {
            case "polyqon": return R.string.accent_polyqon;
            case "ocean": return R.string.accent_ocean;
            case "sunset": return R.string.accent_sunset;
            case "emerald": return R.string.accent_emerald;
            case "bubblegum": return R.string.accent_bubblegum;
            case "midnight": return R.string.accent_midnight;
            case "aurora": return R.string.accent_aurora;
            case "cyan": return R.string.accent_cyan;
            case "magenta": return R.string.accent_magenta;
            case "lime": return R.string.accent_lime;
            case "amber": return R.string.accent_amber;
            case "violet": return R.string.accent_violet;
            default: return R.string.accent_preset;
        }
    }

    /** Primary of a named scheme, or 0 for "preset" / unknown (callers fall back). */
    public static int primary(String id, boolean dark) {
        if (id == null) {
            return 0;
        }
        int[] table = dark ? DARK : LIGHT;
        for (int i = 0; i < IDS.length; i++) {
            if (IDS[i].equals(id)) {
                return table[i];
            }
        }
        return 0;
    }

    /** The resolved accent colour: a manual scheme wins, else the preset primary. */
    public static int accent(Context context) {
        int manual = primary(Prefs.accentScheme(context), ThemePreset.isNight(context));
        if (manual != 0) {
            return manual;
        }
        return ThemePreset.current(context).colors(context).primary;
    }
}
