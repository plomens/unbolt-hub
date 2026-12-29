// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Build;

import androidx.appcompat.app.AppCompatDelegate;

import com.unbolt.hub.core.Prefs;
import com.unbolt.hub.core.SiteSync;
import com.unbolt.hub.core.ThemePreset;

/**
 * Applies the persisted theme before any activity inflates.
 *
 * <p>Night mode is global ({@link AppCompatDelegate}); the colour preset is a
 * theme overlay and therefore activity-scoped, so every activity calls
 * {@link #applyPreset(Activity)} once, after any dynamic-colour overlay and
 * before {@code setContentView}.
 */
public class HubApp extends Application {

    /** True once this process has run {@link #onCreate()} — a real cold start. */
    private static boolean sProcessStarted;
    /** One intro per process, however many activities are created. */
    private static boolean sSplashClaimed;

    @Override
    public void onCreate() {
        super.onCreate();
        sProcessStarted = true;
        applyTheme(this);
        // An app update can reset activity-alias state; re-assert the picked icon
        // so the launcher never falls back to the default after an upgrade.
        Prefs.applyStoredLauncherIcon(this);
        // Keep the download list current. Off the main thread; a failure is silent:
        // Updates and Tools fall back to the saved copy, then to the bundle.
        SiteSync.syncInBackground(this, null);
    }

    /**
     * Reserves the launch intro. It plays once per process: never on rotation,
     * never on a theme-change recreate (saved state present), and never on a
     * warm return to the activity (the process already ran it). A deep link or
     * notification that starts the process fresh does play it, once.
     */
    public static synchronized boolean claimColdStartSplash(boolean hasSavedState) {
        if (hasSavedState || !sProcessStarted || sSplashClaimed) {
            return false;
        }
        sSplashClaimed = true;
        return true;
    }

    /** Light / dark / system. The colour preset is layered on top per activity. */
    public static void applyTheme(Context context) {
        int mode = Prefs.themeMode(context);
        int nightMode;
        switch (mode) {
            case Prefs.THEME_LIGHT:
                nightMode = AppCompatDelegate.MODE_NIGHT_NO;
                break;
            case Prefs.THEME_DARK:
                nightMode = AppCompatDelegate.MODE_NIGHT_YES;
                break;
            default:
                nightMode = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
                break;
        }
        if (AppCompatDelegate.getDefaultNightMode() != nightMode) {
            AppCompatDelegate.setDefaultNightMode(nightMode);
        }
        // Resolve the preset once per theme application so a bad stored id
        // never reaches the overlay lookup.
        ThemePreset.current(context);
    }

    /**
     * Layers the stored Unbolt preset (Orbit Ice, Obsidian, Paper, Phosphor,
     * Sakura, Abyss) over the activity theme. Call after
     * {@link #applyTheme(Context)} and after any dynamic-colour overlay, before
     * {@code setContentView}, so the preset wins over both.
     */
    public static void applyPreset(Activity activity) {
        ThemePreset.apply(activity);
    }

    public static boolean dynamicColourAvailable() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }
}
