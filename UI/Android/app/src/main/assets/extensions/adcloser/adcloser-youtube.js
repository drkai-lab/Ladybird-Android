/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

// Ladybird Ad Closer — YouTube feed companion script.
//
// The main Ad Closer script stays off YouTube entirely (Antike owns
// the player, including its per-channel support mode), and Antike
// itself never hides elements by design. That left one surface
// uncovered: the ads YouTube renders as if they were videos in the
// home feed, search results and channel pages. This script covers
// only that surface, and only cosmetically: a stylesheet hides the
// known ad renderer elements (desktop ytd-* and mobile ytm-*). It
// never clicks anything, never touches the player, and never runs
// anywhere but YouTube.
(function () {
  "use strict";

  var AD_RENDERERS = [
    // Feed / search promoted videos and ad slots
    "ytd-ad-slot-renderer",
    "ytd-in-feed-ad-layout-renderer",
    "ytd-promoted-sparkles-web-renderer",
    "ytd-promoted-sparkles-text-search-renderer",
    "ytd-promoted-video-renderer",
    "ytd-search-pyv-renderer",
    "ytm-ad-slot-renderer",
    "ytm-in-feed-ad-layout-renderer",
    "ytm-promoted-sparkles-web-renderer",
    "ytm-promoted-sparkles-text-search-renderer",
    "ytm-promoted-video-renderer",
    "ytm-search-pyv-renderer",
    // Home-page masthead ads
    "ytd-masthead-ad-renderer",
    "ytm-masthead-ad-renderer",
    "#masthead-ad",
    // Watch-page companion ads
    "ytd-companion-ad-renderer",
    "ytd-action-companion-ad-renderer",
    "ytd-player-legacy-desktop-watch-ads-renderer",
    "ytm-companion-ad-renderer",
    // Promo banners (Premium upsell bars and the like)
    "ytd-banner-promo-renderer",
    "ytd-mealbar-promo-renderer",
    "ytm-banner-promo-renderer",
    "ytm-mealbar-promo-renderer",
    // Feed wrappers left behind around a hidden ad slot
    "ytd-rich-item-renderer:has(> ytd-ad-slot-renderer)",
    "ytd-rich-shelf-renderer:has(> ytd-ad-slot-renderer)"
  ];

  var style = document.createElement("style");
  style.id = "ladybird-adcloser-youtube";
  style.textContent =
    AD_RENDERERS.join(",\n") + " {\n  display: none !important;\n}";

  function inject() {
    var root = document.documentElement || document.head;
    if (root && !document.getElementById(style.id)) {
      root.appendChild(style);
    }
  }

  // document_start: the root element may not exist yet on the
  // first tick, so retry until it does, and re-check on DOM ready
  // in case the page replaced it.
  inject();
  if (!document.getElementById(style.id)) {
    var timer = setInterval(function () {
      inject();
      if (document.getElementById(style.id)) clearInterval(timer);
    }, 50);
    setTimeout(function () { clearInterval(timer); }, 3000);
  }
  document.addEventListener("DOMContentLoaded", inject);
})();
