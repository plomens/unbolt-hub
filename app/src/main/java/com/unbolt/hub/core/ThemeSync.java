// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.net.Uri;

import com.google.android.material.color.MaterialColors;

/**
 * Read-only client for PolyQon's exported theme provider.
 *
 * <p>Contract: {@code content://com.polyqon.app.theme/theme}. When PolyQon is
 * absent or has never saved a palette the call returns null and the Hub keeps
 * its own Material 3 colours. No hard dependency, no writes, no broadcasts.
 */
public final class ThemeSync {

    public static final Uri URI = Uri.parse("content://com.polyqon.app.theme/theme");

    private ThemeSync() {
    }

    public static Palette read(Context context) {
        Cursor cursor = null;
        try {
            ContentResolver resolver = context.getContentResolver();
            cursor = resolver.query(URI, null, null, null, null);
            if (cursor == null || !cursor.moveToFirst()) {
                return null;
            }
            int version = cursor.getInt(cursor.getColumnIndexOrThrow("version"));
            if (version <= 0) {
                return null;
            }
            return new Palette(
                    version,
                    cursor.getInt(cursor.getColumnIndexOrThrow("seed")),
                    cursor.getInt(cursor.getColumnIndexOrThrow("primary")),
                    cursor.getInt(cursor.getColumnIndexOrThrow("secondary")),
                    cursor.getInt(cursor.getColumnIndexOrThrow("tertiary")),
                    cursor.getInt(cursor.getColumnIndexOrThrow("background")),
                    cursor.getInt(cursor.getColumnIndexOrThrow("surface")),
                    cursor.getInt(cursor.getColumnIndexOrThrow("on_surface")),
                    cursor.getString(cursor.getColumnIndexOrThrow("icon_shape")),
                    cursor.getLong(cursor.getColumnIndexOrThrow("updated_at")));
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
    }

    /** Accent used for small UI touches; a manual scheme wins, then PolyQon, then the preset. */
    public static int accent(Context context) {
        int manual = ThemeAccent.primary(Prefs.accentScheme(context), ThemePreset.isNight(context));
        if (manual != 0) {
            return manual;
        }
        if (Prefs.polyqonSync(context)) {
            Palette palette = read(context);
            if (palette != null && palette.primary != 0) {
                return palette.primary;
            }
        }
        return MaterialColors.getColor(context,
                androidx.appcompat.R.attr.colorPrimary, 0xFF3787FF);
    }

    public static ColorStateList accentStateList(Context context) {
        int accent = accent(context);
        return new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_enabled}, new int[]{}},
                new int[]{accent, accent});
    }

    public static final class Palette {
        public final int version;
        public final int seed;
        public final int primary;
        public final int secondary;
        public final int tertiary;
        public final int background;
        public final int surface;
        public final int onSurface;
        public final String iconShape;
        public final long updatedAt;

        public Palette(int version, int seed, int primary, int secondary, int tertiary,
                       int background, int surface, int onSurface, String iconShape, long updatedAt) {
            this.version = version;
            this.seed = seed;
            this.primary = primary;
            this.secondary = secondary;
            this.tertiary = tertiary;
            this.background = background;
            this.surface = surface;
            this.onSurface = onSurface;
            this.iconShape = iconShape;
            this.updatedAt = updatedAt;
        }
    }
}
