// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;

import com.unbolt.hub.R;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Metadata for the hardware toys shown in the Playground. */
public final class Toy {

    public static final String MAZE = "maze";
    public static final String FIELD = "field";
    public static final String PULSE = "pulse";
    public static final String BUZZ = "buzz";
    public static final String GRAVITY = "gravity";
    public static final String REACTION = "reaction";
    public static final String RHYTHM = "rhythm";
    public static final String PLASMA = "plasma";
    public static final String SAND = "sand";

    public final String id;
    public final String name;
    public final String tagline;
    public final String sensor;
    public final int colour;
    public final int icon;

    private Toy(String id, String name, String tagline, String sensor, int colour, int icon) {
        this.id = id;
        this.name = name;
        this.tagline = tagline;
        this.sensor = sensor;
        this.colour = colour;
        this.icon = icon;
    }

    public static List<Toy> all() {
        return Collections.unmodifiableList(Arrays.asList(
                new Toy(MAZE, "Tilt Maze", "Roll a ball through a tiny maze.",
                        "motion sensor", 0xFF30D158, R.drawable.ic_toy_maze),
                new Toy(FIELD, "Field", "See the magnets hiding around you.",
                        "magnetic sensor", 0xFF35C9F0, R.drawable.ic_toy_field),
                new Toy(PULSE, "Pulse", "Read the rhythm in your fingertip.",
                        "camera + torch", 0xFFFF6A3D, R.drawable.ic_toy_pulse),
                new Toy(BUZZ, "Buzz", "Build a pattern you can feel.",
                        "vibration motor", 0xFFFFB84D, R.drawable.ic_toy_buzz),
                new Toy(GRAVITY, "Gravity", "Throw glowing orbs around a tiny gravity well.",
                        "motion + rotation", 0xFF8B5CF6, R.drawable.ic_toy_gravity),
                new Toy(REACTION, "Reaction", "Measure how fast your thumb really is.",
                        "touch screen", 0xFFFF453A, R.drawable.ic_toy_reaction),
                new Toy(RHYTHM, "Rhythm", "Repeat a pattern that keeps growing.",
                        "touch + audio cue", 0xFFB083FF, R.drawable.ic_toy_rhythm),
                new Toy(PLASMA, "Plasma", "Pull the cloud with your finger, then fire it.",
                        "touch screen", 0xFF35C9F0, R.drawable.ic_toy_plasma),
                new Toy(SAND, "Sandbox", "Pour grains, pile them up, wipe them away.",
                        "touch screen", 0xFFE8C98A, R.drawable.ic_toy_sand)
        ));
    }

    public static Toy byId(String id) {
        for (Toy toy : all()) {
            if (toy.id.equals(id)) {
                return toy;
            }
        }
        return null;
    }

    public static boolean available(Context context, String id) {
        if (MAZE.equals(id) || GRAVITY.equals(id)) {
            SensorManager manager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
            return manager != null && manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null;
        }
        if (FIELD.equals(id)) {
            SensorManager manager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
            return manager != null && manager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null;
        }
        if (PULSE.equals(id)) {
            return hasRearFlash(context);
        }
        if (BUZZ.equals(id)) {
            return Haptics.hasVibrator(context);
        }
        if (REACTION.equals(id) || RHYTHM.equals(id)
                || PLASMA.equals(id) || SAND.equals(id)) {
            // pure touch and timers
            return true;
        }
        return false;
    }

    private static boolean hasRearFlash(Context context) {
        if (!context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)) {
            return false;
        }
        CameraManager manager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        if (manager == null) {
            return false;
        }
        try {
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics characteristics = manager.getCameraCharacteristics(id);
                Boolean flash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                if (flash != null && flash && facing != null
                        && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** Short reason shown on a card when this phone cannot run the toy. */
    public static int unavailableLabel(String id) {
        if (MAZE.equals(id)) {
            return R.string.toy_no_accelerometer;
        }
        if (FIELD.equals(id)) {
            return R.string.toy_no_magnetometer;
        }
        if (PULSE.equals(id)) {
            return R.string.toy_no_flash;
        }
        if (BUZZ.equals(id)) {
            return R.string.toy_no_vibrator;
        }
        if (GRAVITY.equals(id)) {
            return R.string.toy_no_accelerometer;
        }
        if (REACTION.equals(id) || RHYTHM.equals(id)) {
            return R.string.playground_unavailable;
        }
        return R.string.playground_unavailable;
    }

    /** A short, honest hardware summary for the Playground header. */
    public static String sensorSummary(Context context) {
        SensorManager manager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        int count = manager == null ? 0 : manager.getSensorList(Sensor.TYPE_ALL).size();
        if (count == 0) {
            return "No sensor channels reported on this phone.";
        }
        return count + (count == 1 ? " sensor detected on this phone." : " sensors detected on this phone.");
    }
}
