# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026, Unbolt Inc.

"""Hermetic desktop UI tests for Unbolt Hub.

Run from the repo root:

    xvfb-run -a python3 -m unittest discover -s desktop/tests -v

The suite never touches adb, a real phone, the network or the clipboard outside
the test X server. Worker starts are overridden on the test subclass; the pure
read-only probe helpers are exercised with stubbed subprocess calls.
"""
import json
import inspect
import os
import re
import sys
import tempfile
import unittest
from pathlib import Path

import tkinter as tk
import tkinter.font as tkfont

DESKTOP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(DESKTOP))

import hub  # noqa: E402
import unbolt_tokens as tokens  # noqa: E402


# Hub's historical key names -> canonical token names. THEMES is built from
# unbolt_tokens, so these two must never drift apart.
THEME_KEY_MAP = {
    "bg": "bg", "bg_alt": "bg_alt",
    "panel": "surface", "panel_alt": "surface_alt",
    "panel_high": "surface_high", "border": "line",
    "text": "text", "dim": "dim",
    "blue": "blue", "purple": "purple", "cyan": "cyan",
    "green": "green", "gold": "gold", "lava": "lava",
    "ink": "on_accent",
}
HEX = re.compile(r"#[0-9A-Fa-f]{6}")


class HeadlessHub(hub.Hub):
    """Hub with all background hardware/network starts disabled."""

    def _start_listener(self):
        self.listener_ok = True

    def _watch_usb(self):
        pass

    def _check_versions(self):
        pass

    def _maybe_show_tutorial(self):
        pass


def walk(widget):
    for child in widget.winfo_children():
        yield child
        yield from walk(child)


BUTTON_TYPES = (tk.Button, hub.PillButton)


def button_widgets(widget):
    return [b for b in walk(widget) if isinstance(b, BUTTON_TYPES)]


def button_texts(widget):
    return [str(b.cget("text")) for b in button_widgets(widget)]


def flat_span(cv, item, top=True):
    """Horizontal span of the flat edge of a rounded-rect polygon item.

    A 24 px rounded rect has a straight top edge that starts 24 px in from
    each side, so this measures the real corner radius instead of trusting a
    call argument. Only points exactly on the edge count — the sampled corner
    arcs reach within a pixel of it.
    """
    coords = cv.coords(item)
    xs, ys = coords[0::2], coords[1::2]
    edge = min(ys) if top else max(ys)
    flat = [x for x, y in zip(xs, ys) if abs(y - edge) < 0.05]
    return min(flat), max(flat), edge


def polygons(cv, tag):
    return [i for i in cv.find_withtag(tag) if cv.type(i) == "polygon"]


class HubDesktopTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.old_xdg = os.environ.get("XDG_CONFIG_HOME")
        self.old_motion = os.environ.get("UNBOLT_REDUCED_MOTION")
        os.environ["XDG_CONFIG_HOME"] = self.tmp.name
        os.environ["UNBOLT_REDUCED_MOTION"] = "1"

        # Deterministic environment: no tools, no adb, no scrcpy dependence.
        self.saved = {
            "find_cmd": hub.find_cmd,
            "find_rootforge": hub.find_rootforge,
            "find_orbit": hub.find_orbit,
            "find_polyqon": hub.find_polyqon,
            "ADB_FALLBACK": hub.ADB_FALLBACK,
            "download_apk": hub.download_apk,
        }
        hub.find_cmd = lambda *names: None
        hub.find_rootforge = lambda: None
        hub.find_orbit = lambda: None
        hub.find_polyqon = lambda: None
        hub.ADB_FALLBACK = "/nonexistent/adb"
        self.app = HeadlessHub()
        self.app.withdraw()
        self.app.update_idletasks()

    def tearDown(self):
        try:
            self.app.destroy()
        except Exception:
            pass
        hub.find_cmd = self.saved["find_cmd"]
        hub.find_rootforge = self.saved["find_rootforge"]
        hub.find_orbit = self.saved["find_orbit"]
        hub.find_polyqon = self.saved["find_polyqon"]
        hub.ADB_FALLBACK = self.saved["ADB_FALLBACK"]
        hub.download_apk = self.saved["download_apk"]
        if self.old_xdg is None:
            os.environ.pop("XDG_CONFIG_HOME", None)
        else:
            os.environ["XDG_CONFIG_HOME"] = self.old_xdg
        if self.old_motion is None:
            os.environ.pop("UNBOLT_REDUCED_MOTION", None)
        else:
            os.environ["UNBOLT_REDUCED_MOTION"] = self.old_motion
        self.tmp.cleanup()

    # ----------------------------------------------------- shell/theme ----
    def test_brand_tokens_and_five_destinations(self):
        # THEMES is built from the canonical token module, not hand-written
        # hexes: Hub keeps its historical key names and the values must be
        # byte-identical to unbolt_tokens.THEMES.
        self.assertEqual(hub.THEME_TOKEN_MAP, THEME_KEY_MAP)
        for mode in ("dark", "light"):
            self.assertEqual(
                hub.THEMES[mode],
                {key: tokens.THEMES[mode][token]
                 for key, token in THEME_KEY_MAP.items()},
                mode + " palette drifted from the token module")
        # Spot-check the literal values so a broken generator cannot hide.
        self.assertEqual(hub.THEMES["dark"]["bg"], "#0A0C14")
        self.assertEqual(hub.THEMES["dark"]["panel"], "#131A2C")
        self.assertEqual(hub.THEMES["dark"]["border"], tokens.DARK["line"])
        self.assertEqual(hub.THEMES["dark"]["ink"], tokens.DARK["on_accent"])
        self.assertEqual(hub.THEMES["light"]["bg"], "#F2F2F7")
        self.assertEqual(hub.THEMES["light"]["panel"], "#FFFFFF")
        self.assertEqual(hub.THEMES["light"]["ink"], tokens.LIGHT["on_accent"])
        self.assertEqual((hub.BG, hub.SURFACE, hub.TEXT),
                         ("#0A0C14", "#131A2C", "#F2F5FF"))
        self.assertEqual(hub.SANS, "Noto Sans")
        self.assertEqual(hub.MONO, "Noto Sans Mono")
        # The accent order is the token order, not a second hand-written list.
        self.assertEqual(hub.ACCENT_ORDER, tuple(tokens.ACCENT_ORDER))
        self.assertEqual([k for k, _ in hub.NAV],
                         ["home", "tools", "updates", "advanced", "about"])
        self.assertEqual([hub.TAB_ACCENTS[k] for k, _ in hub.NAV],
                         list(tokens.ACCENT_ORDER))
        self.assertEqual(set(self.app.pages),
                         {"home", "tools", "updates", "advanced", "about"})
        self.assertEqual(self.app.page, "home")
        for key, _label in hub.NAV:
            self.app._show_page(key)
            self.assertEqual(self.app.page, key)
            self.assertEqual(self.app._accent, hub.accent_for(key))
            self.assertEqual(self.app._dock_focus,
                             [k for k, _ in hub.NAV].index(key))

    def test_floating_shell_geometry_and_dock(self):
        self.app.deiconify()
        self.app.geometry("1440x900+0+0")
        self.app.update()
        self.assertGreaterEqual(self.app._header.winfo_height(), 44)
        self.assertEqual(self.app.winfo_width(), 1440)
        self.assertEqual(self.app.winfo_height(), 900)
        geo = self.app._dock_geometry()
        self.assertIsNotNone(geo)
        x1, y1, x2, y2, cells = geo
        self.assertEqual(len(cells), 5)
        # 12 px side margin, 8 px bottom margin, 6 px inner padding,
        # 54 px row with 2 px cell gaps.
        self.assertEqual(x1, 12)
        self.assertEqual(x2, 1428)
        self.assertEqual(y2, 892)
        self.assertEqual(y1, 826)
        self.assertAlmostEqual(cells[0][4] - cells[0][2],
                               (x2 - x1 - 12 - 8) / 5.0, places=1)
        gap = cells[1][2] - cells[0][4]
        self.assertAlmostEqual(gap, 2.0, places=1)
        for cv, _inner in self.app._cards:
            if isinstance(cv, hub.RoundedSurface):
                self.assertEqual(cv.radius, 24, "card is not 24 px rounded")
        # Content sits under the 64 px bar and above the status/dock.
        self.assertEqual(self.app._content_host.winfo_y(), 80)
        self.assertLessEqual(
            self.app._content_host.winfo_y() +
            self.app._content_host.winfo_height(),
            self.app.winfo_height() - 104)
        # Header content is optically centred in the 8..72 bar: 10 px above
        # and 10 px below a 44 px header, not 6 and 14.
        self.assertEqual(self.app._header.winfo_y(), 18)
        self.assertEqual(self.app._header.winfo_y() - 8,
                         72 - (self.app._header.winfo_y() +
                               self.app._header.winfo_height()))
        # The floating top bar carries the family 1 px line border.
        cv = self.app._bg_canvas
        bar = polygons(cv, "chrome")[0]
        self.assertEqual(str(cv.itemcget(bar, "outline")),
                         hub._mix(hub.SURFACE, hub.BORDER, 0.8))
        self.assertEqual(int(float(cv.itemcget(bar, "width"))), 1)
        left, right, _edge = flat_span(cv, bar)
        self.assertAlmostEqual(left - 12, 24, places=0)
        self.assertAlmostEqual((1440 - 12) - right, 24, places=0)
        # The status strip is a family pill: 1 px border, radius = height / 2.
        strip = polygons(cv, "status")[0]
        self.assertNotEqual(str(cv.itemcget(strip, "outline")), "")
        self.assertEqual(int(float(cv.itemcget(strip, "width"))), 1)
        sx1, sx2, sy = flat_span(cv, strip)
        coords = cv.coords(strip)
        strip_h = max(coords[1::2]) - min(coords[1::2])
        self.assertAlmostEqual(strip_h, 26, places=0)
        self.assertAlmostEqual(sx1 - 18, strip_h / 2.0, places=0)
        self.assertAlmostEqual((1440 - 18) - sx2, strip_h / 2.0, places=0)

    def test_hero_uses_the_family_gradient_and_corner_light(self):
        self.app.deiconify()
        self.app.update()
        heroes = [c for c, _i in self.app._cards
                  if getattr(c, "_hero", False)]
        self.assertEqual(len(heroes), 1, "home has no hero card")
        hero = heroes[0]
        # Content frames sit on the token mix of both gradient ends.
        self.assertEqual(hero._fill, hub._mix(hub.BG_ALT, hub.BG, 0.5))
        rows = [i for i in hero.find_withtag("herofill")
                if hero.type(i) == "line"]
        self.assertGreater(len(rows), 40, "hero gradient was not painted")
        fills = {hero.itemcget(i, "fill") for i in rows}
        self.assertIn(hub.BG_ALT.lower(), fills)   # top row
        self.assertIn(hub.BG.lower(), fills)       # bottom row
        # Blue top-left / purple bottom-right corner light, low alpha only.
        washes = [i for i in hero.find_withtag("herofill")
                  if hero.type(i) == "oval"]
        self.assertGreaterEqual(len(washes), 4)
        for item in washes:
            self.assertNotIn(hero.itemcget(item, "fill"),
                             (hub.BLUE, hub.PURPLE), "wash is not low alpha")
        # No hand-written hex may survive in the hero paint path.
        for fn in (hub.Hub._build_home, hub.Hub._paint_hero,
                   hub.Hub._hero_fill):
            self.assertEqual(HEX.findall(inspect.getsource(fn)), [], fn)

    def test_wordmark_is_one_line_and_not_clipped(self):
        cv = self.app.wordmark
        self.assertEqual(int(cv.cget("height")), 44)
        width = int(cv.cget("width"))
        self.assertGreater(width, 120)
        texts = [cv.itemcget(i, "text") for i in cv.find_all()
                 if cv.type(i) == "text"]
        self.assertIn("Unbolt", texts)
        self.assertEqual("".join(t for t in texts if t in ("H", "u", "b")),
                         "Hub")
        # 20 px family wordmark (token TYPE_PX["wordmark"]) with 0.2 px
        # tracking, never the old hand-set 22 px.
        self.assertEqual(hub.F_WORDMARK,
                         ("Noto Sans", -tokens.TYPE_PX["wordmark"], "bold"))
        self.assertEqual(hub.WORDMARK_TRACK, 0.2)
        item = next(i for i in cv.find_all()
                    if cv.type(i) == "text" and
                    cv.itemcget(i, "text") == "Unbolt")
        # Tk reports a pixel font size back as points, so compare the real
        # rendered metrics with a font built from the token.
        name = cv.itemcget(item, "font")
        token_font = tkfont.Font(family=hub.SANS,
                                 size=-tokens.TYPE_PX["wordmark"],
                                 weight="bold")
        self.assertEqual(
            str(self.app.tk.call("font", "actual", name, "-family")),
            hub.SANS)
        self.assertEqual(
            int(self.app.tk.call("font", "metrics", name, "-linespace")),
            token_font.metrics("linespace"))
        # 0.2 px per-character tracking on the blue -> purple "Hub" glyphs.
        glyphs = {cv.itemcget(i, "text"): cv.coords(i)
                  for i in cv.find_all()
                  if cv.type(i) == "text" and
                  cv.itemcget(i, "text") in ("H", "u", "b")}
        font = tkfont.Font(font=cv.itemcget(item, "font"))
        self.assertAlmostEqual(glyphs["u"][0] - glyphs["H"][0],
                               font.measure("H") + hub.WORDMARK_TRACK,
                               places=2)
        self.assertAlmostEqual(glyphs["b"][0] - glyphs["u"][0],
                               font.measure("u") + hub.WORDMARK_TRACK,
                               places=2)
        # Every glyph sits inside the canvas width, so nothing is clipped.
        for item in cv.find_all():
            if cv.type(item) == "text":
                bbox = cv.bbox(item)
                self.assertIsNotNone(bbox)
                self.assertLessEqual(bbox[2], width)

    def test_light_dark_and_system_are_first_class(self):
        self.app._show_page("advanced")
        self.assertIn("system", self.app._theme_btns)
        self.assertIn("light", self.app._theme_btns)
        self.assertIn("dark", self.app._theme_btns)
        self.app._set_theme_mode("light")
        self.app.update()
        self.assertEqual(self.app.theme_mode, "light")
        self.assertEqual(self.app._theme, "light")
        self.assertEqual(hub.BG, "#F2F2F7")
        self.assertEqual(hub.SURFACE, "#FFFFFF")
        self.assertEqual(hub.TEXT, "#1C1C1E")
        self.assertEqual(self.app.page, "advanced")
        # The rebuilt page keeps its controls and its scrollable content.
        texts = []
        for w in walk(self.app):
            try:
                texts.append(str(w.cget("text")))
            except tk.TclError:
                pass
        self.assertIn("Theme, motion and display", "\n".join(texts))
        self.assertGreater(self.app.page_host.winfo_reqheight(), 400)
        self.app._set_theme_mode("dark")
        self.app.update()
        self.assertEqual(hub.BG, "#0A0C14")
        # System resolves through the same first-class path.
        self.app._set_theme_mode("system")
        self.app.update()
        self.assertIn(self.app._theme, ("light", "dark"))

    def test_header_icons_are_44px_and_dock_is_keyboard_reachable(self):
        self.assertGreaterEqual(len(self.app._icon_buttons), 3)
        for cv in self.app._icon_buttons:
            self.assertGreaterEqual(cv.winfo_reqheight(), 44)
            self.assertGreaterEqual(cv.winfo_reqwidth(), 44)
            self.assertIn(str(cv.cget("takefocus")), ("1", "True"))
        self.assertEqual(self.app._bg_canvas.cget("takefocus"), "1")
        first = self.app.page
        self.app._dock_key(1)
        self.app._dock_activate()
        self.app.update()
        self.assertNotEqual(self.app.page, first)
        self.app._show_page(first, animate=False)

    def test_aurora_is_cached_not_redrawn_per_frame(self):
        self.app.deiconify()
        self.app.geometry("1440x900+0+0")
        self.app.update()
        key = self.app._aurora_key
        self.assertIsNotNone(key)
        calls = []
        real = self.app._aurora_image

        def counting(w, h):
            calls.append((w, h))
            return real(w, h)

        self.app._aurora_image = counting
        self.app._on_shell_resize()
        self.assertEqual(calls, [])
        self.app._draw_dock()
        self.assertEqual(calls, [])

    def test_every_action_has_44px_focus_and_is_not_dead(self):
        buttons = button_widgets(self.app)
        self.assertGreaterEqual(len(buttons), 20)
        for b in buttons:
            text = str(b.cget("text"))
            self.assertGreaterEqual(b.winfo_reqheight(), 44,
                                    "target too small: " + text)
            self.assertGreaterEqual(int(b.cget("highlightthickness")), 2,
                                    "no focus ring: " + text)
            self.assertIn(str(b.cget("takefocus")), ("1", "True"),
                          "not keyboard reachable: " + text)
            if str(b.cget("state")) != "disabled":
                self.assertTrue(str(b.cget("command")).strip(),
                                "enabled but dead: " + text)
            if isinstance(b, hub.PillButton):
                self.assertEqual(b._radius, 12, "not a 12 px pill: " + text)
                self.assertGreaterEqual(b.winfo_reqheight(), 44, text)
        for key, info in self.app._accordions.items():
            header = info["header"]
            self.assertGreaterEqual(header.winfo_reqheight(), 44, key)
            self.assertIn(str(header.cget("takefocus")), ("1", "True"), key)
            self.assertGreaterEqual(int(header.cget("highlightthickness")), 2,
                                    key)

    def test_original_features_are_still_reachable(self):
        labels = []
        for w in walk(self.app):
            try:
                labels.append(str(w.cget("text")))
            except Exception:
                pass
        joined = "\n".join(labels)
        for text in [
                "RootForge", "Orbit", "PolyQon", "Device Wiki",
                "Rooting Methods", "Mirror and test labs", "Test labs",
                "Phone status", "Pairing PIN and QR", "Device scan (adb)",
                "Device vitals", "Network and pairing", "Phone apps (APK)",
                "Tool versions", "Glossary", "Reset tutorial",
                "Copy diagnostics", "Support Unbolt", "Check for updates"]:
            self.assertIn(text, joined)
        self.assertEqual(set(self.app.tool_meta),
                         {"rootforge", "orbit", "polyqon"})
        self.assertEqual(set(self.app.eco_state), set(
            p["pkg"] for p in hub.ECO_PKGS))
        self.assertEqual(set(self.app.dash_vals),
                         {"battery", "ram", "uptime"})

    # --------------------------------------------------- plain language ----
    def test_glossary_covers_every_required_jargon_term(self):
        terms = {t.lower(): d for t, d in hub.GLOSSARY}
        for term in ("adb", "apk", "deb", "lan broadcast", "xposed",
                     "module", "manifest", "checksum", "push update"):
            self.assertIn(term, terms)
            self.assertGreater(len(terms[term]), 20, term)
        labels = []
        for w in walk(self.app):
            try:
                labels.append(str(w.cget("text")))
            except Exception:
                pass
        joined = "\n".join(labels).lower()
        for phrase in ("lan broadcast", "push update", "apk", "deb",
                       "checksum", "manifest", "xposed", "module", "adb"):
            self.assertIn(phrase, joined)

    def test_helpful_blocked_states_for_adb_and_phone(self):
        self.app._adb = lambda: None
        self.app._render_eco_offline()
        self.app._refresh_phone_apps_hint()
        self.app._refresh_advanced_hints()
        self.assertIn("adb", self.app.phone_apps_hint.cget("text").lower())
        self.assertIn("adb", self.app.adb_chip.cget("text").lower())
        self.assertIn("adb", self.app.eco_state[
            "com.unbolt.hub"].cget("text").lower())

        self.app._adb = lambda: "/usr/bin/adb"
        self.app._eco_serial = None
        self.app._render_eco_offline()
        self.assertIn("phone",
                      self.app.eco_state["com.unbolt.hub"].cget("text").lower())

    def test_offline_network_state_is_explained(self):
        self.app._on_scan({"text": "No network found — connect to the same "
                                   "Wi-Fi as your phone and try again.",
                           "ok": False, "network": False})
        self.assertIn("no network", self.app.status.get().lower())
        self.assertIn("no network",
                      self.app.header_chip.cget("text").lower())

    def test_missing_updater_disables_the_check(self):
        old = hub._updater
        hub._updater = None
        try:
            self.app.update_result = None
            self.app._refresh_updates_page()
            self.assertEqual(str(self.app.update_primary.cget("state")),
                             "disabled")
            self.assertIn("unavailable",
                          self.app.update_status.cget("text").lower())
        finally:
            hub._updater = old

    def test_missing_tool_offers_get_it_not_a_dead_launch(self):
        texts = [str(b.cget("text")) for b in button_widgets(self.app)]
        self.assertNotIn("Launch", texts)
        self.assertIn("Get it ↗", texts)
        for meta in self.app.tool_meta.values():
            self.assertFalse(meta["installed"])

    def test_usb_only_phone_is_not_reported_as_no_phone(self):
        self.app.phone = None
        self.app._eco_serial = "SERIAL123"
        self.app._refresh_phone_ui()
        self.assertIn("USB phone connected",
                      self.app.phone_title.cget("text"))
        self.assertIn("USB", self.app.header_chip.cget("text"))
        self.assertIn("SERIAL123", self.app.phone_detail.cget("text"))

    # ------------------------------------------------------- tutorial ----
    def test_tutorial_three_steps_skip_marks_seen(self):
        self.assertFalse(self.app.prefs.get("tutorial_seen"))
        win = self.app._show_tutorial(force=True)
        self.app.update()
        texts = button_texts(win)
        self.assertIn("Skip", texts)
        self.assertIn("Next", texts)
        skip = next(b for b in button_widgets(win) if
                    b.cget("text") == "Skip")
        skip.invoke()
        self.app.update()
        self.assertTrue(self.app.prefs.get("tutorial_seen"))
        prefs = json.loads(hub._prefs_path().read_text())
        self.assertTrue(prefs.get("tutorial_seen"))
        self.assertTrue(prefs.get("onboarded"))
        self.assertFalse(win.winfo_exists())

    def test_reset_tutorial_is_advanced_and_replayable(self):
        self.app._mark_tutorial_seen()
        self.assertTrue(self.app.prefs["tutorial_seen"])
        called = []
        self.app._confirm = lambda *a, **k: True
        self.app._show_tutorial = lambda force=False: called.append(force)
        self.app._reset_tutorial()
        self.assertEqual(called, [True])
        self.assertFalse(self.app.prefs["tutorial_seen"])
        self.assertIn("Reset tutorial",
                      [str(b.cget("text")) for b in button_widgets(self.app)])

    def test_accordion_state_is_remembered(self):
        info = self.app._accordions["home.pairing"]
        self.assertFalse(info["open"])
        info["toggle"]()
        self.app.update_idletasks()
        prefs = json.loads(hub._prefs_path().read_text())
        self.assertTrue(prefs["accordions"]["home.pairing"])
        self.app.destroy()
        app2 = HeadlessHub()
        app2.withdraw()
        app2.update_idletasks()
        self.assertTrue(app2._accordions["home.pairing"]["open"])
        self.app = app2

    # -------------------------------------------------------- updates ----
    def test_push_update_requires_confirmation_and_does_not_download(self):
        self.app._eco_serial = "SERIAL123"
        self.app._eco_last = {"com.unbolt.hub": {"installed": "0.8.0"}}
        self.app.versions = {
            "unbolt-hub": {"apk": "/assets/unbolt-hub.apk",
                           "apkVersion": "0.9.0"}}
        self.app._adb = lambda: "/usr/bin/adb"
        self.app._confirm = lambda *a, **k: False
        called = []
        hub.download_apk = lambda url: called.append(url) or Path("/tmp/x")
        self.app._push_update("com.unbolt.hub")
        self.assertEqual(called, [])
        self.assertIn("cancelled", self.app.status.get().lower())

    def test_install_command_body_is_unchanged(self):
        self.assertEqual(
            hub.build_install_cmd("adb", "SERIAL", "/tmp/app.apk"),
            ["adb", "-s", "SERIAL", "install", "-r", "/tmp/app.apk"])

    def test_read_only_scan_never_runs_install(self):
        commands = []

        class Result:
            def __init__(self, stdout):
                self.stdout = stdout
                self.returncode = 0

        def fake_run(cmd, **kwargs):
            commands.append(cmd)
            if "dumpsys" in cmd:
                return Result("versionName=0.8.0\n")
            return Result("package:com.unbolt.hub\n"
                          "package:com.polyqon.app\n"
                          "package:com.polyqon.xposed\n")

        old_run = hub.subprocess.run
        hub.subprocess.run = fake_run
        try:
            out = hub.adb_ecosystem_scan("adb", "SERIAL")
        finally:
            hub.subprocess.run = old_run
        self.assertEqual(out["com.unbolt.hub"]["installed"], "0.8.0")
        self.assertTrue(commands)
        for cmd in commands:
            self.assertNotIn("install", cmd)
            self.assertEqual(cmd[0], "adb")
            self.assertEqual(cmd[1], "-s")

    # ------------------------------------------------------ preferences ----
    def test_motion_profile_has_four_options_and_migrates(self):
        # Four family profiles replace the old On/Off "Reduce motion" toggle.
        self.assertEqual(hub.MOTION_PROFILES,
                         ("auto", "full", "balanced", "reduced"))
        self.assertEqual(list(self.app._motion_btns), list(hub.MOTION_PROFILES))
        self.assertEqual(self.app._motion_pref, "auto")
        # Picking a profile persists it and mirrors the legacy boolean.
        self.app._set_motion_profile("full")
        self.assertEqual(self.app._motion_pref, "full")
        prefs = json.loads(hub._prefs_path().read_text())
        self.assertEqual(prefs["motion_profile"], "full")
        self.assertFalse(prefs["reduce_motion"])
        self.app._set_motion_profile("reduced")
        prefs = json.loads(hub._prefs_path().read_text())
        self.assertEqual(prefs["motion_profile"], "reduced")
        self.assertTrue(prefs["reduce_motion"])
        # An unknown value is ignored, never persisted.
        self.app._set_motion_profile("sideways")
        self.assertEqual(self.app._motion_pref, "reduced")
        # The resolver maps every option, and the OS switch still wins.
        old_system = hub._system_reduced_motion
        old_env = os.environ.pop("UNBOLT_REDUCED_MOTION", None)
        hub._system_reduced_motion = lambda: False
        try:
            self.assertEqual(hub._motion_profile("full"), "full")
            self.assertEqual(hub._motion_profile("balanced"), "balanced")
            self.assertEqual(hub._motion_profile("reduced"), "reduced")
            self.assertIn(hub._motion_profile("auto"),
                          ("full", "balanced", "reduced"))
            self.assertEqual(hub._motion_profile(True), "reduced")
            self.assertTrue(hub.reduced_motion_enabled(
                {"motion_profile": "reduced"}))
            self.assertFalse(hub.reduced_motion_enabled(
                {"motion_profile": "full"}))
            # Legacy booleans migrate: True -> reduced, False -> auto.
            for legacy, expected in ((True, "reduced"), (False, "auto")):
                hub._prefs_path().write_text(
                    json.dumps({"reduce_motion": legacy}))
                self.assertEqual(hub.load_prefs()["motion_profile"], expected)
            # And a stored four-option value is not overwritten by migration.
            hub._prefs_path().write_text(
                json.dumps({"reduce_motion": True,
                            "motion_profile": "balanced"}))
            self.assertEqual(hub.load_prefs()["motion_profile"], "balanced")
        finally:
            hub._system_reduced_motion = old_system
            if old_env is not None:
                os.environ["UNBOLT_REDUCED_MOTION"] = old_env
        # The legacy toggle entry point still works and writes both keys.
        self.app._toggle_motion()
        prefs = json.loads(hub._prefs_path().read_text())
        self.assertEqual(prefs["motion_profile"], "auto")
        self.assertFalse(prefs["reduce_motion"])
        self.assertEqual(self.app._profile, "reduced")  # OS switch forced it

    def test_command_palette_entry_meets_target(self):
        self.app.deiconify()
        self.app.update()
        self.app._open_palette()
        self.app.update()
        self.assertIsNotNone(self.app._palette)
        entries = [w for w in walk(self.app._palette)
                   if isinstance(w, tk.Entry)]
        self.assertEqual(len(entries), 1)
        self.assertGreaterEqual(entries[0].winfo_height(), 44)
        self.app._palette.destroy()
        self.app._palette = None

    def test_copy_diagnostics_has_undo(self):
        self.app.clipboard_clear()
        self.app.clipboard_append("before")
        self.app.update()
        self.app._copy_diagnostics()
        self.assertIn("Unbolt Hub desktop", self.app.clipboard_get())
        self.assertEqual(str(self.app.undo_copy_btn.cget("state")), "normal")
        self.app._undo_copy()
        self.assertEqual(self.app.clipboard_get(), "before")
        self.assertEqual(str(self.app.undo_copy_btn.cget("state")), "disabled")


if __name__ == "__main__":
    unittest.main()
