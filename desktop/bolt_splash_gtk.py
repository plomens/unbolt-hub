#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026, Unbolt Inc.

"""Unbolt bolt splash — GTK3 + Cairo.

Why a separate program: Tk cannot draw a transparent window (every Tk window
paints an opaque rectangle, so the splash always carried a dark box), and Tk's
canvas lines are not antialiased on X11. GTK with an RGBA visual gives a real
transparent window, and Cairo gives antialiased strokes — matching the phone
splash.

The apps spawn this as a child process so their Tk main loop is untouched:

    show_bolt_splash(root, title, on_done) -> subprocess, polled by the app

Falls back to the Tk splash when GTK/pycairo are unavailable (e.g. Windows
builds without PyGObject).
"""
from __future__ import annotations

import math
import os
import sys
import time

try:
    import cairo
    import gi
    gi.require_version("Gtk", "3.0")
    # Gdk must be pinned too: unpinned it resolves to 4.0 and the
    # Gtk 3.0 import then fails, silently dropping us to the opaque
    # Tk splash (the "black box").
    gi.require_version("Gdk", "3.0")
    gi.require_version("Pango", "1.0")
    gi.require_version("PangoCairo", "1.0")
    from gi.repository import Gdk, GLib, Gtk, Pango, PangoCairo
except Exception:  # noqa: BLE001 - caller falls back to the Tk splash
    sys.exit(3)

# ------------------------------------------------------------------ design ----
# 128x128 design space, same silhouette as the phone/app splash.
BOLT = [(76, 6), (32, 66), (58, 66), (52, 122), (96, 62), (70, 62)]
WORD = os.environ.get("UNBOLT_SPLASH_WORD", "UNBOLT INC.")

CORE = (1.00, 0.76, 0.29)        # #FFC24B
CORE_TOP = (1.00, 0.95, 0.77)    # #FFF3C4
FLASH = (1.00, 0.98, 0.91)       # #FFF9E8
WORD_FILL = (0.76, 0.79, 0.85)   # #C2C9D9 — grey, reads on dark and bright
WORD_SHADOW = (0.02, 0.03, 0.06)  # dark drop shadow behind each letter
WORD_FONT = "DejaVu Sans"
WORD_HOT = (1.0, 1.0, 1.0)

RISE_MS = 460
TRACE_MS = 400
TRACE_HOLD_MS = 180
TRACE_FADE_MS = 240
POP_MS = 140
WORD_START_MS = 1080
LETTER_STAGGER_MS = 34
LETTER_MS = 150
SHEEN_START_MS = 1570
SHEEN_MS = 450
END_HOLD_MS = 100
FRAME_MS = 8                      # ~120 fps
TOTAL_MS = SHEEN_START_MS + SHEEN_MS + END_HOLD_MS


def ease_out_expo(t: float) -> float:
    t = max(0.0, min(1.0, t))
    return 1.0 if t >= 1.0 else 1.0 - math.pow(2.0, -10.0 * t)


def ease_out_cubic(t: float) -> float:
    t = max(0.0, min(1.0, t))
    return 1.0 - (1.0 - t) ** 3


class Splash(Gtk.Window):
    def __init__(self, title: str):
        super().__init__(type=Gtk.WindowType.TOPLEVEL)
        self.set_title(title)
        self.set_decorated(False)
        self.set_resizable(False)
        self.set_skip_taskbar_hint(True)
        self.set_skip_pager_hint(True)
        self.set_keep_above(True)
        self.set_app_paintable(True)
        # Ordinary toplevels get a shadow + thin border from the compositor,
        # which showed as a "window around" the logo. SPLASH hint means
        # chrome-less and non-focus-stealing.
        try:
            self.set_type_hint(Gdk.WindowTypeHint.SPLASH)
        except Exception:
            pass
        self.set_accept_focus(False)
        self.set_focus_on_map(False)
        self.set_skip_pager_hint(True)
        # GTK's own theme can add a background, border and box-shadow to a
        # toplevel; strip all three so nothing is drawn except our artwork.
        try:
            css = Gtk.CssProvider()
            css.load_from_data(
                b"window, window.background, decoration "
                b"{ background-color: transparent; border: none; box-shadow: none; }")
            self.get_style_context().add_provider(
                css, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION)
        except Exception:
            pass
        self.set_position(Gtk.WindowPosition.CENTER)

        screen = self.get_screen()
        visual = screen.get_rgba_visual()
        if visual is not None and screen.is_composited():
            self.set_visual(visual)
        self._transparent = visual is not None and screen.is_composited()

        # size from the screen: a logo, not a panel
        sw, sh = screen.get_width(), screen.get_height()
        self.bolt_h = min(max(0.20 * sh, 150.0), 0.34 * sw, 420.0)
        self.scale = self.bolt_h / 116.0
        self.word_px = max(18.0, self.bolt_h * 0.205)
        self.gap = self.bolt_h * 0.16
        self.pad = max(12, int(self.bolt_h * 0.10))

        # Wordmark: one Pango layout per letter so every glyph gets real
        # metrics, hinting and subpixel positioning (cairo's toy text API was
        # drawing at its 10 px default and looked coarse however big it was).
        desc = self.get_pango_context().get_font_description().copy()
        desc.set_family(WORD_FONT)
        desc.set_weight(800)  # extra bold: the wordmark must hold on any wallpaper
        desc.set_absolute_size(self.word_px * float(Pango.SCALE))
        self._letters = []
        total_w = 0.0
        tall = 0.0
        for ch in WORD:
            lay = Pango.Layout(self.get_pango_context())
            lay.set_font_description(desc)
            lay.set_text(ch, -1)
            lw, lh = lay.get_size()
            wpx, hpx = lw / float(Pango.SCALE), lh / float(Pango.SCALE)
            self._letters.append((lay, wpx))
            total_w += wpx
            tall = max(tall, hpx)
        self._word_w = total_w
        self._word_h = tall or self.word_px

        self.bolt_w = self.bolt_h * 0.70
        w = int(max(self.bolt_w, self._word_w) + 2 * self.pad)
        h = int(self.bolt_h + self.gap + self._word_h + 2 * self.pad)
        self.set_size_request(w, h)
        self.resize(w, h)

        self._t0 = time.monotonic()
        self.connect("draw", self._on_draw)
        self.connect("destroy", Gtk.main_quit)
        self.timeout_id = GLib.timeout_add(FRAME_MS, self._tick)

    # ------------------------------------------------------------------ draw --
    def _bolt_path(self, ctx, scale: float, dy: float):
        cx = self.get_allocated_width() / 2.0
        cy = self.pad + self.bolt_h / 2.0 + dy
        pts = [((x - 64.0) * scale * (self.bolt_h / 116.0) + cx,
                (y - 64.0) * scale * (self.bolt_h / 116.0) + cy) for x, y in BOLT]
        ctx.move_to(*pts[0])
        for p in pts[1:]:
            ctx.line_to(*p)
        ctx.close_path()
        return pts

    def _on_draw(self, _widget, ctx):
        # Supersample: the whole scene is drawn at 2x on an offscreen surface
        # and then composited down. Strokes, glow and glyphs all gain a full
        # extra pixel of gradient, which is what makes the outline read as
        # "high resolution" rather than merely antialiased.
        w = max(1, self.get_allocated_width())
        h = max(1, self.get_allocated_height())
        ss = 2
        surface = cairo.ImageSurface(cairo.FORMAT_ARGB32, w * ss, h * ss)
        sctx = cairo.Context(surface)
        sctx.scale(ss, ss)
        self._draw_scene(sctx)

        ctx.set_operator(cairo.OPERATOR_SOURCE)
        ctx.set_source_rgba(0, 0, 0, 0)
        ctx.paint()
        ctx.set_operator(cairo.OPERATOR_OVER)
        ctx.save()
        ctx.scale(1.0 / ss, 1.0 / ss)
        ctx.set_source_surface(surface, 0, 0)
        ctx.get_source().set_filter(cairo.FILTER_BEST)
        ctx.paint()
        ctx.restore()
        return False

    def _draw_scene(self, ctx):
        # transparent background: clear to zero alpha
        ctx.set_operator(cairo.OPERATOR_SOURCE)
        ctx.set_source_rgba(0, 0, 0, 0)
        ctx.paint()
        ctx.set_operator(cairo.OPERATOR_OVER)

        t = (time.monotonic() - self._t0) * 1000.0

        # ---- phase 1: rise ---------------------------------------------------
        if t < RISE_MS:
            p = ease_out_expo(t / RISE_MS)
            scale = 0.55 + 0.45 * p
            dy = (1.0 - p) * self.bolt_h * 0.18
            alpha = min(1.0, 0.25 + p)
        else:
            scale = 1.0
            dy = 0.0
            alpha = 1.0

        # --- bolt: OUTLINE ONLY, four passes (BoltSplashView recipe) --------
        # APK widths in the 128-box: halo 12, rim glow 10, rim 4.2, body 2.6.
        # The top 32% of the body is the pale gold. Nothing is filled in —
        # the outline plus its glow is what makes it read as a bolt.
        box = self.bolt_h / 116.0
        pts = self._bolt_path(ctx, scale, dy)
        ctx.set_line_join(cairo.LINE_JOIN_ROUND)
        ctx.set_line_cap(cairo.LINE_CAP_ROUND)

        ctx.set_source_rgba(*CORE, 0.20 * alpha)
        ctx.set_line_width(16.0 * box * scale)
        ctx.stroke_preserve()

        ctx.set_source_rgba(*CORE, 0.30 * alpha)
        ctx.set_line_width(13.0 * box * scale)
        ctx.stroke_preserve()

        ctx.set_source_rgba(*FLASH, 0.50 * alpha)
        ctx.set_line_width(6.4 * box * scale)
        ctx.stroke_preserve()

        ctx.set_source_rgba(*CORE, 1.00 * alpha)
        ctx.set_line_width(4.4 * box * scale)
        ctx.stroke()
        ctx.new_path()

        # pale gold on the first 32% of the outline
        segs = []
        total = 0.0
        for k in range(len(pts)):
            a, b = pts[k], pts[(k + 1) % len(pts)]
            d = math.hypot(b[0] - a[0], b[1] - a[1])
            segs.append((a, b, d))
            total += d
        want = total * 0.32
        if want > 0:
            ctx.move_to(*segs[0][0])
            acc = 0.0
            for a, b, d in segs:
                if acc + d <= want:
                    ctx.line_to(*b)
                    acc += d
                else:
                    t_ = (want - acc) / d if d else 0.0
                    ctx.line_to(a[0] + (b[0] - a[0]) * t_, a[1] + (b[1] - a[1]) * t_)
                    break
            ctx.set_source_rgba(*CORE_TOP, 1.0 * alpha)
            ctx.set_line_width(4.4 * box * scale)
            ctx.stroke()
            ctx.new_path()

        # ---- phase 2: trace (drawn outline that fades) -----------------------
        if RISE_MS <= t < RISE_MS + TRACE_MS + TRACE_HOLD_MS + TRACE_FADE_MS:
            if t < RISE_MS + TRACE_MS:
                frac = (t - RISE_MS) / TRACE_MS
                ta = 1.0
            elif t < RISE_MS + TRACE_MS + TRACE_HOLD_MS:
                frac = 1.0
                ta = 1.0
            else:
                frac = 1.0
                ta = 1.0 - (t - RISE_MS - TRACE_MS - TRACE_HOLD_MS) / TRACE_FADE_MS
            ta = max(0.0, ta)
            self._bolt_path(ctx, 1.0, 0.0)
            ctx.set_line_join(cairo.LINE_JOIN_ROUND)
            ctx.set_line_cap(cairo.LINE_CAP_ROUND)
            ctx.set_line_width(4.2 * (self.bolt_h / 116.0))
            ctx.set_source_rgba(*FLASH, 0.9 * ta)
            # progressive dash to mimic the trace
            total = ctx.path_extents()[2]
            ctx.set_dash([max(1.0, total * frac), total + 10])
            ctx.stroke()
            ctx.set_dash([])

        # ---- phase 3: wordmark ----------------------------------------------
        # Cairo's "toy" text API defaults to 10 px unless a face and size are
        # selected, which is why the wordmark looked tiny no matter what the
        # layout measured. Select the face/size, then place letters by their
        # real advances, and draw a dark shadow under each so grey stays
        # readable on a bright wallpaper.
        top_y = self.pad + self.bolt_h + self.gap
        pen = self.get_allocated_width() / 2.0 - self._word_w / 2.0
        for i, (layout, advance) in enumerate(self._letters):
            start = WORD_START_MS + i * LETTER_STAGGER_MS
            if t < start:
                pen += advance
                continue
            p = ease_out_cubic((t - start) / LETTER_MS)
            a = p
            yoff = (1.0 - p) * self.word_px * 0.28
            ctx.save()
            ctx.move_to(pen + 1.3, top_y + yoff + 1.7)
            ctx.set_source_rgba(*WORD_SHADOW, 0.70 * a)
            PangoCairo.show_layout(ctx, layout)
            ctx.restore()
            ctx.save()
            ctx.move_to(pen, top_y + yoff)
            ctx.set_source_rgba(*WORD_FILL, a)
            PangoCairo.show_layout(ctx, layout)
            ctx.restore()
            pen += advance

        return False

    # ------------------------------------------------------------------ tick --
    def _tick(self):
        t = (time.monotonic() - self._t0) * 1000.0
        self.queue_draw()
        if t >= TOTAL_MS + END_HOLD_MS:
            self.destroy()
            return False
        return True


def main() -> int:
    title = os.environ.get("UNBOLT_SPLASH_TITLE", "Unbolt")
    win = Splash(title)
    win.show_all()

    # Wayland has no window type hints (set_type_hint is ignored there), so the
    # compositor treats this as a normal toplevel and draws a shadow + border —
    # the "window around the logo". On X11/Xwayland an override-redirect window
    # is unmanaged: no decoration, no shadow, no frame.
    def _unmanaged():
        gw = win.get_window()
        if gw is not None:
            try:
                gw.set_type_hint(Gdk.WindowTypeHint.SPLASH)
                gw.set_override_redirect(True)
            except Exception:
                pass
        return False

    GLib.timeout_add(60, _unmanaged)
    Gtk.main()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
