// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
package com.unbolt.hub.core;

/** One row of the suite update manager. Pure data plus the state decision. */
public final class SuiteUpdate {

    public enum State { UP_TO_DATE, UPDATE_AVAILABLE, NOT_INSTALLED, UNKNOWN }

    public final String id;
    public final String name;
    public final String packageName;
    public final String installedVersion;   // null when not installed
    public final String latestVersion;      // null when the manifest has no entry

    public SuiteUpdate(String id, String name, String packageName,
                       String installedVersion, String latestVersion) {
        this.id = id;
        this.name = name;
        this.packageName = packageName;
        this.installedVersion = installedVersion;
        this.latestVersion = latestVersion;
    }

    public State state() {
        if (latestVersion == null || latestVersion.isEmpty()) return State.UNKNOWN;
        if (installedVersion == null || installedVersion.isEmpty()) return State.NOT_INSTALLED;
        return compareVersions(installedVersion, latestVersion) < 0
                ? State.UPDATE_AVAILABLE : State.UP_TO_DATE;
    }

    /** Numeric dotted comparison; a non-numeric tail is compared as text. */
    public static int compareVersions(String a, String b) {
        String[] pa = a.split("[.\\-+]");
        String[] pb = b.split("[.\\-+]");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            String sa = i < pa.length ? pa[i] : "0";
            String sb = i < pb.length ? pb[i] : "0";
            Integer ia = asInt(sa), ib = asInt(sb);
            int c = (ia != null && ib != null) ? Integer.compare(ia, ib) : sa.compareTo(sb);
            if (c != 0) return c;
        }
        return 0;
    }

    private static Integer asInt(String s) {
        try { return Integer.valueOf(s); } catch (NumberFormatException e) { return null; }
    }

    public boolean canUpdate() {
        return state() == State.UPDATE_AVAILABLE || state() == State.NOT_INSTALLED;
    }
}
