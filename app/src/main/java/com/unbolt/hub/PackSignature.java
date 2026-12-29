// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import android.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Pack signatures, as specified in {@code spec/UBPACK.md} § 6.
 *
 * <p>Integrity and identity are separate questions. Every entry's hash must match what the signer
 * recorded (so an added, removed or edited file is caught), and the signing key must be one this
 * build trusts. Intact but unknown is <em>unverified</em>, never <em>invalid</em> — and a broken
 * signature is never allowed to install.
 */
final class PackSignature {
    static final String ENTRY = "signature.json";
    static final String ALG = "ecdsa-p256-sha256";
    private static final String PAYLOAD_HEADER = "ubpack-signature/1";
    /** Spec caps: 16 MiB pack, 8 MiB per entry. A zip can expand far beyond its own size. */
    private static final long MAX_ENTRY_BYTES = 8L * 1024 * 1024;

    private PackSignature() {
    }

    /** One of: none, valid, unverified, invalid. */
    static final class Result {
        final String status;
        final String keyId;
        final String detail;

        Result(String status, String keyId, String detail) {
            this.status = status;
            this.keyId = keyId;
            this.detail = detail;
        }
    }

    static Map<String, String> loadTrusted(android.content.Context ctx) {
        Map<String, String> out = new LinkedHashMap<>();
        try (InputStream in = ctx.getAssets().open("spec/pack-keys.json")) {
            JSONObject doc = new JSONObject(readText(in));
            JSONObject keys = doc.optJSONObject("keys");
            if (keys == null) return out;
            // AOSP JSONObject has no keySet(); keys() is the portable iterator.
            java.util.Iterator<String> it = keys.keys();
            while (it.hasNext()) {
                String id = it.next();
                out.put(id, keys.optString(id));
            }
        } catch (Exception ignored) {
            // No keys shipped: every signed pack is simply unverified.
        }
        return out;
    }

    static Result verify(File pack, Map<String, String> trusted) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        String signature = null;
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(pack))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                byte[] data = readAll(zis);
                if (ENTRY.equals(entry.getName())) signature = new String(data, "UTF-8");
                else entries.put(entry.getName(), data);
            }
        } catch (Exception e) {
            return new Result("invalid", null, "cannot read the archive");
        }
        return verify(entries, signature, trusted);
    }

    static Result verify(Map<String, byte[]> entries, String signatureJson, Map<String, String> trusted) {
        if (signatureJson == null || signatureJson.trim().isEmpty()) {
            return new Result("none", null, "no signature");
        }
        JSONObject doc;
        try {
            doc = new JSONObject(signatureJson);
        } catch (Exception e) {
            return new Result("invalid", null, "signature.json is not valid JSON");
        }
        if (!ALG.equals(doc.optString("alg"))) {
            return new Result("invalid", null, "unsupported alg " + doc.optString("alg"));
        }
        String keyId = doc.optString("keyId");
        JSONObject files = doc.optJSONObject("files");
        if (keyId.isEmpty() || files == null) {
            return new Result("invalid", null, "signature.json is missing keyId or files");
        }

        Map<String, String> claimed = new LinkedHashMap<>();
        java.util.Iterator<String> names = files.keys();
        while (names.hasNext()) {
            String name = names.next();
            claimed.put(name, files.optString(name));
        }

        Map<String, String> actual = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            actual.put(e.getKey(), sha256Hex(e.getValue()));
        }

        TreeSet<String> missing = new TreeSet<>(claimed.keySet());
        missing.removeAll(actual.keySet());
        TreeSet<String> extra = new TreeSet<>(actual.keySet());
        extra.removeAll(claimed.keySet());
        if (!missing.isEmpty() || !extra.isEmpty()) {
            List<String> parts = new ArrayList<>();
            if (!missing.isEmpty()) parts.add("missing " + missing);
            if (!extra.isEmpty()) parts.add("extra " + extra);
            return new Result("invalid", keyId, "archive changed: " + String.join(", ", parts));
        }
        for (Map.Entry<String, String> e : claimed.entrySet()) {
            if (!e.getValue().equals(actual.get(e.getKey()))) {
                return new Result("invalid", keyId, e.getKey() + " does not match its hash");
            }
        }

        String keyB64 = trusted.get(keyId);
        if (keyB64 == null) {
            return new Result("unverified", keyId, "signed by " + keyId + " (key not trusted here)");
        }
        try {
            byte[] der = Base64.decode(keyB64, Base64.DEFAULT);
            PublicKey pub = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initVerify(pub);
            sig.update(payload(claimed, keyId));
            boolean ok = sig.verify(Base64.decode(doc.optString("sig"), Base64.DEFAULT));
            return ok
                    ? new Result("valid", keyId, "signed by " + keyId)
                    : new Result("invalid", keyId, "signature does not match the key");
        } catch (Exception e) {
            return new Result("invalid", keyId, "could not verify: " + e.getClass().getSimpleName());
        }
    }

    /** The exact bytes a signature covers, byte-for-byte the same as tools/ubpack_sign.py. */
    static byte[] payload(Map<String, String> files, String keyId) {
        StringBuilder sb = new StringBuilder();
        sb.append(PAYLOAD_HEADER).append('\n').append(keyId).append('\n');
        for (String name : new TreeSet<>(files.keySet())) {
            sb.append(files.get(name)).append("  ").append(name).append('\n');
        }
        return sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    static String sha256Hex(byte[] bytes) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        long total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            // An archive that claims to be small must not decompress without a ceiling.
            if (total > MAX_ENTRY_BYTES) throw new java.io.IOException("entry exceeds " + MAX_ENTRY_BYTES + " bytes");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static String readText(InputStream in) throws java.io.IOException {
        return new String(readAll(in), java.nio.charset.StandardCharsets.UTF_8);
    }
}
