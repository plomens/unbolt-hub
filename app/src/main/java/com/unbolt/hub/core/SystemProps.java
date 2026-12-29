// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Reads Android system properties without root.
 *
 * <p>The hidden {@code android.os.SystemProperties} class is blocked by hidden-API
 * enforcement on modern releases, so the platform {@code getprop} tool is used
 * instead. It is read-only and returns quickly; callers run it off the main thread.
 */
public final class SystemProps {

    private SystemProps() {
    }

    public static Map<String, String> readAll() {
        Map<String, String> values = new HashMap<>();
        Process process = null;
        try {
            process = new ProcessBuilder("getprop").redirectErrorStream(true).start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    // Format: [key]: [value]
                    if (!line.startsWith("[") || !line.endsWith("]")) {
                        continue;
                    }
                    int split = line.indexOf("]: [");
                    if (split <= 1) {
                        continue;
                    }
                    String key = line.substring(1, split);
                    String value = line.substring(split + 4, line.length() - 1);
                    values.put(key, value);
                }
            }
            // getprop closes stdout when finished; waitFor() is safe here and
            // avoids the API 26 waitFor(timeout) overload (minSdk is 24).
            process.waitFor();
        } catch (Throwable ignored) {
            // Non-fatal: callers fall back to Build.* values.
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
        return values;
    }

    public static String first(Map<String, String> values, String... keys) {
        for (String key : keys) {
            String value = values.get(key);
            if (value != null && !value.trim().isEmpty() && !"unknown".equalsIgnoreCase(value)) {
                return value.trim();
            }
        }
        return null;
    }
}
