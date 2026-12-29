// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

/**
 * Keystore-backed preferences for state that should not sit in plaintext on
 * disk: the last update check and the version-manifest token the Hub last saw.
 *
 * <p>The key lives in the Android Keystore ({@link MasterKey}, AES-256-GCM), so
 * the file is useless on its own. The older plaintext value is migrated once:
 * read from {@code hub_prefs}, written here, then removed from the plain file.
 *
 * <p>If the Keystore is unusable (corrupt keyset on an odd ROM) the helper falls
 * back to the plain file instead of crashing, and {@link #isSecure(Context)}
 * reports false so a caller can say so. Nothing else in the app should store
 * secrets in {@link Prefs}.
 */
@SuppressWarnings("deprecation") // EncryptedSharedPreferences is deprecated in 1.1.0; still the sanctioned pattern here.
public final class SecurePrefs {

    private static final String TAG = "SecurePrefs";
    private static final String FILE = "hub_secure_prefs";
    private static final String KEY_LAST_CHECK = "last_update_check";
    private static final String KEY_MANIFEST_TOKEN = "manifest_token";

    /** Where the pre-encryption build kept the update-check timestamp. */
    private static final String LEGACY_FILE = "hub_prefs";
    private static final String LEGACY_LAST_CHECK = "last_update_check";

    private static SharedPreferences cache;
    private static boolean secure;

    private SecurePrefs() {
    }

    public static synchronized SharedPreferences get(Context context) {
        if (cache != null) {
            return cache;
        }
        Context app = context.getApplicationContext() == null
                ? context : context.getApplicationContext();
        try {
            MasterKey key = new MasterKey.Builder(app)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build();
            cache = EncryptedSharedPreferences.create(
                    app,
                    FILE,
                    key,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
            secure = true;
        } catch (Throwable error) {
            Log.w(TAG, "Keystore-backed preferences unavailable; falling back to the plain store", error);
            cache = app.getSharedPreferences(LEGACY_FILE, Context.MODE_PRIVATE);
            secure = false;
        }
        if (secure) {
            migrate(app, cache);
        }
        return cache;
    }

    /** False only on devices where the Keystore-backed store could not open. */
    public static synchronized boolean isSecure(Context context) {
        get(context);
        return secure;
    }

    public static long lastUpdateCheck(Context context) {
        return get(context).getLong(KEY_LAST_CHECK, 0L);
    }

    public static void setLastUpdateCheck(Context context, long timestamp) {
        get(context).edit().putLong(KEY_LAST_CHECK, timestamp).apply();
    }

    /** The {@code updated} stamp of the manifest the last successful check returned. */
    public static String manifestToken(Context context) {
        return get(context).getString(KEY_MANIFEST_TOKEN, "");
    }

    public static void setManifestToken(Context context, String token) {
        String value = token == null ? "" : token.trim();
        get(context).edit().putString(KEY_MANIFEST_TOKEN, value).apply();
    }

    /**
     * One-way migration: read the plaintext timestamp once, re-encrypt it, then
     * delete the plaintext key. Idempotent, and a no-op after the first run.
     */
    private static void migrate(Context context, SharedPreferences target) {
        SharedPreferences legacy;
        try {
            legacy = context.getSharedPreferences(LEGACY_FILE, Context.MODE_PRIVATE);
        } catch (Throwable error) {
            return;
        }
        if (!legacy.contains(LEGACY_LAST_CHECK)) {
            return;
        }
        long value = legacy.getLong(LEGACY_LAST_CHECK, 0L);
        if (value > 0L && !target.contains(KEY_LAST_CHECK)) {
            // commit(): callers read the value right after (Updates shows it on
            // first frame), so the write must be on disk before returning.
            target.edit().putLong(KEY_LAST_CHECK, value).commit();
        }
        legacy.edit().remove(LEGACY_LAST_CHECK).commit();
    }
}
