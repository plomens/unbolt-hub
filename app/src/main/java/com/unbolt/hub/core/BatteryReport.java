// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;

/**
 * Reads everything Android exposes about the battery without root.
 *
 * <p>Nothing here needs a permission: {@code ACTION_BATTERY_CHANGED} is a
 * sticky broadcast, {@link BatteryManager#getIntProperty} is free, cycle count
 * arrived in API 34, and the design/full capacity files are read on a
 * best-effort basis (Samsung exposes them on some builds and denies them on
 * others, so an unavailable value is reported as such rather than guessed).
 */
public final class BatteryReport {

    public final int levelPercent;
    public final int status;
    public final int health;
    public final int temperatureTenths;
    public final int voltageMv;
    public final long currentUa;
    public final long chargeCounterUah;
    public final int cycleCount;
    public final int thermalStatus;
    public final float thermalHeadroom;
    public final long designUah;
    public final long fullUah;

    private BatteryReport(int levelPercent, int status, int health, int temperatureTenths,
                          int voltageMv, long currentUa, long chargeCounterUah, int cycleCount,
                          int thermalStatus, float thermalHeadroom, long designUah, long fullUah) {
        this.levelPercent = levelPercent;
        this.status = status;
        this.health = health;
        this.temperatureTenths = temperatureTenths;
        this.voltageMv = voltageMv;
        this.currentUa = currentUa;
        this.chargeCounterUah = chargeCounterUah;
        this.cycleCount = cycleCount;
        this.thermalStatus = thermalStatus;
        this.thermalHeadroom = thermalHeadroom;
        this.designUah = designUah;
        this.fullUah = fullUah;
    }

    public static BatteryReport collect(Context context) {
        int level = -1;
        int status = -1;
        int health = -1;
        int temperature = Integer.MIN_VALUE;
        int voltage = 0;
        long current = 0;
        long counter = 0;
        int cycles = -1;

        try {
            BatteryManager manager = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
            if (manager != null) {
                level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                current = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                counter = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
            }
        } catch (Throwable ignored) {
        }

        try {
            Intent intent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (intent != null) {
                if (level < 0) {
                    int raw = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    if (raw >= 0 && scale > 0) {
                        level = Math.round(raw * 100f / scale);
                    }
                }
                status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1);
                temperature = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
                if (Build.VERSION.SDK_INT >= 34) {
                    cycles = intent.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1);
                }
            }
        } catch (Throwable ignored) {
        }

        int thermalStatus = -1;
        float headroom = Float.NaN;
        try {
            PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (power != null) {
                if (Build.VERSION.SDK_INT >= 29) {
                    thermalStatus = power.getCurrentThermalStatus();
                }
                if (Build.VERSION.SDK_INT >= 30) {
                    headroom = power.getThermalHeadroom(10);
                }
            }
        } catch (Throwable ignored) {
        }

        long design = readSysfsMicroAmps("/sys/class/power_supply/battery/charge_full_design");
        long full = readCellFullUah();
        if (full <= 0) {
            full = readSysfsMicroAmps("/sys/class/power_supply/battery/charge_full");
        }
        // One UI reports charge_full == design until the fuel gauge has learned
        // the real capacity, which would show a false 100 %. When the pack
        // exposes per-cell representative capacity, trust that instead.
        if (full > 0 && design > 0 && full == design) {
            long cells = readCellFullUah();
            if (cells > 0) {
                full = cells;
            }
        }

        return new BatteryReport(level, status, health, temperature, voltage, current, counter,
                cycles, thermalStatus, headroom, design, full);
    }

    /**
     * Sysfs capacity files are in micro-amp-hours on most Samsung kernels and in
     * milli-amp-hours on a few; anything implausible is rejected rather than
     * scaled, because a wrong health number is worse than no number.
     */
    static long readSysfsMicroAmps(String path) {
        long raw = readLong(path);
        if (raw <= 0) {
            return 0;
        }
        // 1,000 mAh .. 30,000 mAh expressed in uAh.
        if (raw >= 1_000_000L && raw <= 30_000_000L) {
            return raw;
        }
        // The same range expressed in mAh.
        if (raw >= 1_000L && raw <= 30_000L) {
            return raw * 1000L;
        }
        return 0;
    }

    /**
     * Samsung folds report a representative full capacity per cell in mAh
     * ({@code batt_main_fullcaprep} / {@code batt_sub_fullcaprep}). The pack
     * capacity is their sum. Returns 0 when the files are absent or the sum is
     * implausible.
     */
    static long readCellFullUah() {
        long main = readLong("/sys/class/power_supply/battery/batt_main_fullcaprep");
        long sub = readLong("/sys/class/power_supply/battery/batt_sub_fullcaprep");
        long totalMah = (main > 0 ? main : 0) + (sub > 0 ? sub : 0);
        if (totalMah >= 1_000 && totalMah <= 30_000) {
            return totalMah * 1000L;
        }
        return 0;
    }

    static long readLong(String path) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader(path));
            String line = reader.readLine();
            if (line == null) {
                return 0;
            }
            return Long.parseLong(line.trim());
        } catch (Throwable ignored) {
            return 0;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Health percentage of design capacity, or -1 when the kernel hides it. */
    public int healthPercent() {
        return BatteryMath.healthPercent(designUah, fullUah);
    }

    /** One-paragraph report used by Copy info / Share. */
    public String summary() {
        StringBuilder out = new StringBuilder();
        out.append("Battery: ");
        out.append(levelPercent >= 0 ? levelPercent + "%" : "unknown level");
        String statusText = BatteryMath.statusLabel(status);
        if (!statusText.isEmpty()) {
            out.append(" · ").append(statusText);
        }
        String healthText = BatteryMath.healthLabel(health);
        if (!healthText.isEmpty()) {
            out.append(" · ").append(healthText);
        }
        int percent = healthPercent();
        if (percent >= 0) {
            out.append(String.format(Locale.US, " · %d%% of design capacity (%s)",
                    percent, BatteryMath.healthVerdict(percent)));
        }
        String cycles = BatteryMath.cycleLabel(cycleCount);
        if (!cycles.isEmpty()) {
            out.append(" · ").append(cycles);
        }
        String temp = BatteryMath.formatCelsius(temperatureTenths);
        if (!temp.isEmpty()) {
            out.append(" · ").append(temp);
        }
        if (thermalStatus >= 0) {
            out.append(" · thermal ").append(BatteryMath.thermalLabel(thermalStatus));
        }
        return out.toString();
    }
}
