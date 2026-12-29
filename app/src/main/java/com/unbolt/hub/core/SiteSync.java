package com.unbolt.hub.core;

import android.content.Context;
import android.util.Log;

import com.unbolt.hub.BuildConfig;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Keeps the app's download data current from the site.
 *
 * <p>The site publishes what the Updates and Tools screens need: a change stamp
 * ({@code /site-version.txt}) and the download manifest
 * ({@code assets/versions.json} — versions, sizes, SHA-256s and file names). A
 * sync fetches both, and when the stamp differs from the one stored on this phone
 * it writes the new manifest to {@code getFilesDir()} with a temp file and a
 * rename. The bundled assets are only ever read: offline, or after a failed
 * fetch, the app keeps rendering the last good copy (then the bundle), and only
 * the source line changes.
 */
public final class SiteSync {

    private static final String TAG = "SiteSync";

    /** Site endpoints. HTTPS and these two hosts only. */
    public static final String STAMP_URL = BuildConfig.SITE_BASE + "/site-version.txt";
    public static final String VERSIONS_URL = BuildConfig.SITE_BASE + "/assets/versions.json";

    private static final Set<String> ALLOWED_HOSTS = new HashSet<>(Arrays.asList(
            "getyahrootback.com",
            "www.getyahrootback.com"));

    /** Bundled at build time by tools/sync-site.sh. */
    private static final String BUNDLED_MANIFEST = "versions.json";
    private static final String BUNDLED_STAMP = "site-version.txt";
    /** The synced copy in app storage. */
    private static final String STORED_MANIFEST = "versions.live.json";
    private static final String STORED_STAMP = "site-stamp.live.txt";

    /** True once this process has fetched the site successfully. */
    private static volatile boolean sSyncedThisProcess;

    private SiteSync() {
    }

    /** Whether the running app has reached the site at least once. */
    public static boolean syncedThisProcess() {
        return sSyncedThisProcess;
    }

    /** Epoch millis of the last successful fetch, or 0 when none has happened. */
    private static volatile long sLastSyncAt;

    /** When the manifest was last pulled from the site (0 = never this process). */
    public static long lastSyncAt() {
        return sLastSyncAt;
    }

    /** One worker for background syncs, so two surfaces never fetch at once. */
    private static final java.util.concurrent.ExecutorService WORKER =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "site-sync");
                thread.setDaemon(true);
                return thread;
            });

    /** The thread every {@code done} callback is delivered on. */
    private static final android.os.Handler MAIN =
            new android.os.Handler(android.os.Looper.getMainLooper());

    /** {@link #sync} off the main thread; {@code done} runs on the main thread when it ends. */
    public static void syncInBackground(Context context, Runnable done) {
        Context app = context.getApplicationContext();
        WORKER.execute(() -> {
            try {
                sync(app);
            } finally {
                if (done != null) {
                    // Callbacks touch views (a list reload), and a view may only
                    // be touched from the thread that built it - 2026-12-22 the
                    // worker crashed the app with CalledFromWrongThreadException.
                    MAIN.post(done);
                }
            }
        });
    }

    /** One read of the download data, plus where it came from. */
    public static final class Snapshot {
        /** The manifest body; "" when nothing readable exists. */
        public final String manifest;
        /** True when {@link #manifest} is the synced copy rather than the bundle. */
        public final boolean fromSite;
        /** Change stamp of {@link #manifest} ("" when it is the bundle). */
        public final String stamp;
        /** True when this call wrote a newer copy to app storage. */
        public final boolean updated;
        /** Human reason for a failed fetch, or null. */
        public final String error;

        Snapshot(String manifest, boolean fromSite, String stamp, boolean updated, String error) {
            this.manifest = manifest == null ? "" : manifest;
            this.fromSite = fromSite;
            this.stamp = stamp == null ? "" : stamp;
            this.updated = updated;
            this.error = error;
        }

        /** Short stamp for the source line, or "" when there is none. */
        public String shortStamp() {
            return shorten(stamp);
        }
    }

    /** "files=736 hash=b71db831…" → "b71db8318b71", "derived=sha256:…" → "sha256…". */
    private static String shorten(String stamp) {
        String hash = stamp == null ? "" : stamp;
        int at = hash.indexOf("hash=");
        if (at >= 0) {
            hash = hash.substring(at + 5).trim();
        } else {
            at = hash.indexOf('=');
            if (at >= 0) {
                hash = hash.substring(at + 1).trim();
            }
        }
        if (hash.startsWith("sha256:")) {
            hash = hash.substring(7);
        }
        if (hash.length() > 12) {
            return hash.substring(0, 12) + "…";
        }
        return hash;
    }

    // Parsed manifest shared by every row that asks: ToolRegistry.published()
    // runs on each RecyclerView bind, and this used to re-read and re-merge the
    // manifest from disk every time. Keyed by the file's stamp, so a sync shows up.
    private static Snapshot sCached;
    private static String sCachedKey;

    /** Reads the current copy. Cheap and local: never touches the network. */
    public static Snapshot load(Context context) {
        Context app = context.getApplicationContext();
        java.io.File file = manifestFile(app);
        String key = file.getAbsolutePath() + ":" + file.lastModified() + ":" + file.length();
        synchronized (SiteSync.class) {
            if (sCached != null && key.equals(sCachedKey)) return sCached;
        }
        Snapshot snapshot = loadUncached(app);
        synchronized (SiteSync.class) { sCached = snapshot; sCachedKey = key; }
        return snapshot;
    }

    private static Snapshot loadUncached(Context app) {
        String stored = readText(manifestFile(app));
        String bundled = readBundled(app);
        boolean fromSite = usable(stored);
        String body = merge(fromSite ? stored : bundled, bundled);
        if (usable(body)) {
            return new Snapshot(body, fromSite, fromSite ? storedStamp(app) : bundledStamp(app),
                    false, null);
        }
        return new Snapshot("", false, bundledStamp(app), false,
                "The bundled download list could not be read.");
    }

    /**
     * The site's manifest with any entry the build-time copy has newer. The
     * deployed site can be a release behind this build (it is updated when the
     * owner deploys), and the app must never offer an older build as the latest.
     */
    static String merge(String live, String bundled) {
        if (!usable(live) || !usable(bundled)) {
            return usable(live) ? live : bundled;
        }
        try {
            org.json.JSONObject liveRoot = new org.json.JSONObject(live);
            org.json.JSONObject bundledRoot = new org.json.JSONObject(bundled);
            org.json.JSONObject liveTools = liveRoot.optJSONObject("tools");
            org.json.JSONObject bundledTools = bundledRoot.optJSONObject("tools");
            if (liveTools == null || bundledTools == null) {
                return live;
            }
            java.util.Iterator<String> ids = bundledTools.keys();
            while (ids.hasNext()) {
                String id = ids.next();
                org.json.JSONObject built = bundledTools.optJSONObject(id);
                if (built == null) {
                    continue;
                }
                org.json.JSONObject published = liveTools.optJSONObject(id);
                if (published == null) {
                    liveTools.put(id, built);
                    continue;
                }
                if (Version.compare(built.optString("version", ""),
                        published.optString("version", "")) > 0) {
                    liveTools.put(id, built);
                }
            }
            return liveRoot.toString();
        } catch (Throwable broken) {
            return live;
        }
    }

    /**
     * Fetches the site and stores the manifest when it changed. Blocking: call
     * from a worker thread. Returns the copy to render, which is the previous one
     * when anything fails.
     */
    public static Snapshot sync(Context context) {
        Context app = context.getApplicationContext();
        String previous = storedStamp(app);
        String stored = readText(manifestFile(app));

        String manifest = fetch(VERSIONS_URL);
        if (!usable(manifest)) {
            if (usable(stored)) {
                return new Snapshot(merge(stored, readBundled(app)), true, previous, false,
                        "The site could not be reached.");
            }
            return new Snapshot(readBundled(app), false, bundledStamp(app), false,
                    "The site could not be reached.");
        }

        String published = stamp(fetch(STAMP_URL));
        String stamp = published != null ? published : derivedStamp(manifest);
        sSyncedThisProcess = true;
        sLastSyncAt = System.currentTimeMillis();
        String merged = merge(manifest, readBundled(app));
        if (usable(stored) && stamp.equals(previous)) {
            Log.i(TAG, "site unchanged at " + shorten(stamp));
            return new Snapshot(merged, true, stamp, false, null);
        }

        boolean saved = writeAtomic(manifestFile(app), manifest)
                & writeAtomic(stampFile(app), stamp);
        if (!saved) {
            Log.w(TAG, "the synced download list could not be written");
        }
        Log.i(TAG, "site synced at " + shorten(stamp) + " (" + manifest.length() + " bytes)");
        return new Snapshot(merged, true, stamp, saved, null);
    }

    // ---------------------------------------------------------------- fetching

    /** Pinned to the site's hosts, HTTPS only. Returns the body or null. */
    private static String fetch(String url) {
        if (!allowed(url)) {
            Log.w(TAG, "refused a non-site URL");
            return null;
        }
        // RepoFetcher already bounds the request: HTTPS only, 15 s, 2 MB.
        return RepoFetcher.fetch(url);
    }

    private static boolean allowed(String url) {
        try {
            URI uri = URI.create(url);
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            String host = uri.getHost();
            return host != null && ALLOWED_HOSTS.contains(host.toLowerCase(Locale.ROOT));
        } catch (Throwable invalid) {
            return false;
        }
    }

    private static boolean usable(String body) {
        return body != null && body.trim().length() > 2 && body.indexOf('{') >= 0;
    }

    /** "files=736 hash=b71db831…" when the body is a stamp, else null. */
    private static String stamp(String body) {
        if (body == null) {
            return null;
        }
        String text = body.trim();
        if (text.length() > 160 || text.startsWith("<") || text.indexOf("hash=") < 0) {
            return null;
        }
        return text;
    }

    /** The site currently answers 404 for the stamp; the manifest still identifies a change. */
    private static String derivedStamp(String manifest) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(manifest.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder("derived=sha256:");
            for (byte b : hash) {
                out.append(String.format(Locale.US, "%02x", b));
            }
            return out.toString();
        } catch (Throwable unsupported) {
            return "derived=bytes:" + manifest.length();
        }
    }

    // ---------------------------------------------------------------- storage

    private static File manifestFile(Context context) {
        return new File(context.getFilesDir(), STORED_MANIFEST);
    }

    private static File stampFile(Context context) {
        return new File(context.getFilesDir(), STORED_STAMP);
    }

    private static String storedStamp(Context context) {
        String text = readText(stampFile(context));
        if (text == null) {
            return "";
        }
        text = text.trim();
        return text.length() > 200 ? "" : text;
    }

    private static String bundledStamp(Context context) {
        try (InputStream in = context.getAssets().open(BUNDLED_STAMP)) {
            String text = readAll(in).trim();
            return text.length() > 200 ? "" : text;
        } catch (Throwable missing) {
            return "";
        }
    }

    private static String readBundled(Context context) {
        try (InputStream in = context.getAssets().open(BUNDLED_MANIFEST)) {
            return readAll(in);
        } catch (Throwable broken) {
            return "";
        }
    }

    private static String readText(File file) {
        if (file == null || !file.isFile()) {
            return "";
        }
        try (InputStream in = new FileInputStream(file)) {
            return readAll(in);
        } catch (Throwable broken) {
            return "";
        }
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) > 0) {
            out.write(buffer, 0, read);
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }

    /** Temp file in the same directory, then a rename: never a half-written copy. */
    private static boolean writeAtomic(File target, String body) {
        File temp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        } catch (Throwable broken) {
            temp.delete();
            return false;
        }
        if (temp.renameTo(target)) {
            return true;
        }
        target.delete();
        if (temp.renameTo(target)) {
            return true;
        }
        temp.delete();
        return false;
    }
}
