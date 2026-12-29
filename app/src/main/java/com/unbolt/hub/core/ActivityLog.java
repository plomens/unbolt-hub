// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Append-only, on-device activity feed. Capped so it can never grow unbounded. */
public final class ActivityLog {

    private static final String FILE = "hub_activity";
    private static final String KEY = "entries_v1";
    private static final int LIMIT = 80;

    private ActivityLog() {
    }

    public static void add(Context context, String type, String title, String detail) {
        SharedPreferences prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        synchronized (ActivityLog.class) {
            List<Item> items = read(prefs);
            items.add(0, new Item(System.currentTimeMillis(), type, title, detail));
            while (items.size() > LIMIT) {
                items.remove(items.size() - 1);
            }
            JSONArray array = new JSONArray();
            for (Item item : items) {
                JSONObject object = new JSONObject();
                try {
                    object.put("t", item.time);
                    object.put("y", item.type);
                    object.put("n", item.title);
                    object.put("d", item.detail);
                    array.put(object);
                } catch (Exception ignored) {
                }
            }
            prefs.edit().putString(KEY, array.toString()).apply();
        }
    }

    public static List<Item> list(Context context) {
        return read(context.getSharedPreferences(FILE, Context.MODE_PRIVATE));
    }

    public static void clear(Context context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(KEY).apply();
    }

    private static List<Item> read(SharedPreferences prefs) {
        List<Item> items = new ArrayList<>();
        String raw = prefs.getString(KEY, null);
        if (raw == null) {
            return items;
        }
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) {
                    continue;
                }
                items.add(new Item(object.optLong("t"), object.optString("y"),
                        object.optString("n"), object.optString("d")));
            }
        } catch (Exception ignored) {
        }
        Collections.sort(items, (a, b) -> Long.compare(b.time, a.time));
        return items;
    }

    public static final class Item {
        public final long time;
        public final String type;
        public final String title;
        public final String detail;

        public Item(long time, String type, String title, String detail) {
            this.time = time;
            this.type = type;
            this.title = title;
            this.detail = detail;
        }
    }
}
