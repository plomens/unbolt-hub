/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026, Unbolt Inc.
 * PolyQon — original code, no third-party sources. */
/* PolyQon shell presets — the six desktop-family themes.
   Values mirror orbit-qt/qml/Theme.qml (presets object) exactly, so the phone
   and the desktop shell render the same six looks. Each preset carries a full
   dark and light palette plus its corner radius.

   This is a *shell* theme: it only paints PolyQon's own CSS custom properties.
   Nothing here reaches the phone's system theme, and no apply command runs. */
(function () {
  "use strict";

  var KEY = "polyqon-preset";
  var ORDER = ["orbit", "obsidian", "paper", "phosphor", "sakura", "abyss",
               "ember", "moss", "cobalt"];

  var PRESETS = {
    orbit: {
      label: "Orbit Ice", radius: 24,
      dark: {
        bg: "#0A0C14", bgAlt: "#0D1220", surface: "#131A2C",
        surfaceAlt: "#1A2438", surfaceHigh: "#24304C", line: "#36415C",
        text: "#F2F5FF", dim: "#9AA6C3", muted: "#6F7C94",
        primary: "#6F8CFF", onPrimary: "#08122B", secondary: "#B083FF",
        tertiary: "#4ADE80",
        a1: "#6F8CFF", a2: "#B083FF", a3: "#22D3EE", a4: "#4ADE80",
        a5: "#FFC46B", a6: "#FF7A59"
      },
      light: {
        bg: "#F4F6FB", bgAlt: "#EAEFF8", surface: "#FFFFFF",
        surfaceAlt: "#F2F5FF", surfaceHigh: "#E4E9F2", line: "#D9DCE3",
        text: "#1C1C1E", dim: "#5C6472", muted: "#8E8E93",
        primary: "#3B5BDB", onPrimary: "#FFFFFF", secondary: "#7B3FD4",
        tertiary: "#1B8A44",
        a1: "#3B5BDB", a2: "#7B3FD4", a3: "#00707F", a4: "#1B8A44",
        a5: "#8A5100", a6: "#C2410A"
      }
    },
    obsidian: {
      label: "Obsidian", radius: 14,
      dark: {
        bg: "#08090A", bgAlt: "#0C0D0F", surface: "#121315",
        surfaceAlt: "#17181B", surfaceHigh: "#202226", line: "#2E3136",
        text: "#F5F5F2", dim: "#A3A39C", muted: "#6E6E68",
        primary: "#FFB454", onPrimary: "#1A1204", secondary: "#E6E6E6",
        tertiary: "#9ECE6A",
        a1: "#FFB454", a2: "#E6E6E6", a3: "#7DCFFF", a4: "#9ECE6A",
        a5: "#FF9E64", a6: "#F7768E"
      },
      light: {
        bg: "#F5F4EF", bgAlt: "#ECEAE2", surface: "#FFFFFF",
        surfaceAlt: "#F3F1E9", surfaceHigh: "#E7E4D9", line: "#D3CFC2",
        text: "#16171A", dim: "#55565C", muted: "#8A8B90",
        primary: "#8A5A00", onPrimary: "#FFFFFF", secondary: "#3B3D42",
        tertiary: "#3E6B18",
        a1: "#8A5A00", a2: "#3B3D42", a3: "#00607A", a4: "#3E6B18",
        a5: "#9A4A00", a6: "#A02030"
      }
    },
    paper: {
      label: "Paper", radius: 20,
      dark: {
        bg: "#17150F", bgAlt: "#1C1A12", surface: "#211E16",
        surfaceAlt: "#2A2619", surfaceHigh: "#38321F", line: "#4C4529",
        text: "#F5EFDF", dim: "#C0B69E", muted: "#8E8570",
        primary: "#A5A1FF", onPrimary: "#10103A", secondary: "#E8C07A",
        tertiary: "#7FD1A8",
        a1: "#A5A1FF", a2: "#E8C07A", a3: "#79C7CF", a4: "#7FD1A8",
        a5: "#E8C07A", a6: "#E88C7A"
      },
      light: {
        bg: "#F6F2E9", bgAlt: "#EFEADF", surface: "#FFFFFF",
        surfaceAlt: "#FAF7F0", surfaceHigh: "#EFE9DC", line: "#DCD3C2",
        text: "#211D16", dim: "#5C5445", muted: "#8C8371",
        primary: "#3F3D9E", onPrimary: "#FFFFFF", secondary: "#8A5A2B",
        tertiary: "#2F6B4F",
        a1: "#3F3D9E", a2: "#7A4A16", a3: "#1F6B7A", a4: "#2F6B4F",
        a5: "#8A5100", a6: "#A33B24"
      }
    },
    phosphor: {
      label: "Phosphor", radius: 8,
      dark: {
        bg: "#000000", bgAlt: "#030703", surface: "#07110A",
        surfaceAlt: "#0B1A0F", surfaceHigh: "#122B18", line: "#1E4A2A",
        text: "#C8FFD4", dim: "#6FCF8B", muted: "#3F8A56",
        primary: "#39FF6A", onPrimary: "#001605", secondary: "#B6FF6A",
        tertiary: "#22D3EE",
        a1: "#39FF6A", a2: "#B6FF6A", a3: "#22D3EE", a4: "#C8FFD4",
        a5: "#E8FF6A", a6: "#FF8F6A"
      },
      light: {
        bg: "#EFFBF2", bgAlt: "#E6F6EC", surface: "#FFFFFF",
        surfaceAlt: "#EAF7EF", surfaceHigh: "#DCF0E3", line: "#BFD9C8",
        text: "#10281A", dim: "#3F6B4F", muted: "#6E947E",
        primary: "#0E7A38", onPrimary: "#FFFFFF", secondary: "#3C7A00",
        tertiary: "#006B7A",
        a1: "#0E7A38", a2: "#3C7A00", a3: "#006B7A", a4: "#0B5C2A",
        a5: "#6B6B00", a6: "#A33B24"
      }
    },
    sakura: {
      label: "Sakura", radius: 28,
      dark: {
        bg: "#1A0F18", bgAlt: "#21131E", surface: "#2A1826",
        surfaceAlt: "#35202F", surfaceHigh: "#452A3D", line: "#5C3A50",
        text: "#FFE9F3", dim: "#D9A8C0", muted: "#A87E93",
        primary: "#FF8FC7", onPrimary: "#2B0016", secondary: "#C49BFF",
        tertiary: "#FFC46B",
        a1: "#FF8FC7", a2: "#C49BFF", a3: "#8FD8FF", a4: "#FFC46B",
        a5: "#FFD08F", a6: "#FF7A8F"
      },
      light: {
        bg: "#FFF6FA", bgAlt: "#FFEDF5", surface: "#FFFFFF",
        surfaceAlt: "#FFF2F8", surfaceHigh: "#FFE3EF", line: "#F2CBDD",
        text: "#2B1220", dim: "#8A4F6B", muted: "#A87E93",
        primary: "#C2185B", onPrimary: "#FFFFFF", secondary: "#6A1FB0",
        tertiary: "#8A5100",
        a1: "#C2185B", a2: "#6A1FB0", a3: "#00607A", a4: "#8A5100",
        a5: "#A83B00", a6: "#A02030"
      }
    },
    abyss: {
      label: "Abyss", radius: 20,
      dark: {
        bg: "#04121A", bgAlt: "#061A24", surface: "#0A2230",
        surfaceAlt: "#0E2C3C", surfaceHigh: "#12394C", line: "#1E5470",
        text: "#E0F7FF", dim: "#8FC4D6", muted: "#5E93A8",
        primary: "#22D3EE", onPrimary: "#00222B", secondary: "#6FB1FF",
        tertiary: "#4ADE80",
        a1: "#22D3EE", a2: "#6FB1FF", a3: "#8FE9FF", a4: "#4ADE80",
        a5: "#FFC46B", a6: "#FF8F7A"
      },
      light: {
        bg: "#EFFAFF", bgAlt: "#E4F4FC", surface: "#FFFFFF",
        surfaceAlt: "#EFF9FF", surfaceHigh: "#DDF1FB", line: "#C3E2EF",
        text: "#06232E", dim: "#3C6B7C", muted: "#6A93A3",
        primary: "#00708C", onPrimary: "#FFFFFF", secondary: "#005FC4",
        tertiary: "#067A35",
        a1: "#00708C", a2: "#005FC4", a3: "#00696B", a4: "#067A35",
        a5: "#8A5100", a6: "#B04020"
      }
    },

    cobalt: {
      label: "Cobalt", radius: 12,
      dark: {
        bg: "#05070F", bgAlt: "#080B16", surface: "#0E1322",
        surfaceAlt: "#141B2E", surfaceHigh: "#1B2440", line: "#2A3350",
        text: "#EDF1FF", dim: "#B6C1E0", muted: "#7D89A8",
        primary: "#3B82F6", onPrimary: "#001A3D", secondary: "#FF6B6B",
        tertiary: "#22D3EE",
        a1: "#3B82F6", a2: "#FF6B6B", a3: "#22D3EE", a4: "#4ADE80",
        a5: "#FFC46B", a6: "#FF7A59"
      },
      light: {
        bg: "#F2F5FD", bgAlt: "#E9EEFA", surface: "#FFFFFF",
        surfaceAlt: "#EEF2FC", surfaceHigh: "#E0E8F8", line: "#C9D4EE",
        text: "#0B1226", dim: "#4C5872", muted: "#7B8698",
        primary: "#1D4ED8", onPrimary: "#FFFFFF", secondary: "#B3261E",
        tertiary: "#00708C",
        a1: "#1D4ED8", a2: "#B3261E", a3: "#00708C", a4: "#1B8A44",
        a5: "#8A5100", a6: "#C2410A"
      }
    },
    ember: {
      label: "Ember", radius: 18,
      dark: {
        bg: "#120D0A", bgAlt: "#171009", surface: "#1E1512",
        surfaceAlt: "#2A1C17", surfaceHigh: "#38251D", line: "#433026",
        text: "#FFF2EC", dim: "#D4C0B5", muted: "#9C877B",
        primary: "#FF8A4C", onPrimary: "#2A0E00", secondary: "#FFC24D",
        tertiary: "#4ADE80",
        a1: "#FF8A4C", a2: "#FFC24D", a3: "#FF7AB6", a4: "#4ADE80",
        a5: "#FFC46B", a6: "#FF6B3D"
      },
      light: {
        bg: "#FDF5F1", bgAlt: "#F8EBE4", surface: "#FFFFFF",
        surfaceAlt: "#FAF0EA", surfaceHigh: "#F2E1D7", line: "#E5D3C8",
        text: "#1F1512", dim: "#6E5A50", muted: "#94807A",
        primary: "#C4471B", onPrimary: "#FFFFFF", secondary: "#8A5100",
        tertiary: "#1B8A44",
        a1: "#C4471B", a2: "#8A5100", a3: "#A3316F", a4: "#1B8A44",
        a5: "#8A5100", a6: "#B33A14"
      }
    },
    moss: {
      label: "Moss", radius: 26,
      dark: {
        bg: "#070F0A", bgAlt: "#0A150E", surface: "#101C14",
        surfaceAlt: "#17281C", surfaceHigh: "#1F3525", line: "#2B4433",
        text: "#EAFBEF", dim: "#B4D6BF", muted: "#7C9C87",
        primary: "#8BE04E", onPrimary: "#0B2100", secondary: "#4ADE80",
        tertiary: "#5EE7FF",
        a1: "#8BE04E", a2: "#4ADE80", a3: "#5EE7FF", a4: "#4ADE80",
        a5: "#FFC46B", a6: "#FF7A59"
      },
      light: {
        bg: "#F3FAF4", bgAlt: "#E9F5EC", surface: "#FFFFFF",
        surfaceAlt: "#F0F9F1", surfaceHigh: "#E0F0E4", line: "#C8DECE",
        text: "#0C1F12", dim: "#476050", muted: "#75907F",
        primary: "#2F7A12", onPrimary: "#FFFFFF", secondary: "#067A35",
        tertiary: "#00708C",
        a1: "#2F7A12", a2: "#067A35", a3: "#00708C", a4: "#1B8A44",
        a5: "#8A5100", a6: "#C2410A"
      }
    },
  };

  var root = document.documentElement;
  var mq = window.matchMedia ? window.matchMedia("(prefers-color-scheme: light)") : null;

  function read(key) {
    try { return localStorage.getItem(key); } catch (e) { return null; }
  }
  function valid(id) {
    return typeof id === "string" && Object.prototype.hasOwnProperty.call(PRESETS, id);
  }
 // Corner radius is part of a preset's identity, so the slider writes to the
 // preset you are looking at — switching presets restores that shape.
  function radiusFor(id) {
    var key = "polyqon-radius:" + (valid(id) ? id : "orbit");
    var v = Number(read(key));
    if (!isFinite(v) || v <= 0) return PRESETS[valid(id) ? id : "orbit"].radius;
    return Math.max(4, Math.min(40, Math.round(v)));
  }
  function setRadius(id, value) {
    var px = Math.max(4, Math.min(40, Math.round(Number(value) || 0)));
    try { localStorage.setItem("polyqon-radius:" + id, String(px)); } catch (e) {}
    apply(current());
    return px;
  }
  function current() {
    var v = read(KEY);
    return valid(v) ? v : "orbit";
  }
 // "light" | "dark" resolved; anything else is read from the saved mode.
  function resolveMode(mode) {
    var m = mode;
    if (m !== "light" && m !== "dark") {
      m = read("polyqon-theme") || "dark";
      if (m !== "light" && m !== "system") m = "dark";
      if (m === "system") m = (mq && mq.matches) ? "light" : "dark";
    }
    return m;
  }
  function palette(id, mode) {
    var p = PRESETS[valid(id) ? id : "orbit"];
    return resolveMode(mode) === "light" ? p.light : p.dark;
  }
  function rgba(hex, a) {
    var r = parseInt(hex.slice(1, 3), 16),
        g = parseInt(hex.slice(3, 5), 16),
        b = parseInt(hex.slice(5, 7), 16);
    return "rgba(" + r + "," + g + "," + b + "," + a + ")";
  }

 /* Paint the active preset. Every setter is an inline custom property on
     <html>, so it beats the stylesheet's :root / [data-theme] blocks and
     repaints everything that reads a token. */
  function apply(id, mode) {
    var key = valid(id) ? id : current();
    var preset = PRESETS[key];
    var dark = resolveMode(mode) !== "light";
    var c = dark ? preset.dark : preset.light;
    var set = function (name, value) { root.style.setProperty(name, value); };

    root.setAttribute("data-preset", key);

 // surfaces
    set("--bg", c.bg);
    set("--bg-top", c.bg);
    set("--bg-bottom", c.bgAlt);
    set("--panel", rgba(c.surface, 0.90));
    set("--panel-alt", rgba(c.surfaceAlt, 0.92));
    set("--panel-top", rgba(c.surface, 0.94));
    set("--panel-bottom", rgba(c.surfaceAlt, 0.92));
    set("--input", rgba(c.surfaceAlt, 0.95));
    set("--chip", rgba(c.surfaceHigh, 0.55));
    set("--header", rgba(c.bg, 0.80));
    set("--popup", rgba(c.surface, 0.98));
    set("--log-bg", rgba(c.bgAlt, 0.60));
    set("--border", c.line);
    set("--switch-off", rgba(c.text, 0.16));
    set("--shadow", dark ? "0 18px 50px rgba(0,0,0,0.42)"
                         : "0 18px 44px rgba(20,30,60,0.10)");
    set("--glow1", rgba(c.primary, dark ? 0.20 : 0.16));
    set("--glow2", rgba(c.secondary, dark ? 0.14 : 0.10));

 // ink
    set("--text", c.text);
    set("--dim", c.dim);

 // family accents — a1..a6, same order as the desktop accentFor
    set("--green", c.a4);
    set("--lava", c.a6);
    set("--amber", c.a5);
    set("--purple", c.a2);
    set("--accent-2", c.secondary);
    set("--on-accent", c.onPrimary);
    set("--p-a1", c.a1);
    set("--p-a2", c.a2);
    set("--p-a3", c.a3);
    set("--p-a4", c.a4);
    set("--p-a5", c.a5);
    set("--p-a6", c.a6);

 // A picked accent colour is a refinement of the preset (the desktop
 // "scheme"); only fall back to the preset's primary when none is saved.
    if (!read("polyqon-accent")) {
      set("--accent", c.primary);
      set("--accent-soft", rgba(c.primary, 0.18));
      set("--grad", "linear-gradient(135deg, " + c.primary + ", " + c.secondary + ")");
    }

 // geometry — the radius is part of the theme, on the web scale the app
 // already uses (24 / 20 / 16 / 12 for Orbit).
    var radius = radiusFor(key);
    var lg = Math.min(radius, Math.max(10, Math.round(radius * 0.833)));
    var md = Math.max(8, Math.min(lg, Math.round(radius * 0.667)));
    var sm = Math.max(8, Math.min(md, Math.round(radius * 0.5)));
    set("--radius-xl", radius + "px");
    set("--radius-lg", lg + "px");
    set("--radius-md", md + "px");
    set("--r-xl", radius + "px");
    set("--r-lg", lg + "px");
    set("--r-md", md + "px");
    set("--r-sm", sm + "px");

    var mt = document.querySelector('meta[name="theme-color"]');
    if (mt) mt.setAttribute("content", c.bg);
  }

  window.PolyQonPresets = {
    key: KEY,
    order: ORDER.slice(),
    presets: PRESETS,
    labels: ORDER.map(function (id) { return PRESETS[id].label; }),
    valid: valid,
    current: current,
    radius: radiusFor,
    setRadius: setRadius,
    palette: palette,
    apply: apply
  };
})();
