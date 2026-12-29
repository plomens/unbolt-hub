// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Read-only Samsung toolsfv (CVE-2026-25302) check for the connected phone.
 * Matches the device's own model/build/boot props against the bundled offline
 * BL scan dataset (assets/toolsfv-scans.json). Nothing is written or sent.
 */
public final class SamsungBlChecker {

    public static final class Row {
        public final String label, value;
        Row(String label, String value) { this.label = label; this.value = value; }
    }
    public static final class Step {
        public final String title, desc;
        public final boolean done;
        Step(String title, String desc, boolean done) { this.title = title; this.desc = desc; this.done = done; }
    }
    public static final class Result {
        public String kind = "incomplete", label = "NEED MORE INFO", title = "", body = "";
        public boolean forge = false, exploit = false;
        public final List<Row> rows = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();
        public final List<Step> steps = new ArrayList<>();
    }

    private static final Set<String> EXCLUDED = new HashSet<>(Arrays.asList(
            "S918", "S911", "S916", "F946", "F731", "F936", "F721", "S901", "S906",
            "S908", "F926", "F711", "G998", "G996"));
    private static final Set<String> LIKELY = new HashSet<>(Arrays.asList("S931", "S936", "S938", "S937"));

    private static final String[] WARNINGS = {
            "Unlocking wipes ALL data on the phone. Back up photos, files and authenticator secrets first.",
            "Unlocking trips the warranty bit. Only do it on a phone you own.",
            "Do not install OTA updates afterwards: December 2026 EZL1 closes CVE-2026-25302 and the stock loader re-locks with a wipe.",
            "Only SM-F956B on F956BXXS4DZI1 is hardware-verified end to end. Other UNPATCHED builds are candidates and need a harmless smoke test on an owned spare.",
            "Never run this on a PATCHED, RULED OUT or UNVERIFIED build. Charge to 50%+ on a wall charger and run 00-preflight.sh before writing."
    };

    private static String clean(String v) { return v == null ? "" : v.trim(); }
    private static String upper(String v) { return clean(v).toUpperCase(Locale.US); }

    private static String[] modelInfo(String raw) {
        // returns {model, code, variant}
        String m = upper(raw).replaceAll("\\s+", " ");
        if (m.isEmpty()) return new String[]{"", "", ""};
        String[] parts = m.split(" ");
        String token = parts[parts.length - 1].split("/")[0];
        java.util.regex.Matcher hit = java.util.regex.Pattern.compile("^(?:SM-)?([A-Z]\\d{3})([A-Z0-9]*)$").matcher(token);
        if (!hit.matches()) return new String[]{token, "", ""};
        String code = hit.group(1), variant = hit.group(2);
        return new String[]{"SM-" + code + variant, code, variant};
    }

    private static String[] tierOf(String code, String variant, String model) {
        if (code.isEmpty()) return new String[]{"unknown", "Model not in our scanned/confirmed list yet"};
        if (code.equals("F956") || code.equals("S928")) {
            if (variant.startsWith("B")) return new String[]{"confirmed", "Hardware-confirmed family (" + model + ")"};
            return new String[]{"high", "High confidence: same Snapdragon 8 Gen 3 family, not tested"};
        }
        if (code.equals("F741")) return new String[]{"high", "High confidence: same Snapdragon 8 Gen 3 family, not tested"};
        if (code.equals("S921") || code.equals("S926")) {
            if (variant.startsWith("B")) return new String[]{"excluded", "Exynos variant — no Qualcomm QcomBds toolsfv path"};
            return new String[]{"high", "High confidence: same Snapdragon 8 Gen 3 family, not tested"};
        }
        if (LIKELY.contains(code)) return new String[]{"likely", "Likely: Qualcomm Snapdragon family, needs a stock bootloader scan"};
        if (EXCLUDED.contains(code)) return new String[]{"excluded", "Ruled out by our offline bootloader scan (no load path or patched)"};
        return new String[]{"unknown", "Not in our scanned/confirmed model list yet"};
    }

    private static String lockState(Map<String, String> p) {
        String fl = clean(p.get("ro.boot.flash.locked")).toLowerCase(Locale.US);
        String ol = clean(p.get("ro.boot.other.locked")).toLowerCase(Locale.US);
        String vb = clean(p.get("ro.boot.vbmeta.device_state")).toLowerCase(Locale.US);
        String vbs = clean(p.get("ro.boot.verifiedbootstate")).toLowerCase(Locale.US);
        boolean present = !fl.isEmpty() || !ol.isEmpty() || !vb.isEmpty() || !vbs.isEmpty();
        if (!present) return "unknown";
        if (fl.equals("0") || fl.equals("false") || vb.equals("unlocked") || vbs.equals("orange") || vbs.equals("yellow")) return "unlocked";
        boolean ok = (fl.isEmpty() || fl.equals("1") || fl.equals("true"))
                && (ol.isEmpty() || ol.equals("1") || ol.equals("true"))
                && (vb.isEmpty() || vb.equals("locked"))
                && (vbs.isEmpty() || vbs.equals("green"));
        return ok ? "locked" : "mixed";
    }

    private static JSONObject loadScans(Context ctx) {
        try (InputStream in = ctx.getAssets().open("toolsfv-scans.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    public static Result check(Context ctx) {
        return evaluate(SystemProps.readAll(), loadScans(ctx));
    }

    /** Pure decision path: synthetic props + scan JSON, no Android framework calls. */
    static Result evaluate(Map<String, String> props, JSONObject scans) {
        Result r = new Result();
        for (String w : WARNINGS) r.warnings.add(w);
        String maker = props.get("ro.product.manufacturer");
        if (maker == null || maker.isEmpty()) maker = android.os.Build.MANUFACTURER;
        String modelRaw = props.get("ro.product.model");
        if (modelRaw == null || modelRaw.isEmpty()) modelRaw = android.os.Build.MODEL;
        String inc = props.get("ro.build.version.incremental");
        if (inc == null || inc.isEmpty()) inc = android.os.Build.VERSION.INCREMENTAL;
        String disp = props.get("ro.build.display.id");
        if (disp == null || disp.isEmpty()) disp = android.os.Build.DISPLAY;
        String bootloader = props.get("ro.boot.bootloader");
        String spl = props.get("ro.build.version.security_patch");
        if (spl == null || spl.isEmpty()) spl = android.os.Build.VERSION.SECURITY_PATCH;
        String lock = lockState(props);

        String[] mi = modelInfo(modelRaw);
        String model = mi[0], code = mi[1], variant = mi[2];
        String[] tier = tierOf(code, variant, model);

        if (scans == null) scans = new JSONObject();
        JSONObject builds = scans.optJSONObject("builds");
        if (builds == null) builds = new JSONObject();
        JSONObject confirmed = scans.optJSONObject("confirmed");
        if (confirmed == null) confirmed = new JSONObject();
        JSONObject target = scans.optJSONObject("target");
        String targetModel = target != null ? target.optString("model", "SM-F956B") : "SM-F956B";
        String targetBuild = target != null ? target.optString("build", "F956BXXS4DZI1") : "F956BXXS4DZI1";
        String targetSpl = target != null ? target.optString("spl", "2026-09-05") : "2026-09-05";

        String build = "";
        JSONObject binfo = null;
        java.util.Iterator<String> it = builds.keys();
        List<String> keys = new ArrayList<>();
        while (it.hasNext()) keys.add(it.next());
        String hay = (upper(inc) + " " + upper(disp) + " " + upper(bootloader)).toUpperCase(Locale.US);
        for (String k : keys) {
            if (upper(inc).equals(upper(k)) || upper(disp).equals(upper(k))) { build = k; binfo = builds.optJSONObject(k); break; }
        }
        if (binfo == null) {
            for (String k : keys) {
                if (hay.contains(upper(k))) { build = k; binfo = builds.optJSONObject(k); break; }
            }
        }
        if (build.isEmpty()) build = upper(inc).isEmpty() ? upper(disp) : upper(inc);

        r.rows.add(new Row("Phone", (model.isEmpty() ? "?" : model) + " · " + (build.isEmpty() ? "?" : build)));
        r.rows.add(new Row("Model tier", tier[1]));
        r.rows.add(new Row("Bootloader", (clean(bootloader).isEmpty() ? "?" : bootloader) + " · flash.locked="
                + (clean(props.get("ro.boot.flash.locked")).isEmpty() ? "?" : props.get("ro.boot.flash.locked"))
                + " · state=" + (clean(props.get("ro.boot.verifiedbootstate")).isEmpty() ? "?" : props.get("ro.boot.verifiedbootstate"))));
        r.rows.add(new Row("Unlock state", lock));
        if (binfo != null) {
            r.rows.add(new Row("Build scan", build + ": uefi.elf " + binfo.optString("uefi", "—")
                    + " · abl.elf " + binfo.optString("abl", "—")
                    + (binfo.optLong("quest", 0) > 0 ? " · quest.fv " + String.format(Locale.US, "%,d", binfo.optLong("quest")) + " B" : "")));
        } else {
            r.rows.add(new Row("Build scan", "No offline scan result for this build"));
        }

        boolean samsung = maker == null || maker.isEmpty() || maker.toLowerCase(Locale.US).contains("samsung");
        if (!samsung) {
            r.kind = "no"; r.label = "NOT A SAMSUNG PHONE"; r.title = "Not a Samsung phone";
            r.body = "This checker is for Samsung phones. The connected phone reports manufacturer " + maker + ".";
            r.steps.add(new Step("Stop", "Not a Samsung phone.", false));
            return r;
        }
        if (lock.equals("unlocked")) {
            r.kind = "unlocked"; r.label = "ALREADY UNLOCKED"; r.title = "Already unlocked";
            r.body = "This phone reports an unlocked bootloader. Do not run the unlock again. Use Unbolt Forge BootPatcher for root or Mainpipe for a custom AnyKernel3 kernel.";
            r.steps.add(new Step("Already unlocked", "Do not run the unlock again. flash.locked=0 / verifiedbootstate=orange / vbmeta unlocked.", true));
            r.steps.add(new Step("Root the phone", "Use Unbolt Forge BootPatcher to patch init_boot.img for KernelSU Next root.", false));
            r.steps.add(new Step("Custom kernel (optional)", "Compile an AnyKernel3 zip with Mainpipe for a verified phone + firmware combination.", false));
            return r;
        }
        if (model.isEmpty() || build.isEmpty()) {
            r.kind = "incomplete"; r.label = "NEED MORE INFO"; r.title = "Need more phone details";
            r.body = "Could not read ro.product.model / build from this phone. Try Refresh.";
            r.steps.add(new Step("Check the phone", "Unlock the phone and press Refresh.", false));
            return r;
        }
        if (binfo == null) {
            if (build.contains("EZL1")) {
                r.kind = "no"; r.label = "PATCHED BUILD"; r.title = "Patched build — route closed";
                r.body = "Builds with EZL1 (December 2026) include the non-ELF refusal and close CVE-2026-25302. Not supported.";
                r.steps.add(new Step("Stop", "EZL1 closes CVE-2026-25302 and re-locks with a wipe.", false));
                return r;
            }
            if (tier[0].equals("excluded")) {
                r.kind = "no"; r.label = "NOT APPLICABLE"; r.title = "Not applicable for this model";
                r.body = tier[1] + ". Do not try the unlock on this phone.";
                r.steps.add(new Step("Stop", "This model family is ruled out for the toolsfv route: " + tier[1] + ".", false));
                return r;
            }
            if (tier[0].equals("confirmed") || tier[0].equals("high") || tier[0].equals("likely")) {
                r.kind = "likely"; r.label = "UNVERIFIED BUILD"; r.title = "Exploit status unknown for this exact firmware";
                r.body = "This model family is in the " + tier[0] + " tier, but build " + build + " has not been scanned offline yet. Do not assume it works — send us the build or run the offline bootloader scan.";
                r.steps.add(new Step("Do not unlock blindly", "This exact build has not been scanned offline.", false));
                return r;
            }
            r.kind = "incomplete"; r.label = "NOT IN OUR DATA"; r.title = "Model and build not in our scan data yet";
            r.body = "No offline bootloader scan for " + model + " / " + build + ".";
            r.steps.add(new Step("Not in our data yet", "Send the model and build for review; we scan stock bootloaders offline.", false));
            return r;
        }
        String kind = binfo.optString("kind", "");
        if (kind.equals("patched")) {
            r.kind = "no"; r.label = "PATCHED BUILD"; r.title = "Patched — exploit closed on this build";
            r.body = "Offline BL scan of " + build + " returned uefi.elf " + binfo.optString("uefi", "PATCHED") + ". This build is not supported.";
            r.steps.add(new Step("Stop", "Offline scan says PATCHED — late-2026 updates close the route.", false));
            return r;
        }
        if (kind.equals("ruled")) {
            r.kind = "no"; r.label = "RULED OUT"; r.title = "Ruled out — no toolsfv load path";
            r.body = "Offline BL scan of " + build + " returned uefi.elf " + binfo.optString("uefi", "NO-LOAD-PATH") + ". Ruled out on this build.";
            r.steps.add(new Step("Stop", "Offline scan says NO-LOAD-PATH.", false));
            return r;
        }
        if (kind.equals("unscanned")) {
            r.kind = "incomplete"; r.label = "NOT SCANNED"; r.title = "This build could not be scanned";
            r.body = "The offline scan of " + build + " did not complete. Treat it as unknown.";
            r.steps.add(new Step("Scan did not complete", "Treat this build as unknown. Do not assume the exploit is available.", false));
            return r;
        }
        if (tier[0].equals("excluded")) {
            r.kind = "no"; r.label = "NOT APPLICABLE"; r.title = "Not applicable for this model";
            r.body = tier[1] + ". Do not try the unlock on this phone.";
            r.steps.add(new Step("Stop", "This model family is ruled out for the toolsfv route.", false));
            return r;
        }
        boolean isTarget = model.equals(targetModel) && build.equalsIgnoreCase(targetBuild);
        JSONObject conf = confirmed.optJSONObject(model);
        boolean isConfirmed = conf != null && conf.optString("build", "").equalsIgnoreCase(build);

        if (isTarget) {
            if (!lock.equals("locked")) {
                r.kind = "likely"; r.label = "EXPLOIT AVAILABLE — VERIFIED TARGET"; r.title = "Exploit available — lock state not clean";
                r.body = "Model and build match the verified target, but this phone does not report a clean locked stock bootloader. Check the bootloader and lock props before any write.";
                r.exploit = true; r.forge = true;
                return r;
            }
            if (!spl.isEmpty() && !spl.equals(targetSpl)) {
                r.kind = "no"; r.label = "NOT SUPPORTED"; r.title = "Security patch does not match the verified target";
                r.body = "Expected SPL " + targetSpl + ", phone reports " + spl + ".";
                r.steps.add(new Step("Check the patch level", r.body, false));
                return r;
            }
            r.kind = "eligible"; r.label = "EXPLOIT AVAILABLE — VERIFIED TARGET"; r.title = "Matches the hardware-verified Fold 6 target";
            r.body = "SM-F956B on F956BXXS4DZI1 with a locked stock bootloader. Unlocking erases all data and trips the warranty bit. Use Unbolt Forge to back up, toggle OEM, write toolsfv, enter Maintenance mode and verify the unlock.";
            r.exploit = true; r.forge = true;
            r.steps.add(new Step("Phone and firmware gate", "SM-F956B on F956BXXS4DZI1, USB debugging authorised, battery 50%+ on a charger. Do not install OTA updates.", false));
            r.steps.add(new Step("Build and verify the toolsfv payload", "Repack the One UI 7 BYGB ABL with Crucible: toolsfv-bygb-fold6.bin, 827,392 B, SHA-256 dd9cb9ee…", false));
            r.steps.add(new Step("Temporary root is live", "Root on DZI1 is per-boot (KernelSU Next temporary-root payload).", false));
            r.steps.add(new Step("Back up the touched partitions", "Read-only dump of toolsfv, persistent, param, abl and uefi with SHA-256.", false));
            r.steps.add(new Step("Enable the OEM-unlock request", "resetprop oem flags + oem_lock service calls; persistent byte 524287 becomes 01.", false));
            r.steps.add(new Step("Write the payload to toolsfv and verify readback", "Push the 827,392 B payload, dd bs=4096 count=202 conv=fsync, verify the full 2 MiB readback.", false));
            r.steps.add(new Step("Enter Maintenance mode", "Open oneui://maintenance-mode, Turn on, uncheck 'Create log and restart', Restart, confirm screen lock.", false));
            r.steps.add(new Step("Bootloader unlock key combo", "Power off from Maintenance mode; hold Vol+ and Vol- and connect USB; hold Vol+ and confirm Unlock bootloader.", false));
            r.steps.add(new Step("Verify the unlocked state", "UNLOCK VERIFIED: flash.locked=0, verifiedbootstate=orange, vbmeta unlocked, ulcnt incremented, Android boots.", false));
            return r;
        }
        addCandidateSteps(r, build);
        if (isConfirmed) {
            r.kind = "eligible"; r.label = "EXPLOIT AVAILABLE — CONFIRMED ON THIS BUILD"; r.title = "Exploit available — this build is confirmed on hardware";
            r.body = model + " on " + build + " is confirmed on hardware (" + conf.optString("note", "") + "). The automatic guided write buttons in Unbolt Forge are verified for SM-F956B DZI1 only; follow the four-step process for this model before writing.";
            r.exploit = true;
            return r;
        }
        r.kind = "likely"; r.label = "EXPLOIT AVAILABLE — CANDIDATE BUILD"; r.title = "Exploit available in this firmware — candidate build";
        r.body = "Offline BL scan of " + build + " returned uefi.elf UNPATCHED with a 590,336 B quest.fv. It has not been unlocked on hardware for this model yet — a harmless smoke test on an owned spare is required before a full unlock. Unlocking wipes all data and trips the warranty bit.";
        r.exploit = true;
        return r;
    }

    private static void addCandidateSteps(Result r, String build) {
        r.steps.add(new Step("Back up your data", "Unlocking wipes all data and trips the warranty bit. Do it only on a phone you own.", false));
        r.steps.add(new Step("Do not install OTA updates", "December 2026 EZL1 closes CVE-2026-25302 and re-locks with a wipe.", false));
        r.steps.add(new Step("Charge to 50%+ and run preflight", "Use a wall charger and run 00-preflight.sh before any write.", false));
        r.steps.add(new Step("Offline scan already done", "Build " + build + " returned UNPATCHED uefi.elf — the boot chain has the toolsfv route.", false));
        r.steps.add(new Step("Harmless smoke test on an owned spare", "Confirm Download mode still boots before any full unlock or model payload.", false));
        r.steps.add(new Step("Use Unbolt Forge to test and guide", "Forge tests this connected phone and follows the four-step process for unproven builds.", false));
    }
}
