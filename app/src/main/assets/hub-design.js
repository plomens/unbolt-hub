// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

/*
 * Applied to the bundled site after each page load (see SiteFragment), so Hub can wear an
 * installed Unbolt Design Pack.
 *
 * Hub renders the real site, and the site is styled from CSS custom properties. So the applier is
 * deliberately tiny: map the pack's tokens onto the variables the stylesheet already reads, and
 * mark the document. Everything else — surfaces, cards, borders, type — follows from the CSS.
 *
 * Developer mode gates it, the pack never supplies code, and with no pack the document is left
 * exactly as the site shipped it.
 */
(function () {
  'use strict';

  var MAP = {
    bg: ['--bg', '--bg2'],
    surface: ['--panel'],
    surface_alt: ['--card-2'],
    line: ['--border', '--border2'],
    text: ['--text'],
    dim: ['--dim'],
    primary: ['--blue'],
    secondary: ['--cyan'],
    tertiary: ['--green']
  };

  var HEX = /^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$/;

  function resolve(tokens, value) {
    if (typeof value !== 'string') return null;
    if (value.charAt(0) === '@') {
      var t = tokens[value.slice(1)];
      return typeof t === 'string' && HEX.test(t) ? t : null;
    }
    return HEX.test(value) ? value : null;
  }

  function clear() {
    var s = document.documentElement.style;
    Object.keys(MAP).forEach(function (k) {
      MAP[k].forEach(function (v) { s.removeProperty(v); });
    });
    document.documentElement.removeAttribute('data-hub-pack');
  }

  function apply() {
    var bridge = window.HubDesign;
    if (!bridge || typeof bridge.devMode !== 'function') return false;
    if (!bridge.devMode()) { clear(); return false; }

    var raw = '';
    try { raw = bridge.activePack ? bridge.activePack() : ''; } catch (e) { raw = ''; }
    if (!raw) { clear(); return false; }

    var pack;
    try { pack = JSON.parse(raw); } catch (e) { clear(); return false; }
    if (!pack || pack.schema !== 'ubpack/1' || !pack.tokens) { clear(); return false; }

    var s = document.documentElement.style;
    var applied = 0;
    Object.keys(MAP).forEach(function (token) {
      var colour = resolve(pack.tokens, pack.tokens[token]);
      if (!colour) return;
      MAP[token].forEach(function (name) { s.setProperty(name, colour); });
      applied++;
    });
    if (!applied) { clear(); return false; }

    // The site paints its shell with literals (body #05070D, banner gradients), so setting the
    // token table alone changes nothing visible. Paint the shell surfaces from the pack too —
    // inline, so no stylesheet rule can outrank it, and only while a pack is active.
    paintShell(pack);

    document.documentElement.setAttribute('data-hub-pack', pack.id || 'custom');

  function paintShell(pack) {
    var t = pack.tokens || {};
    var bg = resolve(t, t.bg);
    var panel = resolve(t, t.surface);
    var line = resolve(t, t.line);
    var primary = resolve(t, t.primary);
    var secondary = resolve(t, t.secondary);
    var text = resolve(t, t.text);
    if (!bg && !panel) return;

    var body = document.body;
    if (body && bg) body.style.setProperty('background-color', bg, 'important');

    // The banner cards are painted by their inner link, not by the section around them:
    // A.rb-link carries rgba(13,18,28,.78) plus its own radial gradient.
    var links = document.querySelectorAll('.rb-link');
    for (var li = 0; li < links.length; li++) {
      if (panel) links[li].style.setProperty('background-color', hexAlpha(panel, 0.88), 'important');
      if (primary) {
        links[li].style.setProperty('background-image',
          'radial-gradient(80% 140% at 0% 0%, ' + hexAlpha(primary, 0.20) + ', transparent 62%)',
          'important');
      }
      if (line) links[li].style.setProperty('border-color', hexAlpha(line, 0.5), 'important');
    }

    var panels = document.querySelectorAll(
      '.release-banner, .news-banner, .start-card, .family-tile, .wiki-banner .wiki-banner-in, footer.footer'
    );
    for (var i = 0; i < panels.length; i++) {
      var el = panels[i];
      if (panel) {
        if (primary && secondary) {
          el.style.setProperty('background-image',
            'linear-gradient(135deg, ' + hexAlpha(primary, 0.14) + ', ' + hexAlpha(secondary, 0.07) + '), none',
            'important');
        }
        el.style.setProperty('background-color', panel, 'important');
      }
      if (line) el.style.setProperty('border-color', line, 'important');
      if (text) el.style.setProperty('color', text, 'important');
    }
  }

  function hexAlpha(hex, a) {
    var v = hex.replace('#', '');
    if (v.length === 8) v = v.slice(2);
    var r = parseInt(v.slice(0, 2), 16), g = parseInt(v.slice(2, 4), 16), b = parseInt(v.slice(4, 6), 16);
    return 'rgba(' + r + ',' + g + ',' + b + ',' + a + ')';
  }

    if (window.console && console.log) {
      console.log('hub-design: pack=' + (pack.id || '') + ' tokens=' + applied);
    }
    return true;
  }

  window.hubDesign = { apply: apply, clear: clear };

  // The site's own theme script writes the same variables inline when it boots, and again when
  // the theme is switched, so a single pass at page-finish loses. Re-assert on a slow tick; the
  // pass is idempotent and does nothing at all when dev mode is off or no pack is installed.
  apply();
  setInterval(apply, 1200);
})();
