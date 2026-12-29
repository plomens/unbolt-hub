// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import com.unbolt.hub.MainActivity;

/** One row in the global search. */
public final class SearchEntry {

    public final String title;
    public final String subtitle;
    public final String category;
    public final int tab;
    public final String toolId;
    public final String url;
    public final boolean playground;
    public final String toyId;
    public final int colour;

    public SearchEntry(String title, String subtitle, String category, int tab,
                       String toolId, String url, int colour) {
        this(title, subtitle, category, tab, toolId, url, false, null, colour);
    }

    public SearchEntry(String title, String subtitle, String category, int tab,
                       String toolId, String url, boolean playground, String toyId, int colour) {
        this.title = title;
        this.subtitle = subtitle;
        this.category = category;
        this.tab = tab;
        this.toolId = toolId;
        this.url = url;
        this.playground = playground;
        this.toyId = toyId;
        this.colour = colour;
    }

    public static SearchEntry screen(String title, String subtitle, int tab, String category, int colour) {
        return new SearchEntry(title, subtitle, category, tab, null, null, colour);
    }

    public static SearchEntry tool(String title, String subtitle, String toolId, int colour) {
        return new SearchEntry(title, subtitle, "Tool", MainActivity.TAB_TOOLS, toolId, null, colour);
    }

    public static SearchEntry setting(String title, String subtitle) {
        return new SearchEntry(title, subtitle, "Setting", MainActivity.SCREEN_SETTINGS, null, null,
                0xFF93A0B8);
    }

    public static SearchEntry action(String title, String subtitle, int tab) {
        return new SearchEntry(title, subtitle, "Action", tab, null, null, 0xFF3787FF);
    }

    public static SearchEntry link(String title, String subtitle, String url) {
        return new SearchEntry(title, subtitle, "Link", MainActivity.SCREEN_SETTINGS, null, url,
                0xFF3787FF);
    }

    public static SearchEntry playground(String title, String subtitle) {
        return new SearchEntry(title, subtitle, "Playground", MainActivity.TAB_PLAYGROUND, null, null,
                true, null, 0xFF30D158);
    }

    public static SearchEntry toy(String title, String subtitle, String toyId) {
        return new SearchEntry(title, subtitle, "Playground", MainActivity.TAB_PLAYGROUND, null, null,
                false, toyId, 0xFF35C9F0);
    }
}
