// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

import android.content.Context;
import android.graphics.Color;
import android.util.Log;

import org.json.JSONObject;

/**
 * The native half of Design Packs for Hub.
 *
 * <p>Hub's page is themed by {@code hub-design.js}, but the toolbar, root pill and dock are Java
 * views — the page cannot reach them. This reads the same installed pack and answers with the few
 * colours the shell needs, so the whole app wears one design instead of half of it.
 *
 * <p>Returns 0 for "no pack", which callers read as "leave the stock look alone".
 */
public final class PackTheme {
    private static final String TAG = "HubPackTheme";

    private PackTheme() {}

    /** ARGB from the pack's primary token, or 0 when no pack is installed / dev mode is off. */
    public static int accent(Context ctx) {
        return token(ctx, "primary");
    }

    public static int background(Context ctx) {
        return token(ctx, "bg");
    }

    public static int surface(Context ctx) {
        return token(ctx, "surface");
    }

    public static int line(Context ctx) {
        return token(ctx, "line");
    }

    public static int text(Context ctx) {
        return token(ctx, "text");
    }

    /**
     * One token, resolved through the pack's own table. Deliberately reads the archive through the
     * same bridge the page uses, so native and web can never disagree about what the pack says.
     */
    public static int token(Context ctx, String name) {
        DesignPackBridge bridge = new DesignPackBridge(ctx);
        if (!bridge.devMode()) return 0;
        String raw = bridge.activePack();
        if (raw == null || raw.isEmpty()) return 0;
        try {
            JSONObject pack = new JSONObject(raw);
            JSONObject tokens = pack.optJSONObject("tokens");
            if (tokens == null) return 0;
            String value = tokens.optString(name, "");
            int colour = parseColour(tokens, value);
            if (colour != 0) return colour;
            // Fall back to the neighbouring slot rather than dropping to stock mid-theme.
            if ("surface".equals(name)) return parseColour(tokens, tokens.optString("bg", ""));
            if ("line".equals(name)) return parseColour(tokens, tokens.optString("surface_alt", ""));
            return 0;
        } catch (Exception e) {
            Log.w(TAG, "pack theme read failed", e);
            return 0;
        }
    }

    /** "#RRGGBB", "#AARRGGBB" or "@token" (one level of indirection). */
    private static int parseColour(JSONObject tokens, String value) {
        if (value == null || value.isEmpty()) return 0;
        if (value.charAt(0) == '@') {
            String next = tokens.optString(value.substring(1), "");
            if (next.isEmpty() || next.charAt(0) == '@') return 0;
            return parseColour(tokens, next);
        }
        String hex = value.startsWith("#") ? value.substring(1) : value;
        try {
            if (hex.length() == 6) return 0xFF000000 | (int) Long.parseLong(hex, 16);
            if (hex.length() == 8) return (int) Long.parseLong(hex, 16);
        } catch (NumberFormatException ignored) {
            // fall through
        }
        return 0;
    }

    /** Alpha helper that keeps callers readable. */
    public static int withAlpha(int colour, int alpha) {
        return Color.argb(alpha, Color.red(colour), Color.green(colour), Color.blue(colour));
    }
}
