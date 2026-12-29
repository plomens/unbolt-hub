// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
//
// Appearance page for Unbolt Hub. The markup and the styling are PolyQon's own
// Appearance tab, copied rather than imitated; only the App
// icon card differs, because it has to show Hub's launcher icons. Every control
// writes through window.HubAppearance, which is the native prefs bridge.

(function () {
  "use strict";

  var bridge = window.HubAppearance || null;
  function call(name) {
    var args = Array.prototype.slice.call(arguments, 1);
    if (!bridge || typeof bridge[name] !== "function") return null;
    try { return bridge[name].apply(bridge, args); } catch (e) { return null; }
  }

  var state = {};
  try { state = JSON.parse(call("state") || "{}") || {}; } catch (e) { state = {}; }

  // ---------------------------------------------------------------- app icons
  var ICONS = [
    { id: "original", name: "Original", img: "icons/ic_original.png" },
    { id: "mint",     name: "Mint",     img: "icons/ic_mint.png" },
    { id: "lava",     name: "Lava",     img: "icons/ic_lava.png" },
    { id: "mono",     name: "Mono",     img: "icons/ic_mono.png" }
  ];

  function renderIcons() {
    var host = document.getElementById("appIconPicks");
    if (!host) return;
    var active = state.icon || "original";
    host.innerHTML = "";
    ICONS.forEach(function (v) {
      var b = document.createElement("button");
      b.type = "button";
      b.className = "icon-pick" + (v.id === active ? " on" : "");
      b.innerHTML = '<img class="sw" src="' + v.img + '" alt="" width="48" height="48">' +
        '<span class="nm">' + v.name + '</span>' +
        '<span class="st">' + (v.id === active ? "ACTIVE" : "TAP TO USE") + '</span>';
      b.addEventListener("click", function () {
        state.icon = v.id;
        call("setIcon", v.id);
        renderIcons();
      });
      host.appendChild(b);
    });
  }

  // ------------------------------------------------------------------- themes
  var P = window.PolyQonPresets;

  function currentPreset() {
    return state.preset && P.valid(state.preset) ? state.preset : "orbit";
  }

  function renderPresetTiles() {
    var host = document.getElementById("presetTiles");
    if (!host || !P) return;
    var cur = currentPreset();
    var mode = state.night ? "dark" : "light";
    // Paint the page itself with the active preset so it matches the shell in
    // both modes instead of staying on the static dark token projection.
    if (P.apply) P.apply(cur, mode);
    var html = "";
    P.order.forEach(function (id) {
      var theme = P.presets[id];
      var pal = P.palette(id, mode);
      var dots = [pal.a1, pal.a2, pal.a3, pal.a4, pal.a5, pal.a6].map(function (c) {
        return '<i class="pt-dot" style="background:' + c + '"></i>';
      }).join("");
      html += '<button type="button" class="preset-tile" data-preset="' + id + '"' +
        ' aria-pressed="' + (id === cur) + '" aria-label="' + theme.label + ' theme"' +
        ' style="--pt-bg:' + pal.bg + ';--pt-line:' + pal.line + '">' +
        '<span class="pt-swatch">' + dots + '</span>' +
        '<span class="pt-name">' + theme.label + '</span>' +
        (id === cur ? '<span class="pt-tick">✓</span>' : '') +
        '</button>';
    });
    host.innerHTML = html;
    Array.prototype.forEach.call(host.querySelectorAll(".preset-tile"), function (tile) {
      tile.addEventListener("click", function () {
        state.preset = tile.getAttribute("data-preset");
        call("setPreset", state.preset);
        renderPresetTiles();
        bindRadius();
      });
    });
    bindRadius();
  }

  // ------------------------------------------------------------------- radius
  function bindRadius() {
    var input = document.getElementById("presetRadius");
    var out = document.getElementById("presetRadiusVal");
    if (!input || !P) return;
    var id = currentPreset();
    function sync() {
      var px = (state.corner && state.corner[id]) || P.radius(id);
      input.value = px;
      if (out) out.textContent = px + " px";
    }
    if (!input._bound) {
      input.addEventListener("input", function () {
        var px = parseInt(input.value, 10) || 0;
        state.corner = state.corner || {};
        state.corner[currentPreset()] = px;
        if (out) out.textContent = px + " px";
        call("setCorner", currentPreset(), String(px));
      });
      input._bound = true;
    }
    sync();
  }

  // ------------------------------------------------------------------ accents
  function accentList() {
    return (state.accents && state.accents.length) ? state.accents : [];
  }

  function renderAccents() {
    var host = document.getElementById("accents");
    if (!host) return;
    var list = accentList();
    if (!list.length) return;
    host.innerHTML = "";
    list.forEach(function (a) {
      var b = document.createElement("button");
      b.type = "button";
      b.className = "accent-dot";
      b.setAttribute("data-id", a.id);
      var name = a.id === "preset" ? "Theme" : a.id.charAt(0).toUpperCase() + a.id.slice(1);
      b.setAttribute("aria-label", name + " accent");
      b.style.background = a.hex;
      host.appendChild(b);
    });
  }

  function paintAccents() {
    var dots = document.querySelectorAll(".accent-dot");
    var wanted = state.accent || "preset";
    for (var i = 0; i < dots.length; i++) {
      var sel = dots[i].getAttribute("data-id") === wanted;
      dots[i].classList.toggle("on", sel);
      dots[i].setAttribute("aria-pressed", sel ? "true" : "false");
    }
    var list = accentList();
    for (var j = 0; j < list.length; j++) {
      if (list[j].id === wanted) {
        document.documentElement.style.setProperty("--accent", list[j].hex);
      }
    }
  }

  function bindAccents() {
    var host = document.getElementById("accents");
    renderAccents();
    if (host) {
      host.addEventListener("click", function (ev) {
        var dot = ev.target && ev.target.closest ? ev.target.closest(".accent-dot") : null;
        if (!dot) return;
        state.accent = dot.getAttribute("data-id");
        call("setAccent", state.accent);
        paintAccents();
      });
    }
    paintAccents();
  }

  // ------------------------------------------------------------------- motion
  function bindMotion() {
    var sel = document.getElementById("motionProfile");
    if (!sel) return;
    sel.value = state.motion || "auto";
    sel.addEventListener("change", function () {
      state.motion = sel.value;
      call("setMotion", sel.value);
    });
  }

  // ------------------------------------------------------------ apply / reset
  function bindActions() {
    var apply = document.querySelector('[data-pq-apply="appearance"]');
    var reset = document.querySelector('[data-pq-reset="appearance"]');
    if (apply) apply.addEventListener("click", function () { call("apply"); });
    if (reset) reset.addEventListener("click", function () {
      call("reset");
      try { state = JSON.parse(call("state") || "{}") || {}; } catch (e) { state = {}; }
      renderIcons();
      renderPresetTiles();
      bindRadius();
      bindMotion();
      paintAccents();
    });
  }

  document.addEventListener("DOMContentLoaded", function () {
    renderIcons();
    renderPresetTiles();
    bindAccents();
    bindMotion();
    bindActions();
  });
})();
