// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VersionTest {

    @Test
    public void comparesNumericSegments() {
        assertTrue(Version.compare("0.10.0", "0.9.9") > 0);
        assertTrue(Version.compare("1.0", "1.0.0") == 0);
        assertTrue(Version.compare("2.0.1", "2.0.2") < 0);
    }

    @Test
    public void toleratesPrefixesAndNulls() {
        assertTrue(Version.compare("v0.5.0", "0.4.3") > 0);
        assertEquals(0, Version.compare(null, "0"));
        assertTrue(Version.compare("0.5.0-beta2", "0.5.0") >= 0);
    }

    @Test
    public void isNewerThanUsesTheSameRules() {
        assertTrue(Version.parse("0.5.0").isNewerThan("0.4.3"));
        assertTrue(!Version.parse("0.4.3").isNewerThan("0.5.0"));
    }
}
