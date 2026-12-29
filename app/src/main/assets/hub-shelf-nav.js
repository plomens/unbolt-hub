// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

/* Adds the Design packs row to the site's rail, but only inside Hub.
 *
 * The site's own site.js is copied verbatim from the site repo on every build, so an edit
 * there would be overwritten (and would leak a Hub-only page into the public site). This
 * runs after each page finishes loading, keeps the row inside the Projects group, and does
 * nothing when the HubPacks bridge is absent — i.e. on the real website.
 */
(function () {
  'use strict';

  if (!window.HubPacks) return;
  if (document.querySelector('a[data-dock="packs"]')) return;

  var dock = document.getElementById('dock');
  if (!dock) return;

  var row = document.createElement('a');
  row.setAttribute('data-dock', 'packs');
  row.setAttribute('href', '/packs/index.html');
  row.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true">' +
    '<path d="M12 3 4 8l8 5 8-5-8-5z"/>' +
    '<path d="M4 12l8 5 8-5"/>' +
    '<path d="M4 16l8 5 8-5"/></svg>' +
    '<span class="dock-label">Design packs</span>';

  // Stay next to Journeys so the row lands in Projects rather than after the reference list.
  var after = dock.querySelector('a[data-dock="journeys"]') ||
    dock.querySelector('a[data-dock="fold6"]') ||
    dock.querySelector('.dock-sec');
  if (after && after.parentNode === dock) dock.insertBefore(row, after.nextSibling);
  else dock.appendChild(row);

  // The rail is a drawer; in this WebView its rows highlight but do not navigate (the same is
  // true of the built-in rows, so it is not specific to this one). The start-grid cards do
  // navigate, so the shelf also gets a card there — one tap from the home page.
  var grid = document.querySelectorAll('.start-grid');
  var target = grid.length > 1 ? grid[grid.length - 1] : grid[0];
  if (target && !target.querySelector('a[href^="/packs"], a[href^="packs"]')) {
    var card = document.createElement('a');
    card.className = 'start-card';
    card.setAttribute('href', '/packs/index.html');
    card.innerHTML = '<span class="start-n">09</span> <span class="start-t">Design packs</span> ' +
      '<span class="start-d">Browse the packs on this phone and install one into a host app.</span>';
    target.appendChild(card);
  }
})();
