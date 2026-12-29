// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import android.content.Context;

import com.unbolt.hub.BuildConfig;
import com.unbolt.hub.MainActivity;
import com.unbolt.hub.R;
import com.unbolt.hub.core.ToolRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Builds and filters the searchable index of screens, tools and settings. */
public final class SearchIndex {

    private SearchIndex() {
    }

    public static List<SearchEntry> build(Context context) {
        List<SearchEntry> entries = new ArrayList<>();
        entries.add(SearchEntry.screen(context.getString(R.string.nav_home),
                context.getString(R.string.entry_home), MainActivity.TAB_HOME,
                "Screen", 0xFF3787FF));
        entries.add(SearchEntry.screen(context.getString(R.string.nav_playground),
                context.getString(R.string.entry_playground_sub), MainActivity.TAB_PLAYGROUND,
                "Screen", 0xFF30D158));
        entries.add(SearchEntry.screen(context.getString(R.string.nav_tools),
                context.getString(R.string.entry_tools), MainActivity.TAB_TOOLS,
                "Screen", 0xFF3787FF));
        entries.add(SearchEntry.screen(context.getString(R.string.nav_more),
                context.getString(R.string.entry_more), MainActivity.TAB_MORE,
                "Screen", 0xFF93A0B8));
        entries.add(SearchEntry.screen(context.getString(R.string.nav_activity),
                context.getString(R.string.entry_activity), MainActivity.SCREEN_ACTIVITY,
                "Screen", 0xFF93A0B8));
        entries.add(SearchEntry.screen(context.getString(R.string.nav_settings),
                context.getString(R.string.entry_settings), MainActivity.SCREEN_SETTINGS,
                "Screen", 0xFF93A0B8));

        for (ToolRegistry.Tool tool : ToolRegistry.tools()) {
            entries.add(SearchEntry.tool(tool.name, tool.tagline, tool.id, tool.color));
        }

        entries.add(SearchEntry.setting(context.getString(R.string.entry_theme),
                context.getString(R.string.settings_theme)));
        entries.add(SearchEntry.setting(context.getString(R.string.entry_mode),
                context.getString(R.string.mode_desc)));
        entries.add(SearchEntry.setting(context.getString(R.string.entry_tutorial),
                context.getString(R.string.tutorial_show)));
        entries.add(SearchEntry.setting(context.getString(R.string.entry_reset_tutorial),
                context.getString(R.string.tutorial_reset_desc)));
        entries.add(SearchEntry.setting(context.getString(R.string.entry_polyqon),
                context.getString(R.string.settings_polyqon_desc)));
        entries.add(SearchEntry.setting(context.getString(R.string.entry_copy),
                context.getString(R.string.settings_copy_desc)));
        entries.add(SearchEntry.setting(context.getString(R.string.entry_share),
                context.getString(R.string.settings_share_desc)));
        entries.add(SearchEntry.setting(context.getString(R.string.entry_clear),
                context.getString(R.string.settings_clear_desc)));

        entries.add(SearchEntry.action(context.getString(R.string.entry_refresh),
                context.getString(R.string.nav_home), MainActivity.TAB_HOME));

        entries.add(SearchEntry.link(context.getString(R.string.entry_website),
                BuildConfig.SITE_BASE, BuildConfig.SITE_BASE));
        entries.add(SearchEntry.link(context.getString(R.string.entry_downloads),
                BuildConfig.SITE_BASE + "/downloads/", BuildConfig.SITE_BASE + "/downloads/"));

        entries.add(SearchEntry.playground(context.getString(R.string.entry_playground),
                context.getString(R.string.entry_playground_sub)));
        entries.add(SearchEntry.toy(context.getString(R.string.entry_maze),
                context.getString(R.string.entry_maze_sub), "maze"));
        entries.add(SearchEntry.toy(context.getString(R.string.entry_field),
                context.getString(R.string.entry_field_sub), "field"));
        entries.add(SearchEntry.toy(context.getString(R.string.entry_pulse),
                context.getString(R.string.entry_pulse_sub), "pulse"));
        entries.add(SearchEntry.toy(context.getString(R.string.entry_buzz),
                context.getString(R.string.entry_buzz_sub), "buzz"));
        entries.add(SearchEntry.toy(context.getString(R.string.entry_gravity),
                context.getString(R.string.entry_gravity_sub), "gravity"));
        return entries;
    }

    public static List<SearchEntry> filter(List<SearchEntry> entries, String query) {
        if (query == null || query.trim().isEmpty()) {
            return entries;
        }
        String needle = query.trim().toLowerCase(Locale.US);
        List<SearchEntry> starts = new ArrayList<>();
        List<SearchEntry> contains = new ArrayList<>();
        for (SearchEntry entry : entries) {
            String title = entry.title.toLowerCase(Locale.US);
            String subtitle = entry.subtitle == null ? "" : entry.subtitle.toLowerCase(Locale.US);
            String category = entry.category == null ? "" : entry.category.toLowerCase(Locale.US);
            if (title.startsWith(needle)) {
                starts.add(entry);
            } else if (title.contains(needle) || subtitle.contains(needle) || category.contains(needle)) {
                contains.add(entry);
            }
        }
        starts.addAll(contains);
        return Collections.unmodifiableList(starts);
    }
}
