// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import org.junit.Test;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.*;

public class SuiteManifestTest {

    private static final String JSON = "{\"schema\":3,\"tools\":{"
            + "\"unbolt-hub\":{\"version\":\"0.18.0\"},"
            + "\"unbolt-manager\":{\"version\":\"1.1.44\"},"
            + "\"polyqon-app\":{\"version\":\"0.9.301\"},"
            + "\"polyqon-qt\":{\"version\":\"3.4.22\"}}}";

    @Test public void buildsRowsForAndroidProductsOnly() {
        Map<String, String> inst = new HashMap<>();
        inst.put("com.unbolt.hub", "0.17.2");
        inst.put("com.unbolt.manager", "1.1.44");
        List<SuiteUpdate> rows = SuiteManifest.parse(JSON, inst);
        assertEquals(3, rows.size());                       // polyqon-qt skipped
        // JSONObject key order is not guaranteed, so look rows up by id.
        assertEquals(SuiteUpdate.State.UPDATE_AVAILABLE, byId(rows, "unbolt-hub").state());
        assertEquals(SuiteUpdate.State.UP_TO_DATE, byId(rows, "unbolt-manager").state());
    }

    @Test public void missingInstalledIsNotInstalled() {
        List<SuiteUpdate> rows = SuiteManifest.parse(JSON, new HashMap<>());
        assertEquals(SuiteUpdate.State.NOT_INSTALLED, byId(rows, "polyqon-app").state());
    }

    private static SuiteUpdate byId(List<SuiteUpdate> rows, String id) {
        for (SuiteUpdate r : rows) if (r.id.equals(id)) return r;
        throw new AssertionError("no row " + id);
    }

    @Test public void garbageYieldsNoRows() {
        assertTrue(SuiteManifest.parse("not json", new HashMap<>()).isEmpty());
        assertTrue(SuiteManifest.parse("", null).isEmpty());
        assertTrue(SuiteManifest.parse("{\"schema\":3}", null).isEmpty());
    }
}
