// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.util.Log;
import android.webkit.JavascriptInterface;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The pack shelf, as Hub sees it.
 *
 * <h2>Why Hub installs by intent</h2>
 * Hub is the browser, the host app is the installer. Writing a pack into another app's private
 * storage would need root and would be a hole; instead the pack is handed over as an
 * {@code ACTION_VIEW} with a FileProvider URI and the host copies it into its own storage. PolyQon
 * already accepts that, so a community pack installs with no root and no shared directory.
 *
 * <h2>What this deliberately does not do</h2>
 * No filesystem sweep and no storage permission: packs are read from Hub's own {@code files/packs}
 * and its external {@code packs} folder only. No signature verification either — a pack from a file
 * is reported as <em>local</em>, because claiming "verified" without checking a certificate would
 * be a lie.
 */
public class DesignPackStore {
    private static final String TAG = "HubPacks";
    private static final long MAX_BYTES = 16L * 1024 * 1024;
    private static final long MAX_MANIFEST = 64 * 1024;
    private static final String PACK_BASE = "https://www.getyahrootback.com/packs/";
    private static final String CATALOGUE_URL = PACK_BASE + "catalogue.json";

    /** Hosts that can receive a pack today, in the order the shelf shows them. */
    private static final String[][] HOSTS = {
            {"PolyQon", "com.polyqon.app"},
            {"Hub", "com.unbolt.hub"},
            {"Manager", "com.unbolt.manager"},
            {"Home", "com.unbolt.home"},
    };

    private final Context ctx;
    /** keyId → base64 DER public key, shipped in assets/spec/pack-keys.json. */
    private final Map<String, String> trustedKeys;

    public DesignPackStore(Context context) {
        this.ctx = context.getApplicationContext();
        this.trustedKeys = PackSignature.loadTrusted(this.ctx);
    }

    private File[] dirs() {
        File internal = new File(ctx.getFilesDir(), "packs");
        File external = ctx.getExternalFilesDir(null);
        File externalPacks = external == null ? null : new File(external, "packs");
        return externalPacks == null ? new File[]{internal} : new File[]{internal, externalPacks};
    }

    /**
     * Packs on this phone, newest file per id+version, sorted by name.
     *
     * <p>Each row carries the manifest fields plus {@code schemaOk}. A file that is not a pack is
     * still reported — with {@code schemaOk:false} and a reason — so the shelf can explain itself
     * instead of silently hiding something the user just copied in.
     */
    @JavascriptInterface
    public String scan() {
        Map<String, JSONObject> byKey = new LinkedHashMap<>();
        List<JSONObject> broken = new ArrayList<>();

        for (File dir : dirs()) {
            File[] files = dir.listFiles();
            if (files == null) continue;
            Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (File f : files) {
                if (!f.isFile() || !f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".ubpack")) continue;
                JSONObject entry = describe(f);
                if (entry == null) continue;
                if (!entry.optBoolean("schemaOk", false)) {
                    broken.add(entry);
                    continue;
                }
                String key = entry.optString("id") + "@" + entry.optString("version");
                JSONObject existing = byKey.get(key);
                if (existing == null || entry.optLong("modified") > existing.optLong("modified")) {
                    byKey.put(key, entry);
                }
            }
        }

        JSONArray out = new JSONArray();
        List<JSONObject> good = new ArrayList<>(byKey.values());
        good.sort((a, b) -> a.optString("name").compareToIgnoreCase(b.optString("name")));
        for (JSONObject o : good) out.put(o);
        for (JSONObject o : broken) out.put(o); // after the valid ones, clearly marked
        return out.toString();
    }

    /** Hosts that are actually installed, so the shelf never offers a dead button. */
    @JavascriptInterface
    public String hosts() {
        JSONArray out = new JSONArray();
        PackageManager pm = ctx.getPackageManager();
        for (String[] host : HOSTS) {
            boolean installed;
            try {
                pm.getPackageInfo(host[1], 0);
                installed = true;
            } catch (PackageManager.NameNotFoundException e) {
                installed = false;
            }
            try {
                out.put(new JSONObject()
                        .put("label", host[0])
                        .put("pkg", host[1])
                        .put("installed", installed)
                        .put("canReceive", installed && canReceive(host[1])));
            } catch (Exception ignored) {
            }
        }
        return out.toString();
    }

    /**
     * Hand the pack at [path] to [targetPackage].
     *
     * <p>Returns JSON: {@code {ok, message}} — the page shows the message, so a refusal says why
     * rather than doing nothing.
     */
    /** A short haptic tick when the user hands a pack to a host; no-op on devices without one. */
    @JavascriptInterface
    public void haptic() {
        Haptics.success(ctx);
    }

    /**
     * Canonicalize and verify that [path] points at a pack file inside one of the
     * app-managed pack directories. Prevents path traversal / arbitrary file reads.
     */
    private boolean isAllowedPackPath(String path) {
        if (path == null || path.isEmpty()) return false;
        try {
            File f = new File(path).getCanonicalFile();
            File[] allowed = dirs();
            for (File dir : allowed) {
                if (dir == null) continue;
                File canonDir = dir.getCanonicalFile();
                String dirPath = canonDir.getAbsolutePath();
                if (!dirPath.endsWith(File.separator)) dirPath += File.separator;
                if (f.getAbsolutePath().startsWith(dirPath) && f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".ubpack")) {
                    return true;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "path canonicalization failed", e);
        }
        return false;
    }

    /** The pack's own preview image as a data URI, or "" when it has none. */
    @JavascriptInterface
    public String preview(String path) {
        try {
            if (!isAllowedPackPath(path)) return "";
            File f = new File(path);
            if (!f.isFile() || f.length() > MAX_BYTES) return "";
            try (java.util.zip.ZipInputStream zis =
                         new java.util.zip.ZipInputStream(new java.io.FileInputStream(f))) {
                java.util.zip.ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    if (!"preview.png".equals(entry.getName())) continue;
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    long total = 0;
                    while ((n = zis.read(buf)) > 0) {
                        total += n;
                        if (total > 512 * 1024) return "";
                        out.write(buf, 0, n);
                    }
                    return "data:image/png;base64," +
                            android.util.Base64.encodeToString(out.toByteArray(),
                                    android.util.Base64.NO_WRAP);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "preview read failed for " + path, e);
        }
        return "";
    }

    /**
     * The published catalogue. This is metadata only: the phone downloads the pack separately and
     * checks both its hash and its signature before it lands in the shelf.
     */
    @JavascriptInterface
    public String catalogue() {
        try {
            String text = new String(http(CATALOGUE_URL, 512 * 1024), "UTF-8");
            JSONObject doc = new JSONObject(text);
            if (!"ubpack-catalogue/1".equals(doc.optString("schema"))) {
                return result(false, "Catalogue format is not understood.");
            }
            JSONArray packs = doc.optJSONArray("packs");
            if (packs == null) return result(false, "Catalogue has no packs array.");

            JSONArray out = new JSONArray();
            for (int i = 0; i < packs.length(); i++) {
                JSONObject e = packs.getJSONObject(i);
                // Do not trust the website's signature claim; the file is checked again after
                // download, and the badge in the shelf comes from the local verifier.
                JSONObject row = new JSONObject()
                        .put("id", e.optString("id"))
                        .put("name", e.optString("name"))
                        .put("version", e.optString("version"))
                        .put("author", e.optString("author"))
                        .put("file", e.optString("file"))
                        .put("sha256", e.optString("sha256"))
                        .put("bytes", e.optLong("bytes"))
                        .put("url", PACK_BASE + e.optString("file"));
                File local = new File(new File(ctx.getFilesDir(), "packs"),
                        e.optString("id") + "-" + e.optString("version") + ".ubpack");
                row.put("downloaded", local.isFile());
                out.put(row);
            }
            return new JSONObject().put("ok", true).put("packs", out)
                    .put("updated", doc.optString("updated")).toString();
        } catch (Exception e) {
            Log.w(TAG, "catalogue fetch failed", e);
            return result(false, "Could not reach the catalogue: " + e.getClass().getSimpleName());
        }
    }

    /** Download one catalogue entry, verify it, and add it to the local shelf. */
    @JavascriptInterface
    public String download(String entryJson) {
        try {
            JSONObject e = new JSONObject(entryJson);
            String url = e.optString("url");
            String wantHash = e.optString("sha256");
            long wantBytes = e.optLong("bytes");
            if (!url.startsWith(PACK_BASE) || wantHash.length() != 64) {
                return result(false, "Bad catalogue entry.");
            }

            byte[] bytes = http(url, (int) MAX_BYTES);
            if (bytes.length != wantBytes) return result(false, "Size does not match the catalogue.");
            if (!PackSignature.sha256Hex(bytes).equalsIgnoreCase(wantHash)) {
                return result(false, "Hash does not match the catalogue.");
            }

            // Verify the real archive, not the catalogue's claim about it.
            File tmp = new File(ctx.getCacheDir(), "catalogue-" + e.optString("file"));
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                out.write(bytes);
            }
            PackSignature.Result sig = PackSignature.verify(tmp, trustedKeys);
            if (!"valid".equals(sig.status)) {
                tmp.delete();
                return result(false, "Pack is not signed by a trusted key (" + sig.status + ").");
            }

            File dir = new File(ctx.getFilesDir(), "packs");
            if (!dir.isDirectory() && !dir.mkdirs()) return result(false, "Could not prepare storage.");
            File target = new File(dir, e.optString("id") + "-" + e.optString("version") + ".ubpack");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(target)) {
                out.write(bytes);
            }
            tmp.delete();
            return result(true, "Downloaded and verified — it is on the shelf now.");
        } catch (Exception ex) {
            Log.w(TAG, "download failed", ex);
            return result(false, "Download failed: " + ex.getClass().getSimpleName());
        }
    }

    private static byte[] http(String url, int maxBytes) throws java.io.IOException {
        java.net.HttpURLConnection conn =
                (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(12000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("Accept", "application/json,application/zip,*/*");
        try (InputStream in = conn.getInputStream()) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) throw new java.io.IOException("response too large");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    @JavascriptInterface
    public String install(String path, String targetPackage) {
        try {
            if (!isAllowedPackPath(path)) {
                return result(false, "Pack must be in the local shelf.");
            }
            File src = new File(path);
            if (!src.isFile()) return result(false, "That file is gone — refresh the shelf.");
            if (src.length() > MAX_BYTES) return result(false, "Pack is larger than 16 MB.");

            JSONObject meta = describe(src);
            if (meta == null || !meta.optBoolean("schemaOk", false)) {
                return result(false, "Not a valid design pack (schema ubpack/1 required).");
            }
            // Intact-but-unknown still installs (the badge says unverified); a broken signature
            // means the archive was altered after signing, so it must not reach a host.
            if ("invalid".equals(meta.optString("signature"))) {
                return result(false, "Signature check failed — the pack was changed after signing.");
            }
            if (targetPackage == null || targetPackage.isEmpty()) {
                return result(false, "No target selected.");
            }
            if (!isInstalled(targetPackage)) {
                return result(false, "That app is not installed on this phone.");
            }

            File cache = new File(ctx.getCacheDir(), "suite-updates");
            if (!cache.isDirectory() && !cache.mkdirs()) {
                return result(false, "Hub could not prepare the file.");
            }
            File staged = new File(cache, "pack-" + src.getName());
            try (InputStream in = new java.io.FileInputStream(src);
                 FileOutputStream out = new FileOutputStream(staged)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }

            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".suiteupdates", staged);
            Intent intent = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/zip")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_ACTIVITY_NEW_TASK)
                    .setPackage(targetPackage);
            ctx.startActivity(intent);
            return result(true, "Handed to " + labelOf(targetPackage) + " — confirm there.");
        } catch (android.content.ActivityNotFoundException e) {
            return result(false, "That app has no pack handler in this build.");
        } catch (Exception e) {
            Log.w(TAG, "install failed", e);
            return result(false, "Install failed: " + e.getClass().getSimpleName());
        }
    }

    /**
     * Does this host actually declare a pack receiver?
     *
     * <p>Installed is not the same as able: Home has no pack engine yet, and older PolyQon builds
     * predate the importer. Offering a button that can only fail would be worse than saying so, so
     * the shelf asks the package manager before it renders one.
     */
    private boolean canReceive(String pkg) {
        try {
            // setType() clears the data, and a filter that declares scheme + mimeType needs both —
            // setDataAndType keeps the scheme, which is what makes the probe match at all.
            Intent probe = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse("content://com.unbolt.probe/pack.ubpack"),
                            "application/zip")
                    .setPackage(pkg);
            java.util.List<android.content.pm.ResolveInfo> hits =
                    ctx.getPackageManager().queryIntentActivities(probe, 0);
            return hits != null && !hits.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isInstalled(String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private String labelOf(String pkg) {
        for (String[] host : HOSTS) if (host[1].equals(pkg)) return host[0];
        return pkg;
    }

    private String result(boolean ok, String message) {
        try {
            return new JSONObject().put("ok", ok).put("message", message).toString();
        } catch (Exception e) {
            return "{\"ok\":false,\"message\":\"internal error\"}";
        }
    }

    /** Manifest-only description of one file. Never unzips the pack body. */
    private JSONObject describe(File pack) {
        try (ZipInputStream zis = new ZipInputStream(new java.io.FileInputStream(pack))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (!"manifest.json".equals(entry.getName())) {
                    zis.closeEntry();
                    continue;
                }
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                long total = 0;
                while ((n = zis.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_MANIFEST) return brokenEntry(pack, "manifest is too large");
                    out.write(buf, 0, n);
                }
                JSONObject m = new JSONObject(out.toString("UTF-8"));
                boolean ok = "ubpack/1".equals(m.optString("schema"));
                JSONObject row = new JSONObject()
                        .put("path", pack.getAbsolutePath())
                        .put("file", pack.getName())
                        .put("bytes", pack.length())
                        .put("modified", pack.lastModified())
                        .put("schemaOk", ok)
                        .put("id", m.optString("id"))
                        .put("name", m.optString("name", pack.getName()))
                        .put("version", m.optString("version"))
                        .put("author", m.optString("author"))
                        .put("mode", m.optString("mode", "dark"))
                        .put("objects", m.optJSONArray("objects") == null
                                ? 0 : m.optJSONArray("objects").length())
                        .put("hasPreview", "preview.png".equals(m.optString("preview")));
                if (!ok) row.put("error", "unsupported schema " + m.optString("schema"));
                // Signature is checked on every listing, not just at install: the badge has to be
                // true when the user reads it, not when they act on it.
                PackSignature.Result sig = PackSignature.verify(pack, trustedKeys);
                row.put("signature", sig.status)
                        .put("signatureKey", sig.keyId == null ? "" : sig.keyId)
                        .put("signatureDetail", sig.detail);
                return row;
            }
        } catch (Exception e) {
            Log.w(TAG, "manifest read failed for " + pack.getName(), e);
            return brokenEntry(pack, "cannot read the archive");
        }
        return brokenEntry(pack, "no manifest.json inside");
    }

    private JSONObject brokenEntry(File pack, String reason) {
        try {
            return new JSONObject()
                    .put("path", pack.getAbsolutePath())
                    .put("file", pack.getName())
                    .put("bytes", pack.length())
                    .put("modified", pack.lastModified())
                    .put("schemaOk", false)
                    .put("name", pack.getName())
                    .put("error", reason);
        } catch (Exception e) {
            return null;
        }
    }
}
