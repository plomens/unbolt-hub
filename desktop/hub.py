#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026, Unbolt Inc.

"""Unbolt Hub — the desktop mirror of the Unbolt Hub phone app. v0.8.0

Five destinations: Home, Tools, Updates, Advanced and More. Launches RootForge,
Orbit and PolyQon, links to the device wiki and methods, listens on the LAN for
the Unbolt Hub phone app's read-only device broadcast, and checks versions.json
for tool updates via the shared updater module (update banner + Check for
Updates). Zero dependencies beyond tkinter.

Desktop extras:
- Device scan: read-only adb scan of com.unbolt.hub / com.polyqon.app /
  com.polyqon.xposed, with version state vs the live manifest apkVersion.
- Push Update: user-confirmed `adb install -r` of the site APK. The command
  construction is verified against a stubbed subprocess in the test harness;
  the real run is gated behind a confirmation dialog and never auto-runs.
- Device Dashboard: read-only device vitals (battery / RAM / uptime).

The read-only probe helpers below and build_install_cmd() are intentionally
unchanged — the 2026 UX pass only adds guards, labels and clearer state.
"""
import hashlib
import json
import ipaddress
import math
import os
import queue
import random
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
import urllib.request
import webbrowser
from pathlib import Path

try:
    import tkinter as tk
    import tkinter.font as tkfont
except ImportError:
    print("unbolt hub needs python3-tk — install it: sudo apt install python3-tk")
    sys.exit(1)

# ---- canonical family tokens (generated: ~/UnboltLauncher/tokens) ----------
# Every colour, the accent order, the shell geometry and the motion profile
# names come from this one module, so Hub cannot drift from Home, RootForge,
# Orbit or PolyQon. The module ships next to hub.py.
_here = Path(__file__).resolve().parent
if str(_here) not in sys.path:
    sys.path.insert(0, str(_here))
import unbolt_tokens  # noqa: E402  (path is set up just above)


def _mix(hexa, hexb, t):
    """Blend two hex colours (t=0 -> a, t=1 -> b)."""
    a = tuple(int(hexa[i:i + 2], 16) for i in (1, 3, 5))
    b = tuple(int(hexb[i:i + 2], 16) for i in (1, 3, 5))
    return "#%02x%02x%02x" % tuple(round(x + (y - x) * t) for x, y in zip(a, b))


def _rounded_points(x1, y1, x2, y2, radius, steps=12):
    """Sample a true rounded-rectangle path (quarter-circle arcs).

    Tk's `smooth=True` polygon is a spline, not a fixed-radius corner. This
    traces each corner explicitly so a 24 px card and a 16 px pill keep their
    radius at every size. The extra arc points read as an anti-aliased-ish
    curve on Tk 8.6, which has no native path AA.
    """
    import math
    radius = max(0.0, min(float(radius), (x2 - x1) / 2.0, (y2 - y1) / 2.0))
    if radius <= 0:
        return [x1, y1, x2, y1, x2, y2, x1, y2]
    steps = max(3, int(steps))
    pts = []
    corners = [
        (x2 - radius, y1 + radius, -90.0, 0.0),     # top-right
        (x2 - radius, y2 - radius, 0.0, 90.0),      # bottom-right
        (x1 + radius, y2 - radius, 90.0, 180.0),    # bottom-left
        (x1 + radius, y1 + radius, 180.0, 270.0),   # top-left
    ]
    for cx, cy, start, end in corners:
        for i in range(steps + 1):
            ang = math.radians(start + (end - start) * (i / float(steps)))
            pts.extend([cx + radius * math.cos(ang),
                        cy + radius * math.sin(ang)])
    return pts


# ---- theme (Unbolt Vol.5 family system — one source: unbolt_tokens) --------
# The palette is no longer hand-maintained here. THEMES is built from the
# canonical token module and keeps Hub's historical key names, so every call
# site (BG, SURFACE, BORDER, …) and every test keeps working:
#   panel = surface, panel_alt = surface_alt, panel_high = surface_high,
#   border = line, ink = on_accent, everything else is a 1:1 token.
# Both palettes are first class; the shell is rebuilt when the mode changes so
# no widget keeps a stale surface colour.
THEME_TOKEN_MAP = {
    "bg": "bg",
    "bg_alt": "bg_alt",
    "panel": "surface",
    "panel_alt": "surface_alt",
    "panel_high": "surface_high",
    "border": "line",
    "text": "text",
    "dim": "dim",
    "blue": "blue",
    "purple": "purple",
    "cyan": "cyan",
    "green": "green",
    "gold": "gold",
    "lava": "lava",
    "ink": "on_accent",
}


def theme_from_tokens(palette):
    """Map one canonical token palette onto Hub's historical key names."""
    return {key: palette[token] for key, token in THEME_TOKEN_MAP.items()}


THEMES = {name: theme_from_tokens(palette)
          for name, palette in unbolt_tokens.THEMES.items()}
DARK = THEMES["dark"]
LIGHT = THEMES["light"]


def _install_tokens(name):
    """Make one palette the active module-level token set."""
    p = THEMES.get(name, DARK)
    globals().update({
        "BG": p["bg"], "BG_ALT": p["bg_alt"],
        "SURFACE": p["panel"], "SURFACE_2": p["panel_alt"],
        "SURFACE_3": p["panel_high"], "BORDER": p["border"],
        "TEXT": p["text"], "DIM": p["dim"],
        "MUTED": p["dim"],
        "BLUE": p["blue"], "PURPLE": p["purple"], "CYAN": p["cyan"],
        "GREEN": p["green"], "GOLD": p["gold"], "LAVA": p["lava"],
        "BORDER_HOT": p["blue"], "INK": p["ink"],
        # aliases kept for older call sites / tests
        "GLASS": p["panel"], "STROKE": p["border"],
        "BG_TOP": p["bg_alt"], "BG_BOTTOM": p["bg"], "AMBER": p["gold"],
    })


_install_tokens("dark")

# Light mode uses the same three family hints as the other desktop apps, but
# much softer than the full-strength dark aurora.
AURORA_LIGHT_ALPHAS = (0.16, 0.12, 0.10)
# The content frames are opaque on Tk, so a 9% family-blue wash carries the
# same pastel page tone behind the white cards. Dark mode keeps BG exactly.
PAGE_WASH = 0.09


def _light_page_bg():
    return _mix(BG, BLUE, PAGE_WASH)


SANS = "Noto Sans"
MONO = "Noto Sans Mono"
WRAP = 720               # body/help wrap at the 960 px minimum window


def _px(family, size, weight="normal"):
    """Font tuple in actual screen pixels (negative Tk size).

    Vol.5 type scale: hero 34–38, card titles 18–20, body 15–16,
    secondary 13–14, micro 11–12. No 8–10 px body copy anywhere.
    """
    return (family, -int(size), weight)


def _font(spec):
    """Build a tkfont.Font from a _px tuple, keeping the pixel size.

    tkfont.Font(font=("Noto Sans", -20, "bold")) treats the family as a font
    *name* and quietly falls back to a 14 pt font, so anything that measures
    or draws with an explicit pixel size must build the font by keyword.
    """
    family, size = spec[0], spec[1]
    weight = spec[2] if len(spec) > 2 else "normal"
    return tkfont.Font(family=family, size=size, weight=weight)


# ---- Vol.5 type scale (pixel sizes; kept in sync with the Command Center) ----
F_DISPLAY = _px(SANS, 36, "bold")      # Home hero
F_DISPLAY_SM = _px(SANS, 30, "bold")   # Updates / About hero
F_TITLE = _px(SANS, 19, "bold")        # card titles
F_HEAD = _px(SANS, 16, "bold")         # in-card headings
F_BODY = _px(SANS, 15)                 # body copy
F_SEC = _px(SANS, 13)                  # secondary text
F_MICRO = _px(SANS, 12)                # micro text
F_SECTION = _px(MONO, unbolt_tokens.TYPE_PX["section"], "bold")  # uppercase
F_CHIP = _px(SANS, 11, "bold")         # status chips
F_DOCK_LABEL = _px(SANS, 10, "bold")   # dock cell labels
F_BTN = _px(SANS, 14, "bold")          # button text
F_STATUS = _px(SANS, 12)               # status strip
F_MONO = _px(MONO, 12)
F_MONO_B = _px(MONO, 13, "bold")
F_MONO_LG = _px(MONO, 15, "bold")
# 20 px family wordmark (token TYPE_PX["wordmark"]) with 0.2 px tracking.
F_WORDMARK = (SANS, -unbolt_tokens.TYPE_PX["wordmark"], "bold")
WORDMARK_TRACK = 0.2

# ---- Vol.5 geometry (matches the RootForge Command Center) -----------------
CONTENT_MAX = 1200        # centered content cap (Vol.4 contract)
CONTENT_MARGIN = 18       # side margin
CARD_PAD = 22             # inside a card (20–24 range)
CARD_SHELL_INSET = 2      # RoundedSurface inset so content sits at 24 px
CARD_BAND = 13            # reserved gradient top band height per card
GLOW_MARGIN = 12          # room outside each card for a real blurred halo
GUTTER = 16               # gap between cards
# Family card motion: hover lifts 2 px, press pushes 2 px down (CARD.lift).
CARD_LIFT = int(unbolt_tokens.CARD["lift"])

NAV = [
    ("home", "Home"),
    ("tools", "Tools"),
    ("updates", "Updates"),
    ("advanced", "Advanced"),
    ("about", "More"),
]
# Hub's five-slot family order, straight from the token module:
# blue → purple → cyan → green → gold. Never hand-maintained again.
ACCENT_ORDER = tuple(unbolt_tokens.ACCENT_ORDER)
TAB_ACCENTS = {key: ACCENT_ORDER[i % len(ACCENT_ORDER)]
               for i, (key, _label) in enumerate(NAV)}


def accent_for(key):
    return globals().get(TAB_ACCENTS.get(key, "blue").upper(), BLUE)


def _run_quiet(cmd, timeout=2):
    try:
        r = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
        return (r.stdout or "").strip()
    except Exception:
        return ""


def _system_theme():
    """Best-effort OS theme. Dark remains the family default."""
    env = os.environ.get("UNBOLT_THEME", "").strip().lower()
    if env in ("light", "dark"):
        return env
    if os.name == "nt":
        try:
            import winreg
            key = winreg.OpenKey(
                winreg.HKEY_CURRENT_USER,
                r"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize")
            value, _ = winreg.QueryValueEx(key, "AppsUseLightTheme")
            return "light" if int(value) else "dark"
        except Exception:
            pass
    elif sys.platform == "darwin":
        try:
            r = subprocess.run(
                ["defaults", "read", "-g", "AppleInterfaceStyle"],
                capture_output=True, text=True, timeout=2)
            if "dark" in (r.stdout or "").lower():
                return "dark"
            if r.returncode != 0:
                return "light"   # the key is absent in light mode
        except Exception:
            pass
    else:
        scheme = _run_quiet(
            ["gsettings", "get", "org.gnome.desktop.interface", "color-scheme"])
        if "dark" in scheme.lower():
            return "dark"
        if "light" in scheme.lower():
            return "light"
        theme = os.environ.get("GTK_THEME", "") + " " + _run_quiet(
            ["gsettings", "get", "org.gnome.desktop.interface", "gtk-theme"])
        if "dark" in theme.lower():
            return "dark"
        if "light" in theme.lower():
            return "light"
    return "dark"


def resolve_theme(mode):
    if mode in ("light", "dark"):
        return mode
    return _system_theme()


def _enable_hidpi():
    """Declare per-monitor DPI awareness on Windows before Tk starts.

    Without it Windows renders the window at 96 DPI and bitmap-stretches it on
    scaled displays, which is where "blurry Tk text" comes from. No-op elsewhere.
    """
    if os.name != "nt":
        return
    try:
        import ctypes
        try:
            ctypes.windll.shcore.SetProcessDpiAwareness(2)   # PER_MONITOR_AWARE_V2
        except Exception:
            ctypes.windll.user32.SetProcessDPIAware()
    except Exception:
        pass


# ---- Alive UI motion profiles (shared language: see ALIVE-UI-2026-11) ----
def _mem_total_gb():
    """Approximate installed RAM in GB; 0 when the platform cannot say."""
    try:
        with open("/proc/meminfo", encoding="ascii", errors="ignore") as f:
            for line in f:
                if line.startswith("MemTotal:"):
                    return int(line.split()[1]) / 1048576.0
    except Exception:
        pass
    return 0.0


def _auto_motion_tier():
    """Auto: high -> full, mid -> balanced, low -> reduced."""
    cores = os.cpu_count() or 2
    mem = _mem_total_gb()
    if mem >= 7 and cores >= 8:
        return "full"
    if mem >= 5 and cores >= 6:
        return "balanced"
    if mem <= 0:
        # /proc/meminfo is unavailable (e.g. Windows). Be conservative.
        return "balanced" if cores >= 6 else "reduced"
    return "reduced"


MOTION_PROFILES = tuple(unbolt_tokens.MOTION_PROFILES)   # auto/full/balanced/reduced


def _motion_profile(profile="auto", reduced_override=False):
    """Resolve the effective profile from a stored preference.

    `profile` is one of MOTION_PROFILES. `auto` uses the hardware tier;
    `full`/`balanced`/`reduced` are explicit. A legacy boolean is still
    accepted (True -> reduced, False -> auto) so old prefs and old call
    shapes keep working. UNBOLT_MOTION=full|balanced|reduced is an explicit
    environment override, and the OS reduced-motion switch always wins, so
    Reduced is genuinely static.
    """
    if isinstance(profile, bool):          # legacy `_motion_profile(True)`
        reduced_override, profile = profile, "auto"
    profile = str(profile or "auto").strip().lower()
    if profile not in MOTION_PROFILES:
        profile = "auto"
    env = os.environ.get("UNBOLT_MOTION", "auto").strip().lower()
    if env in MOTION_PROFILES and env != "auto":
        profile = env
    if reduced_override or _system_reduced_motion():
        return "reduced"
    if profile == "reduced":
        return "reduced"
    if profile in ("full", "balanced"):
        return profile
    return _auto_motion_tier()


# Flat section tones were used by the old scrolling layout. The 2026 shell
# gives every screen a single BG surface and rounded cards, so only the
# aliases above are kept.

SITE = "https://www.getyahrootback.com"
BROADCAST_PORT = 45813
TCP_PORT = 45815
VERSION = "0.8.0"

# adb: PATH first, then the platform-tools location shipped on this workstation
ADB_FALLBACK = "/usr/lib/android-sdk/platform-tools/adb"

# Unbolt package ecosystem on the phone — scanned read-only via adb (pm list
# packages + dumpsys package). Each row's state is compared against the live
# versions.json apkVersion field of its tool entry; the artifact to push comes
# from the apk/xposed URL in the same entry.
ECO_PKGS = [
    {"pkg": "com.unbolt.hub",     "title": "Unbolt Hub",
     "tool": "unbolt-hub", "apk_field": "apk"},
    {"pkg": "com.polyqon.app",    "title": "PolyQon",
     "tool": "polyqon", "apk_field": "apk"},
    {"pkg": "com.polyqon.xposed", "title": "PolyQon Xposed",
     "tool": "polyqon", "apk_field": "xposed"},
]

# vendored qrcode (pure python) for the pair QR
_vendor = Path(__file__).resolve().parent / "vendor"
if _vendor.is_dir():
    sys.path.insert(0, str(_vendor))
try:
    import qrcode as _qr
    from PIL import Image as _pimg
    from PIL import ImageTk as _imtk
    HAS_QR = True
    HAS_PIL = True
except Exception:
    HAS_QR = False
    HAS_PIL = False

# shared update checker — ships next to hub.py (same dir), Tk-free, pure
_appdir = Path(__file__).resolve().parent
if str(_appdir) not in sys.path:
    sys.path.insert(0, str(_appdir))
try:
    import updater as _updater   # canonical compare: updater.check / .is_newer
except Exception:
    _updater = None              # degrade silently (no banner, no button-op)


# ------------------------------------------------- device probes (pure) ----
# Read-only adb helpers, Tk-free so the test harness can call them directly
# (with stubs) and the real device can be probed without touching the UI.
def adb_ecosystem_scan(adb, serial, timeout=20):
    """Read-only scan of the three Unbolt packages on the phone.

    `pm list packages` + `dumpsys package | versionName` per package — one
    shared fetch of all three, returned as a single dict (the app marshals it
    over the mailbox). Never installs or modifies anything on the device.
    Returns {pkg: {"installed": versionName|None|"?"}}.
    """
    out = {}
    for spec in ECO_PKGS:
        rec = {"installed": None}
        try:
            r = subprocess.run([adb, "-s", serial, "shell", "pm", "list",
                                "packages", spec["pkg"]],
                               capture_output=True, text=True, timeout=timeout)
        except Exception:
            rec["installed"] = "?"          # adb hiccup — presence unknown
            out[spec["pkg"]] = rec
            continue
        if spec["pkg"] not in (r.stdout or ""):
            out[spec["pkg"]] = rec          # truly not installed
            continue
        rec["installed"] = "?"
        try:
            r = subprocess.run([adb, "-s", serial, "shell", "dumpsys",
                                "package", spec["pkg"]],
                               capture_output=True, text=True,
                               timeout=timeout + 10)
            for line in (r.stdout or "").splitlines():
                line = line.strip()
                if line.startswith("versionName="):
                    rec["installed"] = line.split("=", 1)[1].strip()
                    break
        except Exception:
            pass                            # stays "?" (installed, version n/a)
        out[spec["pkg"]] = rec
    return out


def adb_dashboard_scan(adb, serial, timeout=15):
    """Read-only device vitals: battery, RAM, uptime. Never writes."""
    d = {}
    try:
        r = subprocess.run([adb, "-s", serial, "shell", "dumpsys", "battery"],
                           capture_output=True, text=True, timeout=timeout)
        for line in (r.stdout or "").splitlines():
            line = line.strip()
            if line.startswith("level:"):
                try:
                    d["level"] = int(line.split(":", 1)[1].strip())
                except Exception:
                    pass
            elif line.startswith("status:"):
                try:
                    d["status"] = int(line.split(":", 1)[1].strip())
                except Exception:
                    pass
    except Exception:
        pass
    try:
        r = subprocess.run([adb, "-s", serial, "shell", "cat", "/proc/meminfo"],
                           capture_output=True, text=True, timeout=timeout)
        for line in (r.stdout or "").splitlines():
            parts = line.split()
            if len(parts) >= 2 and parts[0] in ("MemTotal:", "MemAvailable:"):
                try:
                    d[parts[0].lower().rstrip(":")] = int(parts[1])
                except Exception:
                    pass
    except Exception:
        pass
    try:
        r = subprocess.run([adb, "-s", serial, "shell", "cat", "/proc/uptime"],
                           capture_output=True, text=True, timeout=timeout)
        d["uptime"] = float((r.stdout or "").split()[0])
    except Exception:
        pass
    for key, prop in (("verifiedbootstate", "ro.boot.verifiedbootstate"),
                      ("flash_locked", "ro.boot.flash.locked"),
                      ("build", "ro.build.display.id")):
        try:
            r = subprocess.run([adb, "-s", serial, "shell", "getprop", prop],
                               capture_output=True, text=True,
                               timeout=timeout)
            value = (r.stdout or "").strip()
            if value:
                d[key] = value
        except Exception:
            pass
    try:
        r = subprocess.run([adb, "-s", serial, "shell", "df", "-k", "/data"],
                           capture_output=True, text=True, timeout=timeout)
        lines = [ln.split() for ln in (r.stdout or "").splitlines()]
        for parts in lines:
            if len(parts) >= 4 and parts[-1] == "/data":
                d["storage_total"] = int(parts[1])
                d["storage_used"] = int(parts[2])
                break
    except Exception:
        pass
    return d


def build_install_cmd(adb, serial, apk_path):
    """The exact push-update install command.

    The test harness verifies this construction with a stubbed subprocess;
    the app only runs it after the user confirms in a dialog — it is never
    fired automatically and never in tests against a real device.
    """
    return [adb, "-s", serial, "install", "-r", str(apk_path)]


ALLOWED_DOWNLOAD_HOSTS = {"getyahrootback.com", "www.getyahrootback.com"}


def _validate_download_url(url):
    from urllib.parse import urlsplit, urlunsplit
    u = urlsplit(str(url or ""))
    if u.scheme != "https" or (u.hostname or "").lower() not in ALLOWED_DOWNLOAD_HOSTS:
        raise ValueError("download URL not allowed: " + str(url)[:120])
    path = u.path or ""
    if not path.startswith("/downloads/") or ".." in path:
        raise ValueError("download path not allowed: " + str(url)[:120])
    return urlunsplit((u.scheme, u.netloc, path, u.query, ""))


def download_apk(url, expected_sha256=None, timeout=180):
    """Stream an APK to a fresh temp file and verify its SHA-256.

    Fails closed: a missing or mismatched hash raises ValueError so the
    caller never installs an unverified artifact.
    """
    expected = (expected_sha256 or "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", expected):
        raise ValueError("missing or invalid expected SHA-256 for APK download")
    safe_url = _validate_download_url(url)
    tmp = tempfile.NamedTemporaryFile(delete=False, suffix=".apk")
    tmp.close()
    digest = hashlib.sha256()
    req = urllib.request.Request(safe_url, headers={"User-Agent": "unbolt-hub/" + VERSION})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r, \
                open(tmp.name, "wb") as f:
            while True:
                chunk = r.read(1024 * 256)
                if not chunk:
                    break
                digest.update(chunk)
                f.write(chunk)
        got = digest.hexdigest()
        if got != expected:
            raise ValueError(
                "SHA-256 mismatch for downloaded APK (expected %s, got %s)"
                % (expected, got))
    except Exception:
        try:
            os.unlink(tmp.name)
        except Exception:
            pass
        raise
    return Path(tmp.name)


def fmt_uptime(seconds):
    seconds = int(max(0, seconds))
    d, s = divmod(seconds, 86400)
    h, s = divmod(s, 3600)
    m, s = divmod(s, 60)
    return ("%dd " % d if d else "") + "%02d:%02d:%02d" % (h, m, s)


def fmt_ram(total_kb, avail_kb):
    used = max(0, total_kb - avail_kb)
    return "%.1f / %.1f GB" % (used / 1e6, total_kb / 1e6)


def find_cmd(*names):
    for n in names:
        p = shutil.which(n)
        if p:
            return p
    return None


def find_polyqon():
    p = find_cmd("polyqon-gui", "polyqon")
    if p:
        return [p]
    candidates = [
        Path.home() / "Desktop" / "polyqon_gui.py",
        Path("/usr/lib/polyqon/polyqon_gui.py"),
        Path(__file__).resolve().parent / "polyqon_gui.py",
    ]
    for c in candidates:
        if c.exists():
            return [sys.executable, str(c)]
    if os.name == "nt":
        for c in [Path.home() / "Desktop" / "PolyQon.exe", Path.cwd() / "PolyQon.exe"]:
            if c.exists():
                return [str(c)]
    return None


def find_rootforge():
    p = find_cmd("rootforge-gui", "rootforge")
    if p:
        return [p]
    if os.name == "nt":
        for c in [Path.home() / "Desktop" / "RootForge.exe", Path.cwd() / "RootForge.exe"]:
            if c.exists():
                return [str(c)]
    return None


def find_orbit():
    p = find_cmd("orbit")
    if p:
        return [p]
    if os.name == "nt":
        for c in [Path.home() / "Desktop" / "Orbit.exe", Path.cwd() / "Orbit.exe"]:
            if c.exists():
                return [str(c)]
    return None


def dpkg_version(pkg):
    """Installed deb version, or None."""
    try:
        r = subprocess.run(["dpkg-query", "-W", "-f=${Version}", pkg],
                           capture_output=True, text=True, timeout=10)
        v = r.stdout.strip()
        return v or None
    except Exception:
        return None


# ---------------------------------------------------------- preferences ----
APP_ID = "unbolt-hub"
DEFAULT_ACCORDIONS = {
    "home.pairing": False,
    "tools.mirror": False,
    "tools.learn": False,
    "updates.versions": False,
    "updates.phone_apps": False,
    "advanced.appearance": False,
    "advanced.device": True,
    "advanced.vitals": False,
    "advanced.network": False,
    "advanced.troubleshoot": False,
    "advanced.tutorial": False,
    "advanced.glossary": False,
}

DEFAULT_PREFS = {
    "tutorial_seen": False,
    "onboarded": False,
    # Four-option family control: auto / full / balanced / reduced.
    "motion_profile": "auto",
    # Legacy boolean, kept in sync so older builds and tests still read it.
    "reduce_motion": None,
    "theme": "system",
    "ui_scale": "system",
    "accordions": {},
}

GLOSSARY = [
    ("adb", "Android Debug Bridge — the USB link Hub uses to read your phone. "
            "Hub only reads here; it never changes the phone from this screen."),
    ("APK", "The installable app file for Android, like a .exe on Windows."),
    ("DEB", "The installer package for Linux desktops such as Ubuntu or Debian."),
    ("LAN broadcast", "A short message your phone sends only on your local "
                      "Wi-Fi so Hub can find it. It never leaves your network."),
    ("Xposed", "The module loader PolyQon uses for deeper theming. It is "
               "optional; the PolyQon app works without it."),
    ("Module", "An add-on that extends an app. A PolyQon Xposed module is "
               "optional and can be removed again."),
    ("Manifest", "The version list Hub downloads from getyahrootback.com to "
                 "compare what you have with what is published."),
    ("Checksum", "A SHA-256 fingerprint of a download. If it matches the "
                 "published value, the file arrived intact and complete."),
    ("Push update", "Installs the newest APK on your phone over USB with adb. "
                    "It changes the phone, so Hub always asks before running it."),
    ("scrcpy", "Open-source screen mirroring. It needs no account; Hub only "
               "launches it and does not record the screen."),
    ("Root", "Administrator access on Android. RootForge explains the risks; "
             "Hub itself never roots a phone."),
]

TUTORIAL_STEPS = [
    ("Connect your phone",
     "Plug in with USB debugging on, or tap Find my phone to discover the "
     "Hub app over Wi-Fi. Hub only reads device info."),
    ("Pick one thing",
     "Launch a tool from Tools, or open Updates to keep the desktop app and "
     "the phone apps current. Every action says what it changes."),
    ("Fix or undo",
     "Advanced has device checks, the glossary and Reset tutorial. Push "
     "updates always ask first, and Downloads keeps the previous release."),
]

TOOL_SPECS = [
    {
        "name": "RootForge",
        "key": "rootforge",
        "desc": "Rooting toolkit with device profiles, every method and an "
                "unlock wizard.",
        "help": "RootForge does the rooting. Hub only launches it; nothing is "
                "changed until you choose a method inside RootForge.",
        "find": lambda: find_rootforge(),
        "pkg": "rootforge",
    },
    {
        "name": "Orbit",
        "key": "orbit",
        "desc": "Samsung firmware straight from Samsung's update servers. "
                "Full speed, no login.",
        "help": "Orbit downloads firmware only. Flashing is a separate, "
                "explicit step inside Orbit.",
        "find": lambda: find_orbit(),
        "pkg": "orbit-fusclient",
    },
    {
        "name": "PolyQon",
        "key": "polyqon",
        "desc": "Open-source One UI theming built from scratch.",
        "help": "One UI is Samsung's Android interface. PolyQon applies themes "
                "on supported Samsung phones. The PolyQon Xposed module is "
                "optional and lives on the phone.",
        "find": lambda: find_polyqon(),
        "pkg": None,
    },
]

DPKG_NAMES = {"rootforge": "rootforge", "orbit": "orbit-fusclient"}


def _prefs_path():
    base = os.environ.get("XDG_CONFIG_HOME") or os.path.join(
        os.path.expanduser("~"), ".config")
    return Path(base) / "unbolt" / (APP_ID + ".json")


def load_prefs():
    """Read remembered tutorial/accordion state; never raises."""
    data = {}
    try:
        raw = _prefs_path().read_text(encoding="utf-8")
        parsed = json.loads(raw)
        if isinstance(parsed, dict):
            data = parsed
    except Exception:
        data = {}
    prefs = dict(DEFAULT_PREFS)
    prefs.update(data)
    if not isinstance(prefs.get("accordions"), dict):
        prefs["accordions"] = {}
    if prefs.get("theme") not in ("system", "light", "dark"):
        prefs["theme"] = "system"
    if str(prefs.get("ui_scale", "system")) not in ("system", "100", "125"):
        prefs["ui_scale"] = "system"
    # Migrate the retired On/Off "Reduce motion" boolean to the four-option
    # family control: True -> reduced, False -> auto. The check reads the
    # *stored* data, not the merged defaults, or the default would always win.
    stored = str(data.get("motion_profile", "")).strip().lower()
    if stored not in MOTION_PROFILES:
        legacy = data.get("reduce_motion")
        prefs["motion_profile"] = "reduced" if legacy is True else "auto"
    else:
        prefs["motion_profile"] = stored
    prefs["reduce_motion"] = prefs["motion_profile"] == "reduced"
    # migrated from the old one-card welcome: it still counts as "seen"
    if "tutorial_seen" not in data and data.get("onboarded"):
        prefs["tutorial_seen"] = True
    return prefs


def save_prefs(prefs):
    """Write preferences atomically. Returns True on success."""
    path = _prefs_path()
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(".tmp")
        tmp.write_text(json.dumps(prefs, indent=2, sort_keys=True),
                       encoding="utf-8")
        tmp.replace(path)
        return True
    except Exception:
        return False


def _system_reduced_motion():
    """Best-effort read of the desktop's reduced-motion preference."""
    env = os.environ.get("UNBOLT_REDUCED_MOTION", "").strip().lower()
    if env in ("1", "true", "yes", "on"):
        return True
    if env in ("0", "false", "no", "off"):
        return False
    if os.name == "nt":
        try:
            import ctypes
            enabled = ctypes.c_int()
            # SPI_GETCLIENTAREAANIMATION = 0x1042
            ok = ctypes.windll.user32.SystemParametersInfoW(
                0x1042, 0, ctypes.byref(enabled), 0)
            if ok:
                return not bool(enabled.value)
        except Exception:
            pass
    elif sys.platform == "darwin":
        try:
            r = subprocess.run(
                ["defaults", "read", "com.apple.universalaccess",
                 "reduceMotion"],
                capture_output=True, text=True, timeout=2)
            if "1" in (r.stdout or "").strip():
                return True
        except Exception:
            pass
    else:
        try:
            r = subprocess.run(
                ["gsettings", "get", "org.gnome.desktop.interface",
                 "enable-animations"],
                capture_output=True, text=True, timeout=2)
            if "false" in (r.stdout or "").lower():
                return True
        except Exception:
            pass
        # GTK 4 / newer desktops expose the explicit reduce-motion switch.
        try:
            r = subprocess.run(
                ["gsettings", "get", "org.gnome.desktop.interface",
                 "reduce-motion"],
                capture_output=True, text=True, timeout=2)
            if "true" in (r.stdout or "").lower():
                return True
        except Exception:
            pass
    return False


def reduced_motion_enabled(prefs=None):
    """Environment override, then the resolved motion profile, then the OS.

    Kept for existing call sites (splash, tests): it is now a thin read over
    the four-option `motion_profile` preference. A legacy boolean value is
    still honoured (True -> reduced, False -> auto).
    """
    env = os.environ.get("UNBOLT_REDUCED_MOTION", "").strip().lower()
    if env in ("1", "true", "yes", "on"):
        return True
    if env in ("0", "false", "no", "off"):
        return False
    if prefs is not None:
        legacy = prefs.get("reduce_motion")
        profile = prefs.get("motion_profile")
        if profile is None and isinstance(legacy, bool):
            profile = "reduced" if legacy else "auto"
        return _motion_profile(profile) == "reduced"
    return _system_reduced_motion()


def _short(text, limit=160):
    text = " ".join(str(text).split())
    return text if len(text) <= limit else text[:limit - 1] + "…"


_GLOW_CACHE = {}


def _card_glow(w, h, radius, margin, accent, alpha, interp=0, bg=BG):
    """A true soft halo for a rounded card, built once with PIL and cached.

    The image is the size of the whole canvas (card + margin), so the blur can
    spill outside the card. Tk composites its alpha over the flat page colour.
    """
    if not HAS_PIL:
        return None
    w, h = max(2, int(w)), max(2, int(h))
    key = (interp, w, h, int(radius), int(margin), accent, int(alpha), bg)
    hit = _GLOW_CACHE.get(key)
    if hit is not None:
        return hit
    try:
        from PIL import Image, ImageDraw, ImageFilter, ImageTk
        rgb = tuple(int(accent[i:i + 2], 16) for i in (1, 3, 5))
        img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        d = ImageDraw.Draw(img)
        d.rounded_rectangle(
            (margin, margin, w - 1 - margin, h - 1 - margin),
            radius=max(2, int(radius)), fill=rgb + (int(alpha),))
        img = img.filter(ImageFilter.GaussianBlur(max(5, int(margin) - 3)))
        # Tk does not alpha-composite canvas images reliably. Flatten the halo
        # onto the page colour so the canvas patch disappears in light mode.
        bg_rgb = tuple(int(bg[i:i + 2], 16) for i in (1, 3, 5))
        flat = Image.new("RGBA", (w, h), bg_rgb + (255,))
        flat.alpha_composite(img)
        photo = ImageTk.PhotoImage(flat.convert("RGB"))
        if len(_GLOW_CACHE) > 160:
            _GLOW_CACHE.clear()
        _GLOW_CACHE[key] = photo
        return photo
    except Exception:
        return None


class RoundedSurface(tk.Canvas):
    """Canvas-backed rounded panel with an embedded content Frame.

    The content is a real Tk Frame added with create_window, so normal pack/grid
    layout keeps working while the visible surface stays a true 24 px rounded
    path. Cards, the floating chrome and the dock all use the same path helper.
    """

    def __init__(self, parent, fill=None, border=None, radius=24, padding=9,
                 bg=None, glow_margin=GLOW_MARGIN, **kw):
        fill = fill or SURFACE
        border = border or BORDER
        self.glow_margin = int(glow_margin)
        try:
            canvas_bg = bg or parent.cget("bg")
        except Exception:
            canvas_bg = BG
        super().__init__(parent, bg=canvas_bg, highlightthickness=0, bd=0,
                         takefocus=0, **kw)
        self.surface_fill = fill
        self.surface_border = border
        self.radius = radius
        self.padding = padding
        self.inner = tk.Frame(self, bg=fill)
        self.content_id = self.create_window(
            padding, padding, window=self.inner, anchor="nw")
        self.bind("<Configure>", lambda e: self.redraw())

    def redraw(self, fill=None, border=None, lift=0, halos=None, top_edge=None,
               press_ring=None, glow=None, glow_alpha=78, glow2=None,
               glow2_alpha=54):
        w, h = self.winfo_width(), self.winfo_height()
        if w < 4 or h < 4:
            return
        fill = fill or self.surface_fill
        border = self.surface_border if border is None else border
        self.delete("surface")
        self.delete("glow")
        M = self.glow_margin
        if glow:
            photo = _card_glow(w, h, self.radius, M, glow, glow_alpha,
                               int(self.tk.interpaddr()), self.cget("bg"))
            if photo is not None:
                self._glow_photo = photo
                item = self.create_image(0, 0, image=photo, anchor="nw",
                                         tags="glow")
                self.tag_lower(item)
        if glow2:
            photo2 = _card_glow(w, h, self.radius, M, glow2, glow2_alpha,
                                int(self.tk.interpaddr()), self.cget("bg"))
            if photo2 is not None:
                self._glow2_photo = photo2
                item2 = self.create_image(0, 0, image=photo2, anchor="nw",
                                          tags="glow")
                self.tag_lower(item2)
        pts = _rounded_points(M, M + lift, w - M, h - M + lift, self.radius)
        self.create_polygon(pts, fill=fill, outline=border or "", width=1,
                            smooth=False, tags="surface")
        if top_edge:
            inset = max(12, self.radius * 0.75)
            self.create_line(M + inset, M + 2 + lift, w - M - inset,
                             M + 2 + lift, fill=top_edge, width=1,
                             tags="surface")
        if press_ring:
            inset = 4
            pts = _rounded_points(M + inset, M + inset + lift,
                                  w - M - inset, h - M - inset + lift,
                                  max(2, self.radius - inset + 1))
            self.create_polygon(pts, fill="", outline=press_ring, width=2,
                                smooth=False, tags="surface")
        self.tag_lower("surface")

    def set_content_size(self, width, height, padding=None, lift=0, band=0):
        padding = self.padding if padding is None else padding
        M = self.glow_margin
        self.itemconfigure(self.content_id,
                           width=max(1, width - 2 * (padding + M)),
                           height=max(1, height - 2 * (padding + M) - band))
        self.coords(self.content_id, padding + M, padding + M + lift + band)


class PillButton(tk.Canvas):
    """Rounded 16 px button with 44 px minimum target.

    Provides the small slice of tk.Button that the app uses: text/state/command
    configure, invoke, cget, focus and keyboard activation. Hover lifts 1 px,
    press scales the pill to 0.98, focus draws a 2 px accent ring.
    """

    def __init__(self, parent, text="", command=None, kind="ghost", padx=14,
                 pady=10, font=None, wraplength=0, anchor="center",
                 accent=None, radius=12, bg=None, reduced=False, **kw):
        try:
            parent_bg = bg or parent.cget("bg")
        except Exception:
            parent_bg = BG
        self._text = str(text)
        self._command = command
        self._kind = kind
        self._state = "normal" if command is not None else "disabled"
        self._padx = padx
        self._pady = pady
        self._font_spec = font or F_BTN
        self._font = tkfont.Font(font=self._font_spec)
        self._wraplength = wraplength
        self._anchor = anchor
        self._accent = accent or BORDER_HOT
        self._parent_bg = parent_bg
        self._fg_override = None
        self._radius = radius
        self._hover = False
        self._press = False
        self._focus = False
        self._highlight_border = BORDER
        self._reduced = bool(reduced)
        self._lines = self._wrap_lines(self._text)
        self._w_req, self._h_req = self._measure()
        super().__init__(parent, width=self._w_req, height=self._h_req,
                         bg=parent_bg, highlightthickness=0, bd=0,
                         takefocus=1,
                         cursor=("hand2" if command else "arrow"), **kw)
        self.bind("<Configure>", lambda e: self._redraw())
        self.bind("<Enter>", self._on_enter)
        self.bind("<Leave>", self._on_leave)
        self.bind("<ButtonPress-1>", self._on_press)
        self.bind("<ButtonRelease-1>", self._on_release)
        self.bind("<FocusIn>", self._on_focus_in)
        self.bind("<FocusOut>", self._on_focus_out)
        self.bind("<Return>", lambda e: (self.invoke(), "break")[1])
        self.bind("<space>", lambda e: (self.invoke(), "break")[1])
        self._breath_phase = 0.0
        self._breath_job = None
        self.bind("<Destroy>", self._cancel_breath, add="+")
        self._redraw()
        if self._kind in ("primary", "danger", "warn"):
            self.after(900, self._start_breath)

    # -- tk.Button-compatible surface -------------------------------------
    def configure(self, **kw):
        if not hasattr(self, "_kind"):
            return super().configure(**kw)
        state_changed = False
        if "text" in kw:
            self._text = str(kw.pop("text") or "")
            self._lines = self._wrap_lines(self._text)
        if "state" in kw:
            self._state = str(kw.pop("state"))
            state_changed = True
        if "command" in kw:
            self._command = kw.pop("command")
            state_changed = True
            if self._command is not None and self._state == "disabled":
                self._state = "normal"
        if state_changed:
            try:
                super().configure(
                    cursor=("hand2" if (self._state != "disabled" and
                                        self._command is not None)
                            else "arrow"))
            except tk.TclError:
                pass
        if "font" in kw:
            self._font_spec = kw.pop("font")
            self._font = tkfont.Font(font=self._font_spec)
            self._lines = self._wrap_lines(self._text)
        if "wraplength" in kw:
            self._wraplength = int(kw.pop("wraplength") or 0)
            self._lines = self._wrap_lines(self._text)
        if "anchor" in kw:
            self._anchor = kw.pop("anchor")
        if "padx" in kw:
            self._padx = int(float(kw.pop("padx")))
        if "pady" in kw:
            self._pady = int(float(kw.pop("pady")))
        if "bg" in kw or "background" in kw:
            self._parent_bg = kw.pop("bg", kw.pop("background", None)) or \
                self._parent_bg
            super().configure(bg=self._parent_bg)
        if "fg" in kw or "foreground" in kw:
            self._fg_override = kw.pop("fg", kw.pop("foreground", None))
        if "highlightbackground" in kw:
            self._highlight_border = kw.pop("highlightbackground")
        for ignore in ("highlightcolor", "activebackground",
                       "activeforeground", "relief", "bd", "borderwidth",
                       "disabledforeground", "justify"):
            kw.pop(ignore, None)
        if kw:
            try:
                super().configure(**kw)
            except tk.TclError:
                pass
        self._w_req, self._h_req = self._measure()
        try:
            super().configure(width=self._w_req, height=self._h_req)
        except tk.TclError:
            pass
        self._redraw()

    config = configure

    def cget(self, option):
        if not hasattr(self, "_kind"):
            return super().cget(option)
        option = str(option).lstrip("-")
        values = {
            "text": self._text,
            "state": self._state,
            "command": self._command,
            "font": self._font_spec,
            "padx": self._padx,
            "pady": self._pady,
            "wraplength": self._wraplength,
            "anchor": self._anchor,
            "fg": self._fg_override,
            "highlightthickness": 2,
            "takefocus": 1,
            "relief": "flat",
        }
        if option in values:
            return values[option]
        if option in ("bg", "background"):
            return self._parent_bg
        return super().cget(option)

    def invoke(self):
        if self._state == "disabled" or self._command is None:
            return None
        return self._command()

    def set_variant(self, kind):
        self._kind = kind
        self._redraw()

    def set_accent(self, accent):
        self._accent = accent
        self._redraw()

    # -- geometry / drawing ----------------------------------------------
    def _wrap_lines(self, text):
        wrapped = []
        for raw in str(text).split("\n"):
            if not self._wraplength or not raw:
                wrapped.append(raw)
                continue
            line = ""
            for word in raw.split(" "):
                trial = word if not line else line + " " + word
                if self._font.measure(trial) <= self._wraplength:
                    line = trial
                else:
                    if line:
                        wrapped.append(line)
                    line = word
            if line:
                wrapped.append(line)
        return wrapped or [""]

    def _measure(self):
        text_w = max([self._font.measure(line) for line in self._lines] or [0])
        line_h = self._font.metrics("linespace")
        width = max(56, text_w + 2 * self._padx + 8)
        height = max(44, line_h * len(self._lines) + 2 * self._pady + 8)
        return int(width), int(height)

    def _start_breath(self):
        if self._reduced or self._kind not in ("primary", "danger", "warn"):
            return
        if self._breath_job is None:
            self._breath_phase = 0.0
            self._breath_job = self.after(90, self._breath_tick)

    def _breath_tick(self):
        try:
            if not self.winfo_exists():
                self._breath_job = None
                return
            if self._reduced:
                self._breath_job = None
                return
            self._breath_phase = (self._breath_phase + 0.028) % 1.0
            if self.winfo_ismapped():
                self._redraw()
            self._breath_job = self.after(90, self._breath_tick)
        except tk.TclError:
            self._breath_job = None

    def _cancel_breath(self, _e=None):
        if self._breath_job is not None:
            try:
                self.after_cancel(self._breath_job)
            except Exception:
                pass
            self._breath_job = None

    def _enabled(self):
        return self._state != "disabled"

    def _colors(self):
        parent = self._parent_bg
        accent = self._accent
        if not self._enabled():
            return (_mix(parent, BORDER, 0.14),
                    self._fg_override or MUTED,
                    _mix(BORDER, parent, 0.35))
        if self._kind in ("primary", "danger", "warn"):
            base = {"primary": accent, "danger": LAVA, "warn": GOLD}[
                self._kind]
            if self._press:
                fill = _mix(base, "#000000", 0.12)
            elif self._hover:
                fill = _mix(base, "#ffffff", 0.09)
            else:
                fill = base
                if not self._reduced:
                    pulse = 0.5 + 0.5 * math.sin(
                        2 * math.pi * getattr(self, "_breath_phase", 0.0))
                    fill = _mix(fill, "#ffffff", 0.025 + 0.035 * pulse)
            return fill, self._fg_override or INK, _mix(base, "#ffffff", 0.10)
        if self._press:
            fill = _mix(parent, accent, 0.20)
            border = accent
        elif self._hover:
            fill = _mix(parent, accent, 0.10)
            border = _mix(BORDER, accent, 0.62)
        else:
            fill = parent
            border = (_mix(BORDER, accent, 0.45)
                      if self._kind == "quiet" else
                      (self._highlight_border or BORDER))
        fg = self._fg_override or (accent if self._kind == "quiet" else TEXT)
        return fill, fg, border

    def _redraw(self, _e=None):
        try:
            w = self.winfo_width()
            h = self.winfo_height()
        except tk.TclError:
            return
        if w <= 1:
            w = self._w_req
        if h <= 1:
            h = self._h_req
        self.delete("all")
        fill, fg, border = self._colors()
        hover_lift = float(getattr(self, "_hover_lift", 0.0))
        lift = (hover_lift if (self._hover and not self._press and
                               self._enabled() and not self._reduced) else 0)
        scale = 1.0
        if self._press and self._enabled() and not self._reduced:
            scale = getattr(self, "_press_scale", 0.96)
        cx, cy = w / 2.0, h / 2.0
        rw, rh = max(4, (w - 4) * scale), max(4, (h - 4) * scale)
        x1, y1 = cx - rw / 2.0, cy - rh / 2.0 + lift
        x2, y2 = cx + rw / 2.0, cy + rh / 2.0 + lift
        pts = _rounded_points(x1, y1, x2, y2,
                              min(self._radius, rh / 2.0))
        self.create_polygon(pts, fill=fill, outline=border, width=1,
                            smooth=False, tags="pill")
        if self._focus:
            ring = _rounded_points(1, 1 + lift, w - 1, h - 1 + lift,
                                   min(self._radius, (h - 2) / 2.0))
            self.create_polygon(ring, fill="", outline=self._accent, width=2,
                                smooth=False, tags="focus")
        line_h = self._font.metrics("linespace")
        block_h = line_h * len(self._lines)
        if self._anchor == "w":
            tx = self._padx + 4
            anchor = "w"
        else:
            tx = w / 2.0
            anchor = "center"
        ty = cy + lift - block_h / 2.0 + line_h / 2.0
        for i, line in enumerate(self._lines):
            self.create_text(tx, ty + i * line_h, text=line, fill=fg,
                             font=self._font, anchor=anchor,
                             justify=("left" if anchor == "w" else "center"))

    def _animate_hover_lift(self, target):
        """120 ms ease-out-cubic 1 px lift on hover."""
        if self._reduced:
            self._hover_lift = target
            self._redraw()
            return
        start = float(getattr(self, "_hover_lift", 0.0))
        steps = 4

        def step(i=0):
            try:
                if not self.winfo_exists():
                    return
                t = (i + 1) / float(steps)
                ease = 1 - (1 - t) ** 3
                self._hover_lift = start + (target - start) * ease
                self._redraw()
                if i < steps - 1:
                    self._hover_job = self.after(30, lambda: step(i + 1))
            except tk.TclError:
                pass

        try:
            if getattr(self, "_hover_job", None):
                self.after_cancel(self._hover_job)
        except Exception:
            pass
        step()

    def _spring_press_back(self):
        """Release: 0.96 → tiny overshoot → 1.0 in ~90 ms."""
        if self._reduced:
            self._press_scale = 1.0
            self._redraw()
            return
        path = [(0.96, 0), (1.015, 1), (1.0, 2)]

        def step(i=0):
            try:
                if not self.winfo_exists():
                    return
                self._press_scale = path[i][0]
                self._redraw()
                if i + 1 < len(path):
                    self._spring_job = self.after(
                        30, lambda: step(i + 1))
            except tk.TclError:
                pass

        try:
            if getattr(self, "_spring_job", None):
                self.after_cancel(self._spring_job)
        except Exception:
            pass
        step()

    # -- pointer / keyboard state ----------------------------------------
    def _on_enter(self, _e=None):
        if self._enabled():
            self._hover = True
            self._press_scale = 1.0
            self._animate_hover_lift(-1.0)

    def _on_leave(self, _e=None):
        self._hover = False
        self._press = False
        self._animate_hover_lift(0.0)

    def _on_press(self, _e=None):
        if self._enabled():
            self._press = True
            self._press_scale = 0.96
            self.focus_set()
            self._redraw()

    def _on_release(self, event=None):
        was = self._press
        self._press = False
        self._spring_press_back()
        if not was or not self._enabled():
            return
        try:
            if event is not None and not (0 <= event.x <= self.winfo_width()
                                          and 0 <= event.y <= self.winfo_height()):
                return
        except Exception:
            pass
        self.invoke()

    def _on_focus_in(self, _e=None):
        self._focus = True
        self._redraw()

    def _on_focus_out(self, _e=None):
        self._focus = False
        self._redraw()


class RoundedChip(tk.Canvas):
    """Chip with a 14 px capsule outline (12–16 px family range).

    Acts like a small tk.Label for the call sites that need one: text/color
    can be reconfigured live (the header status chip, eco rows, …).
    """

    def __init__(self, parent, text, color=None, radius=14, font=None):
        self._text = str(text)
        self._color = color or DIM
        try:
            self._parent_bg = parent.cget("bg")
        except Exception:
            self._parent_bg = SURFACE
        self._font = tkfont.Font(font=font or (MONO, 10, "bold"))
        self._radius = radius
        width = 22 + self._font.measure(self._text)
        height = 28
        super().__init__(parent, width=max(52, width), height=height,
                         bg=self._parent_bg, highlightthickness=0, bd=0)
        self.bind("<Configure>", lambda e: self._draw())
        self._draw()

    def configure(self, **kw):
        changed = False
        if "text" in kw:
            self._text = str(kw.pop("text") or "")
            changed = True
        color = kw.pop("fg", None) or kw.pop("color", None)
        if color:
            self._color = color
            changed = True
        if "font" in kw:
            self._font = tkfont.Font(font=kw.pop("font"))
            changed = True
        if kw:
            try:
                super().configure(**kw)
            except tk.TclError:
                pass
        if changed:
            try:
                self._resize()
            except Exception:
                pass
            self._draw()
        return None

    config = configure

    def _resize(self):
        width = 22 + self._font.measure(self._text)
        super().configure(width=max(44, width))

    def cget(self, option):
        option = str(option).lstrip("-")
        if option == "text":
            return self._text
        if option in ("fg", "color", "foreground"):
            return self._color
        if option == "font":
            return self._font.actual()
        return super().cget(option)

    def set_color(self, color):
        self._color = color
        self._draw()

    def _draw(self):
        self.delete("all")
        w = self.winfo_width()
        h = self.winfo_height()
        if w <= 1:
            w = int(self.cget("width"))
        if h <= 1:
            h = 30
        # APK chipBg(): a solid token tint, pill-shaped, coloured text.
        fill = _mix(self._parent_bg, self._color,
                    0.20 if self._theme_is_dark() else 0.10)
        pts = _rounded_points(1, 1, w - 1, h - 1, h / 2.0 - 1)
        self.create_polygon(pts, fill=fill, outline="", width=1,
                            smooth=False)
        self.create_text(w / 2.0, h / 2.0, text=self._text, anchor="center",
                         fill=self._color, font=self._font)

    def _theme_is_dark(self):
        try:
            return self.winfo_toplevel()._theme != "light"
        except Exception:
            return True


class Hub(tk.Tk):
    """Unbolt Hub desktop shell.

    Five destinations keep every feature one click away:
    Home / Tools / Updates / Advanced / About.
    """

    def __init__(self, theme=None):
        _enable_hidpi()
        super().__init__()
        # Hide before building: the window was mapping, then the splash
        # withdrew it - a visible open/close flash at every start.
        try:
            self.withdraw()
        except Exception:
            pass
        self.prefs = load_prefs()
        if theme in ("light", "dark", "system"):
            self.prefs["theme"] = theme
        self.theme_mode = self.prefs.get("theme", "system")
        self._theme = resolve_theme(self.theme_mode)
        _install_tokens(self._theme)
        self._base_scaling = 1.0
        try:
            self._base_scaling = float(self.tk.call("tk", "scaling"))
        except Exception:
            pass
        self._apply_ui_scale()

        self._motion_pref = str(self.prefs.get("motion_profile", "auto"))
        self._profile = _motion_profile(self._motion_pref)
        self._reduce_motion = self._profile == "reduced"
        self._accent = accent_for("home")

        self.title("Unbolt Hub — Unbolt Inc.")
        self.configure(bg=BG)
        self._win_w = max(960, min(1440, int(self.winfo_screenwidth() * 0.92)))
        self._win_h = max(640, min(900, int(self.winfo_screenheight() * 0.90)))
        self.geometry("%dx%d" % (self._win_w, self._win_h))
        self.minsize(960, 640)

        # state
        self.phone = None
        self.phone_ip = None
        self._q = queue.Queue()
        self.versions = {}
        self._stop = threading.Event()
        self.pair_pin = "%06d" % random.randint(0, 999999)
        self._old_pin = None
        self._qr_img = None
        self._cards = []
        self._accordions = {}
        self._eco_serial = None
        self.eco_state = {}
        self.eco_slots = {}
        self.diag_state = {}
        self.dash_vals = {}
        self.dash_hint = None
        self.eco_last = {}
        self.dash_last = {}
        self.listener_ok = None
        self.listener_error = None
        self.manifest_state = "idle"      # idle | ok | offline
        self.manifest_error = None
        self.last_checked = None
        self.update_result = None
        self._banner_latest = None
        self._banner_url = None
        self.network_ok = None
        self._scanning = False
        self._push_busy = set()
        self._busy_job = None
        self._busy_text = None
        self._busy_phase = 0
        self._last_phone_key = None
        self._palette = None
        self._clipboard_prev = None
        self._clipboard_has_prev = False
        self._status_history = []
        self.page = None
        self.log_box = None
        self.undo_copy_btn = None

        # ---- Alive UI state: short timers only, all cancelled on close ----
        self._anim_jobs = set()
        self._work = {}
        self._work_job = None
        self._work_phase = 0
        self._status_color = DIM
        self._status_dot_color = DIM
        self._page_sheen_job = None
        self._page_anim_job = None
        self._hero_light_job = None
        self._breathe_job = None
        self._breathe_phase = 0
        self._alive_buttons = []
        self._pill_buttons = []
        self._icon_buttons = []
        self._aurora_cache = {}
        self._aurora_key = None
        self._aurora_pil = None
        self._aurora_photo = None
        self._scroll_photo = None
        self._scroll_bg_item = None
        self._scroll_bg_key = None
        self._shell_size = (0, 0)
        self._wheel_bound = False
        self._dock_hover = None
        self._dock_press = None
        self._dock_focus = 0
        self._dock_pill_x = None
        self._dock_pill_from = None
        self._dock_pill_to = None
        self._dock_pill_job = None
        self._dock_pulse_idx = None
        self._dock_pulse_step = 0
        self._dock_pulse_job = None
        self._dock_cells = []
        self._theme_btns = {}
        self._scale_btns = {}

        self._icon_path = Path(__file__).resolve().parent / "unbolt.png"
        if not self._icon_path.exists():
            self._icon_path = Path(
                "/usr/share/icons/hicolor/512x512/apps/unbolt.png")
        if not self._icon_path.exists():
            self._icon_path = None
        self._set_window_icon()

        self.status = tk.StringVar(value="Ready — no account, no telemetry.")
        self._build()
        self.update_idletasks()
        self._layout_shell()
        self._fit_cards()
        self._show_page("home", animate=False)
        self._refresh_phone_ui()
        self._render_eco_offline()
        self._render_dash_offline()
        self._refresh_advanced_hints()
        self._refresh_updates_page()
        self._refresh_listener_ui()
        self._set_status("Ready — no account, no telemetry.", "dim")
        self._sync_breathe()

        for i, (key, _label) in enumerate(NAV, 1):
            self.bind("<Alt-Key-%d>" % i,
                      lambda e, k=key: self._show_page(k))
        self.bind("<Control-k>", lambda e: self._open_palette())
        self.bind("<Control-K>", lambda e: self._open_palette())
        self.bind("<F1>", lambda e: self._show_tutorial(force=True))
        # Restart the life animations when the window (re)appears — the
        # splash withdraws the root, so the hero light needs a kick on map.
        self.bind("<Map>", lambda e: (
            self._sync_hero_light(), self._sync_breathe()), add="+")

        self.protocol("WM_DELETE_WINDOW", self.on_close)
        self._start_listener()
        # Live data is deferred: the splash is animating, and the first scan
        # renders ~700 ms of work that used to freeze it. main() calls
        # start_live_data() once the splash has closed.
        self._poll_job = self.after(200, self._poll_queue)

    def start_live_data(self):
        """Kick the first version check, USB watch and tutorial.

        Called from main() after the splash finishes so the entrance animation
        never competes with the first heavy render.
        """
        if getattr(self, "_live_started", False):
            return
        self._live_started = True
        try:
            self._check_versions()
            self._watch_usb()
            self._tutorial_job = self.after(700, self._maybe_show_tutorial)
        except Exception:
            pass

    # ------------------------------------------------------ theme/chrome ----
    def _apply_ui_scale(self):
        mode = str(self.prefs.get("ui_scale", "system"))
        base = self._base_scaling or 1.333
        if mode == "100":
            scale = 96.0 / 72.0
        elif mode == "125":
            scale = (96.0 / 72.0) * 1.25
        else:
            scale = base
        try:
            self.tk.call("tk", "scaling", scale)
        except Exception:
            pass

    def _set_window_icon(self):
        if not self._icon_path:
            return
        try:
            img = tk.PhotoImage(file=str(self._icon_path))
            self.iconphoto(True, img)
            self._icon = img
        except Exception:
            pass
        if HAS_PIL:
            try:
                small = _pimg.open(self._icon_path).convert("RGBA")
                small.thumbnail((64, 64), _pimg.LANCZOS)
                self._icon_small = _imtk.PhotoImage(small)
                self.iconphoto(False, self._icon_small)
            except Exception:
                pass

    def _logo(self, parent, size=38):
        """Logo image when available, otherwise the brand lightning mark."""
        if HAS_PIL and self._icon_path:
            try:
                img = _pimg.open(self._icon_path).convert("RGBA")
                img.thumbnail((size, size), _pimg.LANCZOS)
                photo = _imtk.PhotoImage(img)
                lbl = tk.Label(parent, image=photo, bg=parent.cget("bg"))
                lbl.image = photo
                return lbl
            except Exception:
                pass
        cv = tk.Canvas(parent, width=size, height=size,
                       bg=parent.cget("bg"), highlightthickness=0, bd=0)
        self._rr(cv, 1, 1, size - 1, size - 1, 12,
                 fill=SURFACE_2, outline=BORDER)
        s = size / 36.0
        cv.create_polygon(24 * s, 4 * s, 9 * s, 21 * s, 17 * s, 21 * s,
                          14 * s, 32 * s, 29 * s, 14 * s, 21 * s, 14 * s,
                          fill=BLUE, outline="")
        return cv

    def _accent_of(self, widget):
        """Nearest tab accent on the widget's ancestor chain."""
        node = widget
        while node is not None:
            accent = getattr(node, "_accent", None)
            if accent:
                return accent
            node = getattr(node, "master", None)
        return BLUE

    def _build(self):
        self._font_status = tkfont.Font(font=F_STATUS)
        self._font_status_small = tkfont.Font(font=F_STATUS)
        self._build_background()
        self._build_header()
        self._build_page_host()
        self._build_nav()
        self._build_status_bar()

    def _build_background(self):
        self._bg_canvas = tk.Canvas(self, bg=BG, highlightthickness=0, bd=0,
                                    takefocus=1, cursor="")
        self._bg_canvas.place(x=0, y=0, relwidth=1, relheight=1)
        self._bg_canvas.bind("<Configure>", self._on_shell_resize)
        self._bg_canvas.bind("<Motion>", self._on_dock_motion)
        self._bg_canvas.bind("<Leave>", self._on_dock_leave)
        self._bg_canvas.bind("<ButtonPress-1>", self._on_dock_press)
        self._bg_canvas.bind("<ButtonRelease-1>", self._on_dock_release)
        self._bg_canvas.bind("<FocusIn>", lambda e: self._draw_dock())
        self._bg_canvas.bind("<FocusOut>", lambda e: self._draw_dock())
        self._bg_canvas.bind("<Left>", lambda e: self._dock_key(-1))
        self._bg_canvas.bind("<Right>", lambda e: self._dock_key(1))
        self._bg_canvas.bind("<Home>", lambda e: self._dock_key(-99))
        self._bg_canvas.bind("<End>", lambda e: self._dock_key(99))
        self._bg_canvas.bind("<Return>", lambda e: self._dock_activate())
        self._bg_canvas.bind("<space>", lambda e: self._dock_activate())

    def _build_header(self):
        self._header = tk.Frame(self, bg=SURFACE, height=44)
        self._header.place(x=28, y=18, width=560, height=44)
        left = tk.Frame(self._header, bg=SURFACE)
        left.pack(side="left", fill="y")
        self.wordmark = self._wordmark(left)
        self.wordmark.pack(side="left", padx=(0, 8), pady=4)
        right = tk.Frame(self._header, bg=SURFACE)
        right.pack(side="right", fill="y")
        self.version_chip = RoundedChip(
            right, "v" + VERSION, color=MUTED, font=_px(MONO, 11, "bold"))
        self.version_chip.pack(side="right", padx=(10, 2))
        self.refresh_btn = self._icon_button(
            right, "refresh", self._refresh_all, "Refresh everything")
        self.refresh_btn.pack(side="right", padx=(2, 0))
        self.palette_btn = self._icon_button(
            right, "search", self._open_palette, "Search actions")
        self.palette_btn.pack(side="right", padx=(2, 0))
        self.help_btn = self._icon_button(
            right, "help", lambda: self._show_tutorial(force=True),
            "Open the tutorial")
        self.help_btn.pack(side="right", padx=(2, 0))
        self.header_chip = RoundedChip(right, "No phone yet", color=MUTED)
        self.header_chip.pack(side="right", padx=(0, 10))

    def _wordmark(self, parent):
        cv = tk.Canvas(parent, bg=SURFACE, height=44, width=180,
                       highlightthickness=0, bd=0)
        self._draw_wordmark(cv)
        return cv

    def _draw_wordmark(self, cv):
        cv.delete("all")
        size = 38
        self._rr(cv, 0, 3, size, 3 + size, 12, fill=SURFACE_2,
                 outline=BORDER, tags="wm")
        tile_img = getattr(self, "_tile_photo", None)
        if tile_img is None and HAS_PIL and self._icon_path:
            try:
                img = _pimg.open(self._icon_path).convert("RGBA")
                img.thumbnail((30, 30), _pimg.LANCZOS)
                self._tile_photo = _imtk.PhotoImage(img)
                tile_img = self._tile_photo
            except Exception:
                tile_img = None
        if tile_img is not None:
            cv.create_image(size / 2.0, 3 + size / 2.0, image=tile_img,
                            tags="wm")
        else:
            s = size / 36.0
            cv.create_polygon(24 * s, 5 * s, 9 * s, 21 * s, 17 * s, 21 * s,
                              14 * s, 32 * s, 29 * s, 14 * s, 21 * s, 14 * s,
                              fill=BLUE, outline="", tags="wm")
        font = _font(F_WORDMARK)
        baseline = 25
        x = size + 10
        cv.create_text(x, baseline, text="Unbolt", anchor="w", fill=TEXT,
                       font=font, tags="wm")
        x += font.measure("Unbolt") + 6 + WORDMARK_TRACK * len("Unbolt")
        hub = "Hub"
        for i, ch in enumerate(hub):
            color = _mix(BLUE, PURPLE, i / max(1, len(hub) - 1))
            cv.create_text(x, baseline, text=ch, anchor="w", fill=color,
                           font=font, tags="wm")
            x += font.measure(ch) + WORDMARK_TRACK
        cv.configure(width=int(x) + 2, height=44)

    def _icon_button(self, parent, icon, command, label):
        bg = parent.cget("bg")
        holder = tk.Frame(parent, bg=bg, width=44, height=44)
        holder.pack_propagate(False)
        cv = tk.Canvas(holder, width=44, height=44, bg=bg, bd=0,
                       highlightthickness=0, takefocus=1, cursor="hand2")
        cv.pack()
        cv._icon_name = icon
        cv._icon_label = label
        cv._icon_command = command
        cv._icon_hover = False
        cv._icon_press = False
        cv._icon_focus = False
        cv._icon_bg = bg

        def draw(_e=None):
            cv.delete("all")
            fill = bg
            edge = bg
            if cv._icon_press:
                fill = _mix(bg, self._accent, 0.22)
                edge = self._accent
            elif cv._icon_hover:
                fill = _mix(bg, self._accent, 0.10)
                edge = _mix(bg, self._accent, 0.55)
            if fill != bg or cv._icon_focus:
                # 40 px circular action inside the 44 px hit target.
                cv.create_oval(2, 2, 42, 42, fill=fill,
                               outline=(self._accent if cv._icon_focus
                                        else edge),
                               width=(2 if cv._icon_focus else 1))
            cy = 22.0 if cv._icon_press else (20.8 if cv._icon_hover
                                              else 21.5)
            size = 20.6 if cv._icon_press else 21
            self._draw_icon(cv, icon, 22.0, cy, size,
                            self._accent if (cv._icon_hover or cv._icon_press
                                             or cv._icon_focus) else TEXT)

        def enter(_e=None):
            cv._icon_hover = True
            draw()

        def leave(_e=None):
            cv._icon_hover = False
            cv._icon_press = False
            draw()

        def press(_e=None):
            cv._icon_press = True
            draw()

        def release(_e=None):
            was = cv._icon_press
            cv._icon_press = False
            draw()
            if was:
                try:
                    command()
                except Exception:
                    pass

        cv.bind("<Enter>", enter)
        cv.bind("<Leave>", leave)
        cv.bind("<ButtonPress-1>", press)
        cv.bind("<ButtonRelease-1>", release)
        cv.bind("<FocusIn>", lambda e: (setattr(cv, "_icon_focus", True), draw()))
        cv.bind("<FocusOut>", lambda e: (setattr(cv, "_icon_focus", False), draw()))
        cv.bind("<Return>", lambda e: command())
        cv.bind("<space>", lambda e: command())
        cv.draw = draw
        draw()
        self._icon_buttons.append(cv)
        return holder

    @staticmethod
    def _draw_icon(cv, name, cx, cy, size, color):
        """21 px family line icons, drawn as strokes with round caps."""
        s = size / 21.0
        def ln(*pts, **kw):
            return cv.create_line(*pts, fill=color, width=max(1.8, 2 * s),
                                  capstyle="round", joinstyle="round", **kw)
        def oval(x1, y1, x2, y2, **kw):
            return cv.create_oval(cx + x1 * s, cy + y1 * s,
                                  cx + x2 * s, cy + y2 * s,
                                  outline=color, width=max(1.8, 2 * s), **kw)
        if name == "home":
            ln(cx - 8 * s, cy, cx, cy - 8 * s, cx + 8 * s, cy)
            ln(cx - 6 * s, cy - 1 * s, cx - 6 * s, cy + 8 * s,
               cx + 6 * s, cy + 8 * s, cx + 6 * s, cy - 1 * s)
            ln(cx - 2 * s, cy + 8 * s, cx - 2 * s, cy + 3 * s,
               cx + 2 * s, cy + 3 * s, cx + 2 * s, cy + 8 * s)
        elif name == "tools":
            ln(cx - 8 * s, cy + 7 * s, cx + 2 * s, cy - 3 * s)
            cv.create_arc(cx + 1 * s, cy - 9 * s, cx + 10 * s, cy,
                          start=200, extent=140, style="arc", outline=color,
                          width=max(1.8, 2 * s))
            ln(cx - 4 * s, cy + 2 * s, cx - 8 * s, cy + 6 * s)
        elif name == "updates":
            ln(cx, cy - 9 * s, cx, cy + 6 * s)
            ln(cx - 4 * s, cy + 2 * s, cx, cy + 6 * s, cx + 4 * s, cy + 2 * s)
            ln(cx - 8 * s, cy + 9 * s, cx + 8 * s, cy + 9 * s)
        elif name == "advanced" or name == "settings":
            oval(-4 * s, -4 * s, 4 * s, 4 * s)
            for dx, dy in ((0, -8), (0, 8), (-8, 0), (8, 0),
                           (-6, -6), (6, -6), (-6, 6), (6, 6)):
                x2, y2 = cx + dx * s, cy + dy * s
                x1 = cx + dx * 0.62 * s
                y1 = cy + dy * 0.62 * s
                ln(x1, y1, x2, y2)
        elif name == "about" or name == "more":
            for dx in (-6, 0, 6):
                cv.create_oval(cx + dx * s - 1.4 * s, cy - 1.4 * s,
                               cx + dx * s + 1.4 * s, cy + 1.4 * s,
                               fill=color, outline=color)
        elif name == "search":
            oval(-8 * s, -8 * s, 3 * s, 3 * s)
            ln(cx + 2 * s, cy + 2 * s, cx + 8 * s, cy + 8 * s)
        elif name == "help":
            oval(-9 * s, -9 * s, 9 * s, 9 * s)
            cv.create_arc(cx - 4 * s, cy - 6 * s, cx + 4 * s, cy + 2 * s,
                          start=200, extent=145, style="arc", outline=color,
                          width=max(1.8, 2 * s))
            ln(cx, cy + 1 * s, cx, cy + 4 * s)
            cv.create_oval(cx - 1.1 * s, cy + 5 * s,
                           cx + 1.1 * s, cy + 7.2 * s,
                           fill=color, outline=color)
        elif name == "refresh":
            cv.create_arc(cx - 8 * s, cy - 8 * s, cx + 8 * s, cy + 8 * s,
                          start=35, extent=280, style="arc", outline=color,
                          width=max(1.8, 2 * s))
            ln(cx + 5 * s, cy - 8 * s, cx + 8 * s, cy - 5 * s,
               cx + 5 * s, cy - 2 * s)
        elif name == "palette":
            oval(-9 * s, -8 * s, 9 * s, 6 * s)
            oval(-1.6 * s, -0.6 * s, 1.6 * s, 2.6 * s)
            for dx, dy in ((-6.2, -4.5), (6.2, -4.5), (0, 1.8)):
                cv.create_oval(cx + dx * s - 1.35 * s, cy + dy * s - 1.35 * s,
                               cx + dx * s + 1.35 * s, cy + dy * s + 1.35 * s,
                               fill=color, outline=color)
        elif name == "bolt":
            ln(cx + 3 * s, cy - 9 * s, cx - 4 * s, cy + 1 * s,
               cx + 1 * s, cy + 1 * s)
            ln(cx - 1 * s, cy - 1 * s, cx + 4 * s, cy + 1 * s,
               cx - 3 * s, cy + 9 * s)
            ln(cx + 1 * s, cy + 1 * s, cx - 1 * s, cy - 1 * s)
        else:
            oval(-8 * s, -8 * s, 8 * s, 8 * s)

    def _build_nav(self):
        # The five-cell dock is drawn on the background canvas so its rounded
        # ends sit on the aurora without a square widget background.
        self._dock_hover = None
        self._dock_press = None
        self._dock_focus = max(0, [k for k, _ in NAV].index(self.page or "home"))
        self._dock_pill_x = None
        self._build_status_bar()

    def _build_status_bar(self):
        # Status is drawn on the shell canvas above the floating dock.
        self.status_dot = None

    def _build_page_host(self):
        self._content_host = tk.Frame(self, bg=self._page_bg())
        # Fill the window: 80 px for the top bar, 92 px for the floating dock.
        # relwidth/relheight are unreliable here (Tk resolved them to 2x the real
        # window), so the host is sized from the root's pixel size instead.
        self._fit_content_host()
        self.bind("<Configure>", self._fit_content_host, add="+")
        self._scroll = tk.Canvas(self._content_host, bg=self._page_bg(),
                                 highlightthickness=0, bd=0)
        self._scroll.configure(yscrollcommand=self._on_yscroll)
        self._scroll.pack(side="left", fill="both", expand=True)
        self._scroll.bind("<Button-1>", self._on_scrollbar_click)

        self.page_host = tk.Frame(self._scroll, bg=self._page_bg())
        self._content_win = self._scroll.create_window(
            (18, 0), window=self.page_host, anchor="nw", width=760)
        self.page_host.bind("<Configure>", self._on_page_configure)
        self._scroll.bind("<Configure>", self._on_scroll_configure)
        if not self._wheel_bound:
            for seq in ("<MouseWheel>", "<Button-4>", "<Button-5>"):
                self.bind_all(seq, self._on_wheel, add="+")
            self._wheel_bound = True

        self.banner_host = tk.Frame(self.page_host, bg=self._page_bg())
        self.banner_host.pack(fill="x")
        self.banner = None

        self.pages = {}
        for key, _label in NAV:
            page = tk.Frame(self.page_host, bg=self._page_bg())
            self.pages[key] = page
            getattr(self, "_build_" + key)(page)

    def _fit_content_host(self, event=None):
        """Keep the scroll host exactly the window size minus chrome."""
        try:
            w = self.winfo_width() or self._win_w
            h = self.winfo_height() or self._win_h
            self._content_host.place_configure(
                x=0, y=80, width=max(320, w), height=max(200, h - 172))
        except Exception:
            pass

    def _on_page_configure(self, event=None):
        try:
            self.update_idletasks()
            w = max(1, self._scroll.winfo_width())
            h = max(self.page_host.winfo_reqheight(),
                    self._scroll.winfo_height())
            self._scroll.configure(scrollregion=(0, 0, w, h))
            first, last = self._scroll.yview()
            self._draw_scroll_indicator(first, last)
        except Exception:
            pass

    def _on_scroll_configure(self, event=None):
        try:
            w = max(1, event.width if event is not None
                    else self._scroll.winfo_width())
            self._scroll.itemconfigure(
                self._content_win, width=max(200, w - 36))
            self._scroll.coords(self._content_win, 18, 0)
            self._apply_content_width(w, 1.0)
            self._refresh_scroll_bg()
            first, last = self._scroll.yview()
            self._draw_scroll_indicator(first, last)
        except Exception:
            pass

    def _on_yscroll(self, first, last):
        try:
            if self._scroll_bg_item is not None:
                self._scroll.coords(self._scroll_bg_item, 0,
                                    self._scroll.canvasy(0))
            self._draw_scroll_indicator(float(first), float(last))
        except Exception:
            pass

    def _draw_scroll_indicator(self, first, last):
        try:
            cv = self._scroll
            cv.delete("scrollbar")
            w = max(1, cv.winfo_width())
            h = max(1, cv.winfo_height())
            if last - first >= 0.999 or w < 120 or h < 60:
                return
            top = float(cv.canvasy(0))
            track = max(20, h - 16)
            thumb_h = max(28.0, track * (last - first))
            thumb_y = top + 8 + max(0.0, (track - thumb_h) * first)
            x1, x2 = w - 10, w - 5
            accent = self._accent
            self._rr(cv, x1, thumb_y, x2, thumb_y + thumb_h, 2.5,
                     fill=_mix(BG, accent, 0.55), outline="",
                     tags="scrollbar")
        except Exception:
            pass

    def _scroll_tick(self):
        try:
            target = getattr(self, "_scroll_target", None)
            if target is None:
                self._scroll_job = None
                return
            top = self._scroll.yview()[0]
            remaining = target - top
            if abs(remaining) < 0.0008:
                self._scroll.yview_moveto(target)
                self._scroll_job = None
                return
            self._scroll.yview_moveto(top + remaining * 0.30)
            self._scroll_job = self.after(8, self._scroll_tick)
        except Exception:
            self._scroll_job = None

    def _on_scrollbar_click(self, event):
        try:
            w = self._scroll.winfo_width()
            h = max(1, self._scroll.winfo_height())
            if event.x < w - 20:
                return None
            frac = max(0.0, min(1.0, (event.y - 8) / max(1, h - 16)))
            self._scroll.yview_moveto(frac)
            return "break"
        except Exception:
            return None

    def _on_wheel(self, event):
        """Phone-like scrolling: the wheel sets a target and the view eases
        toward it over a few frames instead of jumping three units."""
        try:
            if self.page_host.winfo_height() <= self._scroll.winfo_height():
                return
            up = getattr(event, "num", None) == 4 or getattr(event, "delta", 0) > 0
            top = self._scroll.yview()[0]
            try:
                if reduced_motion_enabled(self.prefs):
                    self._scroll.yview_moveto(max(0.0, min(1.0, top + (-0.055 if up else 0.055))))
                    return
            except Exception:
                pass
            base = self._scroll_target if getattr(self, "_scroll_job", None) is not None else top
            self._scroll_target = max(0.0, min(1.0, base + (-0.055 if up else 0.055)))
            if getattr(self, "_scroll_job", None) is None:
                self._scroll_job = self.after(1, self._scroll_tick)
        except Exception:
            pass

    def _show_page(self, key, animate=True):
        if key not in self.pages:
            return
        previous = self.page
        for page in self.pages.values():
            page.pack_forget()
        self.pages[key].pack(fill="x")
        self.page = key
        self._accent = accent_for(key)
        self._dock_focus = max(0, [k for k, _ in NAV].index(key))
        if key == "updates":
            self._refresh_updates_page()
        if key == "advanced":
            self._refresh_advanced_hints()
        self._render_banner()
        self._scroll.yview_moveto(0)
        self.update_idletasks()
        self._fit_cards()
        self._set_dock_active(key, animate=bool(animate and previous))
        try:
            self._start_dock_pulse([k for k, _ in NAV].index(key))
        except ValueError:
            pass
        if animate and previous and previous != key:
            self._animate_page_entry()
        self._schedule_page_sheen()
        self._sync_hero_light()
        self._draw_status_strip()

    def _refresh_all(self):
        self._set_status("Refreshing versions and read-only device data…", "info")
        self._render_tool_cards()
        self._refresh_updates_page()
        self._check_versions()
        self._scan_ecosystem()
        self._scan_dashboard()
        self._refresh_advanced_hints()
        self._refresh_phone_ui()
        self._refresh_listener_ui()

    # ---------------------------------------------------- aurora / shell ----
    @staticmethod
    def _rgb(hexc):
        return tuple(int(hexc[i:i + 2], 16) for i in (1, 3, 5))

    def _page_bg(self):
        """Light page wash; dark mode returns the exact BG token."""
        return _light_page_bg() if self._theme == "light" else BG

    def _hero_fill(self):
        """Opaque content tone for the hero card.

        The hero surface itself is a bg_alt -> bg gradient (see _paint_hero);
        the Tk content frames are opaque, so they sit on the token mix of both
        gradient ends and the card still reads as one surface.
        """
        return _mix(BG_ALT, BG, 0.5)

    def _aurora_blobs(self):
        """Full-strength dark blobs, with softer light-mode alphas."""
        blobs = [
            (GREEN, 0.55, 0.85, 0.08, 0.62),
            (BLUE, 0.45, 0.10, 0.85, 0.68),
            (PURPLE, 0.36, 0.50, 0.50, 0.50),
        ]
        if self._theme == "light":
            blobs = [(color, alpha, fx, fy, fr)
                     for (color, _dark, fx, fy, fr), alpha
                     in zip(blobs, AURORA_LIGHT_ALPHAS)]
        return blobs

    def _aurora_image(self, w, h):
        """Build the static Manager aurora once per size/theme and cache it."""
        key = (w, h, self._theme)
        if key in self._aurora_cache:
            self._aurora_pil, self._aurora_photo = self._aurora_cache[key]
            return
        image = None
        if HAS_PIL:
            try:
                from PIL import Image, ImageDraw, ImageFilter
                scale = 0.28
                iw, ih = max(2, int(w * scale)), max(2, int(h * scale))
                img = Image.new("RGBA", (iw, ih), self._rgb(BG) + (255,))
                overlay = Image.new("RGBA", (iw, ih), (0, 0, 0, 0))
                draw = ImageDraw.Draw(overlay)
                for color, alpha, fx, fy, fr in self._aurora_blobs():
                    cx, cy, radius = iw * fx, ih * fy, iw * fr
                    draw.ellipse((cx - radius, cy - radius,
                                  cx + radius, cy + radius),
                                 fill=self._rgb(color) + (int(255 * alpha),))
                overlay = overlay.filter(
                    ImageFilter.GaussianBlur(max(2, iw * 0.11)))
                img.alpha_composite(overlay)
                image = img.resize((w, h), Image.LANCZOS)
                photo = _imtk.PhotoImage(image)
            except Exception:
                image = None
                photo = None
        else:
            photo = None
        if image is None:
            # Tk-only fallback: concentric ovals, still drawn only on resize.
            self._bg_canvas.delete("aurora")
            self._bg_canvas.create_rectangle(0, 0, w, h, fill=BG, outline="",
                                             tags="aurora")
            for color, alpha, fx, fy, fr in self._aurora_blobs():
                cx, cy, radius = w * fx, h * fy, w * fr
                for i in range(14, 0, -1):
                    r = radius * (i / 14.0)
                    a = alpha * (1 - i / 15.0) ** 1.5
                    self._bg_canvas.create_oval(
                        cx - r, cy - r, cx + r, cy + r,
                        fill=_mix(BG, color, a), outline="", tags="aurora")
            self._aurora_pil = None
            self._aurora_photo = None
            self._aurora_cache[key] = (None, None)
            return
        self._aurora_pil = image
        self._aurora_photo = photo
        self._aurora_cache[key] = (image, photo)

    def _draw_aurora(self):
        """Seamless shell wash.

        A single flat page colour across the whole window. The old aurora sat
        behind the gutters only, so the opaque content column read as a large
        dark rectangle. Card halos, top bands and the travelling sheen carry
        the depth instead.
        """
        cv = self._bg_canvas
        try:
            w, h = cv.winfo_width(), cv.winfo_height()
            cv.delete("aurora")
            cv.create_rectangle(0, 0, w, h, fill=self._page_bg(), outline="",
                                tags="aurora")
        except Exception:
            pass

    def _draw_chrome(self):
        cv = self._bg_canvas
        w, h = cv.winfo_width(), cv.winfo_height()
        cv.delete("chrome")
        # Floating 64 px top bar: 12 px side margin, 8 px top margin, 24 r,
        # plus the family 1 px line border (same as PolyQon and Orbit).
        self._rr(cv, 12, 8, w - 12, 72, 24, fill=SURFACE,
                 outline=_mix(SURFACE, BORDER, 0.8), width=1, tags="chrome")
        # A quiet 1 px inner highlight keeps the bar crisp over the aurora.
        cv.create_line(30, 9, w - 30, 9, fill=_mix(SURFACE, TEXT, 0.08),
                       width=1, tags="chrome")
        self._draw_dock()
        self._draw_status_strip()

    def _layout_shell(self):
        try:
            w, h = self.winfo_width(), self.winfo_height()
            if w < 50 or h < 50:
                return
            # Optical centre of the 64 px bar (y 8..72): a 44 px header at
            # y=18 leaves 10 px above and 10 px below, not 6 and 14.
            self._header.place_configure(x=28, y=18,
                                         width=max(100, w - 56), height=44)
            self._content_host.place_configure(
                x=0, y=80, width=w, height=max(120, h - 184))
        except Exception:
            pass

    def _on_shell_resize(self, event=None):
        try:
            w = self._bg_canvas.winfo_width()
            h = self._bg_canvas.winfo_height()
            if w < 50 or h < 50:
                return
            self._layout_shell()
            key = (w, h, self._theme)
            if key != self._aurora_key:
                self._aurora_key = key
                self._aurora_image(w, h)
                self._draw_aurora()
                self._dock_pill_x = self._dock_target()
                self._draw_chrome()
                self._refresh_scroll_bg()
                self._shell_size = (w, h)
            else:
                self._draw_dock()
            self._draw_status_strip()
        except Exception:
            pass

    def _refresh_scroll_bg(self):
        """Flat scroll viewport, identical to the shell wash."""
        try:
            self._scroll.delete("scrollbg")
            self._scroll.configure(bg=self._page_bg())
            self._scroll_bg_item = None
            self._scroll_bg_key = None
        except Exception:
            pass

    # --------------------------------------------------------------- dock ----
    def _dock_geometry(self):
        try:
            w = self._bg_canvas.winfo_width()
            h = self._bg_canvas.winfo_height()
        except tk.TclError:
            return None
        if w < 120 or h < 160:
            return None
        x1, y1 = 12, h - 74
        x2, y2 = w - 12, h - 8
        ix1, iy1, ix2, iy2 = x1 + 6, y1 + 6, x2 - 6, y2 - 6
        cell_w = max(1, (ix2 - ix1 - 8) / 5.0)
        cells = []
        for i, (key, label) in enumerate(NAV):
            cx1 = ix1 + i * (cell_w + 2)
            cells.append((key, label, cx1, iy1, cx1 + cell_w, iy2))
        return x1, y1, x2, y2, cells

    def _dock_target(self):
        geo = self._dock_geometry()
        if not geo:
            return 0
        key = self.page or "home"
        for k, _label, x1, _y1, _x2, _y2 in geo[4]:
            if k == key:
                return x1
        return geo[4][0][2]

    def _set_dock_active(self, key, animate=True):
        target = None
        geo = self._dock_geometry()
        if geo:
            for k, _label, x1, _y1, _x2, _y2 in geo[4]:
                if k == key:
                    target = x1
                    break
        if target is None:
            target = 0
        if self._dock_pill_x is None:
            self._dock_pill_x = target
            self._dock_pill_to = target
            self._draw_dock()
            return
        if abs(self._dock_pill_x - target) < 0.5:
            self._dock_pill_x = target
            self._dock_pill_to = target
            self._draw_dock()
            return
        self._cancel_anim(self._dock_pill_job)
        self._dock_pill_job = None
        if not animate or self._profile == "reduced":
            self._dock_pill_x = target
            self._dock_pill_to = target
            self._draw_dock()
            return
        self._dock_pill_from = self._dock_pill_x
        self._dock_pill_to = target
        steps = 13

        def step(i=0):
            try:
                if not self._bg_canvas.winfo_exists():
                    return
                t = i / float(steps - 1)
                # ease-out-cubic with a slight 1% overshoot settle at the end
                ease = 1 - (1 - t) ** 3
                settle = 0.014 * (4 * t * (1 - t)) ** 1.5
                ease = min(1.06, ease + settle)
                self._dock_pill_x = (self._dock_pill_from +
                                     (self._dock_pill_to -
                                      self._dock_pill_from) * ease)
                self._draw_dock()
                if i < steps - 1:
                    self._dock_pill_job = self._later(
                        18, lambda: step(i + 1))
                else:
                    self._dock_pill_job = None
                    self._dock_pill_x = self._dock_pill_to
                    self._draw_dock()
            except tk.TclError:
                pass

        step()

    def _start_dock_pulse(self, index):
        if self._profile == "reduced":
            return
        self._cancel_anim(self._dock_pulse_job)
        self._dock_pulse_idx = int(index)
        self._dock_pulse_step = 0
        self._dock_pulse_job = self._later(34, self._dock_pulse_tick)

    def _dock_pulse_tick(self):
        try:
            if not self.winfo_exists():
                self._dock_pulse_job = None
                return
            self._dock_pulse_step += 1
            self._draw_dock()
            if self._dock_pulse_step <= 8:
                self._dock_pulse_job = self._later(34, self._dock_pulse_tick)
            else:
                self._dock_pulse_job = None
                self._dock_pulse_idx = None
                self._draw_dock()
        except tk.TclError:
            self._dock_pulse_job = None

    def _draw_dock(self):
        cv = getattr(self, "_bg_canvas", None)
        if cv is None:
            return
        try:
            geo = self._dock_geometry()
            cv.delete("dock")
            if not geo:
                return
            x1, y1, x2, y2, cells = geo
            self._dock_cells = cells
            # APK bottom_nav_card: 24 px panel, 1 px uf_border, 6 px pad.
            self._rr(cv, x1, y1, x2, y2, 24, fill=SURFACE,
                     outline=_mix(SURFACE, BORDER, 0.8), width=1,
                     tags="dock")
            cv.create_line(x1 + 18, y1 + 1, x2 - 18, y1 + 1,
                           fill=_mix(SURFACE, TEXT, 0.07), width=1,
                           tags="dock")
            active_key = self.page or "home"
            if self._dock_pill_x is None:
                self._dock_pill_x = self._dock_target()
            pill_x = self._dock_pill_x
            cell_w = cells[0][4] - cells[0][2]
            accent = accent_for(active_key)
            rx1 = max(x1 + 6, int(round(pill_x)))
            rx2 = min(x2 - 6, int(round(pill_x + cell_w)))
            # APK pill: accent 0x24 fill + accent 0x9E stroke, 16 px radius.
            self._rr(cv, rx1, y1 + 6, rx2, y2 - 6, 16,
                     fill=_mix(SURFACE, accent, 0.16),
                     outline=_mix(SURFACE, accent, 0.46), width=1,
                     tags="dock")
            if self._dock_pulse_idx is not None:
                try:
                    _k, _l, pcx1, pcy1, pcx2, pcy2 = cells[
                        self._dock_pulse_idx]
                    grow = 1.0 + self._dock_pulse_step * 1.7
                    fade = max(0.0, 1.0 - self._dock_pulse_step / 9.0)
                    self._rr(cv, pcx1 - grow, pcy1 - grow,
                             pcx2 + grow, pcy2 + grow, 16 + grow,
                             fill="", outline=_mix(
                                 SURFACE, accent_for(_k), 0.55 * fade),
                             width=2, tags="dock")
                except Exception:
                    pass
            focused = False
            try:
                focused = cv.focus_get() is cv
            except Exception:
                focused = False
            for idx, (key, label, cx1, cy1, cx2, cy2) in enumerate(cells):
                selected = key == active_key
                hover = key == self._dock_hover
                press = key == self._dock_press
                color = accent_for(key) if selected else DIM
                if press:
                    color = accent_for(key)
                if hover and not selected:
                    color = TEXT
                cx = (cx1 + cx2) / 2.0
                shift = -1 if (hover and not press) else (1 if press else 0)
                icon_size = 21 if not press else 20.4
                icon_cy = cy1 + 17 + shift
                if hover or press:
                    self._rr(cv, cx1 + 2, cy1 + 2, cx2 - 2, cy2 - 2, 16,
                             fill=_mix(SURFACE, accent_for(key),
                                       0.20 if press else 0.07),
                             outline="", width=1, tags="dock")
                if focused and idx == self._dock_focus:
                    self._rr(cv, cx1 + 2, cy1 + 2, cx2 - 2, cy2 - 2, 16,
                             fill="", outline=accent_for(key), width=2,
                             tags="dock")
                self._draw_icon(cv, {"home": "home", "tools": "tools",
                                     "updates": "updates",
                                     "advanced": "settings",
                                     "about": "more"}[key],
                                cx, icon_cy, icon_size, color)
                cv.create_text(cx, cy1 + 37 + shift, text=label,
                               fill=color, font=F_DOCK_LABEL,
                               anchor="center", tags="dock")
        except Exception:
            pass

    def _dock_hit(self, x, y):
        for key, _label, x1, y1, x2, y2 in self._dock_cells:
            if x1 <= x <= x2 and y1 <= y <= y2:
                return key
        return None

    def _on_dock_motion(self, event):
        key = self._dock_hit(event.x, event.y)
        if key != self._dock_hover:
            self._dock_hover = key
            try:
                self._bg_canvas.configure(cursor=("hand2" if key else ""))
            except Exception:
                pass
            self._draw_dock()

    def _on_dock_leave(self, event=None):
        if self._dock_hover is not None or self._dock_press is not None:
            self._dock_hover = None
            self._dock_press = None
            self._draw_dock()

    def _on_dock_press(self, event):
        key = self._dock_hit(event.x, event.y)
        if key:
            self._dock_press = key
            self._dock_focus = max(0, [k for k, _ in NAV].index(key))
            try:
                self._bg_canvas.focus_set()
            except Exception:
                pass
            self._draw_dock()

    def _on_dock_release(self, event):
        key = self._dock_hit(event.x, event.y)
        pressed = self._dock_press
        self._dock_press = None
        if key and key == pressed:
            self._show_page(key)
        self._draw_dock()

    def _dock_key(self, delta):
        n = len(NAV)
        if delta in (-99, 99):
            self._dock_focus = 0 if delta < 0 else n - 1
        else:
            self._dock_focus = (self._dock_focus + delta) % n
        self._draw_dock()
        try:
            self._bg_canvas.focus_set()
        except Exception:
            pass
        return "break"

    def _dock_activate(self):
        key = NAV[self._dock_focus][0]
        self._show_page(key)
        return "break"

    # ------------------------------------------------------- page motion ----
    def _schedule_page_sheen(self):
        self._cancel_anim(self._page_sheen_job)
        self._page_sheen_job = None
        if self._profile == "reduced":
            return
        self._page_sheen_job = self._later(90, self._sweep_hero_cards)

    def _animate_page_entry(self):
        """Cards rise 6 px and fade in, staggered 40 ms apart (~200 ms each)."""
        self._cancel_anim(self._page_anim_job)
        self._page_anim_job = None
        mapped = []
        for cv, _inner in list(self._cards):
            try:
                if cv.winfo_exists() and cv.winfo_ismapped():
                    mapped.append(cv)
            except tk.TclError:
                continue
        if not mapped or self._profile == "reduced":
            for cv in mapped:
                cv._entry = 1.0
                self._draw_card(cv)
            try:
                self.attributes("-alpha", 1.0)
            except Exception:
                pass
            return
        for cv in mapped:
            cv._entry = 0.0
            self._draw_card(cv)
        t0 = time.monotonic()
        step_ms = 28

        def step():
            try:
                if not self.winfo_exists():
                    self._page_anim_job = None
                    return
                elapsed = (time.monotonic() - t0) * 1000.0
                done = True
                for idx, cv in enumerate(mapped):
                    if not cv.winfo_exists():
                        continue
                    p = (elapsed - 40.0 * idx) / 200.0
                    if p <= 0.0:
                        done = False
                        continue
                    if p >= 1.0:
                        entry = 1.0
                    else:
                        entry = 1 - (1 - p) ** 3
                        done = False
                    if abs(entry - cv._entry) > 0.005 or p >= 1.0:
                        cv._entry = entry
                        self._draw_card(cv)
                if not done:
                    self._page_anim_job = self._later(step_ms, step)
                else:
                    self._page_anim_job = None
            except tk.TclError:
                self._page_anim_job = None

        step()

    def _set_page_width(self, factor):
        try:
            w = max(1, self._scroll.winfo_width())
            self._apply_content_width(w, factor)
        except Exception:
            pass

    def _apply_content_width(self, view_w, factor=1.0):
        """Center the content column: 18 px min margins, 1240 px max width."""
        try:
            avail = max(200, view_w - 2 * CONTENT_MARGIN)
            width = max(200, int(min(avail, CONTENT_MAX) * factor))
            self._scroll.itemconfigure(self._content_win, width=width)
            self._scroll.coords(self._content_win,
                                max(CONTENT_MARGIN,
                                    (view_w - width) // 2), 0)
        except Exception:
            pass

    # ------------------------------------------------------ primitives ----
    @staticmethod
    def _rr(canvas, x1, y1, x2, y2, r, **kw):
        """Fixed-radius rounded rectangle path shared by every surface."""
        pts = _rounded_points(x1, y1, x2, y2, r)
        return canvas.create_polygon(pts, smooth=False, **kw)

    def _focus_ring(self, widget, base, accent=None):
        accent = accent or BORDER_HOT
        widget.bind("<FocusIn>",
                    lambda e, w=widget, a=accent:
                    w.configure(highlightbackground=a),
                    add="+")
        widget.bind("<FocusOut>",
                    lambda e, w=widget, b=base:
                    w.configure(highlightbackground=b),
                    add="+")

    def _btn(self, parent, text, command=None, kind="ghost", padx=14,
             pady=11, font=None, wraplength=0, anchor="center"):
        """44 px minimum target with a visible 2 px accent focus ring.

        kind: primary (tab accent), ghost (outline), danger (lava),
              warn (gold), quiet, or nav.
        """
        accent = self._accent_of(parent)
        b = PillButton(
            parent, text=text, command=command,
            kind=("ghost" if kind == "nav" else kind),
            padx=padx, pady=pady, font=font, wraplength=wraplength,
            anchor=anchor, accent=accent,
            reduced=(self._profile == "reduced"))
        self._pill_buttons.append(b)
        return b

    # ------------------------------------------------ alive primitives ----
    def _later(self, ms, fn):
        """One short Tk timer, tracked so every loop dies with the window."""
        holder = {}

        def run():
            self._anim_jobs.discard(holder.get("job"))
            try:
                if self.winfo_exists():
                    fn()
            except tk.TclError:
                pass
            except Exception:
                pass

        try:
            holder["job"] = self.after(max(1, int(ms)), run)
        except Exception:
            return None
        self._anim_jobs.add(holder["job"])
        return holder["job"]

    def _cancel_anim(self, job):
        if not job:
            return
        try:
            self.after_cancel(job)
        except Exception:
            pass
        self._anim_jobs.discard(job)

    def _pointer_in(self, widget):
        """True when the pointer is over `widget` or any descendant."""
        try:
            x, y = self.winfo_pointerxy()
            under = self.winfo_containing(x, y)
            if isinstance(under, str):
                under = self.nametowidget(under)
        except Exception:
            return False
        while under is not None:
            if under is widget:
                return True
            under = getattr(under, "master", None)
        return False

    def _bind_button_alive(self, b, base_bg, border, accent=None,
                           filled=False):
        """Hover lift edge + press compression. Reduced motion stays static."""
        accent = accent or BORDER_HOT
        b._base_bg = base_bg
        b._base_border = border
        b._accent = accent
        b._filled = bool(filled)
        b._alive_job = None
        b._pressed_alive = False
        try:
            b._base_padx = int(float(b.cget("padx")))
            b._base_pady = int(float(b.cget("pady")))
        except Exception:
            b._base_padx, b._base_pady = 14, 11
        self._alive_buttons.append(b)

        def enabled():
            try:
                return str(b.cget("state")) != "disabled"
            except tk.TclError:
                return False

        def hot_bg():
            base = getattr(b, "_base_bg", base_bg)
            if getattr(b, "_filled", filled):
                return _mix(base, "#ffffff", 0.08)
            return _mix(base, accent, 0.10)

        def resting_border():
            try:
                if b.focus_get() is b:
                    return accent
            except Exception:
                pass
            return getattr(b, "_base_border", border)

        def enter(_e=None):
            if not enabled():
                return
            try:
                self._cancel_anim(getattr(b, "_alive_job", None))
                b._alive_job = None
                b.configure(bg=hot_bg(),
                            highlightbackground=_mix(resting_border(),
                                                     accent, 0.62))
            except tk.TclError:
                pass

        def leave(_e=None):
            if not enabled() or getattr(b, "_pressed_alive", False):
                return
            try:
                self._cancel_anim(getattr(b, "_alive_job", None))
                b._alive_job = None
                b.configure(bg=getattr(b, "_base_bg", base_bg),
                            highlightbackground=resting_border())
            except tk.TclError:
                pass

        def shrink():
            try:
                b.configure(padx=max(6, b._base_padx - 1),
                            pady=max(6, b._base_pady - 1))
            except tk.TclError:
                pass

        def grow():
            try:
                b.configure(padx=b._base_padx, pady=b._base_pady)
            except tk.TclError:
                pass

        def press(_e=None):
            if not enabled():
                return
            try:
                b._pressed_alive = True
                b.configure(relief="sunken",
                            bg=_mix(hot_bg(), "#000000", 0.10),
                            highlightbackground=accent)
                shrink()
            except tk.TclError:
                pass

        def release(_e=None):
            if not enabled():
                grow()
                return
            try:
                was = b._pressed_alive
                b._pressed_alive = False
                grow()
                if not was:
                    return
                b.configure(relief="flat")
                if self._profile == "reduced":
                    b.configure(bg=getattr(b, "_base_bg", base_bg),
                                highlightbackground=resting_border())
                    return
                self._cancel_anim(getattr(b, "_alive_job", None))
                b._alive_job = self._later(
                    30, lambda: self._settle_button(b))
            except tk.TclError:
                pass

        for seq, fn in (("<Enter>", enter), ("<Leave>", leave),
                        ("<ButtonPress-1>", press),
                        ("<ButtonRelease-1>", release)):
            try:
                b.bind(seq, fn, add="+")
            except tk.TclError:
                pass

    def _settle_button(self, b):
        try:
            if not b.winfo_exists():
                return
            hover = self._pointer_in(b)
            base = getattr(b, "_base_bg", BG_ALT)
            border = getattr(b, "_base_border", BORDER)
            accent = getattr(b, "_accent", BORDER_HOT)
            if getattr(b, "_filled", False):
                hot = _mix(base, "#ffffff", 0.08)
            else:
                hot = _mix(base, accent, 0.10)
            try:
                focused = b.focus_get() is b
            except Exception:
                focused = False
            b.configure(bg=(hot if hover else base),
                        highlightbackground=(accent if focused else
                                             (_mix(border, accent, 0.62)
                                              if hover else border)))
            b._alive_job = None
        except tk.TclError:
            pass

    def _chip(self, parent, text, color=None):
        return RoundedChip(parent, text, color=color or DIM, radius=14)

    def _help(self, parent, text, fg=None, pady=(2, 0)):
        lbl = tk.Label(parent, text=text, bg=parent.cget("bg"), fg=fg or DIM,
                       font=F_SEC, justify="left", anchor="w",
                       wraplength=WRAP)
        lbl.pack(fill="x", pady=pady)
        return lbl

    def _section_label(self, parent, text, color=None):
        """Mono 11 px bold uppercase label, 1 px tracking, 7 px accent dot."""
        accent = color or self._accent_of(parent)
        try:
            bg = parent.cget("bg")
        except Exception:
            bg = BG
        font = _font(F_SECTION)
        cv = tk.Canvas(parent, bg=bg, height=16, highlightthickness=0, bd=0)
        cv.create_oval(0, 5, 7, 12, fill=accent, outline="")
        x = 14.0
        for ch in text.upper():
            cv.create_text(x, 8, text=ch, anchor="w", fill=DIM, font=font)
            x += font.measure(ch) + (1.0 if ch != " " else 1.4)
        cv.configure(width=int(x) + 2)
        cv.pack(anchor="w", pady=(0, 4))
        return cv

    def _page_body(self, page, key=None):
        accent = accent_for(key or self.page or "home")
        body = tk.Frame(page, bg=self._page_bg())
        body._accent = accent
        body.pack(fill="x", padx=0, pady=(16, 24))
        return body

    def _card_shell(self, parent, fill=None, pad=CARD_PAD, primary=False,
                    accent=None, hero=False):
        fill = fill or SURFACE
        try:
            bg = parent.cget("bg")
        except Exception:
            bg = BG
        # Every card insets its opaque content frame past the 24 px corner
        # curve; otherwise the square frame paints over the bottom corners
        # and the card reads as a rectangle with two rounded top corners.
        inset = 24
        cv = RoundedSurface(parent, fill=fill, border=BORDER, radius=24,
                            padding=inset, bg=bg)
        cv.pack(fill="x", pady=(0, max(0, GUTTER - 2 * GLOW_MARGIN)))
        inner = cv.inner
        cv._fill = fill
        cv._outline = BORDER
        cv._accent = accent or self._accent_of(parent)
        cv._alive = bool(primary)
        cv._hero = bool(hero)
        cv._hover = False
        cv._press = False
        cv._lift = 0.0
        cv._entry = 1.0
        cv._band = CARD_BAND
        cv._alive_bound = False
        cv._leave_job = None
        cv._spring_job = None
        cv._lift_job = None
        cv._sheen_job = None
        cv._hero_light_x = None
        cv.bind("<Configure>", lambda e, c=cv: self._draw_card(c))
        self._cards.append((cv, inner))
        body = tk.Frame(inner, bg=fill)
        body_pad = max(0, CARD_SHELL_INSET + pad - inset)
        body.pack(fill="x", padx=body_pad, pady=body_pad)
        return cv, inner, body

    def _card(self, parent, fill=None, primary=False, accent=None, hero=False):
        fill = fill or SURFACE
        _cv, _inner, body = self._card_shell(parent, fill=fill, pad=CARD_PAD,
                                             primary=primary, accent=accent,
                                             hero=hero)
        return body

    def _draw_card(self, cv):
        w, h = cv.winfo_width(), cv.winfo_height()
        if w < 32 or h < 32:
            return
        alive = bool(getattr(cv, "_alive", False))
        hover = bool(getattr(cv, "_hover", False))
        press = alive and bool(getattr(cv, "_press", False))
        base = getattr(cv, "_fill", SURFACE)
        accent = getattr(cv, "_accent", BLUE)
        # A little page colour in every panel keeps the APK tokens from
        # reading as neutral grey in light mode.
        base = _mix(base, accent, 0.022 if alive else 0.014)
        entry = max(0.0, min(1.0, float(getattr(cv, "_entry", 1.0))))
        try:
            canvas_bg = cv.cget("bg")
        except tk.TclError:
            canvas_bg = BG
        lift = getattr(cv, "_lift", 0.0) if alive else 0.0
        # Entry: 6 px rise + fade (opacity equivalent via a fill blend).
        yoff = int(round(lift)) + int(round(6 * (1.0 - entry)))
        fill = _mix(canvas_bg, base, entry)
        # Command Center card recipe: 1 px accent-tinted border, a gradient
        # top band and layered accent glows — every card, hero strongest.
        if press:
            fill = _mix(fill, accent, 0.12)
        elif hover:
            fill = _mix(fill, accent, 0.055)
        # APK Widget.UnboltHub.Card: 24 px panel, 1 dp uf_border, 2 dp lift.
        # The depth is a real blurred halo; the hero also gets the bg_hero
        # blue/purple corner light. No decorative top band.
        alpha = 182 if alive else 120
        if hover or press:
            alpha += 36
        if self._theme == "light":
            alpha = int(alpha * 0.62)
        edge = _mix(BORDER, accent, 0.36 if alive else 0.14)
        cv.redraw(fill=fill, border=edge, lift=yoff, halos=None,
                  press_ring=None, glow=accent, glow_alpha=alpha,
                  glow2=(PURPLE if alive else None),
                  glow2_alpha=(116 if alive else 0))
        cv.delete("band")
        cv.delete("herolight")
        try:
            cv.tag_raise("surface")
        except tk.TclError:
            pass
        # The hero paint must land *after* the surface polygon is raised, or
        # the flat fill covers the gradient again.
        if getattr(cv, "_hero", False):
            self._paint_hero(cv, edge, yoff)
        else:
            cv.delete("herofill")
        cv.set_content_size(w, h, padding=cv.padding, lift=yoff,
                            band=0)

    def _paint_hero(self, cv, edge, lift=0):
        """Family hero surface: vertical bg_alt -> bg gradient + corner light.

        Tk has no gradients, so the card surface is painted row by row inside
        its true rounded path (no square corners), then a low-alpha blue wash
        lands top-left and a purple wash bottom-right. Every colour comes from
        the active token palette — no hexes here. The opaque Tk content frames
        sit on _hero_fill(), the token mix of both gradient ends, so the card
        fades from bg_alt at the top to bg at the bottom edge.
        """
        w, h = cv.winfo_width(), cv.winfo_height()
        M = int(getattr(cv, "glow_margin", 0))
        radius = float(getattr(cv, "radius", unbolt_tokens.CARD["radius"]))
        if w < 8 or h < 8:
            return
        x1, y1, x2, y2 = M, M + lift, w - M, h - M + lift
        if x2 - x1 < 8 or y2 - y1 < 8:
            return
        key = (w, h, lift, BG, BG_ALT, BLUE, PURPLE, edge)
        if getattr(cv, "_hero_key", None) != key:
            cv._hero_key = key
            cv.delete("herofill")
            rows = int(y2 - y1)
            for i in range(rows):
                y = y1 + i
                t = i / float(max(1, rows - 1))
                dy = 0.0
                if y < y1 + radius:
                    dy = (y1 + radius) - y
                elif y > y2 - radius:
                    dy = y - (y2 - radius)
                dx = 0.0
                if dy > 0:
                    dx = radius - math.sqrt(
                        max(0.0, radius * radius - dy * dy))
                cv.create_line(x1 + dx, y + 0.5, x2 - dx, y + 0.5,
                               fill=_mix(BG_ALT, BG, t), tags="herofill")
            # Corner light: blue top-left, purple bottom-right, low alpha.
            span = min(x2 - x1, y2 - y1)
            for (cx, cy, color, base) in ((x1, y1, BLUE, BG_ALT),
                                          (x2, y2, PURPLE, BG)):
                rad = max(48.0, span * 0.72)
                for k in range(9, 0, -1):
                    rr = rad * (k / 9.0)
                    a = 0.13 * (1.0 - k / 10.0) ** 1.7
                    cv.create_oval(cx - rr, cy - rr, cx + rr, cy + rr,
                                   fill=_mix(base, color, a), outline="",
                                   tags="herofill")
            # The 1 px accent-tinted border stays on top of the paint.
            pts = _rounded_points(x1, y1, x2, y2, radius)
            cv.create_polygon(pts, fill="", outline=edge, width=1,
                              smooth=False, tags="herofill")
        # Always re-raise: redraw() re-creates the flat surface polygon and
        # raises it, so a cache hit would otherwise bury the gradient.
        try:
            cv.tag_raise("herofill", "surface")
        except tk.TclError:
            pass

    def _fit_cards(self):
        self.update_idletasks()
        self._prune_alive_buttons()
        keep = []
        for cv, inner in self._cards:
            try:
                if not cv.winfo_exists():
                    continue
                cv.config(height=inner.winfo_reqheight() +
                          2 * cv.padding + int(getattr(cv, "_band", 0)) +
                          2 * int(getattr(cv, "glow_margin", 0)))
                keep.append((cv, inner))
                self._bind_card_alive(cv, inner)
            except Exception:
                continue
        self._cards = keep
        self.update_idletasks()

    def _prune_alive_buttons(self):
        live = []
        for b in getattr(self, "_alive_buttons", []):
            try:
                if b.winfo_exists():
                    live.append(b)
            except Exception:
                continue
        self._alive_buttons = live

    def _bind_card_alive(self, cv, inner):
        """Hover lift/glow + press spring on cards.

        Every card brightens its accent edge on hover (120 ms lift on the
        hero/primary cards); press behaviour stays on alive cards only.
        Bindings are added to descendants too, because the inner frame and
        labels sit above the canvas. Interactive controls keep their own
        press behaviour; the card only observes them for hover.
        """
        if getattr(cv, "_alive_bound", False):
            return
        cv._alive_bound = True
        interactive = (tk.Button, tk.Entry, tk.Text, tk.Scale, tk.Listbox,
                       tk.Spinbox, tk.Checkbutton, tk.Radiobutton)
        alive = bool(getattr(cv, "_alive", False))

        def collect(w):
            out = [w]
            try:
                for child in w.winfo_children():
                    out.extend(collect(child))
            except tk.TclError:
                pass
            return out

        widgets = [cv] + collect(inner)
        for w in widgets:
            try:
                w.bind("<Enter>", lambda e, c=cv: self._card_enter(c),
                       add="+")
                w.bind("<Leave>", lambda e, c=cv: self._card_leave(c),
                       add="+")
                if alive and (w is cv or not isinstance(w, interactive)):
                    w.bind("<ButtonPress-1>",
                           lambda e, c=cv: self._card_press(c), add="+")
                    w.bind("<ButtonRelease-1>",
                           lambda e, c=cv: self._card_release(c), add="+")
            except tk.TclError:
                continue

    def _animate_card_lift(self, cv, target):
        """120 ms ease-out-cubic hover lift / settle for a card."""
        self._cancel_anim(getattr(cv, "_lift_job", None))
        cv._lift_job = None
        if self._profile == "reduced":
            cv._lift = target
            self._draw_card(cv)
            return
        start = float(getattr(cv, "_lift", 0.0))
        steps = 4

        def step(i=0):
            try:
                if not cv.winfo_exists():
                    cv._lift_job = None
                    return
                t = (i + 1) / float(steps)
                ease = 1 - (1 - t) ** 3
                cv._lift = start + (target - start) * ease
                self._draw_card(cv)
                if i < steps - 1:
                    cv._lift_job = self._later(30, lambda: step(i + 1))
                else:
                    cv._lift_job = None
            except tk.TclError:
                cv._lift_job = None

        step()

    def _card_enter(self, cv):
        self._cancel_anim(getattr(cv, "_leave_job", None))
        cv._leave_job = None
        if not getattr(cv, "_hover", False):
            cv._hover = True
            self._sweep_card(cv)
            if getattr(cv, "_alive", False) and self._profile != "reduced":
                self._animate_card_lift(cv, -float(CARD_LIFT))
            else:
                self._draw_card(cv)

    def _card_leave(self, cv):
        self._cancel_anim(getattr(cv, "_leave_job", None))
        cv._leave_job = self._later(45, lambda: self._card_leave_final(cv))

    def _card_leave_final(self, cv):
        cv._leave_job = None
        try:
            if not cv.winfo_exists() or self._pointer_in(cv):
                return
            cv._hover = False
            cv._press = False
            self._cancel_anim(getattr(cv, "_spring_job", None))
            cv._spring_job = None
            if getattr(cv, "_alive", False) and self._profile != "reduced":
                self._animate_card_lift(cv, 0.0)
            else:
                cv._lift = 0.0
                self._draw_card(cv)
        except tk.TclError:
            pass

    def _card_press(self, cv):
        cv._press = True
        self._cancel_anim(getattr(cv, "_lift_job", None))
        cv._lift_job = None
        # Press pushes the card down; hover lifts it up. Same 2 px token.
        cv._lift = 0.0 if self._profile == "reduced" else float(CARD_LIFT)
        self._draw_card(cv)

    def _card_release(self, cv):
        if not getattr(cv, "_press", False):
            return
        cv._press = False
        if self._profile == "reduced":
            cv._lift = 0.0
            self._draw_card(cv)
            return
        self._spring_card(cv)

    def _spring_card(self, cv):
        self._cancel_anim(getattr(cv, "_spring_job", None))
        self._cancel_anim(getattr(cv, "_lift_job", None))
        cv._lift_job = None
        lift = float(CARD_LIFT)
        target = -lift if getattr(cv, "_hover", False) else 0.0
        path = [1.3 * lift, -0.2 * lift, target]

        def step(i=0):
            try:
                if not cv.winfo_exists():
                    return
                cv._lift = path[i]
                self._draw_card(cv)
                if i + 1 < len(path):
                    cv._spring_job = self._later(
                        24, lambda: step(i + 1))
                else:
                    cv._spring_job = None
            except tk.TclError:
                pass

        step()

    def _sweep_card(self, cv):
        """One 1.1 px diagonal accent sweep, one pass, then still."""
        if self._profile == "reduced" or self._work_active():
            return
        try:
            w, h = cv.winfo_width(), cv.winfo_height()
        except tk.TclError:
            return
        if w < 80 or h < 60:
            return
        self._cancel_anim(getattr(cv, "_sheen_job", None))
        accent = getattr(cv, "_accent", BLUE)
        slope = h * 0.30
        margin = 12
        steps = 41

        def step(i=0):
            try:
                if not cv.winfo_exists() or not cv.winfo_ismapped():
                    cv._sheen_job = None
                    cv.delete("sheen")
                    return
                cv.delete("sheen")
                t = i / float(steps - 1)
                ease = 1 - (1 - t) ** 3
                x = -slope - margin + (w + slope + margin * 2) * ease
                top_x = x + slope
                if x >= margin and top_x <= w - margin:
                    cv.create_line(x, h - margin, top_x, margin,
                                   fill=_mix(cv._fill, accent, 0.82),
                                   width=1.1, tags="sheen")
                if i < steps - 1:
                    cv._sheen_job = self._later(29, lambda: step(i + 1))
                else:
                    cv._sheen_job = None
                    cv.delete("sheen")
            except tk.TclError:
                pass

        step()

    def _sweep_hero_cards(self):
        """One sweep per page entry on the first visible hero card."""
        if self._profile == "reduced" or self._work_active():
            return
        for cv, _inner in list(self._cards):
            try:
                if not cv.winfo_exists() or not cv.winfo_ismapped():
                    continue
            except tk.TclError:
                continue
            if getattr(cv, "_alive", False):
                self._sweep_card(cv)
                break

    # ----------------------------------------------------- hero light -----
    def _sync_hero_light(self):
        """Point the travelling band light at the visible hero card."""
        self._cancel_anim(getattr(self, "_hero_light_job", None))
        self._hero_light_job = None
        if self._profile == "reduced":
            for cv, _inner in list(self._cards):
                try:
                    cv.delete("herolight")
                except Exception:
                    pass
            return
        self._hero_light_job = self._later(60, self._hero_light_step)

    def _hero_light_step(self):
        if self._profile == "reduced":
            self._hero_light_job = None
            return
        try:
            if not self.winfo_exists():
                self._hero_light_job = None
                return
        except tk.TclError:
            self._hero_light_job = None
            return
        hero = None
        for cv, _inner in list(self._cards):
            try:
                if not cv.winfo_exists() or not cv.winfo_ismapped():
                    continue
                if getattr(cv, "_alive", False):
                    hero = cv
                    break
            except tk.TclError:
                continue
        if hero is None:
            self._hero_light_job = None
            return
        try:
            w, h = hero.winfo_width(), hero.winfo_height()
            if w < 80 or h < 60:
                self._hero_light_job = None
                return
            M = int(getattr(hero, "glow_margin", 0))
            x = float(getattr(hero, "_hero_light_x", None) or 40.0) + 4.0
            if x > w - 40.0:
                x = 40.0
            hero._hero_light_x = x
            accent = getattr(hero, "_accent", BLUE)
            hero.delete("herolight")
            # A soft 44 px shimmer travelling along the hero's top edge.
            hero.create_line(x - 22, M + 3, x + 22, M + 3,
                             fill=_mix(accent, "#ffffff", 0.22),
                             width=3, capstyle="round", tags="herolight")
            hero.create_line(x - 4, M + 3, x + 18, M + 3,
                             fill=_mix(accent, "#ffffff", 0.62),
                             width=1, capstyle="round", tags="herolight")
        except tk.TclError:
            pass
        self._hero_light_job = self._later(48, self._hero_light_step)

    def _card_title(self, body, title, help_text=None, label=None):
        if label:
            self._section_label(body, label)
        tk.Label(body, text=title, bg=body.cget("bg"), fg=TEXT,
                 font=F_TITLE, anchor="w",
                 justify="left").pack(fill="x", pady=(2, 0))
        if help_text:
            self._help(body, help_text, pady=(4, 0))

    def _accordion_card(self, parent, key, title, summary, default_open=False,
                        fill=None, wrap=None):
        """Branded accordion card; remembers open/closed in prefs."""
        fill = fill or SURFACE
        accent = self._accent_of(parent)
        default_open = DEFAULT_ACCORDIONS.get(key, default_open)
        wrap = wrap or WRAP
        cv, inner, body = self._card_shell(parent, fill=fill, pad=0)
        header = tk.Frame(inner, bg=fill, takefocus=1, highlightthickness=2,
                          highlightbackground=fill, highlightcolor=accent,
                          cursor="hand2")
        header.pack(fill="x", padx=0, pady=(0, 10))
        self._focus_ring(header, fill, accent)
        chev = tk.Label(header, text="▸", bg=fill, fg=accent,
                        font=(SANS, 14, "bold"))
        chev.pack(side="left", padx=(0, 10))
        text = tk.Frame(header, bg=fill)
        text.pack(side="left", fill="x", expand=True)
        title_lbl = tk.Label(text, text=title, bg=fill, fg=TEXT,
                             font=F_HEAD, anchor="w")
        title_lbl.pack(fill="x")
        summary_lbl = tk.Label(text, text=summary, bg=fill, fg=DIM,
                               font=F_SEC, anchor="w", justify="left",
                               wraplength=wrap)
        summary_lbl.pack(fill="x")
        content = tk.Frame(inner, bg=fill)

        saved = (self.prefs.get("accordions") or {}).get(key, default_open)
        is_open = bool(saved)

        info = {
            "key": key,
            "open": is_open,
            "default_open": bool(default_open),
            "header": header,
            "chev": chev,
            "summary": summary_lbl,
            "content": content,
            "inner": inner,
            "fill": fill,
        }

        def toggle(event=None):
            info["open"] = not info["open"]
            if info["open"]:
                content.pack(fill="x", padx=0, pady=(0, 4))
                chev.configure(text="▾")
            else:
                content.pack_forget()
                chev.configure(text="▸")
            self._save_accordion(key, info["open"])
            self._fit_cards()
            return "break"

        info["toggle"] = toggle
        self._accordions[key] = info

        row_widgets = [header, chev, text, title_lbl, summary_lbl]

        def tint(color):
            for w in row_widgets:
                try:
                    w.configure(bg=color)
                except tk.TclError:
                    pass

        def row_enter(_e=None):
            tint(_mix(fill, accent, 0.06))

        def row_leave(_e=None):
            tint(fill)

        def row_press(_e=None):
            tint(_mix(fill, accent, 0.14))

        def row_release(_e=None):
            tint(_mix(fill, accent, 0.06)
                 if self._pointer_in(header) else fill)

        for w in row_widgets:
            try:
                w.bind("<Enter>", row_enter, add="+")
                w.bind("<Leave>", row_leave, add="+")
                w.bind("<ButtonPress-1>", row_press, add="+")
                w.bind("<ButtonRelease-1>", row_release, add="+")
            except tk.TclError:
                pass

        def bind_click(widget):
            widget.bind("<Button-1>", toggle)
            for child in widget.winfo_children():
                bind_click(child)

        bind_click(header)
        header.bind("<Return>", toggle)
        header.bind("<space>", toggle)
        if is_open:
            content.pack(fill="x", padx=0, pady=(0, 4))
            chev.configure(text="▾")
        return content

    def _save_accordion(self, key, is_open):
        acc = self.prefs.setdefault("accordions", {})
        acc[key] = bool(is_open)
        save_prefs(self.prefs)

    def _set_accordion_summary(self, key, text):
        info = self._accordions.get(key)
        if info:
            try:
                info["summary"].configure(text=text)
            except Exception:
                pass

    def _open_accordion(self, key):
        info = self._accordions.get(key)
        if info and not info["open"]:
            info["toggle"]()

    def _reset_accordion_layout(self):
        for info in self._accordions.values():
            if info["open"] != info["default_open"]:
                info["toggle"]()
        save_prefs(self.prefs)
        self._fit_cards()
        self._set_status("Layout reset — accordions are back to their "
                         "default open/closed state.", "ok")

    # ------------------------------------------------------------ home ----
    def _build_home(self, page):
        body = self._page_body(page, "home")

        # ---------------------------------------------------------- hero ---
        # APK home_hero: device name, Android/build line, three state chips
        # and the copy/share/refresh row. Family hero surface: bg_alt -> bg
        # vertical gradient with a blue/purple corner light, painted by
        # _paint_hero(); the content sits on the token mix of both ends.
        hero_fill = self._hero_fill()
        hero = self._card(body, fill=hero_fill, primary=True, hero=True)
        self._section_label(hero, "Device")
        top = tk.Frame(hero, bg=hero_fill)
        top.pack(fill="x", pady=(4, 0))
        ringwrap = tk.Frame(top, bg=hero_fill)
        ringwrap.pack(side="left", anchor="n", padx=(0, 18), pady=(2, 0))
        self.hero_ring = tk.Canvas(ringwrap, width=78, height=78,
                                   bg=hero_fill, highlightthickness=0, bd=0)
        self.hero_ring.pack()
        right = tk.Frame(top, bg=hero_fill)
        right.pack(side="left", fill="x", expand=True)
        self.hero_title = tk.Label(right, text="No phone yet", bg=hero_fill,
                                   fg=TEXT, font=F_DISPLAY, anchor="w",
                                   justify="left", wraplength=WRAP)
        self.hero_title.pack(fill="x")
        self.hero_sub = tk.Label(
            right, text="Plug in with USB debugging on, or open the Hub app "
                        "on the same Wi-Fi.", bg=hero_fill, fg=DIM,
            font=(SANS, 13), anchor="w", justify="left", wraplength=WRAP)
        self.hero_sub.pack(fill="x", pady=(4, 0))
        chiprow = tk.Frame(right, bg=hero_fill)
        chiprow.pack(fill="x", pady=(10, 0))
        self.hero_chips = {}
        for key, label in (("root", "Root"), ("boot", "Bootloader"),
                           ("verified", "Verified boot")):
            chip = self._chip(chiprow, label + "  —", DIM)
            chip.pack(side="left", padx=(0, 6))
            self.hero_chips[key] = chip
        self.hero_build = tk.Label(
            right, text="Build details appear when a phone connects.",
            bg=hero_fill, fg=DIM, font=F_MONO, anchor="w", justify="left",
            wraplength=WRAP)
        self.hero_build.pack(fill="x", pady=(8, 0))
        actions = tk.Frame(hero, bg=hero_fill)
        actions.pack(fill="x", pady=(14, 0))
        self._btn(actions, "Copy info", command=self._copy_diagnostics,
                  kind="ghost").pack(side="left")
        self._btn(actions, "Share report", command=self._share_report,
                  kind="ghost").pack(side="left", padx=(8, 0))
        self.home_primary = self._btn(actions, "Find my phone",
                                      command=self._home_find,
                                      kind="primary")
        self.home_primary.pack(side="left", padx=(8, 0))

        # ------------------------------------------------- getting started --
        head = tk.Frame(body, bg=self._page_bg())
        head.pack(fill="x", pady=(14, 4))
        self._section_label(head, "Getting started")
        start = self._card(body)
        self._card_title(start, "Start here",
                         "Check this phone, then open the Playground.")
        row = tk.Frame(start, bg=SURFACE)
        row.pack(fill="x", pady=(10, 0))
        self._btn(row, "Replay tutorial",
                  command=lambda: self._show_tutorial(force=True),
                  kind="ghost").pack(side="left")
        self._btn(row, "Find my phone", command=self._home_find,
                  kind="ghost").pack(side="left", padx=(8, 0))

        # ----------------------------------------------------- playground --
        head = tk.Frame(body, bg=self._page_bg())
        head.pack(fill="x", pady=(10, 4))
        self._section_label(head, "Playground")
        play = self._card(body)
        phead = tk.Frame(play, bg=SURFACE)
        phead.pack(fill="x")
        tk.Label(phead, text="Pocket lab", bg=SURFACE, fg=TEXT,
                 font=(SANS, 18, "bold"), anchor="w").pack(side="left")
        chipwrap = tk.Frame(phead, bg=SURFACE)
        chipwrap.pack(side="right")
        self._chip(chipwrap, "Offline", DIM).pack()
        self._help(play,
                   "Five toys built from the sensors already in your phone. "
                   "No account, no network, no upload.", pady=(6, 0))
        tk.Label(play, text="Tilt Maze · Field · Pulse · Buzz · Gravity",
                 bg=SURFACE, fg=TEXT, font=(SANS, 12, "bold"),
                 anchor="w").pack(fill="x", pady=(8, 0))
        prows = tk.Frame(play, bg=SURFACE)
        prows.pack(fill="x", pady=(10, 0))
        self._btn(prows, "Open playground",
                  command=self._open_playground, kind="primary").pack(
            side="left")

        # --------------------------------------------------------- device --
        head = tk.Frame(body, bg=self._page_bg())
        head.pack(fill="x", pady=(10, 4))
        self._section_label(head, "Device")
        device = self._card(body)
        self._card_title(device, "Device details",
                         "Read-only vitals from the phone currently attached.")
        tk.Frame(device, bg=SURFACE_2, height=1).pack(fill="x", pady=(10, 2))
        tk.Label(device, text="RESOURCES", bg=SURFACE, fg=DIM,
                 font=F_SECTION, anchor="w").pack(fill="x", pady=(6, 0))
        self.home_bars = {}
        self._resource_row(device, "storage", "Storage",
                           "Free space for apps, photos and files.")
        self._resource_row(device, "memory", "Memory (RAM)",
                           "RAM used by open apps. A high number is normal.")
        self._resource_row(device, "battery", "Battery",
                           "Charge level and whether the phone is plugged in.")
        self.device_summary = tk.Label(
            device, text="Plug in a phone to read storage, memory and "
                         "battery.", bg=SURFACE, fg=DIM, font=(SANS, 12),
            anchor="w", justify="left", wraplength=WRAP)
        self.device_summary.pack(fill="x", pady=(10, 0))

        # ------------------------------------------------------- ecosystem --
        head = tk.Frame(body, bg=self._page_bg())
        head.pack(fill="x", pady=(10, 4))
        self._section_label(head, "Ecosystem")
        eco = self._card(body)
        self._card_title(eco, "PolyQon colours",
                         "Optional: borrow PolyQon's accent colours. Hub only "
                         "reads them.")
        swatches = tk.Frame(eco, bg=SURFACE)
        swatches.pack(fill="x", pady=(10, 0))
        for label, color in (("Primary", BLUE), ("Secondary", PURPLE),
                             ("Tertiary", CYAN)):
            cell = tk.Frame(swatches, bg=SURFACE)
            cell.pack(side="left", padx=(0, 16))
            dot = tk.Canvas(cell, width=26, height=26, bg=SURFACE,
                            highlightthickness=0, bd=0)
            dot.pack(side="left")
            dot.create_oval(2, 2, 24, 24, fill=color, outline="")
            tk.Label(cell, text=label, bg=SURFACE, fg=DIM,
                     font=(SANS, 11)).pack(side="left", padx=(6, 0))
        erow = tk.Frame(eco, bg=SURFACE)
        erow.pack(fill="x", pady=(10, 0))
        self._btn(erow, "Get PolyQon", command=self._get_polyqon,
                  kind="ghost").pack(side="left")
        self._help(eco,
                   "PolyQon owns the palette. Hub only mirrors the colours you "
                   "choose there — it never changes the phone.")

        # ---------------------------------------------- phone + pairing ----
        head = tk.Frame(body, bg=self._page_bg())
        head.pack(fill="x", pady=(14, 4))
        self._section_label(head, "Phone")
        phone = self._card(body)
        phead = tk.Frame(phone, bg=SURFACE)
        phead.pack(fill="x")
        tk.Label(phead, text="Phone status", bg=SURFACE, fg=TEXT,
                 font=(SANS, 14, "bold")).pack(side="left")
        self.home_phone_chip = tk.Frame(phead, bg=SURFACE)
        self.home_phone_chip.pack(side="right")
        self.phone_title = tk.Label(phone, text="No phone yet", bg=SURFACE,
                                    fg=DIM, font=(SANS, 13, "bold"),
                                    anchor="w", justify="left",
                                    wraplength=WRAP)
        self.phone_title.pack(fill="x", pady=(8, 0))
        self.phone_body = tk.Label(
            phone,
            text="Plug in with USB debugging on, or open the Hub app on the "
                 "same Wi-Fi and tap Find my phone.",
            bg=SURFACE, fg=DIM, font=(SANS, 12), anchor="w", justify="left",
            wraplength=WRAP)
        self.phone_body.pack(fill="x", pady=(4, 0))
        self.phone_detail = tk.Label(phone, text="", bg=SURFACE, fg=DIM,
                                     font=(MONO, 12), anchor="w",
                                     justify="left", wraplength=WRAP)
        self.phone_detail.pack(fill="x", pady=(4, 0))
        self.phone_tech_help = self._help(
            phone,
            "chip is the phone's processor; kernel is the core of Android. "
            "Both are read-only details.", pady=(3, 0))
        self.phone_actions = tk.Frame(phone, bg=SURFACE)
        self.phone_actions.pack(fill="x", pady=(10, 0))
        self.home_listener = tk.Label(phone, text="", bg=SURFACE, fg=DIM,
                                      font=(SANS, 11), anchor="w",
                                      justify="left", wraplength=WRAP)
        self.home_listener.pack(fill="x", pady=(8, 0))
        self._help(phone,
                   "LAN broadcast: the Hub phone app announces itself only on "
                   "your local Wi-Fi. It shares model, Android version and "
                   "root state — read-only, never your files.")

        pair = self._accordion_card(
            body, "home.pairing", "Pairing PIN and QR",
            "Only needed when the phone app asks for a code", default_open=False)
        self._help(pair,
                   "Pairing shares read-only device info with the Hub app. It "
                   "does not control the phone and it does not leave your "
                   "network.")
        pinrow = tk.Frame(pair, bg=SURFACE)
        pinrow.pack(fill="x", pady=(10, 0))
        self.pin_lbl = tk.Label(pinrow, text="", bg=SURFACE, fg=TEXT,
                                font=(MONO, 15, "bold"), anchor="w")
        self.pin_lbl.pack(side="left")
        pinbtns = tk.Frame(pair, bg=SURFACE)
        pinbtns.pack(fill="x", pady=(10, 0))
        newpin = self._btn(pinbtns, "New PIN", command=self._new_pin,
                           kind="ghost")
        newpin.pack(side="left")
        self.pin_undo = self._btn(pinbtns, "Restore previous PIN",
                                  command=self._undo_pin, kind="ghost")
        self.pin_undo.pack(side="left", padx=(8, 0))
        self.pin_undo.configure(state="disabled")
        find = self._btn(pinbtns, "Find phones",
                         command=self._scan_lan, kind="ghost")
        find.pack(side="left", padx=(8, 0))
        self._help(pair,
                   "New PIN changes the 6-digit code the phone app uses. The "
                   "old code stops working until you restore it.")
        qrrow = tk.Frame(pair, bg=SURFACE)
        qrrow.pack(fill="x", pady=(10, 0))
        self.qr_label = tk.Label(qrrow, bg=SURFACE, fg=DIM,
                                 font=(SANS, 12), justify="left",
                                 anchor="w", wraplength=WRAP)
        self.qr_label.pack(side="left")
        self.pair_meta = tk.Label(pair,
                                  text="Type the PIN into the Hub app on your "
                                       "phone. Pairing is optional for a "
                                       "read-only connection.",
                                  bg=SURFACE, fg=DIM, font=(SANS, 12),
                                  anchor="w", justify="left", wraplength=WRAP)
        self.pair_meta.pack(fill="x", pady=(8, 0))
        self._help(pair,
                   "Find phones scans your local network for the Hub app. It "
                   "does not send anything to the internet.")
        footer = tk.Label(body, text="Everything on this screen is read "
                                     "on-device. Nothing is uploaded.",
                          bg=self._page_bg(), fg=DIM, font=(SANS, 11),
                          anchor="w")
        footer.pack(fill="x", pady=(4, 0))
        self._refresh_pin_ui()
        self._draw_qr(self.qr_label)
        self.after_idle(self._refresh_home_hero)

    # ------------------------------------------------------- home helpers --
    def _resource_row(self, parent, key, title, desc):
        row = tk.Frame(parent, bg=SURFACE)
        row.pack(fill="x", pady=(12, 0))
        head = tk.Frame(row, bg=SURFACE)
        head.pack(fill="x")
        tk.Label(head, text=title, bg=SURFACE, fg=TEXT,
                 font=(SANS, 13, "bold"), anchor="w").pack(side="left")
        value = tk.Label(head, text="—", bg=SURFACE, fg=DIM,
                         font=F_MONO, anchor="e")
        value.pack(side="right")
        bar = tk.Canvas(row, height=8, bg=SURFACE, highlightthickness=0, bd=0)
        bar.pack(fill="x", pady=(6, 0))
        self._help(row, desc, pady=(4, 0))
        self.home_bars[key] = {"bar": bar, "value": value, "frac": 0.0,
                               "color": self._accent}
        bar.bind("<Configure>", lambda e, k=key: self._draw_resource_bar(k))

    def _draw_resource_bar(self, key):
        info = getattr(self, "home_bars", {}).get(key)
        if not info:
            return
        bar = info["bar"]
        try:
            w = max(12, bar.winfo_width())
            h = 8
            bar.delete("all")
            accent = info.get("color") or self._accent
            bar.create_line(4, h / 2, w - 4, h / 2,
                            fill=_mix(SURFACE, SURFACE_3, 0.85),
                            width=h, capstyle="round")
            frac = max(0.0, min(1.0, float(info.get("frac", 0.0))))
            if frac > 0.005:
                end = 4 + (w - 8) * frac
                bar.create_line(4, h / 2, end, h / 2,
                                fill=_mix(SURFACE, accent, 0.22),
                                width=h + 4, capstyle="round")
                bar.create_line(4, h / 2, end, h / 2, fill=accent,
                                width=h, capstyle="round")
        except tk.TclError:
            pass

    def _set_home_resource(self, key, fraction, text, color=None):
        info = getattr(self, "home_bars", {}).get(key)
        if not info:
            return
        info["frac"] = fraction
        if color:
            info["color"] = color
        try:
            info["value"].configure(text=text)
            info["value"].configure(fg=(color or DIM))
        except tk.TclError:
            pass
        self._draw_resource_bar(key)

    def _draw_hero_ring(self, accent, connected):
        cv = getattr(self, "hero_ring", None)
        if cv is None:
            return
        try:
            cv.delete("all")
            base = cv.cget("bg")
            cv.create_oval(4, 4, 74, 74, outline=_mix(base, accent, 0.20),
                           width=2)
            if connected:
                cv.create_arc(4, 4, 74, 74, start=90, extent=-300,
                              style="arc", outline=accent, width=3)
            else:
                cv.create_arc(4, 4, 74, 74, start=90, extent=-300,
                              style="arc", outline=_mix(base, accent, 0.45),
                              width=3, dash=(3, 4))
            # Simple phone glyph, centred in the ring.
            pts = _rounded_points(31, 22, 47, 56, 6)
            cv.create_polygon(pts, fill="", outline=accent, width=2,
                              smooth=False)
            cv.create_line(36, 49, 42, 49, fill=accent, width=2,
                           capstyle="round")
            cv.create_oval(36, 26, 42, 32, outline=accent, width=1)
        except tk.TclError:
            pass

    def _refresh_home_hero(self):
        if not hasattr(self, "hero_title"):
            return
        dash = getattr(self, "dash_last", {}) or {}
        verified = str(dash.get("verifiedbootstate", "")).lower()
        locked = str(dash.get("flash_locked", ""))
        build = str(dash.get("build", "") or "")
        if self.phone:
            m = self.phone
            brand = str(m.get("brand", "?")).capitalize()
            model = str(m.get("model", "?"))
            root = str(m.get("root", "?")).lower()
            self.hero_title.configure(text=brand + " " + model, fg=TEXT)
            self.hero_sub.configure(
                text="Android " + str(m.get("android", "?")) +
                     " · " + ("rooted" if root in ("yes", "true", "rooted")
                              else "root: " + str(m.get("root", "?"))))
            self.hero_build.configure(
                text="chip " + str(m.get("soc", "?")) +
                     " · kernel " + str(m.get("kernel", "?")) +
                     (" · " + build if build else ""))
            self.hero_chips["root"].configure(
                text=("Root  " + str(m.get("root", "?"))).strip(),
                fg=(GREEN if root in ("yes", "true", "rooted") else GOLD))
            self._draw_hero_ring(GREEN if root in ("yes", "true", "rooted")
                                 else BLUE, True)
        elif self._eco_serial:
            self.hero_title.configure(text="USB phone", fg=TEXT)
            self.hero_sub.configure(
                text="Connected over USB. Open the Hub app on the same Wi-Fi "
                     "for model and root details.")
            self.hero_build.configure(
                text="serial " + str(self._eco_serial) +
                     (" · " + build if build else ""))
            self.hero_chips["root"].configure(text="Root  —", fg=DIM)
            self._draw_hero_ring(BLUE, True)
        else:
            self.hero_title.configure(text="No phone yet", fg=TEXT)
            self.hero_sub.configure(
                text="Plug in with USB debugging on, or open the Hub app on "
                     "the same Wi-Fi.")
            self.hero_build.configure(
                text="Build details appear when a phone connects.")
            self.hero_chips["root"].configure(text="Root  —", fg=DIM)
            self._draw_hero_ring(BLUE, False)
        if locked == "1":
            self.hero_chips["boot"].configure(text="Bootloader  Locked",
                                              fg=GREEN)
        elif locked == "0":
            self.hero_chips["boot"].configure(text="Bootloader  Unlocked",
                                              fg=GOLD)
        else:
            self.hero_chips["boot"].configure(
                text="Bootloader  —",
                fg=(GREEN if locked == "1" else DIM))
        if verified == "green":
            self.hero_chips["verified"].configure(
                text="Verified boot  Green", fg=GREEN)
        elif verified:
            self.hero_chips["verified"].configure(
                text="Verified boot  " + verified.capitalize(), fg=GOLD)
        else:
            self.hero_chips["verified"].configure(
                text="Verified boot  —", fg=DIM)

    def _share_report(self):
        self._copy_diagnostics()
        self._set_status("Report copied — paste it into your message. Review "
                         "the serial before sharing.", "ok")

    def _get_polyqon(self):
        cmd = find_polyqon()
        if cmd:
            self.launch(cmd, "PolyQon")
        else:
            self._open_url(SITE + "/downloads/", "downloads")

    def _open_phone_tab(self, tab=1):
        adb = self._adb()
        serial = self._usb_serial()
        if not adb or not serial:
            self._set_status("No USB phone attached — open Hub on the phone "
                             "to use the Playground.", "warn")
            return
        try:
            subprocess.Popen([adb, "-s", serial, "shell", "am", "start",
                              "-n", "com.unbolt.hub/.MainActivity",
                              "--ei", "tab", str(tab)])
            self._set_status("Opened the Hub app on the phone.", "ok")
        except Exception as e:
            self._set_status("Couldn't open the phone app — " + _short(e, 70),
                             "bad")

    def _open_playground(self):
        win = tk.Toplevel(self)
        win.title("Playground — Pocket lab")
        win.configure(bg=BG_ALT)
        win.transient(self)
        wrap = tk.Frame(win, bg=BG_ALT)
        wrap.pack(fill="both", expand=True, padx=22, pady=20)
        tk.Label(wrap, text="Pocket lab", bg=BG_ALT, fg=TEXT,
                 font=(SANS, 22, "bold"), anchor="w").pack(fill="x")
        tk.Label(wrap, text="Five toys built from the sensors already in "
                            "your phone. No account, no network, no upload.",
                 bg=BG_ALT, fg=DIM, font=(SANS, 12), anchor="w",
                 justify="left", wraplength=520).pack(fill="x", pady=(6, 12))
        grid = tk.Frame(wrap, bg=BG_ALT)
        grid.pack(fill="x")
        toys = (("Tilt Maze", "Tilt the phone to roll the ball to the exit."),
                ("Field", "Watch the magnetic field around the phone."),
                ("Pulse", "See your heartbeat in the camera preview."),
                ("Buzz", "Turn the phone into a haptic metronome."),
                ("Gravity", "A spirit level for shelves and frames."))
        for i, (title, desc) in enumerate(toys):
            cell = tk.Frame(grid, bg=SURFACE, highlightthickness=0, bd=0)
            cell.grid(row=i // 2, column=i % 2, sticky="nsew",
                      padx=(0, 10), pady=(0, 10))
            tk.Label(cell, text=title, bg=SURFACE, fg=TEXT,
                     font=(SANS, 14, "bold"), anchor="w").pack(
                fill="x", padx=14, pady=(12, 2))
            tk.Label(cell, text=desc, bg=SURFACE, fg=DIM,
                     font=(SANS, 11), anchor="w", justify="left",
                     wraplength=220).pack(fill="x", padx=14, pady=(0, 12))
        grid.grid_columnconfigure(0, weight=1)
        grid.grid_columnconfigure(1, weight=1)
        row = tk.Frame(wrap, bg=BG_ALT)
        row.pack(fill="x", pady=(6, 0))
        self._btn(row, "Open Hub on phone",
                  command=lambda: self._open_phone_tab(1),
                  kind="primary").pack(side="left")
        self._btn(row, "Close", command=win.destroy,
                  kind="ghost").pack(side="left", padx=(8, 0))
        tk.Label(wrap, text="The toys run on the phone app because they use "
                            "its motion, magnetic and camera sensors.",
                 bg=BG_ALT, fg=DIM, font=(SANS, 11), anchor="w",
                 justify="left", wraplength=520).pack(fill="x", pady=(10, 0))
        win.update_idletasks()
        try:
            x = self.winfo_rootx() + (self.winfo_width() - 620) // 2
            y = self.winfo_rooty() + 90
            win.geometry("620x%d+%d+%d" % (
                max(420, win.winfo_reqheight() + 20), max(0, x), max(0, y)))
            win.grab_set()
        except Exception:
            pass

    def _refresh_pin_ui(self):
        if not hasattr(self, "pin_lbl"):
            return
        self.pin_lbl.configure(text="PIN  " + self.pair_pin)
        try:
            self.pin_undo.configure(
                state=("normal" if self._old_pin else "disabled"))
        except Exception:
            pass

    def _home_find(self):
        self._scan_lan()

    def _new_pin(self):
        self._old_pin = self.pair_pin
        self.pair_pin = "%06d" % random.randint(0, 999999)
        self._refresh_pin_ui()
        self._draw_qr(self.qr_label)
        self._last_phone_key = None
        self._refresh_phone_ui()
        if hasattr(self, "pair_meta"):
            self.pair_meta.configure(
                text="New PIN ready. Use Restore previous PIN to go back.")
        self._set_status("New PIN ready — the previous PIN stops working. "
                         "Restore previous PIN is next to it.", "info")

    def _undo_pin(self):
        if not self._old_pin:
            return
        self.pair_pin = self._old_pin
        self._old_pin = None
        self._refresh_pin_ui()
        self._draw_qr(self.qr_label)
        self._last_phone_key = None
        self._refresh_phone_ui()
        if hasattr(self, "pair_meta"):
            self.pair_meta.configure(
                text="Previous PIN restored. Type it into the Hub app.")
        self._set_status("Previous PIN restored — the old code works again.",
                         "ok")

    def _draw_qr(self, label):
        if not HAS_QR:
            try:
                label.configure(image="", text=(
                    "QR code unavailable in this build. Enter the PIN above "
                    "in the Hub app — that works just the same."))
            except Exception:
                pass
            return
        try:
            img = _qr.make("unbolt-pair:" + self.pair_pin, box_size=3,
                           border=1).convert("RGB")
            photo = _imtk.PhotoImage(img)
            label.configure(image=photo, text="")
            label.image = photo
        except Exception:
            try:
                label.configure(text="QR code unavailable — enter the PIN "
                                     "above in the Hub app.")
            except Exception:
                pass

    def _refresh_phone_ui(self):
        if not hasattr(self, "phone_title"):
            return
        self._refresh_home_hero()
        for w in self.home_phone_chip.winfo_children():
            w.destroy()
        for w in self.phone_actions.winfo_children():
            w.destroy()
        if self.phone:
            m = self.phone
            brand = str(m.get("brand", "?")).capitalize()
            model = str(m.get("model", "?"))
            paired = bool(self.pair_pin) and str(m.get("pin", "")) == self.pair_pin
            self.phone_title.configure(
                text=brand + " " + model +
                     ("  ·  paired ✓" if paired else "  ·  not paired"),
                fg=GREEN)
            self.phone_body.configure(
                text="Android " + str(m.get("android", "?")) +
                     " · root: " + str(m.get("root", "?")))
            self.phone_detail.configure(
                text="chip " + str(m.get("soc", "?")) +
                     " · kernel " + str(m.get("kernel", "?")) +
                     (" · " + self.phone_ip if self.phone_ip else ""))
            self.phone_tech_help.configure(
                text="chip is the phone's processor; kernel is the core of "
                     "Android. Both are read-only details.")
            self.phone_tech_help.pack(fill="x", pady=(3, 0),
                                     before=self.phone_actions)
            self.phone_detail.pack(fill="x", pady=(4, 0),
                                   before=self.phone_tech_help)
            self._chip(self.home_phone_chip, "Connected", GREEN).pack()
            wiki = self._btn(self.phone_actions, "Open device wiki ↗",
                             command=lambda: self._open_url(
                                 SITE + "/devices/plug-in/", "device wiki"),
                             kind="ghost")
            wiki.pack(side="left")
            if shutil.which("scrcpy"):
                mirror = self._btn(self.phone_actions, "Mirror screen",
                                   command=self.remote_usb, kind="ghost")
                mirror.pack(side="left", padx=(8, 0))
            else:
                self._help(self.phone_actions,
                           "scrcpy isn't installed, so Mirror screen is off. "
                           "Install it with sudo apt install scrcpy.")
            self.home_primary.configure(text="Find my phone again")
        elif self._eco_serial:
            self.phone_title.configure(text="USB phone connected", fg=GREEN)
            self.phone_body.configure(
                text="Device checks are active over USB. Open the Hub app on "
                     "the same Wi-Fi for model and root details.")
            self.phone_detail.configure(
                text="serial " + str(self._eco_serial))
            self.phone_tech_help.configure(
                text="The serial is the phone's hardware ID. Hub only shows "
                     "it here and in diagnostics you choose to copy.")
            self.phone_tech_help.pack(fill="x", pady=(3, 0),
                                     before=self.phone_actions)
            self.phone_detail.pack(fill="x", pady=(4, 0),
                                   before=self.phone_tech_help)
            self._chip(self.home_phone_chip, "USB connected", GREEN).pack()
            wiki = self._btn(self.phone_actions, "Open device wiki ↗",
                             command=lambda: self._open_url(
                                 SITE + "/devices/plug-in/", "device wiki"),
                             kind="ghost")
            wiki.pack(side="left")
            if shutil.which("scrcpy"):
                mirror = self._btn(self.phone_actions, "Mirror screen",
                                   command=self.remote_usb, kind="ghost")
                mirror.pack(side="left", padx=(8, 0))
            adv = self._btn(self.phone_actions, "Connection help",
                            command=lambda: self._show_page("advanced"),
                            kind="ghost")
            adv.pack(side="left", padx=(8, 0))
            self.home_primary.configure(text="Find my phone")
        else:
            self.phone_title.configure(text="No phone yet", fg=DIM)
            self.phone_body.configure(
                text="Plug in with USB debugging on, or open the Hub app on "
                     "the same Wi-Fi and tap Find my phone.")
            self.phone_detail.configure(text="")
            self.phone_tech_help.configure(
                text="Chip and kernel details appear when a phone connects.")
            self.phone_detail.pack_forget()
            self.phone_tech_help.pack_forget()
            self._chip(self.home_phone_chip, "Not connected", DIM).pack()
            pair = self._btn(self.phone_actions, "Open pairing",
                             command=lambda: self._open_accordion("home.pairing"),
                             kind="ghost")
            pair.pack(side="left")
            adv = self._btn(self.phone_actions, "Connection help",
                            command=lambda: self._show_page("advanced"),
                            kind="ghost")
            adv.pack(side="left", padx=(8, 0))
            self.home_primary.configure(text="Find my phone")
        self._refresh_header_state()
        self._fit_cards()

    def _refresh_header_state(self):
        if not hasattr(self, "header_chip"):
            return
        if self.phone:
            self.header_chip.configure(text="Phone connected", fg=GREEN)
        elif self._eco_serial:
            self.header_chip.configure(text="USB phone connected", fg=GREEN)
        elif self.listener_error:
            self.header_chip.configure(text="Phone link offline", fg=GOLD)
        elif self.network_ok is False:
            self.header_chip.configure(text="No network", fg=GOLD)
        else:
            self.header_chip.configure(text="No phone yet", fg=MUTED)

    # ----------------------------------------------------------- tools ----
    def _build_tools(self, page):
        body = self._page_body(page, "tools")
        hero = self._card(body, fill=SURFACE_2, primary=True)
        self._card_title(
            hero, "Launch what you need",
            "RootForge, Orbit and PolyQon in one click. Nothing here changes "
            "your phone.", label="Tools")
        row = tk.Frame(hero, bg=SURFACE_2)
        row.pack(fill="x", pady=(12, 0))
        self._btn(row, "Open downloads ↗",
                  command=lambda: self._open_url(SITE + "/downloads/",
                                                 "downloads"),
                  kind="primary").pack(side="left")
        self._btn(row, "Search actions (Ctrl+K)",
                  command=self._open_palette, kind="ghost").pack(
            side="left", padx=(8, 0))

        task = self._card(body)
        self._card_title(task, "Installed tools",
                         "Launch with one click; versions and updates live on "
                         "the Updates page.")
        self.tools_list = tk.Frame(task, bg=SURFACE)
        self.tools_list.pack(fill="x")
        self._render_tool_cards()

        mirror = self._accordion_card(
            body, "tools.mirror", "Mirror and test labs",
            "Screen mirroring and cloud device labs", default_open=False)
        self.remote_chip = tk.Label(mirror, text="", bg=SURFACE, fg=DIM,
                                    font=(SANS, 12, "bold"), anchor="w")
        self.remote_chip.pack(fill="x")
        self.remote_help = self._help(mirror, "")
        self.remote_actions = tk.Frame(mirror, bg=SURFACE)
        self.remote_actions.pack(fill="x", pady=(8, 0))
        self._refresh_remote_ui()
        self._help(mirror,
                   "Mirroring uses scrcpy and a USB or Wi-Fi adb connection. "
                   "Hub only starts the mirror; it does not record the screen.")
        labs = tk.Frame(mirror, bg=SURFACE)
        labs.pack(fill="x", pady=(12, 0))
        tk.Label(labs, text="Test labs", bg=SURFACE, fg=TEXT,
                 font=(SANS, 11, "bold")).pack(anchor="w")
        self._help(labs,
                   "Samsung RTL means Samsung's Remote Test Lab. TestingBot "
                   "offers a wider Android fleet. Both are third-party "
                   "services with their own sign-in.")
        labrow = tk.Frame(labs, bg=SURFACE)
        labrow.pack(fill="x", pady=(6, 0))
        self._btn(labrow, "Samsung RTL ↗",
                  command=lambda: self._open_url(
                      "https://developer.samsung.com/remote-test-lab",
                      "Samsung Remote Test Lab"),
                  kind="ghost").pack(side="left")
        self._btn(labrow, "TestingBot ↗",
                  command=lambda: self._open_url("https://testingbot.com",
                                                 "TestingBot"),
                  kind="ghost").pack(side="left", padx=(8, 0))

        learn = self._accordion_card(
            body, "tools.learn", "Learn",
            "Device wiki, rooting methods and honest risk notes",
            default_open=False)
        self._learn_row(
            learn, "Device Wiki",
            "Identify your phone and find the right guide for it.",
            SITE + "/devices/plug-in/", "device wiki")
        self._learn_row(
            learn, "Rooting Methods",
            "Every method compared honestly — Magisk, KernelSU, APatch and "
            "temporary root.", SITE + "/methods/", "rooting methods")
        self._help(learn,
                   "Those names are different root systems. The page scores "
                   "risk, reversibility and device support for each one.")
        self._help(learn,
                   "These open the Unbolt site in your browser. They do not "
                   "change your phone.")

    def _learn_row(self, parent, title, desc, url, label):
        row = tk.Frame(parent, bg=SURFACE)
        row.pack(fill="x", pady=(10, 0))
        text = tk.Frame(row, bg=SURFACE)
        text.pack(side="left", fill="x", expand=True)
        tk.Label(text, text=title, bg=SURFACE, fg=TEXT,
                 font=(SANS, 13, "bold"), anchor="w").pack(fill="x")
        self._help(text, desc, pady=(2, 0))
        self._btn(row, "Open ↗",
                  command=lambda u=url, l=label: self._open_url(u, l),
                  kind="ghost").pack(side="right")

    def _tool_installed_version(self, key):
        if key == "unbolt-hub":
            return VERSION
        pkg = DPKG_NAMES.get(key)
        if pkg and os.name != "nt":
            return dpkg_version(pkg)
        return None

    def _render_tool_cards(self):
        if not hasattr(self, "tools_list"):
            return
        for w in self.tools_list.winfo_children():
            w.destroy()
        self.tool_meta = {}
        for i, spec in enumerate(TOOL_SPECS):
            cmd = spec["find"]()
            installed = cmd is not None
            tool = (self.versions or {}).get(spec["key"], {}) or {}
            latest = tool.get("version")
            have = self._tool_installed_version(spec["key"])
            update = bool(installed and latest and have and
                          self._is_newer(latest, have))
            row = tk.Frame(self.tools_list, bg=SURFACE)
            row.pack(fill="x", pady=(0 if i == 0 else 10, 0))
            left = tk.Frame(row, bg=SURFACE)
            left.pack(side="left", fill="x", expand=True)
            head = tk.Frame(left, bg=SURFACE)
            head.pack(fill="x")
            tk.Label(head, text=spec["name"], bg=SURFACE, fg=TEXT,
                     font=(SANS, 14, "bold")).pack(side="left")
            chip_wrap = tk.Frame(head, bg=SURFACE)
            chip_wrap.pack(side="right")
            self._chip(chip_wrap,
                       "Installed" if installed else "Not installed",
                       GREEN if installed else GOLD).pack()
            self._help(left, spec["desc"], pady=(4, 0))
            meta = tk.Frame(left, bg=SURFACE)
            meta.pack(fill="x", pady=(4, 0))
            if latest:
                meta_txt = "latest v" + str(latest)
                meta_fg = DIM
            elif self.manifest_state == "offline":
                meta_txt = "version list offline"
                meta_fg = GOLD
            else:
                meta_txt = "version list loading…"
                meta_fg = DIM
            if have:
                meta_txt += "  ·  installed v" + str(have)
                if update:
                    meta_txt += "  →  update available"
                    meta_fg = GOLD
            tk.Label(meta, text=meta_txt, bg=SURFACE, fg=meta_fg,
                     font=F_MONO, anchor="w").pack(side="left")
            self._help(left, spec["help"], pady=(4, 0))
            actions = tk.Frame(row, bg=SURFACE)
            actions.pack(side="right", padx=(16, 0))
            if installed:
                self._btn(actions, "Launch", kind="primary",
                          command=lambda c=cmd, n=spec["name"]:
                          self.launch(c, n)).pack()
            else:
                self._btn(
                    actions, "Get it ↗", kind="primary",
                    command=lambda: self._open_url(SITE + "/downloads/",
                                                   "downloads")).pack()
            self.tool_meta[spec["key"]] = {
                "installed": installed, "latest": latest, "have": have,
                "update": update,
            }
        self._fit_cards()

    def _refresh_remote_ui(self):
        if not hasattr(self, "remote_chip"):
            return
        ok = shutil.which("scrcpy") is not None
        self.remote_chip.configure(
            text=("● scrcpy ready" if ok else "● scrcpy not installed"),
            fg=(GREEN if ok else GOLD))
        for w in self.remote_actions.winfo_children():
            w.destroy()
        if ok:
            self._btn(self.remote_actions, "Mirror over USB",
                      command=self.remote_usb, kind="ghost").pack(side="left")
            self._btn(self.remote_actions, "Mirror over Wi-Fi",
                      command=self.remote_tcpip, kind="ghost").pack(
                side="left", padx=(8, 0))
            self.remote_help.configure(
                text="Mirror over USB needs a USB phone. Wi-Fi mirroring "
                     "needs Find my phone first.")
        else:
            self._btn(self.remote_actions, "scrcpy install guide ↗",
                      command=lambda: self._open_url(
                          "https://github.com/Genymobile/scrcpy",
                          "scrcpy install guide"),
                      kind="ghost").pack(side="left")
            self.remote_help.configure(
                text="Install it with sudo apt install scrcpy, then reopen "
                     "Hub. Mirroring is off until then.")
        self._fit_cards()

    # --------------------------------------------------------- updates ----
    def _build_updates(self, page):
        body = self._page_body(page, "updates")
        top = self._card(body, fill=SURFACE_2, primary=True)
        self._card_title(
            top, "Keep everything current",
            "Hub compares this desktop build with the published version "
            "list. No account, no telemetry.", label="Updates")
        self.update_status = tk.Label(top, text="Not checked yet.", bg=SURFACE_2,
                                      fg=DIM, font=(SANS, 13, "bold"),
                                      anchor="w", justify="left",
                                      wraplength=WRAP)
        self.update_status.pack(fill="x", pady=(10, 0))
        self.update_meta = tk.Label(top, text="", bg=SURFACE_2, fg=DIM,
                                    font=(SANS, 11), anchor="w",
                                    justify="left", wraplength=WRAP)
        self.update_meta.pack(fill="x", pady=(3, 0))
        row = tk.Frame(top, bg=SURFACE_2)
        row.pack(fill="x", pady=(12, 0))
        self.update_primary = self._btn(
            row, "Check for updates", command=self._update_primary_action,
            kind="primary")
        self.update_primary.pack(side="left")
        self._btn(row, "Open downloads ↗",
                  command=lambda: self._open_url(SITE + "/downloads/",
                                                 "downloads"),
                  kind="ghost").pack(side="left", padx=(8, 0))
        self._help(top,
                   "DEB is the Linux installer, EXE is the Windows installer. "
                   "Each download lists a SHA-256 checksum — a fingerprint "
                   "you can compare to confirm the file arrived intact.",
                   pady=(12, 0))
        self._help(top,
                   "Updates are optional. Nothing is installed until you "
                   "open the download and choose to run it.", pady=(3, 0))

        versions = self._accordion_card(
            body, "updates.versions", "Tool versions",
            "RootForge, Orbit and PolyQon versions from the manifest",
            default_open=False)
        self.updates_tool_list = tk.Frame(versions, bg=SURFACE)
        self.updates_tool_list.pack(fill="x")
        self._render_update_tool_rows()
        self._help(versions,
                   "Manifest: the version list published on "
                   "getyahrootback.com. 'Latest' is what the site offers; "
                   "'installed' is what Hub can see on this computer.")

        apps = self._accordion_card(
            body, "updates.phone_apps", "Phone apps (APK)",
            "Plug in a phone to check Hub, PolyQon and PolyQon Xposed",
            default_open=False)
        self.phone_apps_hint = tk.Label(apps, text="", bg=SURFACE, fg=DIM,
                                        font=(SANS, 12), anchor="w",
                                        justify="left", wraplength=WRAP)
        self.phone_apps_hint.pack(fill="x")
        self._help(apps,
                   "APK: the installable app file for Android. This check is "
                   "read-only; Push update is the only action that changes "
                   "the phone.")
        self._help(apps,
                   "Push update downloads the newest APK and reinstalls the "
                   "app over USB with adb, keeping app data. It changes the "
                   "app version on your phone, so Hub asks for confirmation "
                   "first.", pady=(4, 0))
        self.eco_rows = tk.Frame(apps, bg=SURFACE)
        self.eco_rows.pack(fill="x", pady=(8, 0))
        self._build_eco_rows()
        row = tk.Frame(apps, bg=SURFACE)
        row.pack(fill="x", pady=(10, 0))
        self._btn(row, "Refresh phone apps",
                  command=self._scan_ecosystem, kind="ghost").pack(side="left")
        self._btn(row, "Restore guide ↗",
                  command=lambda: self._open_url(SITE + "/downloads/",
                                                 "downloads"),
                  kind="ghost").pack(side="left", padx=(8, 0))
        self._help(apps,
                   "Xposed is the module loader PolyQon uses for deeper "
                   "theming. A module is an optional add-on. If an update "
                   "misbehaves, reinstall the previous APK from Downloads; "
                   "your data stays.")
        self._help(apps,
                   "Checksum: if you download an APK manually, compare its "
                   "SHA-256 value with the one published on the download "
                   "page before installing it.", pady=(4, 0))
        self._refresh_phone_apps_hint()
        self._refresh_updates_page()

    def _build_eco_rows(self):
        for w in self.eco_rows.winfo_children():
            w.destroy()
        self.eco_state = {}
        self.eco_slots = {}
        for spec in ECO_PKGS:
            row = tk.Frame(self.eco_rows, bg=SURFACE)
            row.pack(fill="x", pady=(4, 0))
            left = tk.Frame(row, bg=SURFACE)
            left.pack(side="left", fill="x", expand=True)
            tk.Label(left, text=spec["title"], bg=SURFACE, fg=TEXT,
                     font=(SANS, 12, "bold"), anchor="w").pack(fill="x")
            self.eco_state[spec["pkg"]] = tk.Label(
                left, text="Not checked", bg=SURFACE, fg=DIM,
                font=(SANS, 12), anchor="w")
            self.eco_state[spec["pkg"]].pack(fill="x")
            slot = tk.Frame(row, bg=SURFACE)
            slot.pack(side="right")
            self.eco_slots[spec["pkg"]] = slot

    def _refresh_phone_apps_hint(self):
        if not hasattr(self, "phone_apps_hint"):
            return
        adb = self._adb()
        if not adb:
            text = ("adb (the Android Debug Bridge) is missing, so phone app "
                    "checks are off. Install Android platform-tools, then "
                    "reopen Hub.")
            color = GOLD
        elif not self._eco_serial:
            text = ("No USB phone yet. Plug in with USB debugging on; the "
                    "check runs automatically. Wi-Fi phones show on Home.")
            color = DIM
        else:
            text = ("Read-only check of the Unbolt packages on " +
                    str(self._eco_serial) + ". Nothing is installed here.")
            color = DIM
        self.phone_apps_hint.configure(text=text, fg=color)

    def _render_update_tool_rows(self):
        if not hasattr(self, "updates_tool_list"):
            return
        for w in self.updates_tool_list.winfo_children():
            w.destroy()
        if not self.versions:
            txt = ("Version list not loaded yet." if self.manifest_state !=
                   "offline" else "Version list offline — check your connection.")
            tk.Label(self.updates_tool_list, text=txt, bg=SURFACE, fg=DIM,
                     font=(SANS, 12), anchor="w").pack(fill="x")
            return
        for spec in TOOL_SPECS:
            tool = (self.versions or {}).get(spec["key"], {}) or {}
            latest = tool.get("version") or "?"
            have = self._tool_installed_version(spec["key"])
            row = tk.Frame(self.updates_tool_list, bg=SURFACE)
            row.pack(fill="x", pady=(4, 0))
            tk.Label(row, text=spec["name"], bg=SURFACE, fg=TEXT,
                     font=(SANS, 12, "bold"), width=12, anchor="w").pack(
                side="left")
            tk.Label(row, text="latest v" + str(latest), bg=SURFACE, fg=DIM,
                     font=(MONO, 12), anchor="w").pack(side="left")
            if have:
                tk.Label(row, text="  ·  installed v" + str(have), bg=SURFACE,
                         fg=(GOLD if self._is_newer(latest, have) else GREEN),
                         font=(MONO, 12), anchor="w").pack(side="left")
        if self.manifest_state == "offline":
            self._help(self.updates_tool_list,
                       "Showing the most recent successful check. Open "
                       "Updates to try again when you're online.")

    def _refresh_updates_page(self):
        if not hasattr(self, "update_status"):
            return
        r = self.update_result or {}
        missing_updater = _updater is None
        if r.get("update"):
            self.update_status.configure(
                text="Version " + str(r.get("latest")) + " is available.",
                fg=GOLD)
            self.update_primary.configure(text="Get v" + str(r.get("latest")),
                                          state="normal")
            self.update_meta.configure(
                text="Open the download and follow the installer. Your "
                     "settings stay in place.")
        elif missing_updater:
            self.update_status.configure(
                text="Update checker unavailable.", fg=GOLD)
            self.update_primary.configure(text="Unavailable",
                                          state="disabled")
            self.update_meta.configure(
                text="updater.py is missing from this install, so Hub can't "
                     "compare versions. Reinstall from Downloads.")
        elif r.get("error"):
            self.update_status.configure(
                text="Couldn't check for updates — " + _short(r.get("error"), 90),
                fg=LAVA)
            self.update_primary.configure(text="Try again", state="normal")
            self.update_meta.configure(
                text="Nothing was changed. Check your connection, then try "
                     "again.")
        elif self.manifest_state == "offline" and self.last_checked:
            self.update_status.configure(
                text="Showing the last successful check — the version list "
                     "is offline now.", fg=GOLD)
            self.update_primary.configure(text="Try again", state="normal")
            self.update_meta.configure(
                text="Last successful check " + time.strftime("%H:%M") +
                     ". Nothing was changed.")
        elif self.manifest_state == "offline" and not self.last_checked:
            self.update_status.configure(
                text="Version list offline — check your connection.",
                fg=GOLD)
            self.update_primary.configure(text="Try again", state="normal")
            self.update_meta.configure(
                text="The desktop version check didn't reach the site. "
                     "Nothing was changed.")
        elif self.last_checked:
            self.update_status.configure(
                text="You're up to date (desktop v" + VERSION + ").", fg=GREEN)
            self.update_primary.configure(text="Check again", state="normal")
            self.update_meta.configure(
                text="Last checked " + time.strftime("%H:%M") +
                     ". The phone app is versioned separately.")
        else:
            self.update_status.configure(text="Not checked yet.", fg=DIM)
            self.update_primary.configure(text="Check for updates",
                                          state="normal")
            self.update_meta.configure(
                text="Checks the published version list once. You can run "
                     "it again any time.")
        self._render_update_tool_rows()
        self._refresh_phone_apps_hint()
        self._fit_cards()

    def _update_primary_action(self):
        r = self.update_result or {}
        if r.get("update"):
            self._open_url(r.get("url") or (SITE + "/downloads/"),
                           "the update download")
            return
        self._manual_update_check()

    def _manual_update_check(self):
        if _updater is None:
            self._set_status("Update checker unavailable — updater.py is "
                             "missing from this install.", "warn")
            return
        self._set_status("Checking the version list…", "info")
        if hasattr(self, "update_status"):
            self.update_status.configure(text="Checking…", fg=DIM)
        self._check_for_updates(manual=True)

    def _refresh_phone_apps_summary(self):
        if not hasattr(self, "eco_state"):
            return
        adb = self._adb()
        if not adb:
            summary = "adb missing — USB checks are off"
        elif not self._eco_serial:
            summary = "Plug in a phone to check"
        else:
            updates = 0
            installed = 0
            for spec in ECO_PKGS:
                rec = (self.eco_last or {}).get(spec["pkg"], {}) or {}
                inst = rec.get("installed")
                tool = (self.versions or {}).get(spec["tool"], {}) or {}
                latest = tool.get("apkVersion")
                if inst and inst != "?":
                    installed += 1
                    if latest and self._is_newer(latest, inst):
                        updates += 1
            if updates:
                summary = "%d update%s ready for the phone" % (
                    updates, "" if updates == 1 else "s")
            elif installed:
                summary = "Checked — phone apps are up to date"
            else:
                summary = "No Unbolt apps found on this phone"
        self._set_accordion_summary("updates.phone_apps",
                                    "APK · " + summary)

    # -------------------------------------------------------- advanced ----
    def _build_advanced(self, page):
        body = self._page_body(page, "advanced")
        intro = self._card(body, fill=SURFACE_2, primary=True)
        self._card_title(
            intro, "When something isn't working",
            "Everything here is optional. Device checks are read-only; the "
            "only phone-changing action is Push update in Updates. Ctrl+K "
            "searches every action.",
            label="Advanced")
        row = tk.Frame(intro, bg=SURFACE_2)
        row.pack(fill="x", pady=(12, 0))
        self._btn(row, "Refresh device data",
                  command=self._refresh_device_data,
                  kind="primary").pack(side="left")

        appearance = self._card(body)
        self._section_label(appearance, "Appearance")
        tk.Label(appearance, text="Theme, motion and display", bg=SURFACE,
                 fg=TEXT, font=(SANS, 14, "bold"), anchor="w").pack(
            fill="x", pady=(2, 0))
        self._help(
            appearance,
            "Light, Dark and System are equal themes. System follows this "
            "computer now; changing it never changes your phone.",
            pady=(5, 0))
        # Four-option family motion control (was an On/Off toggle).
        mrow = tk.Frame(appearance, bg=SURFACE)
        mrow.pack(fill="x", pady=(12, 0))
        tk.Label(mrow, text="Motion", bg=SURFACE, fg=DIM,
                 font=(SANS, 12, "bold")).pack(side="left", padx=(0, 12))
        self._motion_btns = {}
        for prof in MOTION_PROFILES:
            b = self._btn(mrow, prof.capitalize(), kind="ghost", padx=16,
                          command=lambda p=prof: self._set_motion_profile(p))
            b.pack(side="left", padx=(0, 8))
            self._motion_btns[prof] = b
        srow = tk.Frame(appearance, bg=SURFACE)
        srow.pack(fill="x", pady=(12, 0))
        self._btn(srow, "Reset layout",
                  command=self._reset_accordion_layout,
                  kind="ghost").pack(side="left")
        self._help(
            appearance,
            "Motion: Auto follows this computer's speed, Full plays every "
            "animation, Balanced keeps the short ones, Reduced is static. "
            "Reduced is also forced by the desktop's animation setting or "
            "UNBOLT_REDUCED_MOTION=1.",
            pady=(8, 0))

        look = self._accordion_card(
            body, "advanced.appearance", "Theme and display scale",
            "Switch theme or UI scale for this desktop", default_open=False)
        self._help(look,
                   "Themes apply to the whole shell, not just the cards. "
                   "Display scale keeps the layout scrollable at 960x640.",
                   pady=(4, 0))
        trow = tk.Frame(look, bg=SURFACE)
        trow.pack(fill="x", pady=(10, 0))
        tk.Label(trow, text="Theme", bg=SURFACE, fg=DIM,
                 font=(SANS, 12, "bold")).pack(side="left", padx=(0, 10))
        for mode, label in (("system", "System"), ("light", "Light"),
                            ("dark", "Dark")):
            b = self._btn(trow, label, kind="ghost", padx=18,
                          command=lambda m=mode: self._set_theme_mode(m))
            b.pack(side="left", padx=(0, 8))
            self._theme_btns[mode] = b
        drow = tk.Frame(look, bg=SURFACE)
        drow.pack(fill="x", pady=(10, 0))
        tk.Label(drow, text="Scale", bg=SURFACE, fg=DIM,
                 font=(SANS, 12, "bold")).pack(side="left", padx=(0, 16))
        for mode, label in (("system", "System"), ("100", "100%"),
                            ("125", "125%")):
            b = self._btn(drow, label, kind="ghost", padx=14,
                          command=lambda m=mode: self._set_ui_scale(m))
            b.pack(side="left", padx=(0, 8))
            self._scale_btns[mode] = b
        self._help(look,
                   "Text follows the family 44 px targets at every scale. "
                   "Every setting applies to this desktop only.",
                   pady=(10, 0))
        self._refresh_appearance_ui()

        dev = self._accordion_card(
            body, "advanced.device", "Device scan (adb)",
            "Read-only package check over USB", default_open=True)
        self.adb_chip = tk.Label(dev, text="", bg=SURFACE, fg=DIM,
                                 font=(SANS, 12, "bold"), anchor="w")
        self.adb_chip.pack(fill="x")
        self._help(dev,
                   "adb is the Android Debug Bridge — the USB link to your "
                   "phone. Hub uses it read-only here: it asks what is "
                   "installed and never writes.")
        self.adb_path = tk.Label(dev, text="", bg=SURFACE, fg=DIM,
                                 font=(MONO, 11), anchor="w", justify="left",
                                 wraplength=WRAP)
        self.adb_path.pack(fill="x", pady=(4, 0))
        self.diag_serial = tk.Label(dev, text="", bg=SURFACE, fg=DIM,
                                    font=(MONO, 12), anchor="w")
        self.diag_serial.pack(fill="x", pady=(4, 0))
        self._help(dev,
                   "The serial is the phone's hardware ID. Hub only shows it "
                   "here and in diagnostics you choose to copy.")
        self.diag_rows = tk.Frame(dev, bg=SURFACE)
        self.diag_rows.pack(fill="x", pady=(6, 0))
        self._build_diag_rows()
        row = tk.Frame(dev, bg=SURFACE)
        row.pack(fill="x", pady=(8, 0))
        self._btn(row, "Re-scan packages",
                  command=self._scan_ecosystem, kind="ghost").pack(side="left")
        self._help(dev,
                   "Firmware, app data and settings are never touched by "
                   "this scan. Push update lives in Updates and always asks.")

        vit = self._accordion_card(
            body, "advanced.vitals", "Device vitals",
            "Battery, memory and uptime — read-only", default_open=False)
        self.dash_hint = tk.Label(vit, text="", bg=SURFACE, fg=DIM,
                                  font=(SANS, 12), anchor="w",
                                  justify="left", wraplength=WRAP)
        self.dash_hint.pack(fill="x")
        tiles = tk.Frame(vit, bg=SURFACE)
        tiles.pack(fill="x", pady=(8, 0))
        tiles.grid_columnconfigure((0, 1, 2), weight=1)
        for i, (key, caption) in enumerate([
                ("battery", "battery"),
                ("ram", "ram used / total"),
                ("uptime", "uptime since boot")]):
            t = tk.Frame(tiles, bg=SURFACE)
            t.grid(row=0, column=i, sticky="nsew",
                   padx=(0 if i == 0 else 8, 0))
            v = tk.Label(t, text="—", bg=SURFACE, fg=TEXT,
                         font=(MONO, 13, "bold"), anchor="w")
            v.pack(fill="x")
            tk.Label(t, text=caption, bg=SURFACE, fg=DIM,
                     font=(SANS, 11), anchor="w").pack(fill="x", pady=(2, 0))
            self.dash_vals[key] = v
        row = tk.Frame(vit, bg=SURFACE)
        row.pack(fill="x", pady=(10, 0))
        self._btn(row, "Refresh vitals", command=self._scan_dashboard,
                  kind="ghost").pack(side="left")

        net = self._accordion_card(
            body, "advanced.network", "Network and pairing",
            "Local network, ports and phone discovery", default_open=False)
        self.advanced_listener = tk.Label(net, text="", bg=SURFACE, fg=DIM,
                                          font=(SANS, 12), anchor="w",
                                          justify="left", wraplength=WRAP)
        self.advanced_listener.pack(fill="x")
        self._help(net,
                   "LAN broadcast listens on UDP 45813 for the Hub phone app. "
                   "Find phones scans this Wi-Fi on TCP 45815. Both stay on "
                   "your local network.")
        ports = tk.Frame(net, bg=SURFACE)
        ports.pack(fill="x", pady=(8, 0))
        for label, value in [("broadcast", "UDP 45813"),
                             ("discovery", "TCP 45815")]:
            row = tk.Frame(ports, bg=SURFACE)
            row.pack(fill="x", pady=1)
            tk.Label(row, text=label, bg=SURFACE, fg=DIM,
                     font=(SANS, 12), width=12, anchor="w").pack(side="left")
            tk.Label(row, text=value, bg=SURFACE, fg=TEXT,
                     font=(MONO, 12), anchor="w").pack(side="left")
        self._help(net,
                   "Ports are numbered doors on your local network. Hub only "
                   "uses these for the phone app; nothing is exposed to the "
                   "internet.", pady=(6, 0))
        row = tk.Frame(net, bg=SURFACE)
        row.pack(fill="x", pady=(10, 0))
        self._btn(row, "Find phones", command=self._scan_lan,
                  kind="ghost").pack(side="left")
        self._btn(row, "New PIN", command=self._new_pin,
                  kind="ghost").pack(side="left", padx=(8, 0))
        self._btn(row, "Pairing on Home", command=lambda: self._show_page("home"),
                  kind="ghost").pack(side="left", padx=(8, 0))

        trouble = self._accordion_card(
            body, "advanced.troubleshoot", "Troubleshooting and logs",
            "No phone, no mirror, copy diagnostics", default_open=False)
        self._help(trouble,
                   "No USB phone? Install Android platform-tools (the adb "
                   "package), turn on USB debugging, then reconnect the "
                   "cable. USB debugging is Android's Developer options "
                   "switch that lets Hub read the phone over a cable. No "
                   "Wi-Fi phone? Keep both devices on the same network and "
                   "open the Hub app.")
        self._help(trouble,
                   "No mirror buttons? Install scrcpy with sudo apt install "
                   "scrcpy, then reopen Hub. Hub itself does not record or "
                   "send your screen anywhere.")
        row = tk.Frame(trouble, bg=SURFACE)
        row.pack(fill="x", pady=(10, 0))
        self._btn(row, "Copy diagnostics", command=self._copy_diagnostics,
                  kind="ghost").pack(side="left")
        self.undo_copy_btn = self._btn(row, "Undo last copy",
                                       command=self._undo_copy,
                                       kind="ghost")
        self.undo_copy_btn.pack(side="left", padx=(8, 0))
        self.undo_copy_btn.configure(state="disabled")
        self._help(trouble,
                   "Diagnostics include versions, paths and the last status "
                   "lines. They include the device model and serial, so "
                   "review before sharing.")
        tk.Label(trouble, text="Recent status", bg=SURFACE, fg=DIM,
                 font=(SANS, 11, "bold"), anchor="w").pack(
            fill="x", pady=(10, 0))
        self.log_box = tk.Text(trouble, height=5, bg=BG, fg=DIM, bd=0,
                               relief="flat", highlightthickness=2,
                               highlightbackground=BORDER,
                               highlightcolor=BORDER_HOT, font=(MONO, 11),
                               wrap="word", padx=8, pady=6,
                               insertbackground=TEXT)
        self.log_box.pack(fill="x", pady=(8, 0))
        self.log_box.configure(state="disabled")

        prefs = self._accordion_card(
            body, "advanced.tutorial", "Tutorial and preferences",
            "Replay the tour, reset it, reset the layout",
            default_open=False)
        row = tk.Frame(prefs, bg=SURFACE)
        row.pack(fill="x", pady=(0, 0))
        self._btn(row, "Replay 3-step tour",
                  command=lambda: self._show_tutorial(force=True),
                  kind="ghost").pack(side="left")
        self._btn(row, "Reset tutorial", command=self._reset_tutorial,
                  kind="ghost").pack(side="left", padx=(8, 0))
        self._btn(row, "Reset layout", command=self._reset_accordion_layout,
                  kind="ghost").pack(side="left", padx=(8, 0))
        self._help(prefs,
                   "Reset tutorial makes the 3-step welcome open again now. "
                   "Reset layout returns the accordions to their default "
                   "open/closed state. Nothing else is reset.")
        self._help(prefs,
                   "Theme, motion and display scale live in Appearance above. "
                   "Every setting applies to this desktop only.")

        gloss = self._accordion_card(
            body, "advanced.glossary", "Glossary",
            "adb, APK, DEB, manifest, checksum and the rest", default_open=False)
        for term, definition in GLOSSARY:
            row = tk.Frame(gloss, bg=SURFACE)
            row.pack(fill="x", pady=(6, 0))
            tk.Label(row, text=term, bg=SURFACE, fg=CYAN,
                     font=(MONO, 12, "bold"), width=14, anchor="nw").pack(
                side="left")
            tk.Label(row, text=definition, bg=SURFACE, fg=DIM,
                     font=(SANS, 12), justify="left", anchor="w",
                     wraplength=360).pack(side="left", fill="x", expand=True)

    def _build_diag_rows(self):
        for w in self.diag_rows.winfo_children():
            w.destroy()
        self.diag_state = {}
        for spec in ECO_PKGS:
            row = tk.Frame(self.diag_rows, bg=SURFACE)
            row.pack(fill="x", pady=2)
            tk.Label(row, text=spec["title"], bg=SURFACE, fg=DIM,
                     font=(SANS, 12), width=18, anchor="w").pack(side="left")
            lbl = tk.Label(row, text="—", bg=SURFACE, fg=DIM,
                           font=(MONO, 12), anchor="w")
            lbl.pack(side="left")
            self.diag_state[spec["pkg"]] = lbl

    def _refresh_advanced_hints(self):
        if not hasattr(self, "adb_chip"):
            return
        adb = self._adb()
        self.adb_chip.configure(
            text=("● adb ready" if adb else "● adb missing"),
            fg=(GREEN if adb else GOLD))
        if adb:
            self.adb_path.configure(text=adb)
        else:
            self.adb_path.configure(
                text="Install Android platform-tools (the adb package) to "
                     "turn on USB checks.")
        self.diag_serial.configure(
            text=("USB serial: " + str(self._eco_serial)) if self._eco_serial
            else "USB serial: no phone attached")
        if hasattr(self, "dash_hint"):
            if not adb:
                self.dash_hint.configure(text="adb (the Android Debug Bridge) is "
                                              "missing, so vitals are unavailable.", fg=GOLD)
            elif not self._eco_serial:
                self.dash_hint.configure(text="Plug in a USB phone to read "
                                              "battery, memory and uptime.",
                                         fg=DIM)
            else:
                self.dash_hint.configure(text="Read-only vitals from " +
                                              str(self._eco_serial) + ".",
                                         fg=DIM)
        self._refresh_listener_ui()
        self._refresh_phone_apps_hint()
        self._refresh_phone_apps_summary()
        self._refresh_motion_ui()
        if self.manifest_state == "ok":
            self._set_accordion_summary(
                "advanced.device", "Read-only package check · version list ok")
        elif self.manifest_state == "offline":
            self._set_accordion_summary(
                "advanced.device", "Read-only package check · version list offline")
        else:
            self._set_accordion_summary(
                "advanced.device", "Read-only package check over USB")
        self._fit_cards()

    def _refresh_listener_ui(self):
        if self.listener_error:
            text = ("● Local phone listener offline — " +
                    _short(self.listener_error, 90))
            color = LAVA
        elif self.listener_ok:
            text = "● Listening for the phone app on your Wi-Fi (UDP 45813)"
            color = GREEN
        else:
            text = "● Starting the local phone listener…"
            color = DIM
        if self.phone_ip:
            text += "  ·  last phone " + str(self.phone_ip)
        for name in ("home_listener", "advanced_listener"):
            lbl = getattr(self, name, None)
            if lbl is not None:
                try:
                    lbl.configure(text=text, fg=color)
                except Exception:
                    pass

    def _refresh_motion_ui(self):
        btns = getattr(self, "_motion_btns", {})
        if not btns:
            return
        for prof, b in btns.items():
            try:
                self._style_choice(b, prof == self._motion_pref)
            except Exception:
                continue

    def _set_motion_profile(self, profile):
        """Apply one of the four family motion profiles and remember it."""
        profile = str(profile or "auto").strip().lower()
        if profile not in MOTION_PROFILES:
            return
        self._motion_pref = profile
        self.prefs["motion_profile"] = profile
        # Legacy mirror so older builds / call sites keep reading a boolean.
        self.prefs["reduce_motion"] = profile == "reduced"
        self._profile = _motion_profile(profile)
        self._reduce_motion = self._profile == "reduced"
        save_prefs(self.prefs)
        self._refresh_motion_ui()
        self._sync_motion_effects()
        if self._profile == "reduced":
            self._set_status(
                "Motion: Reduced — page fades, sheen and dock slides are "
                "static.", "ok")
        else:
            self._set_status(
                "Motion: " + profile.capitalize() + " (" +
                self._profile.capitalize() + " on this computer).", "ok")

    def _toggle_motion(self):
        """Legacy On/Off entry point: flips between Reduced and Auto."""
        self._set_motion_profile(
            "auto" if self._motion_pref == "reduced" else "reduced")

    def _style_choice(self, b, active):
        accent = self._accent_of(b)
        if isinstance(b, PillButton):
            b.set_variant("primary" if active else "ghost")
            b.set_accent(accent)
            return
        if active:
            b.configure(bg=accent, fg=INK,
                        activebackground=_mix(accent, INK, 0.14),
                        activeforeground=INK, highlightbackground=accent)
        else:
            b.configure(bg=SURFACE_2, fg=TEXT,
                        activebackground=SURFACE_3, activeforeground=TEXT,
                        highlightbackground=BORDER)
        try:
            b.configure(relief="flat")
        except Exception:
            pass

    def _refresh_appearance_ui(self):
        for mode, b in getattr(self, "_theme_btns", {}).items():
            self._style_choice(b, mode == self.theme_mode)
        for mode, b in getattr(self, "_scale_btns", {}).items():
            self._style_choice(
                b, mode == str(self.prefs.get("ui_scale", "system")))
        self._refresh_motion_ui()
        scale_label = {"system": "system", "100": "100%",
                       "125": "125%"}.get(
                           str(self.prefs.get("ui_scale", "system")), "system")
        self._set_accordion_summary(
            "advanced.appearance",
            "Theme " + str(self.theme_mode).capitalize() +
            " · scale " + scale_label)

    def _set_theme_mode(self, mode):
        if mode not in ("system", "light", "dark"):
            return
        self.theme_mode = mode
        self.prefs["theme"] = mode
        save_prefs(self.prefs)
        new = resolve_theme(mode)
        if new != self._theme:
            self._theme = new
            _install_tokens(new)
            self._rebuild_ui()
        else:
            self._refresh_appearance_ui()
        label = {"system": "System", "light": "Light", "dark": "Dark"}[mode]
        self._set_status(
            "Theme: " + label + " (" + self._theme.capitalize() + "). "
            "The whole shell updates, not just the cards.", "ok")

    def _set_ui_scale(self, mode):
        if str(mode) not in ("system", "100", "125"):
            return
        self.prefs["ui_scale"] = str(mode)
        save_prefs(self.prefs)
        self._apply_ui_scale()
        self._rebuild_ui()
        label = {"system": "System", "100": "100%", "125": "125%"}[str(mode)]
        self._set_status("Display scale: " + label + ". Layout stays "
                         "scrollable at 960x640.", "ok")

    def _rebuild_ui(self):
        """Recreate the shell for a new palette/scale without losing state."""
        page = self.page or "home"
        status_text = self.status.get()
        for job in list(getattr(self, "_anim_jobs", ())):
            try:
                self.after_cancel(job)
            except Exception:
                pass
        self._anim_jobs.clear()
        self._page_anim_job = None
        self._page_sheen_job = None
        self._dock_pill_job = None
        self._hero_light_job = None
        self._breathe_job = None
        self._breathe_phase = 0
        try:
            self.attributes("-alpha", 1.0)
        except Exception:
            pass
        for child in list(self.winfo_children()):
            if isinstance(child, tk.Toplevel):
                continue
            try:
                child.destroy()
            except Exception:
                pass
        self.configure(bg=BG)
        self._cards = []
        self._alive_buttons = []
        self._pill_buttons = []
        self._icon_buttons = []
        self._accordions = {}
        self._theme_btns = {}
        self._scale_btns = {}
        self._dock_cells = []
        self._dock_hover = None
        self._dock_press = None
        self._dock_pill_x = None
        self._dock_pill_job = None
        self._aurora_key = None
        self._aurora_pil = None
        self._aurora_photo = None
        self._scroll_photo = None
        self._scroll_bg_item = None
        self._scroll_bg_key = None
        self._shell_size = (0, 0)
        self.log_box = None
        self.undo_copy_btn = None
        self.banner = None
        self.page = None
        self._build()
        self.update_idletasks()
        self._layout_shell()
        self._fit_cards()
        self._show_page(page, animate=False)
        self._refresh_pin_ui()
        self._draw_qr(self.qr_label)
        self._render_tool_cards()
        self._refresh_phone_ui()
        if self._eco_serial and self.eco_last:
            self._on_eco({"serial": self._eco_serial,
                          "data": self.eco_last})
        else:
            self._render_eco_offline()
        if self._eco_serial and self.dash_last:
            self._on_dash({"serial": self._eco_serial,
                           "data": self.dash_last})
        else:
            self._render_dash_offline()
        self._refresh_remote_ui()
        self._refresh_updates_page()
        self._refresh_advanced_hints()
        self._refresh_listener_ui()
        self._refresh_appearance_ui()
        self._render_banner()
        self._set_status(status_text, "dim")
        self._sync_breathe()

    def _refresh_device_data(self):
        adb = self._adb()
        if not adb:
            self._set_status("adb (the Android Debug Bridge) not found — USB "
                             "checks are off. Install Android platform-tools, "
                             "then reopen Hub.", "warn")
        else:
            self._set_status("Refreshing read-only device data…", "info")
        self._scan_ecosystem()
        self._scan_dashboard()
        self._check_versions()
        self._refresh_advanced_hints()

    # ------------------------------------------------------------ about ----
    def _build_about(self, page):
        body = self._page_body(page, "about")
        hero = self._card(body, fill=SURFACE_2, primary=True)
        self._section_label(hero, "More")
        tk.Label(hero, text="Everything else", bg=SURFACE_2, fg=TEXT,
                 font=(SANS, 22, "bold"), anchor="w").pack(fill="x",
                                                           pady=(2, 0))
        tk.Label(hero, text="Recent activity, settings and the guided tour.",
                 bg=SURFACE_2, fg=DIM, font=(SANS, 12), anchor="w").pack(
            fill="x")
        self._help(hero,
                   "Everything stays on this phone unless you tap a download "
                   "or share link. The desktop control panel covers the whole "
                   "Unbolt family: RootForge, Orbit, PolyQon and Hub.",
                   pady=(8, 0))
        row = tk.Frame(hero, bg=SURFACE_2)
        row.pack(fill="x", pady=(12, 0))
        self._btn(row, "Open website ↗",
                  command=lambda: self._open_url(SITE, "the Unbolt website"),
                  kind="primary").pack(side="left")
        self._btn(row, "Support Unbolt",
                  command=lambda: self._open_url(SITE + "/donate/",
                                                 "the support page"),
                  kind="ghost").pack(side="left", padx=(8, 0))
        self._btn(row, "Replay tutorial",
                  command=lambda: self._show_tutorial(force=True),
                  kind="ghost").pack(side="left", padx=(8, 0))

        links = self._card(body)
        self._card_title(links, "Downloads and guides",
                         "Everything opens in your browser.")
        self._learn_row(links, "Downloads",
                        "Desktop installers, phone APKs and checksums.",
                        SITE + "/downloads/", "downloads")
        self._learn_row(links, "Device Wiki",
                        "Find your model and the right guide.",
                        SITE + "/devices/plug-in/", "device wiki")
        self._learn_row(links, "Rooting Methods",
                        "Risks and steps for each method, compared honestly.",
                        SITE + "/methods/", "rooting methods")
        self._learn_row(links, "GPL-3.0 license",
                        "Unbolt Hub is free software. Read the full license.",
                        "https://www.gnu.org/licenses/gpl-3.0.html",
                        "the GPL-3.0 license")

        build = self._card(body)
        self._card_title(build, "This build")
        for label, value in [
                ("Desktop version", VERSION),
                ("Phone app", "versioned separately"),
                ("License", "GPL-3.0-or-later"),
                ("Built with", "Python and Tkinter"),
                ("Network", "phone data on LAN; updates online")]:
            row = tk.Frame(build, bg=SURFACE)
            row.pack(fill="x", pady=2)
            tk.Label(row, text=label, bg=SURFACE, fg=DIM, font=(SANS, 12),
                     width=17, anchor="w").pack(side="left")
            tk.Label(row, text=value, bg=SURFACE, fg=TEXT, font=(MONO, 12),
                     anchor="w").pack(side="left")
        self._help(build,
                   "The desktop app and the Android app update separately. "
                   "Use Updates to check both. No telemetry means Hub never "
                   "sends usage data or an account identifier anywhere.",
                   pady=(8, 0))

    # -------------------------------------------------------- feedback ----
    def _set_status_dot(self, color):
        self._status_dot_color = color
        self._draw_status_strip()

    def _draw_status_strip(self):
        cv = getattr(self, "_bg_canvas", None)
        if cv is None:
            return
        try:
            w, h = cv.winfo_width(), cv.winfo_height()
            if w < 160 or h < 160:
                return
            cv.delete("status")
            y = h - 108
            x1, x2 = 18, w - 18
            strip_fill = (_light_page_bg() if self._theme == "light"
                          else SURFACE_2)
            # Family pill: radius is exactly half the strip height, plus the
            # same 1 px line border as the top bar and the dock.
            strip_h = 26
            self._rr(cv, x1, y, x2, y + strip_h, strip_h / 2.0,
                     fill=strip_fill,
                     outline=_mix(strip_fill, BORDER, 0.8), width=1,
                     tags="status")
            cv.create_line(x1 + 18, y + 1, x2 - 18, y + 1,
                           fill=_mix(strip_fill, TEXT, 0.05), width=1,
                           tags="status")
            self._redraw_status_dot()
            right = "Phone data on LAN · no telemetry"
            cv.create_text(x2 - 13, y + 13, text=right, anchor="e",
                           fill=MUTED, font=F_STATUS, tags="status")
            font_small = getattr(self, "_font_status_small", None)
            if font_small is None:
                font_small = tkfont.Font(font=F_STATUS)
                self._font_status_small = font_small
            rw = font_small.measure(right) + 24
            text = self.status.get()
            limit = max(40, x2 - x1 - 48 - rw)
            font = getattr(self, "_font_status", None)
            if font is None:
                font = tkfont.Font(font=F_STATUS)
                self._font_status = font
            while text and font.measure(text) > limit:
                text = text[:-1]
            if text != self.status.get():
                text = text[:-1] + "…" if len(text) > 1 else text
            cv.create_text(x1 + 26, y + 13, text=text, anchor="w",
                           fill=DIM, font=F_STATUS, tags="status")
        except Exception:
            pass

    def _redraw_status_dot(self):
        """Breathing status dot: 700 ms idle cycle, faster while busy."""
        cv = getattr(self, "_bg_canvas", None)
        if cv is None:
            return
        try:
            w, h = cv.winfo_width(), cv.winfo_height()
            if w < 160 or h < 160:
                return
            cv.delete("status_dot")
            y = h - 108
            x1 = 18
            color = getattr(self, "_status_dot_color", self._status_color)
            strip_fill = (_light_page_bg() if self._theme == "light"
                          else SURFACE_2)
            if self._profile == "reduced":
                cv.create_oval(x1 + 11, y + 10, x1 + 17, y + 16,
                               fill=color, outline="",
                               tags=("status", "status_dot"))
                return
            import math
            phase = float(getattr(self, "_breathe_phase", 0))
            cycle = 350.0 if self._work_active() else 700.0
            t = (phase % cycle) / cycle
            pulse = 0.5 + 0.5 * math.sin(2 * math.pi * t - math.pi / 2)
            glow_r = 3.0 + 3.0 * pulse
            alpha = 0.10 + 0.16 * pulse
            cv.create_oval(x1 + 11 - glow_r, y + 10 - glow_r,
                           x1 + 17 + glow_r, y + 16 + glow_r,
                           fill=_mix(strip_fill, color, alpha), outline="",
                           tags=("status", "status_dot"))
            cv.create_oval(x1 + 11, y + 10, x1 + 17, y + 16,
                           fill=color, outline="",
                           tags=("status", "status_dot"))
        except Exception:
            pass

    def _sync_breathe(self):
        self._cancel_anim(getattr(self, "_breathe_job", None))
        self._breathe_job = None
        self._breathe_phase = 0
        self._redraw_status_dot()
        if self._profile == "reduced":
            return
        self._breathe_job = self._later(50, self._breathe_tick)

    def _breathe_tick(self):
        if self._profile == "reduced":
            self._breathe_job = None
            self._redraw_status_dot()
            return
        try:
            if not self.winfo_exists():
                self._breathe_job = None
                return
        except tk.TclError:
            self._breathe_job = None
            return
        self._breathe_phase += 50
        self._redraw_status_dot()
        self._breathe_job = self._later(50, self._breathe_tick)

    def _work_active(self):
        return bool(self._work)

    def _work_begin(self, token):
        self._work[token] = self._work.get(token, 0) + 1
        self._sync_work_anim()

    def _work_end(self, token):
        n = self._work.get(token, 0) - 1
        if n > 0:
            self._work[token] = n
        else:
            self._work.pop(token, None)
        self._sync_work_anim()

    def _sync_work_anim(self):
        """Animate the status dot only while work is in flight."""
        active = self._work_active()
        if not active:
            self._cancel_anim(self._work_job)
            self._work_job = None
            self._set_status_dot(self._status_color)
            return
        for cv, _inner in list(self._cards):
            try:
                self._cancel_anim(getattr(cv, "_sheen_job", None))
                cv._sheen_job = None
                cv.delete("sheen")
            except Exception:
                continue
        if self._profile == "reduced":
            self._cancel_anim(self._work_job)
            self._work_job = None
            self._set_status_dot(_mix(self._status_color, CYAN, 0.55))
            return
        if self._work_job is None:
            self._work_phase = 0
            self._tick_work()

    def _tick_work(self):
        if not self._work_active() or self._profile == "reduced":
            self._work_job = None
            self._sync_work_anim()
            return
        self._work_phase = (self._work_phase + 1) % 40
        blend = (0.20, 0.45, 0.75, 0.95, 0.75, 0.45)[
            self._work_phase % 6]
        self._set_status_dot(_mix(self._status_color, CYAN, blend))
        self._work_job = self._later(90, self._tick_work)

    def _sync_motion_effects(self):
        """Apply a profile change without rebuilding any screen."""
        alive_buttons = []
        for b in list(getattr(self, "_alive_buttons", [])):
            try:
                if not b.winfo_exists():
                    continue
                alive_buttons.append(b)
                b.configure(bg=getattr(b, "_base_bg", BG_ALT),
                            relief="flat",
                            highlightbackground=getattr(
                                b, "_base_border", BORDER))
            except Exception:
                continue
        self._alive_buttons = alive_buttons
        alive_pills = []
        for b in list(getattr(self, "_pill_buttons", [])):
            try:
                if not b.winfo_exists():
                    continue
                alive_pills.append(b)
                b._reduced = self._profile == "reduced"
                b._hover = False
                b._press = False
                b._redraw()
            except Exception:
                continue
        self._pill_buttons = alive_pills
        for cv, _inner in list(self._cards):
            try:
                self._cancel_anim(getattr(cv, "_sheen_job", None))
                self._cancel_anim(getattr(cv, "_spring_job", None))
                cv._sheen_job = None
                cv._spring_job = None
                cv.delete("sheen")
                cv._lift = (-1.0 if (getattr(cv, "_hover", False) and
                                     self._profile != "reduced") else 0.0)
                cv._press = False
                if getattr(cv, "_alive", False):
                    self._draw_card(cv)
            except Exception:
                continue
        self._cancel_anim(self._page_anim_job)
        self._cancel_anim(self._page_sheen_job)
        self._page_anim_job = None
        self._page_sheen_job = None
        self._set_page_width(1.0)
        try:
            self.attributes("-alpha", 1.0)
        except Exception:
            pass
        for cv, _inner in list(self._cards):
            try:
                if cv.winfo_exists():
                    cv._entry = 1.0
                    self._draw_card(cv)
            except Exception:
                continue
        self._sync_hero_light()
        self._sync_breathe()
        if self._dock_pill_x is not None:
            self._dock_pill_x = self._dock_target()
            self._dock_pill_to = self._dock_pill_x
        self._cancel_anim(self._dock_pill_job)
        self._dock_pill_job = None
        self._draw_dock()
        self._sync_work_anim()

    def _set_status(self, text, kind="info", log=True):
        full = " ".join(str(text).split())
        bar = full if len(full) <= 96 else full[:95] + "…"
        try:
            self.status.set(bar)
        except Exception:
            pass
        colors = {"ok": GREEN, "warn": GOLD, "bad": LAVA,
                  "info": CYAN, "dim": DIM}
        self._status_color = colors.get(kind, CYAN)
        self._status_dot_color = self._status_color
        try:
            self._set_status_dot(self._status_color)
        except Exception:
            pass
        if log:
            self._status_history.append(
                time.strftime("%H:%M") + "  " + _short(full, 300))
            self._status_history = self._status_history[-60:]
            if self.log_box is not None:
                try:
                    self.log_box.configure(state="normal")
                    self.log_box.delete("1.0", "end")
                    self.log_box.insert("end", "\n".join(
                        self._status_history[-12:]))
                    self.log_box.see("end")
                    self.log_box.configure(state="disabled")
                except Exception:
                    pass

    def _open_url(self, url, label="link"):
        try:
            opened = webbrowser.open(url)
            if opened is False:
                self._set_status("Couldn't open " + label + " — no browser "
                                 "was found. The address is " + url, "bad")
                return
            self._set_status("Opened " + label + " in your browser.", "info")
        except Exception as e:
            self._set_status("Couldn't open " + label + " — " +
                             _short(e, 80), "bad")

    def _start_busy(self, text):
        self._busy_text = text
        self._busy_phase = 0
        if self._busy_job:
            try:
                self.after_cancel(self._busy_job)
            except Exception:
                pass
            self._busy_job = None
        self._tick_busy()

    def _tick_busy(self):
        if not self._busy_text:
            return
        suffix = "…" if self._profile == "reduced" else "." * (self._busy_phase % 4)
        self._set_status(self._busy_text + suffix, "info", log=False)
        self._busy_phase += 1
        try:
            self._busy_job = self.after(450, self._tick_busy)
        except Exception:
            self._busy_job = None

    def _stop_busy(self):
        self._busy_text = None
        if self._busy_job:
            try:
                self.after_cancel(self._busy_job)
            except Exception:
                pass
        self._busy_job = None

    # ------------------------------------------------------- tutorial ----
    def _maybe_show_tutorial(self):
        if not self.prefs.get("tutorial_seen"):
            self._show_tutorial(force=False)

    def _mark_tutorial_seen(self):
        self.prefs["tutorial_seen"] = True
        self.prefs["onboarded"] = True
        save_prefs(self.prefs)

    def _show_tutorial(self, force=False):
        if not force and self.prefs.get("tutorial_seen"):
            return
        win = tk.Toplevel(self)
        win.title("Welcome to Unbolt Hub")
        win.configure(bg=BG_ALT)
        win.resizable(False, False)
        win.transient(self)
        win.protocol("WM_DELETE_WINDOW",
                     lambda: (self._mark_tutorial_seen(), win.destroy()))

        wrap = tk.Frame(win, bg=BG_ALT)
        wrap.pack(fill="both", expand=True, padx=24, pady=22)
        tk.Label(wrap, text="Welcome to Unbolt Hub", bg=BG_ALT, fg=TEXT,
                 font=(SANS, 18, "bold"), anchor="w").pack(fill="x")
        tk.Label(wrap, text="Three steps. You can replay this any time with ?.",
                 bg=BG_ALT, fg=DIM, font=(SANS, 12), anchor="w").pack(
            fill="x", pady=(2, 14))
        dots = tk.Frame(wrap, bg=BG_ALT)
        dots.pack(fill="x")
        dot_labels = []
        for i in range(3):
            d = tk.Label(dots, text="●", bg=BG_ALT, fg=MUTED,
                         font=(SANS, 12))
            d.pack(side="left", padx=(0, 6))
            dot_labels.append(d)
        step_title = tk.Label(wrap, text="", bg=BG_ALT, fg=TEXT,
                              font=(SANS, 14, "bold"), anchor="w",
                              justify="left", wraplength=430)
        step_title.pack(fill="x", pady=(12, 0))
        step_body = tk.Label(wrap, text="", bg=BG_ALT, fg=DIM,
                             font=(SANS, 12), anchor="w", justify="left",
                             wraplength=430)
        step_body.pack(fill="x", pady=(6, 0))
        progress = tk.Label(wrap, text="", bg=BG_ALT, fg=DIM,
                            font=(SANS, 11), anchor="w")
        progress.pack(fill="x", pady=(12, 0))
        row = tk.Frame(wrap, bg=BG_ALT)
        row.pack(fill="x", pady=(16, 0))
        back = self._btn(row, "Back", command=lambda: go(-1), kind="ghost")
        back.pack(side="left")
        skip = self._btn(row, "Skip", command=lambda: close(seen=True),
                         kind="ghost")
        skip.pack(side="left", padx=(8, 0))
        nxt = self._btn(row, "Next", command=lambda: go(1), kind="primary")
        nxt.pack(side="right")
        state = {"step": 0}

        def render():
            i = state["step"]
            title, text = TUTORIAL_STEPS[i]
            step_title.configure(text=title)
            step_body.configure(text=text)
            progress.configure(text="Step %d of 3" % (i + 1))
            for j, d in enumerate(dot_labels):
                d.configure(fg=(BLUE if j == i else (SURFACE_3 if j < i else MUTED)))
            back.configure(state=("normal" if i else "disabled"))
            nxt.configure(text=("Got it" if i == 2 else "Next"))

        def go(delta):
            state["step"] = max(0, min(2, state["step"] + delta))
            render()

        def close(seen=True):
            if seen:
                self._mark_tutorial_seen()
                self._set_status("Tutorial marked as seen. Press ? to replay.",
                                 "ok")
            try:
                win.grab_release()
            except Exception:
                pass
            win.destroy()

        nxt.configure(command=lambda: (close(seen=True) if state["step"] == 2
                                       else go(1)))
        win.bind("<Escape>", lambda e: close(seen=True))
        win.bind("<Right>", lambda e: go(1))
        win.bind("<Left>", lambda e: go(-1))
        render()
        win.update_idletasks()
        try:
            x = self.winfo_rootx() + (self.winfo_width() - win.winfo_width()) // 2
            y = self.winfo_rooty() + (self.winfo_height() - win.winfo_height()) // 3
            win.geometry("+%d+%d" % (max(0, x), max(0, y)))
            win.grab_set()
            nxt.focus_set()
        except Exception:
            pass
        return win

    def _reset_tutorial(self):
        ok = self._confirm(
            "Reset the tutorial?",
            "The 3-step welcome will open again now. You can also replay it "
            "any time with ? in the header. Nothing else is reset.",
            confirm_text="Reset tutorial", danger=False)
        if not ok:
            self._set_status("Tutorial reset cancelled — nothing changed.",
                             "dim")
            return
        self.prefs["tutorial_seen"] = False
        self.prefs["onboarded"] = False
        save_prefs(self.prefs)
        self._set_status("Tutorial reset — showing step 1 of 3.", "ok")
        self._show_tutorial(force=True)

    # --------------------------------------------------------- dialogs ----
    def _confirm(self, title, body, confirm_text="Continue", danger=False,
                 help_text=None):
        win = tk.Toplevel(self)
        win.title(title)
        win.configure(bg=BG_ALT)
        win.resizable(False, False)
        win.transient(self)
        result = {"ok": False}
        wrap = tk.Frame(win, bg=BG_ALT)
        wrap.pack(fill="both", expand=True, padx=22, pady=20)
        tk.Label(wrap, text=title, bg=BG_ALT, fg=(LAVA if danger else TEXT),
                 font=(SANS, 15, "bold"), anchor="w", justify="left",
                 wraplength=430).pack(fill="x")
        tk.Label(wrap, text=body, bg=BG_ALT, fg=DIM, font=(SANS, 12),
                 anchor="w", justify="left", wraplength=430).pack(
            fill="x", pady=(10, 0))
        if help_text:
            self._help(wrap, help_text, pady=(8, 0))
        row = tk.Frame(wrap, bg=BG_ALT)
        row.pack(fill="x", pady=(18, 0))

        def done(ok):
            result["ok"] = ok
            try:
                win.grab_release()
            except Exception:
                pass
            win.destroy()

        cancel = self._btn(row, "Cancel", command=lambda: done(False),
                           kind="ghost")
        cancel.pack(side="left")
        go = self._btn(row, confirm_text, command=lambda: done(True),
                       kind=("danger" if danger else "primary"))
        go.pack(side="right")
        win.bind("<Escape>", lambda e: done(False))
        win.protocol("WM_DELETE_WINDOW", lambda: done(False))
        win.update_idletasks()
        try:
            x = self.winfo_rootx() + (self.winfo_width() - win.winfo_width()) // 2
            y = self.winfo_rooty() + (self.winfo_height() - win.winfo_height()) // 3
            win.geometry("+%d+%d" % (max(0, x), max(0, y)))
            win.grab_set()
            (cancel if danger else go).focus_set()
            self.wait_window(win)
        except Exception:
            pass
        return result["ok"]

    def _open_palette(self):
        if self._palette is not None:
            try:
                if self._palette.winfo_exists():
                    self._palette.lift()
                    return
            except Exception:
                pass
        win = tk.Toplevel(self)
        win.title("Search actions")
        win.configure(bg=BG_ALT)
        win.transient(self)
        self._palette = win
        wrap = tk.Frame(win, bg=BG_ALT)
        wrap.pack(fill="both", expand=True, padx=20, pady=18)
        tk.Label(wrap, text="Search actions", bg=BG_ALT, fg=TEXT,
                 font=(SANS, 16, "bold"), anchor="w").pack(fill="x")
        tk.Label(wrap, text="Type to filter · ↑↓ move · Enter opens · Esc "
                            "closes.",
                 bg=BG_ALT, fg=DIM, font=(SANS, 12), anchor="w").pack(
            fill="x", pady=(2, 10))
        entry = tk.Entry(wrap, bg=SURFACE_2, fg=TEXT, insertbackground=TEXT,
                         relief="flat", bd=0, highlightthickness=2,
                         highlightbackground=BORDER,
                         highlightcolor=BORDER_HOT, font=(SANS, 12))
        entry.pack(fill="x", ipady=11)
        results = tk.Frame(wrap, bg=BG_ALT)
        results.pack(fill="both", expand=True, pady=(10, 0))
        actions = [
            ("Home", "phone status and pairing", lambda: self._show_page("home")),
            ("Tools", "launch RootForge, Orbit or PolyQon",
             lambda: self._show_page("tools")),
            ("Updates", "desktop and phone app versions",
             lambda: self._show_page("updates")),
            ("Advanced", "device checks, network and glossary",
             lambda: self._show_page("advanced")),
            ("About", "links, license and build info",
             lambda: self._show_page("about")),
            ("Find my phone", "scan the local Wi-Fi", self._scan_lan),
            ("Check for updates", "compare with the manifest",
             self._manual_update_check),
            ("Replay tutorial", "open the 3-step welcome",
             lambda: self._show_tutorial(force=True)),
            ("Reset tutorial", "show the welcome again now",
             self._reset_tutorial),
            ("Copy diagnostics", "versions, paths and recent status",
             self._copy_diagnostics),
            ("Open downloads", "desktop installers and phone APKs",
             lambda: self._open_url(SITE + "/downloads/", "downloads")),
            ("Open glossary", "adb, APK, DEB, manifest and more",
             self._open_glossary),
        ]
        first = {"button": None}
        sel = {"index": 0}
        shown_btns = []

        def choose(fn):
            self._palette = None
            win.destroy()
            fn()

        def apply_highlight():
            for i, b in enumerate(shown_btns):
                try:
                    b.set_variant("primary" if i == sel["index"] else "ghost")
                except Exception:
                    pass
            sel_btn = shown_btns[sel["index"]] if shown_btns else None
            first["button"] = sel_btn

        def render(*_):
            for w in results.winfo_children():
                w.destroy()
            self._prune_alive_buttons()
            shown_btns.clear()
            q = entry.get().strip().lower()
            shown = [a for a in actions if q in (a[0] + " " + a[1]).lower()]
            sel["index"] = 0
            first["button"] = None
            if not shown:
                tk.Label(results, text="No matching action. Try 'updates' or "
                                        "'phone'.", bg=BG_ALT, fg=DIM,
                         font=(SANS, 12), anchor="w").pack(fill="x", pady=8)
                return
            for label, hint, fn in shown[:8]:
                b = self._btn(
                    results, label + "  ·  " + hint,
                    command=lambda f=fn: choose(f),
                    kind="ghost", font=(SANS, 12), wraplength=500,
                    anchor="w")
                b.pack(fill="x", pady=(0, 6))
                shown_btns.append(b)
            apply_highlight()

        def move(delta, _event=None):
            if not shown_btns:
                return "break"
            sel["index"] = (sel["index"] + delta) % len(shown_btns)
            apply_highlight()
            return "break"

        def invoke_first(event=None):
            if first["button"] is not None:
                first["button"].invoke()
            return "break"

        def close(event=None):
            self._palette = None
            win.destroy()

        entry.bind("<KeyRelease>", render)
        entry.bind("<Return>", invoke_first)
        entry.bind("<Down>", lambda e: move(1))
        entry.bind("<Up>", lambda e: move(-1))
        win.bind("<Escape>", close)
        win.bind("<Down>", lambda e: move(1))
        win.bind("<Up>", lambda e: move(-1))
        win.bind("<Return>", invoke_first)
        win.protocol("WM_DELETE_WINDOW", close)
        render()
        win.update_idletasks()
        win.geometry("560x%d" % max(420, min(
            620, win.winfo_reqheight() + 20)))
        try:
            x = self.winfo_rootx() + (self.winfo_width() - 560) // 2
            y = self.winfo_rooty() + 80
            win.geometry("+%d+%d" % (max(0, x), max(0, y)))
            win.grab_set()
            entry.focus_set()
        except Exception:
            pass

    def _open_glossary(self):
        self._show_page("advanced")
        self._open_accordion("advanced.glossary")
        self.after(60, lambda: self._scroll.yview_moveto(1.0))

    def _copy_diagnostics(self):
        try:
            self._clipboard_prev = self.clipboard_get()
            self._clipboard_has_prev = True
        except Exception:
            self._clipboard_prev = None
            self._clipboard_has_prev = False
        lines = [
            "Unbolt Hub desktop v" + VERSION,
            "Platform: " + sys.platform + " · Python " + sys.version.split()[0],
            "Tk: " + str(self.tk.call("info", "patchlevel")),
            "Phone: " + (str({k: self.phone.get(k) for k in
                              ("brand", "model", "android", "root", "soc",
                               "kernel") if k in self.phone})
                         if self.phone else "none"),
            "USB serial: " + str(self._eco_serial or "none"),
            "adb: " + str(self._adb() or "missing"),
            "Listener: " + ("offline: " + str(self.listener_error)
                            if self.listener_error else "listening"),
            "Manifest: " + str(self.manifest_state),
            "Page: " + str(self.page),
            "",
            "Recent status:",
        ] + self._status_history[-12:]
        text = "\n".join(lines)
        try:
            self.clipboard_clear()
            self.clipboard_append(text)
            if self.undo_copy_btn is not None:
                self.undo_copy_btn.configure(state="normal")
            self._set_status("Diagnostics copied — review before sharing; "
                             "they include device model and serial.", "ok")
        except Exception as e:
            self._set_status("Couldn't copy diagnostics — " + _short(e, 70),
                             "bad")

    def _undo_copy(self):
        try:
            self.clipboard_clear()
            if self._clipboard_has_prev and self._clipboard_prev is not None:
                self.clipboard_append(self._clipboard_prev)
                self._set_status("Clipboard restored to what it held before.",
                                 "ok")
            else:
                self._set_status("Clipboard cleared — it was empty before the "
                                 "copy.", "ok")
            if self.undo_copy_btn is not None:
                self.undo_copy_btn.configure(state="disabled")
        except Exception as e:
            self._set_status("Couldn't restore the clipboard — " +
                             _short(e, 70), "bad")

    # ---------------------------------------------------------- device ----
    def _adb(self):
        """adb binary: PATH first, then the SDK fallback path."""
        adb = find_cmd("adb")
        if adb:
            return adb
        return ADB_FALLBACK if os.path.exists(ADB_FALLBACK) else None

    def _watch_usb(self):
        """Worker: poll `adb devices` for USB attach/detach (read-only)."""
        def work():
            last = None
            while not self._stop.is_set():
                try:
                    s = self._usb_serial()
                except Exception:
                    s = None
                if s != last:
                    last = s
                    self._q.put(("device", s))
                self._stop.wait(3.0)
        threading.Thread(target=work, daemon=True).start()

    def _on_device(self, serial):
        """Main-thread: refresh device rows when USB attaches/detaches."""
        changed = serial != self._eco_serial
        self._eco_serial = serial
        if serial:
            if changed:
                self._set_status("USB phone connected — scanning read-only "
                                 "info.", "info")
            self._scan_ecosystem()
            self._scan_dashboard()
        else:
            if changed and serial is None:
                self._set_status("USB phone disconnected — LAN discovery is "
                                 "still on.", "dim")
            self.eco_last = {}
            self.dash_last = {}
            self._render_eco_offline()
            self._render_dash_offline()
        self._refresh_advanced_hints()
        self._refresh_phone_apps_hint()
        self._refresh_phone_apps_summary()
        self._refresh_phone_ui()
        self.update_idletasks()
        self._fit_cards()

    def _render_eco_offline(self):
        why = "adb" if not self._adb() else "device"
        text = "adb missing" if why == "adb" else "No USB phone"
        for spec in ECO_PKGS:
            st = self.eco_state.get(spec["pkg"])
            slot = self.eco_slots.get(spec["pkg"])
            if st:
                st.configure(text=text, fg=(GOLD if why == "adb" else DIM))
            if slot:
                for w in slot.winfo_children():
                    w.destroy()
            d = self.diag_state.get(spec["pkg"])
            if d:
                d.configure(text="—", fg=DIM)
        self._refresh_phone_apps_summary()

    def _render_dash_offline(self):
        for key in ("battery", "ram", "uptime"):
            lbl = self.dash_vals.get(key)
            if lbl:
                lbl.configure(text="—")
        for key in ("storage", "memory", "battery"):
            self._set_home_resource(key, 0.0, "—", DIM)
        if hasattr(self, "device_summary"):
            try:
                self.device_summary.configure(
                    text="Plug in a phone to read storage, memory and "
                         "battery.")
            except tk.TclError:
                pass
        self._refresh_home_hero()

    def _scan_ecosystem(self):
        """Worker: one shared read-only fetch of all three packages."""
        self._work_begin("eco")
        adb = self._adb()
        if not adb:
            self._q.put(("eco", {"serial": None, "data": {}, "why": "adb"}))
            return
        def work():
            serial = self._usb_serial()
            if not serial:
                self._q.put(("eco", {"serial": None, "data": {},
                                     "why": "device"}))
                return
            data = adb_ecosystem_scan(adb, serial)
            self._q.put(("eco", {"serial": serial, "data": data}))
        threading.Thread(target=work, daemon=True).start()

    def _on_eco(self, payload):
        self._work_end("eco")
        data = payload.get("data") or {}
        why = payload.get("why")
        new_serial = payload.get("serial")
        if new_serial and not self._eco_serial:
            self._eco_serial = new_serial
            self._refresh_phone_ui()
        if not payload.get("serial"):
            self.eco_last = {}
            self._render_eco_offline()
            if why == "adb":
                self._set_status("adb (the Android Debug Bridge) not found — "
                                 "phone app checks are off. Install Android "
                                 "platform-tools, then reopen Hub.", "warn")
            elif why == "device":
                self._set_status("No USB phone attached — plug in with USB "
                                 "debugging on, then refresh.", "warn")
            self._refresh_phone_apps_hint()
            self._refresh_phone_apps_summary()
            self._fit_cards()
            return
        self.eco_last = data
        for spec in ECO_PKGS:
            st = self.eco_state.get(spec["pkg"])
            slot = self.eco_slots.get(spec["pkg"])
            d = self.diag_state.get(spec["pkg"])
            if st is None or slot is None:
                continue
            rec = data.get(spec["pkg"], {}) or {}
            inst = rec.get("installed")
            tool = (self.versions or {}).get(spec["tool"], {}) or {}
            latest = tool.get("apkVersion")
            for w in slot.winfo_children():
                w.destroy()
            if inst is None:
                st.configure(text="Not installed", fg=DIM)
                if d:
                    d.configure(text="not installed", fg=DIM)
            elif inst == "?":
                st.configure(text="Installed, version unknown", fg=GOLD)
                if d:
                    d.configure(text="installed · version n/a", fg=GOLD)
            elif latest and self._is_newer(latest, inst):
                st.configure(text="v" + str(inst) + " → v" + str(latest) +
                                  " available", fg=LAVA)
                if d:
                    d.configure(text="v" + str(inst) + " → v" + str(latest),
                                fg=LAVA)
                btn = self._btn(slot, "Push update", kind="danger",
                                command=lambda p=spec["pkg"]:
                                self._push_update(p))
                btn.pack()
            else:
                st.configure(text="v" + str(inst) + " · installed ✓", fg=GREEN)
                if d:
                    d.configure(text="v" + str(inst), fg=GREEN)
        self._refresh_phone_apps_hint()
        self._refresh_phone_apps_summary()
        self._fit_cards()

    @staticmethod
    def _is_newer(latest, current):
        """Canonical compare via the updater module, local fallback."""
        if _updater is not None:
            try:
                return _updater.is_newer(latest, current)
            except Exception:
                pass
        def key(v):
            return [int(x) for x in re.findall(r"\d+",
                                               (v or "").split("-")[0])][:4]
        a, b = key(latest), key(current)
        n = max(len(a), len(b))
        a += [0] * (n - len(a))
        b += [0] * (n - len(b))
        for x, y in zip(a, b):
            if x != y:
                return x > y
        return False

    def _push_update(self, pkg):
        """Update an installed package after an explicit confirmation."""
        spec = next((s for s in ECO_PKGS if s["pkg"] == pkg), None)
        serial = self._eco_serial
        if not spec or not serial:
            self._set_status("Push update: no USB phone attached. Plug in "
                             "with USB debugging on and try again.", "warn")
            return
        if pkg in self._push_busy:
            self._set_status("Already updating " + spec["title"] +
                             " — wait for the current install to finish.",
                             "info")
            return
        adb = self._adb()
        if not adb:
            self._set_status("Push update needs adb (the Android Debug "
                             "Bridge). Install Android platform-tools, then "
                             "reopen Hub.", "warn")
            return
        tool = (self.versions or {}).get(spec["tool"], {}) or {}
        rel = str(tool.get(spec["apk_field"]) or "")
        latest = tool.get("apkVersion") or "?"
        if not rel:
            self._set_status("Push update: no APK URL in the version list for "
                             + spec["title"] + ". Check Updates later.", "warn")
            return
        if rel.startswith("/"):
            url = SITE + rel
        elif rel.startswith("https://"):
            url = rel
        else:
            self._set_status("Push update blocked — manifest URL not allowed.", "bad")
            return
        try:
            url = _validate_download_url(url)
        except Exception as e:
            self._set_status("Push update blocked — " + _short(e, 120), "bad")
            return
        sha_key = spec.get("apk_field", "apk") + "Sha256"
        expected_sha = str(tool.get(sha_key) or "").strip().lower()
        rec = (self.eco_last or {}).get(pkg, {}) or {}
        current = rec.get("installed")
        if not current or current == "?":
            current_label = "the installed version"
        else:
            current_label = "v" + str(current)
        ok = self._confirm(
            "Push update to your phone?",
            "%s will change from %s to v%s on %s.\n\n"
            "This downloads the APK (the Android app file), verifies its "
            "SHA-256 against the published manifest, and installs it over "
            "USB with adb. It changes the phone; your app data is kept."
            % (spec["title"], current_label, latest, serial),
            confirm_text="Push update", danger=True,
            help_text="Make sure the phone is unlocked and backed up. If the "
                      "update misbehaves, reinstall the previous APK from "
                      "Downloads — your data stays. Nothing runs until you "
                      "confirm here. The download is rejected if its SHA-256 "
                      "hash is missing or does not match the manifest.")
        if not ok:
            self._set_status("Push update cancelled — nothing changed on your "
                             "phone.", "dim")
            return
        if not str(expected_sha).strip():
            self._set_status(
                "Push update blocked — no SHA-256 hash in the version list "
                "for " + spec["title"] + ". Refusing to install an "
                "unverified APK.", "bad")
            return
        self._push_busy.add(pkg)
        self._work_begin("push:" + str(pkg))
        self._set_status("Downloading and verifying %s v%s…" %
                         (spec["title"], latest), "info")

        def work():
            try:
                apk = download_apk(url, expected_sha256=expected_sha)
            except Exception as e:
                self._q.put(("push", {"pkg": pkg, "ok": False,
                                      "msg": "download failed — " +
                                             _short(e, 80)}))
                return
            try:
                r = subprocess.run(build_install_cmd(adb, serial, apk),
                                   capture_output=True, text=True, timeout=600)
                good = r.returncode == 0
                tail = (r.stdout or r.stderr or "").strip().replace("\n", " ")
                self._q.put(("push", {"pkg": pkg, "ok": good,
                                      "msg": tail[-160:]}))
            except Exception as e:
                self._q.put(("push", {"pkg": pkg, "ok": False,
                                      "msg": "install failed — " +
                                             _short(e, 80)}))
            finally:
                try:
                    apk.unlink()
                except Exception:
                    pass
        threading.Thread(target=work, daemon=True).start()

    def _on_push(self, payload):
        pkg = payload.get("pkg")
        self._work_end("push:" + str(pkg))
        self._push_busy.discard(pkg)
        spec = next((s for s in ECO_PKGS if s["pkg"] == pkg), None)
        title = spec["title"] if spec else pkg
        if payload.get("ok"):
            self._set_status(
                title + " updated on the phone. If it misbehaves, reinstall "
                "the previous APK from Downloads — your data stays.", "ok")
            self._scan_ecosystem()
        else:
            self._set_status(
                title + " push failed — " + _short(payload.get("msg", ""), 90) +
                ". Check the phone screen for an installer prompt, then try "
                "again.", "bad")

    def _scan_dashboard(self):
        """Worker: read-only device vitals, marshalled via the mailbox."""
        self._work_begin("dash")
        adb = self._adb()
        if not adb:
            self._q.put(("dash", {"serial": None, "data": {}, "why": "adb"}))
            return
        def work():
            serial = self._usb_serial()
            if not serial:
                self._q.put(("dash", {"serial": None, "data": {},
                                      "why": "device"}))
                return
            data = adb_dashboard_scan(adb, serial)
            self._q.put(("dash", {"serial": serial, "data": data}))
        threading.Thread(target=work, daemon=True).start()

    def _on_dash(self, payload):
        self._work_end("dash")
        data = payload.get("data") or {}
        if not payload.get("serial"):
            self.dash_last = {}
            self._render_dash_offline()
            why = payload.get("why")
            if why == "adb":
                self._set_status("adb (the Android Debug Bridge) not found — "
                                 "device vitals are off. Install Android "
                                 "platform-tools, then reopen Hub.", "warn")
            elif why == "device":
                self._set_status("No USB phone attached — vitals need a "
                                 "plugged-in phone with USB debugging on.",
                                 "warn")
            self._refresh_advanced_hints()
            return
        if not data:
            self._set_status("Couldn't read device vitals — check the USB "
                             "cable and unlock the phone, then refresh.",
                             "warn")
        self.dash_last = data
        vals = self.dash_vals
        if "level" in data:
            status = {1: "unknown", 2: "charging", 3: "discharging",
                      4: "not charging", 5: "full"}.get(
                          data.get("status", 1), "?")
            vals["battery"].configure(text="%d%% · %s" %
                                           (data["level"], status))
        if "memtotal" in data and "memavailable" in data:
            vals["ram"].configure(text=fmt_ram(data["memtotal"],
                                               data["memavailable"]))
        if "uptime" in data:
            vals["uptime"].configure(text=fmt_uptime(data["uptime"]))
        # APK Device card: three resource rows with progress bars.
        if "storage_total" in data and "storage_used" in data:
            total = max(1.0, float(data["storage_total"]))
            used = max(0.0, float(data["storage_used"]))
            free_gb = max(0.0, total - used) / 1048576.0
            self._set_home_resource(
                "storage", used / total,
                "%.1f GB free" % free_gb, GREEN if used / total < 0.85 else GOLD)
        if "memtotal" in data and "memavailable" in data:
            total = max(1.0, float(data["memtotal"]))
            used = max(0.0, total - float(data["memavailable"]))
            self._set_home_resource(
                "memory", used / total,
                "%.1f of %.1f GB used" % (used / 1048576.0,
                                          total / 1048576.0),
                self._accent)
        if "level" in data:
            level = max(0, min(100, int(data.get("level", 0))))
            status = {1: "unknown", 2: "charging", 3: "discharging",
                      4: "not charging", 5: "full"}.get(
                          data.get("status", 1), "?")
            self._set_home_resource(
                "battery", level / 100.0, "%d%% · %s" % (level, status),
                GREEN if level >= 30 else GOLD)
        if hasattr(self, "device_summary"):
            try:
                self.device_summary.configure(
                    text="Read on-device over USB. Nothing is uploaded.")
            except tk.TclError:
                pass
        self._refresh_home_hero()

    # --------------------------------------------------------- network ----
    def _poll_queue(self):
        """Deliver worker-thread results on the Tk main thread.

        Exactly one message per tick. Draining the whole queue here used to run
        every render in a single pass — measured at ~900 ms on first scan, which
        froze the splash. One message per tick keeps the loop responsive and
        costs nothing when the queue is empty.
        """
        handled = 0
        try:
            kind, arg = self._q.get_nowait()
        except queue.Empty:
            kind = arg = None
        if kind is not None:
            handled = 1
            try:
                if kind == "phone":
                    self._on_phone(arg[0], arg[1])
                elif kind == "versions":
                    self._on_versions(arg)
                elif kind == "versions_error":
                    self._on_versions_error(arg)
                elif kind == "update":
                    self._on_update(arg[0], arg[1])
                elif kind == "scan":
                    self._on_scan(arg)
                elif kind == "status":
                    self._set_status(arg, "info")
                elif kind == "device":
                    self._on_device(arg)
                elif kind == "eco":
                    self._on_eco(arg)
                elif kind == "dash":
                    self._on_dash(arg)
                elif kind == "push":
                    self._on_push(arg)
                elif kind == "listener":
                    self._on_listener(arg)
            except Exception as e:
                self._set_status("Something went wrong while updating the "
                                 "window — " + _short(e, 80), "bad")
        try:
            # more waiting? come straight back so nothing feels delayed, but the
            # event loop still gets a turn between renders.
            self._poll_job = self.after(1 if handled else 200, self._poll_queue)
        except Exception:
            self._poll_job = None

    def _scrcpy(self):
        return shutil.which("scrcpy")

    def _usb_serial(self):
        """Serial of the USB-attached device via adb (read-only)."""
        adb = self._adb()
        if not adb:
            return None
        try:
            r = subprocess.run([adb, "devices"], capture_output=True,
                               text=True, timeout=10)
            for line in r.stdout.splitlines()[1:]:
                parts = line.split()
                if len(parts) >= 2 and parts[1] == "device" and ":" not in parts[0]:
                    return parts[0]
        except Exception:
            return None
        return None

    def remote_usb(self):
        scrcpy = self._scrcpy()
        if not scrcpy:
            self._set_status("scrcpy isn't installed, so screen mirroring is "
                             "off. Install it with sudo apt install scrcpy.",
                             "warn")
            return
        serial = self._usb_serial()
        if not serial:
            self._set_status("No USB phone found. Plug in with USB debugging "
                             "on, or use Mirror over Wi-Fi.", "warn")
            return
        self._launch_remote([scrcpy, "-s", serial])

    def remote_tcpip(self):
        scrcpy = self._scrcpy()
        if not scrcpy:
            self._set_status("scrcpy isn't installed, so Wi-Fi mirroring is "
                             "off. Install it with sudo apt install scrcpy.",
                             "warn")
            return
        ip = self.phone_ip
        if not ip:
            self._set_status("Wi-Fi mirroring needs a phone on your network. "
                             "Tap Find my phone first.", "warn")
            return
        serial = self._usb_serial()
        cmd = [scrcpy, "--tcpip=" + ip + ":5555"]
        if serial:
            cmd += ["-s", serial]
        self._launch_remote(cmd)

    def _launch_remote(self, cmd):
        try:
            subprocess.Popen(cmd, stdin=subprocess.DEVNULL,
                             stdout=subprocess.DEVNULL,
                             stderr=subprocess.DEVNULL)
            self._set_status("Mirror opened in a separate window. Close that "
                             "window to stop mirroring.", "ok")
        except Exception as e:
            self._set_status("Couldn't start the mirror — " + _short(e, 80) +
                             ". Check that scrcpy and adb are installed.", "bad")

    def _scan_lan(self):
        if self._scanning:
            self._set_status("Already looking for phones on this Wi-Fi…",
                             "info")
            return
        self._scanning = True
        self._work_begin("lan")
        self._start_busy("Looking for phones on your Wi-Fi")
        if hasattr(self, "pair_meta"):
            self.pair_meta.configure(text="Scanning this Wi-Fi for the Hub "
                                          "app…")
        def probe():
            local = None
            try:
                s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                s.connect(("10.255.255.255", 1))
                local = s.getsockname()[0]
                s.close()
            except Exception:
                pass
            if not local:
                self._q.put(("scan", {
                    "text": "No network found — connect to the same Wi-Fi as "
                            "your phone and try again.",
                    "ok": False, "network": False}))
                return
            net = str(ipaddress.ip_network(local + "/24", strict=False))
            found = 0
            for ip in ipaddress.ip_network(net).hosts():
                try:
                    c = socket.create_connection((str(ip), TCP_PORT),
                                                 timeout=0.12)
                    data = c.recv(4096).decode("utf-8", "replace")
                    c.close()
                    try:
                        m = json.loads(data)
                        if m.get("app") == "unbolt-hub":
                            found += 1
                            self._q.put(("phone", (m, str(ip))))
                    except Exception:
                        pass
                except Exception:
                    pass
            self._q.put(("scan", {
                "text": ("Found %d phone%s on this Wi-Fi." %
                         (found, "" if found == 1 else "s")) if found else
                        ("No phones answered on this Wi-Fi. Open the Hub app "
                         "on your phone and try again."),
                "ok": bool(found), "network": True}))
        threading.Thread(target=probe, daemon=True).start()

    def _on_scan(self, payload):
        self._scanning = False
        self._work_end("lan")
        self._stop_busy()
        if isinstance(payload, dict):
            text = payload.get("text", "")
            ok = payload.get("ok", False)
            network = payload.get("network", True)
            if not network:
                self.network_ok = False
            elif ok:
                self.network_ok = True
            self._set_status(text, "ok" if ok else "warn")
            if hasattr(self, "pair_meta"):
                self.pair_meta.configure(text=text)
        else:
            self._set_status(str(payload), "info")
        self._refresh_header_state()

    def _start_listener(self):
        def listen():
            s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            try:
                s.bind(("0.0.0.0", BROADCAST_PORT))
            except Exception as e:
                self._q.put(("listener", {"ok": False,
                                          "error": _short(e, 120)}))
                return
            self._q.put(("listener", {"ok": True}))
            s.settimeout(2)
            while not self._stop.is_set():
                try:
                    data, addr = s.recvfrom(4096)
                    msg = json.loads(data.decode("utf-8", "replace"))
                    if msg.get("app") == "unbolt-hub":
                        self._q.put(("phone", (msg, addr[0])))
                except socket.timeout:
                    continue
                except Exception:
                    continue
        threading.Thread(target=listen, daemon=True).start()

    def _on_listener(self, payload):
        self.listener_ok = bool(payload.get("ok"))
        self.listener_error = payload.get("error")
        if not self.listener_ok:
            self._set_status(
                "Local phone listener unavailable — another app may be using "
                "Hub's port (UDP 45813). Close it or restart Hub. " +
                _short(self.listener_error or "", 60), "warn")
        self._refresh_listener_ui()
        self._refresh_header_state()

    def _on_phone(self, m, ip=None):
        self.phone = m
        if ip:
            self.phone_ip = ip
        paired = bool(self.pair_pin) and str(m.get("pin", "")) == self.pair_pin
        key = (str(m.get("brand")), str(m.get("model")),
               str(m.get("android")), str(m.get("root")),
               str(m.get("soc")), str(m.get("kernel")), str(ip), paired)
        self.network_ok = True
        if key == self._last_phone_key:
            return
        self._last_phone_key = key
        brand = str(m.get("brand", "?")).capitalize()
        model = m.get("model", "?")
        self._set_status("Found %s %s on the LAN — read-only info "
                         "received." % (brand, model), "ok")
        self._refresh_phone_ui()
        self._refresh_listener_ui()
        self._refresh_header_state()
        if hasattr(self, "pair_meta"):
            self.pair_meta.configure(
                text="Phone seen on your network. If the app asks for a PIN, "
                     "use the code above.")

    # --------------------------------------------------------- versions ----
    def _check_versions(self):
        self._work_begin("versions")

        def fetch():
            try:
                req = urllib.request.Request(
                    SITE + "/assets/versions.json",
                    headers={"User-Agent": "unbolt-hub/" + VERSION})
                with urllib.request.urlopen(req, timeout=10) as r:
                    data = json.loads(r.read().decode("utf-8"))
                self._q.put(("versions", data))
            except Exception as e:
                self._q.put(("versions_error", _short(e, 140)))
        threading.Thread(target=fetch, daemon=True).start()

    def _on_versions(self, data):
        self._work_end("versions")
        self.versions = data.get("tools", {})
        self.manifest_state = "ok"
        self.manifest_error = None
        self.last_checked = time.time()
        self._render_tool_cards()
        self._refresh_updates_page()
        self._refresh_advanced_hints()
        if self._eco_serial:
            self._scan_ecosystem()
        r = self._decide_update(self.versions)
        if r:
            self._on_update(r, manual=False)

    def _on_versions_error(self, error):
        self._work_end("versions")
        self.manifest_state = "offline"
        self.manifest_error = error
        self._render_update_tool_rows()
        self._refresh_updates_page()
        self._refresh_advanced_hints()
        self._set_status("Version list unavailable — check your connection "
                         "and try again. " + _short(error, 80), "warn")

    # ---------------------------------------------------------- updates ----
    def _decide_update(self, tools):
        if _updater is None:
            return None
        t = (tools or {}).get("unbolt-hub", {}) or {}
        latest = t.get("version")
        if not latest:
            return None
        try:
            if not _updater.is_newer(latest, VERSION):
                return None
        except Exception:
            return None
        url = t.get("exe") if sys.platform.startswith("win") else t.get("deb")
        if url and url.startswith("/"):
            url = SITE + url
        return {"update": True, "latest": latest, "notes": t.get("notes", ""),
                "url": url, "error": None}

    def _check_for_updates(self, manual=False):
        if _updater is None:
            if manual:
                self._set_status("Update checker unavailable — updater.py is "
                                 "missing from this install.", "warn")
            return
        self._work_begin("update")

        def fetch():
            try:
                r = _updater.check("unbolt-hub", VERSION)
            except Exception as e:
                r = {"update": False, "latest": None, "notes": "",
                     "url": None, "error": _short(e, 200)}
            self._q.put(("update", (r, manual)))
            try:
                self._q.put(("versions", _updater.fetch_manifest(timeout=8)))
            except Exception:
                pass
        threading.Thread(target=fetch, daemon=True).start()

    def _on_update(self, result, manual):
        self._work_end("update")
        result = result or {}
        self.update_result = result
        if result.get("update"):
            self._show_update_banner(result.get("latest"), result.get("url"))
            if manual:
                self._set_status(
                    "Version " + str(result.get("latest")) + " is available. "
                    "Open Downloads to get it — nothing installs automatically.",
                    "warn")
        else:
            self._clear_update_banner()
            if manual:
                if result.get("error"):
                    self._set_status("Couldn't check for updates — " +
                                     _short(result.get("error"), 90), "bad")
                else:
                    self._set_status("You're up to date (desktop v" + VERSION +
                                     "). The phone app is checked separately.",
                                     "ok")
        self._refresh_updates_page()

    def _show_update_banner(self, latest, url):
        self._banner_latest = latest
        self._banner_url = url
        self._render_banner()

    def _clear_update_banner(self):
        self._banner_latest = None
        self._banner_url = None
        self._render_banner()

    def _render_banner(self):
        for w in self.banner_host.winfo_children():
            w.destroy()
        self.banner = None
        # The Updates screen already has the same message and primary action.
        if not self._banner_latest or self.page == "updates":
            self.banner_host.pack_forget()
            return
        if not self.banner_host.winfo_ismapped():
            page = self.pages.get(self.page)
            if page is not None:
                self.banner_host.pack(fill="x", before=page)
            else:
                self.banner_host.pack(fill="x")
        wrap = tk.Frame(self.banner_host, bg=self._page_bg())
        wrap.pack(fill="x", padx=0, pady=(10, 0))
        banner_fill = _mix(SURFACE_2, GOLD, 0.055)
        card, _inner, inner = self._card_shell(
            wrap, fill=banner_fill, pad=12, accent=GOLD)
        card._band = 10
        tk.Label(inner, text="●", bg=banner_fill, fg=GOLD,
                 font=(SANS, 12)).pack(side="left", padx=(0, 6))
        tk.Label(inner,
                 text="Version " + str(self._banner_latest) +
                      " is available. Updates are optional and never install "
                      "by themselves.",
                 bg=banner_fill, fg=TEXT, font=(SANS, 12), anchor="w",
                 justify="left", wraplength=480).pack(
            side="left", fill="x", expand=True)
        self._btn(inner, "Open downloads ↗",
                  command=lambda: self._open_url(
                      self._banner_url or (SITE + "/downloads/"),
                      "the update download"),
                  kind="ghost").pack(side="right", padx=(8, 0))
        self.banner = card

    def launch(self, cmd, name):
        if not cmd:
            self._set_status("Couldn't launch " + name + " — it isn't "
                             "installed. Open Downloads to get it.", "warn")
            return
        try:
            subprocess.Popen(cmd, stdin=subprocess.DEVNULL,
                             stdout=subprocess.DEVNULL,
                             stderr=subprocess.DEVNULL)
            self._set_status("Launched " + name + ". If no window appears, "
                             "give it a few seconds.", "ok")
        except Exception as e:
            self._set_status("Couldn't launch " + name + " — " +
                             _short(e, 90) + ". Check that it is installed "
                             "and try again.", "bad")

    def on_close(self):
        self._stop.set()
        self._stop_busy()
        try:
            self.destroy()
        except Exception:
            pass

    def destroy(self):
        """Cancel Tk timers before teardown (Tk 8.6/3.14 after-script errors)."""
        self._stop.set()
        for attr in ("_poll_job", "_tutorial_job", "_busy_job",
                     "_work_job", "_page_anim_job", "_page_sheen_job",
                     "_dock_pill_job", "_hero_light_job", "_breathe_job"):
            job = getattr(self, attr, None)
            if job:
                try:
                    self.after_cancel(job)
                except Exception:
                    pass
                setattr(self, attr, None)
        for job in list(getattr(self, "_anim_jobs", ())):
            try:
                self.after_cancel(job)
            except Exception:
                pass
        self._anim_jobs.clear()
        self._work.clear()
        try:
            super().destroy()
        except Exception:
            pass


def main():
    hub = Hub()
    try:
        hub.withdraw()
        from bolt_splash import show_bolt_splash_smart as show_bolt_splash
        show_bolt_splash(hub, title="Unbolt Hub",
                         on_done=lambda: (hub.deiconify(),
                                          hub.after(60, hub.start_live_data)),
                         reduced=hub._reduce_motion)
    except Exception:
        hub.deiconify()
        hub.after(60, hub.start_live_data)
    hub.mainloop()


if __name__ == "__main__":
    main()
