// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
package com.unbolt.hub.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * A module repository index (the Xposed repo format).
 *
 * <p>Contract: {@code {schema, name, modules:[{id,name,summary,releases:[{version,
 * versionCode,downloadUrl,sha256,changelog}]}]}}. A release without a {@code sha256}
 * is kept but cannot be installed (the download path gates on the checksum).
 */
public final class RepoIndex {

    public static final String OFFICIAL = "official";

    public static final class Release {
        public final String version;
        public final int versionCode;
        public final String downloadUrl;
        public final String sha256;
        public final String changelog;

        Release(String version, int versionCode, String downloadUrl, String sha256, String changelog) {
            this.version = version;
            this.versionCode = versionCode;
            this.downloadUrl = downloadUrl;
            this.sha256 = sha256;
            this.changelog = changelog;
        }

        public boolean installable() {
            return downloadUrl != null && !downloadUrl.isEmpty()
                    && sha256 != null && !sha256.trim().isEmpty();
        }
    }

    public static final class Module {
        public final String repo;          // source id, e.g. "official" or the repo URL
        public final String id;
        public final String name;
        public final String summary;
        public final List<Release> releases;

        Module(String repo, String id, String name, String summary, List<Release> releases) {
            this.repo = repo;
            this.id = id;
            this.name = name;
            this.summary = summary;
            this.releases = releases;
        }

        public Release latest() {
            Release best = null;
            for (Release r : releases) {
                if (best == null || r.versionCode > best.versionCode) best = r;
            }
            return best;
        }
    }

    /** @return modules, or an empty list when the document is unusable. */
    public static List<Module> parse(String repoId, String json) {
        List<Module> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONObject root = new JSONObject(json);
            JSONArray modules = root.optJSONArray("modules");
            if (modules == null) return out;
            for (int i = 0; i < modules.length(); i++) {
                JSONObject m = modules.optJSONObject(i);
                if (m == null) continue;
                String id = m.optString("id", null);
                if (id == null || id.isEmpty()) continue;
                List<Release> rel = new ArrayList<>();
                JSONArray arr = m.optJSONArray("releases");
                if (arr != null) {
                    for (int j = 0; j < arr.length(); j++) {
                        JSONObject r = arr.optJSONObject(j);
                        if (r == null) continue;
                        String url = r.optString("downloadUrl", null);
                        if (url == null || url.isEmpty()) continue;
                        rel.add(new Release(r.optString("version", ""),
                                r.optInt("versionCode", 0), url,
                                r.optString("sha256", null),
                                r.optString("changelog", "")));
                    }
                }
                out.add(new Module(repoId, id, m.optString("name", id),
                        m.optString("summary", ""), rel));
            }
        } catch (Throwable ignored) {
            out.clear();
        }
        return out;
    }

    /**
     * Merges repositories: one row per module id, the highest versionCode wins,
     * and the winning row keeps the source repo it came from.
     */
    public static List<Module> merge(List<List<Module>> sources) {
        java.util.LinkedHashMap<String, Module> best = new java.util.LinkedHashMap<>();
        for (List<Module> src : sources) {
            if (src == null) continue;
            for (Module m : src) {
                Module held = best.get(m.id);
                if (held == null) { best.put(m.id, m); continue; }
                int a = held.latest() == null ? -1 : held.latest().versionCode;
                int b = m.latest() == null ? -1 : m.latest().versionCode;
                if (b > a) best.put(m.id, m);
            }
        }
        return new ArrayList<>(best.values());
    }

    private RepoIndex() {
    }
}
