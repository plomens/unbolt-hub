// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/** Emulates every phone/BL-checker verdict without a Samsung device. */
public class SamsungBlCheckerTest {

    private static JSONObject scans;

    @BeforeClass
    public static void loadScans() throws Exception {
        File f = null;
        for (String p : new String[]{
                "src/main/assets/toolsfv-scans.json",
                "app/src/main/assets/toolsfv-scans.json"}) {
            File c = new File(p);
            if (c.isFile()) { f = c; break; }
        }
        assertNotNull("toolsfv-scans.json must be readable from the test workdir", f);
        scans = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
    }

    private static Map<String, String> props(String maker, String model, String build, String lock) {
        Map<String, String> m = new HashMap<>();
        m.put("ro.product.manufacturer", maker);
        m.put("ro.product.model", model);
        m.put("ro.build.version.incremental", build);
        m.put("ro.build.display.id", build);
        m.put("ro.boot.bootloader", "BOOTLOADER");
        m.put("ro.build.version.security_patch", "2026-09-05");
        if (lock != null) {
            m.put("ro.boot.flash.locked", lock);
            m.put("ro.boot.verifiedbootstate", "1".equals(lock) ? "green" : "orange");
            m.put("ro.boot.vbmeta.device_state", "1".equals(lock) ? "locked" : "unlocked");
        }
        return m;
    }

    @Test public void verifiedTargetLockedIsEligibleWithForge() {
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(
                props("samsung", "SM-F956B", "F956BXXS4DZI1", "1"), scans);
        assertEquals("EXPLOIT AVAILABLE — VERIFIED TARGET", r.label);
        assertEquals("eligible", r.kind);
        assertTrue(r.exploit);
        assertTrue(r.forge);
        assertTrue("FAIL".equals("FAIL") && r.steps.size() >= 8);
    }

    @Test public void verifiedTargetWrongSplStops() {
        Map<String, String> p = props("samsung", "SM-F956B", "F956BXXS4DZI1", "1");
        p.put("ro.build.version.security_patch", "2026-12-01");
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(p, scans);
        assertEquals("NOT SUPPORTED", r.label);
        assertFalse(r.forge);
    }

    @Test public void verifiedTargetUnlockedIsAlreadyUnlocked() {
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(
                props("samsung", "SM-F956B", "F956BXXS4DZI1", "0"), scans);
        assertEquals("ALREADY UNLOCKED", r.label);
        assertFalse(r.forge);
        assertFalse(r.exploit);
    }

    @Test public void confirmedBuildS928B() {
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(
                props("samsung", "SM-S928B", "S928BXXU5DZDP", "1"), scans);
        assertEquals("EXPLOIT AVAILABLE — CONFIRMED ON THIS BUILD", r.label);
        assertTrue(r.exploit);
        assertFalse(r.forge);
    }

    @Test public void candidateUnpatchedBuild() {
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(
                props("samsung", "SM-S928B", "S928BXXS6DZI1", "1"), scans);
        assertEquals("EXPLOIT AVAILABLE — CANDIDATE BUILD", r.label);
        assertTrue(r.exploit);
        assertFalse(r.forge);
    }

    @Test public void patchedBuild() {
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(
                props("samsung", "SM-F956B", "F956BXXS4EZL1", "1"), scans);
        assertEquals("PATCHED BUILD", r.label);
        assertFalse(r.exploit);
    }

    @Test public void unknownBuildWithEzl1IsPatched() {
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(
                props("samsung", "SM-F956B", "F956BXXS9EZL1", "1"), scans);
        assertEquals("PATCHED BUILD", r.label);
    }

    @Test public void ruledOutBuild() {
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(
                props("samsung", "SM-F731B", "F731BXXS7GZH2", "1"), scans);
        assertEquals("RULED OUT", r.label);
        assertFalse(r.exploit);
    }

    @Test public void unscannedBuild() {
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(
                props("samsung", "SM-F956U1", "F956U1UES3CZC5", "1"), scans);
        assertEquals("NOT SCANNED", r.label);
    }

    @Test public void excludedModelNotApplicable() {
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(
                props("samsung", "SM-S918B", "S918BXXU1ABC", "1"), scans);
        assertEquals("NOT APPLICABLE", r.label);
        assertFalse(r.exploit);
    }

    @Test public void unknownModelNotInData() {
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(
                props("samsung", "SM-Z999F", "Z999FXXU1ABC", "1"), scans);
        assertEquals("NOT IN OUR DATA", r.label);
    }

    @Test public void unscannedFamilyBuildIsUnverified() {
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(
                props("samsung", "SM-S938B", "S938BXXU1ABC", "1"), scans);
        assertEquals("UNVERIFIED BUILD", r.label);
        assertFalse(r.forge);
    }

    @Test public void nonSamsungPhone() {
        SamsungBlChecker.Result r = SamsungBlChecker.evaluate(
                props("Google", "Pixel 9", "BP4A.251205.006", "1"), scans);
        assertEquals("NOT A SAMSUNG PHONE", r.label);
        assertFalse(r.exploit);
    }
}
