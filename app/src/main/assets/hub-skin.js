/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright 2026, Unbolt Inc.
 *
 * Hub-only: makes the embedded site follow the app's light/dark mode.
 * The site is dark-first by design; in light mode it switches to its own
 * paper skin (light.css). SiteFragment sets window.__hubSkin to "light" or
 * "dark" and injects this file after every page load.
 */
(function () {
  "use strict";
  var want = window.__hubSkin === "light" ? "paper" : "";
  var root = document.documentElement;
  // The bundled pages are rewritten to relative URLs, so the light stylesheet
  // is addressed relative to this page's depth inside /android_asset/site/.
  var base = "/android_asset/site/";
  var path = location.pathname || "";
  var prefix = "";
  if (path.indexOf(base) === 0) {
    var rel = path.slice(base.length);
    var dirs = (rel.match(/\//g) || []).length;
    for (var i = 0; i < dirs; i++) prefix += "../";
  }
  var link = document.querySelector('link[data-unbolt-light]');
  if (want) {
    root.setAttribute("data-skin", want);
    if (!link) {
      link = document.createElement("link");
      link.rel = "stylesheet";
      link.href = prefix + "assets/light.css";
      link.setAttribute("data-unbolt-light", "1");
      (document.head || root).appendChild(link);
    }
    link.media = "all";
  } else {
    if (root.getAttribute("data-skin") === "paper") root.removeAttribute("data-skin");
    if (link) link.media = "not all";
  }
})();
