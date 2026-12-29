#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026, Unbolt Inc.

"""Capture the Unbolt Hub Vol.4 screenshots (dark and light).

Run under Xvfb from the repo root:

    xvfb-run -a -s '-screen 0 1440x900x24' \
        python3 desktop/tests/capture_screenshots.py

Default output: /tmp/unbolt-build/desktop-overhaul/hub/
Every page (Home/Tools/Updates/Advanced/About) is written in dark and light at
1440x900 and 960x640, plus close-ups of the hero, a card corner and the dock.
The demo data is fake and no adb/network call is made.
"""
import argparse
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

DESKTOP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(DESKTOP))

import hub  # noqa: E402


class DemoHub(hub.Hub):
    def _start_listener(self):
        self.listener_ok = True

    def _watch_usb(self):
        pass

    def _check_versions(self):
        pass

    def _maybe_show_tutorial(self):
        pass


def capture(widget, path):
    path = Path(path)
    if not shutil.which("import"):
        raise SystemExit("ImageMagick 'import' is required for screenshots")
    subprocess.run(["import", "-window", hex(widget.winfo_id()), str(path)],
                   check=True)
    print("wrote", path)


def closeup(src, dst, box, scale=3):
    """Magnified crop so the 24 px card / 16 px pill radii are verifiable."""
    if not hub.HAS_PIL:
        return
    try:
        from PIL import Image
        img = Image.open(src).crop(box)
        img = img.resize((img.width * scale, img.height * scale),
                         Image.LANCZOS)
        img.save(dst)
        print("wrote", dst)
    except Exception as exc:
        print("closeup skipped:", dst, exc)


def settle(app, seconds=0.3):
    app.update()
    time.sleep(seconds)
    app.update()
    # Park the X pointer in the top-left corner so a hover tint on whichever
    # row happens to sit under the virtual cursor does not leak into the shot.
    try:
        app.event_generate("<Motion>", warp=True, x=2, y=2)
        app.update()
    except Exception:
        pass


def demo_data(app):
    app.phone_ip = "192.0.2.42"
    app._eco_serial = "R58MEXAMPLE"
    app.versions = {
        "unbolt-hub": {"version": hub.VERSION, "apkVersion": "0.9.0",
                       "apk": "/assets/apk/unbolt-hub-0.9.0.apk"},
        "polyqon": {"version": "2.1.4", "apkVersion": "2.1.4",
                    "apk": "/assets/apk/polyqon-2.1.4.apk",
                    "xposed": "/assets/apk/polyqon-xposed-2.1.4.apk"},
        "rootforge": {"version": "1.7.0"},
        "orbit": {"version": "2.3.1"},
    }
    app.update_result = {"update": False, "latest": hub.VERSION,
                         "notes": "Vol.4 shell",
                         "url": hub.SITE + "/downloads/", "error": None}
    app.last_checked = time.time()
    app.network_ok = True
    app._on_phone({
        "app": "unbolt-hub", "brand": "samsung", "model": "SM-G991B",
        "android": "16", "root": "yes", "pin": app.pair_pin,
        "soc": "exynos2100", "kernel": "5.10.198"}, "192.0.2.42")
    app._on_eco({"serial": "R58MEXAMPLE", "data": {
        "com.unbolt.hub": {"installed": "0.8.1"},
        "com.polyqon.app": {"installed": "2.1.4"},
        "com.polyqon.xposed": {"installed": "2.1.3"},
    }})
    app._on_dash({"serial": "R58MEXAMPLE", "data": {
        "level": 82, "status": 3, "memtotal": 7500000,
        "memavailable": 2300000, "uptime": 93784}})
    app._refresh_phone_ui()
    app._render_tool_cards()
    app._refresh_updates_page()
    app._refresh_advanced_hints()
    app._refresh_listener_ui()
    app._set_status("Found Samsung SM-G991B on the LAN — read-only info "
                    "received.", "ok")


PAGES = [("home", "home"), ("tools", "tools"), ("updates", "updates"),
         ("advanced", "advanced"), ("about", "about")]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default="/tmp/unbolt-build/desktop-overhaul/hub")
    args = parser.parse_args()
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory() as tmp:
        os.environ["XDG_CONFIG_HOME"] = tmp
        os.environ["UNBOLT_REDUCED_MOTION"] = "1"
        os.environ.pop("UNBOLT_THEME", None)
        cfg = Path(tmp) / "unbolt" / (hub.APP_ID + ".json")
        cfg.parent.mkdir(parents=True, exist_ok=True)
        cfg.write_text(json.dumps({
            "tutorial_seen": True, "onboarded": True,
            "theme": "dark", "ui_scale": "system",
            "reduce_motion": True,
            "accordions": {},
        }))

        # Deterministic demo tools and versions.
        hub.find_rootforge = lambda: ["/usr/bin/true"]
        hub.find_orbit = lambda: ["/usr/bin/true"]
        hub.find_polyqon = lambda: ["/usr/bin/true"]
        real_which = hub.shutil.which
        hub.shutil.which = lambda name: (
            "/usr/bin/" + name if name in ("adb", "scrcpy")
            else real_which(name))
        hub.dpkg_version = lambda pkg: {
            "rootforge": "1.7.0", "orbit-fusclient": "2.3.1"}.get(pkg)

        app = DemoHub(theme="dark")
        app.geometry("1440x900+0+0")
        app.deiconify()
        app.update()
        app._adb = lambda: "/usr/lib/android-sdk/platform-tools/adb"
        demo_data(app)
        settle(app)

        for theme in ("dark", "light"):
            app._set_theme_mode(theme)
            app._set_status("Found Samsung SM-G991B on the LAN — read-only "
                            "info received.", "ok")
            for size in ("1440x900", "960x640"):
                w, h = (int(v) for v in size.split("x"))
                app.geometry("%s+0+0" % size)
                settle(app)
                for key, name in PAGES:
                    app._show_page(key)
                    settle(app)
                    capture(app, out / ("%s-%s-%s.png" %
                                        (theme, name, size)))
            # Close-ups from the 1440x900 home shot: hero, card corner, dock.
            src = out / ("%s-home-1440x900.png" % theme)
            closeup(src, out / ("closeup-%s-hero.png" % theme),
                    (0, 96, 760, 300), 2)
            closeup(src, out / ("closeup-%s-corner.png" % theme),
                    (84, 88, 300, 230), 3)
            closeup(src, out / ("closeup-%s-dock.png" % theme),
                    (0, 800, 620, 900), 3)

        # One extra state for review: the command palette.
        app._set_theme_mode("dark")
        app.geometry("1440x900+0+0")
        app._show_page("home")
        settle(app)
        app._open_palette()
        settle(app)
        capture(app._palette, out / "dark-command-palette.png")
        app._palette.destroy()
        app._palette = None

        app.destroy()


if __name__ == "__main__":
    main()
