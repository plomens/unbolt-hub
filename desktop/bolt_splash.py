# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026, Unbolt Inc.

"""Unbolt bolt splash — v11 shared startup animation for the desktop programs.

Approved motion spec (STARTUP-BOLT-2026-11 v11), one shot, ~2.1 s total:

1. Rise    0-460 ms   a thin outline bolt grows up from the bottom of the
                      window (starts at 0.55 scale, translated down 18% of
                      its height, rises to full with an easeOutExpo feel).
                      Gold gradient stroke (#FFF3C4 top third, #FFC24B below)
                      with a soft amber halo glow behind it.
2. Trace   460-860 ms a bright white-amber flash traces the whole outline
                      (dashoffset-style progressive draw),
           860-1040 ms hold,
           1040-1280 ms fade. A radial white flash pops at trace completion.
3. Word    1080 ms+   "UNBOLT INC." (uppercase, letterspaced) appears under
                      the bolt letter by letter — each letter rises 12 px and
                      scales from 0.6 with a springy overshoot (34 ms stagger,
                      ~150 ms per letter).
4. Sheen   ~1570 ms   a white-amber band sweeps across the wordmark (~450 ms);
                      letters briefly light up white as it passes.

Reduced motion (OS reduce-motion flag, UNBOLT_MOTION=reduced, or any of
UNBOLT_REDUCED_MOTION / POLYQON_REDUCED_MOTION / ORBIT_REDUCED_MOTION set to
1/true/yes/on): everything is drawn statically and the splash closes after
~900 ms.

Usage:
    from bolt_splash import show_bolt_splash
    show_bolt_splash(root, title="Unbolt Hub", on_done=root.deiconify,
                     reduced=root._reduce_motion)
"""

import math
import os
import subprocess
import sys
import time
import tkinter as tk

# ---------------------------------------------------------------- window ----
WIN_W = 340
WIN_H = 520

# ---------------------------------------------------------------- colours ----
BG = "#0A0C14"          # family background, not pure black
CORE = "#FFC24B"        # bolt stroke, lower two thirds
CORE_TOP = "#FFF3C4"    # bolt stroke, top third (two-pass gradient)
FLASH = "#FFF9E8"       # trace flash / radial pop / sheen
WORD_FILL = "#C2C9D9"
WORD_HOT = "#ffffff"    # letters light up under the sheen band

# ------------------------------------------------- bolt geometry (design) ----
# M76 6 L32 66 L58 66 L52 122 L96 62 L70 62 Z in a 128x128 space (closed).
BOLT = [(76, 6), (32, 66), (58, 66), (52, 122), (96, 62), (70, 62)]
BOLT_CENTER = (64.0, 64.0)   # centre of the 128x128 design space
BOLT_SCALE = 2.2             # design units -> canvas px
BOLT_H = 116.0 * BOLT_SCALE  # full bolt height in canvas px
BOLT_CX = WIN_W / 2.0        # canvas centre of the bolt's final position
BOLT_CY = 190.0

# rise: starts translated down by this share of the full bolt height
RISE_DROP = 0.18
RISE_START_SCALE = 0.55


# ----------------------------------------------------------------- sizing ----
# Canonical spec (shared with the web and Android splashes):
#   bolt height = 26% of the shorter window side, centred at 42% of the height,
#   wordmark font = 4.5% of the shorter side. Computed per screen at runtime.
def _apply_canonical_sizing():
    """Recompute window + bolt + word sizing from the screen, once per run."""
    global WIN_W, WIN_H, BOLT_SCALE, BOLT_H, BOLT_CX, BOLT_CY, WORD_Y, WORD_SIZE
    try:
        probe = tk.Tk(); probe.withdraw()
        sw, sh = probe.winfo_screenwidth(), probe.winfo_screenheight()
        probe.destroy()
    except Exception:
        sw, sh = 1920, 1080
    WIN_W = max(300, int(min(sw, sh) * 0.42))
    WIN_H = max(460, int(WIN_W / 0.654))
    if WIN_H > sh * 0.92:
        WIN_H = int(sh * 0.92)
        WIN_W = int(WIN_H * 0.654)
    m = min(WIN_W, WIN_H)
    BOLT_SCALE = (0.26 * m) / 116.0
    BOLT_H = 0.26 * m
    BOLT_CX = WIN_W / 2.0
    BOLT_CY = 0.42 * WIN_H
    WORD_Y = BOLT_CY + BOLT_H / 2.0 + 0.025 * m
    WORD_SIZE = max(8, int(0.045 * m * 0.75))   # tk points
    WORD_RISE = 0.28 * (0.045 * m)
    globals()["WORD_RISE"] = WORD_RISE

    # Shrink the window to the artwork so there is no dark field around the
    # logo. Only the window + the two anchors move; the drawing maths above is
    # left exactly as it was.
    word_px = WORD_SIZE * 1.34
    word_w = WORD_ADV * max(0, len(WORD) - 1) + word_px
    pad = max(10, int(0.06 * BOLT_H))
    top_off = BOLT_CY - BOLT_H / 2.0            # where the bolt starts, pre-shrink
    WIN_W = int(max(BOLT_H * 0.72, word_w) + 2 * pad)
    WIN_H = int(BOLT_H + (WORD_Y - (BOLT_CY + BOLT_H / 2.0)) + word_px + 2 * pad)
    shift = pad - top_off                        # move everything up to the new top
    BOLT_CX = WIN_W / 2.0
    BOLT_CY = BOLT_CY + shift
    WORD_Y = WORD_Y + shift

# ---------------------------------------------------------------- timing ----
RISE_MS = 460              # bolt grows up from below
TRACE_MS = 400             # white-amber trace draws the outline
TRACE_HOLD_MS = 180        # trace holds at full brightness
TRACE_FADE_MS = 240        # trace fades out
POP_MS = 140               # radial white pop at trace completion
WORD_START_MS = 1080       # first letter starts (during the trace fade)
LETTER_STAGGER_MS = 34
LETTER_MS = 150
SHEEN_START_MS = 1570      # after the last letter has landed
SHEEN_MS = 450
END_HOLD_MS = 100          # settle beat before closing
REDUCED_HOLD_MS = 900      # static splash lifetime under reduced motion
FRAME_MS = 8              # ~120 fps

TOTAL_MS = SHEEN_START_MS + SHEEN_MS + END_HOLD_MS

WORD = "UNBOLT INC."
WORD_FONT = "DejaVu Sans"
WORD_SIZE = 20             # base point size per letter
WORD_ADV = 16              # letter-spaced horizontal advance (px)
WORD_Y = 404.0

HALO_ALPHA = 0.13          # #FFC24B blended over BG behind the bolt


# ------------------------------------------------------------- utilities ----
def _blend(hexc, a):
    """`hexc` blended over the background colour at alpha `a`."""
    r = int(int(hexc[1:3], 16) * a + int(BG[1:3], 16) * (1 - a))
    g = int(int(hexc[3:5], 16) * a + int(BG[3:5], 16) * (1 - a))
    b = int(int(hexc[5:7], 16) * a + int(BG[5:7], 16) * (1 - a))
    return "#%02x%02x%02x" % (r, g, b)


def _ease_out_expo(t):
    t = min(1.0, max(0.0, t))
    return 1.0 if t >= 1.0 else 1.0 - 2.0 ** (-10.0 * t)


def _ease_in_out(t):
    t = min(1.0, max(0.0, t))
    return 4 * t * t * t if t < 0.5 else 1 - ((-2 * t + 2) ** 3) / 2


def _spring(p):
    """0 -> 1 with a springy overshoot around p ~= 0.35."""
    p = min(1.0, max(0.0, p))
    return 1.0 - math.exp(-6.0 * p) * math.cos(9.0 * p)


def _bolt_pts(scale=1.0, dy=0.0):
    """Closed bolt outline in canvas px at `scale`, translated `dy` down."""
    pts = []
    for x, y in BOLT:
        px = (x - BOLT_CENTER[0]) * BOLT_SCALE * scale + BOLT_CX
        py = (y - BOLT_CENTER[1]) * BOLT_SCALE * scale + BOLT_CY + dy
        pts.append((px, py))
    pts.append(pts[0])                      # close the outline
    return pts


def _flat(pts):
    out = []
    for p in pts:
        out.extend(p)
    return out


def _seg_lengths(pts):
    return [math.hypot(pts[i + 1][0] - pts[i][0],
                       pts[i + 1][1] - pts[i][1])
            for i in range(len(pts) - 1)]


def _edge_colors():
    """Per-edge stroke colour: the top third of the bolt is brighter."""
    top = 6.0 + 116.0 / 3.0                  # top third of the design space
    cols = []
    for i in range(len(BOLT)):
        x1, y1 = BOLT[i]
        x2, y2 = BOLT[(i + 1) % len(BOLT)]
        cols.append(CORE_TOP if (y1 + y2) / 2.0 < top else CORE)
    return cols


def _partial_pts(pts, lengths, frac):
    """Points along the closed outline up to `frac` of the perimeter."""
    if frac <= 0:
        return [pts[0]]
    if frac >= 1.0:
        return list(pts)
    upto = frac * sum(lengths)
    out = [pts[0]]
    acc = 0.0
    for i, seg in enumerate(lengths):
        if acc + seg >= upto:
            f = (upto - acc) / seg if seg else 0.0
            out.append((pts[i][0] + (pts[i + 1][0] - pts[i][0]) * f,
                        pts[i][1] + (pts[i + 1][1] - pts[i][1]) * f))
            break
        out.append(pts[i + 1])
        acc += seg
    return out


def _os_reduce_motion():
    """True when the desktop says animations are off (GNOME)."""
    try:
        out = subprocess.run(
            ["gsettings", "get", "org.gnome.desktop.interface",
             "enable-animations"],
            capture_output=True, text=True, timeout=3).stdout.strip().lower()
        if out in ("false",):
            return True
    except Exception:
        pass
    return False


def _resolve_reduced():
    """Env / OS reduced-motion detection (same pattern as the old splash)."""
    env = os.environ.get("UNBOLT_MOTION", "").strip().lower()
    if env in ("reduced",):
        return True
    for key in ("UNBOLT_REDUCED_MOTION", "POLYQON_REDUCED_MOTION",
                "ORBIT_REDUCED_MOTION"):
        if os.environ.get(key, "").strip().lower() in ("1", "true", "yes",
                                                       "on"):
            return True
    return _os_reduce_motion()


class BoltSplash(tk.Toplevel):
    """v11 splash: horizon rise, outline flash, wordmark pop + sheen."""

    def __init__(self, root, title, on_done, reduced=False):
        super().__init__(root)
        self.title(title)
        _apply_canonical_sizing()
        self.overrideredirect(True)
        self.configure(bg=BG)
        sw, sh = self.winfo_screenwidth(), self.winfo_screenheight()
        self.geometry("%dx%d+%d+%d" % (WIN_W, WIN_H,
                                       sw // 2 - WIN_W // 2,
                                       sh // 2 - WIN_H // 2))
        try:
            self.attributes("-topmost", True)
        except tk.TclError:
            pass
        self._on_done = on_done
        self._done = False
        self._cv = tk.Canvas(self, width=WIN_W, height=WIN_H, bg=BG,
                             highlightthickness=0, bd=0)
        self._cv.pack(fill="both", expand=True)

        self._edges = _edge_colors()
        self._lengths = _seg_lengths(_bolt_pts())
        # letter x positions, letterspaced around the canvas centre
        self._letters = []
        for i, ch in enumerate(WORD):
            x = WIN_W / 2.0 - (len(WORD) - 1) * WORD_ADV / 2.0 + i * WORD_ADV
            self._letters.append((x, ch))

        if bool(reduced) or _resolve_reduced():
            self._draw_final()
            self.after(REDUCED_HOLD_MS, self._finish)
        else:
            self._t0 = _now()
            self._tick()

    # ------------------------------------------------------------ drawing ----
    def _draw_halo(self, pts, alpha, scale=1.0):
        if alpha <= 0.003:
            return
        width = max(6, int(round(13 * scale)))
        self._cv.create_line(*_flat(pts), fill=_blend(CORE, alpha),
                             width=width, joinstyle=tk.ROUND,
                             capstyle=tk.ROUND)

    def _draw_bolt(self, pts):
        cv = self._cv
        for i in range(len(pts) - 1):
            cv.create_line(pts[i][0], pts[i][1],
                           pts[i + 1][0], pts[i + 1][1],
                           fill=self._edges[i], width=3,
                           joinstyle=tk.ROUND, capstyle=tk.ROUND)

    def _draw_trace(self, frac, alpha):
        if alpha <= 0.003:
            return
        pts = _partial_pts(_bolt_pts(), self._lengths, frac)
        if len(pts) >= 2:
            self._cv.create_line(*_flat(pts), fill=_blend(FLASH, alpha),
                                 width=5, joinstyle=tk.ROUND,
                                 capstyle=tk.ROUND)

    def _draw_pop(self, p):
        """Radial white flash at trace completion (concentric-oval falloff)."""
        a = math.sin(math.pi * min(1.0, max(0.0, p)))
        if a <= 0.01:
            return
        base = 80.0 * (0.9 + 0.2 * min(1.0, p))
        for factor, level in ((1.35, 0.10), (1.08, 0.30), (0.82, 0.55)):
            r = base * factor
            self._cv.create_oval(BOLT_CX - r, BOLT_CY - r,
                                 BOLT_CX + r, BOLT_CY + r,
                                 fill=_blend(FLASH, a * level), outline="")

    def _draw_word(self, t):
        cv = self._cv
        for i, (x, ch) in enumerate(self._letters):
            start = WORD_START_MS + i * LETTER_STAGGER_MS
            if t < start:
                continue
            p = (t - start) / LETTER_MS
            if p >= 1.0:
                cv.create_text(x, WORD_Y, text=ch,
                               font=(WORD_FONT, WORD_SIZE, "bold"),
                               fill=WORD_FILL)
                continue
            s = _spring(p)
            y = WORD_Y + WORD_RISE * (1.0 - s)  # canonical rise
            size = max(4, int(round(WORD_SIZE * (0.6 + 0.4 * s))))
            cv.create_text(x, y, text=ch,
                           font=(WORD_FONT, size, "bold"), fill=WORD_FILL)

    def _draw_sheen(self, t):
        q = min(1.0, max(0.0, (t - SHEEN_START_MS) / SHEEN_MS))
        x0 = self._letters[0][0] - 10.0
        x1 = self._letters[-1][0] + 10.0
        band_w = 26.0
        cx = x0 - band_w + (x1 - x0 + 2 * band_w) * q
        half = band_w / 2.0
        top = WORD_Y - 20.0
        bot = WORD_Y + 9.0
        # amber trailing half + white leading half, stippled to fake
        # translucency over the wordmark
        self._cv.create_rectangle(cx - half, top, cx, bot, fill=CORE,
                                  outline="", stipple="gray25")
        self._cv.create_rectangle(cx, top, cx + half, bot, fill=FLASH,
                                  outline="", stipple="gray25")
        # letters under the band light up white as it passes
        for x, ch in self._letters:
            hot = abs(x - cx) <= half
            self._cv.create_text(x, WORD_Y, text=ch,
                                 font=(WORD_FONT, WORD_SIZE, "bold"),
                                 fill=(WORD_HOT if hot else WORD_FILL))

    def _draw_final(self):
        """Static final frame (reduced motion)."""
        self._cv.delete("all")
        pts = _bolt_pts()
        self._draw_halo(pts, HALO_ALPHA)
        self._draw_bolt(pts)
        for x, ch in self._letters:
            self._cv.create_text(x, WORD_Y, text=ch,
                                 font=(WORD_FONT, WORD_SIZE, "bold"),
                                 fill=WORD_FILL)

    # ------------------------------------------------------------- timeline ----
    def _render(self, t):
        cv = self._cv
        cv.delete("all")

        # 1. rise
        if t < RISE_MS:
            e = _ease_out_expo(t / RISE_MS)
            scale = RISE_START_SCALE + (1.0 - RISE_START_SCALE) * e
            dy = BOLT_H * RISE_DROP * (1.0 - e)
            pts = _bolt_pts(scale=scale, dy=dy)
            halo = HALO_ALPHA * e
        else:
            scale = 1.0
            pts = _bolt_pts()
            halo = HALO_ALPHA

        # 2. trace / pop / hold / fade
        tr = t - RISE_MS
        if TRACE_MS <= tr < TRACE_MS + POP_MS:
            pop_p = (tr - TRACE_MS) / POP_MS
        else:
            pop_p = None

        # base: soft halo + gold bolt
        self._draw_halo(pts, halo + (0.10 * math.sin(math.pi * pop_p)
                                     if pop_p is not None else 0.0),
                        scale=scale)
        self._draw_bolt(pts)

        # the white-amber flash traces over the gold outline
        if tr < TRACE_MS:
            self._draw_trace(_ease_in_out(tr / TRACE_MS), 1.0)
        elif tr < TRACE_MS + TRACE_HOLD_MS:
            self._draw_trace(1.0, 1.0)
        elif tr < TRACE_MS + TRACE_HOLD_MS + TRACE_FADE_MS:
            f = (tr - TRACE_MS - TRACE_HOLD_MS) / TRACE_FADE_MS
            self._draw_trace(1.0, 1.0 - _ease_in_out(f))

        if pop_p is not None:
            self._draw_pop(pop_p)

        # 3. wordmark
        if t >= WORD_START_MS:
            self._draw_word(t)

        # 4. sheen
        if t >= SHEEN_START_MS:
            self._draw_sheen(t)

    def _tick(self):
        if self._done:
            return
        try:
            t = _now() - self._t0
            self._render(t)
            if t < TOTAL_MS:
                self.after(FRAME_MS, self._tick)
            else:
                self._finish()
        except tk.TclError:
            self._finish()

    def _finish(self):
        if self._done:
            return
        self._done = True
        try:
            self.destroy()
        except tk.TclError:
            pass
        if self._on_done:
            self._on_done()


def _now():
    return time.monotonic() * 1000.0


def show_bolt_splash(root, title="Unbolt", on_done=None, reduced=False):
    # Each program may carry its own wordmark; the family default stays.
    global WORD
    WORD = os.environ.get("UNBOLT_SPLASH_WORD", WORD)

    """Run the v11 splash over `root`, then call on_done (e.g. deiconify)."""
    return BoltSplash(root, title, on_done, reduced=bool(reduced))


# --------------------------------------------------------------- smart path ----
def _gtk_available():
    """True when GTK3 + pycairo can draw a transparent, antialiased splash."""
    import shutil as _sh
    try:
        import cairo  # noqa: F401
        import gi
        gi.require_version("Gtk", "3.0")
    except Exception:
        return False
    return _sh.which("python3") is not None


def show_bolt_splash_smart(root, title="Unbolt", on_done=None, reduced=False, wordmark=None):
    """Transparent GTK splash when possible, Tk splash otherwise.

    Tk cannot paint a transparent window, so it always brings a dark rectangle;
    GTK with an RGBA visual has no background at all and Cairo antialiases the
    bolt. The GTK version runs as a child process so the app's Tk main loop is
    untouched.
    """
    if reduced or os.environ.get("UNBOLT_SPLASH", "").lower() == "tk" or not _gtk_available():
        return show_bolt_splash(root, title=title, on_done=on_done, reduced=reduced)
    script = os.path.join(os.path.dirname(os.path.abspath(__file__)), "bolt_splash_gtk.py")
    if not os.path.exists(script):
        return show_bolt_splash(root, title=title, on_done=on_done, reduced=reduced)
    env = dict(os.environ)
    env["UNBOLT_SPLASH_TITLE"] = title
    if wordmark:
        env["UNBOLT_SPLASH_WORD"] = wordmark
    # Xwayland for the child: Wayland ignores type hints, so the splash
    # would get a compositor shadow. Override-redirect needs X11.
    if env.get("GDK_BACKEND") is None and env.get("DISPLAY"):
        env["GDK_BACKEND"] = "x11"
    try:
        proc = subprocess.Popen([sys.executable, script], env=env)
    except Exception:
        return show_bolt_splash(root, title=title, on_done=on_done, reduced=reduced)
    # the child may bail out (no GTK) -> fall back to the Tk splash
    def _poll():
        try:
            rc = proc.poll()
        except Exception:
            rc = 0
        if rc is None:
            root.after(40, _poll)
            return
        if rc == 3:
            show_bolt_splash(root, title=title, on_done=on_done, reduced=reduced)
            return
        if on_done:
            on_done()
    root.after(40, _poll)
    return proc
