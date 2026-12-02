/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

// Ladybird Ad Closer: many ads are not blocked outright but show a
// manual close (x) or skip button drawn in JS/HTML. This content
// script clicks those buttons automatically.
//
// Safety rules (a wrong click is worse than a missed ad):
// - This script stays off YouTube entirely (Antike owns the player, including its
//   per-channel support mode).
// - Known-selector matches are clicked directly; text-based matches
//   additionally require an ad-looking ancestor, must be small, must
//   be visible, and each element is clicked at most once.
(function () {
  "use strict";

  var KNOWN_SELECTORS = [
    // Google IMA SDK (video ads in many players)
    ".videoAdUiSkipButton",
    ".videoAdUiCloseButton",
    // Common ad close/skip controls
    "[aria-label='Close ad']",
    "[aria-label='Close Ad']",
    "[aria-label='広告を閉じる']",
    "[aria-label='Skip Ad']",
    "[aria-label='広告をスキップ']",
    ".ad-close-btn",
    ".ad-close-button",
    ".ads-close-button",
    ".close-ad-btn",
    ".ad-skip-button",
    ".skip-ad-button"
  ];

  var CLOSE_TEXTS = ["×", "✕", "✖", "閉じる", "広告を閉じる", "Close", "Close ad", "CLOSE"];
  var SKIP_TEXTS = ["スキップ", "広告をスキップ", "Skip", "Skip Ad", "Skip ad", "SKIP AD"];
  var MINIMIZE_TEXTS = ["−", "－", "最小化", "Minimize", "MINIMIZE", "Collapse", "折りたたむ"];
  var AD_CONTEXT = /ad[-_\s]?($|container|wrapper|module|banner|slot|frame|box|area|content|holder|stage|unit|view)|ad[-_][0-9]|gpt[-_]?ad|yads|sponsor|banner|promo|advert/i;
  var AD_IFRAME_SRC = /googlesyndication|doubleclick|googleadservices|amazon-adsystem|adnxs|adsrvr|taboola|outbrain|mgid|propellerads|adcash|popads|yimg|yads|geniee|microad|imobile|adstir|fluct|criteo|pubmatic|rubiconproject|openx|logly|popin|teads|triplelift|indexexchange|sharethrough|smartadserver|adform|zucks|amoad|adgeneration/i;

  // Tier 5: ad units that are neither closable nor (reliably)
  // iframes — Google AdSense units and Google Ad Manager (GPT)
  // slots are plain elements in the page, filled by script. They
  // exist only to hold ads, so a stylesheet hides them outright,
  // before and after they are filled. GIGAZINE is the site that
  // showed the gap: AdSense + GPT slots + its own house-ad area.
  var UNIT_CSS = [
    "ins.adsbygoogle",
    "div[id^='div-gpt-ad']",
    "div[id^='google_ads_']",
    "iframe[id^='google_ads_']",
    "div[data-google-query-id]",
    ".gpt-ad"
  ];
  var SITE_CSS = {
    "gigazine.net": ["#houseads-area"]
  };

  function installUnitCss() {
    try {
      var selectors = UNIT_CSS.slice();
      var host = window.location.hostname || "";
      for (var domain in SITE_CSS) {
        if (host === domain || host.slice(-(domain.length + 1)) === "." + domain) {
          selectors = selectors.concat(SITE_CSS[domain]);
        }
      }
      var style = document.createElement("style");
      style.id = "ladybird-adcloser-units";
      style.textContent = selectors.join(",\n") +
        " { display: none !important; }";
      (document.head || document.documentElement).appendChild(style);
    } catch (e) {}
  }
  installUnitCss();

  var clicked = new WeakSet();

  function isVisible(el) {
    if (!el.getClientRects || el.getClientRects().length === 0) return false;
    var style = window.getComputedStyle(el);
    return style.display !== "none" && style.visibility !== "hidden";
  }

  function hasAdContext(el) {
    var node = el;
    for (var depth = 0; depth < 6 && node; depth++) {
      var marker = ((node.id || "") + " " + (node.className && node.className.baseVal !== undefined ? node.className.baseVal : node.className || "")).toString();
      if (AD_CONTEXT.test(marker)) return true;
      node = node.parentElement;
    }
    return false;
  }

  function tryClick(el, maxWidth, maxHeight) {
    if (!el || clicked.has(el) || !isVisible(el)) return false;
    var rect = el.getBoundingClientRect();
    if (rect.width === 0 || rect.width > maxWidth || rect.height > maxHeight) return false;
    clicked.add(el);
    try {
      el.click();
      return true;
    } catch (e) {
      return false;
    }
  }

  function scan() {
    try {
      var i, nodes;
      // Tier 1: known selectors.
      for (i = 0; i < KNOWN_SELECTORS.length; i++) {
        nodes = document.querySelectorAll(KNOWN_SELECTORS[i]);
        for (var j = 0; j < nodes.length; j++) {
          tryClick(nodes[j], 320, 120);
        }
      }
      // Tier 2: text-labelled controls inside an ad-looking container.
      nodes = document.querySelectorAll("button, a, [role='button'], input[type='button']");
      for (i = 0; i < nodes.length; i++) {
        var el = nodes[i];
        if (clicked.has(el)) continue;
        var label = (el.getAttribute("aria-label") || el.title || el.textContent || "").trim();
        if (!label || label.length > 20) continue;
        var isClose = CLOSE_TEXTS.indexOf(label) !== -1;
        var isSkip = !isClose && SKIP_TEXTS.indexOf(label) !== -1;
        if (!isClose && !isSkip) continue;
        if (!hasAdContext(el)) continue;
        tryClick(el, isSkip ? 320 : 140, isSkip ? 100 : 140);
      }
      scanStickyAds();
      scanAdIframes();
    } catch (e) {
      // A hostile page must never break the scanner loop.
    }
  }

  // Tier 4: the ad iframes themselves, wherever they sit. In-page
  // rectangles (Yahoo News and friends serve them from yimg/yads)
  // and the fixed bars glued to the top or bottom of the screen
  // both start life as an iframe from an ad network. Hide the
  // iframe, then climb to the wrapper that exists only to hold it —
  // a wrapper counts as ad-only when it carries an ad marker, or
  // when it holds nothing but the frame and a sliver of text.
  function scanAdIframes() {
    var frames = document.querySelectorAll("iframe");
    for (var i = 0; i < frames.length; i++) {
      var frame = frames[i];
      if (!AD_IFRAME_SRC.test(frame.src || frame.getAttribute("src") || "")) continue;
      hideElement(frame);
      var fixed = fixedAncestor(frame, 6);
      if (fixed && containsAdEvidence(fixed)) hideElement(fixed);
      var node = frame.parentElement;
      for (var depth = 0; depth < 4 && node; depth++) {
        if (node === document.body || node === document.documentElement) break;
        var text = (node.textContent || "").trim();
        var adOnly = AD_CONTEXT.test(markerOf(node)) ||
          (node.querySelectorAll("iframe").length >= 1 && text.length < 40 &&
            node.children.length <= 3);
        if (!adOnly) break;
        hideElement(node);
        node = node.parentElement;
      }
    }
  }

  // Tier 3: ban "minimize-only" and other sticky ads. Some floating
  // ads cannot be closed at all — the only control shrinks them into
  // a corner where they keep following the user. Those are removed
  // outright, as are fixed/sticky containers with clear ad evidence.
  function hideElement(el) {
    try {
      el.style.setProperty("display", "none", "important");
    } catch (e) {}
  }

  function markerOf(el) {
    return ((el.id || "") + " " + (typeof el.className === "string" ? el.className : "")).toString();
  }

  function containsAdEvidence(el) {
    if (AD_CONTEXT.test(markerOf(el))) return true;
    if (!el.querySelectorAll) return false;
    var frames = el.querySelectorAll("iframe");
    for (var i = 0; i < frames.length; i++) {
      if (AD_IFRAME_SRC.test(frames[i].src || "")) return true;
    }
    return !!el.querySelector("ins.adsbygoogle, [data-ad-slot], [data-ad-client]");
  }

  function fixedAncestor(el, maxDepth) {
    var node = el;
    for (var depth = 0; depth < maxDepth && node; depth++) {
      var position = window.getComputedStyle(node).position;
      if (position === "fixed" || position === "sticky") return node;
      node = node.parentElement;
    }
    return null;
  }

  function scanStickyAds() {
    // (a) Fixed/sticky containers carrying ad evidence.
    var candidates = document.querySelectorAll(
      "iframe, [id*='ad'], [class*='ad'], [id*='sponsor'], [class*='sponsor'], [id*='banner'], [class*='banner']"
    );
    if (candidates.length <= 400) {
      for (var i = 0; i < candidates.length; i++) {
        var el = candidates[i];
        var style = window.getComputedStyle(el);
        if (style.position !== "fixed" && style.position !== "sticky") continue;
        var rect = el.getBoundingClientRect();
        if (rect.width < 60 || rect.height < 40) continue;
        if (rect.height > window.innerHeight * 0.6) continue;
        if (containsAdEvidence(el)) hideElement(el);
      }
    }
    // (b) Floating video boxes whose only control is minimize (no
    // close): the user can never dismiss them, so they are banned.
    var videos = document.querySelectorAll("video");
    for (var v = 0; v < videos.length; v++) {
      var box = fixedAncestor(videos[v], 6);
      if (!box || !box.querySelectorAll) continue;
      var buttons = box.querySelectorAll("button, a, [role='button']");
      var hasMinimize = false;
      var hasClose = false;
      for (var b = 0; b < buttons.length; b++) {
        var label = (buttons[b].getAttribute("aria-label") || buttons[b].title || buttons[b].textContent || "").trim();
        if (MINIMIZE_TEXTS.indexOf(label) !== -1) hasMinimize = true;
        if (CLOSE_TEXTS.indexOf(label) !== -1) hasClose = true;
      }
      if (hasMinimize && !hasClose) hideElement(box);
    }
  }

  var scheduled = false;
  function schedule() {
    if (scheduled) return;
    scheduled = true;
    window.setTimeout(function () {
      scheduled = false;
      scan();
    }, 400);
  }

  new MutationObserver(schedule).observe(document.documentElement, {
    childList: true,
    subtree: true,
    attributes: true,
    attributeFilter: ["style", "class"]
  });
  window.setInterval(scan, 2000);
  scan();
})();
