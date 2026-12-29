// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
package com.unbolt.hub.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Locale;

/** Checks a downloaded APK against the sha256 the site's manifest publishes. */
public final class DownloadVerifier {

    public enum Result { OK, MISMATCH, MISSING_EXPECTED, IO_ERROR }

    public static Result verify(File file, String expectedSha256) {
        if (expectedSha256 == null || expectedSha256.trim().isEmpty()) return Result.MISSING_EXPECTED;
        if (file == null || !file.isFile() || file.length() == 0) return Result.IO_ERROR;
        try {
            String actual = sha256(file);
            return actual.equalsIgnoreCase(expectedSha256.trim()) ? Result.OK : Result.MISMATCH;
        } catch (Throwable t) {
            return Result.IO_ERROR;
        }
    }

    public static String sha256(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder(64);
        for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }

    private DownloadVerifier() {
    }
}
