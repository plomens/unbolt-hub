// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import org.json.JSONObject;

/**
 * Ecosystem-wide notice published in the version manifest.
 *
 * <p>One object in {@code /assets/versions.json} is rendered by every app, so a
 * release note or a "coming soon" reaches people without shipping a build. The
 * notice is dismissed per id: editing the id publishes it again.
 */
public final class Announcement {

    public final String id;
    public final String title;
    public final String body;
    public final String url;

    public Announcement(String id, String title, String body, String url) {
        this.id = id;
        this.title = title;
        this.body = body;
        this.url = url;
    }

    /** Null when the manifest has no usable announcement. */
    public static Announcement parse(JSONObject root, String baseUrl) {
        JSONObject a = root == null ? null : root.optJSONObject("announcement");
        if (a == null) {
            return null;
        }
        String id = a.optString("id", "").trim();
        String title = a.optString("title", "").trim();
        String body = a.optString("body", "").trim();
        if (id.isEmpty() || title.isEmpty() || body.isEmpty()) {
            return null;
        }
        return new Announcement(id, title, body, resolve(baseUrl, a.optString("url", "")));
    }

    private static String resolve(String baseUrl, String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        if (path.startsWith("/")) {
            return baseUrl + path;
        }
        if (path.startsWith("https://www.getyahrootback.com/")
                || path.startsWith("https://getyahrootback.com/")
                || path.startsWith("https://codeberg.org/")) {
            return path;
        }
        return null;
    }
}
