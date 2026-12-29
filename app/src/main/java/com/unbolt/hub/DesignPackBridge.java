// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

import android.content.Context;
import android.util.Log;
import android.webkit.JavascriptInterface;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Unbolt Design Pack reader for Hub's WebView.
 *
 * <p>Hub renders the suite site, which is styled entirely from CSS custom properties. A pack
 * therefore only has to hand the page a token table: {@code hub-design.js} writes the variables,
 * the stylesheet does the rest. Nothing from the archive is ever executed — the four allowed
 * entry classes are unzipped into JSON and that JSON is the whole contract.
 *
 * <p>The pack lives in {@code <filesDir>/design/active.ubpack}; developer mode is the
 * {@code design/devmode.on} flag, same convention as PolyQon, so one switch per app and no
 * cross-app write surface.
 */
public class DesignPackBridge {
    private static final String TAG = "HubDesign";
    private static final long MAX_PACK_BYTES = 16L * 1024 * 1024;
    /** Spec: 8 MiB per entry, 12 MiB of assets. All of it lands in memory for the WebView. */
    private static final long MAX_ENTRY_BYTES = 8L * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 12L * 1024 * 1024;

    private final Context ctx;

    public DesignPackBridge(Context context) {
        this.ctx = context.getApplicationContext();
    }

    private File dir() {
        File d = new File(ctx.getFilesDir(), "design");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private File packFile() {
        return new File(dir(), "active.ubpack");
    }

    private File flagFile() {
        return new File(dir(), "devmode.on");
    }

    @JavascriptInterface
    public boolean devMode() {
        return flagFile().isFile();
    }

    @JavascriptInterface
    public boolean setDevMode(boolean on) {
        try {
            if (on) new FileOutputStream(flagFile()).close();
            else flagFile().delete();
            return devMode();
        } catch (Exception e) {
            Log.w(TAG, "devMode write failed", e);
            return devMode();
        }
    }

    @JavascriptInterface
    public boolean clearPack() {
        boolean removed = packFile().delete();
        return removed || !packFile().isFile();
    }

    /** Installed pack as JSON, or "" when there is none or it cannot be read. */
    @JavascriptInterface
    public String activePack() {
        File f = packFile();
        if (!f.isFile() || f.length() > MAX_PACK_BYTES) return "";
        JSONObject manifest = null;
        JSONObject tokens = null;
        JSONObject objects = new JSONObject();
        long totalBytes = 0;
        try (ZipInputStream zis = new ZipInputStream(new java.io.FileInputStream(f))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name == null || name.startsWith("/") || name.contains("..")) {
                    Log.w(TAG, "unsafe entry: " + name);
                    return "";
                }
                totalBytes += Math.max(0, entry.getSize());
                if (totalBytes > MAX_TOTAL_BYTES) {
                    Log.w(TAG, "pack expands beyond " + MAX_TOTAL_BYTES + " bytes");
                    return "";
                }
                if ("manifest.json".equals(name)) {
                    manifest = new JSONObject(readAll(zis));
                } else if ("tokens.json".equals(name)) {
                    tokens = new JSONObject(readAll(zis));
                } else if (name.startsWith("objects/") && name.endsWith(".json")) {
                    JSONObject obj = new JSONObject(readAll(zis));
                    String id = obj.optString("object", "");
                    if (!id.isEmpty()) {
                        objects.put(id, obj.optJSONObject("props") == null
                                ? new JSONObject() : obj.optJSONObject("props"));
                    }
                }
                zis.closeEntry();
            }
        } catch (Exception e) {
            Log.w(TAG, "pack read failed", e);
            return "";
        }
        if (manifest == null || !"ubpack/1".equals(manifest.optString("schema"))) return "";
        try {
            JSONObject out = new JSONObject();
            out.put("schema", manifest.optString("schema"));
            out.put("id", manifest.optString("id"));
            out.put("name", manifest.optString("name"));
            out.put("version", manifest.optString("version"));
            out.put("mode", manifest.optString("mode", "dark"));
            out.put("tokens", tokens == null ? new JSONObject() : tokens);
            out.put("objects", objects);
            return out.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        long total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > MAX_ENTRY_BYTES) throw new IllegalStateException("entry too large");
            out.write(buf, 0, n);
        }
        return out.toString("UTF-8");
    }
}
