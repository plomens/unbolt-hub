// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class UpdateRepositoryTest {

    private static final String JSON = "{"
            + "\"schema\":2,"
            + "\"updated\":\"2026-10-29T00:00:00Z\","
            + "\"tools\":{"
            + "\"unbolt-hub\":{\"version\":\"0.5.0\",\"notes\":\"Hub\",\"apk\":\"/downloads/UnboltHub.apk\",\"apkVersion\":\"0.5.0\"},"
            + "\"rootforge\":{\"version\":\"2.3.0\",\"notes\":\"Desktop\",\"deb\":\"downloads/rootforge.deb\"},"
            + "\"polyqon\":{\"version\":\"0.3\",\"notes\":\"Theme\",\"apk\":\"https://example.com/polyqon.apk\",\"apkVersion\":\"0.3\"}"
            + "}}";

    @Test
    public void parsesKnownToolsInDisplayOrder() {
        List<UpdateRepository.ToolUpdate> tools = UpdateRepository.parse(JSON, "https://site.test");
        assertEquals(3, tools.size());
        assertEquals("Unbolt Hub", tools.get(0).name);
        assertEquals("RootForge", tools.get(1).name);
        assertEquals("PolyQon", tools.get(2).name);
    }

    @Test
    public void resolvesRelativeUrlsAndRejectsUnpinnedHosts() {
        List<UpdateRepository.ToolUpdate> tools = UpdateRepository.parse(JSON, "https://site.test");
        assertEquals("https://site.test/downloads/UnboltHub.apk", tools.get(0).apkUrl);
        assertEquals("https://site.test/downloads/rootforge.deb", tools.get(1).debUrl);
        // example.com is not a pinned download host.
        assertNull(tools.get(2).apkUrl);
        assertNull(tools.get(1).apkUrl);
    }

    @Test
    public void acceptsPinnedHttpsAndRejectsPlainHttp() {
        String json = "{\"tools\":{"
                + "\"orbit\":{\"version\":\"2.1.2\",\"deb\":\"https://codeberg.org/getbacktoyahroots/orbit/archive/v2.1.2.tar.gz\"},"
                + "\"rootforge\":{\"version\":\"2.4.3\",\"deb\":\"http://codeberg.org/x.deb\"}}}";
        List<UpdateRepository.ToolUpdate> tools = UpdateRepository.parse(json, "https://site.test");
        assertNull(tools.get(0).debUrl);
        assertEquals("https://codeberg.org/getbacktoyahroots/orbit/archive/v2.1.2.tar.gz", tools.get(1).debUrl);
    }

    @Test
    public void survivesBrokenJson() {
        assertTrue(UpdateRepository.parse("{not json", "https://site.test").isEmpty());
        assertTrue(UpdateRepository.parse("{}", "https://site.test").isEmpty());
    }
}
