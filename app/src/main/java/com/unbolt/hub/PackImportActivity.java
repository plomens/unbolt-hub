// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installs a design pack handed over by another app (the shelf's "Install to Hub", or a file
 * manager). Hub stores its own pack at {@code <filesDir>/design/active.ubpack} and applies it
 * when {@code design/devmode.on} exists — the same convention as PolyQon and Manager, so one
 * pack file means the same thing in every host.
 *
 * <p>Validation mirrors the other hosts on purpose: 16 MiB cap, must be a zip whose
 * {@code manifest.json} says {@code "schema": "ubpack/1"}. Every entry is unzipped under the
 * app cache first, with its name and expansion checked, and the verified archive only reaches
 * {@code active.ubpack} through one atomic rename. A refused import leaves nothing behind.
 * Installing switches pack application on, because a pack that lands but never renders is a lie.
 */
public class PackImportActivity extends Activity {
    private static final String TAG = "HubPackImport";
    /** This host's id in spec/objects.json — what a pack must declare to reach the launcher. */
    private static final String HOST_ID = "unbolt-hub";
    private static final long MAX_PACK_BYTES = 16L * 1024 * 1024;
    /** Spec §1: 8 MiB per entry, 16 MiB expanded in total; a zip may lie about both. */
    private static final long MAX_ENTRY_BYTES = 8L * 1024 * 1024;
    private static final long MAX_EXPANDED_BYTES = 16L * 1024 * 1024;
    /** Refuse an archive that expands more than this many times its own size (zip bomb). */
    private static final int MAX_RATIO = 200;
    /** Why the last import was refused, so the toast says something usable. */
    private String problem = null;

    private String refuse(String why) {
        if (problem == null) problem = why;
        return null;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String message;
        try {
            String packId = importFrom(getIntent());
            if (packId != null) {
                announcePackApplied(packId);
                message = "Design pack installed and active.";
            } else {
                message = "Design pack not installed: " + (problem == null ? "no pack supplied" : problem);
            }
        } catch (Exception e) {
            Log.w(TAG, "import failed", e);
            message = "Design pack import failed: " + e.getClass().getSimpleName();
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        try {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
        } catch (Throwable ignored) {
        }
        finish();
    }

    private String importFrom(Intent intent) throws Exception {
        if (intent == null) return refuse("no intent");
        Uri uri;
        if (Intent.ACTION_VIEW.equals(intent.getAction())) {
            uri = intent.getData();
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
            uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        } else {
            return refuse("unexpected action " + intent.getAction());
        }
        if (uri == null) return refuse("no file attached");

        byte[] bytes;
        try {
            bytes = read(uri);
        } catch (Exception e) {
            Log.w(TAG, "pack read failed", e);
            return refuse(e.getMessage() == null ? "could not read the file" : e.getMessage());
        }
        if (bytes == null || bytes.length == 0) return refuse("could not read the file");
        if (bytes.length > MAX_PACK_BYTES) return refuse("larger than 16 MiB");
        if (!isPack(bytes)) return refuse("manifest is missing or not schema ubpack/1");

        // Obtain the pack's manifest for §5.2 checks
        JSONObject manifest = manifestOf(bytes);
        if (manifest == null) return refuse("manifest is missing or not schema ubpack/1");

        // Spec §5.2: a host that is not declared, or is older than the pack's floor, refuses.
        Set<String> hosts = hostsOf(manifest);
        if (!hosts.contains(HOST_ID)) {
            return refuse("this pack is not for Unbolt Hub");
        }
        String floor = floorsOf(manifest).get(HOST_ID);
        String mine = null;
        try {
            mine = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            Log.w(TAG, "failed to get package version", e);
        }
        if (floor != null && !floor.isEmpty()) {
            if (!isValidSemver(floor)) {
                Log.w(TAG, "ignoring malformed minHost: " + floor);
            } else if (mine != null && isValidSemver(mine) && compareVersions(mine, floor) < 0) {
                return refuse("needs Unbolt Hub " + floor + " or newer");
            }
        }
        // A pack may also name the oldest app it understands at the top level.
        String minVersion = manifest.optString("minVersion");
        if (!minVersion.isEmpty()) {
            if (!isValidSemver(minVersion)) {
                Log.w(TAG, "ignoring malformed minVersion: " + minVersion);
            } else if (mine != null && isValidSemver(mine) && compareVersions(mine, minVersion) < 0) {
                return refuse("needs Unbolt Hub " + minVersion + " or newer");
            }
        }

        // Stage under cache: the design directory is only touched by the final rename, so a
        // refused or failed import leaves nothing behind.
        File work = new File(getCacheDir(), "pack-import");
        deleteTree(work);
        if (!work.isDirectory() && !work.mkdirs()) return refuse("cannot prepare a staging directory");
        try {
            File staged = new File(work, "incoming.ubpack");
            try (FileOutputStream out = new FileOutputStream(staged)) {
                out.write(bytes);
                out.getFD().sync();
            }

            // Unzip first: every entry must be a plain relative name and stay inside its
            // expansion budget before the archive is allowed near the design directory.
            String unsafe = extract(bytes, new File(work, "expanded"));
            if (unsafe != null) return refuse(unsafe);

            // On-host trust: re-verify signature.json against shipped trusted keys before
            // reaching active.ubpack. An explicit ACTION_VIEW bypasses DesignPackStore's
            // download check, so re-check here. "invalid" = altered after signing -> refuse.
            // Spec case 8: no signature is never auto-installed. Invalid/malformed also refused.
            PackSignature.Result sig;
            try {
                sig = PackSignature.verify(staged, PackSignature.loadTrusted(getApplicationContext()));
            } catch (Throwable t) {
                Log.w(TAG, "signature check failed", t);
                return refuse("signature could not be checked");
            }
            // Fail closed: only a pack signed by a trusted key may be committed.
            // "none" = unsigned, "invalid" = altered/malformed, "unverified" =
            // signed by an unknown key (all three are refused).
            if (!"valid".equals(sig.status)) {
                return refuse("signature " + (sig.detail == null ? sig.status : sig.detail)
                        + " - only packs signed by a trusted key can be imported");
            }
            return commit(manifest, staged, bytes);
        } finally {
            deleteTree(work);
        }
    }

    /**
     * Put the verified pack in place. rename(2) replaces the target atomically, so a reader
     * sees either the previous pack or the new one, never half of either; re-importing the
     * same bytes is a no-op and never leaves a second copy.
     */
    private String commit(JSONObject manifest, File staged, byte[] bytes) throws Exception {
        File dir = new File(getFilesDir(), "design");
        if (!dir.isDirectory() && !dir.mkdirs()) return refuse("cannot create the design directory");
        File active = new File(dir, "active.ubpack");
        File flag = new File(dir, "devmode.on");

        boolean same = false;
        if (active.isFile() && active.length() == bytes.length) {
            same = PackSignature.sha256Hex(readFile(active)).equals(PackSignature.sha256Hex(bytes));
        }
        boolean hadFlag = flag.isFile();
        if (!hadFlag) {
            try {
                new FileOutputStream(flag).close();
            } catch (Exception e) {
                flag.delete();
                Log.w(TAG, "cannot enable developer mode", e);
                return refuse("cannot enable developer mode");
            }
        }
        if (!same) {
            try {
                android.system.Os.rename(staged.getAbsolutePath(), active.getAbsolutePath());
            } catch (Exception e) {
                if (!hadFlag) flag.delete();
                Log.w(TAG, "could not move the pack into place", e);
                return refuse("cannot write the pack");
            }
        }
        return manifest.optString("id", "unknown");
    }

    /**
     * Unzip [bytes] under [root], enforcing the entry-name and expansion caps. Returns a
     * refusal reason, or null when every entry landed inside [root] within budget.
     */
    private String extract(byte[] bytes, File root) throws Exception {
        if (!root.isDirectory() && !root.mkdirs()) return "cannot prepare a staging directory";
        String rootPath = root.getCanonicalPath() + File.separator;
        long total = 0;
        try (ZipInputStream zis = new ZipInputStream(new java.io.ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                String unsafe = unsafeEntryName(name);
                if (unsafe != null) return unsafe;

                long compressed = entry.getCompressedSize();
                long declared = entry.getSize();
                if (declared > MAX_ENTRY_BYTES) return name + " expands beyond 8 MiB";
                if (declared > 0 && compressed > 0 && declared / compressed > MAX_RATIO) {
                    return name + " expands more than " + MAX_RATIO + " times";
                }

                File target = new File(root, name).getCanonicalFile();
                if (!target.getPath().startsWith(rootPath)) return name + " escapes the pack directory";
                if (entry.isDirectory()) {
                    if (!target.isDirectory() && !target.mkdirs()) return "cannot stage " + name;
                    continue;
                }
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    return "cannot stage " + name;
                }
                long written = 0;
                try (FileOutputStream out = new FileOutputStream(target)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = zis.read(buf)) > 0) {
                        written += n;
                        total += n;
                        if (written > MAX_ENTRY_BYTES) return name + " expands beyond 8 MiB";
                        if (compressed > 0 && written / compressed > MAX_RATIO) {
                            return name + " expands more than " + MAX_RATIO + " times";
                        }
                        if (total > MAX_EXPANDED_BYTES) return "pack expands beyond 16 MiB";
                        if (total > (long) bytes.length * MAX_RATIO) {
                            return "pack expands more than " + MAX_RATIO + " times its own size";
                        }
                        out.write(buf, 0, n);
                    }
                }
            }
        }
        return null;
    }

    /**
     * Why [name] may not be extracted, or null when it is a plain relative path. Absolute
     * names and any ".." segment are refused even though the canonical-path check already
     * contains them: one mistake there must not become a zip-slip.
     */
    private String unsafeEntryName(String name) {
        if (name == null || name.isEmpty()) return "pack has an entry with no name";
        if (name.indexOf('\0') >= 0) return "pack has an entry with a NUL in its name";
        String normalized = name.replace('\\', '/');
        if (normalized.startsWith("/")
                || (normalized.length() > 1 && normalized.charAt(1) == ':'
                && Character.isLetter(normalized.charAt(0)))) {
            return name + " is an absolute path";
        }
        for (String part : normalized.split("/")) {
            if ("..".equals(part)) return name + " contains a .. segment";
        }
        return null;
    }

    /** Best-effort recursive delete of the staging tree. */
    private void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        if (!f.delete()) Log.w(TAG, "could not delete " + f);
    }

    /** All bytes of a file already known to be at most 16 MiB. */
    private byte[] readFile(File f) throws Exception {
        try (InputStream in = new java.io.FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private byte[] read(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_PACK_BYTES) throw new java.io.IOException("larger than 16 MiB");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private boolean isPack(byte[] bytes) {
        try (ZipInputStream zis = new ZipInputStream(new java.io.ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if ("manifest.json".equals(entry.getName())) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int m;
                    long total = 0;
                    while ((m = zis.read(buf)) > 0) {
                        total += m;
                        if (total > 64 * 1024) return false;
                        out.write(buf, 0, m);
                    }
                    JSONObject mf = new JSONObject(out.toString(StandardCharsets.UTF_8.name()));
                    return "ubpack/1".equals(mf.optString("schema"));
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "not a pack", e);
        }
        return false;
    }

    /** The pack's manifest, or null when the archive has none. Nothing else is trusted. */
    private JSONObject manifestOf(byte[] bytes) {
        try (ZipInputStream zis = new ZipInputStream(new java.io.ByteArrayInputStream(bytes))) {
            while (true) {
                ZipEntry entry = zis.getNextEntry();
                if (entry == null) return null;
                if (!"manifest.json".equals(entry.getName())) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int m;
                long total = 0;
                while (true) {
                    m = zis.read(buf);
                    if (m <= 0) break;
                    total += m;
                    if (total > 64 * 1024) return null;
                    out.write(buf, 0, m);
                }
                return new JSONObject(out.toString(StandardCharsets.UTF_8.name()));
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** Return the set of host IDs declared in the pack's manifest. */
    private Set<String> hostsOf(JSONObject manifest) {
        Set<String> out = Collections.emptySet();
        try {
            JSONArray array = manifest.optJSONArray("hosts");
            if (array != null) {
                out = new java.util.LinkedHashSet<>();
                for (int i = 0; i < array.length(); i++) {
                    Object value = array.opt(i);
                    if (value instanceof String) {
                        out.add((String) value);
                    } else if (value instanceof JSONObject) {
                        String id = ((JSONObject) value).optString("id");
                        if (id.length() > 0) out.add(id);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "failed to read hosts from manifest", e);
        }
        return out;
    }

    /** Return a map of hostId -> minHost floor from the pack's manifest. */
    private Map<String, String> floorsOf(JSONObject manifest) {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            JSONArray array = manifest.optJSONArray("hosts");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    Object value = array.opt(i);
                    if (value instanceof JSONObject) {
                        JSONObject obj = (JSONObject) value;
                        String id = obj.optString("id");
                        if (id.length() > 0) out.put(id, obj.optString("minHost"));
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "failed to read floors from manifest", e);
        }
        return out;
    }

    /** True when v is a strict MAJOR.MINOR.PATCH version. */
    private boolean isValidSemver(String v) {
        if (v == null) return false;
        String[] parts = v.trim().split("\\.");
        if (parts.length != 3) return false;
        for (int i = 0; i < 3; i++) {
            try { Integer.parseInt(parts[i]); } catch (NumberFormatException e) { return false; }
        }
        return true;
    }

    /** Numeric MAJOR.MINOR.PATCH comparison; a malformed version sorts below everything. */
    private int compareVersions(String a, String b) {
        int[] xa = parseVersion(a);
        int[] xb = parseVersion(b);
        if (xa == null) return -1;
        if (xb == null) return 1;
        for (int i = 0; i < 3; i++) {
            if (xa[i] != xb[i]) return Integer.compare(xa[i], xb[i]);
        }
        return 0;
    }

    /** Parse "MAJOR.MINOR.PATCH" into an int[3]; return null on malformed input. */
    private int[] parseVersion(String v) {
        if (v == null) return null;
        String[] parts = v.trim().split(Pattern.quote("."));
        if (parts.length != 3) return null;
        int[] nums = new int[3];
        try {
            for (int i = 0; i < 3; i++) nums[i] = Integer.parseInt(parts[i]);
        } catch (NumberFormatException e) {
            return null;
        }
        return nums;
    }
    private void announcePackApplied(String packId) {
        try {
            String[] targets = {"com.unbolt.dev", "com.unbolt.hub", "com.unbolt.manager", "com.polyqon.app", "com.unbolt.home", "com.unbolt.unpaq"};
            String eventId = java.util.UUID.randomUUID().toString();
            long ts = System.currentTimeMillis();
            for (String pkg : targets) {
                Intent i = new Intent(SuiteContract.Action.PACK_APPLIED);
                i.setPackage(pkg);
                i.putExtra(SuiteContract.Extra.PACK_ID, packId);
                i.putExtra(SuiteContract.Extra.HOST, HOST_ID);
                i.putExtra(SuiteContract.Extra.SOURCE, getPackageName());
                i.putExtra(SuiteContract.Extra.EVENT_ID, eventId);
                i.putExtra(SuiteContract.Extra.CONTRACT_VERSION, SuiteContract.CONTRACT_VERSION);
                i.putExtra(SuiteContract.Extra.TS, ts);
                try { sendBroadcast(i); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

}