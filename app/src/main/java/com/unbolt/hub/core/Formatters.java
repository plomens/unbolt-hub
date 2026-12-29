// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Human-friendly number and time formatting used across the UI. */
public final class Formatters {

    private Formatters() {
    }

    public static String bytes(long value) {
        if (value < 0) {
            return "—";
        }
        if (value < 1024) {
            return value + " B";
        }
        double size = value;
        String[] units = {"KB", "MB", "GB", "TB", "PB"};
        int unit = -1;
        while (size >= 1024 && unit < units.length - 1) {
            size /= 1024;
            unit++;
        }
        String pattern = size >= 100 ? "%.0f %s" : size >= 10 ? "%.1f %s" : "%.2f %s";
        return String.format(Locale.US, pattern, size, units[unit]);
    }

    public static String relative(long timestamp, long now) {
        if (timestamp <= 0) {
            return "";
        }
        long delta = Math.max(0, now - timestamp);
        long seconds = delta / 1000;
        if (seconds < 60) {
            return "just now";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            return minutes + (minutes == 1 ? " min ago" : " mins ago");
        }
        long hours = minutes / 60;
        if (hours < 24) {
            return hours + (hours == 1 ? " hour ago" : " hours ago");
        }
        long days = hours / 24;
        if (days < 7) {
            return days + (days == 1 ? " day ago" : " days ago");
        }
        return new SimpleDateFormat("d MMM", Locale.getDefault()).format(new Date(timestamp));
    }

    public static String dateTime(long timestamp) {
        if (timestamp <= 0) {
            return "—";
        }
        return new SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(new Date(timestamp));
    }
}
