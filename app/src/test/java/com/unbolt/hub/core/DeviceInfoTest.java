// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class DeviceInfoTest {

    @Test
    public void decodesSamsungOneUiNumbers() {
        assertEquals("One UI 8.0", DeviceInfo.parseOneUi("80000"));
        assertEquals("One UI 6.1", DeviceInfo.parseOneUi("60100"));
        assertEquals("One UI 7.0", DeviceInfo.parseOneUi("7.0"));
        assertEquals("One UI 8.0", DeviceInfo.parseOneUi("One UI 8.0"));
        assertEquals(null, DeviceInfo.parseOneUi(null));
    }

    @Test
    public void mapsBootState() {
        Map<String, String> props = new HashMap<>();
        props.put("ro.boot.flash.locked", "1");
        props.put("ro.boot.verifiedbootstate", "green");
        DeviceInfo.Boot locked = DeviceInfo.parseBoot(props);
        assertEquals("Locked", locked.label);
        assertEquals(Boolean.TRUE, locked.locked);

        props.put("ro.boot.flash.locked", "0");
        props.put("ro.boot.verifiedbootstate", "orange");
        DeviceInfo.Boot unlocked = DeviceInfo.parseBoot(props);
        assertEquals("Unlocked", unlocked.label);
        assertEquals(Boolean.FALSE, unlocked.locked);
    }

    @Test
    public void fallsBackToVerifiedBootState() {
        Map<String, String> props = new HashMap<>();
        props.put("ro.boot.verifiedbootstate", "green");
        assertEquals("Locked", DeviceInfo.parseBoot(props).label);

        Map<String, String> empty = new HashMap<>();
        DeviceInfo.Boot unknown = DeviceInfo.parseBoot(empty);
        assertEquals("Unknown", unknown.label);
        assertFalse(unknown.detail.contains("verified"));
    }

    @Test
    public void rootMarkersAreNotFooledByEmptyBuildTags() {
        DeviceInfo.Root root = DeviceInfo.detectRoot(new HashMap<>());
        assertTrue(root.method == null || !root.method.isEmpty());
    }
}
