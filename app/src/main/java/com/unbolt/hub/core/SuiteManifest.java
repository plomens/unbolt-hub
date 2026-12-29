// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
package com.unbolt.hub.core;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns the site's {@code assets/versions.json} into suite update rows.
 *
 * <p>Schema in use (v3): the object carries a {@code tools} map keyed by product
 * id, each entry with a {@code version}. Anything unparsable yields no rows —
 * the Updates screen then shows "unknown" rather than inventing versions.
 */
public final class SuiteManifest {

    /** Product id (site) → Android package, for the apps that have one. */
    private static final Map<String, String> PACKAGES = new LinkedHashMap<>();
    private static final Map<String, String> NAMES = new LinkedHashMap<>();

    static {
        PACKAGES.put("unbolt-hub", "com.unbolt.hub");
        PACKAGES.put("unbolt-manager", "com.unbolt.manager");
        PACKAGES.put("unbolt-home", "com.unbolt.home");
        PACKAGES.put("polyqon-app", "com.polyqon.app");
        PACKAGES.put("polyqon-xposed", "com.polyqon.xposed");

        NAMES.put("unbolt-hub", "Unbolt Hub");
        NAMES.put("unbolt-manager", "Unbolt Manager");
        NAMES.put("unbolt-home", "Unbolt Home");
        NAMES.put("polyqon-app", "PolyQon");
        NAMES.put("polyqon-xposed", "PolyQon module");
    }

    /**
     * @param json      the manifest body
     * @param installed package → installed versionName (absent = not installed)
     * @return one row per known product, in the manifest's order; empty when the
     *         body is unusable
     */
    public static List<SuiteUpdate> parse(String json, Map<String, String> installed) {
        List<SuiteUpdate> rows = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return rows;
        try {
            JSONObject root = new JSONObject(json);
            JSONObject tools = root.optJSONObject("tools");
            if (tools == null && root.optJSONObject("apps") != null) {
                tools = root.optJSONObject("apps");          // older schema
            }
            if (tools == null) return rows;
            // Android's org.json has keys(), not keySet() (android.jar, measured).
            for (java.util.Iterator<String> it = tools.keys(); it.hasNext(); ) {
                String id = it.next();
                String pkg = PACKAGES.get(id);
                if (pkg == null) continue;                   // desktop-only product
                JSONObject entry = tools.optJSONObject(id);
                String latest = entry == null ? null : entry.optString("version", null);
                rows.add(new SuiteUpdate(id, NAMES.get(id), pkg,
                        installed == null ? null : installed.get(pkg), latest));
            }
        } catch (Throwable ignored) {
            rows.clear();
        }
        return rows;
    }

    private SuiteManifest() {
    }
}
