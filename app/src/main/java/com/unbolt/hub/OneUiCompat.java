// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Which One UI generation this device is running.
 *
 * <p>Encoding is the module's, verbatim: {@code major * 10000 + minor * 100} — One UI 7.0 is
 * 70000, One UI 8.5 is 80500 — so the app, the module and the other apps can never disagree about
 * a version gate. Zero means unknown and is never treated as "oldest".
 *
 * <p>Detection prefers Samsung's own properties and only estimates from the SDK when both are
 * missing; the estimate is flagged. The override exists for ROMs that report one number and behave
 * like another — the same escape hatch PolyQon's One UI 7 switch gives.
 */
public final class OneUiCompat {
    public static final String AUTO = "auto";
    private static final String PREFS = "unbolt_oneui";
    private static final String KEY = "override";

    private OneUiCompat() {}

    /** Encoded value plus how it was obtained. */
    public static final class Snapshot {
        public final int encoded;
        public final String label;
        public final boolean estimated;
        public final String override;

        Snapshot(int encoded, String label, boolean estimated, String override) {
            this.encoded = encoded;
            this.label = label;
            this.estimated = estimated;
            this.override = override;
        }

        public boolean unknown() {
            return encoded == 0;
        }
    }

    public static String label(int encoded) {
        if (encoded <= 0) return "unknown";
        int major = encoded / 10000;
        int minor = (encoded % 10000) / 100;
        return minor == 0 ? "One UI " + major : "One UI " + major + "." + minor;
    }

    private static String prop(String name) {
        Process p = null;
        try {
            p = new ProcessBuilder("getprop", name).redirectErrorStream(true).start();
            if (!com.unbolt.hub.Proc.waitFor(p, 1500)) {
                return "";
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line = r.readLine();
            return line == null ? "" : line.trim();
        } catch (Exception e) {
            return "";
        } finally {
            if (p != null) p.destroy();
        }
    }

    private static int fromSep(String sep) {
        try {
            int raw = Integer.parseInt(sep.trim());
            return (raw >= 10000 && raw <= 99999) ? raw : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static int fromSem(String sem) {
        try {
            String[] parts = sem.trim().split("\\.");
            int major = Integer.parseInt(parts[0]);
            int minor = 0;
            if (parts.length > 1) {
                StringBuilder digits = new StringBuilder();
                for (char c : parts[1].toCharArray()) {
                    if (!Character.isDigit(c)) break;
                    digits.append(c);
                }
                if (digits.length() > 0) minor = Integer.parseInt(digits.toString());
            }
            return major > 0 ? major * 10000 + minor * 100 : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static int estimateFromSdk() {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk >= 36) return 80000;   // One UI 8.x on Android 16/17
        if (sdk == 35) return 70000;   // One UI 7.0 on Android 15
        if (sdk == 34) return 60000;
        if (sdk == 33) return 50000;
        if (sdk >= 31) return 40000;
        return 0;
    }

    private static int[] detect() {
        int sep = fromSep(prop("ro.build.version.sep"));
        if (sep > 0) return new int[]{sep, 0};
        int sem = fromSem(prop("ro.build.version.sem"));
        if (sem > 0) return new int[]{sem, 0};
        int guess = estimateFromSdk();
        return new int[]{guess, guess > 0 ? 1 : 0};
    }

    public static String override(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return p.getString(KEY, AUTO);
    }

    public static void setOverride(Context ctx, String value) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, value == null ? AUTO : value).apply();
    }

    public static Snapshot snapshot(Context ctx) {
        int[] d = detect();
        String over = override(ctx);
        int encoded = d[0];
        if (over != null && !AUTO.equals(over)) {
            try { encoded = Integer.parseInt(over); } catch (Exception ignored) { }
        }
        return new Snapshot(encoded, label(encoded), d[1] == 1 && AUTO.equals(over), over);
    }

    /**
     * Every One UI value proven on hardware for this version. Only 7.x has any: these are the keys
     * PolyQon's One UI 7 mode sets. 8/8.5/9 stay empty until a device proves a value — the module's
     * own class gates handle those.
     */
    public static Map<String, String> settings(int encoded) {
        Map<String, String> out = new LinkedHashMap<>();
        if (encoded >= 70000 && encoded < 80000) {
            out.put("qs_columns_portrait", "5");
            out.put("qs_rows_portrait", "3");
            out.put("qs_columns_landscape", "8");
            out.put("qs_rows_landscape", "2");
            out.put("qs_tile_radius", "22");
            out.put("qs_alpha", "80");
            out.put("qs_tile_color", "#232b3d");
            out.put("qs_tile_active_color", "#2f4fe0");
            out.put("qs_icon_color", "#ffffff");
            out.put("qs_label_color", "#f2f5ff");
            out.put("shade_color", "#141926");
            out.put("shade_alpha", "80");
            out.put("brightness_color", "#2f4fe0");
            out.put("brightness_track_color", "#232b3d");
            out.put("brightness_thumb_color", "#ffffff");
            out.put("slider_gradient_stops", "#2f4fe0-#7b61ff");
        }
        return out;
    }

    public static boolean needsNotifCardOptIn(int encoded) {
        return encoded >= 70000 && encoded < 80000;
    }

    /** Choices offered by any UI that exposes the override. */
    public static List<String[]> choices() {
        List<String[]> out = new ArrayList<>();
        out.add(new String[]{AUTO, "Auto"});
        out.add(new String[]{"70000", "One UI 7"});
        out.add(new String[]{"80000", "One UI 8"});
        out.add(new String[]{"80500", "One UI 8.5"});
        out.add(new String[]{"90000", "One UI 9"});
        return out;
    }
}
