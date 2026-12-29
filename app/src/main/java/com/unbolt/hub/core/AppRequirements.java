// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What each suite app still needs before it can do its job: a permission, a special
 * access, the launcher role, or root. Tools renders one chip per requirement so the
 * panel answers "is this app actually set up?" without opening five apps.
 *
 * Every check is a real query against the system; anything unreadable is reported as
 * granted so the panel never cries wolf.
 */
public final class AppRequirements {

    public static final class Req {
        public final String label;
        public final boolean granted;
        public final Intent fix;

        Req(String label, boolean granted, Intent fix) {
            this.label = label;
            this.granted = granted;
            this.fix = fix;
        }
    }

    private static final String PKG_MANAGER = "com.unbolt.manager";
    private static final String PKG_DEV = "com.unbolt.dev";
    private static final String PKG_UNPAQ = "com.unbolt.unpaq";
    private static final String PKG_HOME = "com.unbolt.home";
    private static final String PKG_POLYQON = "com.polyqon.app";
    private static final String PKG_LSPOSED = "org.lsposed.manager";
    /** Vector — the maintained LSPosed fork (Matrix). This is what people run now. */
    private static final String PKG_VECTOR = "org.matrix.vector.manager";

    private static Boolean rootCache;

    private AppRequirements() {
    }

    /** Everything the given package needs, in a stable order. Empty for desktop tools. */
    public static List<Req> forPackage(Context context, String pkg) {
        if (pkg == null) {
            return Collections.emptyList();
        }
        List<Req> out = new ArrayList<>();
        switch (pkg) {
            case PKG_MANAGER:
                addAllFiles(context, pkg, out);
                addNotifications(context, pkg, out);
                addRoot(context, out);
                break;
            case PKG_DEV:
                addAllFiles(context, pkg, out);
                addRoot(context, out);
                break;
            case PKG_UNPAQ:
                addAllFiles(context, pkg, out);
                break;
            case PKG_HOME:
                addDefaultHome(context, out);
                addNotifications(context, pkg, out);
                addBattery(context, pkg, out);
                break;
            case PKG_POLYQON:
                addOverlay(context, pkg, out);
                addAdmin(context, pkg, out);
                addBattery(context, pkg, out);
                break;
            case "com.polyqon.xposed":
                addLsposed(context, out);
                break;
            default:
                addNotifications(context, pkg, out);
                break;
        }
        return out;
    }

    /** "3/4 ready" for the card, or null when there is nothing to say. */
    public static String summary(List<Req> reqs) {
        if (reqs == null || reqs.isEmpty()) {
            return null;
        }
        int ok = 0;
        for (Req r : reqs) {
            if (r.granted) {
                ok++;
            }
        }
        return ok + "/" + reqs.size();
    }

    /** True when every requirement is satisfied. */
    public static boolean allGranted(List<Req> reqs) {
        if (reqs == null) {
            return true;
        }
        for (Req r : reqs) {
            if (!r.granted) {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- checks

    private static void addAllFiles(Context context, String pkg, List<Req> out) {
        boolean granted = true;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                granted = Environment.isExternalStorageManager()
                        || appOpAllowed(context, pkg, "android:manage_external_storage");
            } else {
                granted = context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        == PackageManager.PERMISSION_GRANTED;
            }
        } catch (Throwable ignored) {
        }
        out.add(new Req("All files", granted, granted ? null : allFilesIntent(context, pkg)));
    }

    private static void addNotifications(Context context, String pkg, List<Req> out) {
        boolean granted = true;
        try {
            if (pkg.equals(context.getPackageName())) {
                NotificationManager nm =
                        (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
                granted = nm == null || nm.areNotificationsEnabled();
            } else {
                granted = appOpAllowed(context, pkg, "android:post_notification");
            }
        } catch (Throwable ignored) {
        }
        out.add(new Req("Notifications", granted, granted ? null : notificationIntent(context, pkg)));
    }

    private static void addBattery(Context context, String pkg, List<Req> out) {
        boolean granted = true;
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            granted = pm != null && pm.isIgnoringBatteryOptimizations(pkg);
        } catch (Throwable ignored) {
        }
        out.add(new Req("Unrestricted battery", granted, granted ? null : batteryIntent(context, pkg)));
    }

    private static void addOverlay(Context context, String pkg, List<Req> out) {
        boolean granted = true;
        try {
            granted = Settings.canDrawOverlays(context)
                    || appOpAllowed(context, pkg, AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW);
        } catch (Throwable ignored) {
        }
        out.add(new Req("Draw over apps", granted, granted ? null : overlayIntent(context, pkg)));
    }

    private static void addAdmin(Context context, String pkg, List<Req> out) {
        boolean granted = true;
        try {
            DevicePolicyManager dpm =
                    (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName admin = ComponentName.unflattenFromString(pkg + "/.PolyQonAdmin");
            granted = dpm == null || admin == null || dpm.isAdminActive(admin);
        } catch (Throwable ignored) {
        }
        out.add(new Req("Device admin", granted, granted ? null : detailsIntent(context, pkg)));
    }

    private static void addDefaultHome(Context context, List<Req> out) {
        boolean granted = false;
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = context.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            granted = ri != null && ri.activityInfo != null
                    && PKG_HOME.equals(ri.activityInfo.packageName);
        } catch (Throwable ignored) {
        }
        Intent fix = null;
        if (!granted) {
            fix = new Intent(Settings.ACTION_HOME_SETTINGS);
            fix.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        out.add(new Req("Default launcher", granted, fix));
    }

    private static void addLsposed(Context context, List<Req> out) {
        boolean vector = isInstalled(context, PKG_VECTOR);
        boolean granted = vector || isInstalled(context, PKG_LSPOSED);
        // Name the framework that is actually there; "Vector" is the current fork,
        // plain LSPosed is the legacy one.
        String label = vector ? "Vector" : "LSPosed";
        out.add(new Req(label, granted, granted ? null : detailsIntent(context, PKG_LSPOSED)));
    }

    /** Root is a device fact, not a per-app grant; probe once per session. */
    private static void addRoot(Context context, List<Req> out) {
        if (rootCache == null) {
            rootCache = probeRoot();
        }
        Intent fix = null;
        if (!rootCache) {
            fix = detailsIntent(context, PKG_MANAGER);
        }
        out.add(new Req("Root", rootCache, fix));
    }

    private static boolean probeRoot() {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
            java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null && sb.length() < 400) {
                sb.append(line);
            }
            br.close();
            p.waitFor();
            return sb.toString().contains("uid=0");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean appOpAllowed(Context context, String pkg, String op) {
        try {
            AppOpsManager ops = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) {
                return true;
            }
            int uid = context.getPackageManager().getPackageInfo(pkg, 0).applicationInfo.uid;
            int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? ops.unsafeCheckOpNoThrow(op, uid, pkg)
                    : ops.checkOpNoThrow(op, uid, pkg);
            return mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT;
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static boolean isInstalled(Context context, String pkg) {
        try {
            context.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ---------------------------------------------------------------- intents

    private static Intent allFilesIntent(Context context, String pkg) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return i;
        }
        return detailsIntent(context, pkg);
    }

    private static Intent notificationIntent(Context context, String pkg) {
        Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, pkg);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    private static Intent batteryIntent(Context context, String pkg) {
        Intent i = new Intent("android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
                Uri.parse("package:" + pkg));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    private static Intent overlayIntent(Context context, String pkg) {
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + pkg));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    private static Intent detailsIntent(Context context, String pkg) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    /** Chip colour: suite green when granted, amber when it needs attention. */
    public static int tint(boolean granted) {
        return granted ? Color.parseColor("#34D399") : Color.parseColor("#FBBF24");
    }
}
