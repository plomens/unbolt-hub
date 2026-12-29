// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The single gate every downloaded package has to pass before the Hub offers to
 * install or run it.
 *
 * <p>Three independent checks, in this order:
 * <ol>
 *   <li><b>Where it is.</b> The file must live inside the app's own cache or
 *       files directory — never on shared storage where another app could swap
 *       it after the download.</li>
 *   <li><b>What it is.</b> Its byte length and SHA-256 must equal the values
 *       published in {@code versions.json}. A mismatch deletes the file and the
 *       caller shows {@link Result#message} verbatim.</li>
 *   <li><b>Who signed it.</b> For an APK, the archive's signing certificate is
 *       compared with the certificate of the installed package (an upgrade must
 *       carry the same key), or with a pinned family signer when the package is
 *       not installed yet. With neither available the download is refused
 *       rather than trusted.</li>
 * </ol>
 *
 * <p>Messages are final user copy: no exception text, no "verification failed"
 * with nothing behind it.
 */
public final class PayloadVerifier {

    /** Anything larger than this is not one of our artifacts; refuse to hash it. */
    public static final long MAX_PAYLOAD_BYTES = 512L * 1024 * 1024;

    private static final int CHUNK = 64 * 1024;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private PayloadVerifier() {
    }

    /**
     * Verifies a fully downloaded file against its published length and
     * checksum. A file that fails is deleted, so a retry starts from zero.
     */
    public static Result verifyDownloadedFile(Context context, File file,
                                              String expectedSha256, long expectedSizeBytes) {
        if (context == null || file == null) {
            return Result.fail("The download did not finish.");
        }
        if (!file.isFile() || file.length() <= 0L) {
            discard(file);
            return Result.fail("The download did not finish.");
        }
        if (file.length() > MAX_PAYLOAD_BYTES) {
            discard(file);
            return Result.fail("The download is far larger than this file should be.");
        }
        if (!isInPrivateStorage(context, file)) {
            discard(file);
            return Result.fail("The download was saved outside the app's private storage.");
        }
        if (expectedSizeBytes <= 0L) {
            return Result.fail("The version list does not publish a size for this file.");
        }
        if (file.length() != expectedSizeBytes) {
            discard(file);
            return Result.fail("The download did not match its published size.");
        }
        String expected = normalize(expectedSha256);
        if (expected == null) {
            return Result.fail("The version list does not publish a checksum for this file.");
        }
        String actual = sha256(file);
        if (actual == null || !actual.equals(expected)) {
            discard(file);
            return Result.fail("The download did not match its published checksum.");
        }
        return Result.ok();
    }

    /**
     * Convenience gate for an APK: file integrity first, then the signing
     * certificate. {@code pinnedSignerSha256} may be null when the package is
     * already installed — the installed certificate is then the reference.
     */
    public static Result verifyDownloadedApk(Context context, File apk, String expectedPackage,
                                             String expectedSha256, long expectedSizeBytes,
                                             String pinnedSignerSha256) {
        Result file = verifyDownloadedFile(context, apk, expectedSha256, expectedSizeBytes);
        if (!file.ok) {
            return file;
        }
        return verifyApkSignature(context, apk, expectedPackage, pinnedSignerSha256);
    }

    /**
     * Compares an APK's signer with the installed package's signer, or with a
     * pinned digest when the package is not installed. Never "assume" a match.
     */
    public static Result verifyApkSignature(Context context, File apk, String expectedPackage,
                                            String pinnedSignerSha256) {
        if (context == null || apk == null || !apk.isFile()) {
            return Result.fail("That file is not an Android package.");
        }
        PackageManager manager = context.getPackageManager();
        PackageInfo archive = archiveInfo(manager, apk);
        if (archive == null) {
            return Result.fail("That file is not an Android package.");
        }
        if (expectedPackage != null && !expectedPackage.isEmpty()
                && !expectedPackage.equals(archive.packageName)) {
            return Result.fail("That package is not the one the version list names.");
        }
        List<String> archiveSigners = signerDigests(archive);
        if (archiveSigners.isEmpty()) {
            return Result.fail("That package is not signed.");
        }
        List<String> installed = installedSignerDigests(manager, expectedPackage);
        if (!installed.isEmpty()) {
            for (String signer : archiveSigners) {
                if (!installed.contains(signer)) {
                    return Result.fail("The installed app is signed with a different key.");
                }
            }
            return Result.ok();
        }
        String pinned = normalize(pinnedSignerSha256);
        if (pinned == null) {
            return Result.fail("No pinned signer is known for this package, so the download cannot be verified.");
        }
        for (String signer : archiveSigners) {
            if (pinned.equals(signer)) {
                return Result.ok();
            }
        }
        return Result.fail("That package is not signed with the suite's key.");
    }

    /**
     * Manifest gate: can this published artifact be verified at all? Call
     * before offering a download button, so the Hub never hands the user a
     * file it could not check afterwards.
     */
    public static Result checkPublishedEntry(String label, String sha256, long sizeBytes) {
        String name = label == null || label.isEmpty() ? "this file" : label;
        if (!isPublishedChecksum(sha256)) {
            return Result.fail("The version list does not publish a checksum for " + name + ".");
        }
        if (sizeBytes <= 0L || sizeBytes > MAX_PAYLOAD_BYTES) {
            return Result.fail("The version list does not publish a usable size for " + name + ".");
        }
        return Result.ok();
    }

    /** True for a well-formed SHA-256: 64 hex characters, nothing else. */
    public static boolean isPublishedChecksum(String value) {
        return normalize(value) != null;
    }

    /** Lower-case SHA-256 of a file, or null if it cannot be read. */
    public static String sha256(File file) {
        if (file == null || !file.isFile()) {
            return null;
        }
        try (InputStream input = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[CHUNK];
            int read;
            while ((read = input.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return toHex(digest.digest());
        } catch (Throwable error) {
            return null;
        }
    }

    /** SHA-256 of the signing certificate inside an APK, or null. */
    public static String archiveSignerSha256(Context context, File apk) {
        if (context == null || apk == null || !apk.isFile()) {
            return null;
        }
        PackageInfo archive = archiveInfo(context.getPackageManager(), apk);
        if (archive == null) {
            return null;
        }
        List<String> signers = signerDigests(archive);
        return signers.isEmpty() ? null : signers.get(0);
    }

    /** True when the file resolves inside the app's private directories. */
    public static boolean isInPrivateStorage(Context context, File file) {
        if (context == null || file == null) {
            return false;
        }
        try {
            String path = file.getCanonicalPath();
            String[] roots = new String[]{
                    context.getCacheDir().getCanonicalPath(),
                    context.getFilesDir().getCanonicalPath(),
                    context.getNoBackupFilesDir().getCanonicalPath()};
            for (String root : roots) {
                if (path.equals(root) || path.startsWith(root + File.separator)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** Deletes a rejected payload; never throws. */
    public static void discard(File file) {
        if (file == null) {
            return;
        }
        try {
            if (file.isFile()) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        if (trimmed.length() != 64) {
            return null;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) {
                return null;
            }
        }
        return trimmed;
    }

    private static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xFF;
            out[i * 2] = HEX[value >>> 4];
            out[i * 2 + 1] = HEX[value & 0x0F];
        }
        return new String(out);
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo archiveInfo(PackageManager manager, File apk) {
        try {
            int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            return manager.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        } catch (Throwable error) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static List<String> installedSignerDigests(PackageManager manager, String packageName) {
        List<String> digests = new ArrayList<>();
        if (packageName == null || packageName.isEmpty()) {
            return digests;
        }
        try {
            int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            PackageInfo info = manager.getPackageInfo(packageName, flags);
            digests.addAll(signerDigests(info));
        } catch (Throwable ignored) {
        }
        return digests;
    }

    @SuppressWarnings("deprecation")
    private static List<String> signerDigests(PackageInfo info) {
        List<String> digests = new ArrayList<>();
        if (info == null) {
            return digests;
        }
        Signature[] signatures = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            SigningInfo signing = info.signingInfo;
            if (signing != null) {
                signatures = signing.hasMultipleSigners()
                        ? signing.getApkContentsSigners()
                        : signing.getSigningCertificateHistory();
            }
        } else {
            signatures = info.signatures;
        }
        if (signatures == null) {
            return digests;
        }
        for (Signature signature : signatures) {
            if (signature == null) {
                continue;
            }
            String digest = sha256(signature.toByteArray());
            if (digest != null) {
                digests.add(digest);
            }
        }
        return digests;
    }

    private static String sha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return toHex(digest.digest(bytes));
        } catch (Throwable error) {
            return null;
        }
    }

    /** Outcome of a check: {@link #ok} plus the sentence to show on failure. */
    public static final class Result {
        public final boolean ok;
        public final String message;

        private Result(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }

        static Result ok() {
            return new Result(true, "");
        }

        static Result fail(String message) {
            return new Result(false, message);
        }
    }
}
