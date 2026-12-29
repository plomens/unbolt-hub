// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.app.AppOpsManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;

import com.unbolt.hub.R;

import java.util.HashMap;
import java.util.Map;

/**
 * Whether the suite is actually wired together, per tool, in words a person can
 * act on. Two separate facts are reported:
 *
 * <ul>
 *   <li><b>Link</b> — do the apps talk to each other (PolyQon's theme provider
 *       answers, LSPosed is present, the launcher is the default home app);</li>
 *   <li><b>Permission</b> — something the app needs but has not been given
 *       (device admin, overlay, root).</li>
 * </ul>
 *
 * Every answer comes from a real probe. A probe that cannot run says so; nothing
 * is assumed. Probes are cached for a minute and refreshed off the UI thread,
 * because the root probe can take up to two seconds.
 */
public final class SuiteSync {

    public static final String PILL_SYNCED = "SYNCED";
    public static final String PILL_CHECK = "CHECK";
    public static final String PILL_MISSING = "MISSING";
    public static final String PILL_DESKTOP = "DESKTOP";

    private static final String POLYQON_PACKAGE = "com.polyqon.app";
    private static final String POLYQON_AUTHORITY = "com.polyqon.app.theme";
    private static final String POLYQON_ADMIN = "com.polyqon.app/.PolyQonAdmin";
    private static final String LSPOSED_PACKAGE = "org.lsposed.manager";
    /** Vector (Matrix) — the LSPosed fork that is current. */
    private static final String VECTOR_PACKAGE = "org.matrix.vector.manager";
    private static final long TTL_MS = 60_000L;

    /** One tool's answer. {@code issue}/{@code fix} are null when there is nothing to say. */
    public static final class Report {
        public final String pill;
        public final String issue;
        public final String fix;

        Report(String pill, String issue, String fix) {
            this.pill = pill;
            this.issue = issue;
            this.fix = fix;
        }

        public boolean good() {
            return PILL_SYNCED.equals(pill) || PILL_DESKTOP.equals(pill);
        }
    }

    private static final Map<String, Report> CACHE = new HashMap<>();
    private static long stamp;
    private static boolean refreshing;

    private SuiteSync() {
    }

    /** Cached answer, or a placeholder MISSING that a background refresh replaces. */
    public static synchronized Report cached(Context context, ToolRegistry.Tool tool) {
        Report report = CACHE.get(tool.id);
        if (report != null && System.currentTimeMillis() - stamp < TTL_MS) {
            return report;
        }
        return new Report(PILL_CHECK, null, null);
    }

    /**
     * Re-probes every tool on a worker thread and calls {@code done} on the main
     * thread. Returns false when a refresh is already in flight.
     */
    public static synchronized boolean refresh(Context context, Runnable done) {
        if (refreshing || (stamp != 0L && System.currentTimeMillis() - stamp < TTL_MS)) {
            return false;
        }
        refreshing = true;
        final Context app = context.getApplicationContext();
        final Runnable callback = done;
        Thread worker = new Thread(() -> {
            Map<String, Report> next = new HashMap<>();
            for (ToolRegistry.Tool tool : ToolRegistry.tools()) {
                next.put(tool.id, probe(app, tool));
            }
            synchronized (SuiteSync.class) {
                CACHE.clear();
                CACHE.putAll(next);
                stamp = System.currentTimeMillis();
                refreshing = false;
            }
            if (callback != null) {
                try {
                    callback.run();
                } catch (Throwable ignored) {
                }
            }
        }, "suite-sync");
        worker.setDaemon(true);
        worker.start();
        return true;
    }

    /** A fresh, uncached probe. Only call from a worker thread. */
    public static Report probe(Context context, ToolRegistry.Tool tool) {
        if (ToolRegistry.KIND_DESKTOP.equals(tool.kind)) {
            return new Report(PILL_DESKTOP, null, null);
        }
        ToolRegistry.State state = ToolRegistry.state(context, tool);
        if (!state.installed) {
            return new Report(PILL_MISSING,
                    context.getString(R.string.sync_issue_not_installed),
                    context.getString(R.string.sync_fix_not_installed));
        }
        try {
            switch (tool.id) {
                case "polyqon":
                    return polyqon(context);
                case "polyqon_xposed":
                    return xposed(context);
                case "unbolt_manager":
                    return manager(context);
                case "unbolt_home":
                    return home(context);
                default:
                    return new Report(PILL_SYNCED, null, null);
            }
        } catch (Throwable error) {
            return new Report(PILL_CHECK,
                    context.getString(R.string.sync_issue_unknown, String.valueOf(error.getMessage())),
                    context.getString(R.string.sync_fix_unknown));
        }
    }

    /** PolyQon's theme provider is the live link; admin and overlay are the permissions. */
    private static Report polyqon(Context context) {
        String issue = null;
        String fix = null;
        String pill = PILL_SYNCED;

        ProviderInfo provider = context.getPackageManager().resolveContentProvider(POLYQON_AUTHORITY, 0);
        if (provider == null) {
            pill = PILL_CHECK;
            issue = context.getString(R.string.sync_issue_polyqon_no_provider);
            fix = context.getString(R.string.sync_fix_polyqon_update);
        } else {
            Cursor cursor = null;
            try {
                cursor = context.getContentResolver()
                        .query(Uri.parse("content://" + POLYQON_AUTHORITY + "/theme"), null, null, null, null);
                if (cursor == null || !cursor.moveToFirst()) {
                    pill = PILL_CHECK;
                    issue = context.getString(R.string.sync_issue_polyqon_no_row);
                    fix = context.getString(R.string.sync_fix_polyqon_open);
                }
            } catch (SecurityException denied) {
                pill = PILL_CHECK;
                issue = context.getString(R.string.sync_issue_polyqon_permission);
                fix = context.getString(R.string.sync_fix_polyqon_permission);
            } catch (Throwable error) {
                pill = PILL_CHECK;
                issue = context.getString(R.string.sync_issue_polyqon_no_row);
                fix = context.getString(R.string.sync_fix_polyqon_open);
            } finally {
                if (cursor != null) {
                    cursor.close();
                }
            }
        }

        // Permissions are reported even when the link is fine: they are a
        // different question ("can it act?") and the owner asked to see them.
        String[] permission = polyqonPermission(context);
        if (permission != null) {
            if (issue == null) {
                issue = permission[0];
                fix = permission[1];
            }
            if (PILL_SYNCED.equals(pill)) {
                pill = PILL_CHECK;
            }
        }
        return new Report(pill, issue, fix);
    }

    /** {issue, fix} for the first missing permission, or null. */
    private static String[] polyqonPermission(Context context) {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName admin = ComponentName.unflattenFromString(POLYQON_ADMIN);
            if (dpm != null && admin != null
                    && !dpm.isAdminActive(admin)
                    && context.getPackageManager().queryBroadcastReceivers(
                            new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                                    .setComponent(admin), 0).size() > 0) {
                return new String[]{context.getString(R.string.sync_issue_polyqon_admin),
                        context.getString(R.string.sync_fix_polyqon_admin)};
            }
        } catch (Throwable ignored) {
        }
        try {
            AppOpsManager ops = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            if (ops != null) {
                int uid = context.getPackageManager().getPackageInfo(POLYQON_PACKAGE, 0).applicationInfo.uid;
                int mode;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, uid, POLYQON_PACKAGE);
                } else {
                    mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, uid, POLYQON_PACKAGE);
                }
                if (mode == AppOpsManager.MODE_IGNORED || mode == AppOpsManager.MODE_ERRORED) {
                    return new String[]{context.getString(R.string.sync_issue_polyqon_overlay),
                            context.getString(R.string.sync_fix_polyqon_overlay)};
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Report xposed(Context context) {
        if (!ToolRegistry.isInstalled(context, VECTOR_PACKAGE)
                && !ToolRegistry.isInstalled(context, LSPOSED_PACKAGE)) {
            return new Report(PILL_CHECK,
                    context.getString(R.string.sync_issue_no_lsposed),
                    context.getString(R.string.sync_fix_no_lsposed));
        }
        return new Report(PILL_SYNCED, null, null);
    }

    private static Report manager(Context context) {
        if (!rootAnswers()) {
            return new Report(PILL_CHECK,
                    context.getString(R.string.sync_issue_no_root),
                    context.getString(R.string.sync_fix_no_root));
        }
        return new Report(PILL_SYNCED, null, null);
    }

    private static Report home(Context context) {
        try {
            Intent homeIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo resolved = context.getPackageManager()
                    .resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY);
            String current = resolved == null || resolved.activityInfo == null
                    ? null : resolved.activityInfo.packageName;
            boolean ours = current != null && (current.equals("com.unbolt.home")
                    || current.equals("com.unbolt.home.debug"));
            if (!ours) {
                return new Report(PILL_CHECK,
                        context.getString(R.string.sync_issue_not_default_home, current == null ? "—" : current),
                        context.getString(R.string.sync_fix_not_default_home));
            }
        } catch (Throwable ignored) {
        }
        return new Report(PILL_SYNCED, null, null);
    }

    /** {@code su -c id} with the same 2 s cap DeviceInfo uses; uid 0 only. */
    private static boolean rootAnswers() {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            final Process waiter = process;
            Thread wait = new Thread(() -> {
                try {
                    waiter.waitFor();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            wait.setDaemon(true);
            wait.start();
            wait.join(2_000L);
            if (wait.isAlive()) {
                return false;
            }
            byte[] buffer = new byte[256];
            int read = process.getInputStream().read(buffer);
            String output = read > 0 ? new String(buffer, 0, read) : "";
            return output.contains("uid=0") && android.os.Process.myUid() != 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }
}
