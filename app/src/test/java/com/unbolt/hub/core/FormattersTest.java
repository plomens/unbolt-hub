// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class FormattersTest {

    @Test
    public void formatsBytes() {
        assertEquals("512 B", Formatters.bytes(512));
        assertEquals("1.00 KB", Formatters.bytes(1024));
        assertEquals("1.50 MB", Formatters.bytes(1024L * 1024L * 3 / 2));
        assertEquals("2.00 GB", Formatters.bytes(2L * 1024 * 1024 * 1024));
    }

    @Test
    public void formatsRelativeTime() {
        long now = 1_000_000_000L;
        assertEquals("just now", Formatters.relative(now - 5_000, now));
        assertEquals("2 mins ago", Formatters.relative(now - 120_000, now));
        assertEquals("3 hours ago", Formatters.relative(now - 3 * 3600_000L, now));
        assertEquals("2 days ago", Formatters.relative(now - 2 * 86_400_000L, now));
        assertEquals("", Formatters.relative(0, now));
    }
}
