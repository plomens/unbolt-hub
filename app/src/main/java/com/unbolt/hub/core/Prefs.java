// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.content.Context;
import android.content.SharedPreferences;

import com.unbolt.hub.BuildConfig;

/** Small, typed wrapper around the app's preferences. */
public final class Prefs {

    public static final int THEME_SYSTEM = 0;
    public static final int THEME_LIGHT = 1;
    public static final int THEME_DARK = 2;

    private static final String FILE = "hub_prefs";
    private static final String KEY_THEME = "theme_mode";
    private static final String KEY_PRESET = "theme_preset";
    private static final String KEY_DYNAMIC = "dynamic_color";
    private static final String KEY_POLYQON = "polyqon_sync";
    private static final String KEY_SIMPLE_MODE = "simple_mode";
    private static final String KEY_TUTORIAL_SEEN_VERSION = "tutorial_seen_version";
    private static final String KEY_TUTORIAL_SEEN_ONCE = "tutorial_seen_once";
    private static final String KEY_ACCORDION = "accordion_";
    private static final String KEY_MOTION = "motion_profile";
    private static final String KEY_ANNOUNCEMENT = "seen_announcement";
    private static final String KEY_ACCENT = "accent_scheme";
    private static final String KEY_GLOW = "glow";
    private static final String KEY_CORNER = "corner_scale";
    private static final String KEY_DENSITY = "density";
    private static final String KEY_BACKDROP = "backdrop";
    private static final String KEY_UI_SCALE = "ui_scale";
    private static final String KEY_GLOW_SWEEP = "glow_sweep";
    private static final String KEY_LAUNCHER_ICON = "launcher_icon";

    private Prefs() {
    }

    public static SharedPreferences get(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static String seenAnnouncement(Context context) {
        return get(context).getString(KEY_ANNOUNCEMENT, "");
    }

    public static void setSeenAnnouncement(Context context, String id) {
        get(context).edit().putString(KEY_ANNOUNCEMENT, id == null ? "" : id).apply();
    }

    public static int themeMode(Context context) {
        return get(context).getInt(KEY_THEME, THEME_SYSTEM);
    }

    public static void setThemeMode(Context context, int mode) {
        get(context).edit().putInt(KEY_THEME, mode).apply();
    }

    /** Id of the chosen Unbolt theme preset; see {@link ThemePreset}. */
    public static String preset(Context context) {
        return get(context).getString(KEY_PRESET, ThemePreset.DEFAULT_ID);
    }

    public static void setPreset(Context context, String id) {
        String value = id == null || id.trim().isEmpty()
                ? ThemePreset.DEFAULT_ID : id.trim();
        get(context).edit().putString(KEY_PRESET, value).apply();
    }

    public static boolean dynamicColor(Context context) {
        return get(context).getBoolean(KEY_DYNAMIC, false);
    }

    public static void setDynamicColor(Context context, boolean enabled) {
        get(context).edit().putBoolean(KEY_DYNAMIC, enabled).apply();
    }

    public static boolean polyqonSync(Context context) {
        return get(context).getBoolean(KEY_POLYQON, true);
    }

    public static void setPolyqonSync(Context context, boolean enabled) {
        get(context).edit().putBoolean(KEY_POLYQON, enabled).apply();
    }

    /**
     * Update-check state moved to {@link SecurePrefs} (Keystore-backed). These
     * two stay as thin delegates so existing call sites keep working.
     */
    public static long lastUpdateCheck(Context context) {
        return SecurePrefs.lastUpdateCheck(context);
    }

    public static void setLastUpdateCheck(Context context, long timestamp) {
        SecurePrefs.setLastUpdateCheck(context, timestamp);
    }

    /** True for a fresh install: only the essentials are shown until the user asks for more. */
    public static boolean simpleMode(Context context) {
        return get(context).getBoolean(KEY_SIMPLE_MODE, true);
    }

    public static void setSimpleMode(Context context, boolean simple) {
        get(context).edit().putBoolean(KEY_SIMPLE_MODE, simple).apply();
    }

    public static String motionProfile(Context context) {
        return get(context).getString(KEY_MOTION, "auto");
    }

    public static void setMotionProfile(Context context, String value) {
        get(context).edit().putString(KEY_MOTION, value).apply();
    }

    /** Manager accent scheme; "preset" lets the preset supply the accent. */
    public static String accentScheme(Context context) {
        return get(context).getString(KEY_ACCENT, "preset");
    }

    public static void setAccentScheme(Context context, String id) {
        get(context).edit().putString(KEY_ACCENT, id == null ? "preset" : id).apply();
    }

    /** Glow strength 0..1. */
    public static float glow(Context context) {
        return get(context).getFloat(KEY_GLOW, 0.6f);
    }

    public static void setGlow(Context context, float value) {
        get(context).edit().putFloat(KEY_GLOW, Math.max(0f, Math.min(1f, value))).apply();
    }

    /** Corner radius multiplier over the preset, 0.6..1.6. */
    /** Corner multiplier for the active preset (each preset keeps its own shape). */
    public static float cornerScale(Context context) {
        return cornerScale(context, preset(context));
    }

    /** Corner multiplier stored for [presetId], or 1.0 when it has never been changed. */
    public static float cornerScale(Context context, String presetId) {
        return get(context).getFloat(KEY_CORNER + ":" + presetId, 1f);
    }

    public static void setCornerScale(Context context, float value) {
        setCornerScale(context, preset(context), value);
    }

    public static void setCornerScale(Context context, String presetId, float value) {
        float clamped = Math.max(0.6f, Math.min(1.6f, value));
        get(context).edit().putFloat(KEY_CORNER + ":" + presetId, clamped).apply();
    }

    /** comfortable / compact. */
    public static String density(Context context) {
        return get(context).getString(KEY_DENSITY, "comfortable");
    }

    public static void setDensity(Context context, String value) {
        get(context).edit().putString(KEY_DENSITY, value == null ? "comfortable" : value).apply();
    }

    /** aurora / plain / grid. */
    public static String backdrop(Context context) {
        return get(context).getString(KEY_BACKDROP, "aurora");
    }

    public static void setBackdrop(Context context, String value) {
        get(context).edit().putString(KEY_BACKDROP, value == null ? "aurora" : value).apply();
    }

    /** Text/DP scale for the shell, 0.9..1.2. */
    public static float uiScale(Context context) {
        return get(context).getFloat(KEY_UI_SCALE, 1f);
    }

    public static void setUiScale(Context context, float value) {
        get(context).edit().putFloat(KEY_UI_SCALE, Math.max(0.9f, Math.min(1.2f, value))).apply();
    }

    /** The travelling light sweep on glow cards. */
    public static boolean glowSweep(Context context) {
        return get(context).getBoolean(KEY_GLOW_SWEEP, true);
    }

    public static void setGlowSweep(Context context, boolean enabled) {
        get(context).edit().putBoolean(KEY_GLOW_SWEEP, enabled).apply();
    }

    /** Which launcher icon the user picked: original / mint / lava / mono. */
    public static String launcherIcon(Context context) {
        return get(context).getString(KEY_LAUNCHER_ICON, "original");
    }

    /**
     * Enables the alias for [id] and disables the other three. DONT_KILL_APP keeps the
     * activity alive; the launcher picks the new icon up on its next refresh.
     */
    public static void setLauncherIcon(Context context, String id) {
        String chosen = id == null ? "original" : id;
        get(context).edit().putString(KEY_LAUNCHER_ICON, chosen).apply();
        String[] ids = {"original", "mint", "lava", "mono"};
        String[] names = {".IconOriginal", ".IconMint", ".IconLava", ".IconMono"};
        android.content.pm.PackageManager pm = context.getPackageManager();
        // Enable the target first: the launcher must never see zero entries.
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < ids.length; i++) {
                boolean on = ids[i].equals(chosen);
                if (pass == 0 && !on) continue;
                if (pass == 1 && on) continue;
                // The alias lives under the class package, not the applicationId:
                // on the Play build the id is com.unbolt.hub.play while the alias
                // is com.unbolt.hub.IconX (crash found on device, 2026-12-16).
                // Never let an icon problem take the app down at startup.
                try {
                    pm.setComponentEnabledSetting(
                            new android.content.ComponentName(context.getPackageName(),
                                    com.unbolt.hub.HubApp.class.getPackage().getName() + names[i]),
                            on ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                               : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            android.content.pm.PackageManager.DONT_KILL_APP);
                } catch (Throwable t) {
                    android.util.Log.w("Prefs", "launcher icon alias failed: " + names[i], t);
                }
            }
        }
    }

    /** Re-applies the stored launcher icon after an update (alias state can reset). */
    public static void applyStoredLauncherIcon(Context context) {
        setLauncherIcon(context, launcherIcon(context));
    }

    /**
     * True once the tour has ever been shown. Once-ever, not per-version:
     * an update must never re-pop the tour. The legacy per-version
     * stamp still counts as seen and is migrated to the boolean on first read.
     */
    public static boolean tutorialSeen(Context context) {
        SharedPreferences prefs = get(context);
        if (prefs.getBoolean(KEY_TUTORIAL_SEEN_ONCE, false)) return true;
        String legacy = prefs.getString(KEY_TUTORIAL_SEEN_VERSION, "");
        if (legacy != null && !legacy.isEmpty()) {
            prefs.edit().putBoolean(KEY_TUTORIAL_SEEN_ONCE, true).apply();
            return true;
        }
        return false;
    }

    public static void setTutorialSeen(Context context, boolean seen) {
        get(context).edit()
                .putBoolean(KEY_TUTORIAL_SEEN_ONCE, seen)
                .apply();
    }

    public static void resetTutorial(Context context) {
        get(context).edit()
                .remove(KEY_TUTORIAL_SEEN_VERSION)
                .remove(KEY_TUTORIAL_SEEN_ONCE)
                .apply();
    }

    /** Remembers whether a named disclosure section is expanded. */
    public static boolean accordionOpen(Context context, String key, boolean fallback) {
        return get(context).getBoolean(KEY_ACCORDION + key, fallback);
    }

    public static void setAccordionOpen(Context context, String key, boolean open) {
        get(context).edit().putBoolean(KEY_ACCORDION + key, open).apply();
    }
}
