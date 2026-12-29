// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.app.ActivityManager;
import android.content.Context;
import android.view.WindowManager;

/** Shared Auto / Full / Balanced / Reduced policy for the Unbolt apps. */
public final class MotionProfile {
    private MotionProfile() {}

    public static String resolved(Context context) {
        String raw = Prefs.motionProfile(context);
        if (!"auto".equals(raw)) return raw;
        ActivityManager am = context.getSystemService(ActivityManager.class);
        if (am != null && am.isLowRamDevice()) return "reduced";
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(info);
        double ramGb = info.totalMem / 1073741824.0;
        int cores = Runtime.getRuntime().availableProcessors();
        if (ramGb >= 7.0 && cores >= 8) return "full";
        if (ramGb >= 5.0 && cores >= 6) return "balanced";
        return "reduced";
    }

    public static boolean allowHighRefresh(Context context) {
        if ("reduced".equals(resolved(context))) return false;
        return refreshRate(context) >= 90f;
    }

    public static float refreshRate(Context context) {
        try {
            return context.getSystemService(WindowManager.class).getDefaultDisplay().getRefreshRate();
        } catch (Throwable t) {
            return 60f;
        }
    }
}
