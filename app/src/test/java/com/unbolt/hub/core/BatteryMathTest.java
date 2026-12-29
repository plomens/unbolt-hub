// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.os.BatteryManager;

import org.junit.Test;

public class BatteryMathTest {

    private static final long DESIGN_5000 = 5_000_000L;   // 5000 mAh in uAh
    private static final long FULL_4400 = 4_400_000L;     // 88 %

    @Test
    public void healthPercentFromDesignAndFull() {
        assertEquals(88, BatteryMath.healthPercent(DESIGN_5000, FULL_4400));
    }

    @Test
    public void healthPercentRejectsUnknownValues() {
        assertEquals(-1, BatteryMath.healthPercent(0, FULL_4400));
        assertEquals(-1, BatteryMath.healthPercent(DESIGN_5000, 0));
        // A "full" larger than twice the design is a unit mistake, not a battery.
        assertEquals(-1, BatteryMath.healthPercent(DESIGN_5000, 12_000_000L));
    }

    @Test
    public void healthVerdicts() {
        assertEquals("Healthy", BatteryMath.healthVerdict(96));
        assertEquals("Normal wear", BatteryMath.healthVerdict(84));
        assertEquals("Worn — plan a replacement", BatteryMath.healthVerdict(74));
        assertEquals("Replace the battery", BatteryMath.healthVerdict(61));
        assertEquals("", BatteryMath.healthVerdict(-1));
    }

    @Test
    public void formatsMahWithThousands() {
        assertEquals("4,400 mAh", BatteryMath.formatMah(FULL_4400));
        assertEquals("", BatteryMath.formatMah(0));
    }

    @Test
    public void formatsCurrentSignAgnostically() {
        assertEquals("1,240 mA", BatteryMath.formatMilliAmps(1_240_000L));
        assertEquals("1,240 mA", BatteryMath.formatMilliAmps(-1_240_000L));
        assertEquals("", BatteryMath.formatMilliAmps(0));
    }

    @Test
    public void computesWatts() {
        // 4.12 V * 1.24 A = 5.1088 W
        assertEquals("5.1 W", BatteryMath.formatWatts(4120, 1_240_000L));
        assertEquals("", BatteryMath.formatWatts(0, 1_000_000L));
        assertEquals("", BatteryMath.formatWatts(4120, 0));
    }

    @Test
    public void formatsTemperatureAndVoltage() {
        assertEquals("31.2 °C", BatteryMath.formatCelsius(312));
        assertEquals("", BatteryMath.formatCelsius(Integer.MIN_VALUE));
        assertEquals("4.12 V", BatteryMath.formatVolts(4120));
        assertEquals("", BatteryMath.formatVolts(0));
    }

    @Test
    public void labelsHealthStatusAndThermal() {
        assertEquals("Good", BatteryMath.healthLabel(BatteryManager.BATTERY_HEALTH_GOOD));
        assertEquals("Overheating", BatteryMath.healthLabel(BatteryManager.BATTERY_HEALTH_OVERHEAT));
        assertEquals("Unknown", BatteryMath.healthLabel(-1));
        assertEquals("Charging", BatteryMath.statusLabel(BatteryManager.BATTERY_STATUS_CHARGING));
        assertEquals("Discharging", BatteryMath.statusLabel(BatteryManager.BATTERY_STATUS_DISCHARGING));
        assertEquals("Moderate", BatteryMath.thermalLabel(2));
        assertEquals("None", BatteryMath.thermalLabel(0));
    }

    @Test
    public void cycleLabels() {
        assertEquals("412 cycles", BatteryMath.cycleLabel(412));
        assertEquals("1,204 cycles", BatteryMath.cycleLabel(1204));
        // One UI leaves the broadcast at 0 rather than reporting a real count,
        // so zero must read as "unknown", not as "0 cycles".
        assertEquals("", BatteryMath.cycleLabel(0));
        assertEquals("", BatteryMath.cycleLabel(-1));
    }

    @Test
    public void cellCapacitiesSumIntoPackCapacity() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("cells").toFile();
        // Fold 6 is a dual-cell pack: 1846 + 2207 mAh against a 4400 mAh design.
        java.nio.file.Files.write(new java.io.File(dir, "batt_main_fullcaprep").toPath(),
                "1846\n".getBytes());
        java.nio.file.Files.write(new java.io.File(dir, "batt_sub_fullcaprep").toPath(),
                "2207\n".getBytes());
        long main = BatteryReport.readLong(new java.io.File(dir, "batt_main_fullcaprep").getAbsolutePath());
        long sub = BatteryReport.readLong(new java.io.File(dir, "batt_sub_fullcaprep").getAbsolutePath());
        long packUah = (main + sub) * 1000L;
        assertEquals(4_053_000L, packUah);
        assertEquals(92, BatteryMath.healthPercent(4_400_000L, packUah));
    }

    @Test
    public void sysfsValuesAreSanitised() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("battery").toFile();
        // uAh as written by most Samsung kernels
        java.io.File uah = new java.io.File(dir, "charge_full_design");
        java.nio.file.Files.write(uah.toPath(), "5000000\n".getBytes());
        assertEquals(5_000_000L, BatteryReport.readSysfsMicroAmps(uah.getAbsolutePath()));

        // a few kernels expose mAh instead — scale it, do not take it literally
        java.io.File mah = new java.io.File(dir, "charge_full");
        java.nio.file.Files.write(mah.toPath(), "4400\n".getBytes());
        assertEquals(4_400_000L, BatteryReport.readSysfsMicroAmps(mah.getAbsolutePath()));

        // implausible values are rejected rather than guessed
        java.io.File junk = new java.io.File(dir, "junk");
        java.nio.file.Files.write(junk.toPath(), "42\n".getBytes());
        assertEquals(0, BatteryReport.readSysfsMicroAmps(junk.getAbsolutePath()));

        // missing file must be zero, never a guess
        assertEquals(0, BatteryReport.readSysfsMicroAmps("/nonexistent/battery/charge_full"));
    }
}
