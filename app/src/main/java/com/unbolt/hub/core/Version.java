// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import java.util.ArrayList;
import java.util.List;

/** Tiny dotted-version comparator. Missing segments count as zero. */
public final class Version implements Comparable<Version> {

    private final int[] parts;

    private Version(int[] parts) {
        this.parts = parts;
    }

    public static Version parse(String raw) {
        if (raw == null) {
            return new Version(new int[]{0});
        }
        List<Integer> numbers = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isDigit(c)) {
                if (current.length() < 9) {
                    current.append(c);
                }
            } else if (current.length() > 0) {
                numbers.add(Integer.parseInt(current.toString()));
                current.setLength(0);
                if (numbers.size() >= 4) {
                    break;
                }
            }
        }
        if (current.length() > 0 && numbers.size() < 4) {
            numbers.add(Integer.parseInt(current.toString()));
        }
        if (numbers.isEmpty()) {
            numbers.add(0);
        }
        int[] parsed = new int[numbers.size()];
        for (int i = 0; i < parsed.length; i++) {
            parsed[i] = numbers.get(i);
        }
        return new Version(parsed);
    }

    public static int compare(String left, String right) {
        return parse(left).compareTo(parse(right));
    }

    public boolean isNewerThan(String other) {
        return compareTo(parse(other)) > 0;
    }

    @Override
    public int compareTo(Version other) {
        int count = Math.max(parts.length, other.parts.length);
        for (int i = 0; i < count; i++) {
            int a = i < parts.length ? parts[i] : 0;
            int b = i < other.parts.length ? other.parts[i] : 0;
            if (a != b) {
                return a < b ? -1 : 1;
            }
        }
        return 0;
    }
}
