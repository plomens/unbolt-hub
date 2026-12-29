package com.unbolt.hub.core;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import com.unbolt.hub.BuildConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Downloads, verifies and installs one published APK.
 *
 * <p>The order is the point: the bytes are checked against the manifest's SHA-256
 * and size, the archive's package and signing certificate are compared with the
 * app already on this phone, and only then is the file offered to the installer —
 * silently through {@code su} when a root shell answers, otherwise through the
 * system package installer. Nothing here runs on the main thread.
 */
public final class SuiteUpdater {

    /**
     * SHA-256 of the signing certificate for each first-party package. Fresh
     * installs are checked against this; updates also compare with the installed
     * signer. Source of truth: unbolt-dev/spec/apk-signers.json.
     */
    private static final java.util.Map<String, String> PINNED_SIGNERS =
            new java.util.HashMap<String, String>();
    static {
        final String family = "a8b70790893db34e0088d623d533ee97cda141733c5323d22bb5f2908359ce88";
        PINNED_SIGNERS.put("com.unbolt.hub", family);
        PINNED_SIGNERS.put("com.unbolt.home", family);
        PINNED_SIGNERS.put("com.unbolt.manager", family);
        PINNED_SIGNERS.put("com.polyqon.app", family);
        PINNED_SIGNERS.put("com.polyqon.xposed", family);
        PINNED_SIGNERS.put("com.unbolt.dev", family);
        PINNED_SIGNERS.put("com.unbolt.unpaq", family);
        PINNED_SIGNERS.put("com.unbolt.stemcell", family);
    }

    /** Where verified downloads live; the FileProvider serves this directory. */
    public static final String DIR = ApkInstaller.DIR;

    private static final int CONNECT_MS = 15_000;
    private static final int READ_MS = 60_000;
    private static final long INSTALL_TIMEOUT_MS = 120_000L;
    private static final long VERIFY_WAIT_MS = 20_000L;

    public enum State {
        /** Installed and the package manager now reports the new version. */
        UPDATED,
        /** The published build is not newer than what this phone runs. */
        ALREADY_CURRENT,
        /** Handed to the system installer; the user has to confirm. */
        NEEDS_CONFIRMATION,
        /** Nothing was installed; {@link Outcome#message} says why. */
        FAILED
    }

    public static final class Outcome {
        public final State state;
        public final String message;
        public final String installedVersion;

        Outcome(State state, String message, String installedVersion) {
            this.state = state;
            this.message = message;
            this.installedVersion = installedVersion;
        }
    }

    /** Progress lines for one row; called on the worker thread. */
    public interface Listener {
        void onStage(String message);
    }

    /** Blocking: download → verify → check archive → install → re-query. */
    public static Outcome update(Context context, UpdateRepository.ToolUpdate target,
                                 String installedVersion, Listener listener) {
        // Play build: Play forbids downloading executable code outside its
        // own update flow and installing packages without a system-confirmed
        // install, so neither the root shell install nor the APK download exists
        // here. Unreachable UI in this variant still lands on this one guard.
        if (BuildConfig.PLAY_BUILD) {
            return new Outcome(State.FAILED,
                    "This build updates through Google Play.", installedVersion);
        }
        if (target == null) {
            return new Outcome(State.FAILED, "No published build for that app.", installedVersion);
        }
        if (target.apkUrl == null || target.apkUrl.isEmpty()) {
            return new Outcome(State.FAILED, "The manifest has no APK for " + target.name + ".",
                    installedVersion);
        }
        if (target.apkSha256 == null || target.apkSha256.length() != 64) {
            return new Outcome(State.FAILED,
                    "The manifest publishes no SHA-256 for " + target.name + ", so the download "
                            + "could not be verified. Nothing was installed.", installedVersion);
        }
        String manifestVersion = target.apkVersion == null || target.apkVersion.isEmpty()
                ? target.version : target.apkVersion;
        if (installedVersion != null && Version.compare(manifestVersion, installedVersion) <= 0) {
            return new Outcome(State.ALREADY_CURRENT,
                    target.name + " is already " + installedVersion + ".", installedVersion);
        }

        File apk = new File(cacheDir(context), fileName(target));
        try {
            notice(listener, "Downloading " + (target.apkSize > 0
                    ? humanSize(target.apkSize) : "APK") + "…");
            String failure = download(target, apk);
            if (failure != null) {
                apk.delete();
                return new Outcome(State.FAILED, failure, installedVersion);
            }

            notice(listener, "Checking SHA-256…");
            DownloadVerifier.Result verified = DownloadVerifier.verify(apk, target.apkSha256);
            if (verified != DownloadVerifier.Result.OK) {
                apk.delete();
                if (verified == DownloadVerifier.Result.MISMATCH) {
                    return new Outcome(State.FAILED,
                            "The downloaded file does not match the SHA-256 the manifest publishes. "
                                    + "It was deleted and nothing was installed.", installedVersion);
                }
                return new Outcome(State.FAILED,
                        "The download could not be verified against the manifest. "
                                + "It was deleted and nothing was installed.", installedVersion);
            }
            if (target.apkSize > 0 && apk.length() != target.apkSize) {
                long actual = apk.length();
                apk.delete();
                return new Outcome(State.FAILED,
                        "The download was " + actual + " bytes, the manifest says " + target.apkSize
                                + ". It was deleted and nothing was installed.", installedVersion);
            }

            notice(listener, "Checking the package and signer…");
            String mismatch = checkArchive(context, apk, target);
            if (mismatch != null) {
                apk.delete();
                return new Outcome(State.FAILED, mismatch, installedVersion);
            }

            String packageName = packageFor(target);
            saveRollback(context, packageName);
            if (RootShell.available()) {
                notice(listener, "Installing silently…");
                RootShell.Result result = RootShell.install(apk.getAbsolutePath());
                if (!result.ok()) {
                    // The rooted path reported failure: never pretend it worked,
                    // and never silently drop back to a second install attempt.
                    return new Outcome(State.FAILED,
                            "The rooted install failed: " + result.summary(), installedVersion);
                }
                String now = installedVersionOf(context, packageName);
                if (now == null || Version.compare(now, manifestVersion) < 0) {
                    return new Outcome(State.FAILED,
                            "The install command succeeded but this phone still reports "
                                    + (now == null ? "no version" : now) + ".", now);
                }
                apk.delete();
                return new Outcome(State.UPDATED,
                        target.name + " is now " + now + ".", now);
            }

            notice(listener, "Opening the system installer…");
            if (!ApkInstaller.install(context, apk)) {
                return new Outcome(State.FAILED,
                        "Android refused to open the installer for this file.", installedVersion);
            }
            return new Outcome(State.NEEDS_CONFIRMATION,
                    "Confirm the install in the Android dialog that just opened — the row "
                            + "checks the version again when you come back.", installedVersion);
        } catch (Throwable error) {
            apk.delete();
            return new Outcome(State.FAILED, "The update stopped: " + error.getClass().getSimpleName(),
                    installedVersion);
        }
    }

    /**
     * Waits for the package manager to report {@code expected} after an install
     * the user confirmed outside the app. Returns the version it now reports.
     */
    public static String awaitInstalledVersion(Context context, String packageName,
                                               String expected, long budgetMs) {
        long deadline = System.currentTimeMillis() + budgetMs;
        String last = installedVersionOf(context, packageName);
        while (System.currentTimeMillis() < deadline) {
            if (last != null && Version.compare(last, expected) >= 0) {
                return last;
            }
            try {
                Thread.sleep(500L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
            last = installedVersionOf(context, packageName);
        }
        return last;
    }

    public static String packageFor(UpdateRepository.ToolUpdate target) {
        switch (target.id) {
            case "unbolt-hub": return "com.unbolt.hub";
            case "unbolt-manager": return "com.unbolt.manager";
            case "unbolt-home": return "com.unbolt.home";
            case "polyqon": return "com.polyqon.app";
            case "polyqon-xposed": return "com.polyqon.xposed";
            // Missing until 2026-12-11: a Dev or Unpaq update was parsed from the
            // manifest and then dropped, because the package lookup returned null.
            case "unbolt-dev": return "com.unbolt.dev";
            case "unpaq": return "com.unbolt.unpaq";
            default: return null;
        }
    }

    public static String installedVersionOf(Context context, String packageName) {
        if (packageName == null) {
            return null;
        }
        try {
            return context.getPackageManager().getPackageInfo(packageName, 0).versionName;
        } catch (Throwable missing) {
            return null;
        }
    }

    // ------------------------------------------------------------- download

    private static String download(UpdateRepository.ToolUpdate target, File out) {
        HttpURLConnection connection = null;
        try {
            File dir = out.getParentFile();
            if (dir != null && !dir.exists() && !dir.mkdirs()) {
                return "No cache directory for the download.";
            }
            connection = (HttpURLConnection) new URL(target.apkUrl).openConnection();
            connection.setConnectTimeout(CONNECT_MS);
            connection.setReadTimeout(READ_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Accept", "application/vnd.android.package-archive");
            connection.setRequestProperty("User-Agent", "UnboltHub");
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                return "The download server answered HTTP " + code + ".";
            }
            long declared = connection.getContentLengthLong();
            long limit = target.apkSize > 0 ? target.apkSize : declared;
            try (InputStream in = connection.getInputStream();
                 FileOutputStream file = new FileOutputStream(out)) {
                byte[] buffer = new byte[64 * 1024];
                long done = 0;
                int read;
                while ((read = in.read(buffer)) > 0) {
                    file.write(buffer, 0, read);
                    done += read;
                    if (limit > 0 && done > limit) {
                        return "The download was larger than the published file.";
                    }
                }
            }
            return null;
        } catch (Throwable error) {
            return "The download failed. Check your network and try again.";
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static File cacheDir(Context context) {
        File dir = new File(context.getCacheDir(), DIR);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    private static String fileName(UpdateRepository.ToolUpdate target) {
        String url = target.apkUrl;
        int slash = url.lastIndexOf('/');
        String name = slash >= 0 ? url.substring(slash + 1) : url;
        name = name.replaceAll("[^A-Za-z0-9._-]", "_");
        return name.isEmpty() ? target.id + ".apk" : name;
    }

    // ------------------------------------------------------------- rollback

    /** Keep the currently installed APK so a bad update can be reverted. */
    public static void saveRollback(Context context, String packageName) {
        if (context == null || packageName == null || packageName.isEmpty()) return;
        try {
            java.io.File dir = new java.io.File(context.getExternalFilesDir(null), "rollback");
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            Process p = new ProcessBuilder("sh", "-c", "pm path " + packageName.replaceAll("[^A-Za-z0-9._-]",""))
                    .redirectErrorStream(true).start();
            java.io.InputStream _is = p.getInputStream();
            java.io.ByteArrayOutputStream _bos = new java.io.ByteArrayOutputStream();
            byte[] _buf = new byte[4096]; int _n;
            while ((_n = _is.read(_buf)) > 0) _bos.write(_buf, 0, _n);
            String out = new String(_bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            p.waitFor();
            String line = "";
            for (String l : out.split("\n")) if (l.startsWith("package:")) { line = l; break; }
            if (line.isEmpty()) return;
            java.io.File src = new java.io.File(line.substring("package:".length()).trim());
            if (!src.isFile()) return;
            java.io.File dst = new java.io.File(dir, packageName + ".apk");
            try (java.io.InputStream in = new java.io.FileInputStream(src);
                 java.io.OutputStream o = new java.io.FileOutputStream(dst)) {
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            }
        } catch (Throwable ignored) {
        }
    }

    /** Install a saved rollback APK (rooted silent path when available). */
    public static boolean installRollback(Context context, java.io.File apk) {
        if (BuildConfig.PLAY_BUILD) {
            return false;   // no package installs in the Play build
        }
        if (context == null || apk == null || !apk.isFile()) return false;
        if (RootShell.available()) return RootShell.install(apk.getAbsolutePath()).ok();
        return ApkInstaller.install(context, apk);
    }

    /** Saved rollback APK for a package, or null when none was captured. */
    public static java.io.File rollbackFile(Context context, String packageName) {
        if (context == null || packageName == null) return null;
        java.io.File f = new java.io.File(new java.io.File(context.getExternalFilesDir(null), "rollback"),
                packageName + ".apk");
        return f.isFile() ? f : null;
    }

    // ------------------------------------------------------------- archive

    /** Package name and signer must match what is on the phone; null when they do. */
    private static String checkArchive(Context context, File apk, UpdateRepository.ToolUpdate target) {
        String wanted = packageFor(target);
        if (wanted == null) {
            return null;                       // desktop-only product: nothing to install
        }
        PackageManager pm = context.getPackageManager();
        PackageInfo archive;
        try {
            archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), packageFlags());
        } catch (Throwable unreadable) {
            return "The downloaded file is not a readable APK; nothing was installed.";
        }
        if (archive == null) {
            return "The downloaded file is not an APK; nothing was installed.";
        }
        if (!wanted.equals(archive.packageName)) {
            return "The download is " + archive.packageName + ", not " + wanted
                    + ". It was deleted and nothing was installed.";
        }
        String advertised = target.apkVersion == null || target.apkVersion.isEmpty()
                ? target.version : target.apkVersion;
        if (advertised != null && !advertised.isEmpty()
                && Version.compare(archive.versionName == null ? "" : archive.versionName,
                        advertised) != 0) {
            return "The download is version " + archive.versionName + " but the manifest publishes "
                    + advertised + ". It was deleted and nothing was installed.";
        }
        PackageInfo installed;
        try {
            installed = pm.getPackageInfo(wanted, packageFlags());
        } catch (Throwable notInstalled) {
            // Fresh install: compare against the pinned suite signer, never "assume".
            String pinned = PINNED_SIGNERS.get(wanted);
            if (pinned == null) {
                return "No pinned signer is known for " + wanted
                        + ", so the download cannot be verified. Nothing was installed.";
            }
            String freshSigner = signer(archive);
            if (freshSigner == null || !pinned.equals(freshSigner)) {
                return "The download is not signed with the suite key for " + wanted
                        + ". It was deleted and nothing was installed.";
            }
            return null;
        }
        String archiveSigner = signer(archive);
        String installedSigner = signer(installed);
        if (archiveSigner == null || installedSigner == null) {
            return "The signing certificate could not be read for the download or the installed app "
                    + "so the update cannot be verified. It was deleted and nothing was installed.";
        }
        if (!archiveSigner.equals(installedSigner)) {
            return "The download is signed by a different key than the installed app. "
                    + "It was deleted and nothing was installed.";
        }
        return null;
    }

    private static int packageFlags() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
    }

    private static String signer(PackageInfo info) {
        try {
            Signature[] signatures = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                if (info.signingInfo != null) {
                    signatures = info.signingInfo.getApkContentsSigners();
                    if (signatures == null || signatures.length == 0) {
                        signatures = info.signingInfo.getSigningCertificateHistory();
                    }
                }
            }
            if ((signatures == null || signatures.length == 0) && info.signatures != null) {
                signatures = info.signatures;
            }
            if (signatures == null || signatures.length == 0) {
                return null;
            }
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(signatures[0].toByteArray());
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format(Locale.US, "%02x", b));
            }
            return hex.toString();
        } catch (Throwable broken) {
            return null;
        }
    }

    private static void notice(Listener listener, String message) {
        if (listener != null) {
            listener.onStage(message);
        }
    }

    public static String humanSize(long bytes) {
        if (bytes <= 0) {
            return "file";
        }
        if (bytes >= 1048576L) {
            return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
        }
        return Math.max(1L, Math.round(bytes / 1024.0)) + " KB";
    }

    private SuiteUpdater() {
    }

    /** {@code su -c} with a hard timeout, so a missing or denied root never hangs the app. */
    static final class RootShell {

        static final class Result {
            final boolean ran;
            final int exit;
            final String output;

            Result(boolean ran, int exit, String output) {
                this.ran = ran;
                this.exit = exit;
                this.output = output == null ? "" : output;
            }

            boolean ok() {
                return ran && exit == 0 && output.toLowerCase(Locale.ROOT).contains("success");
            }

            String summary() {
                String text = output.trim().replace('\n', ' ');
                if (text.length() > 160) {
                    text = text.substring(0, 157) + "…";
                }
                return ran ? (text.isEmpty() ? "exit " + exit : text) : "no root shell";
            }
        }

        /** One short probe: does a root shell answer at all? */
        static boolean available() {
            Result probe = run("id", 6_000L);
            return probe.ran && probe.exit == 0 && probe.output.contains("uid=0");
        }

        static Result install(String path) {
            String quoted = "'" + path.replace("'", "'\\''") + "'";
            return run("pm install -r " + quoted, INSTALL_TIMEOUT_MS);
        }

        /** Runs {@code su -c <command>}; never waits longer than {@code timeoutMs}. */
        static Result run(String command, long timeoutMs) {
            Process process = null;
            try {
                process = new ProcessBuilder("su", "-c", command)
                        .redirectErrorStream(true)
                        .start();
                StringBuilder out = new StringBuilder();
                final Process child = process;
                Thread reader = new Thread(() -> {
                    try (InputStream in = child.getInputStream()) {
                        byte[] buffer = new byte[4096];
                        int read;
                        while ((read = in.read(buffer)) > 0) {
                            synchronized (out) {
                                out.append(new String(buffer, 0, read, "UTF-8"));
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }, "su-reader");
                reader.setDaemon(true);
                reader.start();
                if (!com.unbolt.hub.Proc.waitFor(process, timeoutMs)) {
                    process.destroy();
                    return new Result(false, -1, "timed out");
                }
                reader.join(1_000L);
                synchronized (out) {
                    return new Result(true, process.exitValue(), out.toString());
                }
            } catch (Throwable missing) {
                return new Result(false, -1, "no root shell");
            } finally {
                if (process != null) {
                    process.destroy();
                }
            }
        }

        private RootShell() {
        }
    }

    /** Kept for callers that only need the wait, without installing. */
    static String awaitVersion(Context context, String packageName, String expected) {
        return awaitInstalledVersion(context, packageName, expected, VERIFY_WAIT_MS);
    }
}
