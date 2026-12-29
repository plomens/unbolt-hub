// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class RepoIndexTest {

    private static final String REPO = "{\"schema\":1,\"name\":\"Mine\",\"modules\":["
            + "{\"id\":\"a.mod\",\"name\":\"A\",\"summary\":\"s\",\"releases\":["
            + "{\"version\":\"1.0\",\"versionCode\":10,\"downloadUrl\":\"https://x/a.apk\",\"sha256\":\"aa\"},"
            + "{\"version\":\"1.1\",\"versionCode\":11,\"downloadUrl\":\"https://x/b.apk\",\"sha256\":\"bb\"}]},"
            + "{\"id\":\"b.mod\",\"name\":\"B\",\"releases\":["
            + "{\"version\":\"2.0\",\"versionCode\":20,\"downloadUrl\":\"https://x/c.apk\"}]}]}";

    @Test public void parsesModulesAndPicksHighestVersionCode() {
        List<RepoIndex.Module> m = RepoIndex.parse("mine", REPO);
        assertEquals(2, m.size());
        RepoIndex.Module a = m.get(0);
        assertEquals("a.mod", a.id);
        assertEquals(11, a.latest().versionCode);
        assertEquals("mine", a.repo);
    }

    @Test public void releaseWithoutShaIsNotInstallable() {
        List<RepoIndex.Module> m = RepoIndex.parse("mine", REPO);
        RepoIndex.Module b = m.get(1);
        assertFalse(b.latest().installable());     // no sha256
        assertTrue(m.get(0).latest().installable());
    }

    @Test public void garbageAndEmptyYieldNothing() {
        assertTrue(RepoIndex.parse("x", "not json").isEmpty());
        assertTrue(RepoIndex.parse("x", "").isEmpty());
        assertTrue(RepoIndex.parse("x", "{\"schema\":1}").isEmpty());
    }

    @Test public void mergeKeepsHighestAndItsSource() {
        List<RepoIndex.Module> official = RepoIndex.parse("official",
                "{\"modules\":[{\"id\":\"a.mod\",\"releases\":[{\"version\":\"1.0\",\"versionCode\":10,"
                        + "\"downloadUrl\":\"https://x/o.apk\",\"sha256\":\"aa\"}]}]}");
        List<RepoIndex.Module> mine = RepoIndex.parse("mine", REPO);
        List<RepoIndex.Module> merged = RepoIndex.merge(Arrays.asList(official, mine));
        assertEquals(2, merged.size());
        RepoIndex.Module a = merged.get(0).id.equals("a.mod") ? merged.get(0) : merged.get(1);
        assertEquals("mine", a.repo);              // mine is newer (11 > 10)
        assertEquals(11, a.latest().versionCode);
    }

    @Test public void mergeHandlesEmptySources() {
        assertTrue(RepoIndex.merge(Collections.emptyList()).isEmpty());
        assertTrue(RepoIndex.merge(Arrays.asList(null, Collections.emptyList())).isEmpty());
    }
}
