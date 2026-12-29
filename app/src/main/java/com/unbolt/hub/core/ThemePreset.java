// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.card.MaterialCardView;
import com.unbolt.hub.R;

import java.util.Locale;

/**
 * The six Unbolt theme presets shared with the desktop family.
 *
 * <p>Each preset owns two palettes (dark and light) plus a corner radius. The
 * colour tokens here are the reference values; the matching
 * {@code ThemeOverlay.UnboltHub.Preset.*} styles in {@code res/values/presets.xml}
 * and {@code res/values-night/presets.xml} carry the same numbers into the
 * Material theme, so a preset repaints every {@code ?attr/color*} consumer
 * without per-view overrides. Keep the two in step when a token changes.
 */
public final class ThemePreset {

    public static final String DEFAULT_ID = "orbit";

    /** Colour roles the Hub needs from a preset. */
    public static final class Colors {
        public final int background;
        public final int surface;
        public final int surfaceVariant;
        public final int outline;
        public final int onSurface;
        public final int onSurfaceVariant;
        public final int primary;
        public final int onPrimary;
        public final int secondary;
        public final int onSecondary;

        Colors(int background, int surface, int surfaceVariant, int outline,
               int onSurface, int onSurfaceVariant, int primary, int onPrimary,
               int secondary, int onSecondary) {
            this.background = background;
            this.surface = surface;
            this.surfaceVariant = surfaceVariant;
            this.outline = outline;
            this.onSurface = onSurface;
            this.onSurfaceVariant = onSurfaceVariant;
            this.primary = primary;
            this.onPrimary = onPrimary;
            this.secondary = secondary;
            this.onSecondary = onSecondary;
        }
    }

    public final String id;
    public final int nameRes;
    public final int cornerDp;
    public final Colors dark;
    public final Colors light;
    private final int overlayRes;

    private ThemePreset(String id, int nameRes, int cornerDp, Colors dark, Colors light,
                        int overlayRes) {
        this.id = id;
        this.nameRes = nameRes;
        this.cornerDp = cornerDp;
        this.dark = dark;
        this.light = light;
        this.overlayRes = overlayRes;
    }

    private static final ThemePreset[] PRESETS = {
            new ThemePreset("orbit", R.string.preset_orbit, 24,
                    new Colors(0xFF0A0C14, 0xFF131A2C, 0xFF1A2438, 0xFF36415C, 0xFFF2F5FF, 0xFF9AA6C3, 0xFF6F8CFF, 0xFF08122B, 0xFFB083FF, 0xFF08122B),
                    new Colors(0xFFF4F6FB, 0xFFFFFFFF, 0xFFF2F5FF, 0xFFD9DCE3, 0xFF1C1C1E, 0xFF5C6472, 0xFF3B5BDB, 0xFFFFFFFF, 0xFF7B3FD4, 0xFFFFFFFF),
                    R.style.ThemeOverlay_UnboltHub_Preset_Orbit),
            new ThemePreset("obsidian", R.string.preset_obsidian, 14,
                    new Colors(0xFF08090A, 0xFF121315, 0xFF17181B, 0xFF2E3136, 0xFFF5F5F2, 0xFFA3A39C, 0xFFFFB454, 0xFF1A1204, 0xFFE6E6E6, 0xFF1A1204),
                    new Colors(0xFFF5F4EF, 0xFFFFFFFF, 0xFFF3F1E9, 0xFFD3CFC2, 0xFF16171A, 0xFF55565C, 0xFF8A5A00, 0xFFFFFFFF, 0xFF3B3D42, 0xFFFFFFFF),
                    R.style.ThemeOverlay_UnboltHub_Preset_Obsidian),
            new ThemePreset("paper", R.string.preset_paper, 20,
                    new Colors(0xFF17150F, 0xFF211E16, 0xFF2A2619, 0xFF4C4529, 0xFFF5EFDF, 0xFFC0B69E, 0xFFA5A1FF, 0xFF10103A, 0xFFE8C07A, 0xFF10103A),
                    new Colors(0xFFF6F2E9, 0xFFFFFFFF, 0xFFFAF7F0, 0xFFDCD3C2, 0xFF211D16, 0xFF5C5445, 0xFF3F3D9E, 0xFFFFFFFF, 0xFF8A5A2B, 0xFFFFFFFF),
                    R.style.ThemeOverlay_UnboltHub_Preset_Paper),
            new ThemePreset("phosphor", R.string.preset_phosphor, 8,
                    new Colors(0xFF000000, 0xFF07110A, 0xFF0B1A0F, 0xFF1E4A2A, 0xFFC8FFD4, 0xFF6FCF8B, 0xFF39FF6A, 0xFF001605, 0xFFB6FF6A, 0xFF001605),
                    new Colors(0xFFEFFBF2, 0xFFFFFFFF, 0xFFEAF7EF, 0xFFBFD9C8, 0xFF10281A, 0xFF3F6B4F, 0xFF0E7A38, 0xFFFFFFFF, 0xFF3C7A00, 0xFFFFFFFF),
                    R.style.ThemeOverlay_UnboltHub_Preset_Phosphor),
            new ThemePreset("sakura", R.string.preset_sakura, 28,
                    new Colors(0xFF1A0F18, 0xFF2A1826, 0xFF35202F, 0xFF5C3A50, 0xFFFFE9F3, 0xFFD9A8C0, 0xFFFF8FC7, 0xFF2B0016, 0xFFC49BFF, 0xFF2B0016),
                    new Colors(0xFFFFF6FA, 0xFFFFFFFF, 0xFFFFF2F8, 0xFFF2CBDD, 0xFF2B1220, 0xFF8A4F6B, 0xFFC2185B, 0xFFFFFFFF, 0xFF6A1FB0, 0xFFFFFFFF),
                    R.style.ThemeOverlay_UnboltHub_Preset_Sakura),
            new ThemePreset("abyss", R.string.preset_abyss, 20,
                    new Colors(0xFF04121A, 0xFF0A2230, 0xFF0E2C3C, 0xFF1E5470, 0xFFE0F7FF, 0xFF8FC4D6, 0xFF22D3EE, 0xFF00222B, 0xFF6FB1FF, 0xFF00222B),
                    new Colors(0xFFEFFAFF, 0xFFFFFFFF, 0xFFEFF9FF, 0xFFC3E2EF, 0xFF06232E, 0xFF3C6B7C, 0xFF00708C, 0xFFFFFFFF, 0xFF005FC4, 0xFFFFFFFF),
                    R.style.ThemeOverlay_UnboltHub_Preset_Abyss),
            new ThemePreset("ember", R.string.preset_ember, 18,
                    new Colors(0xFF120D0A, 0xFF1E1512, 0xFF2A1C17, 0xFF433026, 0xFFFFF2EC, 0xFFD4C0B5, 0xFFFF8A4C, 0xFF2A0E00, 0xFFFFC24D, 0xFF2A0E00),
                    new Colors(0xFFFDF5F1, 0xFFFFFFFF, 0xFFFAF0EA, 0xFFE5D3C8, 0xFF1F1512, 0xFF6E5A50, 0xFFC4471B, 0xFFFFFFFF, 0xFF8A5100, 0xFFFFFFFF),
                    R.style.ThemeOverlay_UnboltHub_Preset_Ember),
            new ThemePreset("moss", R.string.preset_moss, 26,
                    new Colors(0xFF070F0A, 0xFF101C14, 0xFF17281C, 0xFF2B4433, 0xFFEAFBEF, 0xFFB4D6BF, 0xFF8BE04E, 0xFF0B2100, 0xFF4ADE80, 0xFF0B2100),
                    new Colors(0xFFF3FAF4, 0xFFFFFFFF, 0xFFF0F9F1, 0xFFC8DECE, 0xFF0C1F12, 0xFF476050, 0xFF2F7A12, 0xFFFFFFFF, 0xFF067A35, 0xFFFFFFFF),
                    R.style.ThemeOverlay_UnboltHub_Preset_Moss),
            new ThemePreset("cobalt", R.string.preset_cobalt, 12,
                    new Colors(0xFF05070F, 0xFF0E1322, 0xFF141B2E, 0xFF2A3350, 0xFFEDF1FF, 0xFFB6C1E0, 0xFF3B82F6, 0xFF001A3D, 0xFFFF6B6B, 0xFF001A3D),
                    new Colors(0xFFF2F5FD, 0xFFFFFFFF, 0xFFEEF2FC, 0xFFC9D4EE, 0xFF0B1226, 0xFF4C5872, 0xFF1D4ED8, 0xFFFFFFFF, 0xFFB3261E, 0xFFFFFFFF),
                    R.style.ThemeOverlay_UnboltHub_Preset_Cobalt),
    };

    /** All six presets in the order they appear in Settings. */
    @NonNull
    public static ThemePreset[] all() {
        return PRESETS.clone();
    }

    /** Never null: an unknown or blank id falls back to the default preset. */
    @NonNull
    public static ThemePreset byId(@Nullable String id) {
        if (id != null) {
            String wanted = id.trim().toLowerCase(Locale.US);
            for (ThemePreset preset : PRESETS) {
                if (preset.id.equals(wanted)) {
                    return preset;
                }
            }
        }
        return PRESETS[0];
    }

    /** The preset the user picked, or the default before the pref exists. */
    @NonNull
    public static ThemePreset current(Context context) {
        return byId(Prefs.preset(context));
    }

    public static boolean isNight(Context context) {
        int mode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    /** The dark or light palette for the configuration in force. */
    @NonNull
    public Colors colors(Context context) {
        return isNight(context) ? dark : light;
    }

    /** Corner radius in pixels for the configuration in force, with the user's corner scale. */
    public static int cardRadiusPx(Context context) {
        ThemePreset preset = current(context);
        return Math.round(preset.cornerDp * context.getResources()
                .getDisplayMetrics().density * Prefs.cornerScale(context, preset.id));
    }

    /**
     * Layers the stored preset over the activity theme. Call once per activity,
     * after any dynamic-colour overlay and before the first {@code setContentView},
     * so every inflated {@code ?attr/color*} resolves to the preset.
     */
    public static void apply(Activity activity) {
        ThemePreset preset = current(activity);
        activity.getTheme().applyStyle(preset.overlayRes, true);
    }

    /** Apply the preset's corner radius to every card in a tree (cards only). */
    public static void applyCardRadii(@Nullable View root) {
        if (root == null) {
            return;
        }
        if (root instanceof MaterialCardView) {
            ((MaterialCardView) root).setRadius(cardRadiusPx(root.getContext()));
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                applyCardRadii(group.getChildAt(i));
            }
        }
    }
}
