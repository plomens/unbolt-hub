// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import org.junit.Test;
import static org.junit.Assert.*;

public class SuiteUpdateTest {

    @Test public void newerIsUpdateAvailable() {
        assertEquals(SuiteUpdate.State.UPDATE_AVAILABLE,
                new SuiteUpdate("hub", "Hub", "com.unbolt.hub", "0.17.2", "0.18.0").state());
    }

    @Test public void sameIsUpToDate() {
        assertEquals(SuiteUpdate.State.UP_TO_DATE,
                new SuiteUpdate("hub", "Hub", "com.unbolt.hub", "0.17.2", "0.17.2").state());
    }

    @Test public void newerInstalledIsUpToDate() {
        assertEquals(SuiteUpdate.State.UP_TO_DATE,
                new SuiteUpdate("hub", "Hub", "com.unbolt.hub", "0.17.3", "0.17.2").state());
    }

    @Test public void missingAppIsNotInstalled() {
        assertEquals(SuiteUpdate.State.NOT_INSTALLED,
                new SuiteUpdate("m", "Manager", "com.unbolt.manager", null, "1.1.44").state());
    }

    @Test public void noManifestEntryIsUnknown() {
        assertEquals(SuiteUpdate.State.UNKNOWN,
                new SuiteUpdate("x", "X", "com.x", "1.0", null).state());
    }

    @Test public void versionCompareIsNumericPerPart() {
        assertTrue(SuiteUpdate.compareVersions("0.9.9", "0.9.43") < 0);
        assertTrue(SuiteUpdate.compareVersions("1.1.44", "1.1.9") > 0);
        assertEquals(0, SuiteUpdate.compareVersions("1.0", "1.0.0"));
    }
}
