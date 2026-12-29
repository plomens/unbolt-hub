# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026, Unbolt Inc.

"""GENERATED from unbolt.tokens.json — do not edit.

Run tools/gen_tokens.py after changing the JSON. Every desktop program
imports this module so the whole family shares one palette, one accent
order and one shell geometry.
"""

DARK = {
    "bg": "#0A0C14",
    "bg_alt": "#0D1220",
    "surface": "#131A2C",
    "surface_alt": "#1A2438",
    "surface_high": "#24304C",
    "line": "#36415C",
    "text": "#F2F5FF",
    "dim": "#9AA6C3",
    "muted": "#6F7C94",
    "blue": "#6F8CFF",
    "purple": "#C49BFF",
    "cyan": "#5EE7FF",
    "green": "#4ADE80",
    "gold": "#FFC24D",
    "lava": "#FF7A59",
    "on_accent": "#0A0C14",
    "error": "#FF8A8A",
}

LIGHT = {
    "bg": "#F2F2F7",
    "bg_alt": "#E9EDF5",
    "surface": "#FFFFFF",
    "surface_alt": "#F3F5FA",
    "surface_high": "#E4E9F2",
    "line": "#D9DCE3",
    "text": "#1C1C1E",
    "dim": "#6E6E73",
    "muted": "#8E8E93",
    "blue": "#4F6BDB",
    "purple": "#6A1FB0",
    "cyan": "#006B7A",
    "green": "#1B8A44",
    "gold": "#8A5100",
    "lava": "#C44A2A",
    "on_accent": "#FFFFFF",
    "error": "#B3261E",
}

THEMES = {"dark": DARK, "light": LIGHT}

ACCENT_ORDER = ("blue", "purple", "cyan", "green", "gold",)

ACCENT_DEFAULT = "polyqon"

def _lerp_hex(a, b, t):
    a = a.lstrip('#'); b = b.lstrip('#')
    ca = [int(a[i:i + 2], 16) for i in (0, 2, 4)]
    cb = [int(b[i:i + 2], 16) for i in (0, 2, 4)]
    return '#' + ''.join(f'{round(x + (y - x) * t):02X}' for x, y in zip(ca, cb))


def accent_range(count, colors=None, order=None):
    """`count` accents sampled evenly from the family range.

    Fewer tabs than accents -> an evenly spaced subset (the range gets
    smaller). More tabs than accents -> colours interpolated between
    neighbours, so an app with 7 destinations still reads as one family.
    """
    base = [colors[k] for k in (order or ACCENT_ORDER) if k in colors] or list(colors.values())
    count = max(1, int(count))
    if count == 1:
        return [base[0]]
    out = []
    span = len(base) - 1
    for i in range(count):
        pos = span * i / (count - 1)
        lo = int(pos)
        hi = min(lo + 1, span)
        out.append(_lerp_hex(base[lo], base[hi], pos - lo) if lo != hi else base[lo])
    return out

# Unbolt Manager is the colour reference: name -> mode -> (primary, on_primary,
# secondary, tertiary).
ACCENT_SCHEMES = {
    "polyqon": {
        "dark": ("#FF7A59", "#1B0B06", "#6F8CFF", "#4ADE80"),
        "light": ("#C44A2A", "#FFFFFF", "#4F6BDB", "#1B8A44"),
    },
    "ocean": {
        "dark": ("#6FB1FF", "#001A38", "#5EE7FF", "#30D158"),
        "light": ("#1D5FBF", "#FFFFFF", "#006B7A", "#067A35"),
    },
    "sunset": {
        "dark": ("#FFA45E", "#2A1200", "#FF6A3D", "#5EE7FF"),
        "light": ("#B45309", "#FFFFFF", "#C2410A", "#006B7A"),
    },
    "emerald": {
        "dark": ("#5BE39A", "#00230F", "#5EE7FF", "#FFC24D"),
        "light": ("#067A4A", "#FFFFFF", "#006B7A", "#8A5100"),
    },
    "bubblegum": {
        "dark": ("#FF8FC7", "#2B0018", "#C49BFF", "#5EE7FF"),
        "light": ("#A8005C", "#FFFFFF", "#6A1FB0", "#006B7A"),
    },
    "midnight": {
        "dark": ("#B9A4FF", "#140033", "#5EE7FF", "#FF9BE1"),
        "light": ("#4F3AA8", "#FFFFFF", "#006B7A", "#B0006F"),
    },
    "aurora": {
        "dark": ("#C49BFF", "#1A0033", "#5EE7FF", "#FF9BE1"),
        "light": ("#7B2CBF", "#FFFFFF", "#007A8A", "#B0006F"),
    },
    "cyan": {
        "dark": ("#5EE7FF", "#001F26", "#3787FF", "#30D158"),
        "light": ("#006B7A", "#FFFFFF", "#005FC4", "#067A35"),
    },
    "magenta": {
        "dark": ("#FF6AD5", "#2B0020", "#C49BFF", "#5EE7FF"),
        "light": ("#A8006F", "#FFFFFF", "#6A1FB0", "#006B7A"),
    },
    "lime": {
        "dark": ("#A8FF60", "#102400", "#5EE7FF", "#FF9BE1"),
        "light": ("#3C7A00", "#FFFFFF", "#006B7A", "#B0006F"),
    },
    "amber": {
        "dark": ("#FFC24D", "#2A1800", "#FF6A3D", "#5EE7FF"),
        "light": ("#8A5100", "#FFFFFF", "#C2410A", "#006B7A"),
    },
}

SHELL = {
    "margin": 12,
    "top": 8,
    "topbar_h": 64,
    "topbar_radius": 24,
    "dock_h": 66,
    "dock_row": 54,
    "dock_pad": 6,
    "dock_gap": 2,
    "dock_bottom": 8,
    "pill_radius": 16,
    "content_max": 1200,
    "content_top": 88,
    "content_bottom": 100,
}

CARD = {
    "radius": 24,
    "pad": 24,
    "border": 1,
    "halo_blur": 8,
    "halo_alpha": 118,
    "halo_alpha_idle": 58,
    "lift": 2,
}

BUTTON = {
    "radius": 12,
    "min_h": 44,
    "focus_ring": 2,
}

SPACE = {"xs": 4, "sm": 8, "md": 12, "lg": 16, "xl": 24, "2xl": 32}
RADIUS = {"sm": 8, "md": 12, "lg": 16, "xl": 24, "pill": 999}
TYPE = {"display": 20, "title": 15, "body": 11, "label": 10, "caption": 9}
TYPE_PX = {"wordmark": 20, "section": 11}
MOTION_MS = {"fast": 100, "base": 200, "slow": 300, "pill": 228, "pulse": 34}
MOTION_PROFILES = ("auto", "full", "balanced", "reduced",)
TOUCH_MIN = 44
