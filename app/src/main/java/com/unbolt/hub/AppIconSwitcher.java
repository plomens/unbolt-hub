// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

import android.content.Context;

/**
 * Launcher icon looks. The manifest aliases are IconOriginal / IconMint /
 * IconLava / IconMono, and {@link com.unbolt.hub.core.Prefs} owns the enabled
 * state; this class is the single named entry point other code uses.
 *
 * It used to keep its own list ("cyan"/"violet"/"gold") and its own preference
 * key, which never matched a real alias: every switch silently failed and the
 * picker always showed Original. One list, one key, one owner.
 */
public final class AppIconSwitcher {
    public static final String DEFAULT = "original";
    public static final String[] VARIANTS = {DEFAULT, "mint", "lava", "mono"};

    private AppIconSwitcher() {
    }

    public static String current(Context ctx) {
        return com.unbolt.hub.core.Prefs.launcherIcon(ctx);
    }

    public static void apply(Context ctx, String variant) {
        com.unbolt.hub.core.Prefs.setLauncherIcon(ctx, variant);
    }

    public static void reapply(Context ctx) {
        com.unbolt.hub.core.Prefs.applyStoredLauncherIcon(ctx);
    }
}
