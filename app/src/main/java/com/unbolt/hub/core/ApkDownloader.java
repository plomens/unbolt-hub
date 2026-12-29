// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
package com.unbolt.hub.core;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Fetches one APK from the published manifest into {@code cacheDir/suite-updates}
 * and verifies it before anything is offered to the installer.
 *
 * <p>DownloadManager would put the file in a shared location the FileProvider
 * cannot serve; a plain HTTPS GET into private cache keeps the verified file and
 * the install hand-off in one place. The user still confirms the install: this
 * class never installs anything.
 */
public final class ApkDownloader {

    public interface Callback {
        /** Called on the main thread. {@code apk} is null when {@code error} is set. */
        void onFinished(File apk, String error);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int CONNECT_MS = 15000;
    private static final int READ_MS = 30000;

    public static void download(Context context, String url, String fileName,
                                String expectedSha256, long expectedSize, Callback callback) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            File out = null;
            String error = null;
            try {
                File dir = new File(app.getCacheDir(), ApkInstaller.DIR);
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new java.io.IOException("no cache directory");
                }
                out = new File(dir, fileName);
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(CONNECT_MS);
                c.setReadTimeout(READ_MS);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("Accept", "application/vnd.android.package-archive");
                int code = c.getResponseCode();
                android.util.Log.i("ApkDownloader", "GET " + url + " -> " + code);
                if (code != HttpURLConnection.HTTP_OK) {
                    throw new java.io.IOException("HTTP " + code);
                }
                long total = c.getContentLengthLong();
                try (InputStream in = c.getInputStream();
                     FileOutputStream fos = new FileOutputStream(out)) {
                    byte[] buf = new byte[64 * 1024];
                    long done = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        done += n;
                        if (total > 0 && done > total * 2) {
                            throw new java.io.IOException("oversized response");
                        }
                    }
                } finally {
                    c.disconnect();
                }
                // The manifest's own sha256 and size decide whether this file is
                // the artefact it claims to be.
                DownloadVerifier.Result check = DownloadVerifier.verify(out, expectedSha256);
                if (check != DownloadVerifier.Result.OK) {
                    out.delete();
                    error = check == DownloadVerifier.Result.MISMATCH
                            ? "The download did not match the published checksum."
                            : "The download could not be verified.";
                    out = null;
                } else if (expectedSize > 0 && out.length() != expectedSize) {
                    out.delete();
                    out = null;
                    error = "The download was not the published size.";
                }
            } catch (Throwable t) {
                if (out != null) {
                    out.delete();
                    out = null;
                }
                error = "The download failed. Check your network and try again.";
            }
            final File result = out;
            final String failure = error;
            MAIN.post(() -> callback.onFinished(result, failure));
        }, "apk-download").start();
    }

    private ApkDownloader() {
    }
}
