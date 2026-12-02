/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

// Ladybird Cookie Hider: cookie consent banners and dialogs are
// never shown. Two layers:
//
// 1. A stylesheet, injected at document_start, hides the banners of
//    every major consent framework by their known selectors (the
//    same approach as the EasyList Cookie / "I don't care about
//    cookies" rule sets).
// 2. A sweep that catches the rest — mostly hand-rolled site banners
//    and Japanese sites: a fixed/sticky overlay whose own text talks
//    about cookies and that carries a button is a consent notice,
//    whatever its class names are.
//
// The sweep stays conservative on purpose: the element must mention
// cookies in its visible text, must be an overlay (fixed/sticky),
// and must not contain form inputs, so settings pages and login
// walls are left alone. Known-framework selectors from layer 1 are
// hidden unconditionally, including their settings dialogs.
(function () {
  "use strict";

  var KNOWN_SELECTORS = [
    // OneTrust
    "#onetrust-banner-sdk", "#onetrust-consent-sdk", "#ot-sdk-btn-floating",
    ".onetrust-pc-dark-filter", "#ot-pc-content", ".ot-overlay",
    // Cookiebot
    "#CybotCookiebotDialog", "#CybotCookiebotDialogBodyUnderlay",
    "#CybotCookiebotDialogBodyLevelButtonSliderWrapper",
    // Quantcast / TCF
    ".qc-cmp2-container", "#qc-cmp2-ui", ".qc-cmp-showing", "#qcCmpButtons",
    // TrustArc
    "#truste-consent-track", ".truste_overlay", ".truste_box_overlay",
    "#truste-consent-content", ".truste-consent",
    // Didomi
    "#didomi-host", ".didomi-popup-backdrop", "#didomi-notice",
    ".didomi-consent-popup-backdrop",
    // Sourcepoint
    ".sp_message_container", "[id^='sp_message_container']",
    ".sp-message-open", "#sp-ccpa-banner",
    // Usercentrics
    "#usercentrics-root", "#usercentrics-cmp-ui",
    // Osano
    ".osano-cm-window", ".osano-cm-dialog", ".osano-cm-button",
    // Klaro
    "#klaro", ".klaro .cookie-modal", ".klaro .cookie-notice",
    // CookieYes / GDPR Cookie Consent (WordPress)
    ".cky-consent-container", ".cky-overlay", ".cky-modal",
    "#cookie-law-info-bar", ".cli-modal-backdrop", "#cliSettingsPopup",
    // Complianz
    "#cmplz-cookiebanner-container", ".cmplz-cookiebanner",
    "#complianz-gdpr-ccpa",
    // Iubenda
    ".iubenda-cs-container", "#iubenda-cs-banner", ".iubenda-cs-overlay",
    // Google Funding Choices
    ".fc-consent-root", ".fc-dialog-overlay", ".fc-monetization-dialog",
    ".fc-messages-container",
    // Tealium / Crownpeak (Evidon)
    "#__tealiumGDPRecModal", ".privacy_prompt", "#consent_blackbar",
    "#_evidon_banner", ".evidon-banner",
    // cookieconsent (Insites/Osano JS library)
    ".cc-window", ".cc-banner", ".cc-overlay", ".cc-revoke",
    // Axeptio / tarteaucitron
    "#axeptio_overlay", ".axeptio_overlay", "#tarteaucitronRoot",
    "#tarteaucitronAlertBig", "#tarteaucitronBack",
    // Moove GDPR (WordPress)
    "#moove_gdpr_cookie_info_bar", "#moove_gdpr_save_popup_button",
    // Piwik PRO
    "#ppms_cm_agreement", ".ppms_cm_popup_overlay", "#ppms_cm_privacy_settings",
    // Segment consent manager
    "#consent-manager", ".consent-manager",
    // Generic banner/consent naming used by countless sites
    "[id='cookie-banner']", "[id='cookieBanner']", "[id='cookie-notice']",
    "[id='cookieNotice']", "[id='cookie-consent']", "[id='cookieConsent']",
    "[id='cookie-bar']", "[id='cookiebar']", "[id='cookie-popup']",
    "[id='cookie-modal']", "[id='cookie-wall']", "[id='gdpr-banner']",
    "[id='gdpr-consent']", "[id='consent-banner']", "[id='consentBanner']",
    "[id='consent-popup']", "[id='privacy-banner']",
    "[class~='cookie-banner']", "[class~='cookie-consent']",
    "[class~='cookie-notice']", "[class~='cookie-popup']",
    "[class~='cookie-bar']", "[class~='consent-banner']",
    "[class~='consent-popup']", "[class~='gdpr-banner']",
    "[class*='cookie-banner' i]", "[class*='cookie-consent' i]",
    "[class*='cookie-notice' i]", "[class*='cookie-popup' i]",
    "[class*='consent-banner' i]", "[class*='consent-popup' i]",
    "[class*='consent-modal' i]", "[class*='gdpr-banner' i]",
    "[id*='cookie-banner' i]", "[id*='cookie-consent' i]",
    "[id*='cookie-notice' i]", "[id*='cookie-popup' i]",
    "[id*='consent-banner' i]", "[id*='consent-popup' i]"
  ];

  var css = KNOWN_SELECTORS.join(",\n") +
    " {\n  display: none !important;\n  visibility: hidden !important;\n" +
    "  opacity: 0 !important;\n  pointer-events: none !important;\n}";

  function injectStyle() {
    var root = document.documentElement;
    if (!root) return false;
    if (document.getElementById("ladybird-cookiehide-style")) return true;
    var style = document.createElement("style");
    style.id = "ladybird-cookiehide-style";
    style.textContent = css;
    root.appendChild(style);
    return true;
  }

  // document_start can beat even <html>'s children; retry until the
  // style lands.
  if (!injectStyle()) {
    var styleTimer = window.setInterval(function () {
      if (injectStyle()) window.clearInterval(styleTimer);
    }, 10);
    window.setTimeout(function () { window.clearInterval(styleTimer); }, 2000);
  }

  var COOKIE_WORDS = /cookie|クッキー|쿠키/i;
  var IFRAME_SRC = /consent|cookiebot|onetrust|trustarc|fundingchoices|gdpr|privacy.*(manager|consent)/i;
  var hiddenCount = 0;

  function hideElement(el) {
    if (el.dataset && el.dataset.ladybirdCookiehide) return;
    try {
      el.style.setProperty("display", "none", "important");
      el.style.setProperty("visibility", "hidden", "important");
      if (el.dataset) el.dataset.ladybirdCookiehide = "1";
      hiddenCount++;
    } catch (e) { /* detached node */ }
  }

  function unlockScroll() {
    // Consent walls often freeze the page behind them. Once one is
    // hidden, give the page its scroll back.
    [document.documentElement, document.body].forEach(function (node) {
      if (!node) return;
      var style = window.getComputedStyle(node);
      if (style.overflow === "hidden" || style.overflowY === "hidden") {
        node.style.setProperty("overflow", "auto", "important");
        node.style.setProperty("overflow-y", "auto", "important");
      }
    });
  }

  function looksLikeConsentOverlay(el) {
    if (!el || el.nodeType !== 1) return false;
    if (el === document.body || el === document.documentElement) return false;
    if (el.dataset && el.dataset.ladybirdCookiehide) return false;
    if (el.querySelector && el.querySelector("input, select, textarea")) return false;
    var rect;
    try { rect = el.getBoundingClientRect(); } catch (e) { return false; }
    if (!rect || rect.width === 0 || rect.height === 0) return false;
    var style = window.getComputedStyle(el);
    if (style.display === "none" || style.visibility === "hidden") return false;
    if (style.position !== "fixed" && style.position !== "sticky") return false;
    // It must talk about cookies in its own text.
    var text = (el.innerText || el.textContent || "");
    if (text.length > 4000) return false;
    if (!COOKIE_WORDS.test(text)) return false;
    // A consent notice carries an action (accept/settings/link).
    var hasAction = el.querySelector &&
      el.querySelector("button, a[href], [role='button']");
    if (!hasAction) return false;
    // Full-viewport overlays only count when they are shallow (a wall
    // of text about cookies), bars and dialogs always count.
    var vw = window.innerWidth || 1, vh = window.innerHeight || 1;
    var areaRatio = (rect.width * rect.height) / (vw * vh);
    if (areaRatio > 0.85 && el.querySelectorAll("*").length > 60) return false;
    return true;
  }

  function sweep() {
    var before = hiddenCount;
    // Known frameworks, in case a site restyles around the CSS.
    try {
      document.querySelectorAll(KNOWN_SELECTORS.join(",")).forEach(hideElement);
    } catch (e) { /* invalid selector on some engine build: CSS layer still applies */ }
    // Consent iframes (several frameworks render inside one).
    document.querySelectorAll("iframe").forEach(function (frame) {
      var src = frame.getAttribute("src") || "";
      if (IFRAME_SRC.test(src)) {
        var style = window.getComputedStyle(frame);
        if (style.position === "fixed" || style.position === "sticky") hideElement(frame);
      }
    });
    // Heuristic pass over overlay-looking elements.
    document.querySelectorAll("div, section, aside, dialog, [role='dialog'], [role='alertdialog']")
      .forEach(function (el) {
        if (looksLikeConsentOverlay(el)) hideElement(el);
      });
    if (hiddenCount > before) unlockScroll();
  }

  var scheduled = false;
  function scheduleSweep() {
    if (scheduled) return;
    scheduled = true;
    window.setTimeout(function () { scheduled = false; sweep(); }, 120);
  }

  function start() {
    sweep();
    [300, 800, 1500, 3000, 6000].forEach(function (ms) {
      window.setTimeout(sweep, ms);
    });
    var observer = new MutationObserver(scheduleSweep);
    observer.observe(document.documentElement, { childList: true, subtree: true });
    // Banners rarely arrive after a minute; stop watching by then.
    window.setTimeout(function () { observer.disconnect(); }, 60000);
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", start);
  } else {
    start();
  }
})();
