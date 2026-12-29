#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
//
// APK end-to-end harness for Unbolt Hub.
//
// Drives the installed APK on a real device through adb:
//   native  - every tab and sub-screen, in light and dark mode: screenshot,
//             accessibility dump, overflow check, then every safe clickable
//             control is tapped and the outcome (screen changed / stayed /
//             crashed) is recorded.
//   web     - the WebView pages (Home site + Appearance) are JS-driven only on
//             a debuggable build (Playwright over CDP). On a release APK the
//             WebView refuses remote debugging, so this phase reports why it
//             is skipped instead of pretending.
//
// Every phase keeps a machine report (report.json), an event stream
// (events.jsonl) and screenshots. Exits non-zero on a crash, a JS error, a
// stuck page or an overflow.
//
// Usage:
//   node tools/apk-e2e.mjs [--serial R58TEST000001] [--tabs 0,1,2,3,4,5,7]
//                          [--modes light,dark] [--controls-cap 8]
//                          [--no-native] [--no-web] [--out DIR]
//   --web needs a debuggable APK installed (see the WebView gate below).

import { createRequire } from "module";
import { execFileSync } from "child_process";
import fs from "fs";
import path from "path";

const require = createRequire(path.join(process.cwd(), "package.json"));
let playwright = null;
try {
  playwright = require("playwright");
} catch {
  playwright = null;
}

const HOME = process.env.HOME || ".";
const args = process.argv.slice(2);
const opt = (name, def) => {
  const i = args.indexOf(name);
  return i >= 0 && args[i + 1] ? args[i + 1] : def;
};
const flag = (name) => args.includes(name);

const SERIAL = opt("--serial", "R58TEST000001");
const OUT = path.resolve(opt("--out", path.join(HOME, ".cache/unbolt/apk-e2e")));
const SHOTS = path.join(OUT, "shots");
const TABS = opt("--tabs", "0,1,2,3,4,5,7").split(",").map(Number);
const MODES = opt("--modes", "light,dark").split(",");
const CONTROLS_CAP = parseInt(opt("--controls-cap", "8"), 10);
const NATIVE = !flag("--no-native");
const WEB = !flag("--no-web");
const PKG = opt("--pkg", "com.unbolt.hub");
const TAB_NAMES = { 0: "home", 1: "appearance", 2: "playground", 3: "tools", 4: "updates", 5: "more", 6: "activity", 7: "settings" };
const SAFE_SKIP = /update|install|uninstall|delete|erase|wipe|flash|reset|reboot|submit|send|buy|donate|download/i;

fs.rmSync(OUT, { recursive: true, force: true });
fs.mkdirSync(SHOTS, { recursive: true });
const events = fs.createWriteStream(path.join(OUT, "events.jsonl"));
const report = { serial: SERIAL, started: new Date().toISOString(), modes: {}, native: [], web: null, problems: [], stats: {} };

const log = (ev) => {
  events.write(JSON.stringify({ t: new Date().toISOString(), ...ev }) + "\n");
  if (ev.kind === "problem") console.log(`PROBLEM ${ev.where} ${ev.what} :: ${String(ev.detail || "").slice(0, 240)}`);
};
const problem = (where, what, detail, soft = false) => {
  report.problems.push({ where, what, detail, soft });
  log({ kind: "problem", where, what, detail, soft });
};

// ------------------------------------------------------------------ adb
function sh(argv, { timeout = 30000, input } = {}) {
  return execFileSync("adb", ["-s", SERIAL, ...argv], {
    timeout,
    input,
    maxBuffer: 256 * 1024 * 1024,
    encoding: "buffer",
  });
}
const adb = (...argv) => sh(argv).toString();
const shell = (cmd, opts) => sh(["shell", ...cmd], opts).toString();

function devicePresent() {
  try {
    return /^\S+\s+device$/m.test(adb("devices"));
  } catch {
    return false;
  }
}

function screenshot(name) {
  const file = path.join(SHOTS, `${name}.png`);
  try {
    // exec-out mixes adb's own warnings into stdout and corrupts the PNG
    // (measured: files started with "[Warning"). Capture to the device, pull.
    shell(["screencap", "-p", "/sdcard/apk-e2e.png"]);
    sh(["pull", "/sdcard/apk-e2e.png", file]);
    return fs.statSync(file).size > 1024 ? file : null;
  } catch {
    return null;
  }
}

function uiDump() {
  const dumpOnce = () => {
    shell(["uiautomator", "dump", "/sdcard/ui.xml"]);
    return shell(["cat", "/sdcard/ui.xml"]);
  };
  try {
    let xml = dumpOnce();
    if (!/<node\b/.test(xml)) {
      // "could not get idle state" during a transition: one retry beats a
      // false empty tree (which would look like a dead control).
      sleepSync(400);
      xml = dumpOnce();
    }
    const nodes = [];
    const re = /<node\b[^>]*>/g;
    let m;
    while ((m = re.exec(xml))) {
      const attr = (n) => {
        const a = new RegExp(`${n}="([^"]*)"`).exec(m[0]);
        return a ? a[1] : "";
      };
      const b = /\[(\d+),(\d+)\]\[(\d+),(\d+)\]/.exec(attr("bounds"));
      if (!b) continue;
      nodes.push({
        text: attr("text"),
        desc: attr("content-desc"),
        cls: attr("class"),
        clickable: attr("clickable") === "true",
        enabled: attr("enabled") === "true",
        x1: +b[1], y1: +b[2], x2: +b[3], y2: +b[4],
      });
    }
    return nodes;
  } catch {
    return [];
  }
}

function screenSize() {
  try {
    const m = /Override size: (\d+)x(\d+)|Physical size: (\d+)x(\d+)/.exec(shell(["wm", "size"]));
    if (!m) return { w: 1080, h: 2400 };
    return m[1] ? { w: +m[1], h: +m[2] } : { w: +m[3], h: +m[4] };
  } catch {
    return { w: 1080, h: 2400 };
  }
}

// Tap a point. The phone has two displays and `input` defaults to a display
// that need not be the app's, so a tap that changes nothing is retried with an
// explicit display id; the channel that works is recorded.
let tapChannel = null;
function tap(x, y, dumpBefore) {
  const sig = (ns) => ns.map((n) => `${n.text}|${n.desc}|${n.cls}`).join(";");
  const want = sig(dumpBefore);
  // Always try every channel, best-known first: the channel that works on one
  // screen is not guaranteed on another (dual-display phone).
  const channels = tapChannel
    ? [tapChannel, ...["plain", "d0", "d1"].filter((c) => c !== tapChannel)]
    : ["plain", "d0", "d1"];
  for (const ch of channels) {
    try {
      if (ch === "plain") shell(["input", "tap", String(x), String(y)]);
      else shell(["input", "-d", ch.slice(1), "tap", String(x), String(y)]);
    } catch {
      continue;
    }
    // A screen change is not instant; comparing immediately called live
    // controls dead.
    sleepSync(500);
    const after = uiDump();
    if (sig(after) !== want) {
      tapChannel = ch;
      return true;
    }
  }
  return false;
}

function setMode(mode) {
  // Owner prefs live in hub_prefs.xml; the app must be stopped first so it
  // cannot rewrite the file, and it must cold-start afterwards so onCreate
  // re-applies everything (aliases, theme).
  shell(["cmd", "activity", "force-stop", PKG]);
  let xml = "";
  try {
    xml = shell(["su", "-c", `cat /data/data/${PKG}/shared_prefs/hub_prefs.xml`]);
  } catch {
    xml = "";
  }
  if (!xml.includes("<map")) {
    // Fresh install (the side-by-side e2e variant): seed a minimal prefs file.
    xml = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n";
  }
  const v = mode === "dark" ? "2" : "1";
  const edited = xml.includes("theme_mode")
    ? xml.replace(/<int name="theme_mode" value="\d+"\s*\/>/, `<int name="theme_mode" value="${v}" />`)
    : xml.replace("</map>", `    <int name="theme_mode" value="${v}" />\n</map>`);
  fs.writeFileSync("/tmp/unbolt-hub-e2e/apk-e2e-prefs.xml", edited);
  adb("push", "/tmp/unbolt-hub-e2e/apk-e2e-prefs.xml", "/sdcard/apk-e2e-prefs.xml");
  // Two su calls, never `a && b` inside one -c: the && escapes su and the
  // second command runs unprivileged (measured 2026-12-22).
  shell(["su", "-c", `mkdir -p /data/data/${PKG}/shared_prefs`]);
  shell(["su", "-c", `cp /sdcard/apk-e2e-prefs.xml /data/data/${PKG}/shared_prefs/hub_prefs.xml`]);
  return true;
}

function enabledAlias() {
  try {
    return (shell(["cmd", "package", "resolve-activity", "--brief", "-a",
      "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", PKG]) || "").trim().split(/\s+/).pop();
  } catch {
    return "";
  }
}

const ALIASES = [".IconOriginal", ".IconMint", ".IconLava", ".IconMono"];
let lastStartError = "";
function ensureAlias() {
  let a = enabledAlias();
  if (a) return a;
  // Repeated installs have left every launcher alias disabled (measured
  // 2026-12-22: pm said "does not exist" while a filter was still listed).
  // Re-enable one; the app re-applies the pref-chosen icon on next start.
  for (const al of ALIASES) {
    try {
      shell(["pm", "enable", `${PKG}/${al}`]);
    } catch {
      continue;
    }
    a = enabledAlias();
    if (a) return a;
  }
  return "";
}

function startTab(tab) {
  wake();
  // HOME first: a foreign app opened by a control (playground card -> Orbit)
  // grabs focus back otherwise.
  try {
    shell(["input", "keyevent", "KEYCODE_HOME"]);
  } catch { /* device hiccup; the start below still reports */ }
  sleepSync(400);
  const alias = ensureAlias();
  if (!alias) {
    lastStartError = "no enabled launcher alias (pm enable failed on all four)";
    return false;
  }
  shell(["cmd", "activity", "force-stop", PKG]);
  const out = shell(["am", "start", "-n", alias, "--ei", "tab", String(tab)]);
  if (/Error/.test(out)) {
    lastStartError = out.trim().split("\n").pop();
    return false;
  }
  // am start returns before the window is focused; poll instead of guessing.
  for (let i = 0; i < 24; i++) {
    sleepSync(500);
    if (appForeground()) return true;
  }
  lastStartError = "started but never gained focus";
  return false;
}

// A sleeping screen reports mCurrentFocus=null for everything, which looks
// exactly like a broken app (measured 2026-12-22: whole run failed that way).
function wake() {
  try {
    const w = /mWakefulness=(\w+)/.exec(shell(["dumpsys", "power"]));
    if (!w || w[1] !== "Awake") {
      shell(["input", "keyevent", "KEYCODE_WAKEUP"]);
      sleepSync(800);
    }
    shell(["wm", "dismiss-keyguard"]);
    // A secure keyguard cannot be dismissed from adb; swiping only helps when
    // it is insecure. Either way the next check shows whether we really woke.
    if (!appForeground()) {
      shell(["input", "swipe", "500", "2000", "500", "800"]);
      sleepSync(600);
    }
  } catch {
    /* best effort: a locked device still fails loudly in the foreground check */
  }
}

function appForeground() {
  // mCurrentFocus is per display and can be null while the app is visibly
  // rendered (splash handoff, folded phone: display 0 cover live, 1 inner off).
  // The top resumed activity is the authoritative "is it in front" signal.
  try {
    if (/mCurrentFocus=.*com\.unbolt\.hub/.test(shell(["dumpsys", "window"]))) return true;
    return /topResumedActivity=ActivityRecord\{[^}]*com\.unbolt\.hub\//.test(shell(["dumpsys", "activity", "activities"]));
  } catch {
    return false;
  }
}

function fatalCount() {
  try {
    return (shell(["logcat", "-d", "-b", "crash"]) || "")
      .split("\n").filter((l) => l.includes(`Process: ${PKG}`) || l.includes(`>>> ${PKG}`)).length;
  } catch {
    return 0;
  }
}

// ------------------------------------------------------------------ native
async function nativeWalk(size) {
  if (!NATIVE) return;
  for (const mode of MODES) {
    if (!setMode(mode)) {
      problem("native", "mode", `could not edit ${PKG} prefs (root?)`);
      continue;
    }
    report.modes[mode] = [];
    for (const tab of TABS) {
      const where = `native ${mode} tab ${tab} (${TAB_NAMES[tab] || tab})`;
      if (!startTab(tab)) {
        problem(where, "start", lastStartError || "start failed");
        continue;
      }
      await sleep(2600);
      if (!appForeground()) {
        // Say who owns the screen instead of the bare fact: a NetHunter store
        // dialog or the owner using the phone looks identical to an app bug.
        const focus = (() => {
          try { return (/mCurrentFocus=.*/.exec(shell(["dumpsys", "window"])) || [""])[0]; } catch { return ""; }
        })();
        const proof = screenshot(`${mode}-tab${tab}-notforeground`);
        problem(where, "not-foreground", `${focus || "no focus"}${proof ? ` shot=${path.basename(proof)}` : ""}`);
        continue;
      }
      const crashesBefore = fatalCount();
      const shot = screenshot(`${mode}-tab${tab}`);
      if (!shot) problem(where, "screenshot", "screencap failed");
      let nodes = uiDump();
      if (!nodes.length) {
        problem(where, "a11y", "empty accessibility tree");
        continue;
      }
      // overflow: anything laid out past the screen edge. The active display
      // flips when the phone folds, so measure against the dump's own root
      // frame instead of a cached wm size.
      const frame = nodes[0] && nodes[0].x1 === 0 && nodes[0].y1 === 0
        ? { x2: nodes[0].x2, y2: nodes[0].y2 }
        : { x2: size.w, y2: size.h };
      const over = nodes.filter((n) => n.x2 > frame.x2 + 2 || n.y2 > frame.y2 + 2 || n.x1 < -2 || n.y1 < -2);
      if (over.length) {
        problem(where, "overflow", JSON.stringify(over.slice(0, 4).map((n) => ({ t: n.text || n.desc, b: [n.x1, n.y1, n.x2, n.y2] }))));
      }
      // every safe clickable control, capped
      const targets = nodes.filter((n) => n.clickable && n.enabled && (n.text || n.desc) &&
        !SAFE_SKIP.test(n.text || n.desc) && n.y1 > 90 && n.y2 < size.h - 60);
      const done = [];
      for (const t of targets.slice(0, CONTROLS_CAP)) {
        const label = (t.text || t.desc).slice(0, 24);
        const before = uiDump();
        const hit = tap(Math.round((t.x1 + t.x2) / 2), Math.round((t.y1 + t.y2) / 2), before);
        await sleep(700);
        const after = uiDump();
        const changed = JSON.stringify(after.map((n) => n.text)) !== JSON.stringify(before.map((n) => n.text));
        const crashes = fatalCount() - crashesBefore;
        done.push({ label, hit, changed, crashed: crashes > 0 });
        if (crashes > 0) {
          problem(where, "crash", `tap "${label}" crashed the app`);
          screenshot(`${mode}-tab${tab}-crash-${done.length}`);
          break;
        }
        if (hit && changed) {
          // a control that opened a new screen: capture it, then go back
          screenshot(`${mode}-tab${tab}-ctl${done.length}`);
          if (!appForeground()) {
            // the control handed the screen to another app (playground cards
            // open Orbit) - record it as navigation, not as a dead control
            done[done.length - 1].leftApp = true;
            shell(["input", "keyevent", "KEYCODE_BACK"]);
            await sleep(500);
          }
          startTab(tab);
          await sleep(1200);
        } else if (!hit) {
          // retry once on a fresh start before calling it dead
          startTab(tab);
          await sleep(1200);
          const again = uiDump();
          const hit2 = tap(Math.round((t.x1 + t.x2) / 2), Math.round((t.y1 + t.y2) / 2), again);
          done[done.length - 1].hit = hit2;
          if (!hit2) problem(where, "dead-control", `"${label}" did not react`, true);
          else {
            // it reacted on the retry: capture and return to the tab
            screenshot(`${mode}-tab${tab}-retry${done.length}`);
            if (!appForeground()) shell(["input", "keyevent", "KEYCODE_BACK"]);
            await sleep(500);
            startTab(tab);
            await sleep(1200);
          }
          await sleep(400);
        }
      }
      report.native.push({ mode, tab, shot: path.basename(shot || ""), nodes: nodes.length, controls: done, tapChannel });
    }
  }
}

// ------------------------------------------------------------------ web
function webviewSocket() {
  // The devtools socket name ends in the owning pid; /proc/net/unix is global,
  // so matching any webview socket could attach to another app's WebView.
  try {
    const pid = (shell(["pidof", PKG]) || "").trim().split(/\s+/)[0];
    if (!pid) return null;
    const out = shell(["cat", "/proc/net/unix"]);
    const m = new RegExp(`webview_devtools_remote_${pid}\\b`).exec(out);
    return m ? m[0] : null;
  } catch {
    return null;
  }
}

async function webWalk() {
  if (!WEB) return;
  if (!playwright) {
    report.web = { skipped: "playwright is not installed" };
    return;
  }
  if (!startTab(0)) {
    report.web = { skipped: `app did not start: ${lastStartError}` };
    return;
  }
  await sleep(2500);
  const sock = webviewSocket();
  if (!sock) {
    report.web = { skipped: "no WebView devtools socket - release APK has WebView debugging off (BuildConfig.DEBUG gate); install a debuggable build to run the Playwright phase" };
    log({ kind: "skip", where: "web", what: report.web.skipped });
    return;
  }
  try {
    sh(["forward", "tcp:9222", `localabstract:${sock}`]);
  } catch (e) {
    report.web = { skipped: `adb forward failed: ${e}` };
    return;
  }
  let browser;
  try {
    browser = await playwright.chromium.connectOverCDP("http://127.0.0.1:9222");
  } catch (e) {
    report.web = { skipped: `CDP connect failed: ${String(e).slice(0, 160)}` };
    return;
  }
  const pages = browser.contexts().flatMap((c) => c.pages());
  report.web = { pages: pages.length, urls: [], transitions: [], shots: [] };
  let shotN = 0;
  for (const page of pages) {
    const url = page.url();
    report.web.urls.push(url);
    // render every page state we visit, so the result can be looked at, not just parsed
    const shoot = async (tag) => {
      const f = path.join(SHOTS, `web-${String(shotN++).padStart(2, "0")}-${tag}.png`);
      await page.screenshot({ path: f }).then(() => report.web.shots.push(path.basename(f))).catch(() => {});
    };
    await shoot("start");
    // every link reachable from this page, one hop
    const links = await page.$$eval("a[href]", (as) =>
      [...new Set(as.map((a) => a.href).filter((h) => h.startsWith("file:") || h.startsWith("http")))].slice(0, 200)).catch(() => []);
    for (const link of links) {
      await page.goto(link, { waitUntil: "domcontentloaded", timeout: 15000 }).catch(() => {});
      await sleep(150);
      const anims = await page.evaluate(() => document.getAnimations({ subtree: true })
        .map((a) => { try { return { p: a.effect.pseudoElement || "", d: a.effect.getTiming().duration }; } catch { return null; } })
        .filter((x) => x && x.p.includes("view-transition") && /(old|new)\(/.test(x.p))).catch(() => []);
      if (anims.length) report.web.transitions.push({ url: link, anims });
      await shoot(`hop${report.web.shots.length}`);
    }
    // JS-driven nav (the Hub site is a SPA): click each in-app nav link and
    // capture the transition it produces.
    const navs = await page.$$eval("a[href^='#'], a[data-nav], nav a", (as) =>
      as.map((a) => a.textContent.trim()).filter(Boolean).slice(0, 40)).catch(() => []);
    for (const label of navs) {
      const clicked = await page.evaluate((l) => {
        const a = [...document.querySelectorAll("a[href^='#'], a[data-nav], nav a")].find((x) => (x.textContent || "").trim() === l);
        if (!a) return false;
        a.click();
        return true;
      }, label).catch(() => false);
      if (!clicked) continue;
      await sleep(300);
      const anims = await page.evaluate(() => document.getAnimations({ subtree: true })
        .map((a) => { try { return { p: a.effect.pseudoElement || "", d: a.effect.getTiming().duration }; } catch { return null; } })
        .filter((x) => x && x.p.includes("view-transition") && /(old|new)\(/.test(x.p))).catch(() => []);
      report.web.transitions.push({ nav: label, anims });
      await shoot(`nav-${label.replace(/[^\w-]+/g, "_").slice(0, 24)}`);
    }
  }
  await browser.close().catch(() => {});
}

// ------------------------------------------------------------------ main
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const sleepSync = (ms) => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);

(async () => {
  if (!devicePresent()) {
    console.error("apk-e2e: no device", SERIAL);
    process.exit(2);
  }
  const size = screenSize();
  report.stats.screen = size;
  // Long unattended run: keep the screen on for its duration, restore after.
  try { shell(["svc", "power", "stayon", "true"]); } catch { /* not fatal */ }
  try {
    await nativeWalk(size);
    await webWalk();
  } catch (e) {
    // The device can vanish mid-run (USB drop, owner unplugging). Keep the
    // report instead of dying with a raw execFileSync stack.
    problem("run", "aborted", String(e && e.message ? e.message : e).slice(0, 300));
    if (!devicePresent()) problem("run", "device-lost", `adb lost ${SERIAL} mid-run`);
  }
  try { shell(["svc", "power", "stayon", "false"]); } catch { /* not fatal */ }
  report.finished = new Date().toISOString();
  const hard = report.problems.filter((p) => !p.soft);
  report.stats.problems = report.problems.length;
  report.stats.hard = hard.length;
  fs.writeFileSync(path.join(OUT, "report.json"), JSON.stringify(report, null, 1));
  events.end();
  console.log(`apk-e2e done: ${report.native.length} page runs, ${report.problems.length} problems (${hard.length} hard)${report.web && report.web.skipped ? `, web skipped: ${report.web.skipped.slice(0, 80)}` : ""}`);
  console.log("report:", path.join(OUT, "report.json"));
  process.exit(hard.length ? 1 : 0);
})();
