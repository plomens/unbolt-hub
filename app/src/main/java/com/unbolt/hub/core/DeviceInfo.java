// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/** Snapshot of the device facts the Hub dashboard shows. All reads are on-device. */
public final class DeviceInfo {

    public final String manufacturer;
    public final String model;
    public final String device;
    public final String androidRelease;
    public final String oneUi;
    public final String buildId;
    public final String incremental;
    public final String securityPatch;
    public final String fingerprint;
    public final String abi;
    public final int sdk;

    public final Root root;
    public final Boot boot;

    public final long storageTotal;
    public final long storageFree;
    public final long memoryTotal;
    public final long memoryFree;
    public final int batteryPercent;
    public final boolean charging;

    public DeviceInfo(String manufacturer, String model, String device, String androidRelease,
                      String oneUi, String buildId, String incremental, String securityPatch,
                      String fingerprint, String abi, int sdk, Root root, Boot boot,
                      long storageTotal, long storageFree, long memoryTotal, long memoryFree,
                      int batteryPercent, boolean charging) {
        this.manufacturer = manufacturer;
        this.model = model;
        this.device = device;
        this.androidRelease = androidRelease;
        this.oneUi = oneUi;
        this.buildId = buildId;
        this.incremental = incremental;
        this.securityPatch = securityPatch;
        this.fingerprint = fingerprint;
        this.abi = abi;
        this.sdk = sdk;
        this.root = root;
        this.boot = boot;
        this.storageTotal = storageTotal;
        this.storageFree = storageFree;
        this.memoryTotal = memoryTotal;
        this.memoryFree = memoryFree;
        this.batteryPercent = batteryPercent;
        this.charging = charging;
    }

    public static DeviceInfo collect(Context context) {
        Map<String, String> props = SystemProps.readAll();

        String manufacturer = capitalize(Build.MANUFACTURER);
        String model = Build.MODEL == null ? "Unknown" : Build.MODEL;
        String device = Build.DEVICE == null ? "" : Build.DEVICE;
        String release = Build.VERSION.RELEASE == null ? "?" : Build.VERSION.RELEASE;
        int sdk = Build.VERSION.SDK_INT;
        String oneUi = parseOneUi(SystemProps.first(props, "ro.build.version.oneui", "ro.build.version.sem"));
        String buildId = nonEmpty(Build.DISPLAY, SystemProps.first(props, "ro.build.display.id"));
        String incremental = nonEmpty(Build.VERSION.INCREMENTAL, SystemProps.first(props, "ro.build.version.incremental"));
        String patch = Build.VERSION.SECURITY_PATCH == null ? "—" : Build.VERSION.SECURITY_PATCH;
        String fingerprint = Build.FINGERPRINT == null ? "—" : Build.FINGERPRINT;
        String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "—";

        long storageTotal = 0;
        long storageFree = 0;
        try {
            StatFs statFs = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            storageTotal = statFs.getTotalBytes();
            storageFree = statFs.getAvailableBytes();
        } catch (Throwable ignored) {
        }

        long memoryTotal = 0;
        long memoryFree = 0;
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager != null) {
                ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                manager.getMemoryInfo(info);
                memoryTotal = info.totalMem;
                memoryFree = info.availMem;
            }
        } catch (Throwable ignored) {
        }

        int battery = -1;
        boolean charging = false;
        try {
            BatteryManager batteryManager = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
            if (batteryManager != null) {
                battery = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            }
            Intent status = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (status != null) {
                int plugged = status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                int state = status.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                charging = plugged != 0
                        || state == BatteryManager.BATTERY_STATUS_CHARGING
                        || state == BatteryManager.BATTERY_STATUS_FULL;
            }
        } catch (Throwable ignored) {
        }

        return new DeviceInfo(manufacturer, model, device, release, oneUi, buildId, incremental,
                patch, fingerprint, abi, sdk, detectRoot(props), parseBoot(props),
                storageTotal, storageFree, memoryTotal, memoryFree, battery, charging);
    }

    /** Samsung encodes One UI as e.g. 80000 for 8.0; some builds expose 8.0 already. */
    public static String parseOneUi(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (value.matches("\\d{4,6}")) {
            try {
                int encoded = Integer.parseInt(value);
                int major = encoded / 10000;
                int minor = (encoded / 100) % 100;
                if (major > 0) {
                    return "One UI " + major + "." + minor;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (value.toLowerCase(Locale.US).startsWith("one ui")) {
            return value;
        }
        if (value.matches("\\d+(\\.\\d+)*")) {
            return "One UI " + value;
        }
        return value;
    }

    public static Boot parseBoot(Map<String, String> props) {
        String locked = props.get("ro.boot.flash.locked");
        String state = props.get("ro.boot.verifiedbootstate");
        String verity = props.get("ro.boot.veritymode");
        String warranty = props.get("ro.boot.warranty_bit");

        Boolean isLocked = null;
        if ("1".equals(locked)) {
            isLocked = Boolean.TRUE;
        } else if ("0".equals(locked)) {
            isLocked = Boolean.FALSE;
        } else if ("green".equalsIgnoreCase(state)) {
            isLocked = Boolean.TRUE;
        } else if ("orange".equalsIgnoreCase(state) || "yellow".equalsIgnoreCase(state)) {
            isLocked = Boolean.FALSE;
        }

        String label = isLocked == null ? "Unknown" : (isLocked ? "Locked" : "Unlocked");
        StringBuilder detail = new StringBuilder();
        if (state != null && !state.isEmpty()) {
            detail.append("verified boot ").append(state);
        }
        if (verity != null && !verity.isEmpty()) {
            if (detail.length() > 0) {
                detail.append(" · ");
            }
            detail.append("verity ").append(verity);
        }
        if (warranty != null && !warranty.isEmpty()) {
            if (detail.length() > 0) {
                detail.append(" · ");
            }
            detail.append("Knox warranty bit ").append(warranty);
        }
        return new Boot(label, detail.toString(), isLocked);
    }

    /**
     * Best-effort, unprivileged root check. Absence of evidence is reported as
     * "not detected", never as proof that the device is clean.
     */
    public static Root detectRoot(Map<String, String> props) {
        String[][] markers = {
                {"/data/adb/ksu", "KernelSU"},
                {"/data/adb/ksud", "KernelSU"},
                {"/data/adb/magisk", "Magisk"},
                {"/data/adb/ap", "APatch"},
                {"/data/adb/modules", "KernelSU / Magisk"}
        };
        for (String[] marker : markers) {
            if (new File(marker[0]).exists()) {
                return new Root(true, marker[1], marker[0]);
            }
        }
        // A su file on the system image is not proof of root: on a userdebug build it is
        // root:shell 0750 and an app cannot execute it. Ask for a root shell instead.
        if (canRunSu()) {
            return new Root(true, "su shell", "su -c id -> uid=0");
        }
        return new Root(false, null, null);
    }

    /** Runs `su -c id` with a 2 s cap; only a uid=0 answer counts as root. */
    private static boolean canRunSu() {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            // Process.waitFor(timeout) is API 26+; a daemon waiter works on 24/25 too.
            final Process waiter = process;
            Thread wait = new Thread(() -> {
                try {
                    waiter.waitFor();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }, "hub-su-wait");
            wait.setDaemon(true);
            wait.start();
            wait.join(2000);
            if (wait.isAlive()) {
                waiter.destroy();
                return false;
            }
            StringBuilder out = new StringBuilder();
            try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[256];
                int read;
                while ((read = in.read(buffer)) > 0 && out.length() < 512) {
                    out.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
                }
            }
            return out.indexOf("uid=0") >= 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (process != null) {
                try {
                    process.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public String summary() {
        StringBuilder text = new StringBuilder();
        text.append("Unbolt Hub device report\n");
        text.append("Device: ").append(manufacturer).append(' ').append(model).append('\n');
        text.append("Android: ").append(androidRelease).append(" (SDK ").append(sdk).append(')');
        if (oneUi != null) {
            text.append(" · ").append(oneUi);
        }
        text.append('\n');
        text.append("Build: ").append(buildId).append('\n');
        text.append("Security patch: ").append(securityPatch).append('\n');
        text.append("Fingerprint: ").append(fingerprint).append('\n');
        text.append("Root: ").append(root.detected ? "Detected (" + root.method + ")" : "Not detected").append('\n');
        text.append("Bootloader: ").append(boot.label);
        if (!boot.detail.isEmpty()) {
            text.append(" · ").append(boot.detail);
        }
        text.append('\n');
        text.append("Storage: ").append(Formatters.bytes(storageFree)).append(" free of ")
                .append(Formatters.bytes(storageTotal)).append('\n');
        text.append("Memory: ").append(Formatters.bytes(memoryFree)).append(" free of ")
                .append(Formatters.bytes(memoryTotal)).append('\n');
        text.append("Battery: ").append(batteryPercent < 0 ? "—" : batteryPercent + "%")
                .append(charging ? " (charging)" : "");
        return text.toString();
    }

    private static String capitalize(String value) {
        if (value == null || value.isEmpty()) {
            return "Unknown";
        }
        if (value.length() == 1) {
            return value.toUpperCase(Locale.US);
        }
        return value.substring(0, 1).toUpperCase(Locale.US) + value.substring(1);
    }

    private static String nonEmpty(String primary, String fallback) {
        if (primary != null && !primary.isEmpty()) {
            return primary;
        }
        if (fallback != null && !fallback.isEmpty()) {
            return fallback;
        }
        return "—";
    }

    public static final class Root {
        public final boolean detected;
        public final String method;
        public final String evidence;

        public Root(boolean detected, String method, String evidence) {
            this.detected = detected;
            this.method = method;
            this.evidence = evidence;
        }
    }

    public static final class Boot {
        public final String label;
        public final String detail;
        public final Boolean locked;

        public Boot(String label, String detail, Boolean locked) {
            this.label = label;
            this.detail = detail;
            this.locked = locked;
        }
    }
}
