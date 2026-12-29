// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
package com.unbolt.hub.core;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Fetches a repository index. Off the UI thread; bounded so a bad host cannot
 * hang the app: 15 s connect/read, 2 MB cap, HTTPS only, redirects followed only
 * while they stay on HTTPS.
 */
public final class RepoFetcher {

    public static final int TIMEOUT_MS = 15_000;
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    /** Only the project's own hosts may serve a repository index (initial URL and every redirect). */
    private static final java.util.Set<String> ALLOWED_HOSTS = new java.util.HashSet<>(
            java.util.Arrays.asList("getyahrootback.com", "www.getyahrootback.com"));

    private static boolean allowed(String candidate) {
        if (candidate == null) return false;
        try {
            java.net.URL u = new java.net.URL(candidate);
            String host = u.getHost();
            return "https".equalsIgnoreCase(u.getProtocol()) && host != null
                    && ALLOWED_HOSTS.contains(host.toLowerCase(Locale.US));
        } catch (Throwable t) {
            return false;
        }
    }

    /** @return the body, or null when the URL is refused, unreachable or too large. */
    public static String fetch(String url) {
        if (!allowed(url)) return null;
        HttpURLConnection conn = null;
        try {
            String current = url;
            for (int hop = 0; hop < 3; hop++) {
                conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setConnectTimeout(TIMEOUT_MS);
                conn.setReadTimeout(TIMEOUT_MS);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("User-Agent", "UnboltHub");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String next = conn.getHeaderField("Location");
                    if (!allowed(next)) return null;
                    current = next;
                    conn.disconnect();
                    continue;
                }
                if (code != 200) return null;
                try (InputStream in = conn.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
                    byte[] buf = new byte[8192];
                    int n, total = 0;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > MAX_BYTES) return null;     // refuse an oversized index
                        out.write(buf, 0, n);
                    }
                    return out.toString("UTF-8");
                }
            }
            return null;
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private RepoFetcher() {
    }
}
