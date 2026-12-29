// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.os.BatteryManager;

import java.util.Locale;

/**
 * Pure formatting/maths for the battery panel.
 *
 * <p>Kept free of Android framework calls beyond the {@link BatteryManager}
 * constants so it can be unit-tested on the JVM (see
 * {@code app/src/test/java/com/unbolt/hub/core/BatteryMathTest.java}).
 */
public final class BatteryMath {

    private BatteryMath() {
    }

    /** Battery health as a percentage of design capacity, or -1 when unknown. */
    public static int healthPercent(long designUah, long fullUah) {
        if (designUah <= 0 || fullUah <= 0 || fullUah > designUah * 2) {
            return -1;
        }
        long percent = Math.round(fullUah * 100.0 / designUah);
        if (percent <= 0 || percent > 200) {
            return -1;
        }
        return (int) percent;
    }

    /** "4,500 mAh" from a micro-amp-hour value; empty string when unknown. */
    public static String formatMah(long uah) {
        if (uah <= 0) {
            return "";
        }
        long mah = Math.round(uah / 1000.0);
        return String.format(Locale.US, "%,d mAh", mah);
    }

    /** "1,240 mA" from micro-amps; empty string when unknown. */
    public static String formatMilliAmps(long ua) {
        if (ua == 0) {
            return "";
        }
        long ma = Math.round(Math.abs(ua) / 1000.0);
        return String.format(Locale.US, "%,d mA", ma);
    }

    /** "5.1 W" from millivolts and micro-amps; empty string when unknown. */
    public static String formatWatts(int millivolts, long microAmps) {
        if (millivolts <= 0 || microAmps == 0) {
            return "";
        }
        double watts = (millivolts / 1000.0) * (Math.abs(microAmps) / 1_000_000.0);
        if (watts <= 0 || watts > 300) {
            return "";
        }
        return String.format(Locale.US, "%.1f W", watts);
    }

    /** "31.2 °C" from tenths of a degree (the BatteryManager extra unit). */
    public static String formatCelsius(int tenths) {
        if (tenths <= -1000 || tenths >= 1000) {
            return "";
        }
        return String.format(Locale.US, "%.1f °C", tenths / 10.0);
    }

    /** "4.12 V" from millivolts. */
    public static String formatVolts(int millivolts) {
        if (millivolts <= 0) {
            return "";
        }
        return String.format(Locale.US, "%.2f V", millivolts / 1000.0);
    }

    /** BatteryManager.EXTRA_HEALTH -> words. */
    public static String healthLabel(int health) {
        switch (health) {
            case BatteryManager.BATTERY_HEALTH_GOOD:
                return "Good";
            case BatteryManager.BATTERY_HEALTH_OVERHEAT:
                return "Overheating";
            case BatteryManager.BATTERY_HEALTH_DEAD:
                return "Dead";
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE:
                return "Over voltage";
            case BatteryManager.BATTERY_HEALTH_COLD:
                return "Cold";
            case BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE:
                return "Failure reported";
            default:
                return "Unknown";
        }
    }

    /** BatteryManager.EXTRA_STATUS -> words. */
    public static String statusLabel(int status) {
        switch (status) {
            case BatteryManager.BATTERY_STATUS_CHARGING:
                return "Charging";
            case BatteryManager.BATTERY_STATUS_DISCHARGING:
                return "Discharging";
            case BatteryManager.BATTERY_STATUS_FULL:
                return "Full";
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING:
                return "Not charging";
            default:
                return "Unknown";
        }
    }

    /** PowerManager thermal status -> words. */
    public static String thermalLabel(int status) {
        switch (status) {
            case 0:
                return "None";
            case 1:
                return "Light";
            case 2:
                return "Moderate";
            case 3:
                return "Severe";
            case 4:
                return "Critical";
            case 5:
                return "Emergency";
            case 6:
                return "Shutdown";
            default:
                return "Unknown";
        }
    }

    /**
     * "412 cycles", or "" when the build does not report a real count.
     *
     * <p>Zero means "not reported" on One UI — Samsung keeps the real figure in
     * {@code mSavedBatteryAsoc}/{@code mSavedBatteryUsage} and leaves the
     * broadcast at 0 — so showing "0 cycles" would be a lie.
     */
    public static String cycleLabel(int cycles) {
        if (cycles <= 0) {
            return "";
        }
        return String.format(Locale.US, "%,d cycles", cycles);
    }

    /** Plain-language verdict for a health percentage. */
    public static String healthVerdict(int percent) {
        if (percent < 0) {
            return "";
        }
        if (percent >= 90) {
            return "Healthy";
        }
        if (percent >= 80) {
            return "Normal wear";
        }
        if (percent >= 70) {
            return "Worn — plan a replacement";
        }
        return "Replace the battery";
    }
}
