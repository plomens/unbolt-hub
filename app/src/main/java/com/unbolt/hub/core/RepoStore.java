// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
package com.unbolt.hub.core;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

/** Persists the user's added repository URLs (JSON array in SharedPreferences). */
public final class RepoStore {

    private static final String FILE = "suite_repos";
    private static final String KEY = "urls";

    public static List<String> list(Context ctx) {
        List<String> out = new ArrayList<>();
        try {
            String raw = prefs(ctx).getString(KEY, "[]");
            JSONArray arr = new JSONArray(raw == null ? "[]" : raw);
            for (int i = 0; i < arr.length(); i++) out.add(arr.getString(i));
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** @return the stored list after the add, or null when the URL was refused. */
    public static List<String> add(Context ctx, String rawUrl) {
        RepoRules.Verdict v = RepoRules.check(rawUrl, list(ctx));
        if (!v.ok()) return null;
        List<String> urls = list(ctx);
        urls.add(v.normalised);
        save(ctx, urls);
        return urls;
    }

    public static List<String> remove(Context ctx, String url) {
        List<String> urls = list(ctx);
        for (int i = urls.size() - 1; i >= 0; i--) {
            if (urls.get(i).equalsIgnoreCase(url)) urls.remove(i);
        }
        save(ctx, urls);
        return urls;
    }

    private static void save(Context ctx, List<String> urls) {
        JSONArray arr = new JSONArray();
        for (String u : urls) arr.put(u);
        prefs(ctx).edit().putString(KEY, arr.toString()).apply();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    private RepoStore() {
    }
}
