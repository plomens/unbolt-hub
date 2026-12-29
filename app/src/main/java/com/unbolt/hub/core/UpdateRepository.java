// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.content.Context;

import com.unbolt.hub.BuildConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the ecosystem version manifest. The bundled copy keeps Updates useful
 * offline; the remote check is opt-in and fails softly.
 */
public final class UpdateRepository {

    public static final String REMOTE_URL = BuildConfig.SITE_BASE + "/assets/versions.json";
    private static final int MAX_BYTES = 512 * 1024;
    private static final java.util.Set<String> ALLOWED_HOSTS = new java.util.HashSet<>(java.util.Arrays.asList(
            "getyahrootback.com",
            "www.getyahrootback.com",
            "codeberg.org",
            "pub-02cbdca8b1e04b4f8c21121d88953e80.r2.dev"));

    private UpdateRepository() {
    }

    /**
     * Human copy for a failed fetch. The raw exception message ("Failed to
     * connect to …:443", "java.net.SocketTimeoutException") is engine text: the
     * Updates screen shows a sentence instead.
     */
    private static String describe(Throwable error) {
        if (error instanceof java.net.SocketTimeoutException) {
            return "The version list took too long to answer. Try again in a moment.";
        }
        if (error instanceof java.net.UnknownHostException) {
            return "No connection. Check your network and try again.";
        }
        if (error instanceof javax.net.ssl.SSLException) {
            return "The secure connection failed. Check the device date and time, then retry.";
        }
        return "The version list could not be fetched. Check your network and try again.";
    }

    /**
     * The download list to render: the copy synced from the site when there is
     * one, else the bundle. Never touches the network.
     */
    public static List<ToolUpdate> loadLocal(Context context) {
        SiteSync.Snapshot snapshot = SiteSync.load(context);
        if (snapshot.manifest.isEmpty()) {
            return Collections.emptyList();
        }
        return parse(snapshot.manifest, BuildConfig.SITE_BASE);
    }

    /** Blocking network call; callers must run it on a worker thread. */
    public static Result fetchRemote() {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(REMOTE_URL).openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            connection.setRequestProperty("Accept", "application/json");
            connection.setInstanceFollowRedirects(true);
            int code = connection.getResponseCode();
            String cacheControl = connection.getHeaderField("Cache-Control");
            // One line per check: the exact URL, status and cache policy. When a
            // stale list shows up, this says whether the edge or the origin is
            // responsible without another build.
            android.util.Log.i("UpdateRepository",
                    "GET " + REMOTE_URL + " -> " + code
                            + " cache-control=" + cacheControl
                            + " final=" + connection.getURL());
            if (code != HttpURLConnection.HTTP_OK) {
                return Result.error("The version list server returned HTTP " + code,
                        REMOTE_URL, code, cacheControl);
            }
            String json = readAll(connection.getInputStream());
            List<ToolUpdate> tools = parse(json, BuildConfig.SITE_BASE);
            if (tools.isEmpty()) {
                return Result.error("The online version list was empty");
            }
            String updated = "";
            try {
                updated = new JSONObject(json).optString("updated", "");
            } catch (Exception ignored) {
            }
            android.util.Log.i("UpdateRepository",
                    "manifest updated=" + updated + " tools=" + tools.size());
            return Result.success(tools, updated, REMOTE_URL, code, cacheControl);
        } catch (Throwable error) {
            android.util.Log.w("UpdateRepository", "GET " + REMOTE_URL + " failed: " + error);
            return Result.error(describe(error));
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** Ecosystem notice, or null. Blocking network call; use a worker thread. */
    public static Announcement fetchAnnouncement() {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(REMOTE_URL).openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            connection.setRequestProperty("Accept", "application/json");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }
            return Announcement.parse(new JSONObject(readAll(connection.getInputStream())),
                    BuildConfig.SITE_BASE);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    public static List<ToolUpdate> parse(String json, String baseUrl) {
        List<ToolUpdate> result = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(json);
            JSONObject tools = root.optJSONObject("tools");
            if (tools == null) {
                return result;
            }
            Map<String, String> names = new LinkedHashMap<>();
            names.put("unbolt-hub", "Unbolt Hub");
            names.put("rootforge", "RootForge");
            names.put("orbit", "Orbit");
            names.put("polyqon", "PolyQon");
            names.put("polyqon-xposed", "PolyQon Xposed");
            names.put("unbolt-home", "Unbolt Home");
            names.put("unbolt-manager", "Unbolt Manager");
            // Missing from this allowlist until 2026-12-11: Dev and Unpaq were parsed
            // out of the manifest and silently dropped before reaching any screen.
            names.put("unbolt-dev", "Unbolt Dev");
            names.put("unpaq", "Unpaq");
            for (String id : names.keySet()) {
                JSONObject entry = tools.optJSONObject(id);
                if (entry == null) {
                    continue;
                }
                result.add(new ToolUpdate(
                        id,
                        names.get(id),
                        entry.optString("version", ""),
                        entry.optString("notes", ""),
                        resolve(baseUrl, entry.optString("apk", null)),
                        resolve(baseUrl, entry.optString("deb", null)),
                        entry.optString("apkVersion", entry.optString("version", "")),
                        entry.optString("apkSha256", null),
                        entry.optString("debSha256", null),
                        entry.optLong("apkSize", 0L),
                        entry.optLong("debSize", 0L),
                        whatsNew(entry)));
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    /** The manifest's release bullets, one per line, or "". */
    private static String whatsNew(JSONObject entry) {
        JSONArray list = entry.optJSONArray("whatsNew");
        if (list == null || list.length() == 0) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < list.length(); i++) {
            String line = list.optString(i, "").trim();
            if (line.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append("• ").append(line);
        }
        return out.toString();
    }

    private static String resolve(String baseUrl, String path) {
        if (path == null || path.isEmpty() || "null".equals(path)) {
            return null;
        }
        if (path.startsWith("http://") || path.startsWith("https://")) {
            // Never follow a manifest to plain HTTP or an unpinned host.
            try {
                URI uri = URI.create(path);
                String scheme = uri.getScheme();
                String host = uri.getHost();
                if (!"https".equalsIgnoreCase(scheme) || host == null) {
                    return null;
                }
                if (!ALLOWED_HOSTS.contains(host.toLowerCase(java.util.Locale.ROOT))) {
                    return null;
                }
                return path;
            } catch (Throwable invalid) {
                return null;
            }
        }
        if (path.startsWith("/")) {
            return baseUrl + path;
        }
        return baseUrl + "/" + path;
    }

    private static String readAll(InputStream input) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        int total = 0;
        while ((read = input.read(chunk)) != -1) {
            total += read;
            if (total > MAX_BYTES) {
                throw new java.io.IOException("response exceeds " + MAX_BYTES + " bytes");
            }
            buffer.write(chunk, 0, read);
        }
        return buffer.toString(StandardCharsets.UTF_8.name());
    }

    public static final class ToolUpdate {
        public final String id;
        public final String name;
        public final String version;
        public final String notes;
        public final String apkUrl;
        public final String debUrl;
        public final String apkVersion;
        public final String apkSha256;
        public final String debSha256;
        public final long apkSize;
        public final long debSize;
        /** Release bullets from the manifest, or "" when it publishes none. */
        public final String whatsNew;

        public ToolUpdate(String id, String name, String version, String notes,
                          String apkUrl, String debUrl, String apkVersion,
                          String apkSha256, String debSha256) {
            this(id, name, version, notes, apkUrl, debUrl, apkVersion,
                    apkSha256, debSha256, 0L, 0L);
        }

        public ToolUpdate(String id, String name, String version, String notes,
                          String apkUrl, String debUrl, String apkVersion,
                          String apkSha256, String debSha256, long apkSize, long debSize) {
            this(id, name, version, notes, apkUrl, debUrl, apkVersion, apkSha256, debSha256,
                    apkSize, debSize, "");
        }

        public ToolUpdate(String id, String name, String version, String notes,
                          String apkUrl, String debUrl, String apkVersion,
                          String apkSha256, String debSha256, long apkSize, long debSize,
                          String whatsNew) {
            this.whatsNew = whatsNew == null ? "" : whatsNew;
            this.id = id;
            this.name = name;
            this.version = version;
            this.notes = notes;
            this.apkUrl = apkUrl;
            this.debUrl = debUrl;
            this.apkVersion = apkVersion;
            this.apkSha256 = apkSha256;
            this.debSha256 = debSha256;
            this.apkSize = apkSize;
            this.debSize = debSize;
        }
    }

    public static final class Result {
        public final boolean success;
        public final List<ToolUpdate> tools;
        public final String updated;
        public final String error;
        /** Exact URL fetched, and the HTTP status it answered with. */
        public final String url;
        public final int status;
        /** Cache-Control served with the manifest, so a stale cache is visible. */
        public final String cacheControl;

        private Result(boolean success, List<ToolUpdate> tools, String updated, String error,
                       String url, int status, String cacheControl) {
            this.success = success;
            this.tools = tools;
            this.updated = updated;
            this.error = error;
            this.url = url;
            this.status = status;
            this.cacheControl = cacheControl;
        }

        static Result success(List<ToolUpdate> tools, String updated) {
            return success(tools, updated, "", 200, "");
        }

        static Result success(List<ToolUpdate> tools, String updated, String url, int status,
                              String cacheControl) {
            return new Result(true, tools, updated, null, url, status, cacheControl);
        }

        static Result error(String message) {
            return new Result(false, Collections.emptyList(), "", message, REMOTE_URL, 0, "");
        }

        static Result error(String message, String url, int status, String cacheControl) {
            return new Result(false, Collections.emptyList(), "", message, url, status, cacheControl);
        }
    }
}
